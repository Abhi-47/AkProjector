#!/usr/bin/env bash
# Safe YouTube (TizenTube Cobalt) & Projector lag-reduction script for Hi3751V350 (972 MB RAM).
# Never disables com.newlink.nlprovision or com.newlink.overseaslauncher, never touches /system.
set -e
IP="${1:-10.192.160.145}"
echo "Connecting to projector $IP:5555..."
adb connect "$IP:5555"

adb -s "$IP:5555" shell '
# 1. Disable UI bloat animations & window blurs (big GPU relief on Hi3751V350)
settings put global window_animation_scale 0
settings put global transition_animation_scale 0
settings put global animator_duration_scale 0
settings put global disable_window_blurs 1
settings put system screensaver_enabled 0
settings put global wifi_sleep_policy 2

# 2. Restrict heavy background apps so TizenTube Cobalt keeps maximum RAM
for pkg in com.google.android.youtube.tv com.netflix.mediaclient com.android.vending; do
  cmd appops set "$pkg" RUN_IN_BACKGROUND ignore 2>/dev/null || true
  cmd appops set "$pkg" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null || true
  am force-stop "$pkg" 2>/dev/null || true
done

# 3. Trim caches and kill idle cached apps
pm trim-caches 512M 2>/dev/null || true
am kill-all 2>/dev/null || true

# 4. Ensure GenProjector v2.0.0 permissions + boot-safe HOME redirect
appops set com.genprojector.launcher MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
appops set com.genprojector.launcher SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
appops set com.genprojector.launcher REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true
settings put secure enabled_accessibility_services "com.hisilicon.rmservice/com.hisilicon.rmservice.HiRMService:com.genprojector.launcher/com.genprojector.launcher.HomeRedirectService"
settings put secure accessibility_enabled 1

echo "=== FREE RAM ==="
free -m
'
echo ""
echo "DONE! Inside TizenTube Cobalt settings, also set:"
echo "  - Video Codec: AVC / H.264 (uses dedicated OMX.hisi.video.decoder.avc hardware chip!)"
echo "  - Max Resolution: 1080p 30fps (or 720p 30fps for zero frame drops)"
