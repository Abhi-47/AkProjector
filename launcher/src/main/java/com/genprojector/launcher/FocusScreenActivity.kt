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
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Crisp high-contrast Manual Focus screen shown first on projector startup (optional toggle).
 * Draws a razor-sharp geometric calibration target (concentric rings, fine lines, corner grids)
 * so you can dial focus manually by eye or launch the projector's hardware focus motor screen.
 */
class FocusScreenActivity : Activity() {

    private lateinit var startupToggleBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        root.addView(FocusPatternView(this))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 10, 14, 22))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
            }
        }

        val hwFocusBtn = makePillButton("Open Focus Motor", "#0284C7", "#38BDF8") {
            openHardwareFocus()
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

        val lp = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply { marginEnd = dp(10) } }
        bar.addView(hwFocusBtn, lp())
        bar.addView(doneBtn, lp())
        bar.addView(startupToggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))

        root.addView(
            bar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(24) }
        )

        setContentView(root)
        doneBtn.requestFocus()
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

    private fun openHardwareFocus() {
        val tried = runCatching {
            startActivity(
                Intent().setComponent(ComponentName("com.zhiying.settings", "com.zhiying.settings.dlpsetting.FocusActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
        if (!tried) {
            runCatching {
                startActivity(Intent("com.zhiying.FOCUS_PICTURE").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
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
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val thinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(130, 255, 255, 255)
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
            color = Color.parseColor("#94A3B8")
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f

            // Subtle fine calibration grid
            val step = (minOf(w, h) / 14f).coerceAtLeast(32f)
            var gx = cx % step
            while (gx < w) {
                canvas.drawLine(gx, 0f, gx, h, thinPaint)
                gx += step
            }
            var gy = cy % step
            while (gy < h) {
                canvas.drawLine(0f, gy, w, gy, thinPaint)
                gy += step
            }

            // Outer frame
            val pad = 28f
            canvas.drawRect(pad, pad, w - pad, h - pad, linePaint)

            // Center crosshairs
            canvas.drawLine(cx, pad, cx, h - pad, accentPaint)
            canvas.drawLine(pad, cy, w - pad, cy, accentPaint)

            // Concentric sharpness rings
            val baseR = minOf(w, h) * 0.08f
            for (i in 1..4) {
                canvas.drawCircle(cx, cy, baseR * i, if (i % 2 == 0) accentPaint else linePaint)
            }

            // Corner sharpness targets
            val cr = minOf(w, h) * 0.075f
            val corners = arrayOf(
                pad + cr * 1.4f to pad + cr * 1.4f,
                w - pad - cr * 1.4f to pad + cr * 1.4f,
                pad + cr * 1.4f to h - pad - cr * 1.4f,
                w - pad - cr * 1.4f to h - pad - cr * 1.4f
            )
            for ((tx, ty) in corners) {
                canvas.drawCircle(tx, ty, cr, linePaint)
                canvas.drawCircle(tx, ty, cr * 0.55f, accentPaint)
                canvas.drawLine(tx - cr, ty, tx + cr, ty, thinPaint)
                canvas.drawLine(tx, ty - cr, tx, ty + cr, thinPaint)
            }

            // High-frequency text sharpness test
            textPaint.textSize = (h * 0.055f).coerceIn(22f, 52f)
            canvas.drawText("MANUAL FOCUS", cx, cy - baseR * 0.45f, textPaint)
            subPaint.textSize = (h * 0.025f).coerceIn(12f, 22f)
            canvas.drawText("Adjust focus until lines & letters look razor sharp", cx, cy + baseR * 0.65f, subPaint)
        }
    }
}
