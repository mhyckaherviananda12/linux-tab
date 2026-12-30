#!/bin/bash
# Paket tambahan (ESP32) dari rilis paket-N. Bila belum ada, dibangun lalu diterbitkan. Hasilnya out/paket.json untuk APK.
set -euxo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); export OUT=${OUT:-$PWD/out}; mkdir -p "$OUT/paket"
V=$(python3 -c "import json;print(json.load(open('$HERE/paket.json'))['versi'])"); TAG=paket-$V
if gh release view "$TAG" --json assets --jq '.assets[].name' 2>/dev/null | grep -q '^paket.json$'; then
  gh release download "$TAG" -D "$OUT/paket" --clobber
else
  python3 "$HERE/build-paket.py" "$OUT/paket" "$V"
  gh release delete "$TAG" --yes 2>/dev/null || true
  gh release create "$TAG" "$OUT"/paket/*.tar.xz --prerelease --latest=false --title "Paket tambahan $V" \
    --notes "Core dan compiler ESP32 untuk Arduino IDE di MhyOs. Diunduh otomatis oleh aplikasi, tidak perlu diunduh sendiri."
  gh release upload "$TAG" "$OUT/paket/paket.json"
fi
cp "$OUT/paket/paket.json" "$OUT/paket.json"
