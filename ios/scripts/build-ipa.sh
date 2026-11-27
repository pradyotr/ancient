#!/usr/bin/env bash
# Builds build/Ancient.ipa. Runs on macOS only (GitHub Actions runner). Needs Xcode + XcodeGen.
#
# The .ipa is ad-hoc signed ("-"), which is NOT installable as-is. AltStore re-signs it with your Apple ID.
set -euo pipefail
cd "$(dirname "$0")/.."

mkdir -p build
xcodegen generate

xcodebuild \
  -project Ancient.xcodeproj \
  -scheme Ancient \
  -configuration Release \
  -sdk iphoneos \
  -destination 'generic/platform=iOS' \
  -derivedDataPath build/DerivedData \
  CODE_SIGNING_ALLOWED=NO \
  CODE_SIGNING_REQUIRED=NO \
  CODE_SIGN_IDENTITY="" \
  build 2>&1 | tee build/xcodebuild.log | grep -E "error:|warning: .*Ancient|BUILD (SUCCEEDED|FAILED)" || true

# grep/tee hide xcodebuild's exit code, so check the result explicitly.
APP="build/DerivedData/Build/Products/Release-iphoneos/Ancient.app"
if [ ! -d "$APP" ] || ! grep -q "BUILD SUCCEEDED" build/xcodebuild.log; then
  echo "Build failed. Full log: build/xcodebuild.log"
  exit 1
fi
if [ ! -f "$APP/dota_map.jpg" ]; then
  echo "dota_map.jpg missing from the app bundle"
  exit 1
fi

codesign --force --sign - "$APP"

rm -rf build/Payload build/Ancient.ipa
mkdir -p build/Payload
cp -R "$APP" build/Payload/
(cd build && zip -qry Ancient.ipa Payload)
echo "Built build/Ancient.ipa ($(du -h build/Ancient.ipa | cut -f1))"
