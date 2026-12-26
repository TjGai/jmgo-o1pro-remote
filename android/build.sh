#!/bin/bash
# 坚果 O1 Pro 遥控器 · 安卓蓝牙版 构建脚本（不依赖 Gradle，直接用 Android SDK build-tools）
# 用法：bash android/build.sh
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/34.0.0"
PLAT="$SDK/platforms/android-34/android.jar"
KS="keystore/debug.jks"
OUT="build/JMGO-Remote-Android.apk"

rm -rf build
mkdir -p build/gen build/classes build/dex build/apk assets

# 1) 同步网页版界面到 assets（同一份 UI，App 内走蓝牙桥、浏览器内走 HTTP 后端）
cp ../web/index.html assets/index.html

# 2) 资源编译 + 生成 R.java
"$BT/aapt" package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$PLAT"

# 3) 编译 Java
find java build/gen -name "*.java" > build/sources.txt
javac -source 1.8 -target 1.8 -encoding UTF-8 -cp "$PLAT" -d build/classes @build/sources.txt

# 4) 转 dex
"$BT/d8" --lib "$PLAT" --output build/dex $(find build/classes -name "*.class")

# 5) 打未签名 APK（资源 + assets）
"$BT/aapt" package -f -M AndroidManifest.xml -S res -A assets -I "$PLAT" -F build/apk/unsigned.apk

# 6) 塞入 classes.dex
( cd build/dex && zip -q -X ../apk/unsigned.apk classes.dex )

# 7) 4 字节对齐
"$BT/zipalign" -f 4 build/apk/unsigned.apk build/apk/aligned.apk

# 8) 签名（首次自动生成调试签名）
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
