#!/usr/bin/env bash
set -euo pipefail

adb shell getprop ro.product.cpu.abilist | tr -d '\r' | grep -qw arm64-v8a
adb install -r -g audit-input/app.apk
adb install -r audit-input/driver.apk
touch /tmp/yfuse-tree-active
python3 qa-current-ui/capture.py
