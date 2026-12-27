#!/bin/bash
# 坚果 O1 Pro 遥控器 · 安卓手机版 构建脚本（不依赖 Gradle，直接用 Android SDK build-tools）
# 用法：bash android/build.sh
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/34.0.0"
PLAT="$SDK/platforms/android-34/android.jar"
KS="keystore/debug.jks"
# 产物文件名带版本号（从 AndroidManifest.xml 读 versionName，如 JMGO-Remote-Android-1.6.5.apk）
VER="$(grep -o 'android:versionName="[^"]*"' AndroidManifest.xml | head -1 | sed 's/.*="\(.*\)"/\1/')"
OUT="build/JMGO-Remote-Android-${VER}.apk"

rm -rf build
mkdir -p build/gen build/classes build/dex build/apk

# 1) 编译并链接资源（生成 R.java），产出 base.apk
"$BT/aapt2" compile --dir res -o build/apk/res.zip
"$BT/aapt2" link -I "$PLAT" --manifest AndroidManifest.xml -R build/apk/res.zip \
  --java build/gen --auto-add-overlay -o build/apk/base.apk

# 2) 编译 Java
find java build/gen -name "*.java" > build/sources.txt
javac -source 1.8 -target 1.8 -encoding UTF-8 -cp "$PLAT" -d build/classes @build/sources.txt

# 3) 转 dex
"$BT/d8" --lib "$PLAT" --output build/dex $(find build/classes -name "*.class")

# 4) 把 dex 与 assets 塞进 base.apk（aapt2 link 的 -A 需要目录存在且不能再用 zip 覆盖，直接 zip 放入）
( cd build/dex && zip -q -X ../apk/base.apk classes.dex )
rm -rf build/stage
# 重新构建前把最新页面同步进 assets（唯一源：web/index.html 已于「只保留手机版」时移除，页面现以 assets/index.html 为准）
mkdir -p build/stage/assets
cp -r assets/. build/stage/assets/
( cd build/stage && zip -q -X -r ../apk/base.apk assets )

# 5) 4 字节对齐
"$BT/zipalign" -f 4 build/apk/base.apk build/apk/aligned.apk

# 6) 签名（首次自动生成调试签名）
if [ ! -f "$KS" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -alias jmgo -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass android -keypass android -dname "CN=WorkBuddy, OU=Team, O=WorkBuddy, C=CN"
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias jmgo --out "$OUT" build/apk/aligned.apk

"$BT/apksigner" verify "$OUT"
echo "OK -> android/$OUT"
ls -la "$OUT"
