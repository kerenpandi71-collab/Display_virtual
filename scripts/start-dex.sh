#!/usr/bin/env bash
# Menjadikan layar PC sebagai "monitor" untuk HP Poco C55 / Redmi 12C
# via virtual display scrcpy 3+ (fitur --new-display).
#
# Pemakaian:  ./scripts/start-dex.sh [opsi tambahan scrcpy]
# Contoh:     RES=1280x720 ./scripts/start-dex.sh

set -euo pipefail

RES="${RES:-1920x1080}"

if ! command -v adb >/dev/null 2>&1; then
    echo "adb tidak ditemukan. Instal platform-tools: https://developer.android.com/tools/adb" >&2
    exit 1
fi

if ! command -v scrcpy >/dev/null 2>&1; then
    echo "scrcpy tidak ditemukan. Instal scrcpy versi 3.0 atau lebih baru:" >&2
    echo "https://github.com/Genymobile/scrcpy" >&2
    exit 1
fi

echo "Perangkat terhubung:"
adb devices -l

echo "Membuka desktop virtual $RES (HP jadi CPU, PC jadi layar + keyboard + mouse)..."
exec scrcpy --new-display="$RES" --stay-awake "$@"
