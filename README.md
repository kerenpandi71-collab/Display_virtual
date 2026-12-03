# Display Virtual

Alternatif ringan Samsung DeX untuk HP Android budget — dirancang & diuji untuk **Poco C55 / Redmi 12C** (Helio G85, micro-USB, Android 12/13, MIUI, tanpa DisplayPort Alt Mode).

## Fitur (MVP)

- **Launcher desktop** dengan taskbar: tombol Aktifkan, Panduan, Settings, Refresh.
- **Aktifkan tanpa PC** via [Shizuku](https://shizuku.rikka.app/): tombol "Aktifkan" menjalankan perintah settings lewat Shizuku (Shizuku distart dari Wireless debugging di HP sendiri), lalu menawarkan restart otomatis.
- **Jendela freeform**: aplikasi yang dibuka lewat launcher ini muncul sebagai jendela bebas (drag, resize), bukan layar penuh — memakai `ActivityOptions.setLaunchWindowingMode(5)` via reflection.
- **Deteksi status**: apakah freeform aktif dan berapa display yang terdeteksi.
- **Panduan ADB** di dalam aplikasi untuk membuka freeform + desktop mode yang disembunyikan MIUI.
- **Touchpad + kursor virtual**: panel overlay melayang — geser 1 jari untuk memindahkan kursor, tap untuk klik, geser 2 jari untuk scroll (klik/scroll dieksekusi lewat AccessibilityService `dispatchGesture`).
- **Keyboard virtual**: IME bawaan app (QWERTY + simbol + shift) yang bisa dipakai di aplikasi mana pun.
- **Monitor di layar HP (eksperimental)**: virtual display yang dirender ke SurfaceView sebagai "monitor kedua" di layar HP sendiri. Membuka aplikasi ke monitor dan input tap/swipe dilakukan via Shizuku (`am start-activity --display`, `input --display`) karena aturan keamanan Android 10+ melarang app biasa meluncurkan aplikasi lain ke virtual display miliknya ([Activity launch policy](https://source.android.com/docs/core/display/multi_display/activity-launch)).
- **`scripts/start-dex.sh`**: menjadikan layar PC sebagai "monitor" via scrcpy 3+ (`--new-display`) — HP jadi "CPU"-nya.

## Batasan hardware (penting)

Poco C55 / Redmi 12C **tidak bisa output video ke monitor fisik** (micro-USB, tanpa DP Alt Mode). Jalur yang tersedia:

1. Desktop freeform **di layar HP sendiri** (app ini).
2. Virtual display yang di-**stream ke PC** lewat scrcpy (`--new-display`).

## Setup di Poco C55 / Redmi 12C

### Tanpa PC (Shizuku) — direkomendasikan

1. Install [Shizuku](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) dari Play Store.
2. Buka Shizuku > **Start via Wireless debugging** (pairing dilakukan di layar HP sendiri).
3. Buka Display Virtual > tap **Aktifkan** > izinkan Shizuku > pilih **Restart**.
4. Setelah restart, jadikan aplikasi ini Home/launcher (Settings > Apps > Default apps > Home app).

### Dengan PC (ADB)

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
