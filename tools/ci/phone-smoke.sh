#!/usr/bin/env bash
# The optimized build on a phone with a recent Android: it must open the phone screen, its
# settings and the screens behind each button without closing.
set -uo pipefail
APK=$(ls dist-release/*.apk | head -1)
PKG=org.proyectatv.receiver
OUT=${SMOKE_OUT:-smoke-out}
mkdir -p "$OUT"
check() {
  adb logcat -d > "$OUT/logcat-phone.txt"
  if grep -q "FATAL EXCEPTION" "$OUT/logcat-phone.txt"; then
    echo "::error::The app crashed on the phone ($1)"
    grep -B 2 -A 40 "FATAL EXCEPTION" "$OUT/logcat-phone.txt" | head -90
    adb exec-out screencap -p | base64 -w 76 | sed 's/^/PHONE_FAIL_PNG:/'
    exit 1
  fi
  adb shell pidof "$PKG" > /dev/null || { echo "::error::The app closed on the phone ($1)"; grep -iE "proyecta|AndroidRuntime" "$OUT/logcat-phone.txt" | tail -40; exit 1; }
}
shot() {
  adb exec-out screencap -p > "$OUT/phone-$1.png"
  base64 -w 76 "$OUT/phone-$1.png" | sed "s/^/PHONE_$1_PNG:/"
}
adb logcat -c
echo "Android $(adb shell getprop ro.build.version.release), API $(adb shell getprop ro.build.version.sdk)"
adb install -r -g "$APK" || { echo "::error::The APK did not install on the phone"; exit 1; }
# As a person opens it: from the launcher icon
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 8
check "opening from the launcher"
adb shell dumpsys activity activities | grep -E "ResumedActivity" | head -2
shot open
# If it asked which mode (TV or phone), take the phone one: whatever is on screen, Back must not crash
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 5
check "opening again"
# Share a picture to it, as from the gallery
adb shell am start -n "$PKG/com.limelight.proyecta.SenderActivity" -a android.intent.action.SEND -t image/png
sleep 5
check "sharing a picture"
shot share
# A few minutes of random taps on its screens
adb shell monkey -p "$PKG" --pct-syskeys 0 --pct-appswitch 0 --throttle 300 -s 42 300 > "$OUT/monkey.txt" 2>&1
sleep 3
check "random taps"
shot after
echo "Phone passed"
