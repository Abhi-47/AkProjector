package com.genprojector.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * Crisp high-contrast Manual Focus screen shown first on projector startup (optional toggle).
 * Tailored for manual-focus-ring projectors (no motor): renders razor-sharp calibration images
 * (Pro Focus Chart / Fine Grid / High-Contrast Photo / Custom Uploaded Image) so every corner
 * and center can be dialed perfectly sharp by eye.
 */
class FocusScreenActivity : Activity() {

    private lateinit var customImageView: ImageView
    private lateinit var patternView: FocusPatternView
    private lateinit var startupToggleBtn: Button
    private lateinit var modeBtn: Button
    private var patternIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        customImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        root.addView(customImageView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        patternView = FocusPatternView(this)
        root.addView(patternView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(218, 8, 12, 20))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
            }
        }

        modeBtn = makePillButton("Pattern: Focus Chart", "#0284C7", "#38BDF8") {
            cyclePattern()
        }
        val doneBtn = makePillButton("Done → Home", "#059669", "#34D399") {
            finishToHome()
        }
        startupToggleBtn = makePillButton(startupLabel(), "#1E293B", "#334155") {
            val prefs = getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
            val next = !prefs.getBoolean(HomeActivity.PREF_STARTUP_FOCUS, true)
            prefs.edit().putBoolean(HomeActivity.PREF_STARTUP_FOCUS, next).apply()
            startupToggleBtn.text = startupLabel()
        }

        val lp = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(10) } }
        bar.addView(modeBtn, lp())
        bar.addView(doneBtn, lp())
        bar.addView(startupToggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))

        root.addView(
            bar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(20) }
        )

        setContentView(root)
        // Prefer user's custom uploaded focus image if present, else high-contrast Focus Chart.
        val savedPattern = getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
            .getInt(HomeActivity.PREF_FOCUS_PATTERN, 0)
        patternIndex = savedPattern
        applyPattern()
        doneBtn.requestFocus()
    }

    private fun cyclePattern() {
        patternIndex = (patternIndex + 1) % 3
        getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
            .edit().putInt(HomeActivity.PREF_FOCUS_PATTERN, patternIndex).apply()
        applyPattern()
    }

    private fun applyPattern() {
        val customFile = File(filesDir, "custom_focus.jpg")
        when (patternIndex) {
            1 -> {
                // High-contrast sharp mountain photo + fine crosshair overlay for natural lens focusing.
                customImageView.setImageResource(R.drawable.wp_alpine)
                customImageView.visibility = View.VISIBLE
                patternView.mode = 1
                patternView.visibility = View.VISIBLE
                modeBtn.text = "Pattern: Sharp Photo"
            }
            2 -> {
                if (customFile.exists()) {
                    val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(customFile.absolutePath) }.getOrNull()
                    if (bmp != null) {
                        customImageView.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, bmp))
                        customImageView.visibility = View.VISIBLE
                        patternView.visibility = View.GONE
                        modeBtn.text = "Pattern: Custom Image"
                        return
                    }
                }
                // High-contrast fine checkerboard / Siemens star resolution test
                customImageView.visibility = View.GONE
                patternView.mode = 2
                patternView.visibility = View.VISIBLE
                modeBtn.text = "Pattern: Color Bars"
            }
            else -> {
                // Default: full Siemens star + resolution wedges + corner sharpness chart
                customImageView.visibility = View.GONE
                patternView.mode = 0
                patternView.visibility = View.VISIBLE
                modeBtn.text = "Pattern: Focus Chart"
            }
        }
        patternView.invalidate()
    }

    override fun onBackPressed() {
        finishToHome()
    }

    private fun finishToHome() {
        finish()
    }

    private fun startupLabel(): String {
        val enabled = getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
            .getBoolean(HomeActivity.PREF_STARTUP_FOCUS, true)
        return if (enabled) "Startup Focus: ON" else "Startup Focus: OFF"
    }

    private fun makePillButton(label: String, normalHex: String, focusHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(18), 0, dp(18), 0)
            isFocusable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(Color.parseColor(focusHex))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(3), Color.parseColor("#FDE047"))
                })
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(Color.parseColor(normalHex))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.argb(80, 255, 255, 255))
                })
            }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private class FocusPatternView(context: Context) : View(context) {
        var mode: Int = 0

        private val bgPaint = Paint().apply { color = Color.parseColor("#111318") }
        private val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val blackFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val thinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }

        private fun drawSiemensStar(canvas: Canvas, cx: Float, cy: Float, radius: Float, spokes: Int = 24) {
            val stepDeg = 360f / spokes
            val rect = android.graphics.RectF(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawCircle(cx, cy, radius + 3f, whiteFill)
            for (i in 0 until spokes) {
                canvas.drawArc(rect, i * stepDeg, stepDeg, true, if (i % 2 == 0) blackFill else whiteFill)
            }
            canvas.drawCircle(cx, cy, radius * 0.08f, accentPaint)
        }

        private fun drawResolutionBars(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, vertical: Boolean) {
            var pos = 0f
            var thick = 6f
            var drawWhite = true
            val limit = if (vertical) w else h
            while (pos + thick < limit) {
                val p = if (drawWhite) whiteFill else blackFill
                if (vertical) {
                    canvas.drawRect(x + pos, y, x + pos + thick, y + h, p)
                } else {
                    canvas.drawRect(x, y + pos, x + w, y + pos + thick, p)
                }
                pos += thick
                thick = (thick * 0.90f).coerceAtLeast(1.5f)
                drawWhite = !drawWhite
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f

            if (mode == 1) {
                // Minimal crisp overlay on top of the high-res Alpine Lake photo
                val cr = minOf(w, h) * 0.06f
                canvas.drawCircle(cx, cy, cr, accentPaint)
                canvas.drawLine(cx - cr * 1.4f, cy, cx + cr * 1.4f, cy, linePaint)
                canvas.drawLine(cx, cy - cr * 1.4f, cx, cy + cr * 1.4f, linePaint)
                textPaint.textSize = (h * 0.028f).coerceIn(14f, 24f)
                textPaint.setShadowLayer(6f, 0f, 2f, Color.BLACK)
                canvas.drawText("Turn projector focus ring until trees & peaks look crisp", cx, 44f, textPaint)
                textPaint.clearShadowLayer()
                return
            }

            if (mode == 2) {
                // SMPTE-inspired color + grayscale sharpness bars for color/focus calibration
                val barColors = intArrayOf(
                    Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN,
                    Color.MAGENTA, Color.RED, Color.BLUE, Color.BLACK
                )
                val bw = w / barColors.size
                val barPaint = Paint()
                barColors.forEachIndexed { idx, col ->
                    barPaint.color = col
                    canvas.drawRect(idx * bw, 0f, (idx + 1) * bw + 1f, h * 0.68f, barPaint)
                }
                val graySteps = 12
                val gw = w / graySteps
                for (i in 0 until graySteps) {
                    val v = (i * 255) / (graySteps - 1)
                    barPaint.color = Color.rgb(v, v, v)
                    canvas.drawRect(i * gw, h * 0.68f, (i + 1) * gw + 1f, h, barPaint)
                }
                drawSiemensStar(canvas, cx, h * 0.36f, minOf(w, h) * 0.14f, 32)
                return
            }

            // Default Pro Manual Focus Chart (Siemens stars + resolution wedges + corner targets + micro-text)
            canvas.drawRect(0f, 0f, w, h, bgPaint)

            val pad = 22f
            val step = (minOf(w, h) / 14f).coerceAtLeast(36f)
            var gx = cx % step
            while (gx < w) { canvas.drawLine(gx, pad, gx, h - pad, thinPaint); gx += step }
            var gy = cy % step
            while (gy < h) { canvas.drawLine(pad, gy, w - pad, gy, thinPaint); gy += step }

            canvas.drawRect(pad, pad, w - pad, h - pad, linePaint)
            canvas.drawLine(cx, pad, cx, h - pad, accentPaint)
            canvas.drawLine(pad, cy, w - pad, cy, accentPaint)

            // Center + 4 corner Siemens stars (best visual indicator of optical focus!)
            val centerR = minOf(w, h) * 0.16f
            val cornerR = minOf(w, h) * 0.095f
            drawSiemensStar(canvas, cx, cy, centerR, 36)
            val cornerOffX = pad + cornerR * 1.45f
            val cornerOffY = pad + cornerR * 1.35f
            drawSiemensStar(canvas, cornerOffX, cornerOffY, cornerR, 24)
            drawSiemensStar(canvas, w - cornerOffX, cornerOffY, cornerR, 24)
            drawSiemensStar(canvas, cornerOffX, h - cornerOffY, cornerR, 24)
            drawSiemensStar(canvas, w - cornerOffX, h - cornerOffY, cornerR, 24)

            // Horizontal & vertical line-pair resolution wedges
            val rw = w * 0.14f
            val rh = h * 0.09f
            drawResolutionBars(canvas, cx - rw / 2f, pad + 26f, rw, rh, vertical = true)
            drawResolutionBars(canvas, pad + 32f, cy - rh / 2f, rw * 0.72f, rh, vertical = false)
            drawResolutionBars(canvas, w - pad - 32f - rw * 0.72f, cy - rh / 2f, rw * 0.72f, rh, vertical = false)

            // Crisp micro-text sharpness strip above center star
            textPaint.textSize = (h * 0.032f).coerceIn(14f, 28f)
            canvas.drawText("MANUAL FOCUS  •  H I M W E 8 3 0", cx, cy - centerR - 18f, textPaint)
            subPaint.textSize = (h * 0.02f).coerceIn(10f, 18f)
            canvas.drawText("ABCDEFGHIJKLMNOPQRSTUVWXYZ  0123456789  abcdefghijklmnopqrstuvwxyz", cx, cy + centerR + 28f, subPaint)
        }
    }
}
