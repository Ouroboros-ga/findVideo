#!/usr/bin/env bash
set -euo pipefail

# Fetches the 5 large upstream binary assets pinned to the exact vendored commit SHA
# so the StoryBridge repository stays lean while passing upstream's verifyRuntime SHA-256 check.
UPSTREAM_SHA="bfde6437ce95fd02dbf75910195ba7df9c629ff6"
BASE_URL="https://raw.githubusercontent.com/0209cc/durian_writing/${UPSTREAM_SHA}"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

ASSETS=(
  "app/src/main/assets/linux/linux.zip"
  "app/src/main/assets/linux/linux-arm64-v8a.zip"
  "app/src/main/assets/linux/linux-x86_64.zip"
  "app/src/main/res/font/lxgw_wenkai_gb_screen.ttf"
  "app/src/main/res/font/noto_serif_sc.ttf"
)

for rel in "${ASSETS[@]}"; do
  if [ -s "$rel" ]; then
    echo "Already present: $rel"
    continue
  fi
  mkdir -p "$(dirname "$rel")"
  echo "Downloading $rel ..."
  curl -fsSL --retry 3 --retry-delay 2 "${BASE_URL}/${rel}" -o "${rel}.tmp"
  mv "${rel}.tmp" "$rel"
  [ -s "$rel" ] || { echo "ERROR: Empty file downloaded: $rel" >&2; exit 1; }
done

echo "All 5 upstream assets fetched successfully."
