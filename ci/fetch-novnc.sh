#!/bin/bash
set -euxo pipefail
D=app/src/main/assets/novnc
rm -rf "$D" /tmp/nv; mkdir -p "$D" /tmp/nv
curl -fsSL https://github.com/novnc/noVNC/archive/refs/tags/v1.5.0.tar.gz -o /tmp/nv/n.tgz
tar -xzf /tmp/nv/n.tgz -C /tmp/nv
S=$(ls -d /tmp/nv/noVNC-*)
cp -r "$S/core" "$D/core"
cp -r "$S/vendor" "$D/vendor"
ls "$D"
