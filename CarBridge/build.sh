#!/bin/sh
# 车机端 HUD 桥 · 构建脚本（纯 aapt2 + javac + d8 + apksigner）
set -e
cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-/vol1/@appshare/fn-deepseek-harness/okcar编译/android-sdk}"
BT="$SDK/build-tools/35.0.0"
AJ="$SDK/platforms/android-33/android.jar"
VERSION="3.5.31"
CODE="35310"

if [ ! -f "$AJ" ]; then
  echo "找不到 android.jar: $AJ" >&2
  exit 1
fi

rm -rf build
mkdir -p build/classes build/dex out sign

echo "[1/6] javac"
javac -source 1.8 -target 1.8 -encoding UTF-8 -Xlint:-options \
  -bootclasspath "$AJ" \
  -d build/classes $(find src -name '*.java')

echo "[2/6] d8"
"$BT/d8" --lib "$AJ" --min-api 19 --output build/dex \
  $(find build/classes -name '*.class')

echo "[3/6] aapt2"
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" \
  --manifest AndroidManifest.xml \
  build/res.zip \
  --min-sdk-version 19 --target-sdk-version 33 \
  --version-code "$CODE" --version-name "$VERSION"

cp build/base.apk build/stage.apk
zip -q -j build/stage.apk build/dex/classes.dex

echo "[4/6] zipalign"
"$BT/zipalign" -f -p 4 build/stage.apk build/aligned.apk

echo "[5/6] keystore"
if [ ! -f sign/carbridge.p12 ]; then
  keytool -genkeypair -keystore sign/carbridge.p12 -storetype PKCS12 \
    -storepass carbridge123 -keypass carbridge123 -alias carbridge \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Car HUD Bridge,O=DSH,C=CN" >/dev/null 2>&1
fi

echo "[6/6] sign"
"$BT/apksigner" sign --ks sign/carbridge.p12 \
  --ks-pass pass:carbridge123 --key-pass pass:carbridge123 --ks-key-alias carbridge \
  --out "out/CarBridge-${VERSION}.apk" build/aligned.apk

"$BT/apksigner" verify --print-certs "out/CarBridge-${VERSION}.apk" | head -4

mkdir -p ../versions
STAMP=$(date +%Y%m%d-%H%M%S)
ARCHIVE="../versions/CarBridge-${VERSION}-${STAMP}.apk"
cp "out/CarBridge-${VERSION}.apk" "$ARCHIVE"
echo "archived: $ARCHIVE"

ls -lh "out/CarBridge-${VERSION}.apk" "$ARCHIVE"
