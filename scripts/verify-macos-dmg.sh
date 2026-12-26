#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
work=$(mktemp -d)
mount="$work/mount"
mkdir "$mount"
trap 'hdiutil detach "$mount" -force >/dev/null 2>&1 || true' EXIT
hdiutil attach "$1" -nobrowse -readonly -mountpoint "$mount"
app="$mount/Yfuse.app"
c="$app/Contents"
version=$(sed -n 's/^VERSION_NAME=//p' "$ROOT/version.properties" | tr -d '\r')
code=$(sed -n 's/^VERSION_CODE=//p' "$ROOT/version.properties" | tr -d '\r')
plist() { /usr/libexec/PlistBuddy -c "Print :$1" "$c/Info.plist"; }
[[ "$(plist CFBundleIdentifier)" == com.yfuse.desktop ]]
[[ "$(plist CFBundleShortVersionString)" == "$version" && "$(plist CFBundleVersion)" == "$code" ]]
[[ "$(plist LSMinimumSystemVersion)" == 13.0 ]]
icon=$(plist CFBundleIconFile)
[[ "$icon" == "Yfuse.icns" ]]
iconutil -c iconset "$c/Resources/$icon" -o "$work/Yfuse.iconset"
test -s "$work/Yfuse.iconset/icon_512x512@2x.png"
if [[ -f "$ROOT/macosApp/build/generated/yfuseIcon/Yfuse.icns" ]]; then
  cmp "$ROOT/macosApp/build/generated/yfuseIcon/Yfuse.icns" "$c/Resources/$icon"
fi
for bin in "$c/MacOS/Yfuse" "$c/app/resources/libycore.dylib" "$c/app/"libskiko-macos-*.dylib; do
  lipo "$bin" -verify_arch "$(uname -m)"
  target=$(xcrun vtool -show-build "$bin" | awk '/minos/{print $2;exit}')
  echo "$bin -> $target"
  [[ -n "$target" ]]
  awk -v ver="$target" 'BEGIN {exit (ver+0 > 13)}'
done
shasum -a 256 "$c/app/resources/libycore.dylib"
codesign --verify --strict --verbose "$app"
swift "$ROOT/scripts/macos-smoke.swift" "$work/sample.mov"
YFUSE_MAC_SMOKE="$work/sample.mov" "$c/MacOS/Yfuse" >"$work/smoke.log" 2>&1 &
pid=$!
for n in {1..90}; do
  if ! kill -0 "$pid" 2>/dev/null; then break; fi
  sleep 1
done
if kill -0 "$pid" 2>/dev/null; then
  kill "$pid"
  cat "$work/smoke.log"
  exit 1
fi
cat "$work/smoke.log"
wait "$pid"
grep -q '^YFUSE_PAGES_OK' "$work/smoke.log"
grep -q '^YFUSE_FIRST_FRAME_OK' "$work/smoke.log"
grep -q '^YFUSE_SEEK_OK' "$work/smoke.log"
if [[ "${YFUSE_SMOKE_KEYCHAIN:-}" == 1 ]]; then
  grep -q '^YFUSE_KEYCHAIN_OK' "$work/smoke.log"
fi
echo "Verified Yfuse $version ($code) $(uname -m)"
