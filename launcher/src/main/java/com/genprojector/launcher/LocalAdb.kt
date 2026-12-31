package com.genprojector.launcher

import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin localhost ADB-TCP helper (127.0.0.1:5555) for userdebug projectors (Hi3751V350)
 * so GenProjector can safely auto-start BtRelay's uid=2000 ShellCaptureMain daemon AFTER boot
 * completes — without touching /system, nlprovision, or init scripts.
 */
object LocalAdb {
    private const val A_CNXN = 0x4e584e43
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_AUTH = 0x48545541
    private const val A_VERSION = 0x01000000
    private const val MAX_DATA = 4096

    const val BTRELAY_PKG = "com.btrelay.sender"
    private const val BTRELAY_PID_FILE = "/data/local/tmp/btrelay_shell.pid"
    private const val BTRELAY_STATUS_FILE = "/data/local/tmp/btrelay_shell_status.txt"
    private const val BTRELAY_LOG_FILE = "/data/local/tmp/btrelay_shell.log"

    data class Result(val ok: Boolean, val output: String)

    fun runShell(command: String, timeoutMs: Int = 5000): Result {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", 5555), timeoutMs)
                sock.soTimeout = timeoutMs
                val input = DataInputStream(sock.getInputStream())
                val out = sock.getOutputStream()

                val banner = "host::genprojector-local\u0000".toByteArray(StandardCharsets.UTF_8)
                writePacket(out, A_CNXN, A_VERSION, MAX_DATA, banner)
                val cnxn = readPacket(input) ?: return Result(false, "no cnxn")
                if (cnxn.cmd == A_AUTH) return Result(false, "adb auth required")
                if (cnxn.cmd != A_CNXN) return Result(false, "bad cnxn")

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
            Result(false, e.message ?: "err")
        }
    }

    fun isBtRelayRunning(): Boolean {
        return runCatching {
            val pid = File(BTRELAY_PID_FILE).takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull()
            if (pid != null && pid > 1) {
                val cmdline = File("/proc/$pid/cmdline")
                if (cmdline.exists()) {
                    val txt = cmdline.readText()
                    if (txt.contains("ShellCaptureMain")) return true
                }
            }
            val res = runShell(
                "if [ -f $BTRELAY_PID_FILE ]; then P=\$(cat $BTRELAY_PID_FILE); " +
                    "if [ -n \"\$P\" ] && grep -qa ShellCaptureMain /proc/\$P/cmdline 2>/dev/null; then echo RUN; else echo STOP; fi; " +
                    "else echo STOP; fi",
                timeoutMs = 2500
            )
            res.ok && res.output.contains("RUN")
        }.getOrDefault(false)
    }

    fun getBtRelayStatus(): String {
        val local = runCatching {
            File(BTRELAY_STATUS_FILE).takeIf { it.exists() }?.readText()?.trim()
        }.getOrNull()
        if (!local.isNullOrBlank()) return local
        val res = runShell("cat $BTRELAY_STATUS_FILE 2>/dev/null || echo STOPPED", timeoutMs = 2500)
        return if (res.ok && res.output.isNotBlank()) res.output else "STOPPED"
    }

    fun ensureBtRelayRunning(): Result {
        if (isBtRelayRunning()) return Result(true, "already running")
        val cmd = "APK=\$(pm path $BTRELAY_PKG | head -n1 | cut -d: -f2); " +
            "if [ -z \"\$APK\" ]; then echo NO_APK; exit 1; fi; " +
            "CLASSPATH=\"\$APK\" nohup app_process /system/bin com.btrelay.sender.ShellCaptureMain " +
            ">$BTRELAY_LOG_FILE 2>&1 </dev/null & echo STARTED"
        return runShell(cmd, timeoutMs = 6000)
    }

    fun stopBtRelay(): Result {
        val cmd = "if [ -f $BTRELAY_PID_FILE ]; then P=\$(cat $BTRELAY_PID_FILE); " +
            "if [ -n \"\$P\" ] && grep -qa ShellCaptureMain /proc/\$P/cmdline 2>/dev/null; then kill \$P; fi; fi; " +
            "rm -f $BTRELAY_PID_FILE; echo STOPPED > $BTRELAY_STATUS_FILE; echo STOPPED"
        return runShell(cmd, timeoutMs = 4000)
    }

    /**
     * Safely stops idle heavy apps before launching YouTube (TizenTube Cobalt) / VLC / Netflix / GenCast
     * to free RAM on 972 MB projectors. Never touches nlprovision, overseaslauncher, BtRelay, or HiRMService.
     */
    fun boostForVideoApp(keepPkg: String): Result {
        val candidates = listOf(
            "com.android.vending",
            "com.google.android.youtube.tv",
            "com.netflix.mediaclient",
            "com.hisilicon.higallery",
            "com.hisilicon.android.music",
            "com.newlink.filemanager",
            "com.gencast.receiver"
        ).filter { it != keepPkg }
        val stopCmds = candidates.joinToString("; ") { "am force-stop $it" }
        return runShell("$stopCmds; am kill-all; echo BOOSTED", timeoutMs = 5000)
    }

    fun disablePackageSafe(pkg: String): Result {
        val protected = setOf(
            "com.newlink.nlprovision",
            "com.newlink.overseaslauncher",
            "com.genprojector.launcher",
            "com.hisilicon.rmservice",
            "com.android.packageinstaller"
        )
        if (pkg in protected || pkg.isBlank()) return Result(false, "protected package")
        return runShell("pm disable-user --user 0 $pkg", timeoutMs = 4000)
    }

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
            val payload = if (len in 1..65536) ByteArray(len).also { input.readFully(it) } else ByteArray(0)
            Packet(cmd, arg0, arg1, payload)
        } catch (_: Exception) {
            null
        }
    }
}
