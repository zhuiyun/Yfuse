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

echo "==> Building pinned static FFmpeg ($RES_SUBDIR)"
bash "$ROOT_DIR/scripts/build-macos-ffmpeg.sh"
FFMPEG_PREFIX="$ROOT_DIR/build/ycore-ffmpeg-macos-$ARCH/install"

echo "==> Building ycore-native ($RES_SUBDIR)"
cmake -S "$ROOT_DIR/ycore-native" -B "$ROOT_DIR/build/ycore-native" -DCMAKE_BUILD_TYPE=Release \
  -DYCORE_MAC_DESKTOP=ON -DYCORE_MAC_FFMPEG=ON -DYCORE_MAC_FFMPEG_PREFIX="$FFMPEG_PREFIX" \
  -DCMAKE_OSX_DEPLOYMENT_TARGET=13.0 -DCMAKE_OSX_ARCHITECTURES="$ARCH"
cmake --build "$ROOT_DIR/build/ycore-native"
ctest --test-dir "$ROOT_DIR/build/ycore-native" --output-on-failure

DYLIB_SRC="$ROOT_DIR/build/ycore-native/libycore.dylib"
DYLIB_DST="$ROOT_DIR/macosApp/resources/$RES_SUBDIR/libycore.dylib"
mkdir -p "$(dirname "$DYLIB_DST")"
cp "$DYLIB_SRC" "$DYLIB_DST"
ditto "$FFMPEG_PREFIX/share/yfuse" "$(dirname "$DYLIB_DST")/licenses"
shasum -a 256 "$DYLIB_DST"
echo "==> Verifying libycore.dylib has zero Homebrew/local runtime dylib dependencies"
otool -L "$DYLIB_DST"
if otool -L "$DYLIB_DST" | grep -Eq '(/opt/homebrew|/usr/local)/'; then
  echo "ERROR: libycore.dylib links against non-system dylibs" >&2
  exit 1
fi

echo "==> Running macosApp tests and packaging DMG"
"$ROOT_DIR/gradlew" -p "$ROOT_DIR/macosApp" test createDistributable --no-daemon --rerun-tasks \
  -PyfusePlaybackProfile=ycore -PyfuseIncludeMdk=false -PyfuseNativeOnlyRuntime=true

VERSION="$(sed -n 's/^VERSION_NAME=//p' "$ROOT_DIR/version.properties" | tr -d '\r')"
DMG_FILE="$ROOT_DIR/macosApp/build/compose/binaries/main/dmg/Yfuse-$VERSION.dmg"
mkdir -p "$(dirname "$DMG_FILE")"
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
ditto "$ROOT_DIR/macosApp/build/compose/binaries/main/app/Yfuse.app" "$stage/Yfuse.app"
ln -s /Applications "$stage/Applications"
if [[ "${YFUSE_SIGN_MAC_LOCAL:-false}" == true ]]; then
  bash "$ROOT_DIR/scripts/sign-local-macos-dmg.sh" "$stage" "$DMG_FILE"
elif [[ "${YFUSE_SIGN_MAC:-false}" == true ]]; then
  bash "$ROOT_DIR/scripts/sign-macos-dmg.sh" "$stage" "$DMG_FILE"
else
  codesign --force --deep --sign - "$stage/Yfuse.app"
  codesign --verify --strict --verbose "$stage/Yfuse.app"
  hdiutil create -ov -volname Yfuse -srcfolder "$stage" -format UDZO "$DMG_FILE"
fi
if [[ ! -s "$DMG_FILE" ]]; then
  echo "ERROR: DMG artifact was not produced" >&2
  exit 1
fi

echo "==> Built macOS DMG: $DMG_FILE"
ls -lh "$DMG_FILE"
shasum -a 256 "$DMG_FILE"
