#!/bin/bash
# 大容量の依存バイナリを公式配布元から取得して配置する。
# リポジトリには含めていないため、ビルド前に一度実行すること。
set -euo pipefail
cd "$(dirname "$0")"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "== VOICEVOX CORE 0.17.3 (Android Java API AAR) =="
curl -L -o "$TMP/java_packages.zip" \
  https://github.com/VOICEVOX/voicevox_core/releases/download/0.17.3/java_packages.zip
unzip -oq "$TMP/java_packages.zip" -d "$TMP/java_packages"
mkdir -p app/libs
cp "$TMP/java_packages/jp/hiroshiba/voicevoxcore/voicevoxcore-android/0.17.3/voicevoxcore-android-0.17.3.aar" app/libs/

echo "== VOICEVOX ONNX Runtime 1.23.2 (android-arm64) =="
curl -L -o "$TMP/onnxruntime.tgz" \
  https://github.com/VOICEVOX/onnxruntime-builder/releases/download/voicevox_onnxruntime-1.23.2/voicevox_onnxruntime-android-arm64-1.23.2.tgz
tar xzf "$TMP/onnxruntime.tgz" -C "$TMP"
mkdir -p app/src/main/jniLibs/arm64-v8a
cp "$TMP/voicevox_onnxruntime-android-arm64-1.23.2/lib/libvoicevox_onnxruntime.so" app/src/main/jniLibs/arm64-v8a/

echo "== 音声モデル 0.vvm (voicevox_vvm 0.18.0) =="
mkdir -p app/src/main/assets/model
curl -L -o app/src/main/assets/model/0.vvm \
  https://github.com/VOICEVOX/voicevox_vvm/releases/download/0.18.0/0.vvm

echo "== OpenJTalk 辞書 1.11 =="
curl -L -o "$TMP/dict.tar.gz" \
  "https://sourceforge.net/projects/open-jtalk/files/Dictionary/open_jtalk_dic-1.11/open_jtalk_dic_utf_8-1.11.tar.gz/download"
mkdir -p app/src/main/assets/dict
tar xzf "$TMP/dict.tar.gz" -C app/src/main/assets/dict

echo "== Java ライブラリ (Maven Central) =="
M=https://repo1.maven.org/maven2
curl -L -o app/libs/gson-2.10.1.jar                  $M/com/google/code/gson/gson/2.10.1/gson-2.10.1.jar
curl -L -o app/libs/jakarta.validation-api-3.0.2.jar $M/jakarta/validation/jakarta.validation-api/3.0.2/jakarta.validation-api-3.0.2.jar
curl -L -o app/libs/jakarta.annotation-api-2.1.1.jar $M/jakarta/annotation/jakarta.annotation-api/2.1.1/jakarta.annotation-api-2.1.1.jar
curl -L -o app/libs/kotlin-stdlib-1.9.10.jar         $M/org/jetbrains/kotlin/kotlin-stdlib/1.9.10/kotlin-stdlib-1.9.10.jar
curl -L -o app/libs/kotlin-stdlib-jdk8-1.9.10.jar    $M/org/jetbrains/kotlin/kotlin-stdlib-jdk8/1.9.10/kotlin-stdlib-jdk8-1.9.10.jar
curl -L -o app/libs/annotations-13.0.jar             $M/org/jetbrains/annotations/13.0/annotations-13.0.jar

echo "完了。次に ./build-manual.sh か Gradle でビルドできる。"
