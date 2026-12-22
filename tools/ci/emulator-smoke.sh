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
# In Spanish, the language of the schools using it (set before it opens: changing it later restarts the screen)
adb shell cmd locale set-app-locales "$PKG" --locales es-CL || true
# The launcher entry decides the mode: on a TV it must open the TV screen
adb shell am start -W -n "$PKG/com.limelight.proyecta.LauncherActivity"
sleep 3
adb shell dumpsys activity activities | grep -E "ResumedActivity" | tee "$OUT/resumed.txt"
grep -q "ReceiverActivity" "$OUT/resumed.txt" || fail "On a TV the app did not open the TV screen"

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

# Saved first: "grep -q" stops reading at the first match, and curl's broken pipe would fail the pipeline
curl -sf --max-time 5 http://127.0.0.1:47900/ > "$OUT/phone-page.html" || fail "The phone page did not load"
grep -q "Proyecta" "$OUT/phone-page.html" || fail "Phone page does not mention Proyecta"

code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/json' \
  -d '{"mode":"black"}' http://127.0.0.1:47900/api/v1/screen)
[ "$code" = 409 ] || fail "/api/v1/screen without a stream answered $code, expected 409"
# Proyecta PC sends JSON chunked, with no length: the TV must read it (an empty body is a 400)
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/json' \
  -H 'Transfer-Encoding: chunked' -d '{"mode":"black"}' http://127.0.0.1:47900/api/v1/screen)
[ "$code" = 409 ] || fail "A chunked /api/v1/screen answered $code, expected 409 (the TV did not read the body)"
# Apps the TV may ask the casting computer to open: only while it casts, and checked names
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/json' \
  -d '{"apps":["GeoGebra"]}' http://127.0.0.1:47900/api/v1/apps)
[ "$code" = 409 ] || fail "/api/v1/apps without a stream answered $code, expected 409"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/json' \
  -d '{"apps":[""]}' http://127.0.0.1:47900/api/v1/apps)
[ "$code" = 400 ] || fail "/api/v1/apps with an empty name answered $code, expected 400"

code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 http://127.0.0.1:47900/nothing)
[ "$code" = 404 ] || fail "Unknown path answered $code, expected 404"

# Slideshow: a picture and a two-page PDF (3 slides)
python3 -I tools/ci/make_show_files.py "$OUT/files"
png_size=$(stat -c%s "$OUT/files/foto.png")
pdf_size=$(stat -c%s "$OUT/files/clase.pdf")
png_sha=$(sha256sum "$OUT/files/foto.png" | cut -d' ' -f1)
pdf_sha=$(sha256sum "$OUT/files/clase.pdf" | cut -d' ' -f1)
# The first time, the TV asks; "No mostrar" has the focus, "Mostrar" is to its right
files_json="[{\"name\":\"foto.png\",\"size\":$png_size,\"sha256\":\"$png_sha\"},{\"name\":\"clase.pdf\",\"size\":$pdf_size,\"sha256\":\"$pdf_sha\"}]"
curl -s --max-time 70 -X POST -H 'Content-Type: application/json' \
  -d "{\"sender\":\"CI\",\"files\":$files_json}" \
  http://127.0.0.1:47900/api/v1/show > "$OUT/show.json" &
ask=$!
sleep 5
adb exec-out screencap -p > "$OUT/show-ask.png"
adb shell input keyevent KEYCODE_DPAD_RIGHT
sleep 1
adb shell input keyevent KEYCODE_DPAD_CENTER
wait "$ask" || true
echo "show: $(cat "$OUT/show.json")"
session=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("session", ""))' "$OUT/show.json" 2>/dev/null || true)
if [ -z "$session" ]; then
  echo "::warning::Could not accept the files with the remote in the emulator; slideshow not tested"
else
  base="http://127.0.0.1:47900/api/v1/show"
  curl -sf --max-time 20 -X PUT --data-binary @"$OUT/files/foto.png" "$base/file?s=$session&i=0" > /dev/null || fail "Upload of the picture failed"
  curl -sf --max-time 20 -X PUT --data-binary @"$OUT/files/clase.pdf" "$base/file?s=$session&i=1" > /dev/null || fail "Upload of the PDF failed"
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$session\",\"action\":\"start\"}" \
    "$base/control" > /dev/null || fail "The slideshow did not start"
  sleep 5
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > "$OUT/info-show.json"
  echo "info while showing: $(cat "$OUT/info-show.json")"
  python3 - "$OUT/info-show.json" <<'PY' || fail "The TV does not report the slideshow (expected 3 slides)"
import json, sys
show = json.load(open(sys.argv[1]))["show"]
assert show["count"] == 3 and show["index"] == 0 and show["mine"], show
PY
  adb exec-out screencap -p > "$OUT/show-1-picture.png"
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$session\",\"action\":\"next\"}" "$base/control" > /dev/null
  sleep 2
  adb exec-out screencap -p > "$OUT/show-2-pdf.png"
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"index":1' || fail "Next did not move to the PDF"
  adb shell input keyevent KEYCODE_DPAD_RIGHT
  sleep 2
  adb exec-out screencap -p > "$OUT/show-3-pdf-page2.png"
  # Timer and message on top of the slideshow (the computer showing files may set them)
  curl -sf --max-time 10 -X POST -H 'Content-Type: application/json' \
    -d '{"sender":"CI","timer":125,"message":"Página 42, ejercicio 3","messageSeconds":60}' \
    http://127.0.0.1:47900/api/v1/overlay > "$OUT/overlay.json" || fail "The TV did not accept a timer and message"
  echo "overlay: $(cat "$OUT/overlay.json")"
  sleep 2
  adb exec-out screencap -p > "$OUT/overlay.png"
  base64 -w 76 "$OUT/overlay.png" | sed 's/^/OVERLAY_PNG:/'
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > "$OUT/info-overlay.json"
  python3 - "$OUT/info-overlay.json" <<'PY' || fail "The TV does not report the timer and message"
import json, sys
o = json.load(open(sys.argv[1]))["overlay"]
assert 100 < o["timerLeft"] <= 125 and o["message"] == "Página 42, ejercicio 3", o
PY
  # A phone's slide key turns the files on the TV
  token=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("token", ""))' "$OUT/show.json")
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/json' \
    -d '{"key":"left","token":"nope"}' http://127.0.0.1:47900/api/v1/keys)
  [ "$code" = 403 ] || fail "A slide key without a token answered $code, expected 403"
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"key\":\"left\",\"token\":\"$token\"}" \
    http://127.0.0.1:47900/api/v1/keys > /dev/null || fail "A slide key with the token was refused"
  sleep 2
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"index":1' || fail "The slide key did not go back"
  # Only the computer casting collects keys
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 http://127.0.0.1:47900/api/v1/keys)
  [ "$code" = 409 ] || fail "Waiting for keys without casting answered $code, expected 409"
  curl -sf --max-time 10 -X POST -H 'Content-Type: application/json' -d '{"sender":"CI","timer":0,"message":""}' \
    http://127.0.0.1:47900/api/v1/overlay > /dev/null || fail "Removing the timer and message failed"
  echo "Timer, message and slide keys passed"
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$session\",\"action\":\"stop\"}" "$base/control" > /dev/null
  sleep 2
  if curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"show"'; then
    fail "The slideshow did not end"
  fi
  # Showing the same files again: the TV still has them and nothing is sent
  curl -sf --max-time 10 -X POST -H 'Content-Type: application/json' \
    -d "{\"sender\":\"CI\",\"token\":\"$token\",\"files\":$files_json}" \
    http://127.0.0.1:47900/api/v1/show > "$OUT/show-again.json" || fail "Showing the files again failed"
  echo "show again: $(cat "$OUT/show-again.json")"
  grep -q '"have":\[0,1\]' "$OUT/show-again.json" || fail "The TV did not keep the files it showed"
  again=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["session"])' "$OUT/show-again.json")
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$again\",\"action\":\"start\"}" \
    "$base/control" > /dev/null || fail "The slideshow from cached files did not start"
  sleep 3
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"count":3' || fail "The cached slideshow is not showing"
  # One more picture at the end of the slideshow on screen, then straight back to the first slide
  curl -sf --max-time 10 -X POST -H 'Content-Type: application/json' \
    -d "{\"sender\":\"CI\",\"token\":\"$token\",\"append\":true,\"files\":[{\"name\":\"foto.png\",\"size\":$png_size,\"sha256\":\"$png_sha\"}]}" \
    http://127.0.0.1:47900/api/v1/show > "$OUT/show-add.json" || fail "Adding to the slideshow failed"
  added=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["session"])' "$OUT/show-add.json")
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$added\",\"action\":\"start\"}" \
    "$base/control" > /dev/null || fail "The added file did not start"
  sleep 2
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > "$OUT/info-add.json"
  echo "info after adding: $(cat "$OUT/info-add.json")"
  python3 - "$OUT/info-add.json" <<'PY' || fail "The added picture is not at the end of the slideshow"
import json, sys
show = json.load(open(sys.argv[1]))["show"]
assert show["count"] == 4 and show["index"] == 3, show
assert show["slides"] == [[0, 0], [1, 0], [1, 1], [2, 0]] and show["files"][2] == "foto.png", show
PY
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$again\",\"action\":\"goto\",\"index\":0}" \
    "$base/control" > /dev/null || fail "Going to a slide failed"
  sleep 1
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"index":0' || fail "Going to the first slide did not work"
  echo "Adding files and going to a slide passed"
  # Teacher mode: claimed with the token, only the teacher decides, then given up
  curl -sf --max-time 10 -X POST -H 'Content-Type: application/json' -d "{\"action\":\"claim\",\"sender\":\"PROFE\",\"token\":\"$token\"}" \
    http://127.0.0.1:47900/api/v1/teacher > /dev/null || fail "Teacher mode was not accepted with the token"
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/teacher | grep -q '"teacher":true' || fail "The teacher's computer is not the teacher"
  curl -sf --max-time 10 -X POST -H 'Content-Type: application/json' -d '{"action":"release"}' \
    http://127.0.0.1:47900/api/v1/teacher > /dev/null || fail "Ending teacher mode failed"
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/teacher | grep -q '"teacher":false' || fail "Teacher mode did not end"
  # "Stop" on the phone page needs the key from the QR code
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST "http://127.0.0.1:47900/api/v1/web/stop?k=wrongkey")
  [ "$code" = 403 ] || fail "Stop from the phone page with a wrong key answered $code, expected 403"
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/status | grep -q '"show":true' || fail "The phone page does not see the slideshow"
  curl -sf --max-time 5 -X POST -H 'Content-Type: application/json' -d "{\"session\":\"$again\",\"action\":\"stop\"}" "$base/control" > /dev/null
  sleep 2
  echo "Cached files passed"
  # Local usage log and version for the IT inventory
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > "$OUT/info-usage.json"
  python3 - "$OUT/info-usage.json" <<'PY' || fail "The TV does not report its version and usage"
import json, sys
info = json.load(open(sys.argv[1]))
assert info["version"] and info["usage"]["shows"] >= 1, info
PY
  echo "Slideshow passed"

  # A phone shows its screen live (9.6): a recorded H.264 clip over the mirror connection
  adb forward tcp:47901 tcp:47901
  python3 tools/ci/fake_phone_mirror.py 127.0.0.1 "$token" tools/ci/mirror-test.h264 10 > "$OUT/mirror.log" 2>&1 &
  mirror_pid=$!
  sleep 5
  adb exec-out screencap -p > "$OUT/mirror.png"
  base64 -w 76 "$OUT/mirror.png" | sed 's/^/MIRROR_PNG:/'
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > "$OUT/info-mirror.json"
  echo "info while mirroring: $(cat "$OUT/info-mirror.json")"
  grep -q '"mirror":{' "$OUT/info-mirror.json" || { cat "$OUT/mirror.log"; fail "The TV is not showing the phone"; }
  adb shell dumpsys activity activities | grep -E "ResumedActivity" | grep -q "MirrorActivity" || fail "The phone screen is not on the TV"
  # Back opens the menu over the phone's picture instead of ending it; "Congelar imagen" is second
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb exec-out screencap -p > "$OUT/mirror-menu.png"
  base64 -w 76 "$OUT/mirror-menu.png" | sed 's/^/MIRROR_MENU_PNG:/'
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"mirror":{' || fail "Back ended the phone's picture instead of opening the menu"
  adb shell input keyevent KEYCODE_DPAD_DOWN
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"mirror":{' || fail "Freezing ended the phone's picture"
  wait "$mirror_pid" || { cat "$OUT/mirror.log"; fail "Sending the phone screen failed"; }
  cat "$OUT/mirror.log"
  sleep 3
  if curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"mirror"'; then
    fail "The TV still shows the phone after it ended"
  fi
  if adb logcat -d | grep -q "Mirror decoder:"; then
    adb logcat -d | grep "Mirror" | tail -20
    fail "The TV could not decode the phone's video"
  fi
  echo "Phone screen passed"

  # The phone app's own sending code (9.8): the phone screen of this same emulator sends a
  # picture to its TV app, the way a phone in the room does
  adb shell am start -n "$PKG/com.limelight.proyecta.SenderActivity" -a android.intent.action.SEND -t image/png \
    --es demo send --es tv 127.0.0.1 --es token "$token"
  sent=""
  for i in $(seq 1 20); do
    sleep 1
    curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > "$OUT/info-phone.json" || continue
    if python3 - "$OUT/info-phone.json" <<'PY'
import json, sys
show = json.load(open(sys.argv[1])).get("show")
sys.exit(0 if show and show["count"] == 1 and len(show["files"]) == 1 and show["files"][0].endswith(".jpg") else 1)
PY
    then sent=yes; break; fi
  done
  echo "info after the phone sent: $(cat "$OUT/info-phone.json")"
  [ -n "$sent" ] || fail "The picture from the phone screen did not reach the TV"
  sleep 2
  adb exec-out screencap -p > "$OUT/phone-send.png"
  base64 -w 76 "$OUT/phone-send.png" | sed 's/^/PHONE_SEND_PNG:/'
  # The menu on the TV: Continuar, Pausar, Pantalla negra, Detener
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb exec-out screencap -p > "$OUT/show-menu.png"
  base64 -w 76 "$OUT/show-menu.png" | sed 's/^/SHOW_MENU_PNG:/'
  curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"show"' || fail "Back ended the files instead of opening the menu"
  adb shell input keyevent KEYCODE_DPAD_DOWN
  adb shell input keyevent KEYCODE_DPAD_DOWN
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1
  adb exec-out screencap -p > "$OUT/show-black.png"
  python3 tools/ci/png_dark.py "$OUT/show-black.png" || fail "Pantalla negra did not black out the TV"
  # Stop asks first, with "Seguir mostrando" chosen: Detener is to its left
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  for k in DOWN DOWN DOWN; do adb shell input keyevent KEYCODE_DPAD_$k; done
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 1
  adb exec-out screencap -p > "$OUT/show-stop.png"
  base64 -w 76 "$OUT/show-stop.png" | sed 's/^/SHOW_STOP_PNG:/'
  adb shell input keyevent KEYCODE_DPAD_LEFT
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 2
  if curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info | grep -q '"show"'; then
    fail "Detener in the TV menu did not end the files"
  fi
  echo "TV menu passed"
  echo "Phone to TV passed"
fi

# Portrait (phones, tablets, vertical screens): the home screen switches layout without
# restarting, and the control server keeps answering
adb shell wm size 1080x1920
sleep 6
adb exec-out screencap -p > "$OUT/home-portrait.png"
curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > /dev/null || fail "Control server stopped after turning to portrait"
adb shell pidof "$PKG" > /dev/null || fail "The app closed after turning to portrait"
# Artifacts cannot always be downloaded: the screenshot also goes to the log
base64 -w 76 "$OUT/home-portrait.png" | sed 's/^/PORTRAIT_PNG:/'
# The phone screen (normally opened on phones and tablets) must open and find this TV
# (Android 13+ only lets other apps open it with an intent matching its "Share" filter)
adb shell am start -W -n "$PKG/com.limelight.proyecta.SenderActivity" -a android.intent.action.SEND -t image/png
sleep 8
adb exec-out screencap -p > "$OUT/sender-portrait.png"
adb shell pidof "$PKG" > /dev/null || fail "The phone screen closed"
base64 -w 76 "$OUT/sender-portrait.png" | sed 's/^/SENDER_PNG:/'
# The other phone screens, with made-up data (debug builds only)
for screen in tv sending control remote; do
  adb shell am start -n "$PKG/com.limelight.proyecta.SenderActivity" -a android.intent.action.SEND -t image/png --es demo "$screen"
  sleep 3
  adb exec-out screencap -p > "$OUT/sender-$screen.png"
  adb shell pidof "$PKG" > /dev/null || fail "The phone screen closed on $screen"
  base64 -w 76 "$OUT/sender-$screen.png" | sed "s/^/SENDER_${screen}_PNG:/"
done
adb shell am start -n "$PKG/com.limelight.proyecta.SenderActivity" -a android.intent.action.SEND -t image/png --es demo home
sleep 2
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell dumpsys activity activities | grep -E "ResumedActivity" | grep -q "ReceiverActivity" || fail "Back from the phone screen did not return to the TV screen"
adb shell wm size reset
sleep 4
curl -sf --max-time 5 http://127.0.0.1:47900/api/v1/info > /dev/null || fail "Control server stopped after turning back to landscape"
echo "Portrait passed"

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
