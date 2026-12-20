#!/usr/bin/env bash
# Smoke test for Proyecta TV on an Android TV emulator (run by CI inside android-emulator-runner).
# Installs the debug APK, opens the receiver screen and checks the control server answers.
set -euo pipefail

APK=$(ls dist/*.apk | head -n 1)
PKG=org.proyectatv.receiver.debug
OUT=${SMOKE_OUT:-smoke-out}
mkdir -p "$OUT"

fail() {
  echo "::error::$1"
  adb exec-out screencap -p > "$OUT/screen-failure.png" || true
  adb logcat -d > "$OUT/logcat.txt" || true
  exit 1
}

adb logcat -c
echo "Installing $APK"
adb install -r -g "$APK"
adb shell am start -W -n "$PKG/com.limelight.proyecta.ReceiverActivity"

adb forward tcp:47900 tcp:47900
for i in $(seq 1 30); do
  if curl -sf --max-time 2 http://127.0.0.1:47900/api/v1/info > "$OUT/info.json"; then
    break
  fi
  [ "$i" = 30 ] && fail "Control server did not answer on port 47900"
  sleep 2
done
echo "info: $(cat "$OUT/info.json")"
python3 - "$OUT/info.json" <<'PY' || fail "/api/v1/info is not the expected JSON"
import json, sys
info = json.load(open(sys.argv[1]))
for key in ("id", "name", "state"):
    assert key in info, key
PY

curl -sf --max-time 5 http://127.0.0.1:47900/ | grep -q "Proyecta" || fail "Phone page does not mention Proyecta"

code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/json' \
  -d '{"mode":"black"}' http://127.0.0.1:47900/api/v1/screen)
[ "$code" = 409 ] || fail "/api/v1/screen without a stream answered $code, expected 409"

code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 http://127.0.0.1:47900/nothing)
[ "$code" = 404 ] || fail "Unknown path answered $code, expected 404"

# A cast request to a PC that is not there must end in an error screen, not a crash
curl -s --max-time 10 -X POST -H 'Content-Type: application/json' \
  -d '{"sender":"CI","port":47989}' http://127.0.0.1:47900/api/v1/cast > "$OUT/cast.json" || true
echo "cast: $(cat "$OUT/cast.json")"
sleep 20

adb exec-out screencap -p > "$OUT/screen.png"
adb logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  grep -A 30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  fail "The app crashed"
fi
adb shell pidof "$PKG" > /dev/null || fail "The app is no longer running"
echo "Smoke test passed"
