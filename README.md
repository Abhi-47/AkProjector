# GenProjector

A **GenTV-inspired**, ultra-lightweight, ad-free **Android TV / Projector Launcher** paired with a **Companion Phone Remote & App Manager** — built as a standalone repository separate from BtRelay.

> Design & bundled Alpine Lake / Silk Blue wallpapers adapted from the MIT-licensed [Elaine-Lynn/GenTV](https://github.com/Elaine-Lynn/GenTV) project. See [LICENSE](LICENSE).

## Included APKs (from Releases)

| APK | Install On | Purpose |
| :--- | :--- | :--- |
| **`GenProjector-Launcher.apk`** | Android TV / projector | Scenic ad-free launcher (<10 MB RAM), **Manual Focus startup screen**, rounded bottom dock, All Apps drawer, embedded Wi-Fi remote & file-upload server (`HTTP :8765`, `UDP :8766`) |
| **`GenProjector-Remote.apk`** | Android phone | Sleek dark remote control (**D-pad, Volume, Mute, Back, Home, Play/Pause, Keyboard, Focus, HDMI**), **App Manager** (launch, disable, re-enable, uninstall), **Wi-Fi File Transfer** & **Custom Wallpaper Upload** |

## Key Features
- **Manual Focus Starting Screen (No Motor Required):** Built for manual focus-ring projectors — opens with crisp, switchable calibration patterns (**Focus Chart** with 5 Siemens stars, resolution wedges, micro-text & corner targets; **Sharp Photo** with fine crosshair; **Color Bars**; or your own **Custom Focus Image** uploaded from the phone remote), **Done → Home**, and a **Startup Focus: ON/OFF** toggle.
- **GenTV-Inspired Home:** Full-bleed scenic wallpaper (`Alpine Lake`, `Silk Blue`, `Midnight`, or custom photo uploaded from phone), thin top-left clock, top-right quick pills (`HDMI`, `Focus`, `Wi-Fi`, `Apps`), large focused app title, and a rounded translucent dock holding 5 rounded-corner banner tiles (SmartTube prioritized first when installed).
- **Phone Remote + Remove Apps:** Auto-discovers the projector on Wi-Fi (`UDP :8766`), sends system-wide D-pad/text/volume/remove commands via pure-Kotlin ADB-TCP (`:5555`) on `userdebug` projectors (with launcher dialog fallback on locked devices).
- **Solves USB MTP Phone File Limitation:** Upload videos, photos, wallpapers, custom focus charts, and APKs straight from your phone to `Download/GenProjector` on the projector over Wi-Fi.
