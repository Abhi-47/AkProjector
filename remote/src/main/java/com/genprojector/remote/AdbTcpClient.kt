package com.genprojector.remote

import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Minimal pure-Kotlin ADB-over-TCP client (port 5555) for userdebug projectors (e.g. Hi3751V350)
 * where adbd accepts unauthenticated shell connections without RSA pairing.
 * Enables real system-wide D-pad/Volume/Back/Home/Text injection into any app (VLC, YouTube,
 * Netflix, Settings) and 1-tap silent app disable/enable/uninstall from the phone remote.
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
                sock.connect(InetSocketAddress(host, port), timeoutMs)
                sock.soTimeout = timeoutMs
                val input = DataInputStream(sock.getInputStream())
                val out = sock.getOutputStream()

                // CNXN handshake
                val banner = "host::genprojector-remote\u0000".toByteArray(StandardCharsets.UTF_8)
                writePacket(out, A_CNXN, A_VERSION, MAX_DATA, banner)
                val cnxn = readPacket(input) ?: return Result(false, "No CNXN response")
                if (cnxn.cmd == A_AUTH) {
                    return Result(false, "Projector ADB requires RSA auth (use launcher actions)")
                }
                if (cnxn.cmd != A_CNXN) {
                    return Result(false, "Unexpected ADB cmd: ${cnxn.cmd}")
                }

                // OPEN shell:<cmd>
                val localId = 1
                val dest = "shell:$command\u0000".toByteArray(StandardCharsets.UTF_8)
                writePacket(out, A_OPEN, localId, 0, dest)

                val sb = StringBuilder()
                var remoteId = 0
                while (true) {
                    val pkt = readPacket(input) ?: break
                    when (pkt.cmd) {
                        A_OKAY -> {
                            if (remoteId == 0) remoteId = pkt.arg0
                        }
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
            bb.int // checksum
            bb.int // magic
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
