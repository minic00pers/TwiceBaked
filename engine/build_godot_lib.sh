#!/usr/bin/env bash
# Builds the Godot 3.x Android runtime (godot-lib.release.aar) that TwiceBaked embeds.
#
# Set GODOT_REF to the engine commit/tag that matches Brotato's build. Find it with
# tools/INSPECT_PCK.md (the game log prints "Godot Engine v3.x.y.<status>.<hash>").
#
# Needs: Python 3 + SCons (`pip install scons`), JDK 17, and the Android SDK with what
# the pinned 3.x commit expects (platform/android/java/app/config.gradle):
#   platforms;android-36, build-tools;36.1.0, ndk;29.0.14206865
# Run from Git Bash on Windows, or Linux/macOS.
set -euo pipefail

# Brotato reports 3.7.dev.custom_build.74e86be54, a commit not in the public repo,
# so we pin the upstream 3.x branch (also 3.7.0.dev, GDScript bytecode 13).
GODOT_REF="${GODOT_REF:-c27334b08d6365a4e9c3edd0371e0e7ddd2d8f99}"
ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$LOCALAPPDATA/Android/Sdk}"
export ANDROID_SDK_ROOT ANDROID_HOME="$ANDROID_SDK_ROOT"
# Godot's detect.py picks $ANDROID_SDK_ROOT/ndk/<its pinned version> itself.

here="$(cd "$(dirname "$0")" && pwd)"
src="$here/godot"
out="$here/out"

if [ ! -d "$src/.git" ]; then
  git init -q "$src"
  git -C "$src" remote add origin https://github.com/godotengine/godot.git
fi
# Shallow fetch of just the pinned commit (the full history is several GB).
git -C "$src" fetch -q --depth 1 origin "$GODOT_REF"
git -C "$src" checkout -q --force FETCH_HEAD
git -C "$src" clean -fdxq -e bin/

for p in "$here"/patches/*.patch; do
  [ -e "$p" ] || continue
  echo "applying $(basename "$p")"
  git -C "$src" apply --3way "$p"
done

# Godot's Gradle build calls `scons` by name; pip --user installs it outside PATH.
py_scripts="$(python -c 'import sysconfig; print(sysconfig.get_path("scripts", "nt_user" if __import__("os").name == "nt" else "posix_user"))')"
export PATH="$PATH:$(cygpath -u "$py_scripts" 2>/dev/null || echo "$py_scripts")"
command -v scons >/dev/null || { echo "scons not found on PATH"; exit 1; }

cd "$src"
# Release template only; arm64 is all the target handhelds need.
python -m SCons -j"$(nproc 2>/dev/null || echo 8)" platform=android target=release       android_arch=arm64v8 tools=no
cd platform/android/java
# Only the library (AAR) is needed, not the full export templates.
./gradlew :lib:assembleTemplateRelease   # -> lib/build/outputs/aar/godot-lib.release.aar

mkdir -p "$out"
cp lib/build/outputs/aar/godot-lib.release.aar "$out/"
echo "OK -> $out/godot-lib.release.aar"
