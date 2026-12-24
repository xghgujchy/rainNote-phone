#!/usr/bin/env bash
# rainNote · 安卓端构建脚本
# 纯命令行构建（无需 Gradle/Android Studio）：
#   aapt2 compile/link  ->  javac  ->  d8  ->  合并 dex  ->  zipalign  ->  apksigner
set -euo pipefail

PHONE_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ROOT_DIR="$(cd "$PHONE_DIR/.." && pwd)"

# 工具链位置：优先环境变量，其次默认 .toolchain
TOOLCHAIN="${MOJI_TOOLCHAIN:-D:/workbuddydata/2026-12-22-15-07-38/.toolchain}"
JDK="$TOOLCHAIN/jdk/jdk-17.0.2"
JAVA="$JDK/bin/java.exe"
JAVAC="$JDK/bin/javac.exe"
KEYTOOL="$JDK/bin/keytool.exe"
BT="$TOOLCHAIN/sdk/build-tools"
ANDROID_JAR="$TOOLCHAIN/sdk/platform/android.jar"
AAPT2="$BT/aapt2.exe"
ZIPALIGN="$BT/zipalign.exe"
D8_JAR="$BT/lib/d8.jar"
APKSIGNER_JAR="$BT/lib/apksigner.jar"

APP="$PHONE_DIR/app/src/main"
OUT="$PHONE_DIR/build"
WORK="$OUT/.work"
GEN="$WORK/gen"
CLASSES="$WORK/classes"
DEX="$WORK/dex"
KEYSTORE="$OUT/debug.keystore"
APK_UNALIGNED="$WORK/unaligned.apk"
APK_ALIGNED="$WORK/aligned.apk"
APP_VERSION="$(grep -o 'android:versionName="[^"]*"' "$APP/AndroidManifest.xml" | head -1 | sed 's/.*="\(.*\)"/\1/')"
[ -z "$APP_VERSION" ] && APP_VERSION="1.0.0"
APK_NAME="${APK_NAME:-rainNote-v${APP_VERSION}.apk}"
APK_FINAL="$OUT/$APK_NAME"

echo "[1/8] 准备构建目录"
rm -rf "$WORK"
mkdir -p "$GEN" "$CLASSES" "$DEX"

echo "[2/8] aapt2 编译资源"
"$AAPT2" compile --dir "$APP/res" -o "$WORK/res.zip"

echo "[3/8] aapt2 链接资源（生成 R.java + 基础 APK）"
"$AAPT2" link \
  -o "$WORK/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -R "$WORK/res.zip" \
  -A "$APP/assets" \
  --java "$GEN" \
  --auto-add-overlay

echo "[4/8] javac 编译 Java 源码"
cd "$PHONE_DIR"
find app/src/main/java -name "*.java" > build/.work/sources.txt
find build/.work/gen -name "*.java" >> build/.work/sources.txt
"$JAVAC" -encoding UTF-8 -nowarn -Xlint:-options \
  -source 8 -target 8 \
  -classpath "$ANDROID_JAR" \
  -d "$CLASSES" @"$WORK/sources.txt"

echo "[5/8] d8 转换为 classes.dex"
find build/.work/classes -name "*.class" > build/.work/classes.txt
"$JAVA" -Xmx1g -cp "$D8_JAR" com.android.tools.r8.D8 \
  --min-api 24 --lib "$ANDROID_JAR" \
  --output "$DEX" @"$WORK/classes.txt"

echo "[6/8] 合并 dex 到 APK"
python - "$WORK/base.apk" "$DEX/classes.dex" "$APK_UNALIGNED" <<'PY'
import sys, zipfile, shutil
base, dex, out = sys.argv[1], sys.argv[2], sys.argv[3]
shutil.copyfile(base, out)
with zipfile.ZipFile(out, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
print("merged:", out)
PY

echo "[7/8] zipalign 对齐"
"$ZIPALIGN" -f 4 "$APK_UNALIGNED" "$APK_ALIGNED"

echo "[8/8] apksigner 签名"
if [ ! -f "$KEYSTORE" ]; then
  "$KEYTOOL" -genkeypair -v \
    -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=rainNote, OU=rainNote, O=rainNote, L=Local, ST=Local, C=CN"
fi
"$JAVA" -jar "$APKSIGNER_JAR" sign \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out "$APK_FINAL" "$APK_ALIGNED"

"$JAVA" -jar "$APKSIGNER_JAR" verify --verbose "$APK_FINAL"
echo
echo "构建完成: $APK_FINAL"
ls -la "$APK_FINAL"
