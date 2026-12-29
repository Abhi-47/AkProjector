package com.genprojector.remote

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class ProjectorInfo(
    val model: String,
    val ip: String,
    val port: Int = 8765,
    val wallpaper: String = "alpine",
    val startupFocus: Boolean = true,
    val freeRamMb: Long = 0L,
    val btrelayRunning: Boolean = false,
    val btrelayStatus: String = "STOPPED",
    val btrelayAutoStart: Boolean = true,
    val autoHome: Boolean = true,
    val usbConnected: Boolean = false,
    val usbFreeMb: Long = 0L,
    val defaultUploadDir: String = ""
)

data class RemoteAppInfo(
    val pkg: String,
    val name: String,
    val isSystem: Boolean,
    val enabled: Boolean,
    val launchable: Boolean
)

data class StorageRoot(
    val id: String,
    val label: String,
    val path: String,
    val freeMb: Long,
    val totalMb: Long,
    val writable: Boolean,
    val isUsb: Boolean
)

data class FsEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long
)

data class FsListResult(
    val ok: Boolean,
    val path: String,
    val parent: String,
    val writable: Boolean,
    val entries: List<FsEntry>,
    val error: String = ""
)

object ProjectorApi {
    const val HTTP_PORT = 8765
    const val DISCOVERY_PORT = 8766
    const val CURSOR_PORT = 8767

    @Volatile private var cursorSocket: DatagramSocket? = null

    fun sendCursorUdp(ip: String, command: String) {
        if (ip.isBlank()) return
        runCatching {
            val sock = cursorSocket ?: DatagramSocket().also { cursorSocket = it }
            val bytes = command.toByteArray(StandardCharsets.UTF_8)
            val addr = java.net.InetAddress.getByName(ip.trim())
            sock.send(DatagramPacket(bytes, bytes.size, addr, CURSOR_PORT))
        }.onFailure {
            runCatching { cursorSocket?.close() }
            cursorSocket = null
        }
    }

    fun listenOnceForBeacon(timeoutMs: Int = 2500): ProjectorInfo? {
        return try {
            DatagramSocket(null).use { sock ->
                sock.reuseAddress = true
                sock.soTimeout = timeoutMs
                sock.bind(InetSocketAddress(DISCOVERY_PORT))
                val buf = ByteArray(256)
                val pkt = DatagramPacket(buf, buf.size)
                sock.receive(pkt)
                val text = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8).trim()
                val parts = text.split("|")
                if (parts.size >= 4 && parts[0] == "GPJD") {
                    ProjectorInfo(
                        model = parts[1].ifBlank { "Projector" },
                        ip = parts[2].ifBlank { pkt.address?.hostAddress.orEmpty() },
                        port = parts[3].toIntOrNull() ?: HTTP_PORT
                    )
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getStatus(ip: String, port: Int = HTTP_PORT): ProjectorInfo? {
        val text = httpGet("http://$ip:$port/status") ?: return null
        return runCatching {
            val j = JSONObject(text)
            if (!j.optBoolean("ok", false)) return@runCatching null
            ProjectorInfo(
                model = j.optString("model", "Projector"),
                ip = j.optString("ip", ip),
                port = port,
                wallpaper = j.optString("wallpaper", "alpine"),
                startupFocus = j.optBoolean("startupFocus", true),
                freeRamMb = j.optLong("freeRamMb", 0L),
                btrelayRunning = j.optBoolean("btrelayRunning", false),
                btrelayStatus = j.optString("btrelayStatus", "STOPPED"),
                btrelayAutoStart = j.optBoolean("btrelayAutoStart", true),
                autoHome = j.optBoolean("autoHome", true),
                usbConnected = j.optBoolean("usbConnected", false),
                usbFreeMb = j.optLong("usbFreeMb", 0L),
                defaultUploadDir = j.optString("defaultUploadDir", "")
            )
        }.getOrNull()
    }

    fun getApps(ip: String, port: Int = HTTP_PORT): List<RemoteAppInfo> {
        val text = httpGet("http://$ip:$port/apps") ?: return emptyList()
        return runCatching {
            val j = JSONObject(text)
            val arr = j.optJSONArray("apps") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        RemoteAppInfo(
                            pkg = o.getString("pkg"),
                            name = o.optString("name", o.getString("pkg")),
                            isSystem = o.optBoolean("system", false),
                            enabled = o.optBoolean("enabled", true),
                            launchable = o.optBoolean("launchable", true)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun launchApp(ip: String, pkg: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/launch?pkg=${enc(pkg)}")?.contains("\"ok\":true") == true

    fun removeAppDialog(ip: String, pkg: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/remove?pkg=${enc(pkg)}")?.contains("\"ok\":true") == true

    fun openFocus(ip: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/focus")?.contains("\"ok\":true") == true

    fun openSettings(ip: String, kind: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/settings?kind=${enc(kind)}")?.contains("\"ok\":true") == true

    fun setWallpaper(ip: String, id: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/wallpaper?id=${enc(id)}")?.contains("\"ok\":true") == true

    fun setStartupFocus(ip: String, on: Boolean): Boolean =
        httpGet("http://$ip:$HTTP_PORT/startupfocus?on=${if (on) 1 else 0}")?.contains("\"ok\":true") == true

    fun setAutoHome(ip: String, on: Boolean): Boolean =
        httpGet("http://$ip:$HTTP_PORT/autohome?on=${if (on) 1 else 0}")?.contains("\"ok\":true") == true

    fun startBtRelay(ip: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/btrelay/start", timeoutMs = 6000)?.contains("\"ok\":true") == true

    fun stopBtRelay(ip: String): Boolean =
        httpGet("http://$ip:$HTTP_PORT/btrelay/stop", timeoutMs = 4000)?.contains("\"ok\":true") == true

    fun setBtRelayAutoStart(ip: String, on: Boolean): Boolean =
        httpGet("http://$ip:$HTTP_PORT/btrelay/autostart?on=${if (on) 1 else 0}")?.contains("\"ok\":true") == true

    fun trimRam(ip: String): Long? {
        val text = httpGet("http://$ip:$HTTP_PORT/trimram") ?: return null
        return runCatching { JSONObject(text).optLong("freeRamMb", -1L).takeIf { it >= 0 } }.getOrNull()
    }

    // ========== FULL WI-FI FILE MANAGER ==========

    fun getFsRoots(ip: String): List<StorageRoot> {
        val text = httpGet("http://$ip:$HTTP_PORT/fs/roots", timeoutMs = 4000) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(text).optJSONArray("roots") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        StorageRoot(
                            id = o.getString("id"),
                            label = o.optString("label", "Storage"),
                            path = o.getString("path"),
                            freeMb = o.optLong("freeMb", 0L),
                            totalMb = o.optLong("totalMb", 0L),
                            writable = o.optBoolean("writable", false),
                            isUsb = o.optBoolean("isUsb", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun listFs(ip: String, path: String): FsListResult {
        val url = "http://$ip:$HTTP_PORT/fs/list" + if (path.isNotBlank()) "?path=${enc(path)}" else ""
        val text = httpGet(url, timeoutMs = 5000) ?: return FsListResult(false, path, "", false, emptyList(), "Connection failed")
        return runCatching {
            val j = JSONObject(text)
            if (!j.optBoolean("ok", false)) {
                return@runCatching FsListResult(false, path, "", false, emptyList(), j.optString("error", "Unavailable"))
            }
            val arr = j.optJSONArray("entries")
            val entries = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            FsEntry(
                                name = o.getString("name"),
                                path = o.getString("path"),
                                isDir = o.optBoolean("isDir", false),
                                size = o.optLong("size", 0L),
                                modified = o.optLong("modified", 0L)
                            )
                        )
                    }
                }
            }
            FsListResult(
                ok = true,
                path = j.optString("path", path),
                parent = j.optString("parent", ""),
                writable = j.optBoolean("writable", false),
                entries = entries
            )
        }.getOrElse {
            FsListResult(false, path, "", false, emptyList(), it.message ?: "Parse error")
        }
    }

    fun mkdirFs(ip: String, fullPath: String): Boolean =
        httpPost("http://$ip:$HTTP_PORT/fs/mkdir?path=${enc(fullPath)}")?.contains("\"ok\":true") == true

    fun deleteFs(ip: String, fullPath: String): Boolean =
        httpPost("http://$ip:$HTTP_PORT/fs/delete?path=${enc(fullPath)}", timeoutMs = 15_000)?.contains("\"ok\":true") == true

    fun copyFs(ip: String, src: String, dst: String): Boolean =
        httpPost("http://$ip:$HTTP_PORT/fs/copy?src=${enc(src)}&dst=${enc(dst)}", timeoutMs = 120_000)?.contains("\"ok\":true") == true

    fun moveFs(ip: String, src: String, dst: String): Boolean =
        httpPost("http://$ip:$HTTP_PORT/fs/move?src=${enc(src)}&dst=${enc(dst)}", timeoutMs = 120_000)?.contains("\"ok\":true") == true

    fun openFs(ip: String, path: String): Boolean =
        httpPost("http://$ip:$HTTP_PORT/fs/open?path=${enc(path)}")?.contains("\"ok\":true") == true

    fun uploadUri(
        context: Context,
        ip: String,
        uri: Uri,
        targetDir: String? = null,
        asWallpaper: Boolean = false,
        asFocusImage: Boolean = false,
        onProgress: ((sent: Long, total: Long) -> Unit)? = null
    ): String? {
        val name = resolveFileName(context, uri)
        val totalLen = resolveFileSize(context, uri)
        val urlStr = if (targetDir != null && !asWallpaper && !asFocusImage) {
            "http://$ip:$HTTP_PORT/fs/upload?dir=${enc(targetDir)}&name=${enc(name)}"
        } else {
            "http://$ip:$HTTP_PORT/upload?name=${enc(name)}" +
                (if (asWallpaper) "&wallpaper=1" else "") +
                (if (asFocusImage) "&focus=1" else "")
        }
        return try {
            val inp = context.contentResolver.openInputStream(uri) ?: return null
            inp.use { stream ->
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 180_000
                    requestMethod = "POST"
                    doOutput = true
                    if (totalLen > 0L) setFixedLengthStreamingMode(totalLen)
                    else setChunkedStreamingMode(64 * 1024)
                    setRequestProperty("Content-Type", "application/octet-stream")
                }
                BufferedOutputStream(conn.outputStream).use { out ->
                    val buf = ByteArray(32 * 1024)
                    var sent = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        sent += n
                        if (onProgress != null && (sent - lastReport >= 256 * 1024 || sent == totalLen)) {
                            lastReport = sent
                            onProgress(sent, totalLen)
                        }
                    }
                    out.flush()
                }
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val j = JSONObject(resp)
                if (j.optBoolean("ok", false)) j.optString("path", name) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun downloadToPhone(context: Context, ip: String, remotePath: String, fileName: String): String? {
        return try {
            val urlStr = "http://$ip:$HTTP_PORT/fs/download?path=${enc(remotePath)}"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 180_000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val savedLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GenProjector")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(destUri)?.use { out ->
                    conn.inputStream.use { it.copyTo(out, 32 * 1024) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
                "Downloads/GenProjector/$fileName"
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GenProjector")
                dir.mkdirs()
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { out ->
                    conn.inputStream.use { it.copyTo(out, 32 * 1024) }
                }
                outFile.absolutePath
            }
            conn.disconnect()
            savedLabel
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0)
            }
        }
        return "file_${System.currentTimeMillis()}"
    }

    private fun resolveFileSize(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
            }
        }
        return -1L
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(urlStr: String, timeoutMs: Int = 3000): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
            conn.disconnect()
            text
        } catch (_: Exception) {
            null
        }
    }

    private fun httpPost(urlStr: String, timeoutMs: Int = 5000): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(0)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
            conn.disconnect()
            text
        } catch (_: Exception) {
            null
        }
    }
}
