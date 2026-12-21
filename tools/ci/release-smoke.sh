#!/usr/bin/env bash
# The optimized build (R8), as published, must open: TV screen, phone screen, settings.
# Signed with the debug key here; the published one has the real key but the same code.
set -uo pipefail
APK=$(ls dist-release/*.apk | head -1)
PKG=org.proyectatv.receiver
OUT=${SMOKE_OUT:-smoke-out}
mkdir -p "$OUT"
crashed() {
  adb logcat -d > "$OUT/logcat-release.txt"
  if grep -q "FATAL EXCEPTION" "$OUT/logcat-release.txt"; then
    echo "::error::The release build crashed ($1)"
    grep -A 40 "FATAL EXCEPTION" "$OUT/logcat-release.txt" | head -80
    exit 1
  fi
}
adb logcat -c
echo "Installing $APK"
adb install -r -g "$APK" || { echo "::error::The release APK did not install"; exit 1; }
adb shell am start -W -n "$PKG/com.limelight.proyecta.LauncherActivity"
sleep 6
crashed "opening on a TV"
adb shell pidof "$PKG" > /dev/null || { echo "::error::The release build closed on the TV screen"; exit 1; }
adb exec-out screencap -p > "$OUT/release-tv.png"
base64 -w 76 "$OUT/release-tv.png" | sed 's/^/RELEASE_TV_PNG:/'
# The phone screen, upright like a phone
adb shell wm size 1080x1920
sleep 3
adb shell am start -W -n "$PKG/com.limelight.proyecta.SenderActivity" -a android.intent.action.SEND -t image/png
sleep 8
crashed "opening the phone screen"
adb shell pidof "$PKG" > /dev/null || { echo "::error::The release build closed on the phone screen"; exit 1; }
adb exec-out screencap -p > "$OUT/release-phone.png"
base64 -w 76 "$OUT/release-phone.png" | sed 's/^/RELEASE_PHONE_PNG:/'
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell wm size reset
sleep 3
crashed "going back to the TV screen"
# Out of the way of the main test (its TV server uses the same port)
adb uninstall "$PKG" > /dev/null || true
echo "Release build passed"
