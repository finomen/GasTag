#!/bin/sh
set -eu

cd "$(dirname "$0")"
VERSION_NAME="${1:-1.0}"
BUILD_NUMBER="${2:-1}"

xcodegen generate

xcodebuild \
  -project GasTag.xcodeproj \
  -scheme GasTag \
  -configuration Release \
  -sdk iphoneos \
  -destination 'generic/platform=iOS' \
  -derivedDataPath build/DerivedData \
  MARKETING_VERSION="$VERSION_NAME" \
  CURRENT_PROJECT_VERSION="$BUILD_NUMBER" \
  CODE_SIGNING_ALLOWED=NO \
  CODE_SIGNING_REQUIRED=NO \
  CODE_SIGN_IDENTITY="" \
  build

rm -rf build/Payload build/GasTag.ipa
mkdir -p build/Payload
cp -R build/DerivedData/Build/Products/Release-iphoneos/GasTag.app build/Payload/
(cd build && zip -qr GasTag.ipa Payload)
echo "Built $(pwd)/build/GasTag.ipa"
