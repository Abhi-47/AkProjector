# AkProjector — Complete Project Memory & Context

> **For future AI chats / contributors:** Read this file first when opening this repository to pick up with **100% verified hardware specs, architecture, rename history, audit fixes, and hard-won boot-safety rules.** **Keep all 3 repositories (`AkProjector`, `AkCast`, `BtRelay`) strictly separate — never merge.**

*Last updated: 2027-01-02*

---

## 1. All Repositories (Strictly Separate, under `Abhi-47`)

| Repo | Renamed From | Latest Release | Commit | Packages / APKs |
| :--- | :--- | :--- | :--- | :--- |
| **[`Abhi-47/AkProjector`](https://github.com/Abhi-47/AkProjector)** *(this repo)* | `GenProjector` (2026-12-31) | **[`v2.1.2`](https://github.com/Abhi-47/AkProjector/releases/tag/v2.1.2)** | `d16be76` | `com.akprojector.launcher` (`AkProjector-Launcher.apk`, `versionCode=10`) · `com.akprojector.remote` (`AkProjector-Remote.apk`, `versionCode=10`, UI header `AkRemote`) |
| **[`Abhi-47/AkCast`](https://github.com/Abhi-47/AkCast)** | `GenCast` (2026-12-31) | **[`v2.0.1`](https://github.com/Abhi-47/AkCast/releases/tag/v2.0.1)** | `1cd12c2` | `com.akcast.sender` (`AkCast-Sender.apk`, `versionCode=4`) · `com.akcast.receiver` (`AkCast-Receiver.apk`, `versionCode=4`, label `AkCast TV`) |
| **[`Abhi-47/BtRelay`](https://github.com/Abhi-47/BtRelay)** | — | **[`v1.3.5`](https://github.com/Abhi-47/BtRelay/releases/tag/v1.3.5)** | `52d686d` | `com.btrelay.app` (`BtRelay.apk`, `versionCode=15`) · `com.btrelay.sender` (`BtRelay-ProjectorSender.apk`, `versionCode=15`) |

- **Design / Third-Party Licenses in `AkProjector`:**
  - Depth-effect Night/Golden scenes & tvOS 26 Liquid Glass inspiration: Apache-2.0 [`techgenius1/tvOS-Launcher`](https://github.com/techgenius1/tvOS-Launcher) (`THIRD_PARTY_TVOS_LICENSE.txt`).
  - Alpine Midnight remote & original layout inspiration: MIT [`Elaine-Lynn/GenTV`](https://github.com/Elaine-Lynn/GenTV) (`LICENSE`).
- **Clean reinstall note after `Gen* → Ak*` rename:** Package IDs changed (`com.genprojector.*` → `com.akprojector.*`, `com.gencast.*` → `com.akcast.*`) and discovery beacons changed (`GPJD` → `AKJD`, `GCST` → `AKCT`). Always uninstall old `Gen*` apps before installing `Ak*`.

---

## 2. Target Hardware & Network Profile

### Projector (EGate Atom 4X / HiSilicon)
- **SoC / Model:** `Hisilicon HiDPTAndroid Hi3751V350` (`EO9026`, `Newlink LT6XX`)
- **OS / ABI:** Android 12 (API 31), **`armeabi-v7a` (32-bit only)**, `userdebug/dev-keys`, `SELinux Permissive`
- **Display:** `1920x1080` physical resolution
- **Hardware Video Decoder:** **`OMX.hisi.video.decoder.avc`** (H.264/AVC hardware decode — great for `AkCast` and for `TizenTube Cobalt` when set to AVC/H.264)
- **RAM:** **`972 MB` total** (~`295–371 MB` free after `optimize_tizentube.sh` + `RGB_565` wallpapers)
- **Focus:** **Manual focus ring only** (no motor / no autofocus — never show "Open Focus Motor")
- **Missing system package:** **No `com.android.systemui`** (`MediaProjection` always returns `resultCode=0`)
- **ADB:** `persist.adb.tcp.port=5555`, `ro.adb.secure` empty (unauthenticated TCP ADB listening on `*:5555`, including **`127.0.0.1:5555`** from inside apps!)
- **Wi-Fi:** Dual-band — supports **`5 GHz` (`5180 MHz [36]` & `5745 MHz [149]`, Wi-Fi 5 / 802.11ac)**. Verified live on `AndroidAP` **5180 MHz**, `RSSI -38 to -45 dBm`, **180 Mbps Tx / 200 Mbps Rx**.
  - *Why 5 GHz matters:* On 2.4 GHz (`2412 MHz`), hotspot ping spiked `5.1–83.1 ms` (`21.8 ms` jitter).
- **USB Storage:** `/storage/sda1` (`931 GB` exFAT, ~`812–832 GB` free, `MediaStore` volume `6bd7-bfde`).
- **Rotating Hotspot IP History:** `10.167.135.145` → `10.192.160.145` → **`172.22.185.145`** (2026-12-31). Android hotspot randomizes subnets — auto-discovered via UDP `:8766` (`AKJD`), and `AkRemote` auto-switches to any new beacon IP when disconnected (with `MulticastLock`).

### Host Phone
- **`OnePlus CPH2807`** (`OP6505L1`, Android 17 API 37). Hotspot: `AndroidAP` (**5 GHz / 5180 MHz**).
- Note: Modern Android phones expose **MTP only** (no USB Mass Storage), so stock `Newlink FileManager` cannot browse phone files over USB. Use `AkRemote` Wi-Fi File Manager or `http://<projector-ip>:8765/`.
- **Why phone Bluetooth A2DP Sink isn't used:** Ported OnePlus ROM crashes on A2DP Sink paths, and `boAt Rockerz 558 ANC` headphones cannot relay audio back to a phone. Wi-Fi streaming (`BtRelay` + `AkCast`) is the reliable path.

---

## 3. Critical Boot-Safety Rules (NEVER VIOLATE)

> **Hard-won lesson:** Disabling `com.newlink.nlprovision` AND/OR writing `/data/local/nlsu/update_after_boot.sh` (`init.bigfish.rc:261` with `busybox setsid`) hung this projector indefinitely on the `loading` boot screen, forcing a factory reset.

- **NEVER** disable `com.newlink.nlprovision` (`priority=29` HOME handler in `/system`).
- **NEVER** disable `com.newlink.overseaslauncher`.
- **NEVER** write `/data/local/nlsu/update_after_boot.sh` or modify `/system` or `/vendor`.
- **Safe default `HOME`:** `HomeRedirectService` (`AccessibilityService`) watches **only** `com.newlink.overseaslauncher` window transitions and immediately brings `com.akprojector.launcher/.HomeActivity` forward (`FLAG_ACTIVITY_NO_ANIMATION`).
  - Always **append** to `enabled_accessibility_services` — **preserve** `com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService`:
    `com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService:com.akprojector.launcher/com.akprojector.launcher.HomeRedirectService`
- **Safe `BtRelay` auto-start:** `BootReceiver` (`BOOT_COMPLETED`) and `HomeActivity.onCreate()` invoke `LocalAdb.ensureBtRelayRunning()` via **`127.0.0.1:5555`** *after* Android finishes booting. Zero boot-hang risk.
- **Speaker-safe `BtRelay` (`v1.3.5`):** `ShellCaptureMain` dynamically releases `REMOTE_SUBMIX` when no Host or Receiver is connected (`STANDBY (Projector Speaker)`), so built-in projector speakers stay ON automatically!

---

## 4. `AkProjector` Features & Architecture (`v2.1.2`)
- **tvOS 26 Liquid Glass Home (`HomeActivity.kt`):**
  - Pure Android framework (zero Compose/AndroidX runtime overhead for 972 MB RAM).
  - Layered depth wallpapers (`wp_tvos_night` + `_fg`, `wp_tvos_golden` + `_fg`, `RGB_565` backgrounds + `ARGB_8888` mountain cutouts) with giant `124sp` translucent clock (`top=56dp`), plus `Alpine`, `Silk`, `Dark`, and `Custom`.
  - Centered concentric Liquid Glass bottom dock (`clipChildren=false`, `clipToPadding=false`, rounded squircles with `ViewOutlineProvider`), floating focus tooltip, `TizenTube Cobalt` #1, `VLC` #2, `AkCast` #3, and `⊞ All Apps & Manage` last tile.
  - Top-right `≡` button AND **D-Pad Up** (intercepted on `ACTION_DOWN`!) open the frosted **Control Center**:
    - Wi-Fi IP · Bluetooth · Memory gauge + cleaner · **`BtRelay Audio`** live status (`Standby (Speaker ON)` / `Paused (Speaker ON)` / `LIVE • Tap to stop` / `Stopped • Tap to start`, crisp `#0F172A` text when focused, `600 ms` settle after toggle) · Manual Focus · **Boost YouTube** · HDMI Input · Settings · Quick actions (`Apps`, `Scene`, `Focus Boot`, `Boost RAM`).
  - **Manage/Remove apps directly on TV:** Hold OK (>550 ms) or press **Menu** (`ACTION_DOWN`) on any dock or All Apps tile → `Boost RAM & Open / Open`, `Uninstall` (or safe `Disable` for non-protected system apps), `App Info`, `Cancel`. Protected packages (`nlprovision`, `overseaslauncher`, `rmservice`, `packageinstaller`) cannot be disabled.
  - **YouTube (`TizenTube Cobalt`) lag prevention:** Releases wallpaper bitmaps in `onStop()` and `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)`; calls `LocalAdb.boostForVideoApp(keepPkg)` when launching video apps (`TizenTube`, `YouTube`, `Netflix`, `VLC`, `AkCast`).
- **Companion Phone Remote (`AkRemote` / `com.akprojector.remote`):**
  - Alpine Midnight Compose UI, adaptive vector logo, `MulticastLock` + auto-switch beacon IP on disconnect.
  - Tabs: **Remote** (D-pad, swipe D-pad, Focus, Home, Back, Volume, Power), **Trackpad** (floating vector cursor over UDP `:8767`, `LocalAdb` `input tap` clicks), **Apps**, **Files** (full Wi-Fi File Manager with Internal/USB roots, copy/cut/paste/upload/download/delete, wallpaper chips including `tvOS Night` & `tvOS Golden`, `BtRelay` start/stop/auto-start, `Open on Boot`).
- **Embedded Web File Manager & REST API (`RemoteServer.kt`, `HTTP :8765`):**
  - HTML-escaped (`esc()`) filenames in `WEB_FILE_MANAGER_HTML` (`v2.1.2`).
  - Discovers USB drives via `StorageManager` + `/proc/mounts` (works even when `/storage` is `drwx--x--x`), uploads via `MediaStore` fallback (bypasses exFAT `open(O_CREAT)` `EPERM`).
- **Manual Focus Chart (`FocusScreenActivity.kt`):** Crisp Siemens-star focus test chart + optional custom uploaded image.
- **Cursor Overlay (`CursorOverlay.kt`, `UDP :8767`):** Floating white/cyan arrow via `TYPE_APPLICATION_OVERLAY` (auto-hides after 6s, coordinates clamped to display bounds in `v2.1.2`) + executes `input tap x y` directly via `LocalAdb`.

---

## 5. Ports & Protocol Map
| Port | Protocol | Service / Format |
| :--- | :--- | :--- |
| `8765` | TCP/HTTP | `AkProjector` REST API + Web File Manager (`GET /`, `/status`, `/apps`, `/launch`, `/remove`, `/focus`, `/settings`, `/wallpaper`, `/startupfocus`, `/autohome`, `/btrelay/*`, `/trimram`, `/upload`, `/fs/*`) |
| `8766` | UDP | `AkProjector` discovery beacon: `AKJD\|<model>\|<ip>\|8765` (every 2s) |
| `8767` | UDP | `AkProjector` cursor overlay: `M <x> <y>`, `C <x> <y>`, `H` |
| `9100` | TCP | `AkCast` stream (`[type:1][len:4 BE][ptsUs:8 BE][payload]`; `'K'` back-channel requests IDR) |
| `9101` | UDP | `AkCast` discovery beacon: `AKCT\|<model>\|<ip>\|9100` (every 1.5s) |
| `5004` | UDP | `BtRelay` Projector/PC → Host incoming audio (`BTR1` or raw PCM16LE) |
| `5005` | UDP | `BtRelay` Host/Projector → Receiver audio (Unicast + Multicast `239.255.42.99`) |
| `5006` | UDP | `BtRelay` control: `BTRJ\|...` (join/keepalive + role), `BTRL\|...` (leave), `BTRP` (probe) |
| `5007` | UDP | `BtRelay` discovery beacon: `BTRD\|<name>\|<streamPort>\|<ctrlPort>\|<input>\|<mode>` |
| `5008` | UDP | `BtRelay` Host → Projector remote control (`BTPC\|PING/PAUSE/RESUME/MUTE/RATE/ADPCM` → `BTPS\|...`) |
| `5555` | TCP | Local/LAN `adbd` (unauthenticated on Hi3751V350) |

---

## 6. Projector App State & Pending Upgrades

### Currently Installed on Projector (verified 2026-12-31 at `172.22.185.145`)
- `com.akprojector.launcher` (`v2.1.1`) — **pending update to `v2.1.2`**
- `com.akcast.receiver` (`v2.0.0`) — **pending update to `v2.0.1`**
- `com.btrelay.sender` (`v1.3.4`, stopped manually to restore speaker) — **pending update to `v1.3.5` (auto-releases `REMOTE_SUBMIX` in standby!)**
- `io.gh.reisxd.tizentube.cobalt` (`TizenTube Cobalt v2.0.3`, `#1` dock — ad-free YouTube TV; set **Video Codec → AVC/H.264, `1080p/720p 30fps`** inside app settings; note stock `com.google.android.youtube.tv` is dock `#6` and still shows ads)
- `org.videolan.vlc` (`VLC 3.7.1`, `armeabi-v7a`, `#2` dock)

### 24 Harmless Bloatware Packages Disabled (`pm disable-user --user 0`)
`com.tcl.movieark`, `com.zhiying.appstore`, `com.mobisystems.editor.office_registered`, `com.newlink.isuperred.ijkplayerdemo`, `com.newlink.autotest`, `com.newlink.tvtestingtools`, `com.newlink.screensaver`, `com.newlink.wtprovision`, `com.android.bips`, `com.android.printspooler`, `com.android.cellbroadcastreceiver`, `com.android.cellbroadcastservice`, `com.android.cameraextensions`, `com.android.bookmarkprovider`, `com.android.providers.blockednumber`, `com.android.providers.userdictionary`, `com.android.backupconfirm`, `com.android.sharedstoragebackup`, `com.android.wallpaperbackup`, `com.android.wallpapercropper`, `com.android.hotspot2.osulogin`, `com.android.bluetoothmidiservice`, `com.android.soundpicker`, `com.android.dynsystem`.

### Next Reconnect Checklist (run once projector is online)
1. Discover projector IP via `UDP :8766` (`AKJD`) beacon and `adb connect <IP>:5555`.
2. Install (uninstall first if `INSTALL_FAILED_UPDATE_INCOMPATIBLE` due to fresh CI debug keystore):
   - `AkProjector-Launcher-2.1.2.apk`
   - `AkCast-Receiver-2.0.1.apk`
   - `BtRelay-ProjectorSender-1.3.5.apk`
3. Run `tools/optimize_tizentube.sh <IP>` (sets animations `0`, `disable_window_blurs 1`, `wifi_sleep_policy 2`, `screensaver_enabled 0`, background limits on stock YouTube/Netflix/Play Store, trims caches, grants `appops`, and appends `HomeRedirectService` alongside `HiRMService`):
   ```sh
   appops set com.akprojector.launcher MANAGE_EXTERNAL_STORAGE allow
   appops set com.akprojector.launcher SYSTEM_ALERT_WINDOW allow
   appops set com.akprojector.launcher REQUEST_INSTALL_PACKAGES allow
   settings put secure enabled_accessibility_services "com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService:com.akprojector.launcher/com.akprojector.launcher.HomeRedirectService"
   settings put secure accessibility_enabled 1
   ```
4. Verify `dumpsys audio | grep -A 8 STREAM_MUSIC:` shows **`Devices: speaker`** while `BtRelay` reports **`STANDBY (Projector Speaker)`** (`kbps=0`), and verify Control Center shows **`Standby (Speaker ON)`**!

---

## 7. Complete Version & Audit History (`AkProjector`)
- `v1.0.1` (`25d593c`): Siemens-star Focus Chart.
- `v1.1.0` (`9b3c319`): Safe `BOOT_COMPLETED` BtRelay auto-start, Alpine Midnight remote theme, Trackpad tab, full Wi-Fi File Manager.
- `v1.1.1` (`5e02589`): `StorageManager` + `/proc/mounts` USB discovery + `MediaStore` write/delete fallback.
- `v1.1.2` (`cfabdc6`): Floating vector `CursorOverlay` (`UDP :8767`), fixed `78 dp` Swipe D-Pad + 170 ms cooldown, adaptive logo.
- `v1.1.3` (`d56b903`): `LocalAdb` `input tap` cursor clicks, boot-safe `HomeRedirectService`, `RGB_565` wallpapers, TizenTube priority.
- `v1.1.4` (`e40bfeb`): Auto-switch to new beacon IP when disconnected + `MulticastLock`.
- `v2.0.0` (`1ec4a90`): tvOS 26 Liquid Glass Launcher (depth clock, Night/Golden cutouts, frosted Control Center, on-TV app remove, `onStop()` wallpaper release, `boostForVideoApp()`, `tools/optimize_tizentube.sh`).
- `v2.1.0` (`2fb3941`): Full rename `GenProjector`/`GenRemote` → `AkProjector`/`AkRemote` (`com.akprojector.*`, beacon `AKJD`, GitHub repo renamed). Live-verified on Hi3751V350 (`321 MB` free RAM, `HOME` redirect working).
- `v2.1.1` (`6dc22e7`): Fixed `DPAD_UP` Control Center trigger (`ACTION_DOWN`), unclipped scaled dock squircles (`clipChildren=false` + `gearTile` outline), refined `124sp` depth clock. Live-verified screenshots on Hi3751V350 (`371 MB` free RAM).
- **`v2.1.2` (`d16be76`, Current):** Audit fixes — Control Center `BtRelay Audio` shows `Standby / Paused / LIVE / Stopped` with crisp `#0F172A` focus contrast + `600 ms` settle; All Apps `MENU` key on `ACTION_DOWN` + double-open guard; Web File Manager `esc()` HTML escaping; `CursorOverlay` display-bounds clamp; renamed leftover `"GenPadAdbRead"` → `"AkPadAdbRead"`.

---

## 8. Known Hardware & Build Quirks
- **USB exFAT FUSE `unlink()` bug:** Vendor Android 12 exFAT FUSE driver returns `EFAULT (Bad address)` on `unlink()` (even via `adb shell rm`). Discovery/mkdir/upload (`MediaStore` fallback)/copy/download work on USB; deletes/moves on exFAT USB must be done on PC/phone (Internal `/storage/emulated/0` has full CRUD).
- **Cursor overlay vs `input mouse`:** Projector does not render a hardware pointer for `input mouse motionevent MOVE`. `CursorOverlay.kt` draws the overlay arrow and executes `input tap x y` via `LocalAdb`.
- **CI Debug Keystores:** Each GitHub Actions run generates a fresh debug keystore — if `adb install -r` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, uninstall first, then `install -g` and re-grant `appops`.
- **No local Gradle in Ubuntu chroot:** All builds run via GitHub Actions on push + `v*` tags.
