#!/bin/bash
# エミュレータで起動 → 画面を順に操作 → 小さなスクリーンショットを記録する
PKG=jp.iroiro.nurie2
ACT=$PKG/jp.iroiro.nurie.MainActivity
pip install -q pillow >/dev/null 2>&1
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c

shot() {
  adb exec-out screencap -p > "$1.png" || return
  python3 -c "
from PIL import Image
im=Image.open('$1.png').convert('RGB'); w=320; im=im.resize((w,int(im.height*w/im.width)))
im.save('$1.jpg',quality=45)
" && base64 -w0 "$1.jpg" > "shot_$1.b64"
}

# 画面の文字から場所を探してタップする
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1
  python3 - "$1" <<'PY' > xy.txt
import re,sys
t=sys.argv[1]
x=open('ui.xml',encoding='utf-8').read()
for m in re.finditer(r'<node[^>]*?text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if t in m.group(1).replace('&#10;','\n'):
        a,b,c,d=map(int,m.group(2,3,4,5)); print((a+c)//2,(b+d)//2); break
PY
  if [ -s xy.txt ]; then
    read X Y < xy.txt
    adb shell input tap $X $Y
    echo "tap '$1' at $X,$Y" >> taps.txt
  else
    echo "NOT FOUND '$1'" >> taps.txt
  fi
  sleep 2
}

adb shell am start -W -n $ACT
sleep 4
shot home
tap_text "どうぶつ"
sleep 3
shot category
tap_text "おすわり ねこ"
sleep 3
shot editor0
# 絵の中ほどをタップして塗る → 別の色にして、もう一度
adb shell input tap 540 1000
sleep 1
tap_text "ペン"
adb shell input swipe 300 900 700 1100 300
sleep 1
shot editor1

# 写真から作る（写真モード・線画モード）
for T in "photo.jpg 1" "line.jpg 0" "photo_big.jpg 1"; do
  set -- $T
  adb push ".github/testdata/$1" /data/local/tmp/$1 >/dev/null
  adb shell "run-as $PKG sh -c 'cat /data/local/tmp/$1 > files/$1'"
  adb shell am force-stop $PKG
  adb shell am start -W -n $ACT --es selftest "$1" --ei mode $2
  sleep 20
  shot "import_${1%.*}"
done
adb shell input tap 540 1500
sleep 1
tap_text "これで ぬる"
sleep 3
shot imported_editor
adb shell input tap 400 900
sleep 1
shot imported_editor2

adb logcat -d -b crash > crash.txt || true
adb logcat -d AndroidRuntime:E ActivityManager:I nurie:I '*:S' > runtime.txt || true
grep -E 'SELFTEST' runtime.txt > selftest.txt || true
