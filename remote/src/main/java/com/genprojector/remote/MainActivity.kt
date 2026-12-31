package com.genprojector.remote

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private data class ClipboardItem(val op: String, val path: String, val name: String) // op = "copy" | "move"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = GenTheme.BgBottom,
                    surface = GenTheme.Glass,
                    primary = GenTheme.AccentCyan,
                    secondary = GenTheme.AccentIndigo,
                    onBackground = GenTheme.TextPrimary,
                    onSurface = GenTheme.TextPrimary
                )
            ) {
                GenRemoteApp()
            }
        }
    }
}

@Composable
private fun GenRemoteApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("genremote", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var tab by remember { mutableIntStateOf(0) }
    var ip by remember { mutableStateOf(prefs.getString("last_ip", "") ?: "") }
    var info by remember { mutableStateOf<ProjectorInfo?>(null) }
    var apps by remember { mutableStateOf<List<RemoteAppInfo>>(emptyList()) }
    var screenSize by remember { mutableStateOf(1920 to 1080) }
    var showIpDialog by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<RemoteAppInfo?>(null) }
    var busyMsg by remember { mutableStateOf<String?>(null) }

    fun toast(msg: String) {
        scope.launch { snackbar.showSnackbar(msg) }
    }

    fun saveIp(newIp: String) {
        ip = newIp.trim()
        prefs.edit().putString("last_ip", ip).apply()
    }

    fun refreshAll() {
        val target = ip.trim()
        if (target.isEmpty()) return
        scope.launch {
            val st = withContext(Dispatchers.IO) { ProjectorApi.getStatus(target) }
            info = st
            if (st != null) {
                val list = withContext(Dispatchers.IO) { ProjectorApi.getApps(target) }
                apps = list
            }
        }
    }

    fun sendKey(keyCode: Int) {
        val target = ip.trim()
        if (target.isEmpty()) { showIpDialog = true; return }
        scope.launch {
            val res = withContext(Dispatchers.IO) { AdbTcpClient.sendKey(target, keyCode) }
            if (!res.ok) toast("Key failed: ${res.output}")
        }
    }

    // Fetch real projector display size whenever IP connects
    LaunchedEffect(info?.ip) {
        val target = ip.trim()
        if (info != null && target.isNotEmpty()) {
            screenSize = withContext(Dispatchers.IO) { AdbTcpClient.getScreenSize(target) }
        }
    }

    // Auto-discover projector beacon on Wi-Fi (auto-switches IP whenever hotspot subnet changes!)
    LaunchedEffect(Unit) {
        if (ip.isNotBlank()) refreshAll()
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val mcastLock = runCatching {
            wm?.createMulticastLock("GenRemote::BeaconLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        try {
            while (true) {
                val found = withContext(Dispatchers.IO) { ProjectorApi.listenOnceForBeacon(2200) }
                if (found != null) {
                    if (ip.isBlank() || ip == found.ip || info == null) {
                        if (ip != found.ip) saveIp(found.ip)
                        refreshAll()
                    }
                }
                delay(if (info == null) 1200L else 4000L)
            }
        } finally {
            runCatching { if (mcastLock?.isHeld == true) mcastLock.release() }
        }
    }

    if (showIpDialog) {
        var draft by remember(ip) { mutableStateOf(ip) }
        AlertDialog(
            onDismissRequest = { showIpDialog = false },
            containerColor = GenTheme.GlassElevated,
            title = { Text("Projector IP Address", color = GenTheme.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("e.g. 10.192.160.145") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saveIp(draft)
                    showIpDialog = false
                    refreshAll()
                }) { Text("Connect", color = GenTheme.AccentCyan, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showIpDialog = false }) { Text("Cancel", color = GenTheme.TextSecondary) }
            }
        )
    }

    if (showTextDialog) {
        var txt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            containerColor = GenTheme.GlassElevated,
            title = { Text("Type on Projector", color = GenTheme.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = txt,
                    onValueChange = { txt = it },
                    label = { Text("Search / URL / text") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = ip.trim()
                    showTextDialog = false
                    if (target.isNotEmpty() && txt.isNotEmpty()) {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { AdbTcpClient.sendText(target, txt) }
                            if (!r.ok) toast("Text failed: ${r.output}")
                        }
                    }
                }) { Text("Send", color = GenTheme.AccentCyan, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Cancel", color = GenTheme.TextSecondary) }
            }
        )
    }

    pendingRemove?.let { app ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            containerColor = GenTheme.GlassElevated,
            title = { Text("Remove ${app.name}?", color = GenTheme.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (app.isSystem) "Preinstalled system app — will be safely disabled (re-enable anytime)."
                    else "Uninstalls ${app.pkg} from the projector.",
                    color = GenTheme.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemove = null
                    val target = ip.trim()
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            if (app.isSystem) AdbTcpClient.disableApp(target, app.pkg)
                            else AdbTcpClient.uninstallApp(target, app.pkg)
                        }
                        if (res.ok && (res.output.contains("Success") || res.output.contains("disabled"))) {
                            toast(if (app.isSystem) "Disabled ${app.name}" else "Removed ${app.name}")
                            refreshAll()
                        } else {
                            val ok = withContext(Dispatchers.IO) { ProjectorApi.removeAppDialog(target, app.pkg) }
                            toast(if (ok) "Confirm removal on projector" else "Remove failed: ${res.output}")
                        }
                    }
                }) { Text(if (app.isSystem) "Disable" else "Uninstall", color = GenTheme.AccentCoral) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel", color = GenTheme.TextSecondary) }
            }
        )
    }

    AlpineBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(
                    containerColor = GenTheme.NavBarBg,
                    tonalElevation = 0.dp
                ) {
                    val items = listOf(
                        Triple("Remote", Icons.Rounded.SettingsRemote, 0),
                        Triple("Trackpad", Icons.Rounded.TouchApp, 1),
                        Triple("Apps", Icons.Rounded.Apps, 2),
                        Triple("Files", Icons.Rounded.FolderOpen, 3)
                    )
                    items.forEach { (label, icon, idx) ->
                        NavigationBarItem(
                            selected = tab == idx,
                            onClick = { tab = idx; if (idx == 2 || idx == 3) refreshAll() },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, fontSize = 11.sp, fontWeight = if (tab == idx) FontWeight.SemiBold else FontWeight.Normal) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = GenTheme.AccentCyan,
                                selectedTextColor = GenTheme.AccentCyan,
                                unselectedIconColor = GenTheme.TextDim,
                                unselectedTextColor = GenTheme.TextDim,
                                indicatorColor = GenTheme.AccentCyan.copy(alpha = 0.16f)
                            )
                        )
                    }
                }
            }
        ) { pad ->
            Column(modifier = Modifier.fillMaxSize().padding(pad)) {
                // Header status bar (GenTV Alpine Midnight style)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Mini brand logo matching the adaptive launcher icon
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GenTheme.HeroGradient),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.SettingsRemote,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("Gen", color = GenTheme.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("Remote", color = GenTheme.AccentCyan, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            if (info?.btrelayRunning == true) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(GenTheme.AccentEmerald.copy(alpha = 0.18f))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("AUDIO LIVE", color = GenTheme.AccentEmerald, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .glassSurface(RoundedCornerShape(999.dp), accentBorder = info != null)
                                .clickable { showIpDialog = true }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (info != null) GenTheme.AccentEmerald else GenTheme.AccentAmber)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = info?.let { "${it.ip} • ${it.freeRamMb} MB free" + if (it.usbConnected) " • USB" else "" }
                                    ?: if (ip.isBlank()) "Tap to set Projector IP" else "Connecting $ip…",
                                color = GenTheme.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = { refreshAll() },
                        modifier = Modifier.size(40.dp).glassSurface(CircleShape)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = GenTheme.AccentCyan, modifier = Modifier.size(20.dp))
                    }
                }

                if (busyMsg != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .glassSurface(RoundedCornerShape(12.dp), accentBorder = true)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = GenTheme.AccentCyan)
                        Spacer(Modifier.width(10.dp))
                        Text(busyMsg!!, color = GenTheme.TextPrimary, fontSize = 12.sp)
                    }
                }

                when (tab) {
                    0 -> RemoteTab(
                        apps = apps.filter { it.launchable },
                        onKey = ::sendKey,
                        onOpenKeyboard = { showTextDialog = true },
                        onOpenFocus = { scope.launch { withContext(Dispatchers.IO) { ProjectorApi.openFocus(ip) } } },
                        onOpenSettings = { kind -> scope.launch { withContext(Dispatchers.IO) { ProjectorApi.openSettings(ip, kind) } } },
                        onLaunch = { pkg -> scope.launch { withContext(Dispatchers.IO) { ProjectorApi.launchApp(ip, pkg) } } },
                        onOpenTrackpad = { tab = 1 }
                    )
                    1 -> TrackpadTab(
                        ip = ip,
                        screenWidth = screenSize.first,
                        screenHeight = screenSize.second,
                        onKey = ::sendKey,
                        onOpenKeyboard = { showTextDialog = true },
                        onNoIp = { showIpDialog = true }
                    )
                    2 -> AppsTab(
                        apps = apps,
                        onLaunch = { pkg ->
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { ProjectorApi.launchApp(ip, pkg) }
                                if (!ok) toast("Could not launch $pkg")
                            }
                        },
                        onRemove = { pendingRemove = it },
                        onEnable = { app ->
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { AdbTcpClient.enableApp(ip, app.pkg) }
                                toast(if (r.ok) "Enabled ${app.name}" else "Failed: ${r.output}")
                                refreshAll()
                            }
                        }
                    )
                    3 -> FilesAndSetupTab(
                        context = context,
                        ip = ip,
                        info = info,
                        onBusy = { busyMsg = it },
                        onToast = ::toast,
                        onRefresh = ::refreshAll
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteTab(
    apps: List<RemoteAppInfo>,
    onKey: (Int) -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenSettings: (String) -> Unit,
    onLaunch: (String) -> Unit,
    onOpenTrackpad: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    fun tapKey(code: Int) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onKey(code)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top utility bar
        Row(
            modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(999.dp)).padding(vertical = 8.dp, horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            CircleIconBtn(Icons.Rounded.PowerSettingsNew, GenTheme.AccentCoral) { tapKey(26) }
            CircleIconBtn(Icons.Rounded.Keyboard, GenTheme.AccentCyan, onClick = onOpenKeyboard)
            CircleIconBtn(Icons.Rounded.TouchApp, GenTheme.AccentIndigo, onClick = onOpenTrackpad)
            CircleIconBtn(Icons.Rounded.Menu, GenTheme.TextPrimary) { tapKey(82) }
            CircleIconBtn(Icons.AutoMirrored.Rounded.VolumeOff, GenTheme.TextPrimary) { tapKey(164) }
        }

        // Luminous Circular D-Pad
        Box(
            modifier = Modifier
                .size(238.dp)
                .glassSurface(CircleShape, accentBorder = true),
            contentAlignment = Alignment.Center
        ) {
            IconButton(onClick = { tapKey(19) }, modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(58.dp)) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Up", tint = GenTheme.TextPrimary, modifier = Modifier.size(38.dp))
            }
            IconButton(onClick = { tapKey(20) }, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(58.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Down", tint = GenTheme.TextPrimary, modifier = Modifier.size(38.dp))
            }
            IconButton(onClick = { tapKey(21) }, modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp).size(58.dp)) {
                Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "Left", tint = GenTheme.TextPrimary, modifier = Modifier.size(38.dp))
            }
            IconButton(onClick = { tapKey(22) }, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).size(58.dp)) {
                Icon(Icons.Rounded.KeyboardArrowRight, contentDescription = "Right", tint = GenTheme.TextPrimary, modifier = Modifier.size(38.dp))
            }
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(GenTheme.HeroGradient)
                    .clickable { tapKey(23) },
                contentAlignment = Alignment.Center
            ) {
                Text("OK", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Volume pillar + controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.width(64.dp).glassSurface(RoundedCornerShape(999.dp)).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = { tapKey(24) }) { Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Vol+", tint = GenTheme.TextPrimary) }
                IconButton(onClick = { tapKey(164) }) { Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = "Mute", tint = GenTheme.AccentCyan) }
                IconButton(onClick = { tapKey(25) }) { Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = "Vol-", tint = GenTheme.TextPrimary) }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.weight(1f)) { tapKey(4) }
                    PillBtn(Icons.Rounded.Home, "Home", Modifier.weight(1f)) { tapKey(3) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillBtn(Icons.Rounded.PlayArrow, "Play/Pause", Modifier.weight(1f)) { tapKey(85) }
                    PillBtn(Icons.Rounded.CenterFocusStrong, "Focus", Modifier.weight(1f), onClick = onOpenFocus)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillBtn(Icons.Rounded.Input, "HDMI", Modifier.weight(1f)) { onOpenSettings("source") }
                    PillBtn(Icons.Rounded.Settings, "Settings", Modifier.weight(1f)) { onOpenSettings("settings") }
                }
            }
        }

        // Quick launch app strip
        if (apps.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("QUICK LAUNCH", color = GenTheme.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    apps.take(12).forEach { app ->
                        Box(
                            modifier = Modifier
                                .glassSurface(RoundedCornerShape(14.dp))
                                .clickable { onLaunch(app.pkg) }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(app.name, color = GenTheme.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun TrackpadTab(
    ip: String,
    screenWidth: Int,
    screenHeight: Int,
    onKey: (Int) -> Unit,
    onOpenKeyboard: () -> Unit,
    onNoIp: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var cursorMode by remember { mutableStateOf(true) } // true = visible mouse cursor, false = swipe D-Pad
    var sensitivity by remember { mutableFloatStateOf(1.0f) }
    var cursorX by remember(screenWidth) { mutableFloatStateOf(screenWidth / 2f) }
    var cursorY by remember(screenHeight) { mutableFloatStateOf(screenHeight / 2f) }
    var dotPos by remember { mutableStateOf(Offset.Unspecified) }
    var lastTapMs by remember { mutableLongStateOf(0L) }

    val shell = remember(ip) { if (ip.isNotBlank()) AdbTcpClient.PersistentShell(ip) else null }

    fun sendCursor(cmd: String) {
        if (ip.isBlank()) return
        scope.launch(Dispatchers.IO) { ProjectorApi.sendCursorUdp(ip, cmd) }
    }

    // Show cursor arrow centered briefly when opening Trackpad in Cursor mode, and hide on exit.
    LaunchedEffect(ip, cursorMode) {
        if (ip.isNotBlank()) {
            if (cursorMode) sendCursor("M ${cursorX.roundToInt()} ${cursorY.roundToInt()}")
            else sendCursor("H")
        }
    }
    DisposableEffect(shell, ip) {
        onDispose {
            if (ip.isNotBlank()) sendCursor("H")
            shell?.close()
        }
    }

    fun sendShell(cmd: String) {
        if (ip.isBlank()) { onNoIp(); return }
        val s = shell ?: return
        scope.launch(Dispatchers.IO) { s.sendLine(cmd) }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Mode switcher & sensitivity
        Row(
            modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = cursorMode,
                    onClick = { cursorMode = true },
                    label = { Text("Cursor", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Mouse, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = !cursorMode,
                    onClick = { cursorMode = false },
                    label = { Text("Swipe D-Pad", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Swipe, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }
            Text("${cursorX.roundToInt()}×${cursorY.roundToInt()}", color = GenTheme.TextDim, fontSize = 10.sp)
        }

        // Main Trackpad surface + Scroll Rail
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(26.dp))
                    .background(GenTheme.PadGradient)
                    .glassSurface(RoundedCornerShape(26.dp), accentBorder = true)
                    .pointerInput(ip, cursorMode, sensitivity, screenWidth, screenHeight) {
                        var lastSendMs = 0L
                        var lastSwipeFireMs = 0L
                        val swipeStepPx = with(density) {
                            (78.dp.toPx() / sensitivity.coerceIn(0.5f, 2.0f)).coerceIn(120f, 440f)
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            dotPos = down.position
                            val startPos = down.position
                            val downTime = SystemClock.uptimeMillis()
                            var totalMove = 0f
                            var swipeAccumX = 0f
                            var swipeAccumY = 0f
                            var firedSwipeDuringDrag = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    val elapsed = SystemClock.uptimeMillis() - downTime
                                    if (totalMove < 22f && elapsed < 280L) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (cursorMode) {
                                            val x = cursorX.roundToInt()
                                            val y = cursorY.roundToInt()
                                            // CursorOverlay executes `input tap x y` directly on the projector
                                            // when `C x y` arrives (100% reliable, zero phone-side shell races).
                                            sendCursor("C $x $y")
                                        } else {
                                            onKey(23) // OK
                                        }
                                    } else if (!cursorMode && !firedSwipeDuringDrag && totalMove >= swipeStepPx * 0.45f) {
                                        val dx = change.position.x - startPos.x
                                        val dy = change.position.y - startPos.y
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (abs(dx) > abs(dy)) onKey(if (dx > 0) 22 else 21)
                                        else onKey(if (dy > 0) 20 else 19)
                                    }
                                    dotPos = Offset.Unspecified
                                    break
                                }

                                val delta = change.positionChange()
                                totalMove += abs(delta.x) + abs(delta.y)
                                dotPos = change.position
                                change.consume()

                                if (cursorMode) {
                                    cursorX = (cursorX + delta.x * sensitivity * 1.45f).coerceIn(0f, screenWidth.toFloat())
                                    cursorY = (cursorY + delta.y * sensitivity * 1.45f).coerceIn(0f, screenHeight.toFloat())
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastSendMs >= 16L) {
                                        lastSendMs = now
                                        // Real-time floating vector cursor arrow over UDP :8767 (<2 ms latency!)
                                        sendCursor("M ${cursorX.roundToInt()} ${cursorY.roundToInt()}")
                                    }
                                } else {
                                    swipeAccumX += delta.x
                                    swipeAccumY += delta.y
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastSwipeFireMs >= 170L) {
                                        if (abs(swipeAccumX) >= swipeStepPx && abs(swipeAccumX) >= abs(swipeAccumY)) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onKey(if (swipeAccumX > 0) 22 else 21)
                                            swipeAccumX = 0f
                                            swipeAccumY = 0f
                                            lastSwipeFireMs = now
                                            firedSwipeDuringDrag = true
                                        } else if (abs(swipeAccumY) >= swipeStepPx && abs(swipeAccumY) > abs(swipeAccumX)) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onKey(if (swipeAccumY > 0) 20 else 19)
                                            swipeAccumX = 0f
                                            swipeAccumY = 0f
                                            lastSwipeFireMs = now
                                            firedSwipeDuringDrag = true
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                // Subtle dot grid + glow feedback where user touches
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gap = 34.dp.toPx()
                    var x = gap / 2f
                    while (x < size.width) {
                        var y = gap / 2f
                        while (y < size.height) {
                            drawCircle(Color(0x2694A3B8), radius = 1.6.dp.toPx(), center = Offset(x, y))
                            y += gap
                        }
                        x += gap
                    }
                    if (dotPos != Offset.Unspecified) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(GenTheme.AccentCyan.copy(alpha = 0.55f), Color.Transparent),
                                center = dotPos,
                                radius = 58.dp.toPx()
                            ),
                            radius = 58.dp.toPx(),
                            center = dotPos
                        )
                        drawCircle(GenTheme.AccentCyan, radius = 8.dp.toPx(), center = dotPos)
                    }
                }
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        if (cursorMode) Icons.Rounded.Mouse else Icons.Rounded.Swipe,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (cursorMode) "Drag to move cursor • Tap to click" else "Swipe in any direction • Tap = OK",
                        color = GenTheme.TextDim.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                }
            }

            // Right-edge Scroll Rail
            Column(
                modifier = Modifier
                    .width(44.dp)
                    .fillMaxHeight()
                    .glassSurface(RoundedCornerShape(22.dp))
                    .pointerInput(ip, screenWidth, screenHeight) {
                        var accum = 0f
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                accum += c.positionChange().y
                                c.consume()
                                if (abs(accum) > 70f) {
                                    val dir = if (accum < 0) 1 else -1
                                    val cx = screenWidth / 2
                                    val y1 = if (dir > 0) (screenHeight * 0.7f).roundToInt() else (screenHeight * 0.3f).roundToInt()
                                    val y2 = if (dir > 0) (screenHeight * 0.3f).roundToInt() else (screenHeight * 0.7f).roundToInt()
                                    sendShell("input touchscreen swipe $cx $y1 $cx $y2 160")
                                    accum = 0f
                                }
                            }
                        }
                    },
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Scroll Up", tint = GenTheme.AccentCyan, modifier = Modifier.padding(top = 12.dp))
                Text("S\nC\nR\nO\nL\nL", color = GenTheme.TextDim, fontSize = 9.sp, lineHeight = 12.sp)
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Scroll Down", tint = GenTheme.AccentCyan, modifier = Modifier.padding(bottom = 12.dp))
            }
        }

        // Mouse Click Buttons
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .glassSurface(RoundedCornerShape(16.dp), elevated = true)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (cursorMode) {
                            val x = cursorX.roundToInt()
                            val y = cursorY.roundToInt()
                            sendCursor("C $x $y")
                        } else onKey(23)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Left Click / OK", color = GenTheme.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .glassSurface(RoundedCornerShape(16.dp), elevated = true)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKey(4)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Right Click / Back", color = GenTheme.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // Quick row + sensitivity slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = { onKey(3) }, modifier = Modifier.size(42.dp).glassSurface(CircleShape)) {
                Icon(Icons.Rounded.Home, contentDescription = "Home", tint = GenTheme.TextPrimary, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onOpenKeyboard, modifier = Modifier.size(42.dp).glassSurface(CircleShape)) {
                Icon(Icons.Rounded.Keyboard, contentDescription = "Type", tint = GenTheme.AccentCyan, modifier = Modifier.size(20.dp))
            }
            Text("Speed", color = GenTheme.TextDim, fontSize = 11.sp)
            Slider(
                value = sensitivity,
                onValueChange = { sensitivity = it },
                valueRange = 0.5f..2.0f,
                modifier = Modifier.weight(1f)
            )
            Text("%.1fx".format(sensitivity), color = GenTheme.AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AppsTab(
    apps: List<RemoteAppInfo>,
    onLaunch: (String) -> Unit,
    onRemove: (RemoteAppInfo) -> Unit,
    onEnable: (RemoteAppInfo) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = apps.filter {
        query.isBlank() || it.name.contains(query, ignoreCase = true) || it.pkg.contains(query, ignoreCase = true)
    }
    val userApps = filtered.filter { !it.isSystem }
    val sysApps = filtered.filter { it.isSystem }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
        }
        item {
            Text("INSTALLED APPS (${userApps.size})", color = GenTheme.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
        }
        items(userApps, key = { "u_${it.pkg}" }) { app -> AppRowCard(app, onLaunch, onRemove, onEnable) }
        item {
            Spacer(Modifier.height(6.dp))
            Text("PREINSTALLED (${sysApps.size})", color = GenTheme.TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
        }
        items(sysApps, key = { "s_${it.pkg}" }) { app -> AppRowCard(app, onLaunch, onRemove, onEnable) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun AppRowCard(
    app: RemoteAppInfo,
    onLaunch: (String) -> Unit,
    onRemove: (RemoteAppInfo) -> Unit,
    onEnable: (RemoteAppInfo) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(RoundedCornerShape(16.dp))
            .clickable { if (app.launchable && app.enabled) onLaunch(app.pkg) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape).background(GenTheme.AccentCyan.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(app.name.take(1).uppercase(), color = GenTheme.AccentCyan, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (app.enabled) app.name else "${app.name} (Disabled)",
                color = if (app.enabled) GenTheme.TextPrimary else GenTheme.TextDim,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(app.pkg, color = GenTheme.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (app.enabled) {
            IconButton(onClick = { onRemove(app) }) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = GenTheme.AccentCoral)
            }
        } else {
            TextButton(onClick = { onEnable(app) }) { Text("Enable", color = GenTheme.AccentEmerald) }
        }
    }
}

@Composable
private fun FilesAndSetupTab(
    context: Context,
    ip: String,
    info: ProjectorInfo?,
    onBusy: (String?) -> Unit,
    onToast: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var roots by remember { mutableStateOf<List<StorageRoot>>(emptyList()) }
    var curPath by remember { mutableStateOf("") }
    var parentPath by remember { mutableStateOf("") }
    var curWritable by remember { mutableStateOf(true) }
    var entries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var fsError by remember { mutableStateOf<String?>(null) }
    var clipboard by remember { mutableStateOf<ClipboardItem?>(null) }
    var showMkdirDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<FsEntry?>(null) }
    var pendingRename by remember { mutableStateOf<FsEntry?>(null) }
    var showSetupSection by remember { mutableStateOf(false) }

    fun loadDir(path: String) {
        if (ip.isBlank()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) { ProjectorApi.listFs(ip, path) }
            if (res.ok) {
                curPath = res.path
                parentPath = res.parent
                curWritable = res.writable
                entries = res.entries
                fsError = null
            } else {
                fsError = res.error
            }
        }
    }

    fun refreshRootsAndDir() {
        if (ip.isBlank()) return
        scope.launch {
            val r = withContext(Dispatchers.IO) { ProjectorApi.getFsRoots(ip) }
            roots = r
            val target = curPath.ifBlank { r.firstOrNull { it.isUsb }?.path ?: r.firstOrNull()?.path.orEmpty() }
            if (target.isNotBlank()) loadDir(target)
        }
    }

    LaunchedEffect(ip) {
        if (ip.isNotBlank()) refreshRootsAndDir()
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && ip.isNotBlank()) {
            scope.launch {
                val dest = curPath.ifBlank { roots.firstOrNull { it.isUsb }?.path ?: "" }
                onBusy("Uploading to ${dest.substringAfterLast('/').ifBlank { "projector" }}…")
                val path = withContext(Dispatchers.IO) {
                    ProjectorApi.uploadUri(
                        context = context,
                        ip = ip,
                        uri = uri,
                        targetDir = dest.ifBlank { null },
                        onProgress = { sent, total ->
                            if (total > 0) {
                                val pct = ((sent * 100) / total).toInt().coerceIn(0, 100)
                                onBusy("Uploading… $pct% (${formatBytes(sent)} / ${formatBytes(total)})")
                            }
                        }
                    )
                }
                onBusy(null)
                onToast(if (path != null) "Saved: $path" else "Upload failed (check storage permission)")
                if (curPath.isNotBlank()) loadDir(curPath)
            }
        }
    }
    val wpPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && ip.isNotBlank()) {
            scope.launch {
                onBusy("Uploading wallpaper…")
                val path = withContext(Dispatchers.IO) { ProjectorApi.uploadUri(context, ip, uri, asWallpaper = true) }
                onBusy(null)
                onToast(if (path != null) "Wallpaper updated!" else "Wallpaper upload failed")
                onRefresh()
            }
        }
    }
    val focusPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && ip.isNotBlank()) {
            scope.launch {
                onBusy("Uploading focus image…")
                val path = withContext(Dispatchers.IO) { ProjectorApi.uploadUri(context, ip, uri, asFocusImage = true) }
                onBusy(null)
                onToast(if (path != null) "Custom focus image active!" else "Focus image upload failed")
                onRefresh()
            }
        }
    }

    if (showMkdirDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showMkdirDialog = false },
            containerColor = GenTheme.GlassElevated,
            title = { Text("New Folder", color = GenTheme.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Folder name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = name.trim()
                    showMkdirDialog = false
                    if (clean.isNotEmpty() && curPath.isNotEmpty()) {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { ProjectorApi.mkdirFs(ip, "$curPath/$clean") }
                            onToast(if (ok) "Created $clean" else "Could not create folder")
                            loadDir(curPath)
                        }
                    }
                }) { Text("Create", color = GenTheme.AccentCyan) }
            },
            dismissButton = { TextButton(onClick = { showMkdirDialog = false }) { Text("Cancel", color = GenTheme.TextSecondary) } }
        )
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = GenTheme.GlassElevated,
            title = { Text("Delete ${entry.name}?", color = GenTheme.TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(if (entry.isDir) "Deletes this folder and everything inside it on the projector." else "Deletes this file permanently from the projector.", color = GenTheme.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        onBusy("Deleting ${entry.name}…")
                        val ok = withContext(Dispatchers.IO) { ProjectorApi.deleteFs(ip, entry.path) }
                        onBusy(null)
                        onToast(if (ok) "Deleted ${entry.name}" else "Delete failed")
                        loadDir(curPath)
                        refreshRootsAndDir()
                    }
                }) { Text("Delete", color = GenTheme.AccentCoral) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = GenTheme.TextSecondary) } }
        )
    }

    pendingRename?.let { entry ->
        var newName by remember(entry) { mutableStateOf(entry.name) }
        AlertDialog(
            onDismissRequest = { pendingRename = null },
            containerColor = GenTheme.GlassElevated,
            title = { Text("Rename", color = GenTheme.TextPrimary, fontWeight = FontWeight.Bold) },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val clean = newName.trim()
                    pendingRename = null
                    if (clean.isNotEmpty() && clean != entry.name) {
                        val dst = entry.path.substringBeforeLast('/') + "/" + clean
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { ProjectorApi.moveFs(ip, entry.path, dst) }
                            onToast(if (ok) "Renamed to $clean" else "Rename failed")
                            loadDir(curPath)
                        }
                    }
                }) { Text("Rename", color = GenTheme.AccentCyan) }
            },
            dismissButton = { TextButton(onClick = { pendingRename = null }) { Text("Cancel", color = GenTheme.TextSecondary) } }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Storage Root Selector (USB + Internal)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            roots.forEach { root ->
                val selected = curPath == root.path || curPath.startsWith("${root.path}/")
                val freeGb = "%.1f GB free".format(root.freeMb / 1024f)
                FilterChip(
                    selected = selected,
                    onClick = { loadDir(root.path) },
                    leadingIcon = {
                        Icon(
                            if (root.isUsb) Icons.Rounded.Usb else Icons.Rounded.Storage,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("${root.label} • $freeGb", fontSize = 11.sp) }
                )
            }
            FilterChip(
                selected = showSetupSection,
                onClick = { showSetupSection = !showSetupSection },
                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Setup & BtRelay", fontSize = 11.sp) }
            )
        }

        if (showSetupSection) {
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(16.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // BtRelay Audio Auto-Start card
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (info?.btrelayRunning == true) "BtRelay Audio: LIVE" else "BtRelay Audio: Stopped",
                            color = if (info?.btrelayRunning == true) GenTheme.AccentEmerald else GenTheme.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(info?.btrelayStatus ?: "Auto-starts after projector boot", color = GenTheme.TextDim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            val running = info?.btrelayRunning == true
                            val ok = withContext(Dispatchers.IO) {
                                if (running) ProjectorApi.stopBtRelay(ip) else ProjectorApi.startBtRelay(ip)
                            }
                            onToast(if (ok) (if (running) "BtRelay stopped" else "BtRelay started") else "Action failed")
                            delay(600)
                            onRefresh()
                        }
                    }) {
                        Text(if (info?.btrelayRunning == true) "Stop" else "Start", color = GenTheme.AccentCyan, fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Auto-Start BtRelay on Boot", color = GenTheme.TextSecondary, fontSize = 12.sp)
                    Switch(
                        checked = info?.btrelayAutoStart ?: true,
                        onCheckedChange = { on ->
                            scope.launch {
                                withContext(Dispatchers.IO) { ProjectorApi.setBtRelayAutoStart(ip, on) }
                                onRefresh()
                            }
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Open GenProjector on Boot", color = GenTheme.TextSecondary, fontSize = 12.sp)
                    Switch(
                        checked = info?.autoHome ?: true,
                        onCheckedChange = { on ->
                            scope.launch {
                                withContext(Dispatchers.IO) { ProjectorApi.setAutoHome(ip, on) }
                                onRefresh()
                            }
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Manual Focus on Startup", color = GenTheme.TextSecondary, fontSize = 12.sp)
                    Switch(
                        checked = info?.startupFocus ?: true,
                        onCheckedChange = { on ->
                            scope.launch {
                                withContext(Dispatchers.IO) { ProjectorApi.setStartupFocus(ip, on) }
                                onRefresh()
                            }
                        }
                    )
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("night" to "tvOS Night", "golden" to "tvOS Golden", "alpine" to "Alpine", "silk" to "Silk", "dark" to "Dark").forEach { (id, label) ->
                        FilterChip(
                            selected = info?.wallpaper == id,
                            onClick = { scope.launch { withContext(Dispatchers.IO) { ProjectorApi.setWallpaper(ip, id) }; onRefresh() } },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { wpPicker.launch("image/*") }, modifier = Modifier.weight(1f)) {
                        Text("Wallpaper", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { focusPicker.launch("image/*") }, modifier = Modifier.weight(1f)) {
                        Text("Focus Chart", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            val mb = withContext(Dispatchers.IO) { ProjectorApi.trimRam(ip) }
                            onToast(if (mb != null) "Free RAM: $mb MB" else "Failed")
                            onRefresh()
                        }
                    }, modifier = Modifier.weight(1f)) {
                        Text("Trim RAM", fontSize = 11.sp)
                    }
                }
            }
        }

        // Toolbar: Up, Upload, New Folder, Refresh
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { if (parentPath.isNotBlank()) loadDir(parentPath) },
                enabled = parentPath.isNotBlank(),
                modifier = Modifier.size(38.dp).glassSurface(CircleShape)
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Up", tint = if (parentPath.isNotBlank()) GenTheme.TextPrimary else GenTheme.TextDim, modifier = Modifier.size(18.dp))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GenTheme.HeroGradient)
                    .clickable { filePicker.launch("*/*") },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Upload Here", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            IconButton(
                onClick = { showMkdirDialog = true },
                modifier = Modifier.size(38.dp).glassSurface(CircleShape)
            ) {
                Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New Folder", tint = GenTheme.AccentCyan, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { refreshRootsAndDir() },
                modifier = Modifier.size(38.dp).glassSurface(CircleShape)
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = GenTheme.TextPrimary, modifier = Modifier.size(18.dp))
            }
        }

        // Current path breadcrumb
        Text(
            text = (if (curPath.isBlank()) "Waiting for projector…" else curPath) + if (curPath.isNotBlank() && !curWritable) " (read-only)" else "",
            color = GenTheme.TextDim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        // Sticky Clipboard Paste Bar (Copy / Cut -> Paste anywhere across Internal <-> USB)
        clipboard?.let { clip ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .glassSurface(RoundedCornerShape(14.dp), elevated = true, accentBorder = true)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (clip.op == "copy") "Copied — ready to paste" else "Cut — ready to move",
                        color = GenTheme.AccentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(clip.name, color = GenTheme.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        val dest = curPath
                        scope.launch {
                            onBusy(if (clip.op == "copy") "Copying ${clip.name}…" else "Moving ${clip.name}…")
                            val ok = withContext(Dispatchers.IO) {
                                if (clip.op == "copy") ProjectorApi.copyFs(ip, clip.path, dest)
                                else ProjectorApi.moveFs(ip, clip.path, dest)
                            }
                            onBusy(null)
                            if (ok) {
                                clipboard = null
                                onToast("Done!")
                                loadDir(dest)
                            } else {
                                onToast("Paste failed (check folder permissions)")
                            }
                        }
                    }) { Text("Paste Here", color = GenTheme.AccentEmerald, fontWeight = FontWeight.Bold) }
                    IconButton(onClick = { clipboard = null }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = GenTheme.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (fsError != null) {
            Text(fsError!!, color = GenTheme.AccentCoral, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(entries, key = { it.path }) { entry ->
                var menuOpen by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassSurface(RoundedCornerShape(14.dp))
                        .clickable {
                            if (entry.isDir) loadDir(entry.path)
                            else scope.launch {
                                val ok = withContext(Dispatchers.IO) { ProjectorApi.openFs(ip, entry.path) }
                                if (!ok) onToast("No app on projector can open ${entry.name}")
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = fileIconFor(entry),
                        contentDescription = null,
                        tint = if (entry.isDir) GenTheme.AccentAmber else GenTheme.AccentCyan,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, color = GenTheme.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (entry.isDir) "Folder" else formatBytes(entry.size), color = GenTheme.TextDim, fontSize = 10.sp)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Actions", tint = GenTheme.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (!entry.isDir) {
                                DropdownMenuItem(
                                    text = { Text("Open on Projector") },
                                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) },
                                    onClick = {
                                        menuOpen = false
                                        scope.launch { withContext(Dispatchers.IO) { ProjectorApi.openFs(ip, entry.path) } }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Download to Phone") },
                                    leadingIcon = { Icon(Icons.Rounded.Download, null) },
                                    onClick = {
                                        menuOpen = false
                                        scope.launch {
                                            onBusy("Downloading ${entry.name}…")
                                            val saved = withContext(Dispatchers.IO) { ProjectorApi.downloadToPhone(context, ip, entry.path, entry.name) }
                                            onBusy(null)
                                            onToast(if (saved != null) "Saved to $saved" else "Download failed")
                                        }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Copy") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                onClick = { menuOpen = false; clipboard = ClipboardItem("copy", entry.path, entry.name) }
                            )
                            DropdownMenuItem(
                                text = { Text("Cut (Move)") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCut, null) },
                                onClick = { menuOpen = false; clipboard = ClipboardItem("move", entry.path, entry.name) }
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                                onClick = { menuOpen = false; pendingRename = entry }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = GenTheme.AccentCoral) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = GenTheme.AccentCoral) },
                                onClick = { menuOpen = false; pendingDelete = entry }
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(14.dp)) }
        }
    }
}

private fun fileIconFor(entry: FsEntry): ImageVector {
    if (entry.isDir) return Icons.Rounded.Folder
    return when (entry.name.substringAfterLast('.', "").lowercase()) {
        "mp4", "mkv", "avi", "mov", "webm", "m4v" -> Icons.Rounded.Movie
        "mp3", "wav", "flac", "m4a", "aac", "ogg" -> Icons.Rounded.MusicNote
        "jpg", "jpeg", "png", "webp", "gif" -> Icons.Rounded.Image
        "apk" -> Icons.Rounded.Android
        "zip", "rar", "7z" -> Icons.Rounded.FolderZip
        else -> Icons.Rounded.InsertDriveFile
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return "%.1f KB".format(bytes / 1024f)
    if (bytes < 1024L * 1024L * 1024L) return "%.1f MB".format(bytes / (1024f * 1024f))
    return "%.2f GB".format(bytes / (1024f * 1024f * 1024f))
}

@Composable
private fun CircleIconBtn(icon: ImageVector, tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp).glassSurface(CircleShape, elevated = true)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun PillBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(50.dp)
            .glassSurface(RoundedCornerShape(16.dp), elevated = true)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = GenTheme.TextPrimary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = GenTheme.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
