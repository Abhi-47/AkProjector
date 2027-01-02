# AkProjector (v2.1.2 — tvOS 26 Liquid Glass Edition)

A **tvOS 26 Liquid Glass–inspired**, ultra-lightweight, ad-free **Android TV / Projector Launcher** paired with a **Companion Phone Remote, Trackpad, App Manager & Full Wi-Fi File Manager** — built as a standalone repository separate from **BtRelay** and **AkCast**.

> Depth-effect Night/Golden scenes & tvOS Liquid Glass inspiration adapted from the Apache-2.0 [techgenius1/tvOS-Launcher](https://github.com/techgenius1/tvOS-Launcher) (see [THIRD_PARTY_TVOS_LICENSE.txt](THIRD_PARTY_TVOS_LICENSE.txt)). Alpine Lake / Silk Blue wallpapers adapted from MIT-licensed [Elaine-Lynn/GenTV](https://github.com/Elaine-Lynn/GenTV) (see [LICENSE](LICENSE)).

## Included APKs (from Releases)

| APK | Install On | Purpose |
| :--- | :--- | :--- |
| **`AkProjector-Launcher.apk`** | Android TV / projector | **tvOS 26 Depth Clock**, concentric **Liquid Glass dock**, frosted **Control Center** (**BtRelay Start/Stop**, **RAM Cleaner**, **Boost YouTube**, **Focus Chart**, **HDMI**), **long-press OK / Menu → Remove App**, safe **BtRelay auto-start**, **Wi-Fi File Manager** (`HTTP :8765`), floating cursor overlay (`UDP :8767`) |
| **`AkProjector-Remote.apk`** | Android phone | **Alpine Midnight** themed remote (**D-Pad**, **Visible Cursor + Swipe Trackpad**, **App Manager**, **Full Wi-Fi File Manager** for Internal & USB drives, **BtRelay Auto-Start** toggle, **tvOS Night / Golden** scenes) |

## Key Features (v2.1.2)
- **Complete Context:** See [PROJECT_MEMORY.md](PROJECT_MEMORY.md) for all hardware specs, boot-safety rules, audit history, ports, and reconnect checklist.
- **tvOS 26 Depth Clock & Liquid Glass Dock:** Giant translucent glass clock sitting **behind** the mountain peak foreground cutout (`Night` & `Golden` scenes, plus `Alpine`, `Silk`, `Dark`, or custom photo), single top-right Control Center button, and concentric rounded dock with floating focused app tooltip.
- **Control Center (`Up` on dock or top-right `≡`):** Live **Wi-Fi IP**, **Bluetooth**, **Memory gauge + 1-tap Clean RAM**, **BtRelay Audio Start/Stop**, **Manual Focus Chart**, **Boost YouTube**, **HDMI Input**, **Settings**, **All Apps**, **Scene switcher**, **Focus on Boot toggle**.
- **Remove / Uninstall Apps Directly on TV:** **Hold `OK`** or press **`Menu`** on any app tile (Dock or All Apps) for a glass action popup: **Open (Boost RAM)**, **Uninstall / Disable**, **App Info**. (Protected system packages like `nlprovision` / `overseaslauncher` can never be disabled accidentally.)
- **YouTube (`TizenTube Cobalt`) Lag Reduction:**
  - Releases launcher wallpaper bitmaps in `onStop()` so `TizenTube Cobalt` / `VLC` / `Netflix` / `AkCast` get maximum free RAM on 972 MB projectors.
  - Automatically trims & stops idle background apps before launching video apps (`LocalAdb.boostForVideoApp`).
  - Run `tools/optimize_tizentube.sh <projector-ip>` once over ADB to disable UI blurs/animations & restrict heavy background apps — and inside **TizenTube Cobalt** settings, select **AVC / H.264** codec at **1080p/720p 30 fps** so playback uses the projector's dedicated **`OMX.hisi.video.decoder.avc`** hardware decoder!
- **All Previous Features Preserved:** Manual Focus startup chart (Siemens stars, no motor), boot-safe `HomeRedirectService`, safe `BOOT_COMPLETED` BtRelay auto-start (`127.0.0.1:5555`), floating vector cursor (`UDP :8767`) with `LocalAdb` click, full Wi-Fi File Manager (`Internal` + USB `/storage/sda1`).

See [PROJECT_MEMORY.md](PROJECT_MEMORY.md) for hardware context, boot-safety rules, and `appops` commands.
