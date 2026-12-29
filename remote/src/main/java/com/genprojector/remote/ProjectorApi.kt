package com.genprojector.remote

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.BufferedOutputStream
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
    val freeRamMb: Long = 0L
)

data class RemoteAppInfo(
    val pkg: String,
    val name: String,
    val isSystem: Boolean,
    val enabled: Boolean,
    val launchable: Boolean
)

object ProjectorApi {
    const val HTTP_PORT = 8765
    const val DISCOVERY_PORT = 8766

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
                freeRamMb = j.optLong("freeRamMb", 0L)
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

    fun trimRam(ip: String): Long? {
        val text = httpGet("http://$ip:$HTTP_PORT/trimram") ?: return null
        return runCatching { JSONObject(text).optLong("freeRamMb", -1L).takeIf { it >= 0 } }.getOrNull()
    }

    fun uploadUri(
        context: Context,
        ip: String,
        uri: Uri,
        asWallpaper: Boolean = false,
        asFocusImage: Boolean = false
    ): String? {
        val name = resolveFileName(context, uri)
        val urlStr = "http://$ip:$HTTP_PORT/upload?name=${enc(name)}" +
            (if (asWallpaper) "&wallpaper=1" else "") +
            (if (asFocusImage) "&focus=1" else "")
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 30_000
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(bytes.size)
                setRequestProperty("Content-Type", "application/octet-stream")
            }
            BufferedOutputStream(conn.outputStream).use { it.write(bytes); it.flush() }
            val resp = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val j = JSONObject(resp)
            if (j.optBoolean("ok", false)) j.optString("path", name) else null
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

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(urlStr: String, timeoutMs: Int = 2500): String? {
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
}
