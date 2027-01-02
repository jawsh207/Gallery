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

say() { echo "RESULT $*" | tee -a "$OUT/results.txt"; }
gps() { python3 - "$1" <<'PY'
import sys
from PIL import Image
try:
    i=Image.open(sys.argv[1]); i.load(); g=dict(i.getexif().get_ifd(0x8825)); print(i.size, 'GPS', g.get(2), 'taken', i.getexif().get_ifd(0x8769).get(0x9003))
except Exception as e: print('UNREADABLE', e)
PY
}
allow() { sleep 2; shot "dialog-$1"; tap matching '^(allow|delete|move|ok)$'; sleep 6; }
CAM=/data/media/0
sums() { adb shell "cd $CAM && find DCIM Pictures -type f -name '*.*' | grep -v trashed | xargs md5sum" | tr -d '\r' | sort -k2 > "$OUT/$1.sums"; }
changed() { diff "$OUT/$1.sums" "$OUT/$2.sums" | grep '^[<>]'; }


grant_all "$PKG"
L=/data/data/$PKG/files/locked
cam() { adb shell "ls $CAM/DCIM/Camera" | tr -d '\r' | grep "$1" | head -1; }
# An exact copy, for Duplicates.
SRC=$(adb shell "ls $CAM/DCIM/Camera" | tr -d '\r' | head -1)
adb shell "cp $CAM/DCIM/Camera/$SRC $CAM/DCIM/Camera/COPY_$SRC; chown media_rw:media_rw $CAM/DCIM/Camera/COPY_*"
scan() { adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null; sleep 5; }
scan

fresh() { adb shell am start -W -f 0x10008000 -n "$PKG/.MainActivity" > /dev/null; sleep 9; }
open_app() { adb shell am force-stop "$PKG"; fresh; }
launch() { adb shell am force-stop "$PKG"; adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 9; }
sleep 30; open_app; tap Wait; sleep 5; tap Wait; sleep 20

F=/data/data/$PKG/files; C=$CAM/DCIM/Camera
locked() { adb shell "ls $F/locked 2>/dev/null" | tr -d '\r' | tr '\n' ' '; }
fixup() { adb shell "chown media_rw:media_rw $C/*; chmod 660 $C/*"; scan; }
q() { adb shell "content query --uri content://media/external/$1/media --projection $2 --where \"_display_name='$3'\"" | tr -d '\r'; }
mid() { q images _id "$1" | grep -o '_id=[0-9]*' | cut -d= -f2 | head -1; }
shade() { python3 - "$1" <<'PY'
import sys; from PIL import Image
i=Image.open(sys.argv[1]); w,h=i.size; print(i.size, i.convert('RGB').getpixel((w//2,h//2)), 'profile', len(i.info.get('icc_profile') or b''), 'date', i.getexif().get_ifd(0x8769).get(36867))
PY
}
python3 - "$OUT" <<'PY'
import sys,struct
from PIL import Image
o=sys.argv[1]
def s15(v): return struct.pack('>i',round(v*65536))
xyz=lambda a:b'XYZ \0\0\0\0'+b''.join(map(s15,a))
desc=b'desc\0\0\0\0'+struct.pack('>I',11)+b'Display P3\0'+b'\0'*79
para=b'para\0\0\0\0\0\x03\0\0'+b''.join(map(s15,(2.4,1/1.055,.055/1.055,1/12.92,.04045)))
tags=[(b'desc',desc),(b'wtpt',xyz((.9642,1,.8249))),(b'rXYZ',xyz((.51512,.2412,-.00105))),(b'gXYZ',xyz((.29198,.69225,.04189))),(b'bXYZ',xyz((.1571,.06657,.78407))),(b'rTRC',para),(b'gTRC',para),(b'bTRC',para),(b'cprt',b'text\0\0\0\0none\0')]
body=b'';tab=b'';off=128+4+12*len(tags)
for n,d in tags:
    d+=b'\0'*(-len(d)%4); tab+=n+struct.pack('>II',off+len(body),len(d)); body+=d
size=off+len(body)
head=struct.pack('>I',size)+b'\0\0\0\0'+b'\x04\0\0\0'+b'mntrRGB XYZ '+struct.pack('>6H',2024,1,1,0,0,0)+b'acsp'+b'\0'*28+b''.join(map(s15,(.9642,1,.8249)))+b'\0'*48
icc=head+struct.pack('>I',len(tags))+tab+body
Image.new('RGB',(900,1200),(255,0,0)).save(o+'/wide.jpg',quality=98,icc_profile=icc)
Image.new('RGB',(900,1200),(40,120,90)).save(o+'/nodate.jpg',quality=95)
open(o+'/broken.jpg','wb').write(b'\xff\xd8\xff\xe0 not really a picture'*40)
PY
ffmpeg -loglevel error -y -f lavfi -i testsrc=size=640x360:rate=30:duration=4 -pix_fmt yuv420p -c:v libx264 $OUT/silent.mp4
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=640x360:rate=30:duration=4 -f lavfi -i sine=440:duration=4 -pix_fmt yuv420p -c:v libx264 -c:a aac $OUT/sound.mp4
python3 - "$OUT" <<'PY'
import sys
from PIL import Image
o=sys.argv[1]; i=Image.new('RGB',(900,1200),(160,90,40)); e=i.getexif(); e.get_ifd(0x8769)[36867]='2024:03:04 12:00:00'; i.save(o+'/nozone.jpg',quality=95,exif=e)
for k,c in enumerate([(200,60,60),(60,200,60),(60,60,200)]): Image.new('RGB',(900,1200),c).save(f'{o}/wa{k}.jpg')
PY
scr() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity -a app.roll.gallery.action.OPEN_SCREEN --es app.roll.gallery.extra.SCREEN "'$1'" > /dev/null; sleep 6; }
put() { adb push $OUT/$1 $C/$2 > /dev/null; adb shell touch -d "$3" $C/$2; }
tagof() { rm -f $OUT/t.jpg; adb pull $C/$1 $OUT/t.jpg > /dev/null 2>&1; python3 -c "
import sys; from PIL import Image
e=Image.open('$OUT/t.jpg').getexif().get_ifd(0x8769); print([ascii(e.get(k)) for k in (36867,36881)])" 2>&1 | tail -1; }
vid() { q video _id $1 | grep -o '_id=[0-9]*' | cut -d= -f2 | head -1; }
python3 - "$OUT" <<'PY'
import sys
from PIL import Image
o=sys.argv[1]; i=Image.new('RGB',(1600,1000),(220,30,30)); i.paste((30,30,220),(800,0,1600,1000)); e=i.getexif(); e[274]=6; i.save(o+'/turned.jpg',quality=95,exif=e)
PY

put wa0.jpg red.jpg '2024-03-05'; put wa1.jpg green.jpg '2024-03-06'; put wa2.jpg blue.jpg '2024-03-07'
TODAY=$(adb shell date +%Y%m%d | tr -d '\r'); put wa0.jpg IMG-20240512-WA0001.jpg '2024-05-12 15:42:00'
fixup; adb logcat -c
colours() { python3 - "$1" <<'PY'
import sys; from PIL import Image
i=Image.open(sys.argv[1]).convert('RGB'); w,h=i.size; out=[]
for y in range(300,1500,20):
    row=''
    for x in range(40,w-40,20):
        r,g,b=i.getpixel((x,y)); c='R' if r>150 and g<100 and b<100 else 'G' if g>150 and r<100 and b<100 else 'B' if b>150 and r<100 and g<100 else '.'
        row+=c
    k=''.join(a for n,a in enumerate(row) if a!='.' and (n==0 or row[n-1]!=a))
    if k and (not out or out[-1]!=k): out.append(k)
print(out)
PY
}
# T4 edit handed over by another app, when only the day is in its name
ID=$(mid IMG-20240512-WA0001.jpg); say "T4 given: $(q images datetaken:date_modified IMG-20240512-WA0001.jpg)"
adb shell am start -W -a android.intent.action.EDIT -d content://media/external/images/media/$ID -t image/jpeg --grant-read-uri-permission -n $PKG/.MainActivity > /dev/null; sleep 8; shot t4-editor
tap matching '^(rotate|rotate right|rotate left)$' || { tap matching '^crop'; sleep 2; tap matching 'rotate'; }; sleep 2; shot t4-rotated; tap matching '^save'; sleep 3; shot t4-save; tap matching 'copy'; sleep 7; shot t4-after
E4=$(cam 'WA0001.*edit\|edit.*WA0001'); say "T4 copy: $E4 $(tagof $E4)"
# T5 swapped collage
launch; tap Create; sleep 3; tap Collage; sleep 4; shot t5-pick
adb shell uiautomator dump /sdcard/u.xml > /dev/null; adb shell cat /sdcard/u.xml | grep -o 'content-desc="[^"]*"' | sort | uniq -c | head -20
for d in matching; do :; done
pick() { scroll_to matching "$1" && tap_photo "$(adb shell uiautomator dump /sdcard/u.xml > /dev/null; adb shell cat /sdcard/u.xml | grep -oE "text=\"[^\"]*$1[^\"]*\"" | head -1 | cut -d'"' -f2)" 1; }
pick 'March 7'; shot t5-p1; pick 'March 6'; pick 'March 5'; shot t5-chosen; tap Done; sleep 5; shot t5-collage; say "T5 before $(colours $OUT/$(printf %02d $N)-t5-collage.png)"
tap matching '^photo 1 of 3'; sleep 1; tap matching '^photo 3 of 3'; sleep 2; shot t5-swapped; say "T5 swapped $(colours $OUT/$(printf %02d $N)-t5-swapped.png)"
RID=$(mid red.jpg); adb shell touch -d '2024-03-05 09:00:00' $C/red.jpg; scan; sleep 4; say "T5 red changed: $(q images date_modified red.jpg)"; shot t5-changed; say "T5 after change $(colours $OUT/$(printf %02d $N)-t5-changed.png)"
adb shell input keyevent HOME; sleep 4; adb shell am kill $PKG; sleep 2; say "T5 killed, pid: '$(adb shell pidof $PKG)'"
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 9; shot t5-reopened; say "T5 after reopening $(colours $OUT/$(printf %02d $N)-t5-reopened.png)"
tap matching '^photo 1 of 3'; sleep 1; adb shell "rm $C/green.jpg"; scan; sleep 4; shot t5-two; tap matching '^photo 2 of 2'; sleep 2; shot t5-two-tap
tap Save; sleep 9; shot t5-saved; say "T5 saved: $(adb shell ls $CAM/Pictures/Gallery | tr '\r\n' '  ')"
# T3 photos that arrive while others are being read
adb shell am force-stop $PKG; adb shell "mkdir -p $C/../Many; cd $C/../Many; i=0; while [ \$i -lt 6000 ]; do cp ../Camera/blue.jpg p\$i.jpg; i=\$((i+1)); done; chown -R media_rw:media_rw $C/../Many; chmod 771 $C/../Many; chmod 660 $C/../Many/*"; scan; sleep 90; say "T3 found $(adb shell content query --uri content://media/external/images/media --projection _id | grep -c '^Row')"
adb shell rm -f /data/data/$PKG/no_backup/photo_dates.tsv
adb shell am start -W -f 0x10008000 -n "$PKG/.MainActivity" > /dev/null
lines() { adb shell "cat /data/data/$PKG/no_backup/photo_dates.tsv 2>/dev/null | wc -l" | tr -d '\r'; }
for k in $(seq 60); do [ "$(lines)" -ge 500 ] && break; sleep 0.3; done
adb push $OUT/nozone.jpg $C/DSC_0009.jpg > /dev/null; adb shell "chown media_rw:media_rw $C/DSC_0009.jpg; chmod 660 $C/DSC_0009.jpg"; adb shell content call --uri content://media --method scan_file --arg /storage/emulated/0/DCIM/Camera/DSC_0009.jpg > /dev/null; say "T3 added with $(lines) read"
sleep 40; DID=$(mid DSC_0009.jpg); say "T3 in the end $(lines) read; new one: $(adb shell "grep '^$DID' /data/data/$PKG/no_backup/photo_dates.tsv" | tr '\t\r' '  ') taken per Android: $(q images datetaken DSC_0009.jpg)"; shot t3
say "crashes: $(adb logcat -d -b crash | grep -c "Process: $PKG")"; adb logcat -d -b crash | head -40
python3 - "$OUT" <<'PY'
import sys,glob,base64,io
from PIL import Image
for f in sorted(glob.glob(sys.argv[1]+'/[0-9]*.png')):
    try:
        i=Image.open(f).convert('RGB'); i.thumbnail((330,740)); b=io.BytesIO(); i.save(b,'JPEG',quality=45)
        print('IMG64',f.split('/')[-1],base64.b64encode(b.getvalue()).decode())
    except Exception as e: print(f,e)
PY
true
