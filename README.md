# Display Virtual

Alternatif ringan Samsung DeX untuk HP Android budget — dirancang & diuji untuk **Poco C55 / Redmi 12C** (Helio G85, micro-USB, Android 12/13, MIUI, tanpa DisplayPort Alt Mode).

## Fitur (MVP)

- **Launcher desktop** dengan taskbar: tombol Panduan, Settings, Refresh.
- **Jendela freeform**: aplikasi yang dibuka lewat launcher ini muncul sebagai jendela bebas (drag, resize), bukan layar penuh — memakai `ActivityOptions.setLaunchWindowingMode(5)` via reflection.
- **Deteksi status**: apakah freeform aktif dan berapa display yang terdeteksi.
- **Panduan ADB** di dalam aplikasi untuk membuka freeform + desktop mode yang disembunyikan MIUI.
- **`scripts/start-dex.sh`**: menjadikan layar PC sebagai "monitor" via scrcpy 3+ (`--new-display`) — HP jadi "CPU"-nya.

## Batasan hardware (penting)

Poco C55 / Redmi 12C **tidak bisa output video ke monitor fisik** (micro-USB, tanpa DP Alt Mode). Jalur yang tersedia:

1. Desktop freeform **di layar HP sendiri** (app ini).
2. Virtual display yang di-**stream ke PC** lewat scrcpy (`--new-display`).

## Setup di Poco C55 / Redmi 12C

Jalankan dari PC dengan USB debugging aktif:

```bash
adb shell settings put global force_desktop_mode_on_external_displays 1
adb shell settings put global force_freeform_window_management 1
adb reboot
```

Setelah restart, jadikan aplikasi ini Home/launcher (Settings > Apps > Default apps > Home app).

## Build

Build otomatis lewat **GitHub Actions** (`.github/workflows/build.yml`) — APK debug tersedia sebagai artifact di setiap push/PR, dan terlampir otomatis ke release saat bikin tag.

Manual (lokal): JDK 17 + Gradle 8.7:

```bash
gradle assembleDebug
```

## Struktur

```
app/src/main/java/com/kerenpandi/displayvirtual/
  MainActivity.kt    desktop launcher + launch freeform
  GuideActivity.kt   panduan ADB di dalam aplikasi
scripts/start-dex.sh virtual display via scrcpy 3+
.github/workflows/build.yml
```
