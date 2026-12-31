package com.akprojector.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ultra-low-latency floating vector mouse cursor overlay controlled over UDP :8767
 * by AkProjector-Remote's Trackpad tab. Renders a crisp arrow pointer + cyan click ripple
 * above every app (SmartTube, YouTube, VLC, Netflix, Settings, Home) on Android 12 projectors
 * where `input mouse motionevent MOVE` does not display a hardware pointer.
 *
 * Commands (1-line ASCII):
 *   M <x> <y>  -> move arrow tip to (x, y), show overlay, reset 6s auto-hide timer
 *   C <x> <y>  -> trigger cyan click ripple at (x, y)
 *   H          -> hide cursor immediately
 */
class CursorOverlay(private val context: Context) {
    companion object {
        const val CURSOR_PORT = 8767
        private const val AUTO_HIDE_MS = 6000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private var wm: WindowManager? = null
    private var cursorView: CursorArrowView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false

    private val hideRunnable = Runnable { hideInternal() }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        Thread({ runUdpLoop() }, "AkProjCursorUdp").apply { isDaemon = true; start() }
    }

    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        mainHandler.removeCallbacks(hideRunnable)
        mainHandler.post { detachInternal() }
    }

    private fun runUdpLoop() {
        try {
            val sock = DatagramSocket(null).apply {
                reuseAddress = true
                receiveBufferSize = 8 * 1024
                bind(InetSocketAddress(CURSOR_PORT))
            }
            socket = sock
            val buf = ByteArray(128)
            val pkt = DatagramPacket(buf, buf.size)
            while (running.get()) {
                pkt.length = buf.size
                sock.receive(pkt)
                val msg = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8).trim()
                if (msg.isEmpty()) continue
                val parts = msg.split(' ')
                when (parts[0]) {
                    "M" -> {
                        val x = parts.getOrNull(1)?.toFloatOrNull()?.toInt() ?: continue
                        val y = parts.getOrNull(2)?.toFloatOrNull()?.toInt() ?: continue
                        mainHandler.post { moveInternal(x, y) }
                    }
                    "C" -> {
                        val x = parts.getOrNull(1)?.toFloatOrNull()?.toInt() ?: continue
                        val y = parts.getOrNull(2)?.toFloatOrNull()?.toInt() ?: continue
                        mainHandler.post { clickInternal(x, y) }
                        // Execute the real click directly on the projector via localhost ADB (:5555)
                        // so taps are 100% reliable without fragile phone-side persistent shell pipes.
                        Thread({
                            runCatching { LocalAdb.runShell("input tap $x $y", timeoutMs = 2000) }
                        }, "AkProjTap").start()
                    }
                    "H" -> mainHandler.post { hideInternal() }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { socket?.close() }
            socket = null
        }
    }

    private fun ensureAttached(): Boolean {
        if (attached && cursorView != null) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            return false
        }
        val windowManager = wm ?: return false
        return runCatching {
            val sizePx = (64 * context.resources.displayMetrics.density).toInt().coerceIn(56, 128)
            val view = CursorArrowView(context)
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val lp = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 600
                y = 400
            }
            windowManager.addView(view, lp)
            cursorView = view
            layoutParams = lp
            attached = true
            true
        }.getOrDefault(false)
    }

    private fun moveInternal(x: Int, y: Int) {
        if (!ensureAttached()) return
        val lp = layoutParams ?: return
        val view = cursorView ?: return
        // Anchor arrow tip (8, 8) exactly at (x, y) and clamp to display bounds
        val dm = context.resources.displayMetrics
        val cx = x.coerceIn(0, (dm.widthPixels - 1).coerceAtLeast(1))
        val cy = y.coerceIn(0, (dm.heightPixels - 1).coerceAtLeast(1))
        val tipOff = view.tipOffsetPx
        lp.x = cx - tipOff
        lp.y = cy - tipOff
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
        runCatching { wm?.updateViewLayout(view, lp) }
        mainHandler.removeCallbacks(hideRunnable)
        mainHandler.postDelayed(hideRunnable, AUTO_HIDE_MS)
    }

    private fun clickInternal(x: Int, y: Int) {
        moveInternal(x, y)
        cursorView?.triggerRipple()
    }

    private fun hideInternal() {
        cursorView?.visibility = View.GONE
    }

    private fun detachInternal() {
        mainHandler.removeCallbacks(hideRunnable)
        if (attached && cursorView != null) {
            runCatching { wm?.removeView(cursorView) }
        }
        attached = false
        cursorView = null
        layoutParams = null
    }

    private class CursorArrowView(context: Context) : View(context) {
        val tipOffsetPx: Int = (8f * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
        private var rippleRadius = 0f
        private var rippleAlpha = 0

        private val arrowPath = Path()
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 0, 0, 0)
            style = Paint.Style.FILL
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * context.resources.displayMetrics.density.coerceAtLeast(1f)
            strokeJoin = Paint.Join.ROUND
        }
        private val tipGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.FILL
        }
        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 3f * context.resources.displayMetrics.density.coerceAtLeast(1f)
        }

        init {
            val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val tx = tipOffsetPx.toFloat()
            val ty = tipOffsetPx.toFloat()
            arrowPath.moveTo(tx, ty)
            arrowPath.lineTo(tx, ty + 28f * d)
            arrowPath.lineTo(tx + 7.5f * d, ty + 21f * d)
            arrowPath.lineTo(tx + 12.5f * d, ty + 31.5f * d)
            arrowPath.lineTo(tx + 17f * d, ty + 29.2f * d)
            arrowPath.lineTo(tx + 12f * d, ty + 18.8f * d)
            arrowPath.lineTo(tx + 21.5f * d, ty + 18.5f * d)
            arrowPath.close()
        }

        fun triggerRipple() {
            val maxR = tipOffsetPx * 2.6f + 16f
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    rippleRadius = maxR * t
                    rippleAlpha = ((1f - t) * 230).toInt().coerceIn(0, 255)
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val tip = tipOffsetPx.toFloat()
            if (rippleAlpha > 0) {
                ripplePaint.alpha = rippleAlpha
                canvas.drawCircle(tip, tip, rippleRadius, ripplePaint)
            }
            canvas.save()
            canvas.translate(2f, 2.5f)
            canvas.drawPath(arrowPath, shadowPaint)
            canvas.restore()
            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)
            canvas.drawCircle(tip, tip, 2.8f, tipGlow)
        }
    }
}
