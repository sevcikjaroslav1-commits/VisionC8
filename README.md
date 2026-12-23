# VisionC8

Natívna Android appka (Kotlin + CameraX), ktorá cez kameru naživo rozpoznáva a sleduje objekty. **Nad objektom** ukazuje vzdialenosť v metroch, **pod objektom** rýchlosť (0 km/h = stojí).

- **Jazda**: živý obraz, farba auta, ŠPZ naživo, vlastná rýchlosť z GPS, malý odstup, malý radar
- **Radar**: pohľad zhora a zoznam objektov
- **Doma**: kamera a malý radar; tlačidlom Zóna si nakreslíš miesto a appka upozorní, keď doň vojde človek, zviera alebo auto

ŠPZ áut a motoriek sa číta iba naživo z obrazu. Nikde sa neukladá, nezapisuje ani neposiela a zmizne spolu s vozidlom.

Appka si sama zvolí najvyššie rozlíšenie (až 4K) aj model, ktorý telefón stíha. Priblíženie: dvoma prstami alebo dvojitým ťuknutím.

Všetko beží v telefóne, appka nemá prístup na internet. Metre a rýchlosť sú **orientačný odhad**, nie overené meradlo.

## Inštalácia do telefónu
Každý push do `main` zostaví APK a dá ho do **Releases**. V telefóne stiahni `VisionC8-N-telefon.apk` a nainštaluj.

## Google Play
So secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` vznikne aj podpísaný `.aab`.

## Použité diela
Model YOLOX-Tiny a YOLOX-Nano © Megvii, Apache 2.0 (upravený na premenlivú veľkosť vstupu) · hľadanie a čítanie ŠPZ © ankandrew, MIT · ONNX Runtime, MIT · písmo Barlow, SIL OFL

Balík: `sk.vespal.visionc8` · © VESPAL s. r. o.
