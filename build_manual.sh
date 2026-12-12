#!/bin/bash
set -e

SDK=/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1d81-f73c0cec4000/androidsdk
PROJ=/workspace/HeadsetIconPatch/app
ROOT=/workspace/HeadsetIconPatch
BUILD=/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1d81-f73c0cec4000/buildout
AAPT2=$SDK/build-tools/35.0.1/aapt2
D8=$SDK/build-tools/35.0.1/d8
APKSIGNER=$SDK/build-tools/35.0.1/apksigner
ANDROID_JAR=$SDK/platforms/android-35/android.jar

LIB=$ROOT/libs
XPOSED_API=$LIB/libxposed-api-102.jar
XPOSED_SERVICE=$LIB/libxposed-service-102.jar
XPOSED_IFACE=$LIB/libxposed-interface-102.jar

JAVA_SRC=$PROJ/src/main/java
RES=$PROJ/src/main/res
RESOURCES=$PROJ/src/main/resources
MANIFEST=$PROJ/src/main/AndroidManifest.xml
KEYSTORE=$PROJ/release.keystore
OUT=$ROOT/HeadsetIconPatch-v2.1.2.apk

VERSION_CODE=13
VERSION_NAME=2.1.2

rm -rf "$BUILD" && mkdir -p "$BUILD"/{compiled,dex,classes,unsigned}

echo "===== [1/6] aapt2 compile resources ====="
$AAPT2 compile --dir "$RES" -o "$BUILD/compiled/res.zip"

echo "===== [2/6] aapt2 link ====="
$AAPT2 link \
  -o "$BUILD/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$MANIFEST" \
  --java "$BUILD/gen" \
  --min-sdk-version 29 \
  --target-sdk-version 35 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  "$BUILD/compiled/res.zip"

echo "===== [3/6] javac compile java ====="
mkdir -p "$BUILD/classes"
find "$JAVA_SRC" "$BUILD/gen" -name "*.java" > "$BUILD/sources.txt"
javac -encoding UTF-8 \
  -classpath "$ANDROID_JAR:$XPOSED_API:$XPOSED_SERVICE:$XPOSED_IFACE" \
  -source 17 -target 17 \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

echo "===== [4/6] d8 dex ====="
find "$BUILD/classes" -name "*.class" > "$BUILD/classlist.txt"
$D8 --lib "$ANDROID_JAR" \
  --min-api 29 \
  --output "$BUILD/dex" \
  @"$BUILD/classlist.txt" \
  "$XPOSED_SERVICE" \
  "$XPOSED_IFACE"

echo "===== [5/6] 打包 dex 与模块声明进 apk ====="
cd "$BUILD" && cp base.apk unsigned/app.apk && cd unsigned && zip -q -j app.apk ../dex/classes.dex && cd -
cd "$RESOURCES" && zip -q -r "$BUILD/unsigned/app.apk" META-INF && cd -

echo "===== [6/6] apksigner 签名 ====="
$APKSIGNER sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:iconpatch123 \
  --key-pass pass:iconpatch123 \
  --ks-key-alias iconpatch \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --out "$OUT" \
  "$BUILD/unsigned/app.apk"

echo "===== 验证 ====="
$APKSIGNER verify --print-certs "$OUT" | head -5
unzip -l "$OUT" | grep -E "META-INF/xposed|classes.dex|XposedProvider"

echo "===== 完成 ====="
ls -la "$OUT"
