# GenProjector

A **GenTV-inspired**, ultra-lightweight, ad-free **Android TV / Projector Launcher** paired with a **Companion Phone Remote, Trackpad, App Manager & Full Wi-Fi File Manager** — built as a standalone repository separate from BtRelay.

> Design & bundled Alpine Lake / Silk Blue wallpapers adapted from the MIT-licensed [Elaine-Lynn/GenTV](https://github.com/Elaine-Lynn/GenTV) project. See [LICENSE](LICENSE).

## Included APKs (from Releases)

| APK | Install On | Purpose |
| :--- | :--- | :--- |
| **`GenProjector-Launcher.apk`** | Android TV / projector | Scenic ad-free launcher, **Manual Focus startup screen**, rounded bottom dock, All Apps drawer, **safe BtRelay auto-start**, and embedded **Wi-Fi File Manager** (`HTTP :8765`, `UDP :8766`) |
| **`GenProjector-Remote.apk`** | Android phone | **Alpine Midnight** themed remote (**D-Pad**, **Trackpad / Swipe D-Pad**, **App Manager**, **Full Wi-Fi File Manager** for Internal & USB drives, **BtRelay Auto-Start** toggle) |

## Key Features
- **Manual Focus Starting Screen (No Motor Required):** Built for manual focus-ring projectors — opens with crisp switchable calibration patterns (**Focus Chart** with 5 Siemens stars, resolution wedges, micro-text & corner targets; **Sharp Photo** with fine crosshair; **Color Bars**; or your own **Custom Focus Image** uploaded from the phone remote).
- **Safe BtRelay Auto-Start (No Boot Hooks):** After Android finishes booting (`BOOT_COMPLETED`) and on launcher start, safely launches `com.btrelay.sender.ShellCaptureMain` via localhost ADB (`127.0.0.1:5555`) — never touches `nlprovision`, `/system`, or init scripts.
- **Smooth Trackpad Mode:** Persistent low-latency ADB shell connection for real-time mouse cursor movement, tap-to-click, double-tap, right-edge vertical scroll rail, sensitivity slider, and 1-tap **Cursor ↔ Swipe D-Pad** toggle.
- **Full Wi-Fi File Manager (Internal & USB):** Browse both **Internal Storage** and mounted **USB drives** (`/storage/sda1`, etc.) from the Remote app **or** any browser at `http://<projector-ip>:8765/`. Upload straight to USB, download to phone, create folders, **Copy / Cut / Paste** across Internal ↔ USB, rename, open on projector, and delete.
- **Alpine Midnight Remote Theme:** Translucent glass surfaces, gradient hero controls, live projector RAM & `AUDIO LIVE` indicators.
