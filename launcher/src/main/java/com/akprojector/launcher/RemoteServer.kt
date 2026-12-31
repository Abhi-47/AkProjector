package com.akprojector.launcher

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.StrictMode
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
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
 * Embedded HTTP/JSON + Web File Manager + UDP discovery server inside AkProjector Launcher:
 *   HTTP :8765 ->
 *     GET  /                      (built-in dark Web File Manager UI for any browser)
 *     GET  /status                (model, ip, wallpaper, startupFocus, freeRamMb, btrelay, usb)
 *     GET  /apps, /launch, /remove, /focus, /settings, /wallpaper, /startupfocus, /trimram
 *     GET  /autohome?on=0|1
 *     GET  /btrelay/status, /btrelay/start, /btrelay/stop, /btrelay/autostart?on=0|1
 *     POST /upload?name=...       (defaults to mounted writable USB drive if present, else Download/AkProjector)
 *     GET  /fs/roots              (Internal + every mounted USB drive with free/total MB)
 *     GET  /fs/list?path=...      (list directory entries)
 *     POST /fs/upload?dir=&name=  (stream upload directly to USB or Internal storage)
 *     GET  /fs/download?path=...  (stream download from projector to phone/PC)
 *     POST /fs/mkdir?path=...
 *     POST /fs/delete?path=...
 *     POST /fs/copy?src=&dst=     (recursive copy, works Internal <-> USB)
 *     POST /fs/move?src=&dst=     (rename or move across Internal <-> USB)
 *     POST /fs/open?path=...      (open video/audio/image/APK directly on projector)
 *   UDP  :8766 -> broadcasts "AKJD|<model>|<ip>|8765" every 2 seconds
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
        fun onBtRelayAutoStartChanged(enabled: Boolean)
        fun onAutoHomeChanged(enabled: Boolean)
        fun getWallpaperId(): String
        fun getStartupFocus(): Boolean
        fun getBtRelayAutoStart(): Boolean
        fun getAutoHome(): Boolean
        fun getFreeRamMb(): Long
    }

    data class StorageRoot(
        val id: String,
        val label: String,
        val path: String,
        val freeMb: Long,
        val totalMb: Long,
        val writable: Boolean,
        val isUsb: Boolean
    )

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

        fun discoverStorageRoots(context: Context): List<StorageRoot> {
            val out = mutableListOf<StorageRoot>()
            val seen = HashSet<String>()

            // 1. Official Android StorageManager volumes (reliable on Android 12 even when /storage isn't listable!)
            runCatching {
                val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                sm?.storageVolumes?.forEach { vol ->
                    val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory else null
                    if (dir != null && dir.exists() && dir.isDirectory && !vol.isPrimary) {
                        val canon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                        if (seen.add(canon)) {
                            val (freeMb, totalMb) = statMb(dir)
                            val desc = runCatching { vol.getDescription(context) }.getOrNull().orEmpty()
                            val label = if (desc.isNotBlank() && !desc.equals("internal", ignoreCase = true)) {
                                "USB: $desc"
                            } else {
                                "USB (${dir.name})"
                            }
                            out.add(
                                StorageRoot(
                                    id = "usb_${dir.name}",
                                    label = label,
                                    path = dir.absolutePath,
                                    freeMb = freeMb,
                                    totalMb = totalMb,
                                    writable = true, // writable via direct IO or MediaStore fallback
                                    isUsb = true
                                )
                            )
                        }
                    }
                }
            }

            // 2. Fallback: parse /proc/mounts for /storage/<name> (handles vendor-mounted exFAT/FAT32 drives)
            runCatching {
                File("/proc/mounts").forEachLine { line ->
                    val cols = line.split(' ')
                    if (cols.size >= 2) {
                        val mp = cols[1]
                        if (mp.startsWith("/storage/") && mp.count { it == '/' } == 2) {
                            val name = mp.substringAfterLast('/')
                            if (name != "emulated" && name != "self" && name != "enc_emulated") {
                                val dir = File(mp)
                                if (dir.exists() && dir.isDirectory) {
                                    val canon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                                    if (seen.add(canon)) {
                                        val (freeMb, totalMb) = statMb(dir)
                                        out.add(
                                            StorageRoot(
                                                id = "usb_$name",
                                                label = "USB ($name)",
                                                path = dir.absolutePath,
                                                freeMb = freeMb,
                                                totalMb = totalMb,
                                                writable = true,
                                                isUsb = true
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Internal storage
            val internal = Environment.getExternalStorageDirectory()
            val intCanon = runCatching { internal.canonicalPath }.getOrDefault(internal.absolutePath)
            if (seen.add(intCanon)) {
                val (freeMb, totalMb) = statMb(internal)
                out.add(
                    StorageRoot(
                        id = "internal",
                        label = "Internal",
                        path = internal.absolutePath,
                        freeMb = freeMb,
                        totalMb = totalMb,
                        writable = probeWritable(internal),
                        isUsb = false
                    )
                )
            }
            return out
        }

        private fun statMb(dir: File): Pair<Long, Long> = runCatching {
            val sf = StatFs(dir.absolutePath)
            val free = (sf.availableBlocksLong * sf.blockSizeLong) / (1024L * 1024L)
            val total = (sf.blockCountLong * sf.blockSizeLong) / (1024L * 1024L)
            free to total
        }.getOrDefault(0L to 0L)

        private fun probeWritable(dir: File): Boolean {
            if (!dir.exists() || !dir.isDirectory) return false
            if (dir.canWrite()) return true
            return runCatching {
                val tmp = File(dir, ".gp_write_probe")
                val ok = tmp.createNewFile()
                if (ok) tmp.delete()
                ok
            }.getOrDefault(false)
        }
    }

    private val running = AtomicBoolean(false)
    private val executor = Executors.newFixedThreadPool(4)
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        // Allow file:// Intents when opening local media on older projector players (e.g. VLC/HiVideoPlayer)
        runCatching { StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build()) }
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
                        val payload = "AKJD|$model|$ip|$HTTP_PORT".toByteArray(StandardCharsets.UTF_8)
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
            s.soTimeout = 60_000
            val input = BufferedInputStream(s.getInputStream())
            val out = BufferedOutputStream(s.getOutputStream())
            val headerLine = readAsciiLine(input) ?: return
            val parts = headerLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullTarget = parts[1]

            var contentLength = -1L
            var isChunked = false
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(':').trim().toLongOrNull() ?: -1L
                } else if (line.startsWith("Transfer-Encoding:", ignoreCase = true) && line.contains("chunked", ignoreCase = true)) {
                    isChunked = true
                }
            }

            val path = fullTarget.substringBefore('?')
            val query = parseQuery(fullTarget.substringAfter('?', ""))

            try {
                when (path) {
                    "/", "/index.html" -> writeHtml(out, WEB_FILE_MANAGER_HTML)
                    "/status" -> {
                        val roots = discoverStorageRoots(context)
                        val usb = roots.firstOrNull { it.isUsb }
                        val defaultDir = preferredUploadDir(roots)
                        val btRun = LocalAdb.isBtRelayRunning()
                        val btStatus = if (btRun) LocalAdb.getBtRelayStatus() else "STOPPED"
                        val json = """{"ok":true,"model":${jsonStr("${Build.MANUFACTURER} ${Build.MODEL}".trim())},"ip":${jsonStr(getLocalIpv4())},"wallpaper":${jsonStr(callbacks.getWallpaperId())},"startupFocus":${callbacks.getStartupFocus()},"freeRamMb":${callbacks.getFreeRamMb()},"btrelayRunning":$btRun,"btrelayStatus":${jsonStr(btStatus)},"btrelayAutoStart":${callbacks.getBtRelayAutoStart()},"autoHome":${callbacks.getAutoHome()},"usbConnected":${usb != null},"usbFreeMb":${usb?.freeMb ?: 0},"defaultUploadDir":${jsonStr(defaultDir.absolutePath)}}"""
                        writeJson(out, 200, json)
                    }
                    "/apps" -> writeJson(out, 200, buildAppsJson())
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
                    "/autohome" -> {
                        val on = query["on"] != "0"
                        callbacks.onAutoHomeChanged(on)
                        writeJson(out, 200, """{"ok":true,"autoHome":$on}""")
                    }
                    "/btrelay/status" -> {
                        val run = LocalAdb.isBtRelayRunning()
                        val st = if (run) LocalAdb.getBtRelayStatus() else "STOPPED"
                        writeJson(out, 200, """{"ok":true,"running":$run,"status":${jsonStr(st)},"autoStart":${callbacks.getBtRelayAutoStart()}}""")
                    }
                    "/btrelay/start" -> {
                        val r = LocalAdb.ensureBtRelayRunning()
                        writeJson(out, if (r.ok) 200 else 500, """{"ok":${r.ok},"msg":${jsonStr(r.output)}}""")
                    }
                    "/btrelay/stop" -> {
                        val r = LocalAdb.stopBtRelay()
                        writeJson(out, if (r.ok) 200 else 500, """{"ok":${r.ok},"msg":${jsonStr(r.output)}}""")
                    }
                    "/btrelay/autostart" -> {
                        val on = query["on"] != "0"
                        callbacks.onBtRelayAutoStartChanged(on)
                        writeJson(out, 200, """{"ok":true,"autoStart":$on}""")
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
                        val safeName = sanitizeName(rawName)
                        val dirParam = query["dir"].orEmpty()
                        val isSpecial = query["wallpaper"] == "1" || query["focus"] == "1"
                        val destDir = when {
                            dirParam.isNotBlank() -> validateAllowedPath(dirParam)?.takeIf { it.isDirectory || it.mkdirs() }
                            isSpecial -> File(context.filesDir, "media").apply { mkdirs() }
                            else -> preferredUploadDir(discoverStorageRoots(context))
                        } ?: File(context.filesDir, "uploads").apply { mkdirs() }

                        val dest = File(destDir, safeName)
                        val total = streamBodyToFile(input, dest, contentLength, isChunked)

                        if (query["wallpaper"] == "1") {
                            runCatching {
                                val wpFile = File(context.filesDir, "custom_wallpaper.jpg")
                                dest.copyTo(wpFile, overwrite = true)
                                callbacks.onWallpaperChanged("custom")
                            }
                        }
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

                    // ========== FULL WI-FI FILE MANAGER API ==========
                    "/fs/roots" -> {
                        val roots = discoverStorageRoots(context)
                        val sb = StringBuilder("""{"ok":true,"roots":[""")
                        roots.forEachIndexed { i, r ->
                            if (i > 0) sb.append(',')
                            sb.append("""{"id":${jsonStr(r.id)},"label":${jsonStr(r.label)},"path":${jsonStr(r.path)},"freeMb":${r.freeMb},"totalMb":${r.totalMb},"writable":${r.writable},"isUsb":${r.isUsb}}""")
                        }
                        sb.append("]}")
                        writeJson(out, 200, sb.toString())
                    }
                    "/fs/list" -> {
                        val reqPath = query["path"].orEmpty().ifBlank {
                            discoverStorageRoots(context).firstOrNull()?.path ?: Environment.getExternalStorageDirectory().absolutePath
                        }
                        val dir = validateAllowedPath(reqPath)
                        if (dir == null || !dir.exists() || !dir.isDirectory) {
                            writeJson(out, 404, """{"ok":false,"error":"Directory unavailable"}""")
                            return
                        }
                        val items = dir.listFiles().orEmpty()
                            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                        val sb = StringBuilder("""{"ok":true,"path":${jsonStr(dir.absolutePath)},"parent":${jsonStr(safeParent(dir))},"writable":${dir.canWrite()},"entries":[""")
                        items.forEachIndexed { i, f ->
                            if (i > 0) sb.append(',')
                            sb.append("""{"name":${jsonStr(f.name)},"path":${jsonStr(f.absolutePath)},"isDir":${f.isDirectory},"size":${if (f.isDirectory) 0L else f.length()},"modified":${f.lastModified()}}""")
                        }
                        sb.append("]}")
                        writeJson(out, 200, sb.toString())
                    }
                    "/fs/upload" -> {
                        if (method != "POST") {
                            writeJson(out, 405, """{"ok":false,"error":"POST required"}""")
                            return
                        }
                        val dirParam = query["dir"].orEmpty().ifBlank { preferredUploadDir(discoverStorageRoots(context)).absolutePath }
                        val safeName = sanitizeName(query["name"].orEmpty().ifBlank { "file_${System.currentTimeMillis()}" })
                        val dir = validateAllowedPath(dirParam)
                        if (dir == null || (!dir.exists() && !dir.mkdirs()) || !dir.isDirectory) {
                            writeJson(out, 400, """{"ok":false,"error":"Target folder not writable"}""")
                            return
                        }
                        val dest = File(dir, safeName)
                        val total = streamBodyToFile(input, dest, contentLength, isChunked)
                        writeJson(out, 200, """{"ok":true,"path":${jsonStr(dest.absolutePath)},"bytes":$total}""")
                    }
                    "/fs/download" -> {
                        val f = validateAllowedPath(query["path"].orEmpty())
                        if (f == null || !f.exists() || !f.isFile) {
                            writeJson(out, 404, """{"ok":false,"error":"File not found"}""")
                            return
                        }
                        val mime = guessMime(f.name)
                        val safeDisp = f.name.replace("\"", "_")
                        val headers = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${f.length()}\r\nContent-Disposition: attachment; filename=\"$safeDisp\"\r\nConnection: close\r\n\r\n"
                        out.write(headers.toByteArray(StandardCharsets.UTF_8))
                        FileInputStream(f).use { fis ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = fis.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                            }
                        }
                        out.flush()
                    }
                    "/fs/mkdir" -> {
                        val target = validateAllowedPath(query["path"].orEmpty())
                        if (target == null) {
                            writeJson(out, 400, """{"ok":false,"error":"Invalid path"}""")
                            return
                        }
                        val ok = target.exists() && target.isDirectory || target.mkdirs()
                        writeJson(out, if (ok) 200 else 500, """{"ok":$ok,"path":${jsonStr(target.absolutePath)}}""")
                    }
                    "/fs/delete" -> {
                        val target = validateAllowedPath(query["path"].orEmpty())
                        if (target == null || !target.exists() || isStorageRoot(target)) {
                            writeJson(out, 400, """{"ok":false,"error":"Refused or missing path"}""")
                            return
                        }
                        val ok = runCatching { deleteWithFallback(target) }.getOrDefault(false)
                        writeJson(out, if (ok) 200 else 500, """{"ok":$ok}""")
                    }
                    "/fs/copy" -> {
                        val src = validateAllowedPath(query["src"].orEmpty())
                        val dstRaw = validateAllowedPath(query["dst"].orEmpty())
                        if (src == null || !src.exists() || dstRaw == null) {
                            writeJson(out, 400, """{"ok":false,"error":"Invalid src or dst"}""")
                            return
                        }
                        val dst = if (dstRaw.exists() && dstRaw.isDirectory) uniqueDest(dstRaw, src.name) else dstRaw
                        if (isSameOrChild(src, dst)) {
                            writeJson(out, 400, """{"ok":false,"error":"Cannot copy folder into itself"}""")
                            return
                        }
                        val ok = runCatching { copyRecursive(src, dst); true }.getOrDefault(false)
                        writeJson(out, if (ok) 200 else 500, """{"ok":$ok,"path":${jsonStr(dst.absolutePath)}}""")
                    }
                    "/fs/move" -> {
                        val src = validateAllowedPath(query["src"].orEmpty())
                        val dstRaw = validateAllowedPath(query["dst"].orEmpty())
                        if (src == null || !src.exists() || dstRaw == null || isStorageRoot(src)) {
                            writeJson(out, 400, """{"ok":false,"error":"Invalid src or dst"}""")
                            return
                        }
                        val dst = if (dstRaw.exists() && dstRaw.isDirectory) uniqueDest(dstRaw, src.name) else dstRaw
                        if (isSameOrChild(src, dst)) {
                            writeJson(out, 400, """{"ok":false,"error":"Cannot move folder into itself"}""")
                            return
                        }
                        val ok = runCatching {
                            if (src.renameTo(dst)) true
                            else {
                                copyRecursive(src, dst)
                                deleteWithFallback(src)
                            }
                        }.getOrDefault(false)
                        writeJson(out, if (ok) 200 else 500, """{"ok":$ok,"path":${jsonStr(dst.absolutePath)}}""")
                    }
                    "/fs/open" -> {
                        val f = validateAllowedPath(query["path"].orEmpty())
                        if (f == null || !f.exists() || !f.isFile) {
                            writeJson(out, 404, """{"ok":false,"error":"File not found"}""")
                            return
                        }
                        val mime = guessMime(f.name)
                        val ok = runCatching {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.fromFile(f), mime)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(intent)
                            true
                        }.getOrDefault(false)
                        writeJson(out, if (ok) 200 else 500, """{"ok":$ok,"mime":${jsonStr(mime)}}""")
                    }
                    else -> writeJson(out, 404, """{"ok":false,"error":"not found"}""")
                }
            } catch (e: Exception) {
                runCatching { writeJson(out, 500, """{"ok":false,"error":${jsonStr(e.message ?: "err")}}""") }
            }
        }
    }

    private fun preferredUploadDir(roots: List<StorageRoot>): File {
        val usb = roots.firstOrNull { it.isUsb && it.writable }
        if (usb != null) {
            val d = File(usb.path, "Download/AkProjector")
            if (d.exists() || d.mkdirs()) return d
            return File(usb.path)
        }
        val dl = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "AkProjector")
        if (dl.exists() || dl.mkdirs()) return dl
        return context.getExternalFilesDir(null) ?: context.filesDir
    }

    /**
     * Resolves (mediaStoreVolumeName, volumeRootPath) for an external USB drive so we can
     * bypass Android 12 exFAT FUSE EPERM on open(O_CREAT) / delete() using official MediaStore.
     */
    private fun findUsbVolume(file: File): Pair<String, String>? {
        return runCatching {
            val p = file.canonicalPath
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return null
            for (vol in sm.storageVolumes) {
                if (vol.isPrimary) continue
                val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory else null
                val root = dir?.canonicalPath ?: continue
                if (p == root || p.startsWith("$root/")) {
                    val vName = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.mediaStoreVolumeName else null)
                        ?: vol.uuid?.lowercase()
                        ?: continue
                    return vName.lowercase() to root
                }
            }
            null
        }.getOrNull()
    }

    private fun openWriteStream(dest: File): java.io.OutputStream {
        // Fast path: direct FileOutputStream (always works on internal storage & permissive USB).
        return try {
            FileOutputStream(dest)
        } catch (directErr: Exception) {
            val vol = findUsbVolume(dest) ?: throw directErr
            val (volName, volRoot) = vol
            val relParent = dest.parentFile?.canonicalPath.orEmpty()
                .removePrefix(volRoot)
                .trim('/')
            val relPath = if (relParent.isEmpty()) "Download/" else "$relParent/"
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath.startsWith("Download")) {
                MediaStore.Downloads.getContentUri(volName)
            } else {
                MediaStore.Files.getContentUri(volName)
            }
            // Remove existing row if overwriting
            runCatching {
                context.contentResolver.delete(
                    collection,
                    "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                    arrayOf(relPath, dest.name)
                )
            }
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, dest.name)
                put(MediaStore.MediaColumns.MIME_TYPE, guessMime(dest.name))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                }
            }
            val uri = context.contentResolver.insert(collection, cv)
                ?: throw directErr
            context.contentResolver.openOutputStream(uri, "w")
                ?: throw directErr
        }
    }

    private fun deleteWithFallback(target: File): Boolean {
        if (target.deleteRecursively()) return true
        val vol = findUsbVolume(target) ?: return false
        val (volName, _) = vol
        val p = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        val uri = MediaStore.Files.getContentUri(volName)
        val rows = runCatching {
            context.contentResolver.delete(
                uri,
                "${MediaStore.MediaColumns.DATA}=? OR ${MediaStore.MediaColumns.DATA} LIKE ?",
                arrayOf(p, "$p/%")
            )
        }.getOrDefault(0)
        return rows > 0 || !target.exists()
    }

    private fun streamBodyToFile(input: BufferedInputStream, dest: File, contentLength: Long, chunked: Boolean): Long {
        var total = 0L
        val buf = ByteArray(32 * 1024)
        dest.parentFile?.mkdirs()
        openWriteStream(dest).use { fos ->
            if (chunked) {
                while (true) {
                    val szLine = readAsciiLine(input)?.trim()?.substringBefore(';') ?: break
                    val chunkSize = szLine.toLongOrNull(16) ?: break
                    if (chunkSize <= 0L) break
                    var rem = chunkSize
                    while (rem > 0) {
                        val toRead = minOf(buf.size.toLong(), rem).toInt()
                        val n = input.read(buf, 0, toRead)
                        if (n <= 0) return total
                        fos.write(buf, 0, n)
                        rem -= n
                        total += n
                    }
                    readAsciiLine(input) // trailing CRLF
                }
            } else {
                var rem = if (contentLength >= 0) contentLength else Long.MAX_VALUE
                while (rem > 0) {
                    val toRead = minOf(buf.size.toLong(), rem).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                    if (contentLength >= 0) rem -= n
                    total += n
                }
            }
            fos.flush()
        }
        return total
    }

    private fun validateAllowedPath(raw: String): File? {
        if (raw.isBlank()) return null
        return runCatching {
            val f = File(raw).canonicalFile
            val p = f.absolutePath
            val internal = Environment.getExternalStorageDirectory().canonicalPath
            val allowed = p == internal ||
                p.startsWith("$internal/") ||
                p.startsWith("/storage/") && !p.startsWith("/storage/self") && !p.startsWith("/storage/enc_emulated")
            if (allowed) f else null
        }.getOrNull()
    }

    private fun isStorageRoot(f: File): Boolean {
        val p = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
        val internal = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrDefault("/storage/emulated/0")
        if (p == internal || p == "/storage" || p == "/storage/emulated") return true
        return p.matches(Regex("^/storage/[^/]+$"))
    }

    private fun safeParent(f: File): String {
        return if (isStorageRoot(f)) "" else f.parentFile?.absolutePath.orEmpty()
    }

    private fun isSameOrChild(src: File, dst: File): Boolean {
        val sp = runCatching { src.canonicalPath }.getOrDefault(src.absolutePath)
        val dp = runCatching { dst.canonicalPath }.getOrDefault(dst.absolutePath)
        return dp == sp || dp.startsWith("$sp/")
    }

    private fun uniqueDest(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..99) {
            candidate = File(dir, "${base}_copy$i$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${base}_${System.currentTimeMillis()}$ext")
    }

    private fun copyRecursive(src: File, dst: File) {
        if (src.isDirectory) {
            if (!dst.exists()) dst.mkdirs()
            src.listFiles().orEmpty().forEach { child ->
                copyRecursive(child, File(dst, child.name))
            }
        } else {
            dst.parentFile?.mkdirs()
            FileInputStream(src).use { input ->
                openWriteStream(dst).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
        }
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120)
        return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") "file_${System.currentTimeMillis()}" else cleaned
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "mkv" -> "video/x-matroska"
            "mp4", "m4v" -> "video/mp4"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "pdf" -> "application/pdf"
            "txt", "log", "json", "xml", "srt" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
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
        val status = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Error"
        }
        val headers = "HTTP/1.1 $code $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun writeHtml(out: BufferedOutputStream, html: String) {
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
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

private const val WEB_FILE_MANAGER_HTML = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>AkProjector Files</title>
<style>
body{margin:0;background:#090d16;color:#f1f5f9;font-family:system-ui,sans-serif;padding:16px}
h1{font-size:20px;margin:0 0 12px;color:#38bdf8}
.bar{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:12px}
button,label.btn{background:#1b2438;color:#f1f5f9;border:1px solid #334155;border-radius:10px;padding:8px 12px;cursor:pointer;font-size:13px}
button.pri{background:#0284c7;border-color:#38bdf8}button.red{color:#fb7185}
.path{font-size:12px;color:#94a3b8;margin-bottom:8px;word-break:break-all}
.clip{background:#14263b;border:1px solid #38bdf8;border-radius:10px;padding:10px;margin-bottom:10px;display:flex;justify-content:space-between;align-items:center}
.row{display:flex;align-items:center;justify-content:space-between;background:#131a29;border:1px solid #1e293b;border-radius:12px;padding:10px 12px;margin-bottom:6px;gap:8px}
.name{flex:1;cursor:pointer;word-break:break-all}.meta{font-size:11px;color:#94a3b8}
.acts{display:flex;gap:4px;flex-wrap:wrap}
input[type=file]{display:none}
</style></head><body>
<h1>AkProjector Wi-Fi File Manager</h1>
<div class="bar" id="roots"></div>
<div class="bar">
  <button onclick="goUp()">Up</button>
  <button onclick="mkDir()">New Folder</button>
  <label class="btn pri">Upload File<input type="file" id="up" onchange="uploadFile(this.files[0])"></label>
  <button onclick="load(cur)">Refresh</button>
</div>
<div class="path" id="path"></div>
<div id="clip"></div>
<div id="list"></div>
<script>
let cur='', parent='', clip=null;
function fmt(b){if(b<1024)return b+' B';if(b<1048576)return (b/1024).toFixed(1)+' KB';if(b<1073741824)return (b/1048576).toFixed(1)+' MB';return (b/1073741824).toFixed(2)+' GB';}
async function init(){const r=await (await fetch('/fs/roots')).json();const el=document.getElementById('roots');el.innerHTML='';r.roots.forEach(x=>{const b=document.createElement('button');b.textContent=x.label+' ('+Math.round(x.freeMb/1024)+' GB free)';b.onclick=()=>load(x.path);el.appendChild(b);});if(r.roots[0])load(r.roots[0].path);}
function esc(s){return String(s).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));}
async function load(p){const r=await (await fetch('/fs/list?path='+encodeURIComponent(p))).json();if(!r.ok)return alert(r.error);cur=r.path;parent=r.parent;document.getElementById('path').textContent=cur+(r.writable?' (writable)':' (read-only)');const el=document.getElementById('list');el.innerHTML='';r.entries.forEach(e=>{const d=document.createElement('div');d.className='row';const n=document.createElement('div');n.className='name';n.innerHTML=(e.isDir?'📁 ':'📄 ')+esc(e.name)+'<div class="meta">'+(e.isDir?'Folder':fmt(e.size))+'</div>';n.onclick=()=>{if(e.isDir)load(e.path);else fetch('/fs/open?path='+encodeURIComponent(e.path),{method:'POST'});};const a=document.createElement('div');a.className='acts';if(!e.isDir){const dl=document.createElement('button');dl.textContent='Get';dl.onclick=()=>location='/fs/download?path='+encodeURIComponent(e.path);a.appendChild(dl);}const cp=document.createElement('button');cp.textContent='Copy';cp.onclick=()=>{clip={op:'copy',src:e.path,name:e.name};drawClip();};const mv=document.createElement('button');mv.textContent='Cut';mv.onclick=()=>{clip={op:'move',src:e.path,name:e.name};drawClip();};const del=document.createElement('button');del.textContent='Del';del.className='red';del.onclick=async()=>{if(confirm('Delete '+e.name+'?')){await fetch('/fs/delete?path='+encodeURIComponent(e.path),{method:'POST'});load(cur);}};a.append(cp,mv,del);d.append(n,a);el.appendChild(d);});drawClip();}
function drawClip(){const el=document.getElementById('clip');if(!clip){el.innerHTML='';return;}el.innerHTML='<div class="clip"><span>'+(clip.op==='copy'?'Copied':'Cut')+': '+esc(clip.name)+'</span><div><button class="pri" onclick="paste()">Paste Here</button> <button onclick="clip=null;drawClip()">Cancel</button></div></div>';}
async function paste(){if(!clip)return;const r=await (await fetch('/fs/'+clip.op+'?src='+encodeURIComponent(clip.src)+'&dst='+encodeURIComponent(cur),{method:'POST'})).json();if(!r.ok)alert(r.error);clip=null;load(cur);}
function goUp(){if(parent)load(parent);}
async function mkDir(){const n=prompt('Folder name');if(!n)return;await fetch('/fs/mkdir?path='+encodeURIComponent(cur+'/'+n),{method:'POST'});load(cur);}
async function uploadFile(f){if(!f)return;await fetch('/fs/upload?dir='+encodeURIComponent(cur)+'&name='+encodeURIComponent(f.name),{method:'POST',body:f});document.getElementById('up').value='';load(cur);}
init();
</script></body></html>"""
