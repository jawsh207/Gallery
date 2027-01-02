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
D=$(adb shell date +%Y%m%d | tr -d '\r')
S=$OUT/VID_${D}_235950.mp4
ffmpeg -loglevel error -y -f lavfi -i testsrc=size=720x1280:rate=30:duration=9 -f lavfi -i sine=440:duration=9 -pix_fmt yuv420p -c:v libx264 -c:a aac $S
python3 - $S <<'PY'
import sys,struct
p=sys.argv[1]; b=open(p,'rb').read(); at=0
while b[at+4:at+8]!=b'moov': at+=struct.unpack('>I',b[at:at+4])[0]
n=struct.unpack('>I',b[at:at+4])[0]; assert at+n==len(b)
m=b[at+8:at+n]; k=0; out=b''
while k<len(m):
    l=struct.unpack('>I',m[k:k+4])[0]
    if m[k+4:k+8]!=b'udta': out+=m[k:k+l]
    k+=l
t=b'+40.7128-074.0060/'; x=struct.pack('>HH',len(t),0x15c7)+t; x=struct.pack('>I',len(x)+8)+b'\xa9xyz'+x; x=struct.pack('>I',len(x)+8)+b'udta'+x
out+=x; open(p,'wb').write(b[:at]+struct.pack('>I',len(out)+8)+b'moov'+out)
PY
say "video before: $(ffprobe -v error -show_entries format_tags -of csv=p=0 $S | tr '\n' ' ')"

edit() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity -a app.roll.gallery.action.OPEN_SCREEN --es app.roll.gallery.extra.SCREEN "'editor|$1|false'" > /dev/null; sleep 6; }
# 6. Videos: slideshow, headphones, location.
adb push $OUT/VID_${D}_235950.mp4 $C/ > /dev/null; fixup; ffmpeg -loglevel error -y -f lavfi -i testsrc=size=720x1280:rate=30:duration=45 -pix_fmt yuv420p -c:v libx264 $OUT/VID_${D}_235955.mp4; adb push $OUT/VID_${D}_235955.mp4 $C/ > /dev/null; fixup
launch; tap_photo Today 1; adb shell input tap 1010 220; sleep 1; shot slide-menu; adb shell input tap 800 350; sleep 3; adb shell input tap 930 640; sleep 8; shot slide-video; sleep 45; shot slide-next
adb shell rm $C/VID_${D}_235955.mp4; fixup
adb shell am force-stop $PKG; launch; sleep 3; tap_photo Today 1; sleep 1; tap Edit; sleep 4; tap "Rotate"; sleep 2; shot video-edit; tap "Save as copy"; sleep 25; shot video-saved
V=VID_${D}_235950-edited.mp4; adb pull $C/$V $OUT/e.mp4 > /dev/null; say "video copy: $(ffprobe -v error -show_entries format=duration:format_tags -of csv=p=0 $OUT/e.mp4 | tr '\n' ' ') decodes [$(ffmpeg -v error -i $OUT/e.mp4 -f null - 2>&1 | head -2)] $(q video datetaken $V)"
adb shell rm $C/VID_${D}*; fixup
# Dates that Gallery sets on things with none inside.
say "original video: $(q video datetaken VID_${D}_235950.mp4)"
adb push $OUT/nodate.jpg $C/nodate.jpg > /dev/null; adb shell touch -d '2024-03-04 12:00:00' $C/nodate.jpg; fixup; N1=$(mid nodate.jpg)
see() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity -a app.roll.gallery.action.OPEN_SCREEN --es app.roll.gallery.extra.SCREEN "'viewer|$1|all|false'" > /dev/null; sleep 6; }
launch; see $N1; shot nodate-view; tap "More options"; sleep 1; tap "Add to album"; sleep 3; tap Copy; sleep 1; tap last Garden; sleep 6; say "copied: $(q images datetaken:date_modified:relative_path nodate.jpg | tr '\n' ' ')"
see $N1; tap "More options"; sleep 1; tap matching "Move to Locked folder"; sleep 5; tap matching '^(allow|delete|ok)$'; sleep 2; tap Undo; sleep 7; say "locked and back: $(q images datetaken:date_modified:relative_path nodate.jpg | tr '\n' ' ')"
adb push $S $C/clip.mp4 > /dev/null; adb shell touch -d '2024-03-04 12:00:00' $C/clip.mp4; fixup; say "clip before: $(q video _id:datetaken clip.mp4)"
see $(q video _id clip.mp4 | grep -o '_id=[0-9]*' | cut -d= -f2); tap "More options"; sleep 1; tap "Edit date & time"; sleep 3; tap matching "March 15, 2024|15 March|January 15, 2027"; sleep 1; tap Next; sleep 2; tap Save; sleep 3; tap matching '^(allow|ok)$'; sleep 6; shot clip-dated; say "clip dated: $(q video datetaken clip.mp4)"; scan; say "clip after a scan: $(q video datetaken clip.mp4)"
# 8. People: made-up faces, then their photos in the trash.
adb shell am force-stop $PKG; adb shell "content query --uri content://media/external/images/media --projection _id:date_modified" | tr -d '\r' > $OUT/ids.txt
python3 - "$OUT" <<'PY'
import sys,re,struct,base64
o=sys.argv[1]; r=re.findall(r'_id=(\d+), date_modified=(\d+)',open(o+'/ids.txt').read()); e=lambda k:base64.b64encode(struct.pack('<128f',*[1.0 if i==k else 0.0 for i in range(128)])).decode().rstrip('=')
with open(o+'/faces_index.tsv','w') as f:
    for n,(i,m) in enumerate(r):
        f.write(f'{i}\t{m}\t'+(f'0.3000,0.3000,0.3000,0.3000:{e(0 if n<4 else 1)}' if n<7 else '')+('\tc' if n<7 else '')+'\n')
open(o+'/gone.txt','w').write('\n'.join(i for i,_ in r[4:7]))
PY
adb push $OUT/faces_index.tsv $F/faces_index.tsv > /dev/null; adb shell "chown \$(stat -c %u:%g $F) $F/faces_index.tsv; restorecon $F/faces_index.tsv"
launch; sleep 3; tap Collections; sleep 6; shot people; say "faces file: $(adb shell "ls -lZ $F/faces_index.tsv; wc -lc $F/faces_index.tsv; cut -c1-60 $F/faces_index.tsv | head -3" | tr "\n" "|")"; for g in $(cat $OUT/gone.txt); do adb shell "content update --uri content://media/external/images/media/$g --bind is_trashed:i:1"; done; sleep 5; shot people-gone
tap Trash; sleep 5; adb shell input swipe 180 620 180 620 1200; sleep 2; adb shell input tap 540 620; sleep 1; adb shell input tap 900 620; sleep 1; shot trash-picked; tap Restore; sleep 3; tap matching '^(allow|restore|ok)$'; sleep 5; shot trash-after; adb shell input keyevent BACK; sleep 4; shot people-back; tap Photos; sleep 1; tap Settings; sleep 4; adb shell input swipe 540 1900 540 700 400; sleep 2; shot settings; say "files: $(adb shell ls -la $F | tr "\n" "|")"; adb logcat -d | grep -E "app.roll|Gallery|avc" | tail -5 | cut -c1-250 | while read -r l; do say "log $l"; done
# 7. Tapping the video notification comes back to the same screen.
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
