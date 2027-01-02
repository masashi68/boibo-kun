#!/bin/bash
# Gradle Worker Daemon がこのVMのJava TCP制限で起動できないため、
# 同じ公式ツール (aapt2 / javac / d8 / zipalign / apksigner) で手動ビルドする代替手順。
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/tools/jdk-17.0.21.1+2}"
export TMPDIR="${TMPDIR:-$HOME/tmp-boibo}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/Android/Sdk"
BT="$SDK/build-tools/35.0.0"
ANDROID_JAR="$SDK/platforms/android-35/android.jar"
OUT="app/build/manual"
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/aar"

# AAR展開
unzip -oq app/libs/voicevoxcore-android-0.17.3.aar -d "$OUT/aar"

# リソース
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml --rename-manifest-package jp.boibokun.tts \
  -A app/src/main/assets \
  --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code 57 --version-name 0.6.33 \
  "$OUT/res/res.zip"

# Javaコンパイル
CP="$ANDROID_JAR:$OUT/aar/classes.jar:app/libs/gson-2.10.1.jar:app/libs/jakarta.validation-api-3.0.2.jar:app/libs/jakarta.annotation-api-2.1.1.jar:app/libs/kotlin-stdlib-1.9.10.jar:app/libs/kotlin-stdlib-jdk8-1.9.10.jar:app/libs/annotations-13.0.jar"
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 -cp "$CP" -d "$OUT/classes" @"$OUT/sources.txt"

# dex化
"$JAVA_HOME/bin/jar" cf "$OUT/app-classes.jar" -C "$OUT/classes" .
"$JAVA_HOME/bin/java" -Xmx768m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --release --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  "$OUT/app-classes.jar" "$OUT/aar/classes.jar" \
  app/libs/gson-2.10.1.jar app/libs/jakarta.validation-api-3.0.2.jar \
  app/libs/jakarta.annotation-api-2.1.1.jar app/libs/kotlin-stdlib-1.9.10.jar \
  app/libs/kotlin-stdlib-jdk8-1.9.10.jar app/libs/annotations-13.0.jar

# dexとネイティブライブラリを追加 (無圧縮)
cd "$OUT"
mkdir -p staging/lib/arm64-v8a
cp dex/*.dex staging/
cp aar/jni/arm64-v8a/libc++_shared.so staging/lib/arm64-v8a/
cp aar/jni/arm64-v8a/libvoicevox_core_java_api.so staging/lib/arm64-v8a/
cp ../../../app/src/main/jniLibs/arm64-v8a/libvoicevox_onnxruntime.so staging/lib/arm64-v8a/
(cd staging && zip -q -0 -r ../unsigned.apk classes*.dex lib)
cd ../../..

# 整列と署名
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
# 署名鍵はプロジェクト直下に置く（$OUT は毎回削除されるため。同じ鍵で上書きインストール可能にする）
KEYSTORE="debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android \
  --key-pass pass:android --out "$OUT/app-debug.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT/app-debug.apk"
ls -lh "$OUT/app-debug.apk"
sha256sum "$OUT/app-debug.apk"
