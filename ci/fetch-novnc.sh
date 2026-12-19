#!/bin/bash
set -euxo pipefail
D=app/src/main/assets/novnc
rm -rf "$D" /tmp/nv; mkdir -p "$D" /tmp/nv
cd /tmp/nv && npm pack @novnc/novnc@1.5.0 && tar -xzf novnc-novnc-*.tgz
cd - >/dev/null
cp -r /tmp/nv/package/core "$D/core"
cp -r /tmp/nv/package/vendor "$D/vendor"
ls "$D"
