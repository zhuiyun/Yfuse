set -euo pipefail
sock="$RUNNER_TEMP/studio-emby.sock"
mkdir -p qa-emby-local
sudo unshare -n -- /usr/bin/python3 qa-scrub/isolated.py qa-emby-bin/opt/emby-server qa-media qa-emby-local "$sock" > "$RUNNER_TEMP/isolated.log" 2>&1 &
pid=$!
trap 'sudo kill "$pid" 2>/dev/null || true' EXIT
for ((i=0;i<160;i++)); do
    if [[ -S "$sock" ]]; then break; fi
    sudo kill -0 "$pid" 2>/dev/null || exit 1
    sleep 1
done
test -S "$sock"
/usr/bin/python3 qa-scrub/isolated.py relay "$sock" >/dev/null 2>&1 &
relay=$!
trap 'kill "$relay" 2>/dev/null || true; sudo kill "$pid" 2>/dev/null || true' EXIT
python3 qa-functional/studio_art.py
bash qa-functional/driver-build.sh
python3 qa-functional/studio_library.py
