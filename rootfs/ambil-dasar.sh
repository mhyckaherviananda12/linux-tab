#!/bin/bash
# Mengambil Linux dasar versi ini dari rilisnya. Bila belum pernah dibuat, bangun lalu terbitkan.
set -euxo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); export OUT=${OUT:-$PWD/out}; mkdir -p "$OUT"
V=$(python3 -c "import json;print(json.load(open('$HERE/dasar.json'))['versi'])"); TAG=dasar-$V
if gh release view "$TAG" --json assets --jq '.assets[].name' 2>/dev/null | grep -q '^dasar.json$'; then
  gh release download "$TAG" -D "$OUT" --clobber
else
  bash "$HERE/build-rootfs.sh"
  gh release delete "$TAG" --yes 2>/dev/null || true
  # dasar.json diunggah terakhir, jadi keberadaannya berarti rilis ini lengkap
  gh release create "$TAG" "$OUT/rootfs.tar.xz" --prerelease --latest=false --title "Linux dasar $V" \
    --notes "Isi Linux untuk MhyOs. Diunduh otomatis oleh aplikasi saat pertama dibuka, tidak perlu diunduh sendiri."
  gh release upload "$TAG" "$OUT/dasar.json"
fi
python3 - "$OUT" <<'PY'
import hashlib, json, sys
d = json.load(open(sys.argv[1] + '/dasar.json')); h = hashlib.sha256()
with open(sys.argv[1] + '/rootfs.tar.xz', 'rb') as f:
    for b in iter(lambda: f.read(1 << 20), b''): h.update(b)
assert h.hexdigest() == d['sha256'], 'berkas dasar tidak cocok'
PY
