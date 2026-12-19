#!/bin/sh
# 手机HUD · 构建脚本（纯 aapt2 + javac + d8 + apksigner，不依赖 Gradle）
set -e
cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-/vol1/@appshare/fn-deepseek-harness/okcar编译/android-sdk}"
BT="$SDK/build-tools/35.0.0"
AJ="$SDK/platforms/android-33/android.jar"
VERSION="3.5.33"
CODE="35330"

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
"$BT/d8" --lib "$AJ" --min-api 24 --output build/dex \
  $(find build/classes -name '*.class')

echo "[3/6] aapt2"
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" \
  --manifest AndroidManifest.xml \
  build/res.zip \
  --min-sdk-version 24 --target-sdk-version 33 \
  --version-code "$CODE" --version-name "$VERSION"

cp build/base.apk build/stage.apk
zip -q -j build/stage.apk build/dex/classes.dex

echo "[4/6] zipalign"
"$BT/zipalign" -f -p 4 build/stage.apk build/aligned.apk

echo "[5/6] keystore"
if [ ! -f sign/hud.p12 ]; then
  keytool -genkeypair -keystore sign/hud.p12 -storetype PKCS12 \
    -storepass hudpass123 -keypass hudpass123 -alias hud \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Phone HUD,O=DSH,C=CN" >/dev/null 2>&1
fi

echo "[6/6] sign"
"$BT/apksigner" sign --ks sign/hud.p12 \
  --ks-pass pass:hudpass123 --key-pass pass:hudpass123 --ks-key-alias hud \
  --out "out/PhoneHUD-${VERSION}.apk" build/aligned.apk

"$BT/apksigner" verify --print-certs "out/PhoneHUD-${VERSION}.apk" | head -4

# 版本归档：只增不删，不覆盖旧版本
mkdir -p ../versions
STAMP=$(date +%Y%m%d-%H%M%S)
ARCHIVE="../versions/PhoneHUD-${VERSION}-${STAMP}.apk"
cp "out/PhoneHUD-${VERSION}.apk" "$ARCHIVE"
echo "archived: $ARCHIVE"

ls -lh "out/PhoneHUD-${VERSION}.apk" "$ARCHIVE"
