#!/usr/bin/env bash
# Packs the companion mod into the zip layout Godot Mod Loader expects and drops it into
# the app's assets so the launcher can install it.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="$here/../app/src/main/assets/TwiceBaked-Companion.zip"
mkdir -p "$(dirname "$out")"
rm -f "$out"
(cd "$here" && python -c "
import sys, zipfile, os
with zipfile.ZipFile(sys.argv[1], 'w', zipfile.ZIP_DEFLATED) as z:
    for root, _, files in os.walk('mods-unpacked'):
        for f in files:
            p = os.path.join(root, f); z.write(p, p.replace(os.sep, '/'))
" "$out")
echo "wrote $out"
