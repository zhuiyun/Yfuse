#!/usr/bin/env bash
# Only invoked for a production request. Never fall back to ad-hoc signing.
set -euo pipefail
umask 077
: "${MACOS_CERTIFICATE_BASE64:?Missing Developer ID Application certificate}"
: "${MACOS_CERTIFICATE_PASSWORD:?Missing certificate password}"
: "${APPLE_ID:?Missing Apple ID}"
: "${APPLE_TEAM_ID:?Missing Apple team}"
: "${APPLE_APP_PASSWORD:?Missing app-specific password}"
[[ "$APPLE_TEAM_ID" =~ ^[A-Z0-9]{10}$ ]]
stage="$1"
dmg="$2"
app="$stage/Yfuse.app"
[[ -d "$app/Contents/runtime" && "$dmg" == *.dmg ]]
entitlements="$(cd "$(dirname "$0")" && pwd)/macos.entitlements"
tmp=$(mktemp -d)
keychain="$tmp/sign.keychain-db"
password=$(openssl rand -hex 24)
p12="$tmp/identity.p12"
old=()
while IFS= read -r kc; do old+=("$kc"); done < <(security list-keychains -d user | sed 's/^[[:space:]]*"//;s/"$//')
cleanup() {
  if (( ${#old[@]} )); then security list-keychains -d user -s "${old[@]}" || true; fi
  security delete-keychain "$keychain" >/dev/null 2>&1 || true
  rm -f "$p12" "$tmp/app.zip"
}
trap cleanup EXIT
printf '%s' "$MACOS_CERTIFICATE_BASE64" | base64 -D > "$p12"
unset MACOS_CERTIFICATE_BASE64
security create-keychain -p "$password" "$keychain"
security set-keychain-settings -lut 3600 "$keychain"
security unlock-keychain -p "$password" "$keychain"
security import "$p12" -k "$keychain" -P "$MACOS_CERTIFICATE_PASSWORD" -T /usr/bin/codesign
unset MACOS_CERTIFICATE_PASSWORD
rm -f "$p12"
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$password" "$keychain" >/dev/null
security list-keychains -d user -s "$keychain" "${old[@]}"
identity=$(security find-identity -v -p codesigning "$keychain" | awk -v team="($APPLE_TEAM_ID)" '/Developer ID Application:/ && index($0,team) {print $2}' )
[[ "$identity" =~ ^[a-fA-F0-9]{40}$ ]]
xcrun notarytool store-credentials yfuse-notary --keychain "$keychain" \
  --apple-id "$APPLE_ID" --team-id "$APPLE_TEAM_ID" --password "$APPLE_APP_PASSWORD"
unset APPLE_APP_PASSWORD
sign() { codesign --force --timestamp --options runtime --keychain "$keychain" --sign "$identity" "$@"; }
while IFS= read -r -d '' file_path; do
  if file -b "$file_path" | grep -q 'Mach-O'; then
    sign "$file_path"
  fi
done < <(find "$app/Contents" -type f ! -path "$app/Contents/MacOS/Yfuse" -print0)
sign "$app/Contents/runtime"
sign --entitlements "$entitlements" "$app"
codesign --verify --deep --strict --verbose=2 "$app"
notarize() {
  xcrun notarytool submit "$1" --keychain "$keychain" --keychain-profile yfuse-notary \
    --wait --timeout 25m --output-format json > "$tmp/receipt.json"
  python3 - "$tmp/receipt.json" <<'PY'
import json, sys
receipt = json.load(open(sys.argv[1]))
print(receipt.get("id"), receipt.get("status"))
if receipt.get("status") != "Accepted":
    raise SystemExit("Apple notarization failed")
PY
  xcrun stapler staple "$2"
  xcrun stapler validate "$2"
}
ditto -c -k --keepParent "$app" "$tmp/app.zip"
notarize "$tmp/app.zip" "$app"
spctl --assess --type execute -vv "$app"
hdiutil create -ov -volname Yfuse -srcfolder "$stage" -format UDZO "$dmg"
codesign --timestamp --sign "$identity" --keychain "$keychain" "$dmg"
notarize "$dmg" "$dmg"
spctl --assess --type open --context context:primary-signature -vv "$dmg"
