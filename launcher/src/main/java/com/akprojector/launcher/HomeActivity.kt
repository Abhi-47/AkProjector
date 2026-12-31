package com.akprojector.launcher

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * AkProjector v2.1.0 — tvOS 26 Liquid Glass Edition
 *
 * Inspired by Apache-2.0 techgenius1/tvOS-Launcher (see THIRD_PARTY_TVOS_LICENSE.txt).
 * Pure Android Framework (zero Compose/AndroidX runtime overhead) tailored for 972 MB projectors:
 *  - Layered depth-effect wallpapers (Night / Golden) with giant translucent glass clock behind peaks
 *  - Centered concentric Liquid Glass bottom dock with rounded-square icons & floating tooltip
 *  - Slide-in frosted Control Center (Wi-Fi, Bluetooth, RAM Cleaner, BtRelay Start/Stop, Focus, Boost YouTube, HDMI, Settings)
 *  - Hold OK or press Menu on ANY app tile to Uninstall / Disable / App Info
 *  - Releases wallpaper bitmaps in onStop() & boosts RAM before launching TizenTube Cobalt / YouTube / VLC / Netflix
 *  - Preserves FocusScreenActivity, RemoteServer (:8765), UDP beacon (:8766), CursorOverlay (:8767), HomeRedirectService & safe BtRelay auto-start
 */
class HomeActivity : Activity(), RemoteServer.Callbacks {

    companion object {
        const val PREFS = "akproj_prefs"
        const val PREF_WALLPAPER = "wallpaper_id"
        const val PREF_STARTUP_FOCUS = "startup_focus"
        const val PREF_FOCUS_PATTERN = "focus_pattern"
        const val PREF_BTRELAY_AUTOSTART = "btrelay_autostart"
        const val PREF_AUTO_HOME = "auto_home_on_boot"

        private val VIDEO_APPS = setOf(
            "io.gh.reisxd.tizentube.cobalt",
            "com.google.android.youtube.tv",
            "com.netflix.mediaclient",
            "org.videolan.vlc",
            "com.akcast.receiver",
            "org.smarttube.stable"
        )
        private val PROTECTED_APPS = setOf(
            "com.newlink.nlprovision",
            "com.newlink.overseaslauncher",
            "com.hisilicon.rmservice",
            "com.android.packageinstaller"
        )
        private val SCENES = listOf("night", "golden", "alpine", "silk", "dark")
    }

    private data class AppEntry(
        val label: String,
        val pkg: String,
        val cls: String,
        val icon: Drawable?,
        val banner: Drawable?,
        val isSystem: Boolean,
        val priority: Int
    )

    private lateinit var wallpaperBgView: ImageView
    private lateinit var wallpaperFgView: ImageView
    private lateinit var greetingText: TextView
    private lateinit var heroClock: TextClock
    private lateinit var focusedTooltip: TextView
    private lateinit var dockRow: LinearLayout
    private lateinit var controlCenterOverlay: FrameLayout
    private lateinit var ccWifiSub: TextView
    private lateinit var ccMemSub: TextView
    private lateinit var ccMemBar: ProgressBar
    private lateinit var ccBtRelaySub: TextView
    private lateinit var ccBtRelayTile: LinearLayout
    private lateinit var ccSceneSub: TextView
    private lateinit var ccFocusSub: TextView
    private lateinit var drawerOverlay: FrameLayout
    private lateinit var drawerGrid: GridLayout
    private lateinit var appActionOverlay: FrameLayout
    private lateinit var appActionTitle: TextView
    private lateinit var appActionSub: TextView
    private lateinit var appActionList: LinearLayout

    private var remoteServer: RemoteServer? = null
    private var cursorOverlay: CursorOverlay? = null
    private var startupFocusShown = false
    private var cachedApps: List<AppEntry> = emptyList()
    private var selectedActionApp: AppEntry? = null
    private var ccBtRelaySubColorHex: String = "#94A3B8"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())

        remoteServer = RemoteServer(this, this).also { it.start() }
        cursorOverlay = CursorOverlay(applicationContext).also { it.start() }

        // Safely auto-start BtRelay uid=2000 capture daemon on a background thread (zero boot risk).
        if (getBtRelayAutoStart()) {
            Thread({ runCatching { LocalAdb.ensureBtRelayRunning() } }, "AkProjBtStart").start()
        }

        val showFocusOnStart = getStartupFocus()
        if (savedInstanceState == null && showFocusOnStart && !startupFocusShown) {
            startupFocusShown = true
            startActivity(Intent(this, FocusScreenActivity::class.java))
        }
    }

    override fun onStart() {
        super.onStart()
        applyWallpaper()
        updateGreeting()
        loadAppsAndRenderDock()
    }

    override fun onResume() {
        super.onResume()
        updateGreeting()
        refreshControlCenterStatsAsync()
        if (controlCenterOverlay.visibility != View.VISIBLE &&
            drawerOverlay.visibility != View.VISIBLE &&
            appActionOverlay.visibility != View.VISIBLE
        ) {
            dockRow.getChildAt(0)?.requestFocus()
        }
    }

    override fun onStop() {
        // Free wallpaper bitmaps while YouTube (TizenTube Cobalt) / VLC / Netflix / AkCast is playing!
        wallpaperBgView.setImageDrawable(null)
        wallpaperFgView.setImageDrawable(null)
        super.onStop()
    }

    override fun onDestroy() {
        cursorOverlay?.stop()
        cursorOverlay = null
        remoteServer?.stop()
        remoteServer = null
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            wallpaperBgView.setImageDrawable(null)
            wallpaperFgView.setImageDrawable(null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            appActionOverlay.visibility == View.VISIBLE -> {
                appActionOverlay.visibility = View.GONE
                dockRow.getChildAt(0)?.requestFocus()
            }
            controlCenterOverlay.visibility == View.VISIBLE -> {
                controlCenterOverlay.visibility = View.GONE
                dockRow.getChildAt(0)?.requestFocus()
            }
            drawerOverlay.visibility == View.VISIBLE -> {
                drawerOverlay.visibility = View.GONE
                dockRow.getChildAt(0)?.requestFocus()
            }
        }
    }

    private fun buildUi(): FrameLayout {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#060A12"))
        }

        // Layer 1: Full-bleed scenic wallpaper background
        wallpaperBgView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        root.addView(wallpaperBgView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Gentle atmospheric scrim for crisp contrast on bright scenes
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(110, 5, 9, 18),
                    Color.argb(15, 5, 9, 18),
                    Color.argb(40, 5, 9, 18),
                    Color.argb(155, 4, 8, 16)
                )
            )
        }, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 2: Centered tvOS 26 Depth Clock (sits BEHIND the mountain peak foreground cutout!)
        val clockLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(56), 0, 0)
        }
        greetingText = TextView(this).apply {
            text = ""
            setTextColor(Color.argb(235, 241, 245, 249))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setShadowLayer(8f, 0f, 2f, Color.argb(160, 0, 0, 0))
            gravity = Gravity.CENTER
        }
        heroClock = TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            setTextColor(Color.argb(228, 255, 255, 255))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 124f)
            letterSpacing = -0.04f
            includeFontPadding = false
            setShadowLayer(16f, 0f, 6f, Color.argb(95, 0, 0, 0))
        }
        clockLayer.addView(greetingText)
        clockLayer.addView(heroClock, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(-6) })
        root.addView(clockLayer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        ))

        // Layer 3: Foreground depth mountain cutout (only visible on Night / Golden tvOS scenes!)
        wallpaperFgView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        root.addView(wallpaperFgView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 4: Minimal top-right Control Center toggle button (exact tvOS 26 style)
        val ccBtn = TextView(this).apply {
            text = "≡"
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(245, 255, 255, 255))
                    setStroke(dp(2), Color.parseColor("#38BDF8"))
                })
                addState(intArrayOf(), GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(120, 15, 23, 42))
                    setStroke(dp(1), Color.argb(95, 255, 255, 255))
                })
            }
            setOnFocusChangeListener { v, focused ->
                (v as TextView).setTextColor(if (focused) Color.parseColor("#0F172A") else Color.WHITE)
                v.scaleX = if (focused) 1.1f else 1f
                v.scaleY = if (focused) 1.1f else 1f
            }
            setOnClickListener { openControlCenter() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP && isOkKey(keyCode)) {
                    openControlCenter()
                    true
                } else false
            }
        }
        root.addView(ccBtn, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(24)
            marginEnd = dp(30)
        })

        // Layer 5: Floating Tooltip + Concentric Liquid Glass Bottom Dock
        val dockWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        focusedTooltip = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.argb(175, 10, 16, 28))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.argb(65, 255, 255, 255))
            }
        }
        dockWrap.addView(focusedTooltip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        val dockShell = FrameLayout(this).apply {
            setPadding(dp(18), dp(14), dp(18), dp(14))
            clipChildren = false
            clipToPadding = false
            background = GradientDrawable().apply {
                setColor(Color.argb(130, 18, 25, 38))
                cornerRadius = dp(32).toFloat()
                setStroke(dp(1), Color.argb(105, 255, 255, 255))
            }
        }
        dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        dockShell.addView(dockRow)
        dockWrap.addView(dockShell, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        root.addView(dockWrap, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(24) })

        // Layer 6: Slide-in tvOS Liquid Glass Control Center Overlay
        controlCenterOverlay = buildControlCenterOverlay()
        controlCenterOverlay.visibility = View.GONE
        root.addView(controlCenterOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 7: All Apps Frosted Glass Popup
        drawerOverlay = buildAllAppsOverlay()
        drawerOverlay.visibility = View.GONE
        root.addView(drawerOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Layer 8: App Action Menu (Open / Remove / App Info / Cancel)
        appActionOverlay = buildAppActionOverlay()
        appActionOverlay.visibility = View.GONE
        root.addView(appActionOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        return root
    }

    private fun buildControlCenterOverlay(): FrameLayout {
        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(175, 4, 8, 16))
            isClickable = true
            setOnClickListener {
                visibility = View.GONE
                dockRow.getChildAt(0)?.requestFocus()
            }
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 18, 25, 40))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
            }
        }

        val header = TextView(this).apply {
            text = "Control Center"
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding(dp(6), 0, 0, dp(12))
        }
        panel.addView(header)

        // Row 1: Wi-Fi + Bluetooth
        val row1 = ccRow()
        val (wifiTile, wifiSub) = makeCcPillTile("Wi-Fi", "${RemoteServer.getLocalIpv4()}:${RemoteServer.HTTP_PORT}", Color.parseColor("#0EA5E9")) {
            safeStart(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
        ccWifiSub = wifiSub
        val (btTile, _) = makeCcPillTile("Bluetooth", "Manage devices", Color.parseColor("#6366F1")) {
            safeStart(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
        row1.addView(wifiTile, ccTileLp(true))
        row1.addView(btTile, ccTileLp(false))
        panel.addView(row1)

        // Row 2: Memory Cleaner + BtRelay Audio
        val row2 = ccRow()
        val memTile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isFocusable = true
            isClickable = true
            background = glassTileSelector(20)
            setOnClickListener {
                val free = onTrimRam()
                ccMemSub.text = "$free MB free"
                updateMemBar()
            }
            setOnKeyListener { _, kc, ev ->
                if (ev.action == KeyEvent.ACTION_UP && isOkKey(kc)) {
                    val free = onTrimRam()
                    ccMemSub.text = "$free MB free"
                    updateMemBar()
                    true
                } else false
            }
        }
        memTile.addView(TextView(this).apply {
            text = "Memory"
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        })
        ccMemSub = TextView(this).apply {
            text = "${getFreeRamMb()} MB free"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, dp(6))
        }
        ccMemBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 60
        }
        memTile.addView(ccMemSub)
        memTile.addView(ccMemBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)))

        val (btRelayTile, btRelaySub) = makeCcPillTile("BtRelay Audio", "Checking...", Color.parseColor("#10B981")) {
            toggleBtRelayFromTv()
        }
        btRelayTile.setOnFocusChangeListener { _, focused ->
            btRelaySub.setTextColor(
                if (focused) Color.parseColor("#0F172A") else Color.parseColor(ccBtRelaySubColorHex)
            )
        }
        ccBtRelayTile = btRelayTile
        ccBtRelaySub = btRelaySub
        row2.addView(memTile, ccTileLp(true))
        row2.addView(btRelayTile, ccTileLp(false))
        panel.addView(row2)

        // Row 3: Manual Focus + Boost YouTube
        val row3 = ccRow()
        val (focusTile, _) = makeCcPillTile("Manual Focus", "Siemens star chart", Color.parseColor("#38BDF8")) {
            controlCenterOverlay.visibility = View.GONE
            onOpenFocus()
        }
        val (ytTile, _) = makeCcPillTile("Boost YouTube", "Free RAM & launch", Color.parseColor("#EF4444")) {
            controlCenterOverlay.visibility = View.GONE
            launchPreferredYouTube()
        }
        row3.addView(focusTile, ccTileLp(true))
        row3.addView(ytTile, ccTileLp(false))
        panel.addView(row3)

        // Row 4: HDMI Input + Settings
        val row4 = ccRow()
        val (hdmiTile, _) = makeCcPillTile("HDMI Input", "Switch source", Color.parseColor("#F59E0B")) {
            openSource()
        }
        val (setTile, _) = makeCcPillTile("Settings", "System preferences", Color.parseColor("#64748B")) {
            safeStart(Intent(Settings.ACTION_SETTINGS))
        }
        row4.addView(hdmiTile, ccTileLp(true))
        row4.addView(setTile, ccTileLp(false))
        panel.addView(row4)

        // Row 5: 4 compact quick action buttons (All Apps / Scene / Focus Boot / Trim RAM)
        val row5 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        val allAppsBtn = makeCompactCcBtn("Apps", "All") {
            controlCenterOverlay.visibility = View.GONE
            openAllApps()
        }
        val (sceneBtn, sceneSub) = makeCompactCcBtnWithSub("Scene", getWallpaperId().replaceFirstChar { it.uppercase() }) {
            cycleScene()
        }
        ccSceneSub = sceneSub
        val (bootFocusBtn, focusSub) = makeCompactCcBtnWithSub("Focus", if (getStartupFocus()) "ON" else "OFF") {
            val next = !getStartupFocus()
            onStartupFocusChanged(next)
            ccFocusSub.text = if (next) "ON" else "OFF"
        }
        ccFocusSub = focusSub
        val trimBtn = makeCompactCcBtn("Boost", "RAM") {
            val free = onTrimRam()
            ccMemSub.text = "$free MB free"
            updateMemBar()
        }
        listOf(allAppsBtn, sceneBtn, bootFocusBtn, trimBtn).forEachIndexed { idx, v ->
            row5.addView(v, LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                if (idx < 3) marginEnd = dp(8)
            })
        }
        panel.addView(row5)

        backdrop.addView(panel, FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(32)
        })
        return backdrop
    }

    private fun buildAllAppsOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(228, 7, 11, 20))
            isClickable = true
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(44), dp(30), dp(44), dp(28))
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        headerRow.addView(TextView(this).apply {
            text = "All Apps"
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = "Hold OK or press Menu to Remove • Back to close"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        container.addView(headerRow)

        val scroll = ScrollView(this)
        drawerGrid = GridLayout(this).apply { columnCount = 6 }
        scroll.addView(drawerGrid)
        container.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        ))
        overlay.addView(container)
        return overlay
    }

    private fun buildAppActionOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(200, 4, 8, 16))
            isClickable = true
            setOnClickListener { visibility = View.GONE }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(22), dp(26), dp(22))
            background = GradientDrawable().apply {
                setColor(Color.argb(242, 18, 25, 42))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.argb(110, 56, 189, 248))
            }
        }
        appActionTitle = TextView(this).apply {
            text = "App"
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        }
        appActionSub = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, dp(14))
        }
        appActionList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(appActionTitle)
        card.addView(appActionSub)
        card.addView(appActionList)
        overlay.addView(card, FrameLayout.LayoutParams(dp(340), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        return overlay
    }

    private fun openAppActions(entry: AppEntry) {
        selectedActionApp = entry
        appActionTitle.text = entry.label
        appActionSub.text = entry.pkg + if (entry.isSystem) " • System app" else " • Installed app"
        appActionList.removeAllViews()

        val canRemove = entry.pkg !in PROTECTED_APPS
        val items = mutableListOf<Triple<String, String, () -> Unit>>()
        items.add(Triple(if (entry.pkg in VIDEO_APPS) "Boost RAM & Open" else "Open", "#0EA5E9") {
            appActionOverlay.visibility = View.GONE
            launchApp(entry)
        })
        if (canRemove) {
            items.add(Triple(if (entry.isSystem) "Disable (Remove)" else "Uninstall App", "#EF4444") {
                appActionOverlay.visibility = View.GONE
                removeApp(entry)
            })
        }
        items.add(Triple("App Info", "#334155") {
            appActionOverlay.visibility = View.GONE
            safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${entry.pkg}")))
        })
        items.add(Triple("Cancel", "#1E293B") {
            appActionOverlay.visibility = View.GONE
            dockRow.getChildAt(0)?.requestFocus()
        })

        var first: View? = null
        items.forEachIndexed { idx, (label, hex, action) ->
            val btn = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                        setColor(Color.parseColor(hex))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(2), Color.WHITE)
                    })
                    addState(intArrayOf(), GradientDrawable().apply {
                        setColor(Color.argb(170, 30, 41, 59))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.argb(55, 255, 255, 255))
                    })
                }
                setOnClickListener { action() }
                setOnKeyListener { _, kc, ev ->
                    if (ev.action == KeyEvent.ACTION_UP && isOkKey(kc)) {
                        action()
                        true
                    } else false
                }
            }
            appActionList.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { if (idx < items.size - 1) bottomMargin = dp(8) })
            if (first == null) first = btn
        }
        appActionOverlay.visibility = View.VISIBLE
        first?.requestFocus()
    }

    private fun removeApp(entry: AppEntry) {
        if (!entry.isSystem) {
            val ok = runCatching {
                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${entry.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            if (!ok) Toast.makeText(this, "Could not open uninstall dialog", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Disabling ${entry.label}...", Toast.LENGTH_SHORT).show()
            Thread({
                val r = LocalAdb.disablePackageSafe(entry.pkg)
                runOnUiThread {
                    if (r.ok && r.output.contains("disabled", ignoreCase = true)) {
                        Toast.makeText(this, "Removed ${entry.label}", Toast.LENGTH_SHORT).show()
                        loadAppsAndRenderDock()
                        if (drawerOverlay.visibility == View.VISIBLE) openAllApps()
                    } else {
                        safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${entry.pkg}")))
                    }
                }
            }, "AkProjDisable").start()
        }
    }

    private fun openControlCenter() {
        ccWifiSub.text = "${RemoteServer.getLocalIpv4()}:${RemoteServer.HTTP_PORT}"
        ccMemSub.text = "${getFreeRamMb()} MB free"
        ccSceneSub.text = getWallpaperId().replaceFirstChar { it.uppercase() }
        ccFocusSub.text = if (getStartupFocus()) "ON" else "OFF"
        updateMemBar()
        controlCenterOverlay.visibility = View.VISIBLE
        refreshControlCenterStatsAsync()
        ccBtRelayTile.requestFocus()
    }

    private fun refreshControlCenterStatsAsync() {
        Thread({
            val running = LocalAdb.isBtRelayRunning()
            val raw = if (running) LocalAdb.getBtRelayStatus() else "STOPPED"
            val (label, colorHex) = when {
                !running -> "Stopped • Tap to start" to "#94A3B8"
                raw.startsWith("STANDBY") -> "Standby (Speaker ON)" to "#38BDF8"
                raw.startsWith("PAUSED") -> "Paused (Speaker ON)" to "#F59E0B"
                else -> "LIVE • Tap to stop" to "#34D399"
            }
            runOnUiThread {
                ccBtRelaySubColorHex = colorHex
                ccBtRelaySub.text = label
                ccBtRelaySub.setTextColor(
                    if (ccBtRelayTile.hasFocus()) Color.parseColor("#0F172A") else Color.parseColor(colorHex)
                )
            }
        }, "AkProjCcStat").start()
    }

    private fun toggleBtRelayFromTv() {
        ccBtRelaySub.text = "Switching..."
        Thread({
            val wasRunning = LocalAdb.isBtRelayRunning()
            val res = if (wasRunning) LocalAdb.stopBtRelay() else LocalAdb.ensureBtRelayRunning()
            try { Thread.sleep(600L) } catch (_: InterruptedException) {}
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (res.ok) (if (wasRunning) "BtRelay stopped" else "BtRelay started") else "BtRelay: ${res.output}",
                    Toast.LENGTH_SHORT
                ).show()
                refreshControlCenterStatsAsync()
            }
        }, "AkProjBtToggle").start()
    }

    private fun updateMemBar() {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val total = mi.totalMem.coerceAtLeast(1L)
        val usedPct = (((total - mi.availMem) * 100L) / total).toInt().coerceIn(0, 100)
        ccMemBar.progress = usedPct
    }

    private fun updateGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greet = when (hour) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..21 -> "Good evening"
            else -> "Good night"
        }
        val dateStr = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date())
        greetingText.text = "$greet  •  $dateStr"
    }

    private fun cycleScene() {
        val cur = getWallpaperId()
        val idx = SCENES.indexOf(cur).coerceAtLeast(0)
        val next = SCENES[(idx + 1) % SCENES.size]
        onWallpaperChanged(next)
        ccSceneSub.text = next.replaceFirstChar { it.uppercase() }
    }

    private fun applyWallpaper() {
        val id = getWallpaperId()
        // RGB_565 background cuts RAM in half (~4-6 MB vs ~20+ MB); ARGB_8888 only for tiny alpha peak cutout.
        val bgOpts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = 1
        }
        val fgOpts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = 1
        }
        wallpaperFgView.setImageDrawable(null)
        wallpaperFgView.visibility = View.GONE
        wallpaperBgView.setBackgroundColor(Color.parseColor("#060A12"))

        when (id) {
            "golden" -> {
                decodeResSafe(R.drawable.wp_tvos_golden, bgOpts)?.let { wallpaperBgView.setImageBitmap(it) }
                decodeResSafe(R.drawable.wp_tvos_golden_fg, fgOpts)?.let {
                    wallpaperFgView.setImageBitmap(it)
                    wallpaperFgView.visibility = View.VISIBLE
                }
            }
            "alpine" -> {
                bgOpts.inSampleSize = 2
                decodeResSafe(R.drawable.wp_alpine, bgOpts)?.let { wallpaperBgView.setImageBitmap(it) }
            }
            "silk" -> {
                bgOpts.inSampleSize = 2
                decodeResSafe(R.drawable.wp_silk, bgOpts)?.let { wallpaperBgView.setImageBitmap(it) }
            }
            "dark" -> {
                wallpaperBgView.setImageDrawable(null)
                wallpaperBgView.setBackgroundColor(Color.parseColor("#060A12"))
            }
            "custom" -> {
                val f = File(filesDir, "custom_wallpaper.jpg")
                if (f.exists()) {
                    bgOpts.inSampleSize = 2
                    val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath, bgOpts) }.getOrNull()
                    if (bmp != null) {
                        wallpaperBgView.setImageDrawable(BitmapDrawable(resources, bmp))
                        return
                    }
                }
                decodeResSafe(R.drawable.wp_tvos_night, bgOpts)?.let { wallpaperBgView.setImageBitmap(it) }
                decodeResSafe(R.drawable.wp_tvos_night_fg, fgOpts)?.let {
                    wallpaperFgView.setImageBitmap(it)
                    wallpaperFgView.visibility = View.VISIBLE
                }
            }
            else -> { // Default: tvOS Night depth scene!
                decodeResSafe(R.drawable.wp_tvos_night, bgOpts)?.let { wallpaperBgView.setImageBitmap(it) }
                decodeResSafe(R.drawable.wp_tvos_night_fg, fgOpts)?.let {
                    wallpaperFgView.setImageBitmap(it)
                    wallpaperFgView.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun decodeResSafe(resId: Int, opts: BitmapFactory.Options): Bitmap? =
        runCatching { BitmapFactory.decodeResource(resources, resId, opts) }.getOrNull()

    private fun loadAppsAndRenderDock() {
        val pm = packageManager
        val found = LinkedHashMap<String, AppEntry>()
        val hidden = setOf(
            packageName,
            "com.newlink.overseaslauncher",
            "com.newlink.nlprovision",
            "com.newlink.wtprovision",
            "com.newlink.isuperred.ijkplayerdemo",
            "com.newlink.autotest",
            "com.newlink.tvtestingtools"
        )
        val candidates = ArrayList<ResolveInfo>()
        runCatching {
            candidates.addAll(pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0))
        }
        runCatching {
            candidates.addAll(pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
        }
        for (ri in candidates) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val cls = ri.activityInfo?.name ?: continue
            if (pkg in hidden || found.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
            val banner = runCatching { pm.getActivityBanner(ComponentName(pkg, cls)) ?: pm.getApplicationBanner(pkg) }.getOrNull()
            val isSys = ((ri.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
            val prio = when (pkg) {
                "io.gh.reisxd.tizentube.cobalt" -> 0
                "org.videolan.vlc" -> 1
                "com.akcast.receiver" -> 2
                "com.android.vending" -> 3
                "com.netflix.mediaclient" -> 4
                "com.google.android.youtube.tv" -> 5
                "com.btrelay.sender" -> 6
                "com.newlink.filemanager" -> 7
                "com.hisilicon.miracast" -> 8
                else -> 20
            }
            found[pkg] = AppEntry(label, pkg, cls, icon, banner, isSys, prio)
        }
        cachedApps = found.values.sortedWith(compareBy<AppEntry> { it.priority }.thenBy { it.label.lowercase() })

        dockRow.removeAllViews()
        val dockApps = cachedApps.take(8)
        dockApps.forEachIndexed { idx, entry ->
            val tile = makeSquircleDockTile(entry)
            dockRow.addView(tile, LinearLayout.LayoutParams(dp(74), dp(74)).apply {
                marginEnd = dp(10)
            })
            if (idx == 0) {
                focusedTooltip.text = entry.label
            }
        }

        // Last tile in tvOS dock: Settings / All Apps gear tile
        val gearRadius = dp(18).toFloat()
        val gearTile = FrameLayout(this).apply {
            background = glassTileSelector(18)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, gearRadius)
                }
            }
            clipToOutline = true
            isFocusable = true
            isClickable = true
            setOnClickListener { openAllApps() }
            setOnKeyListener { _, kc, ev ->
                when {
                    ev.action == KeyEvent.ACTION_DOWN && kc == KeyEvent.KEYCODE_DPAD_UP -> {
                        openControlCenter()
                        true
                    }
                    ev.action == KeyEvent.ACTION_UP && kc == KeyEvent.KEYCODE_DPAD_UP -> true
                    ev.action == KeyEvent.ACTION_UP && isOkKey(kc) -> {
                        openAllApps()
                        true
                    }
                    else -> false
                }
            }
            setOnFocusChangeListener { v, focused ->
                v.animate().scaleX(if (focused) 1.14f else 1f).scaleY(if (focused) 1.14f else 1f).setDuration(110).start()
                v.elevation = if (focused) dp(12).toFloat() else 0f
                if (focused) focusedTooltip.text = "All Apps & Manage"
            }
            addView(TextView(context).apply {
                text = "⊞"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        dockRow.addView(gearTile, LinearLayout.LayoutParams(dp(74), dp(74)))
    }

    private fun makeSquircleDockTile(entry: AppEntry): FrameLayout {
        val radius = dp(18).toFloat()
        return FrameLayout(this).apply {
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = radius
                    setStroke(dp(3), Color.WHITE)
                })
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(Color.argb(235, 241, 245, 249))
                    cornerRadius = radius
                    setStroke(dp(1), Color.argb(90, 255, 255, 255))
                })
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            clipToOutline = true
            isFocusable = true
            isClickable = true
            isLongClickable = true
            setOnClickListener { launchApp(entry) }
            setOnLongClickListener { openAppActions(entry); true }
            setOnKeyListener { _, keyCode, event ->
                when {
                    event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP -> {
                        openControlCenter()
                        true
                    }
                    event.action == KeyEvent.ACTION_UP && keyCode == KeyEvent.KEYCODE_DPAD_UP -> true
                    event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_MENU -> {
                        openAppActions(entry)
                        true
                    }
                    event.action == KeyEvent.ACTION_UP && keyCode == KeyEvent.KEYCODE_MENU -> true
                    event.action == KeyEvent.ACTION_UP && isOkKey(keyCode) -> {
                        if (appActionOverlay.visibility == View.VISIBLE) {
                            true
                        } else if (event.eventTime - event.downTime > 550L) {
                            openAppActions(entry)
                            true
                        } else {
                            launchApp(entry)
                            true
                        }
                    }
                    else -> false
                }
            }
            setOnFocusChangeListener { v, focused ->
                v.animate().scaleX(if (focused) 1.16f else 1f).scaleY(if (focused) 1.16f else 1f).setDuration(110).start()
                v.elevation = if (focused) dp(12).toFloat() else 0f
                if (focused) focusedTooltip.text = entry.label
            }

            if (entry.icon != null) {
                addView(ImageView(context).apply {
                    setImageDrawable(entry.icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            } else if (entry.banner != null) {
                addView(ImageView(context).apply {
                    setImageDrawable(entry.banner)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
    }

    private fun openAllApps() {
        drawerGrid.removeAllViews()
        val colCount = 6
        val tileW = dp(130)
        val gap = dp(14)
        var first: View? = null
        cachedApps.forEachIndexed { idx, entry ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(12), dp(10), dp(10))
                background = glassTileSelector(18)
                isFocusable = true
                isClickable = true
                isLongClickable = true
                setOnClickListener {
                    drawerOverlay.visibility = View.GONE
                    launchApp(entry)
                }
                setOnLongClickListener { openAppActions(entry); true }
                setOnKeyListener { _, kc, ev ->
                    when {
                        ev.action == KeyEvent.ACTION_DOWN && kc == KeyEvent.KEYCODE_MENU -> {
                            openAppActions(entry)
                            true
                        }
                        ev.action == KeyEvent.ACTION_UP && kc == KeyEvent.KEYCODE_MENU -> true
                        ev.action == KeyEvent.ACTION_UP && isOkKey(kc) -> {
                            if (appActionOverlay.visibility == View.VISIBLE) {
                                true
                            } else if (ev.eventTime - ev.downTime > 550L) {
                                openAppActions(entry)
                                true
                            } else {
                                drawerOverlay.visibility = View.GONE
                                launchApp(entry)
                                true
                            }
                        }
                        else -> false
                    }
                }
                setOnFocusChangeListener { v, focused ->
                    v.animate().scaleX(if (focused) 1.07f else 1f).scaleY(if (focused) 1.07f else 1f).setDuration(90).start()
                }
            }
            tile.addView(ImageView(this).apply {
                setImageDrawable(entry.icon ?: entry.banner)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            tile.addView(TextView(this).apply {
                text = entry.label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(8), 0, 0)
            })
            drawerGrid.addView(tile, GridLayout.LayoutParams().apply {
                width = tileW
                height = dp(108)
                setMargins(0, 0, if ((idx + 1) % colCount == 0) 0 else gap, gap)
            })
            if (first == null) first = tile
        }
        drawerOverlay.visibility = View.VISIBLE
        first?.requestFocus()
    }

    private fun launchPreferredYouTube() {
        val yt = cachedApps.firstOrNull { it.pkg == "io.gh.reisxd.tizentube.cobalt" }
            ?: cachedApps.firstOrNull { it.pkg == "com.google.android.youtube.tv" }
        if (yt != null) launchApp(yt)
        else Toast.makeText(this, "YouTube / TizenTube not installed", Toast.LENGTH_SHORT).show()
    }

    private fun launchApp(entry: AppEntry) {
        if (entry.pkg in VIDEO_APPS) {
            // Reclaim maximum RAM before launching heavy video apps (especially TizenTube Cobalt!).
            onTrimRam()
            Thread({ runCatching { LocalAdb.boostForVideoApp(entry.pkg) } }, "AkProjBoost").start()
        }
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(entry.pkg, entry.cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        if (!safeStart(intent)) {
            packageManager.getLaunchIntentForPackage(entry.pkg)?.let { safeStart(it) }
        }
    }

    private fun makeCcPillTile(title: String, sub: String, dotHex: Int, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val subView = TextView(this).apply {
            text = sub
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isFocusable = true
            isClickable = true
            background = glassTileSelector(20)
            setOnClickListener { onClick() }
            setOnKeyListener { _, kc, ev ->
                if (ev.action == KeyEvent.ACTION_UP && isOkKey(kc)) {
                    onClick()
                    true
                } else false
            }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(View(context).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotHex) }
                }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(7) })
                addView(TextView(context).apply {
                    text = title
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    maxLines = 1
                })
            })
            addView(subView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) })
        }
        return box to subView
    }

    private fun makeCompactCcBtn(top: String, bottom: String, onClick: () -> Unit): LinearLayout =
        makeCompactCcBtnWithSub(top, bottom, onClick).first

    private fun makeCompactCcBtnWithSub(top: String, bottom: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val sub = TextView(this).apply {
            text = bottom
            setTextColor(Color.parseColor("#38BDF8"))
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            background = glassTileSelector(16)
            setOnClickListener { onClick() }
            setOnKeyListener { _, kc, ev ->
                if (ev.action == KeyEvent.ACTION_UP && isOkKey(kc)) {
                    onClick()
                    true
                } else false
            }
            addView(TextView(context).apply {
                text = top
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
            })
            addView(sub)
        }
        return box to sub
    }

    private fun ccRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    private fun ccTileLp(isLeft: Boolean): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (isLeft) marginEnd = dp(10)
        }

    private fun glassTileSelector(radiusDp: Int): StateListDrawable {
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(Color.argb(235, 56, 189, 248))
                cornerRadius = dp(radiusDp).toFloat()
                setStroke(dp(2), Color.WHITE)
            })
            addState(intArrayOf(), GradientDrawable().apply {
                setColor(Color.argb(145, 30, 41, 59))
                cornerRadius = dp(radiusDp).toFloat()
                setStroke(dp(1), Color.argb(65, 255, 255, 255))
            })
        }
    }

    private fun openSource() {
        val ok = runCatching {
            startActivity(Intent().setClassName("com.zhiying.sourceui", "com.zhiying.sourceui.SourceUIActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (!ok) safeStart(Intent(Settings.ACTION_SETTINGS))
    }

    private fun safeStart(intent: Intent): Boolean = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        true
    }.getOrDefault(false)

    // RemoteServer.Callbacks
    override fun onWallpaperChanged(id: String) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PREF_WALLPAPER, id).apply()
        runOnUiThread { applyWallpaper() }
    }

    override fun onOpenFocus() {
        runOnUiThread { startActivity(Intent(this, FocusScreenActivity::class.java)) }
    }

    override fun onTrimRam(): Long {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
        runCatching {
            listOf(
                "com.google.android.youtube.tv",
                "com.netflix.mediaclient",
                "com.android.vending",
                "com.hisilicon.higallery",
                "com.hisilicon.android.music"
            ).forEach { am.killBackgroundProcesses(it) }
        }
        val free = getFreeRamMb()
        runOnUiThread {
            Toast.makeText(this, "Freed RAM: $free MB available", Toast.LENGTH_SHORT).show()
        }
        return free
    }

    override fun onStartupFocusChanged(enabled: Boolean) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_STARTUP_FOCUS, enabled).apply()
    }

    override fun onBtRelayAutoStartChanged(enabled: Boolean) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_BTRELAY_AUTOSTART, enabled).apply()
        if (enabled) Thread({ runCatching { LocalAdb.ensureBtRelayRunning() } }, "AkProjBtStart").start()
    }

    override fun onAutoHomeChanged(enabled: Boolean) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_AUTO_HOME, enabled).apply()
    }

    override fun getWallpaperId(): String =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_WALLPAPER, "night") ?: "night"

    override fun getStartupFocus(): Boolean =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_STARTUP_FOCUS, true)

    override fun getBtRelayAutoStart(): Boolean =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_BTRELAY_AUTOSTART, true)

    override fun getAutoHome(): Boolean =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_AUTO_HOME, true)

    override fun getFreeRamMb(): Long {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem / (1024L * 1024L)
    }

    private fun isOkKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
