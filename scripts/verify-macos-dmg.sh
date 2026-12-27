#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
work=$(mktemp -d)
mount="$work/mount"
mkdir "$mount"
trap 'kill "${HTTP_PID:-}" >/dev/null 2>&1 || true; hdiutil detach "$mount" -force >/dev/null 2>&1 || true' EXIT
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
run_smoke() {
  local target="$1"
  local logfile="$2"
  YFUSE_MAC_SMOKE="$target" "$c/MacOS/Yfuse" >"$logfile" 2>&1 &
  local pid=$!
  for n in {1..90}; do
    if ! kill -0 "$pid" 2>/dev/null; then break; fi
    sleep 1
  done
  if kill -0 "$pid" 2>/dev/null; then
    kill "$pid"
    cat "$logfile"
    exit 1
  fi
  cat "$logfile"
  wait "$pid"
  grep -q '^YFUSE_PAGES_OK' "$logfile"
  grep -q '^YFUSE_FIRST_FRAME_OK' "$logfile"
  grep -q '^YFUSE_SEEK_OK' "$logfile"
}

run_smoke "$work/sample.mov" "$work/smoke.log"
if [[ "${YFUSE_SMOKE_KEYCHAIN:-}" == 1 ]]; then
  grep -q '^YFUSE_KEYCHAIN_OK' "$work/smoke.log"
fi

# Also verify HTTP 302 redirect + Range seek end-to-end through YCore FFmpeg.
python3 - "$work/sample.mov" "$work/http_port" <<'PY' &
import http.server, os, re, socketserver, sys

media_path, port_file = sys.argv[1], sys.argv[2]
data = open(media_path, "rb").read()

class RedirectRangeHandler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass
    def do_GET(self):
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "/media/sample.mov")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if self.path != "/media/sample.mov":
            self.send_error(404)
            return
        total = len(data)
        rng = self.headers.get("Range")
        if rng:
            m = re.match(r"bytes=(\d+)-(\d*)", rng)
            if m:
                start = int(m.group(1))
                end = int(m.group(2)) if m.group(2) else total - 1
                end = min(end, total - 1)
                chunk = data[start : end + 1]
                self.send_response(206)
                self.send_header("Content-Type", "video/quicktime")
                self.send_header("Accept-Ranges", "bytes")
                self.send_header("Content-Range", f"bytes {start}-{end}/{total}")
                self.send_header("Content-Length", str(len(chunk)))
                self.end_headers()
                self.wfile.write(chunk)
                return
        self.send_response(200)
        self.send_header("Content-Type", "video/quicktime")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(total))
        self.end_headers()
        self.wfile.write(data)

with socketserver.TCPServer(("127.0.0.1", 0), RedirectRangeHandler) as httpd:
    with open(port_file, "w") as f:
        f.write(str(httpd.server_address[1]))
    httpd.serve_forever()
PY
HTTP_PID=$!
for _ in {1..30}; do
  [[ -s "$work/http_port" ]] && break
  sleep 0.1
done
PORT="$(cat "$work/http_port")"
YFUSE_SMOKE_KEYCHAIN=0 run_smoke "http://127.0.0.1:${PORT}/redirect" "$work/smoke-302.log"
kill "$HTTP_PID" >/dev/null 2>&1 || true
echo "Verified Yfuse $version ($code) $(uname -m)"
