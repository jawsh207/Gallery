#!/usr/bin/env bash
# Store screenshots of Gallery, run on an emulator by .github/workflows/screenshots.yml:
#   bash scripts/screenshots.sh path/to/app.apk folder/of/pictures
# Copies the pictures scripts/sample_photos.py drew onto the emulator, then walks through the
# tabs, the viewer, the editor and search, saving each screen as a PNG in $RUNNER_TEMP/shots.
# Steps that don't work are skipped with a warning. The recognition features aren't pictured:
# their engine is built for phones' processors, not the emulator's.
set -u
APK=$1
PHOTOS=$2
OUT=${RUNNER_TEMP:-/tmp}/shots
mkdir -p "$OUT"
DUMP=/sdcard/ui.xml
N=0

# Prints the centre of an on-screen element as "x y". Ways to name it:
#   find_node TEXT                    text or description is exactly TEXT (the first one)
#   find_node containing TEXT         text contains TEXT
#   find_node last TEXT               the last element that is exactly TEXT
#   find_node below ANCHOR TEXT       the first TEXT lower on screen than ANCHOR
#   find_node matching REGEX          text or description matches REGEX, ignoring case
# A screen that is still animating can make the dump fail, so it tries three times.
find_node() {
  local try
  for try in 1 2 3; do
    if adb shell uiautomator dump "$DUMP" > /dev/null 2>&1 && adb exec-out cat "$DUMP" > "$OUT/ui.xml" 2> /dev/null; then
      python3 - "$OUT/ui.xml" "$@" <<'PY' && return 0
import re, sys, xml.etree.ElementTree as ET
args = sys.argv[2:]
mode = args[0] if args[0] in ("containing", "last", "below", "matching") and len(args) > 1 else "exact"
if mode != "exact":
    args = args[1:]
try:
    nodes = list(ET.parse(sys.argv[1]).iter("node"))
except ET.ParseError:
    sys.exit(1)
def box(n):
    m = re.findall(r"\d+", n.get("bounds", ""))
    return tuple(map(int, m)) if len(m) == 4 else None
def named(n, t):
    return t in (n.get("text"), n.get("content-desc"))
hits = []
floor = -1
if mode == "below":
    anchor = next((box(n) for n in nodes if named(n, args[0]) and box(n)), None)
    if anchor is None:
        sys.exit(1)
    floor, args = anchor[3], args[1:]
for n in nodes:
    b = box(n)
    if not b or b[1] < floor:
        continue
    if mode == "matching":
        hit = any(re.search(args[0], v or "", re.I) for v in (n.get("text"), n.get("content-desc")))
    elif mode == "containing":
        hit = args[0] in (n.get("text") or "")
    else:
        hit = named(n, args[0])
    if hit:
        hits.append(b)
if not hits:
    sys.exit(1)
x1, y1, x2, y2 = hits[-1] if mode == "last" else hits[0]
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
    fi
    sleep 1
  done
  return 1
}

# Scrolls down until find_node's arguments are on screen (up to eight swipes).
scroll_to() {
  local i
  for i in 1 2 3 4 5 6 7 8; do
    find_node "$@" > /dev/null && return 0
    adb shell input swipe 540 1700 540 900 400
    sleep 1
  done
  echo "::warning title=Screenshots::Couldn't find \"$*\" after scrolling."
  return 1
}

# Taps what find_node finds; says so either way.
tap() {
  local at
  if at=$(find_node "$@"); then
    adb shell input tap $at
    echo "Tapped: $*"
    return 0
  fi
  echo "::warning title=Screenshots::Couldn't find \"$*\" on screen; skipped that step."
  return 1
}

# Saves the screen as the next numbered picture, named after what it shows.
shot() {
  demo_mode # again each time: once at the start doesn't always stick
  sleep 1
  N=$((N + 1))
  local file
  file=$(printf '%s/%02d-%s.png' "$OUT" "$N" "$1")
  adb exec-out screencap -p > "$file"
  echo "Saved $(basename "$file")"
}

# A tidy status bar, as in store pictures: full battery and signal, no notification icons. The
# clock is left real, so it agrees with any time the app shows.
demo_mode() {
  adb shell settings put global sysui_demo_allowed 1
  adb shell am broadcast -a com.android.systemui.demo -e command enter > /dev/null
  adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false > /dev/null
  adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 > /dev/null
  adb shell am broadcast -a com.android.systemui.demo -e command network -e mobile show -e datatype none -e level 4 > /dev/null
  adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false > /dev/null
}

# Grants every runtime permission the app asks for, so no permission prompts get in the way.
grant_all() {
  for p in $(adb shell dumpsys package "$1" | sed -n '/requested permissions:/,/install permissions:/p' | grep -o 'android\.permission\.[A-Z_]*\|com\.android\.voicemail\.permission\.[A-Z_]*' | sort -u); do
    adb shell pm grant "$1" "$p" > /dev/null 2>&1 || true
  done
}

# Puts the keyboard away if one is showing (Back would otherwise leave the screen).
hide_keyboard() {
  if adb shell dumpsys input_method | grep -q "mInputShown=true"; then
    adb shell input keyevent KEYCODE_BACK
    sleep 1
  fi
}

# Taps the photo in the given column (1 to 4) of the first row under a date header. Photos have
# no label to find them by, so it goes by where they are.
tap_photo() {
  local at
  at=$(find_node "$1") || { echo "::warning title=Screenshots::No \"$1\" header."; return 1; }
  adb shell input tap $(( $2 * 270 - 135 )) $(( ${at#* } + 260 ))
  sleep 3
}

# Opens the app afresh, on the Photos tab.
open_app() {
  adb shell am force-stop "$PKG"
  adb shell am start -W -n "$PKG/.MainActivity" > /dev/null
  sleep 6
}

PKG=app.roll.gallery
# Looking at photos in the background waits for charging, and can't run on the emulator.
adb shell dumpsys battery unplug
# A slow emulator can report its own System UI as not responding; keep that off the pictures.
adb shell settings put global hide_error_dialogs 1
# Shared storage won't let the shell create these files, so they're written underneath it with
# root, owned as Android's own storage files are, and then Android is told to look for them.
adb root > /dev/null 2>&1; sleep 3; adb wait-for-device
for folder in DCIM Pictures; do
  adb shell mkdir -p "/data/media/0/$folder"
  adb push "$PHOTOS/$folder/." "/data/media/0/$folder/" > /dev/null || echo "::warning::Couldn't copy $folder."
  adb shell "chown -R media_rw:media_rw /data/media/0/$folder && find /data/media/0/$folder -type d -exec chmod 0771 {} + && find /data/media/0/$folder -type f -exec chmod 0660 {} +"
done
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null
sleep 10
echo "Pictures Android found: $(adb shell content query --uri content://media/external/images/media --projection _id | grep -c '^Row')"

adb install "$APK" || { echo "::error::Couldn't install the APK."; exit 1; }
# Gesture navigation, as on a phone set up today.
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
grant_all "$PKG"
open_app
shot photos

if tap Collections; then sleep 3; shot collections; fi
if tap Create; then sleep 3; shot create; fi
tap Photos && sleep 3

if tap_photo Today 1; then
  shot viewer
  if tap Edit; then
    sleep 4
    shot editor
    tap Filters && sleep 3 && shot filters
  fi
fi

open_app
if tap "Search your photos"; then sleep 3; hide_keyboard; shot search; fi

adb shell cmd uimode night yes
sleep 3
open_app
shot photos-dark
adb shell cmd uimode night no

ls -la "$OUT"/*.png
