#!/usr/bin/env bash
# ============================================================
# APK.1 安装器 一键构建脚本
# 无需 Gradle / Android Studio，直接用 SDK 工具链打包签名
# 依赖：JDK 17+、Android SDK（build-tools + platforms）
# ============================================================
set -euo pipefail
cd "$(dirname "$0")"

# ---- 定位 SDK 与工具 ----
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-}/Android/Sdk}}"
if [ ! -d "$SDK" ]; then
    echo "❌ 未找到 Android SDK，请设置 ANDROID_HOME 或安装到 %LOCALAPPDATA%\\Android\\Sdk"
    exit 1
fi
SDK="$(cygpath -u "$SDK" 2>/dev/null || echo "$SDK")"

BT="$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
PLAT="$(ls -d "$SDK"/platforms/android-*/ 2>/dev/null | sort -V | tail -1)"
if [ ! -d "$BT" ] || [ ! -d "$PLAT" ]; then
    echo "❌ SDK 缺少 build-tools 或 platforms，请先用 sdkmanager 安装"
    exit 1
fi
AJ="$PLAT/android.jar"
echo "SDK         : $SDK"
echo "build-tools : $BT"
echo "platform    : $PLAT"

MIN=21      # Android 5.0
TGT=35
VCODE=3
VNAME=1.2

rm -rf build
mkdir -p build/gen build/classes build/dex dist

echo "[1/7] 生成图标 PNG"
javac -encoding UTF-8 -d build/tools tools/IconGen.java
java -cp build/tools IconGen res

echo "[2/7] 编译资源 (aapt2 compile)"
"$BT/aapt2.exe" compile --dir res -o build/res.zip

echo "[3/7] 链接资源 (aapt2 link)"
"$BT/aapt2.exe" link -o build/app.unsigned.apk \
    -I "$AJ" \
    --manifest AndroidManifest.xml \
    -R build/res.zip \
    --java build/gen \
    --auto-add-overlay \
    --min-sdk-version "$MIN" --target-sdk-version "$TGT" \
    --version-code "$VCODE" --version-name "$VNAME"

echo "[4/7] 编译 Java (javac)"
# shellcheck disable=SC2046
javac -encoding UTF-8 -source 1.8 -target 1.8 \
    -bootclasspath "$AJ" -classpath "$AJ" \
    -d build/classes $(find src build/gen -name '*.java')

echo "[5/7] 转 DEX (d8)"
# shellcheck disable=SC2046
"$BT/d8.bat" --release --lib "$AJ" --min-api "$MIN" \
    --output build/dex $(find build/classes -name '*.class')

# classes.dex 放进 APK 根目录（用 JDK 自带 jar，Git Bash 没有 zip/jar 命令）
JAVA_HOME_DIR="$(java -XshowSettings:properties -version 2>&1 \
    | sed -n 's/.*java\.home = \(.*\)$/\1/p' | head -n 1)"
JAR="$JAVA_HOME_DIR/bin/jar.exe"
if [ ! -f "$JAR" ]; then
    echo "❌ 未找到 jar 工具：$JAR"
    exit 1
fi
"$JAR" uf build/app.unsigned.apk -C build/dex classes.dex

echo "[6/7] 对齐 (zipalign)"
"$BT/zipalign.exe" -f 4 build/app.unsigned.apk build/app.aligned.apk

echo "[7/7] 签名 (keytool + apksigner)"
KS=release.jks
if [ ! -f "$KS" ]; then
    echo "  首次构建，生成签名密钥库 release.jks（口令 android，请妥善保管以便日后升级）"
    "$JAVA_HOME_DIR/bin/keytool.exe" -genkeypair -keystore "$KS" -storetype PKCS12 \
        -storepass android -keypass android \
        -alias apk1 -keyalg RSA -keysize 2048 -validity 10950 \
        -dname "CN=APK1 Installer, OU=Personal, O=JQ, C=CN"
fi
"$BT/apksigner.bat" sign \
    --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --min-sdk-version "$MIN" \
    --out dist/APK1Installer.apk build/app.aligned.apk

echo "---- 校验 ----"
"$BT/apksigner.bat" verify --print-certs dist/APK1Installer.apk | head -n 4
"$BT/aapt.exe" dump badging dist/APK1Installer.apk | grep -E '^(package|application-label|sdkVersion|targetSdkVersion|uses-permission|launchable)' || true
echo
ls -l dist/APK1Installer.apk
echo "✅ 构建完成：$(pwd)/dist/APK1Installer.apk"
