#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ARCH="$(uname -m)"
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 17)}"
export MACOSX_DEPLOYMENT_TARGET=13.0
if [[ "$ARCH" == "arm64" || "$ARCH" == "aarch64" ]]; then
  RES_SUBDIR="macos-arm64"
else
  RES_SUBDIR="macos-x64"
fi

echo "==> Building ycore-native ($RES_SUBDIR)"
cmake -S "$ROOT_DIR/ycore-native" -B "$ROOT_DIR/build/ycore-native" -DCMAKE_BUILD_TYPE=Release \
  -DYCORE_MAC_DESKTOP=ON -DCMAKE_OSX_DEPLOYMENT_TARGET=13.0 -DCMAKE_OSX_ARCHITECTURES="$ARCH"
cmake --build "$ROOT_DIR/build/ycore-native"
ctest --test-dir "$ROOT_DIR/build/ycore-native" --output-on-failure

DYLIB_SRC="$ROOT_DIR/build/ycore-native/libycore.dylib"
DYLIB_DST="$ROOT_DIR/macosApp/resources/$RES_SUBDIR/libycore.dylib"
mkdir -p "$(dirname "$DYLIB_DST")"
cp "$DYLIB_SRC" "$DYLIB_DST"
shasum -a 256 "$DYLIB_DST"

echo "==> Running macosApp tests and packaging DMG"
"$ROOT_DIR/gradlew" -p "$ROOT_DIR/macosApp" test packageDmg --no-daemon --rerun-tasks

VERSION="$(sed -n 's/^VERSION_NAME=//p' "$ROOT_DIR/version.properties" | tr -d '\r')"
DMG_FILE="$ROOT_DIR/macosApp/build/compose/binaries/main/dmg/Yfuse-$VERSION.dmg"
if [[ ! -s "$DMG_FILE" ]]; then
  echo "ERROR: DMG artifact was not produced" >&2
  exit 1
fi

echo "==> Built macOS DMG: $DMG_FILE"
ls -lh "$DMG_FILE"
shasum -a 256 "$DMG_FILE"
