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
put() { adb push $OUT/$1 $C/$2 > /dev/null; adb shell "touch -d '$3' $C/$2"; }
tagof() { rm -f $OUT/t.jpg; adb pull $C/$1 $OUT/t.jpg > /dev/null 2>&1; python3 -c "
import sys; from PIL import Image
e=Image.open('$OUT/t.jpg').getexif().get_ifd(0x8769); print([ascii(e.get(k)) for k in (36867,36881)])" 2>&1 | tail -1; }
vid() { q video _id $1 | grep -o '_id=[0-9]*' | cut -d= -f2 | head -1; }
python3 - "$OUT" <<'PY'
import sys
from PIL import Image
o=sys.argv[1]; i=Image.new('RGB',(1600,1000),(220,30,30)); i.paste((30,30,220),(800,0,1600,1000)); e=i.getexif(); e[274]=6; i.save(o+'/turned.jpg',quality=95,exif=e)
PY


python3 - "$OUT" <<'PY'
import sys
from PIL import Image, ImageDraw, ImageFont
o=sys.argv[1]
i=Image.new('RGB',(1080,15000),'white'); d=ImageDraw.Draw(i)
try: f=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',34)
except Exception: f=ImageFont.load_default(34)
for k in range(300): d.text((40,20+k*50),f'Line {k}: meet at 14 Harbour Road, gate {k*7}, at 6:45',font=f,fill='black')
i.save(o+'/long.png')
g=Image.new('RGB',(900,1200)); px=g.load()
for y in range(1200):
    for x in range(900): v=20+int(40*y/1200); px[x,y]=(v,v,v)
g.save(o+'/dark.jpg',quality=95)
e=Image.new('RGB',(900,1200),(160,90,40)); x=e.getexif(); x.get_ifd(0x8769)[36867]='2019:07:08 12:00:00'; e.save(o+'/old.jpg',quality=95,exif=x)
PY
put long.png LONGSHOT.png '2024-05-12 10:00:00'; put dark.jpg dark.jpg '2024-05-13 10:00:00'
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=640x360:rate=30:duration=8 -c:v libvpx -b:v 1M -f webm - 2>/dev/null > $OUT/nolen.webm; ls -l $OUT/nolen.webm
put nolen.webm nolen.webm '2024-05-14 10:00:00'; fixup; adb shell mkdir -p $CAM/Download; adb push $OUT/old.jpg $CAM/Download/old.jpg > /dev/null; adb push $OUT/sound.mp4 $CAM/Download/clip.mp4 > /dev/null; adb shell "chown media_rw:media_rw $CAM/Download/*; chmod 660 $CAM/Download/*"; sleep 3
adb logcat -c
LID=$(mid LONGSHOT.png); DID=$(mid dark.jpg); VID=$(vid nolen.webm); say "ids $LID $DID $VID"
say "T6 length Android has: $(q video duration nolen.webm)"
adb shell settings put secure immersive_mode_confirmations confirmed; adb shell am force-stop $PKG

move() { # slow drag by separate touch events: x1 y1 x2 y2
  adb shell "input motionevent DOWN $1 $2; for k in 1 2 3 4 5 6 7 8 9 10; do input motionevent MOVE \$(( $1 + ($3 - $1) * k / 10 )) \$(( $2 + ($4 - $2) * k / 10 )); done; input motionevent UP $3 $4"; sleep 2; }

px() { python3 -c "from PIL import Image; print(Image.open('$1').convert('L').getpixel((540,900)))"; }
last() { ls $OUT/[0-9]*-$1.png | tail -1; }
# 1 cropping the long one
scr "editor|$LID|false"; sleep 6; shot l-open; P=$(adb shell pidof $PKG)
adb shell input swipe 585 1640 585 1300 800; sleep 2; shot l-corner; move 540 700 540 900; sleep 1; move 540 800 700 500; sleep 1; shot l-moved
say "T1 before $P after $(adb shell pidof $PKG) crashes $(adb logcat -d -b crash | grep -c "Process: $PKG")"
# 2 what's saved of it
tap matching '^save'; sleep 2; shot l-menu; tap "Save as copy"; sleep 14; E=$(cam 'LONGSHOT-edited'); adb pull $C/$E $OUT/le.png > /dev/null; say "T2 cropped copy of 1080x15000: $(python3 -c "from PIL import Image; i=Image.open('$OUT/le.png'); print(i.size); i.convert('RGB').crop((0,2000,1080,2900)).resize((540,450)).save('$OUT/91-saved.png')")"
# 3 holding to compare
scr "editor|$DID|false"; sleep 4; tap Adjust; sleep 2; shot t4-before; tap Enhance; sleep 3; shot t4-enhanced
adb shell input swipe 540 900 540 900 3000 & sleep 1.8; adb exec-out screencap -p > $OUT/hold.png; wait %1 2>/dev/null; sleep 1; shot t4-let-go
say "T3 before $(px $(last t4-before)) enhanced $(px $(last t4-enhanced)) holding $(px $OUT/hold.png) after $(px $(last t4-let-go))"
# 4 a video with no length
adb shell am force-stop $PKG; scr "editor|$VID|false"; sleep 3; shot t6-a; sleep 3; shot t6-b
adb shell input swipe 1030 1545 560 1545 700; sleep 3; shot t6-trimmed; tap matching '^save'; sleep 12; shot t6-saved
VE=$(adb shell "ls $CAM/DCIM/Camera $CAM/Movies/Gallery 2>/dev/null" | tr -d '\r' | grep nolen-edited); adb pull $C/$VE $OUT/ve.mp4 > /dev/null 2>&1; say "T4 saved $VE $(ffprobe -v error -show_entries format=duration -of csv=p=0 $OUT/ve.mp4)"
# 5 files from another app
adb push $OUT/nodate.jpg $CAM/Download/plain.jpg > /dev/null; adb shell "chown media_rw:media_rw $CAM/Download/*; chmod 660 $CAM/Download/*"; scan
fid() { adb shell "content query --uri content://media/external/file --projection _id --where \"_display_name='$1'\"" | grep -o '_id=[0-9]*' | cut -d= -f2 | head -1; }
adb shell am force-stop $PKG; adb shell am start -W -a android.intent.action.VIEW -d content://media/external/file/$(fid old.jpg) -t image/jpeg --grant-read-uri-permission -n $PKG/.MainActivity > /dev/null; sleep 7; shot t5-store-photo
adb shell am force-stop $PKG; adb shell am start -W -a android.intent.action.VIEW -d content://media/external/file/$(fid clip.mp4) -t video/mp4 --grant-read-uri-permission -n $PKG/.MainActivity > /dev/null; sleep 7; tap Info; sleep 3; shot t5-store-video
for f in old.jpg plain.jpg clip.mp4; do
  adb shell am force-stop $PKG; adb shell am force-stop com.google.android.documentsui; adb shell am force-stop com.android.documentsui
  adb shell am start -a android.intent.action.VIEW -d content://com.android.externalstorage.documents/root/primary -t vnd.android.document/root > /dev/null; sleep 5; tap matching '^downloads?$'; sleep 3; shot t5-files
  tap "$f"; sleep 4; shot t5-chooser; tap matching '^gallery$'; sleep 1; tap matching 'just once'; sleep 6; shot t5-opened; tap Info; sleep 3; shot t5-info
done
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
