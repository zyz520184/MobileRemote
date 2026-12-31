#!/usr/bin/env bash
# 超级遥控构建：aapt2 -> javac -> d8 -> zipalign -> apksigner
# 签名密钥自备：KEYSTORE / KEY_ALIAS / KEY_PASS 环境变量传入，仓库不含密钥
set -euo pipefail
export LANG=C.UTF-8 LC_ALL=C.UTF-8
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
ANDROID_SDK="${ANDROID_SDK:-$HOME/workspace/tools/android-sdk}"
BT="$ANDROID_SDK/build-tools/28.0.3"
ANDROID_JAR="$ANDROID_SDK/platforms/android-28/android.jar"
OUT_DIR="${OUT_DIR:-$HOME/workspace/your_files}"
APK_NAME="超级遥控-1.2.10.apk"
KEYSTORE="${KEYSTORE:?set KEYSTORE to your keystore path}"
KEY_ALIAS="${KEY_ALIAS:-mobileremote-super}"
PASS="${KEY_PASS:?set KEY_PASS}"

rm -rf build
mkdir -p build/classes build/dex "$OUT_DIR"

"$BT/aapt2" compile --dir res -o build/compiled.zip
# 不生成 R.java：包名含 Java 关键字 super，代码里不引用 R
"$BT/aapt2" link -o build/unsigned.apk \
  --compile-sdk-version-code 22 --compile-sdk-version-name 5.1.1 \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  -A assets \
  build/compiled.zip

find src -name '*.java' > build/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 7 -target 7 \
  -bootclasspath "$ANDROID_JAR" \
  -d build/classes @build/sources.txt

# shellcheck disable=SC2046
"$BT/d8" --min-api 19 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')

cp build/unsigned.apk build/with-dex.apk
python3 - <<'PYEOF'
import zipfile
data=open('build/dex/classes.dex','rb').read()
info=zipfile.ZipInfo('classes.dex', date_time=(1980,1,1,0,0,0))
info.compress_type=zipfile.ZIP_DEFLATED
info.external_attr=0o644<<16
with zipfile.ZipFile('build/with-dex.apk','a') as z:
    z.writestr(info, data)
PYEOF

"$BT/zipalign" -f 4 build/with-dex.apk build/aligned.apk

"$BT/apksigner" sign --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT_DIR/$APK_NAME" build/aligned.apk

echo "Built: $OUT_DIR/$APK_NAME"
"$BT/apksigner" verify --verbose "$OUT_DIR/$APK_NAME"
"$BT/aapt" dump badging "$OUT_DIR/$APK_NAME"
ls -lh "$OUT_DIR/$APK_NAME"
