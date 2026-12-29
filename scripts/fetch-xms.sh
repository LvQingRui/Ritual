#!/usr/bin/env bash
# Exact AAR from the Xiaomi Vela interconnect appendix. Never unpack the example signing files.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=app/libs/xms-wearable-lib_1.4_release.aar
sha=9c40fd1c5409bb948523d503af71e2978ae522c35636afe7d64f474c0f6bc195
verify() { printf '%s  %s\n' "$sha" "$1" | shasum -a 256 -c -; }
if [[ -f "$sdk" ]]; then verify "$sdk"; exit; fi
mkdir -p build app/libs
tmp="$(mktemp -d build/mi-sdk.XXXXXXXX)"
trap 'rm -f "$tmp/demo.zip" "$tmp/sdk.aar"; rmdir "$tmp"' EXIT
curl -fsSL --retry 2 https://cdn.cnbj3-fusion.fds.api.mi-img.com/quickapp-vela/interconnect_dev_test_demo.zip -o "$tmp/demo.zip"
unzip -p "$tmp/demo.zip" "interconnect_dev_test_demo/libs/${sdk##*/}" > "$tmp/sdk.aar"
verify "$tmp/sdk.aar"
mv "$tmp/sdk.aar" "$sdk"
