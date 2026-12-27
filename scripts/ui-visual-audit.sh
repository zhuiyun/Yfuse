#!/usr/bin/env bash
set -euo pipefail

# Closed-loop visual screenshot audit helper for Yfuse desktop Compose UIs (macOS & Windows).
# Usage:
#   ./scripts/ui-visual-audit.sh [output-dir]
# Defaults to /tmp/yfuse-ui-audit so rendered PNGs never pollute the git working tree.

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${1:-/tmp/yfuse-ui-audit}"

rm -rf "$OUT_DIR/macos" "$OUT_DIR/windows"
mkdir -p "$OUT_DIR/macos" "$OUT_DIR/windows"

echo "==> Rendering macOS Compose visual audit screenshots -> $OUT_DIR/macos"
"$ROOT/gradlew" -p "$ROOT/macosApp" -PyfuseUseRunningJdk jvmTest \
  -Dyfuse.uiEvidence="$OUT_DIR/macos" --rerun-tasks --console=plain

echo "==> Rendering Windows Compose visual audit screenshots -> $OUT_DIR/windows"
"$ROOT/gradlew" -p "$ROOT/windowsApp" -PyfuseUseRunningJdk jvmTest \
  -Dyfuse.uiEvidence="$OUT_DIR/windows" --rerun-tasks --console=plain

echo "==> Captured visual audit PNGs:"
ls -lh "$OUT_DIR/macos" "$OUT_DIR/windows"
