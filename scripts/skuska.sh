#!/bin/bash
# Nainštaluje appku v emulátore, prejde obrazovky a skontroluje, že nespadla.
P=sk.vespal.visionc8.debug
mkdir -p snimky
tap() { # tap "text" – klikne na prvok s daným textom
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml u.xml >/dev/null 2>&1
  python3 - "$1" <<'PY' | xargs -r adb shell input tap
import re,sys
s=open('u.xml',encoding='utf8').read()
m=re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(sys.argv[1]),s,re.I)
if m:
    a=list(map(int,m.groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2)
else: print('nenajdene:',sys.argv[1],file=sys.stderr)
PY
  sleep 3
}
shot() { adb exec-out screencap -p > "snimky/$1.png"; }
adb install -r -g emulator.apk
adb logcat -c
adb shell am start -W -n $P/sk.vespal.visionc8.MainActivity
sleep 8; shot 0-uvod
tap "I understand"; tap "Rozumiem"
sleep 25; shot 1-jazda
tap "Radar"; shot 2-radar
tap "Home"; shot 3-doma
tap "Settings"; shot 4-nastavenia
tap "Done"
tap "Drive"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 8; shot 5-jazda-na-sirku
tap "Radar"; shot 6-radar-na-sirku
tap "Home"; shot 7-doma-na-sirku
adb logcat -d > snimky/log-cely.txt
grep -E "VisionC8|AndroidRuntime|CameraX|FATAL" snimky/log-cely.txt | tail -150 > snimky/log.txt
rm snimky/log-cely.txt
cat snimky/log.txt | tail -60
if grep -qE "FATAL EXCEPTION|E VisionC8" snimky/log.txt; then echo "APPKA SPADLA"; exit 1; fi
adb shell pidof $P || { echo "APPKA NEBEZI"; exit 1; }
