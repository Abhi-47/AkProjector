package com.genprojector.remote

import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin ADB-over-TCP client (port 5555) for userdebug projectors (e.g. Hi3751V350)
 * where adbd accepts unauthenticated shell connections without RSA pairing.
 *
 * Supports:
 *  - One-shot commands (keyevent, text, app disable/enable/uninstall, wm size)
 *  - Persistent shell session for smooth low-latency Trackpad mouse movement & clicks
 */
object AdbTcpClient {
    private const val A_CNXN = 0x4e584e43
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_AUTH = 0x48545541
    private const val A_VERSION = 0x01000000
    private const val MAX_DATA = 4096

    data class Result(val ok: Boolean, val output: String)

    fun runShell(host: String, command: String, port: Int = 5555, timeoutMs: Int = 3500): Result {
        return try {
            Socket().use { sock ->
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(host, port), timeoutMs)
                sock.soTimeout = timeoutMs
                val input = DataInputStream(sock.getInputStream())
                val out = sock.getOutputStream()

                val banner = "host::genprojector-remote\u0000".toByteArray(StandardCharsets.UTF_8)
                writePacket(out, A_CNXN, A_VERSION, MAX_DATA, banner)
                val cnxn = readPacket(input) ?: return Result(false, "No CNXN response")
                if (cnxn.cmd == A_AUTH) {
                    return Result(false, "Projector ADB requires RSA auth (use launcher actions)")
                }
                if (cnxn.cmd != A_CNXN) {
                    return Result(false, "Unexpected ADB cmd: ${cnxn.cmd}")
                }

                val localId = 1
                val dest = "shell:$command\u0000".toByteArray(StandardCharsets.UTF_8)
                writePacket(out, A_OPEN, localId, 0, dest)

                val sb = StringBuilder()
                var remoteId = 0
                while (true) {
                    val pkt = readPacket(input) ?: break
                    when (pkt.cmd) {
                        A_OKAY -> if (remoteId == 0) remoteId = pkt.arg0
                        A_WRTE -> {
                            if (pkt.payload.isNotEmpty()) {
                                sb.append(String(pkt.payload, StandardCharsets.UTF_8))
                            }
                            remoteId = pkt.arg0
                            writePacket(out, A_OKAY, localId, remoteId, ByteArray(0))
                        }
                        A_CLSE -> {
                            if (remoteId != 0) {
                                runCatching { writePacket(out, A_CLSE, localId, remoteId, ByteArray(0)) }
                            }
                            break
                        }
                    }
                }
                Result(true, sb.toString().trim())
            }
        } catch (e: Exception) {
            Result(false, e.message ?: "ADB connection failed")
        }
    }

    /**
     * Keeps a single interactive `shell:` stream open so Trackpad mouse moves and taps
     * feel immediate without reconnecting TCP on every gesture frame.
     */
    class PersistentShell(private val host: String, private val port: Int = 5555) {
        private var socket: Socket? = null
        private var input: DataInputStream? = null
        private var out: OutputStream? = null
        private val localId = 2
        private var remoteId = 0
        @Volatile private var connected = false
        private val lock = Any()

        fun ensureConnected(): Boolean {
            synchronized(lock) {
                if (connected && socket?.isClosed == false) return true
                closeLocked()
                return try {
                    val sock = Socket().apply {
                        tcpNoDelay = true
                        connect(InetSocketAddress(host, port), 2500)
                        soTimeout = 2500
                    }
                    val inp = DataInputStream(sock.getInputStream())
                    val output = sock.getOutputStream()

                    val banner = "host::genproj-pad\u0000".toByteArray(StandardCharsets.UTF_8)
                    writePacket(output, A_CNXN, A_VERSION, MAX_DATA, banner)
                    val cnxn = readPacket(inp) ?: return false
                    if (cnxn.cmd != A_CNXN) return false

                    writePacket(output, A_OPEN, localId, 0, "shell:\u0000".toByteArray(StandardCharsets.UTF_8))
                    val okay = readPacket(inp) ?: return false
                    if (okay.cmd != A_OKAY) return false
                    remoteId = okay.arg0
                    // Keep persistent shell open indefinitely between trackpad gestures.
                    runCatching { sock.soTimeout = 0 }
                    socket = sock
                    input = inp
                    out = output
                    connected = true

                    // Drain shell prompt/output packets in background so adbd never stalls.
                    Thread({
                        try {
                            while (connected) {
                                val p = readPacket(inp) ?: break
                                if (p.cmd == A_WRTE) {
                                    synchronized(lock) {
                                        if (connected && out != null) {
                                            runCatching { writePacket(out!!, A_OKAY, localId, p.arg0, ByteArray(0)) }
                                        }
                                    }
                                } else if (p.cmd == A_CLSE) {
                                    break
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            synchronized(lock) { closeLocked() }
                        }
                    }, "GenPadAdbRead").apply { isDaemon = true; start() }
                    true
                } catch (_: Exception) {
                    closeLocked()
                    false
                }
            }
        }

        fun sendLine(cmd: String): Boolean {
            if (!ensureConnected()) return false
            synchronized(lock) {
                val o = out ?: return false
                return try {
                    val bytes = "$cmd\n".toByteArray(StandardCharsets.UTF_8)
                    writePacket(o, A_WRTE, localId, remoteId, bytes)
                    true
                } catch (_: Exception) {
                    closeLocked()
                    false
                }
            }
        }

        fun close() {
            synchronized(lock) { closeLocked() }
        }

        private fun closeLocked() {
            connected = false
            runCatching { socket?.close() }
            socket = null
            input = null
            out = null
            remoteId = 0
        }
    }

    fun getScreenSize(host: String): Pair<Int, Int> {
        val r = runShell(host, "wm size", timeoutMs = 2500)
        if (r.ok) {
            val match = Regex("(\\d{3,4})x(\\d{3,4})").findAll(r.output).lastOrNull()
            if (match != null) {
                val w = match.groupValues[1].toIntOrNull()
                val h = match.groupValues[2].toIntOrNull()
                if (w != null && h != null && w >= 640 && h >= 480) return w to h
            }
        }
        return 1920 to 1080
    }

    fun sendKey(host: String, keyCode: Int): Result = runShell(host, "input keyevent $keyCode")

    fun sendText(host: String, text: String): Result {
        val escaped = text.replace(" ", "%s").replace("'", "").replace("\"", "").replace("&", "").replace(";", "")
        return runShell(host, "input text '$escaped'")
    }

    fun disableApp(host: String, pkg: String): Result = runShell(host, "pm disable-user --user 0 $pkg")
    fun enableApp(host: String, pkg: String): Result = runShell(host, "pm enable --user 0 $pkg")
    fun uninstallApp(host: String, pkg: String): Result = runShell(host, "pm uninstall --user 0 $pkg")

    private data class Packet(val cmd: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    private fun writePacket(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        var checksum = 0
        for (b in payload) checksum += (b.toInt() and 0xFF)
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(cmd)
        header.putInt(arg0)
        header.putInt(arg1)
        header.putInt(payload.size)
        header.putInt(checksum)
        header.putInt(cmd.inv())
        out.write(header.array())
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }

    private fun readPacket(input: DataInputStream): Packet? {
        val hdr = ByteArray(24)
        return try {
            input.readFully(hdr)
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = bb.int
            val arg0 = bb.int
            val arg1 = bb.int
            val len = bb.int
            bb.int
            bb.int
            val payload = if (len in 1..65536) {
                ByteArray(len).also { input.readFully(it) }
            } else {
                ByteArray(0)
            }
            Packet(cmd, arg0, arg1, payload)
        } catch (_: Exception) {
            null
        }
    }
}
