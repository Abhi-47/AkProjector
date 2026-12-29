package com.genprojector.remote

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BgDark = Color(0xFF0F1115)
private val CardDark = Color(0xFF1D2027)
private val CardElevated = Color(0xFF282C36)
private val AccentBlue = Color(0xFF8AB4F8)
private val AccentGreen = Color(0xFF34D399)
private val AccentRed = Color(0xFFF87171)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BgDark, surface = CardDark, primary = AccentBlue)) {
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

    // Auto-discover projector beacon on Wi-Fi
    LaunchedEffect(Unit) {
        if (ip.isNotBlank()) refreshAll()
        while (true) {
            val found = withContext(Dispatchers.IO) { ProjectorApi.listenOnceForBeacon(2200) }
            if (found != null) {
                if (ip.isBlank() || ip == found.ip) {
                    saveIp(found.ip)
                    refreshAll()
                }
            }
            delay(3500)
        }
    }

    if (showIpDialog) {
        var draft by remember(ip) { mutableStateOf(ip) }
        AlertDialog(
            onDismissRequest = { showIpDialog = false },
            containerColor = CardDark,
            title = { Text("Projector IP", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("e.g. 10.167.135.145") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saveIp(draft)
                    showIpDialog = false
                    refreshAll()
                }) { Text("Connect", color = AccentBlue) }
            },
            dismissButton = {
                TextButton(onClick = { showIpDialog = false }) { Text("Cancel", color = TextMuted) }
            }
        )
    }

    if (showTextDialog) {
        var txt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            containerColor = CardDark,
            title = { Text("Type on Projector", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = txt,
                    onValueChange = { txt = it },
                    label = { Text("Search / text") },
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
                }) { Text("Send", color = AccentBlue) }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Cancel", color = TextMuted) }
            }
        )
    }

    pendingRemove?.let { app ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            containerColor = CardDark,
            title = { Text("Remove ${app.name}?", color = TextPrimary) },
            text = {
                Text(
                    if (app.isSystem) "Preinstalled system app — will be disabled safely (can be re-enabled anytime)."
                    else "Uninstalls ${app.pkg} from the projector.",
                    color = TextMuted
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
                            // Fallback to system uninstall prompt via launcher
                            val ok = withContext(Dispatchers.IO) { ProjectorApi.removeAppDialog(target, app.pkg) }
                            toast(if (ok) "Confirm removal on projector" else "Remove failed: ${res.output}")
                        }
                    }
                }) { Text(if (app.isSystem) "Disable" else "Uninstall", color = AccentRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel", color = TextMuted) }
            }
        )
    }

    Scaffold(
        containerColor = BgDark,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF15181F)) {
                val items = listOf(
                    Triple("Remote", Icons.Rounded.SettingsRemote, 0),
                    Triple("Apps", Icons.Rounded.Apps, 1),
                    Triple("Files", Icons.Rounded.FolderOpen, 2)
                )
                items.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = tab == idx,
                        onClick = { tab = idx; if (idx == 1) refreshAll() },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted,
                            indicatorColor = AccentBlue.copy(alpha = 0.14f)
                        )
                    )
                }
            }
        }
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad)) {
            // Top connection pill (GenTV Remote style)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CardDark)
                        .clickable { showIpDialog = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = if (info != null) AccentGreen else TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = info?.let { "${it.model.take(18)} • ${it.ip}" } ?: if (ip.isBlank()) "Tap to set IP" else "Searching ($ip)...",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { refreshAll() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = AccentBlue)
                }
            }

            if (busyMsg != null) {
                Text(busyMsg!!, color = AccentBlue, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }

            when (tab) {
                0 -> RemoteTab(
                    apps = apps.filter { it.launchable },
                    onKey = ::sendKey,
                    onOpenKeyboard = { showTextDialog = true },
                    onOpenFocus = {
                        scope.launch { withContext(Dispatchers.IO) { ProjectorApi.openFocus(ip) } }
                    },
                    onOpenSettings = { kind ->
                        scope.launch { withContext(Dispatchers.IO) { ProjectorApi.openSettings(ip, kind) } }
                    },
                    onLaunch = { pkg ->
                        scope.launch { withContext(Dispatchers.IO) { ProjectorApi.launchApp(ip, pkg) } }
                    }
                )
                1 -> AppsTab(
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
                2 -> FilesAndSetupTab(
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

@Composable
private fun RemoteTab(
    apps: List<RemoteAppInfo>,
    onKey: (Int) -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenSettings: (String) -> Unit,
    onLaunch: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Top utility bar (Power, Keyboard, Menu, Mute)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(CardDark)
                .padding(vertical = 8.dp, horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            CircleIconBtn(Icons.Rounded.PowerSettingsNew, AccentRed) { onKey(26) }
            CircleIconBtn(Icons.Rounded.Keyboard, AccentBlue, onClick = onOpenKeyboard)
            CircleIconBtn(Icons.Rounded.Menu, TextPrimary) { onKey(82) }
            CircleIconBtn(Icons.AutoMirrored.Rounded.VolumeOff, TextPrimary) { onKey(164) }
        }

        // Circular D-Pad (GenTV Remote style)
        Box(
            modifier = Modifier.size(236.dp).clip(CircleShape).background(CardDark),
            contentAlignment = Alignment.Center
        ) {
            IconButton(onClick = { onKey(19) }, modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(56.dp)) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Up", tint = TextPrimary, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = { onKey(20) }, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).size(56.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Down", tint = TextPrimary, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = { onKey(21) }, modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp).size(56.dp)) {
                Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "Left", tint = TextPrimary, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = { onKey(22) }, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(56.dp)) {
                Icon(Icons.Rounded.KeyboardArrowRight, contentDescription = "Right", tint = TextPrimary, modifier = Modifier.size(36.dp))
            }
            Box(
                modifier = Modifier.size(86.dp).clip(CircleShape).background(BgDark).clickable { onKey(23) },
                contentAlignment = Alignment.Center
            ) {
                Text("OK", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Volume pillar + center Back/Home/Play/Focus + Source/Settings
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.width(64.dp).clip(RoundedCornerShape(999.dp)).background(CardDark).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = { onKey(24) }) { Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Vol+", tint = TextPrimary) }
                IconButton(onClick = { onKey(164) }) { Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = "Mute", tint = AccentBlue) }
                IconButton(onClick = { onKey(25) }) { Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = "Vol-", tint = TextPrimary) }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.weight(1f)) { onKey(4) }
                    PillBtn(Icons.Rounded.Home, "Home", Modifier.weight(1f)) { onKey(3) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillBtn(Icons.Rounded.PlayArrow, "Play/Pause", Modifier.weight(1f)) { onKey(85) }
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
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                apps.take(10).forEach { app ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardDark)
                            .clickable { onLaunch(app.pkg) }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(app.name, color = TextPrimary, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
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
                placeholder = { Text("Search apps...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
        }
        item {
            Text("Installed Apps (${userApps.size})", color = TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        items(userApps, key = { "u_${it.pkg}" }) { app ->
            AppRowCard(app, onLaunch, onRemove, onEnable)
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text("Preinstalled (${sysApps.size})", color = TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        items(sysApps, key = { "s_${it.pkg}" }) { app ->
            AppRowCard(app, onLaunch, onRemove, onEnable)
        }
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
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .clickable { if (app.launchable && app.enabled) onLaunch(app.pkg) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(CircleShape).background(CardElevated),
            contentAlignment = Alignment.Center
        ) {
            Text(app.name.take(1).uppercase(), color = AccentBlue, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (app.enabled) app.name else "${app.name} (Disabled)",
                color = if (app.enabled) TextPrimary else TextMuted,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(app.pkg, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (app.enabled) {
            IconButton(onClick = { onRemove(app) }) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = AccentRed)
            }
        } else {
            TextButton(onClick = { onEnable(app) }) { Text("Enable", color = AccentGreen) }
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
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && ip.isNotBlank()) {
            scope.launch {
                onBusy("Sending file to projector...")
                val path = withContext(Dispatchers.IO) { ProjectorApi.uploadUri(context, ip, uri, asWallpaper = false) }
                onBusy(null)
                onToast(if (path != null) "Saved to projector: $path" else "Upload failed")
            }
        }
    }
    val wpPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && ip.isNotBlank()) {
            scope.launch {
                onBusy("Uploading wallpaper...")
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
                onBusy("Uploading focus image...")
                val path = withContext(Dispatchers.IO) { ProjectorApi.uploadUri(context, ip, uri, asFocusImage = true) }
                onBusy(null)
                onToast(if (path != null) "Custom focus image active on projector!" else "Focus image upload failed")
                onRefresh()
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Files & Projector Setup", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "Because projector File Manager cannot browse phone MTP over USB, send videos/photos/APKs directly over Wi-Fi here.",
            color = TextMuted,
            fontSize = 12.sp
        )

        ActionCard("Send File / Video / APK to Projector", "Uploads to Download/GenProjector on the projector", Icons.Rounded.UploadFile) {
            filePicker.launch("*/*")
        }
        ActionCard("Upload Custom Wallpaper", "Choose any photo from your phone", Icons.Rounded.Wallpaper) {
            wpPicker.launch("image/*")
        }
        ActionCard("Upload Custom Focus Image", "Set your own sharpness chart & open it on projector", Icons.Rounded.CenterFocusStrong) {
            focusPicker.launch("image/*")
        }

        // Built-in wallpaper selector
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardDark).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Launcher Wallpaper", color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("alpine" to "Alpine Lake", "silk" to "Silk Blue", "dark" to "Midnight").forEach { (id, label) ->
                    FilterChip(
                        selected = info?.wallpaper == id,
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { ProjectorApi.setWallpaper(ip, id) }
                                onRefresh()
                            }
                        },
                        label = { Text(label) }
                    )
                }
            }
        }

        // Startup Focus Screen toggle
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardDark).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Manual Focus on Startup", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Text("Show calibration focus screen first when projector opens GenProjector", color = TextMuted, fontSize = 11.sp)
            }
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

        ActionCard("Open Manual Focus Screen Now", "Dial focus sharp before watching", Icons.Rounded.CenterFocusStrong) {
            scope.launch { withContext(Dispatchers.IO) { ProjectorApi.openFocus(ip) } }
        }
        ActionCard("Free Projector RAM", info?.let { "Currently ${it.freeRamMb} MB free" } ?: "Trim background apps", Icons.Rounded.CleaningServices) {
            scope.launch {
                val mb = withContext(Dispatchers.IO) { ProjectorApi.trimRam(ip) }
                onToast(if (mb != null) "Projector RAM: $mb MB free" else "Failed")
                onRefresh()
            }
        }
    }
}

@Composable
private fun ActionCard(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextMuted, fontSize = 11.sp)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextMuted)
    }
}

@Composable
private fun CircleIconBtn(icon: ImageVector, tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(46.dp).clip(CircleShape).background(CardElevated)) {
        Icon(icon, contentDescription = null, tint = tint)
    }
}

@Composable
private fun PillBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = TextPrimary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
