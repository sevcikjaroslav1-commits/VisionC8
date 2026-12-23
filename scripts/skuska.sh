#!/bin/bash
# Nainštaluje appku v emulátore, prejde obrazovky a skontroluje, že nespadla.
P=sk.vespal.visionc8.debug
A=$P/sk.vespal.visionc8.MainActivity
mkdir -p snimky
shot() { adb exec-out screencap -p > "snimky/$1.png"; }
tap() { adb shell input tap $1 $2; sleep 4; }          # súradnice pre pixel_6 na výšku
turn() { if [ $1 = 1 ]; then adb emu sensor set acceleration 9.81:0:0; else adb emu sensor set acceleration 0:9.81:0; fi; sleep 7; }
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
# skúšobná fotka s autom, psom a bicyklom (z projektu YOLOX)
adb root; sleep 4
curl -sfL https://raw.githubusercontent.com/Megvii-BaseDetection/YOLOX/main/assets/dog.jpg -o foto.jpg
D=/data/media/0/Android/data/$P/files
adb shell am force-stop $P
adb push foto.jpg /data/local/tmp/foto.jpg
adb shell "mkdir -p $D; cp /data/local/tmp/foto.jpg $D/foto.jpg; chmod 777 $D; chmod 666 $D/foto.jpg; chown \$(stat -c %u /data/data/$P) $D $D/foto.jpg"
adb shell am start -W -n $A
sleep 25; both 2-jazda
tap 533 2295; both 3-radar
tap 725 2295; both 4-doma
tap 926 224; both 5-nastavenia
adb logcat -d > /tmp/log.txt
grep -E " VisionC8|FATAL|E AndroidRuntime|CameraX" /tmp/log.txt | tail -120 > snimky/log.txt
cat snimky/log.txt | tail -60
if grep -qE "FATAL EXCEPTION|E VisionC8" snimky/log.txt; then echo "APPKA SPADLA"; exit 1; fi
adb shell pidof $P || { echo "APPKA NEBEZI"; exit 1; }
