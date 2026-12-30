# GenProjector

A **GenTV-inspired**, ultra-lightweight, ad-free **Android TV / Projector Launcher** paired with a **Companion Phone Remote, Trackpad, App Manager & Full Wi-Fi File Manager** — built as a standalone repository separate from BtRelay.

> Design & bundled Alpine Lake / Silk Blue wallpapers adapted from the MIT-licensed [Elaine-Lynn/GenTV](https://github.com/Elaine-Lynn/GenTV) project. See [LICENSE](LICENSE).

## Included APKs (from Releases)

| APK | Install On | Purpose |
| :--- | :--- | :--- |
| **`GenProjector-Launcher.apk`** | Android TV / projector | Scenic ad-free launcher, **Manual Focus startup screen**, rounded bottom dock, All Apps drawer, **safe BtRelay auto-start**, and embedded **Wi-Fi File Manager** (`HTTP :8765`, `UDP :8766`) |
| **`GenProjector-Remote.apk`** | Android phone | **Alpine Midnight** themed remote (**D-Pad**, **Trackpad / Swipe D-Pad**, **App Manager**, **Full Wi-Fi File Manager** for Internal & USB drives, **BtRelay Auto-Start** toggle) |

## Key Features (v1.1.3)
- **Manual Focus Starting Screen (No Motor Required):** Built for manual focus-ring projectors — opens with crisp switchable calibration patterns (**Focus Chart** with 5 Siemens stars, resolution wedges, micro-text & corner targets; **Sharp Photo** with fine crosshair; **Color Bars**; or your own **Custom Focus Image** uploaded from the phone remote).
- **Boot-Safe Default `HOME` Redirect:** `HomeRedirectService` (`AccessibilityService`) catches `HOME` from the stock launcher (`com.newlink.overseaslauncher`) and brings GenProjector straight back — without disabling `com.newlink.nlprovision` or touching init scripts.
- **Safe BtRelay Auto-Start (No Boot Hooks):** After Android finishes booting (`BOOT_COMPLETED`) and on launcher start, safely launches `com.btrelay.sender.ShellCaptureMain` via localhost ADB (`127.0.0.1:5555`).
- **Low-RAM Optimized:** `RGB_565` downsampled wallpapers (~42.5 MB PSS), 4-thread HTTP server, and **TizenTube Cobalt** prioritized #1 in the rounded dock.
- **Visible Floating Cursor + Fixed Swipe Trackpad:** Draws a crisp floating vector arrow + cyan click-ripple overlay (`CursorOverlay.kt`, **UDP `:8767`**) across every app at 60 fps, executes reliable `input tap` clicks via `LocalAdb`, and includes a density-independent `78 dp` **Swipe D-Pad** mode with 170 ms cooldown.
- **Full Wi-Fi File Manager (Internal & USB):** Browse both **Internal Storage** and mounted **USB drives** (`/storage/sda1` via `StorageManager` + `/proc/mounts` + `MediaStore` write fallback) from the Remote app **or** any browser at `http://<projector-ip>:8765/`. Upload straight to USB, download to phone, create folders, **Copy / Cut / Paste** across Internal ↔ USB, rename, open on projector, and delete. *(Note: Hi3751V350 Android 12 exFAT FUSE returns `EFAULT` on `unlink()`, so delete files on exFAT USB drives from a PC/phone.)*
- **Alpine Midnight Remote Theme + Adaptive Logo:** Translucent glass surfaces, gradient hero controls, custom adaptive vector launcher icon, live projector RAM & `AUDIO LIVE` indicators.

See [PROJECT_MEMORY.md](PROJECT_MEMORY.md) for full hardware context, boot-safety rules, `appops` setup, and port map.
