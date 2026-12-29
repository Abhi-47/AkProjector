package com.genprojector.launcher

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * GenTV-inspired ultra-lightweight, ad-free TV Home Launcher designed for 1 GB RAM projectors.
 *
 * Layout:
 *  - Full-bleed scenic wallpaper (Alpine Lake / Silk Blue / Midnight / custom upload)
 *  - Top-left thin crisp clock + IP hint; top-right minimal icons (Source, Focus, Settings, GenProj)
 *  - Large clean title showing the focused app above a translucent rounded bottom dock
 *  - Bottom dock holds 5 wide rounded-rectangle app banner tiles + All Apps / Settings tile
 *  - Pressing Down opens the clean All Apps drawer
 *  - Optional Manual Focus screen shown first on cold start
 */
class HomeActivity : Activity(), RemoteServer.Callbacks {

    companion object {
        const val PREFS = "genproj_prefs"
        const val PREF_WALLPAPER = "wallpaper_id"
        const val PREF_STARTUP_FOCUS = "startup_focus"
        const val PREF_FOCUS_PATTERN = "focus_pattern"
        const val PREF_BTRELAY_AUTOSTART = "btrelay_autostart"
        const val PREF_AUTO_HOME = "auto_home_on_boot"
    }

    private data class AppEntry(
        val label: String,
        val pkg: String,
        val cls: String,
        val icon: Drawable?,
        val banner: Drawable?,
        val priority: Int
    )

    private lateinit var wallpaperView: ImageView
    private lateinit var focusedTitleView: TextView
    private lateinit var dockRow: LinearLayout
    private lateinit var drawerOverlay: FrameLayout
    private lateinit var drawerGrid: GridLayout
    private lateinit var metaView: TextView

    private var remoteServer: RemoteServer? = null
    private var cursorOverlay: CursorOverlay? = null
    private var startupFocusShown = false
    private var cachedApps: List<AppEntry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        applyWallpaper()
        loadAppsAndRenderDock()

        remoteServer = RemoteServer(this, this).also { it.start() }
        cursorOverlay = CursorOverlay(applicationContext).also { it.start() }

        // Safely auto-start BtRelay uid=2000 capture daemon on a background thread (zero boot risk).
        if (getBtRelayAutoStart()) {
            Thread({ runCatching { LocalAdb.ensureBtRelayRunning() } }, "GenProjBtStart").start()
        }

        val showFocusOnStart = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_STARTUP_FOCUS, true)
        if (savedInstanceState == null && showFocusOnStart && !startupFocusShown) {
            startupFocusShown = true
            startActivity(Intent(this, FocusScreenActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        applyWallpaper()
        loadAppsAndRenderDock()
        metaView.text = "${RemoteServer.getLocalIpv4()}:${RemoteServer.HTTP_PORT}"
    }

    override fun onDestroy() {
        cursorOverlay?.stop()
        cursorOverlay = null
        remoteServer?.stop()
        remoteServer = null
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (drawerOverlay.visibility == View.VISIBLE) {
            drawerOverlay.visibility = View.GONE
            dockRow.getChildAt(0)?.requestFocus()
        }
    }

    private fun buildUi(): FrameLayout {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#080D16"))
        }

        // Full-bleed wallpaper
        wallpaperView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        root.addView(wallpaperView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Gentle bottom gradient scrim so white clock, title, and dock stay razor-readable on any wallpaper
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(95, 6, 10, 18),
                    Color.argb(15, 6, 10, 18),
                    Color.argb(115, 6, 10, 18),
                    Color.argb(190, 6, 10, 18)
                )
            )
        }
        root.addView(scrim, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val foreground = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(42), dp(30), dp(42), dp(32))
        }
        root.addView(foreground, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Top bar (GenTV style: clean big clock left, minimal icons + brand wordmark right)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val leftClock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clock = TextClock(this).apply {
            format12Hour = "h:mm a"
            format24Hour = "HH:mm"
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
            setShadowLayer(8f, 0f, 2f, Color.argb(140, 0, 0, 0))
        }
        metaView = TextView(this).apply {
            text = "${RemoteServer.getLocalIpv4()}:${RemoteServer.HTTP_PORT}"
            setTextColor(Color.argb(195, 226, 232, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(2), 0, 0, 0)
        }
        leftClock.addView(clock)
        leftClock.addView(metaView)

        val rightIcons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        rightIcons.addView(makeTopIconChip("HDMI") { openSource() })
        rightIcons.addView(makeTopIconChip("Focus") { startActivity(Intent(this, FocusScreenActivity::class.java)) })
        rightIcons.addView(makeTopIconChip("Wi-Fi") { safeStart(Intent(Settings.ACTION_WIFI_SETTINGS)) })
        rightIcons.addView(makeTopIconChip("Apps") { openDrawer() })

        val brand = TextView(this).apply {
            text = "Gen"
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setPadding(dp(14), 0, 0, 0)
        }
        val brandAccent = TextView(this).apply {
            text = "Proj"
            setTextColor(Color.parseColor("#38BDF8"))
            setTypeface(null, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        }
        rightIcons.addView(brand)
        rightIcons.addView(brandAccent)

        topBar.addView(leftClock)
        topBar.addView(rightIcons)
        foreground.addView(topBar)

        // Spacer pushes focused app title + dock to the clean lower third (GenTV signature look)
        foreground.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        focusedTitleView = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            setShadowLayer(12f, 0f, 3f, Color.argb(160, 0, 0, 0))
            setPadding(dp(6), 0, 0, dp(16))
        }
        foreground.addView(focusedTitleView)

        // Rounded translucent dock container
        val dockFrame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(62, 15, 23, 42))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.argb(70, 255, 255, 255))
            }
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dockFrame.addView(dockRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        foreground.addView(dockFrame)

        // All Apps Drawer Overlay (hidden until pressing Apps or Down)
        drawerOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(232, 7, 11, 18))
            visibility = View.GONE
            setPadding(dp(42), dp(30), dp(42), dp(30))
        }
        val drawerInner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val drawerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        drawerHeader.addView(TextView(this).apply {
            text = "All Apps"
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        drawerHeader.addView(makeTopIconChip("Close (Back)") {
            drawerOverlay.visibility = View.GONE
            dockRow.getChildAt(0)?.requestFocus()
        })
        drawerInner.addView(drawerHeader)

        val drawerScroll = ScrollView(this).apply { isFocusable = false }
        drawerGrid = GridLayout(this).apply { columnCount = 5 }
        drawerScroll.addView(drawerGrid)
        drawerInner.addView(drawerScroll)
        drawerOverlay.addView(drawerInner)
        root.addView(drawerOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        return root
    }

    private fun makeTopIconChip(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(Color.argb(230, 56, 189, 248))
                    cornerRadius = dp(999).toFloat()
                    setStroke(dp(2), Color.WHITE)
                })
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(Color.argb(95, 15, 23, 42))
                    cornerRadius = dp(999).toFloat()
                    setStroke(dp(1), Color.argb(75, 255, 255, 255))
                })
            }
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP && isOkKey(keyCode)) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            setOnFocusChangeListener { v, focused ->
                v.scaleX = if (focused) 1.07f else 1f
                v.scaleY = if (focused) 1.07f else 1f
            }
        }
    }

    private fun applyWallpaper() {
        val id = getWallpaperId()
        // Decode wallpapers as RGB_565 (~4-8 MB instead of ~35 MB ARGB_8888) to keep projector snappy.
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            inSampleSize = 2
        }
        when (id) {
            "silk" -> {
                val bmp = runCatching { BitmapFactory.decodeResource(resources, R.drawable.wp_silk, opts) }.getOrNull()
                if (bmp != null) wallpaperView.setImageBitmap(bmp) else wallpaperView.setImageResource(R.drawable.wp_silk)
            }
            "dark" -> {
                wallpaperView.setImageDrawable(null)
                wallpaperView.setBackgroundColor(Color.parseColor("#080D16"))
            }
            "custom" -> {
                val f = File(filesDir, "custom_wallpaper.jpg")
                if (f.exists()) {
                    val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath, opts) }.getOrNull()
                    if (bmp != null) {
                        wallpaperView.setImageDrawable(BitmapDrawable(resources, bmp))
                        return
                    }
                }
                val bmp = runCatching { BitmapFactory.decodeResource(resources, R.drawable.wp_alpine, opts) }.getOrNull()
                if (bmp != null) wallpaperView.setImageBitmap(bmp) else wallpaperView.setImageResource(R.drawable.wp_alpine)
            }
            else -> {
                val bmp = runCatching { BitmapFactory.decodeResource(resources, R.drawable.wp_alpine, opts) }.getOrNull()
                if (bmp != null) wallpaperView.setImageBitmap(bmp) else wallpaperView.setImageResource(R.drawable.wp_alpine)
            }
        }
    }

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
            val prio = when (pkg) {
                "io.gh.reisxd.tizentube.cobalt", "org.smarttube.stable", "com.teamsmart.videomanager.tv" -> 0
                "com.android.vending" -> 1
                "com.google.android.youtube.tv" -> 2
                "org.videolan.vlc" -> 3
                "com.netflix.mediaclient" -> 4
                "com.yablio.sendfilestotv" -> 5
                "com.btrelay.sender" -> 6
                "com.newlink.filemanager" -> 7
                "com.hisilicon.miracast" -> 8
                else -> 20
            }
            found[pkg] = AppEntry(label, pkg, cls, icon, banner, prio)
        }
        cachedApps = found.values.sortedWith(compareBy<AppEntry> { it.priority }.thenBy { it.label.lowercase() })

        dockRow.removeAllViews()
        val dockApps = cachedApps.take(4)
        var first: View? = null
        dockApps.forEachIndexed { idx, app ->
            val card = makeBannerTile(app)
            val lp = LinearLayout.LayoutParams(0, dp(96), 1f).apply {
                if (idx < 4) marginEnd = dp(12)
            }
            dockRow.addView(card, lp)
            if (first == null) first = card
        }

        // 5th GenTV-style Settings tile at the right end of the dock
        val settingsTile = makeUtilityDockTile("Settings", "⚙") {
            safeStart(Intent(Settings.ACTION_SETTINGS))
        }
        dockRow.addView(settingsTile, LinearLayout.LayoutParams(0, dp(96), 1f))
        if (first == null) first = settingsTile

        first?.let {
            it.requestFocus()
            focusedTitleView.text = dockApps.firstOrNull()?.label ?: "Settings"
        }
    }

    private fun makeBannerTile(entry: AppEntry): FrameLayout {
        val card = FrameLayout(this).apply {
            background = tileStateBg(Color.argb(242, 248, 250, 252), Color.WHITE, 18)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(18).toFloat())
                }
            }
            clipToOutline = true
            isFocusable = true
            isClickable = true
            setOnClickListener { launchApp(entry) }
            setOnFocusChangeListener { v, focused ->
                v.animate().scaleX(if (focused) 1.07f else 1f).scaleY(if (focused) 1.07f else 1f).setDuration(120).start()
                v.elevation = if (focused) 16f else 2f
                if (focused) focusedTitleView.text = entry.label
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP && isOkKey(keyCode)) {
                    launchApp(entry)
                    true
                } else if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    openDrawer()
                    true
                } else {
                    false
                }
            }
        }
        if (entry.banner != null) {
            val img = ImageView(this).apply {
                setImageDrawable(entry.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            card.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            if (entry.icon != null) {
                row.addView(ImageView(this).apply {
                    setImageDrawable(entry.icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) }
                })
            }
            row.addView(TextView(this).apply {
                text = entry.label
                setTextColor(Color.parseColor("#0F172A"))
                setTypeface(null, Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        return card
    }

    private fun makeUtilityDockTile(label: String, glyph: String, onClick: () -> Unit): FrameLayout {
        val card = FrameLayout(this).apply {
            background = tileStateBg(Color.argb(185, 48, 54, 62), Color.argb(230, 71, 85, 105), 18)
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
            setOnFocusChangeListener { v, focused ->
                v.animate().scaleX(if (focused) 1.07f else 1f).scaleY(if (focused) 1.07f else 1f).setDuration(120).start()
                v.elevation = if (focused) 16f else 2f
                if (focused) focusedTitleView.text = label
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP && isOkKey(keyCode)) {
                    onClick()
                    true
                } else if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    openDrawer()
                    true
                } else {
                    false
                }
            }
        }
        card.addView(TextView(this).apply {
            text = glyph
            gravity = Gravity.CENTER
            setTextColor(Color.argb(235, 241, 245, 249))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return card
    }

    private fun openDrawer() {
        drawerGrid.removeAllViews()
        val gap = dp(12)
        val colCount = 5
        val tileW = ((resources.displayMetrics.widthPixels - dp(84) - gap * (colCount - 1)) / colCount).coerceAtLeast(dp(110))
        var first: View? = null
        cachedApps.forEachIndexed { idx, app ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(12), dp(10), dp(10))
                background = tileStateBg(Color.argb(180, 22, 30, 46), Color.argb(240, 38, 56, 86), 14)
                isFocusable = true
                isClickable = true
                setOnClickListener {
                    drawerOverlay.visibility = View.GONE
                    launchApp(app)
                }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_UP && isOkKey(keyCode)) {
                        drawerOverlay.visibility = View.GONE
                        launchApp(app)
                        true
                    } else {
                        false
                    }
                }
            }
            if (app.icon != null) {
                tile.addView(ImageView(this).apply {
                    setImageDrawable(app.icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                })
            }
            tile.addView(TextView(this).apply {
                text = app.label
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(8), 0, 0)
            })
            drawerGrid.addView(tile, GridLayout.LayoutParams().apply {
                width = tileW
                height = dp(104)
                setMargins(0, 0, if ((idx + 1) % colCount == 0) 0 else gap, gap)
            })
            if (first == null) first = tile
        }
        drawerOverlay.visibility = View.VISIBLE
        first?.requestFocus()
    }

    private fun tileStateBg(normalColor: Int, focusedColor: Int, radiusDp: Int): StateListDrawable {
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(focusedColor)
                cornerRadius = dp(radiusDp).toFloat()
                setStroke(dp(3), Color.parseColor("#FFFFFF"))
            })
            addState(intArrayOf(), GradientDrawable().apply {
                setColor(normalColor)
                cornerRadius = dp(radiusDp).toFloat()
                setStroke(dp(1), Color.argb(60, 255, 255, 255))
            })
        }
    }

    private fun launchApp(entry: AppEntry) {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(entry.pkg, entry.cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        if (!safeStart(intent)) {
            packageManager.getLaunchIntentForPackage(entry.pkg)?.let { safeStart(it) }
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
        if (enabled) {
            Thread({ runCatching { LocalAdb.ensureBtRelayRunning() } }, "GenProjBtStart").start()
        }
    }

    override fun onAutoHomeChanged(enabled: Boolean) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_AUTO_HOME, enabled).apply()
    }

    override fun getWallpaperId(): String =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_WALLPAPER, "alpine") ?: "alpine"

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
