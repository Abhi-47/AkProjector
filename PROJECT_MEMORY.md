# GenProjector — Project Memory & Context

> **For future AI chats / contributors:** Read this file first when opening this repository to pick up with full verified hardware context, architecture details, and hard-won safety rules. **Do not merge this repo with `BtRelay`.**

## 1. Repositories (Kept Strictly Separate)
- **GenProjector (this repo):** `https://github.com/Abhi-47/GenProjector` — Latest release: **`v2.0.0`** (tvOS 26 Liquid Glass Edition).
  - `GenProjector-Launcher.apk` (`com.genprojector.launcher`, `versionCode = 7`, `versionName = "2.0.0"`)
  - `GenProjector-Remote.apk` (`com.genprojector.remote`, `versionCode = 7`, `versionName = "2.0.0"`)
  - Inspired by Apache-2.0 `techgenius1/tvOS-Launcher` (`THIRD_PARTY_TVOS_LICENSE.txt`) + MIT `Elaine-Lynn/GenTV` (`LICENSE`).
  - Also includes `tools/optimize_tizentube.sh` for safe YouTube/TizenTube lag reduction (set **AVC/H.264, 1080p/720p 30 fps** inside TizenTube Cobalt settings to use `OMX.hisi.video.decoder.avc`).
- **GenCast (separate repo):** `https://github.com/Abhi-47/GenCast` — Latest release: **`v1.1.0`** (native 1080p Wi-Fi Screen Cast Sender + Receiver).
- **BtRelay (separate repo):** `https://github.com/Abhi-47/BtRelay` — Latest release: **`v1.3.4`** (`bf52467`).
  - `BtRelay.apk` (Host + Receiver phone app)
  - `BtRelay-ProjectorSender.apk` (`com.btrelay.sender`, `versionCode = 14`, `versionName = "1.3.4"`)

## 2. Target Hardware Profile
### Projector (EGate Atom 4X / HiSilicon)
- **SoC / Model:** `Hisilicon HiDPTAndroid Hi3751V350` (`EO9026`, `Newlink LT6XX`)
- **OS / ABI:** Android 12 (API 31), **`armeabi-v7a` (32-bit only)**, `userdebug/dev-keys`, `SELinux Permissive`
- **Display:** `1920x1080` physical resolution
- **RAM:** **`972 MB` total** (~`444 MB` free after safe debloat + `RGB_565` wallpapers)
- **Focus:** **Manual focus ring only** (no motor / no autofocus — never show "Open Focus Motor")
- **Missing system package:** **No `com.android.systemui`** (so `MediaProjection` always returns `resultCode=0`)
- **ADB:** `persist.adb.tcp.port=5555`, `ro.adb.secure` empty (unauthenticated TCP ADB listening on `*:5555`, including **`127.0.0.1:5555`** from inside apps!)
- **Wi-Fi:** Dual-band — supports **`5 GHz` (`5180 MHz [36]` & `5745 MHz [149]`, Wi-Fi 5 / 802.11ac)**. Verified live on `AndroidAP` **5180 MHz**, `RSSI -45 dBm`, **180 Mbps Tx / 200 Mbps Rx**.
- **USB Storage:** `/storage/sda1` (`931 GB` exFAT, `832 GB` free, `MediaStore` volume `6bd7-bfde`).
- **Last known LAN IP:** `10.192.160.145` (previously `10.167.135.145`; Android hotspot randomizes subnets — auto-discovered via UDP `:8766` beacon `GPJD|<model>|<ip>|8765`, and `GenRemote v1.1.4` automatically switches to any new beacon IP when disconnected).

### Host Phone
- `OnePlus CPH2807` (`OP6505L1`, Android 17 API 37). Hotspot: `AndroidAP` (switched to **5 GHz / 5180 MHz**).
- Note: Modern Android phones expose **MTP only** (no USB Mass Storage), so stock `Newlink FileManager` cannot browse phone files over USB. Use `GenProjector-Remote` Wi-Fi File Manager or `http://<projector-ip>:8765/`.

## 3. Critical Boot-Safety Rules (NEVER VIOLATE)
> **Hard-won lesson:** Disabling `com.newlink.nlprovision` AND/OR writing `/data/local/nlsu/update_after_boot.sh` (`init.bigfish.rc:261` with `busybox setsid`) hung this projector indefinitely on the `loading` boot screen, forcing a factory reset.

- **NEVER** disable `com.newlink.nlprovision` (`priority=29` HOME handler in `/system`).
- **NEVER** disable `com.newlink.overseaslauncher`.
- **NEVER** write `/data/local/nlsu/update_after_boot.sh` or modify `/system` or `/vendor`.
- **How default `HOME` works safely:** `HomeRedirectService` (`AccessibilityService`) watches **only** `com.newlink.overseaslauncher` window transitions and immediately brings `com.genprojector.launcher/.HomeActivity` forward (`FLAG_ACTIVITY_NO_ANIMATION`).
  - Always **append** to `enabled_accessibility_services` — **preserve** `com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService`:
    `com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService:com.genprojector.launcher/com.genprojector.launcher.HomeRedirectService`
- **How `BtRelay` auto-start works safely:** `BootReceiver` (`BOOT_COMPLETED`) and `HomeActivity.onCreate()` invoke `LocalAdb.ensureBtRelayRunning()` via **`127.0.0.1:5555`** *after* Android finishes booting. Zero boot-hang risk.

## 4. Installed Apps & Safe Debloat State
- **Active user apps on projector:**
  - `com.genprojector.launcher` (`v1.1.3`) — Default launcher, Focus Chart, Wi-Fi File Manager, Cursor Overlay, safe BtRelay auto-start.
  - `io.gh.reisxd.tizentube.cobalt` (`TizenTube Cobalt v2.0.3`, `armeabi-v7a`) — `#1` in dock (ad-free official YouTube TV layout + SponsorBlock + DeArrow). Installed after removing SmartTube (`org.smarttube.stable`).
  - `com.btrelay.sender` (`v1.3.4`) — `ShellCaptureMain` daemon (`uid=2000`, `REMOTE_SUBMIX`, clean **48 kHz PCM** default).
- **24 harmless bloatware packages disabled** via `pm disable-user --user 0`:
  `com.tcl.movieark`, `com.zhiying.appstore`, `com.mobisystems.editor.office_registered`, `com.newlink.isuperred.ijkplayerdemo`, `com.newlink.autotest`, `com.newlink.tvtestingtools`, `com.newlink.screensaver`, `com.newlink.wtprovision`, `com.android.bips`, `com.android.printspooler`, `com.android.cellbroadcastreceiver`, `com.android.cellbroadcastservice`, `com.android.cameraextensions`, `com.android.bookmarkprovider`, `com.android.providers.blockednumber`, `com.android.providers.userdictionary`, `com.android.backupconfirm`, `com.android.sharedstoragebackup`, `com.android.wallpaperbackup`, `com.android.wallpapercropper`, `com.android.hotspot2.osulogin`, `com.android.bluetoothmidiservice`, `com.android.soundpicker`, `com.android.dynsystem`.
- **Performance tweaks applied:** Animations `0`, `wifi_sleep_policy=2`, `stay_on_while_plugged_in=3`, `screensaver_enabled=0`, `RUN_IN_BACKGROUND ignore` + `RUN_ANY_IN_BACKGROUND ignore` on `com.google.android.youtube.tv`, `com.netflix.mediaclient`, `com.android.vending`.
- **Required projector `appops` for `com.genprojector.launcher` (re-apply after fresh uninstall/reinstall):**
  ```sh
  appops set com.genprojector.launcher MANAGE_EXTERNAL_STORAGE allow
  appops set com.genprojector.launcher SYSTEM_ALERT_WINDOW allow
  appops set com.genprojector.launcher REQUEST_INSTALL_PACKAGES allow
  settings put secure enabled_accessibility_services "com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService:com.genprojector.launcher/com.genprojector.launcher.HomeRedirectService"
  settings put secure accessibility_enabled 1
  ```

## 5. Ports & Protocol Map
| Port | Protocol | Purpose |
| :--- | :--- | :--- |
| `8765` | TCP/HTTP | Embedded REST API + **Web File Manager UI** (`GET /`) |
| `8766` | UDP | Discovery beacon `GPJD\|<model>\|<ip>\|8765` (every 2s) |
| `8767` | UDP | Floating vector cursor overlay (`M x y`, `C x y` + `LocalAdb` `input tap`, `H`) |
| `5555` | TCP | Local/LAN `adbd` (used by `LocalAdb.kt` for BtRelay auto-start & cursor taps, and by Remote app for D-pad/text/app management) |

## 6. Known Hardware / Build Quirks
- **USB exFAT FUSE `unlink()` bug:** Hi3751V350's vendor Android 12 exFAT FUSE driver returns `EFAULT (Bad address)` on `unlink()` (even via `adb shell rm`).
  - **Working on USB (`/storage/sda1`):** `discover` (via `StorageManager` + `/proc/mounts`, since `/storage` is `drwx--x--x`), `mkdir`, `upload` (via `MediaStore` fallback to bypass `open(O_CREAT)` `EPERM`), `copy`, `download`.
  - **Internal (`/storage/emulated/0`):** Full CRUD works (`mkdir`, `upload`, `copy`, `move/rename`, `download`, `delete`).
  - **Workaround:** Delete/move files on the exFAT USB drive from a PC/phone (or format FAT32).
- **Cursor overlay vs `input mouse`:** Android 12 on this projector does not render a hardware pointer for `input mouse motionevent MOVE`. `CursorOverlay.kt` draws a crisp white/cyan floating arrow via `TYPE_APPLICATION_OVERLAY` (auto-hides after 6s) and executes `input tap x y` directly via `LocalAdb` on `C x y`.
- **CI Debug Keystores:** Each GitHub Actions run generates a fresh debug keystore — if `adb install -r` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, uninstall the old package first, then `install -g` and re-grant `appops` above.
- **No local Gradle in Ubuntu chroot:** All builds run on GitHub Actions on push + `v*` tag releases.
