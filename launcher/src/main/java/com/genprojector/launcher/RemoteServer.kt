package com.genprojector.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tiny embedded HTTP/JSON + UDP discovery server inside GenProjector Launcher
 * so the companion Phone Remote app works instantly over Wi-Fi (no computer, no root):
 *   HTTP :8765  -> /status, /apps, /launch, /remove, /focus, /settings, /wallpaper, /trimram, /startupfocus, /upload
 *   UDP  :8766  -> broadcasts "GPJD|<model>|<ip>|8765" every 2 seconds
 */
class RemoteServer(
    private val context: Context,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onWallpaperChanged(id: String)
        fun onOpenFocus()
        fun onTrimRam(): Long
        fun onStartupFocusChanged(enabled: Boolean)
        fun getWallpaperId(): String
        fun getStartupFocus(): Boolean
        fun getFreeRamMb(): Long
    }

    companion object {
        const val HTTP_PORT = 8765
        const val DISCOVERY_PORT = 8766

        fun getLocalIpv4(): String {
            return runCatching {
                val nis = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val candidates = mutableListOf<Pair<Int, String>>()
                for (ni in nis) {
                    if (!ni.isUp || ni.isLoopback) continue
                    val prio = when {
                        ni.name.startsWith("wlan") -> 0
                        ni.name.startsWith("eth") -> 1
                        ni.name.startsWith("ap") || ni.name.startsWith("swlan") -> 2
                        else -> 4
                    }
                    for (addr in ni.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            addr.hostAddress?.let { candidates.add(prio to it) }
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second ?: "0.0.0.0"
            }.getOrDefault("0.0.0.0")
        }
    }

    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor.execute { runHttpServer() }
        executor.execute { runBeaconLoop() }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor.shutdownNow()
    }

    private fun runHttpServer() {
        try {
            val srv = ServerSocket(HTTP_PORT).apply { reuseAddress = true }
            serverSocket = srv
            while (running.get()) {
                val sock = srv.accept()
                executor.execute { handleClient(sock) }
            }
        } catch (_: Exception) {
        }
    }

    private fun runBeaconLoop() {
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim().replace("|", " ").take(32)
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                while (running.get()) {
                    val ip = getLocalIpv4()
                    if (ip != "0.0.0.0") {
                        val payload = "GPJD|$model|$ip|$HTTP_PORT".toByteArray(StandardCharsets.UTF_8)
                        val targets = LinkedHashSet<String>()
                        targets.add("255.255.255.255")
                        runCatching {
                            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                                if (!ni.isUp || ni.isLoopback) continue
                                for (ia in ni.interfaceAddresses) {
                                    ia.broadcast?.hostAddress?.let { targets.add(it) }
                                }
                            }
                        }
                        for (t in targets) {
                            runCatching {
                                sock.send(DatagramPacket(payload, payload.size, java.net.InetAddress.getByName(t), DISCOVERY_PORT))
                            }
                        }
                    }
                    try { Thread.sleep(2000L) } catch (_: InterruptedException) { break }
                }
            }
        }
    }

    private fun handleClient(sock: Socket) {
        sock.use { s ->
            s.soTimeout = 15_000
            val input = BufferedInputStream(s.getInputStream())
            val out = BufferedOutputStream(s.getOutputStream())
            val headerLine = readAsciiLine(input) ?: return
            val parts = headerLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullTarget = parts[1]

            var contentLength = 0L
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
            }

            val path = fullTarget.substringBefore('?')
            val query = parseQuery(fullTarget.substringAfter('?', ""))

            try {
                when (path) {
                    "/status" -> {
                        val json = """{"ok":true,"model":${jsonStr("${Build.MANUFACTURER} ${Build.MODEL}".trim())},"ip":${jsonStr(getLocalIpv4())},"wallpaper":${jsonStr(callbacks.getWallpaperId())},"startupFocus":${callbacks.getStartupFocus()},"freeRamMb":${callbacks.getFreeRamMb()}}"""
                        writeJson(out, 200, json)
                    }
                    "/apps" -> {
                        writeJson(out, 200, buildAppsJson())
                    }
                    "/launch" -> {
                        val pkg = query["pkg"].orEmpty()
                        val ok = launchPackage(pkg)
                        writeJson(out, if (ok) 200 else 404, """{"ok":$ok,"pkg":${jsonStr(pkg)}}""")
                    }
                    "/remove" -> {
                        val pkg = query["pkg"].orEmpty()
                        val ok = openUninstallDialog(pkg)
                        writeJson(out, if (ok) 200 else 400, """{"ok":$ok,"pkg":${jsonStr(pkg)}}""")
                    }
                    "/focus" -> {
                        callbacks.onOpenFocus()
                        writeJson(out, 200, """{"ok":true}""")
                    }
                    "/settings" -> {
                        val kind = query["kind"].orEmpty()
                        val intent = when (kind) {
                            "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
                            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                            "source" -> Intent().setClassName("com.zhiying.sourceui", "com.zhiying.sourceui.SourceUIActivity")
                            "hwfocus" -> Intent().setClassName("com.zhiying.settings", "com.zhiying.settings.dlpsetting.FocusActivity")
                            else -> Intent(Settings.ACTION_SETTINGS)
                        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                        writeJson(out, 200, """{"ok":$ok}""")
                    }
                    "/wallpaper" -> {
                        val id = query["id"].orEmpty().ifBlank { "alpine" }
                        callbacks.onWallpaperChanged(id)
                        writeJson(out, 200, """{"ok":true,"wallpaper":${jsonStr(id)}}""")
                    }
                    "/startupfocus" -> {
                        val on = query["on"] != "0"
                        callbacks.onStartupFocusChanged(on)
                        writeJson(out, 200, """{"ok":true,"startupFocus":$on}""")
                    }
                    "/trimram" -> {
                        val freeMb = callbacks.onTrimRam()
                        writeJson(out, 200, """{"ok":true,"freeRamMb":$freeMb}""")
                    }
                    "/upload" -> {
                        if (method != "POST") {
                            writeJson(out, 405, """{"ok":false,"error":"POST required"}""")
                            return
                        }
                        val rawName = query["name"].orEmpty().ifBlank { "upload_${System.currentTimeMillis()}" }
                        val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
                        val destDir = runCatching {
                            val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GenProjector")
                            if (d.exists() || d.mkdirs()) d else context.getExternalFilesDir(null) ?: context.filesDir
                        }.getOrDefault(context.filesDir)
                        val dest = File(destDir, safeName)
                        var remaining = contentLength
                        var total = 0L
                        FileOutputStream(dest).use { fos ->
                            val buf = ByteArray(16 * 1024)
                            while (remaining > 0) {
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                                remaining -= n
                                total += n
                            }
                        }
                        // If user uploaded wallpaper.jpg with wallpaper=1, apply it right away.
                        if (query["wallpaper"] == "1") {
                            runCatching {
                                val wpFile = File(context.filesDir, "custom_wallpaper.jpg")
                                dest.copyTo(wpFile, overwrite = true)
                                callbacks.onWallpaperChanged("custom")
                            }
                        }
                        // If user uploaded a custom manual-focus chart image with focus=1, switch pattern & show it.
                        if (query["focus"] == "1") {
                            runCatching {
                                val focusFile = File(context.filesDir, "custom_focus.jpg")
                                dest.copyTo(focusFile, overwrite = true)
                                context.getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
                                    .edit().putInt(HomeActivity.PREF_FOCUS_PATTERN, 2).apply()
                                callbacks.onOpenFocus()
                            }
                        }
                        writeJson(out, 200, """{"ok":true,"path":${jsonStr(dest.absolutePath)},"bytes":$total}""")
                    }
                    else -> writeJson(out, 404, """{"ok":false,"error":"not found"}""")
                }
            } catch (e: Exception) {
                runCatching { writeJson(out, 500, """{"ok":false,"error":${jsonStr(e.message ?: "err")}}""") }
            }
        }
    }

    private fun buildAppsJson(): String {
        val pm = context.packageManager
        val list = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .sortedBy { runCatching { it.loadLabel(pm).toString().lowercase() }.getOrDefault(it.packageName) }
        val sb = StringBuilder("""{"ok":true,"apps":[""")
        var first = true
        for (ai in list) {
            if (ai.packageName == context.packageName) continue
            val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(ai.packageName)
            val launchable = pm.getLaunchIntentForPackage(ai.packageName) != null
            if (!isSys || launchable) {
                if (!first) sb.append(',')
                first = false
                sb.append("""{"pkg":${jsonStr(ai.packageName)},"name":${jsonStr(label)},"system":$isSys,"enabled":${ai.enabled},"launchable":$launchable}""")
            }
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun launchPackage(pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: context.packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    private fun openUninstallDialog(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8").trimEnd('\r')
            if (b == '\n'.code) return buf.toString("UTF-8").trimEnd('\r')
            if (buf.size() < 4096) buf.write(b)
        }
    }

    private fun parseQuery(q: String): Map<String, String> {
        if (q.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in q.split('&')) {
            val k = pair.substringBefore('=')
            val v = pair.substringAfter('=', "")
            if (k.isNotEmpty()) {
                map[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
            }
        }
        return map
    }

    private fun writeJson(out: BufferedOutputStream, code: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val status = if (code == 200) "OK" else if (code == 404) "Not Found" else "Error"
        val headers = "HTTP/1.1 $code $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun jsonStr(s: String): String {
        val escaped = s.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")
        return "\"$escaped\""
    }
}
