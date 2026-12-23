#!/bin/bash
# Nainštaluje appku v emulátore, prejde obrazovky a skontroluje, že nespadla.
P=sk.vespal.visionc8.debug
A=$P/sk.vespal.visionc8.MainActivity
mkdir -p snimky
shot() { adb exec-out screencap -p > "snimky/$1.png"; }
tap() { adb shell input tap $1 $2; sleep 4; }          # súradnice pre pixel_6 na výšku
turn() { if [ $1 = 1 ]; then adb emu sensor set acceleration 9.81:0:0; else adb emu sensor set acceleration 0:9.81:0; fi; sleep 14; }
both() { shot "$1"; turn 1; shot "$1-na-sirku"; turn 0; }
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system accelerometer_rotation 1
adb shell settings put global hide_error_dialogs 1
sleep 30
adb install -r -g emulator.apk
adb logcat -c
adb shell am start -W -n $A
sleep 6; shot 0-uvod
tap 820 1543
sleep 20; both 1-kamera
adb shell "input tap 540 1200 & input tap 540 1200 & wait"; sleep 4; shot 1-zoom-na-vysku
# skúšobná fotka s autom a vymyslenou ŠPZ
adb root; sleep 4
pip install -q pillow --break-system-packages; python3 scripts/foto.py test_014
D=/data/media/0/Android/data/$P/files
adb shell am force-stop $P
adb push foto.jpg /data/local/tmp/foto.jpg
adb shell "mkdir -p $D; cp /data/local/tmp/foto.jpg $D/foto.jpg; chmod 777 $D; chmod 666 $D/foto.jpg; chown \$(stat -c %u /data/data/$P) $D $D/foto.jpg"
adb shell am start -W -n $A
sleep 25; both 2-jazda
tap 540 2287; both 3-radar
tap 813 2287; both 4-doma
tap 110 230; adb shell input swipe 250 700 850 1500 900; sleep 6; shot 4-zona
tap 985 230; both 5-nastavenia
# druhá fotka: pes, bicykel a auto (z projektu YOLOX) – farby na radare
curl -sfL https://raw.githubusercontent.com/Megvii-BaseDetection/YOLOX/main/assets/dog.jpg -o pes.jpg
adb shell am force-stop $P
adb push pes.jpg /data/local/tmp/pes.jpg
adb shell "cat /data/local/tmp/pes.jpg > $D/foto.jpg"
adb shell am start -W -n $A
sleep 25; tap 813 2287; shot 6-pes-doma
tap 540 2287; shot 6-pes-radar
adb logcat -d > /tmp/log.txt
grep -E " VisionC8|FATAL|E AndroidRuntime|CameraX" /tmp/log.txt | tail -120 > snimky/log.txt
cat snimky/log.txt | tail -60
if grep -qE "FATAL EXCEPTION|E VisionC8" snimky/log.txt; then echo "APPKA SPADLA"; exit 1; fi
adb shell pidof $P || { echo "APPKA NEBEZI"; exit 1; }
