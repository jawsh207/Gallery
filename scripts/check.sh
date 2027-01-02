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
put silent.mp4 silent.mp4 '2024-03-04 12:00:00'; put sound.mp4 sound.mp4 '2024-03-04 12:00:10'
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=1280x720:rate=30:duration=90 -pix_fmt yuv420p -c:v libx264 -preset ultrafast $OUT/long.mp4
python3 -c "
import struct;n=900*1024*1024
f=open('$OUT/long.mp4','ab');f.write(struct.pack('>I',n)+b'free');f.truncate(f.tell()+n-8)"
put long.mp4 long.mp4 '2024-03-04 12:00:20'
put nozone.jpg DSC_0001.jpg "$(adb shell date +%Y-%m-%d | tr -d '\r')"; put nozone.jpg DSC_0002.jpg '2024-03-04'; put wa0.jpg red.jpg '2024-03-05'; put wa1.jpg green.jpg '2024-03-06'; put turned.jpg turned.jpg '2024-03-07'; fixup; sleep 5
# T5 a date with no time zone, in a file copied today
say "T5 copied camera photo: $(q images datetaken:date_modified DSC_0001.jpg) $(tagof DSC_0001.jpg)"; scr "viewer|$(mid DSC_0001.jpg)|all|false"; shot t5
# T1 speeding up a clip with and without sound
for v in sound silent; do launch; scr "editor|$(vid $v.mp4)|false"; tap matching '^2(\.0)?×$'; sleep 1; tap "Save as copy"; sleep 35; shot t1-$v; say "T1 $v: [$(adb shell ls $C | tr -d '\r' | grep "$v-edited" | tr '\n' ' ')]"; done
adb logcat -d | grep -iE "ExportException|Transformer.*(error|stuck|Muxer)" | tail -3 | cut -c1-250 | while read -r l; do say "T1 log $l"; done
# T2 a widget tapped while a movie is made
launch; scr "make|VideoMaker|$(vid long.mp4),$(vid sound.mp4)"; tap Save; sleep 8; shot t2-making; say "T2 service before: $(adb shell dumpsys activity services $PKG | grep -c MakingService)"; scr "grid|favorites"; sleep 5; say "T2 service after: $(adb shell dumpsys activity services $PKG | grep -c MakingService)"; sleep 200; say "T2 movies: [$(adb shell ls $CAM/Movies/Gallery 2>/dev/null | tr -d '\r' | tr '\n' ' ')]"; shot t2-after
# T8 back from the maker
launch; scr "choose|Collage"; adb shell input tap 135 560; sleep 1; adb shell input tap 405 560; sleep 1; shot t8-chosen; tap Done; sleep 4; shot t8-maker; adb shell input keyevent BACK; sleep 4; shot t8-back
# T7 locking a big video twice over
launch; scr "viewer|$(vid long.mp4)|all|false"; for k in 1 2; do adb shell input tap 1010 220; sleep 1; tap matching "Move to Locked folder"; sleep 1; shot t7-busy$k; done; sleep 20; tap matching '^(allow|delete|ok)$'; sleep 8; tap matching '^(allow|delete|ok)$'; sleep 10; shot t7; say "T7 locked: $(locked)"
# T9 a copy of a photo with no time zone, handed over by another app
launch; adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity -a android.intent.action.EDIT -t image/jpeg -d content://media/external/images/media/$(mid DSC_0001.jpg) > /dev/null; sleep 6; tap Rotate; sleep 2; tap "Save as copy"; sleep 9; E=$(adb shell find $CAM -name 'DSC_0001-edited*' | tr -d '\r' | head -1); say "T9: [$E] $(q images datetaken:date_modified $(basename "$E"))"; adb pull "$E" $OUT/t9.jpg > /dev/null; say "T9 exif $(python3 -c "
from PIL import Image
e=Image.open('$OUT/t9.jpg').getexif().get_ifd(0x8769); print([ascii(e.get(k)) for k in (36867,36881)])")"
# T13 colour names
scr "editor|$(mid red.jpg)|false"; tap Markup; sleep 2; tap Blue; sleep 1; shot t13
# T10 taking a name away
adb shell am force-stop $PKG; adb shell "content query --uri content://media/external/images/media --projection _id:date_modified" | tr -d '\r' > $OUT/ids.txt
python3 - "$OUT" <<'PY'
import sys,re,struct,base64
o=sys.argv[1]; r=re.findall(r'_id=(\d+), date_modified=(\d+)',open(o+'/ids.txt').read()); e=lambda k:base64.b64encode(struct.pack('<128f',*[1.0 if i==k else 0.0 for i in range(128)])).decode().rstrip('=')
with open(o+'/faces_index.tsv','w') as f:
    for n,(i,m) in enumerate(r): f.write(f'{i}\t{m}\t'+(f'0.3000,0.3000,0.3000,0.3000:{e(0)}\tc' if n<6 else '')+'\n')
open(o+'/people_edits.tsv','w').write(f'name\tp1\tAnna\ntag\t{r[0][0]}\t{e(0)}\tp1\n'); open(o+'/gone.txt','w').write(r[0][0])
PY
for f in faces_index people_edits; do adb push $OUT/$f.tsv $F/$f.tsv > /dev/null; adb shell "chown \$(stat -c %u:%g $F) $F/$f.tsv; restorecon $F/$f.tsv"; done

launch; sleep 3; tap Collections; sleep 6; shot t10-named; tap Anna; sleep 4; tap matching '^(more options|rename|change name|add a name|edit name)$'; sleep 2; shot t10-menu; tap matching '^(rename|change name|edit name)$'; sleep 2; for k in 1 2 3 4 5 6; do adb shell input keyevent DEL; done; sleep 1; shot t10-empty; tap Save; sleep 4; shot t10-after
# T4 a collage with the phone in a right-to-left language
adb shell cmd locale set-app-locales $PKG --user 0 --locales fa-IR; adb shell am force-stop $PKG; scr "make|Collage|$(mid red.jpg),$(mid green.jpg)"; shot t4-preview; tap Save; sleep 9; M=$(adb shell ls $CAM/Pictures/Gallery | tr -d '\r' | grep '^Collage' | tail -1); adb pull $CAM/Pictures/Gallery/$M $OUT/col.jpg > /dev/null
python3 - "$OUT" <<'PY' | while read -r l; do say "T4 $l"; done
import sys,glob
from PIL import Image
c=Image.open(sys.argv[1]+'/col.jpg').convert('RGB'); w,h=c.size; print('saved left',c.getpixel((w//4,h//2)),'right',c.getpixel((3*w//4,h//2)))
p=Image.open(glob.glob(sys.argv[1]+'/*t4-preview.png')[0]).convert('RGB'); w,h=p.size; print('preview left',p.getpixel((w//4,800)),'right',p.getpixel((3*w//4,800)))
PY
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
