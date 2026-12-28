#!/usr/bin/env bash
set -euo pipefail

[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]] || {
  echo 'Disposable cloud Android emulator required' >&2
  exit 1
}
adb shell getprop ro.product.cpu.abilist | tr -d '\r' | grep -qw arm64-v8a
adb install -r -g audit-input/app.apk
adb install -r audit-input/driver.apk
touch /tmp/yfuse-tree-active
python3 qa-current-ui/capture.py
