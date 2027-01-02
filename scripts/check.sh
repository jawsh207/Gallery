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


adb shell settings put system accelerometer_rotation 0
count() { adb logcat -d -b crash | grep -c "Process: $PKG"; }
why() { adb logcat -d -b crash | grep -A14 "FATAL EXCEPTION" | grep -v "Unknown Source" | cut -c1-260 | head -40 | while read -r l; do say "  $l"; done; adb logcat -b crash -c; }
adb shell am set-debug-app --persistent $PKG > /dev/null 2>&1

python3 - "$OUT" <<'PY'
import sys,random
from PIL import Image,ImageDraw,ImageFont
o=sys.argv[1]
W="the of invoice total paid order number street amount date name item tax due receipt and for with from account balance please call before monday office".split()
try: f=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',36)
except Exception: f=ImageFont.load_default(36)
for k in range(12):
    r=random.Random(k); i=Image.new('RGB',(1500,2000),(150,120,95)); d=ImageDraw.Draw(i); d.rectangle((150,150,1350,1850),fill=(240,238,232)); y=270
    d.text((230,190),'DOCUMENT %d'%(k+1),font=f,fill='black')
    while y<1730:
        t=' '.join(r.choices(W,k=r.randint(3,8))); d.text((220,y),t,font=f,fill='black'); y+=52
    i.save(f'{o}/doc{k}.jpg',quality=92)
PY
for k in 0 1 2 3 4 5 6 7 8 9 10 11; do t=$(printf '%02d%02d' $((k*10/60)) $((k*10%60))); put doc$k.jpg IMG_20240601_10$t.jpg "2024-06-01 10:${t:0:2}:${t:2:2}"; done; fixup
say "DUP photos in store: $(adb shell content query --uri content://media/external/images/media --projection _display_name | grep -c IMG_20240601_10)"; adb pull $C/IMG_20240601_100000.jpg $OUT/d0.jpg > /dev/null; 
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am force-stop $PKG; scr home; sleep 3; adb shell input swipe 540 1800 540 300 80; sleep 4; shot g-home
ticks() { adb shell uiautomator dump /sdcard/u.xml > /dev/null; say "DUP $1: $(adb shell cat /sdcard/u.xml | grep -o 'text="[^"]*"' | grep -i 'similar shots ·\|copies ·\|move\|tick all\|best' | tr '\n' ' ')"; }
adb shell am force-stop $PKG; scr duplicates; sleep 10; shot dup-1; ticks "no text read"; tap "Tick all but best"; sleep 2; shot dup-2; ticks "after asking"
python3 - $OUT <<'PY'
import sys,re,subprocess,random
o=subprocess.run(['adb','shell','content query --uri content://media/external/images/media --projection _id:_display_name:date_modified'],capture_output=True,text=True).stdout
w=[c+v+d+e for c in 'bdfgklmnprst' for v in 'aeiou' for d in 'mnrst' for e in ('ok','al')]
with open(sys.argv[1]+'/ti.tsv','w') as f:
    for i,n,m in re.findall(r'_id=(\d+), _display_name=(\S+), date_modified=(\d+)',o):
        f.write(f"{i}\t{m}\t{' '.join(random.Random(n).sample(w,30)) if n.startswith('IMG_20240601') else ''}\n")
PY
adb push $OUT/ti.tsv $F/text_index.tsv > /dev/null; adb shell "chown \$(stat -c %u:%g $F) $F/text_index.tsv; restorecon $F/text_index.tsv"
adb shell am force-stop $PKG; scr duplicates; sleep 10; shot dup-3; ticks "different text read"
adb shell am force-stop $PKG; scr "make|Collage|$LID,$DID"; sleep 2; shot c-collage; tap Save; sleep 10; COL=$(adb shell "ls $CAM/Pictures/Gallery" | tr -d '\r' | grep Collage | tail -1); adb pull $CAM/Pictures/Gallery/$COL $OUT/col.jpg > /dev/null; python3 -c "from PIL import Image; i=Image.open('$OUT/col.jpg'); print(i.size); i.crop((60,1000,1500,1900)).resize((720,450)).save('$OUT/92-collage.png')"
scr "viewer|$VID|videos|false"; sleep 5; shot v-nolen
scr "make|VideoMaker|$LID,$VID"; sleep 4; shot v-maker; tap Save; sleep 45; shot v-made; MV=$(adb shell "ls $CAM/Movies/Gallery" | tr -d '\r' | grep Movie | tail -1); adb pull $CAM/Movies/Gallery/$MV $OUT/mv.mp4 > /dev/null; say "MOVIE $MV $(ffprobe -v error -show_entries format=duration -of csv=p=0 $OUT/mv.mp4)"
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3
land() { N=$((N+1)); adb exec-out screencap -p > "$OUT/$(printf %02d $N)-$1.png"; }
scr "editor|$DID|false"; sleep 4; land land-crop; for t in Adjust Filters Markup; do tap $t; sleep 2; land land-$t; done
adb shell input swipe 300 500 700 700 600; sleep 2; land land-drawn; adb shell settings put system user_rotation 0; sleep 4; shot port-drawn
adb shell settings put system user_rotation 1; sleep 2; scr "editor|$VID|false"; sleep 5; land land-video; adb shell settings put system user_rotation 0; sleep 4; shot port-video
adb shell settings put system font_scale 2.0; sleep 3; scr home; shot big-home; scr search; sleep 2; shot big-search; adb shell input text Camera; sleep 3; shot big-typed; scr "editor|$DID|false"; sleep 3; shot big-editor; tap Markup; sleep 2; shot big-markup
adb shell settings put system user_rotation 1; sleep 3; land big-land; adb shell settings put system user_rotation 0; adb shell settings put system font_scale 1.0; sleep 2
# random input, starting on each screen in turn
n=0
for where in "editor|$DID|false" "editor|$VID|false" duplicates search "make|VideoMaker|$LID,$VID" "viewer|$VID|videos|false"; do
  for seed in 21 13; do
    adb shell settings put system user_rotation $((seed == 13 ? 1 : 0))
    n=$((n+1)); adb shell am force-stop $PKG; scr "$where"
    adb shell "timeout 80 monkey -p $PKG -s $((n*31+seed)) --throttle 45 --pct-touch 53 --pct-motion 30 --pct-permission 0 --pct-pinchzoom 14 --pct-nav 0 --pct-majornav 2 --pct-syskeys 0 --pct-appswitch 1 --pct-rotation 0 --pct-flip 0 --pct-anyevent 0 --pct-trackball 0 --ignore-security-exceptions --ignore-timeouts -v 1100" > $OUT/m.txt 2>&1
    c=$(count); say "$where $seed: $(grep -o "Events injected: [0-9]*" $OUT/m.txt) $(grep -i "error\|abort\|sum to" $OUT/m.txt | head -1 | tr "\n" " ") $(grep -m1 -A3 "RuntimeException occurred" $OUT/m.txt | tail -2 | tr "\n" " " | cut -c1-160) now $(adb shell dumpsys activity activities | grep -m1 topResumedActivity | grep -o "[a-z.]*/[A-Za-z.]*")"; a=$(grep -c "NOT RESPONDING" $OUT/m.txt); [ "$c" -gt 0 -o "$a" -gt 0 ] && { say "MONKEY $where seed $seed: crashes $c, not responding $a"; why; }
  done; say "done $where, memory $(adb shell dumpsys meminfo $PKG | grep 'TOTAL PSS' | tr -s ' ')"
done
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0; adb shell am force-stop $PKG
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
