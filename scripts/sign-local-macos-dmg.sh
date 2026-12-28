#!/usr/bin/env bash
# Optional local builds only. Leave the Developer ID / notarization path independent.
set -euo pipefail
umask 077
export PATH=/usr/bin:/bin:/usr/sbin:/sbin
[[ "${CI:-}" != true && "${YFUSE_SIGN_MAC_LOCAL:-}" == true && "${YFUSE_SIGN_MAC:-}" != true ]] || {
  echo "Local signing must be explicitly requested outside CI and production." >&2
  exit 1
}
stage=$1
dmg=$2
app="$stage/Yfuse.app"
[[ -d "$app/Contents/runtime" && ! -L "$app" && "$dmg" == *.dmg ]]
[[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Contents/Info.plist")" == com.yfuse.desktop ]]

# Keep the key out of the repository, app data directory, package and build logs.
base="$HOME/Library/Application Support/Yfuse Local Signing"
key="$base/identity.key"
cert="$base/identity.pem"
if [[ ! -e "$base" && ! -L "$base" ]]; then
  mkdir -m 700 "$base"
fi
[[ -d "$base" && ! -L "$base" && "$(stat -f '%u:%Lp' "$base")" == "$(id -u):700" ]] || {
  echo "Unsafe local identity directory. Expected a private, user-owned directory." >&2
  exit 1
}
tmp=$(mktemp -d)
kc="$tmp/local.keychain-db"
created=false
cleanup() {
  if [[ "$created" == true ]]; then
    security delete-keychain "$kc" >/dev/null
  fi
  rm -rf "$tmp"
}
trap cleanup EXIT
if [[ ! -e "$key" && ! -e "$cert" && ! -L "$key" && ! -L "$cert" ]]; then
  cat >"$tmp/openssl.cnf" <<'EOF'
[req]
prompt = no
distinguished_name = dn
x509_extensions = code_signing
[dn]
CN = Yfuse Local Code Signing
O = Yfuse Local
[code_signing]
basicConstraints = critical,CA:FALSE
keyUsage = critical,digitalSignature
extendedKeyUsage = critical,codeSigning
subjectKeyIdentifier = hash
EOF
  openssl req -new -newkey rsa:3072 -x509 -sha256 -nodes -days 1095 -config "$tmp/openssl.cnf" \
    -keyout "$tmp/key" -out "$tmp/cert"
  # Refuse to replace an identity, even when running two concurrent builds.
  (set -o noclobber; cat "$tmp/key" > "$key"; cat "$tmp/cert" > "$cert")
fi
for file in "$key" "$cert"; do
  [[ -f "$file" && ! -L "$file" && "$(stat -f '%u:%Lp:%l' "$file")" == "$(id -u):600:1" ]] || {
    echo "Incomplete or unsafe local signing files. Restore the original identity." >&2
    exit 1
  }
done
openssl x509 -in "$cert" -checkend 0 -noout
openssl x509 -in "$cert" -outform der -out "$tmp/leaf.cer"
# codesign selects a certificate by its SHA-1 identifier. Verify exact DER bytes below.
identity=$(shasum -a 1 "$tmp/leaf.cer" | awk '{print toupper($1)}')
password=$(openssl rand -hex 32)
printf '%s\n' "$password" | openssl pkcs12 -export -in "$cert" -inkey "$key" -out "$tmp/local.p12" -passout stdin
before=$(security list-keychains -d user)
security create-keychain -p "$password" "$kc"
created=true
security unlock-keychain -p "$password" "$kc"
security import "$tmp/local.p12" -k "$kc" -P "$password" -x -T /usr/bin/codesign >/dev/null
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$password" "$kc" >/dev/null
unset password
security find-identity -p codesigning "$kc" | grep "$identity" >/dev/null

sign_local() {
  codesign --force --timestamp=none --keychain "$kc" --sign "$identity" "$1"
}
while IFS= read -r -d '' component; do
  if file -b "$component" | grep -q Mach-O; then
    sign_local "$component"
  fi
done < <(find "$app/Contents" -type f ! -path "$app/Contents/MacOS/Yfuse" -print0)
sign_local "$app/Contents/runtime"
sign_local "$app"
codesign --verify --deep --strict "$app"
hdiutil create -ov -volname Yfuse -srcfolder "$stage" -format UDZO "$dmg"
sign_local "$dmg"
security delete-keychain "$kc" >/dev/null
created=false
[[ "$(security list-keychains -d user)" == "$before" ]]
codesign --verify --strict "$dmg"
for item in "$app" "$dmg"; do
  codesign --display --extract-certificates="$tmp/extracted" "$item"
  cmp "$tmp/leaf.cer" "$tmp/extracted0"
  rm "$tmp/extracted0"
done
cp "$tmp/leaf.cer" "${dmg%.dmg}.cer"
echo "Local self-signed build. No Apple notarization."
shasum -a 256 "${dmg%.dmg}.cer"
