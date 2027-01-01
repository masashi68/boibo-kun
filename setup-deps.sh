#!/bin/bash
# 依存部品を公式配布元から取得する。curl -f でHTTPエラーを失敗にし、
# 既知のSHA256があるものは照合する（不一致なら中止）。
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p downloads app/libs app/src/main/assets/model app/src/main/jniLibs/arm64-v8a

fetch() { # url dest [sha256]
  local url="$1" dest="$2" sha="${3:-}"
  if [ -f "$dest" ] && [ -n "$sha" ] && echo "$sha  $dest" | sha256sum -c - >/dev/null 2>&1; then
    echo "skip (hash ok): $dest"; return
  fi
  echo "fetch: $url"
  curl -fL --retry 3 -o "$dest.tmp" "$url"
  if [ -n "$sha" ]; then
    echo "$sha  $dest.tmp" | sha256sum -c -
  fi
  mv "$dest.tmp" "$dest"
}

# VOICEVOX CORE 0.17.3 (MIT) — java_packages.zip 内の AAR を使う
fetch "https://github.com/VOICEVOX/voicevox_core/releases/download/0.17.3/java_packages.zip" \
  downloads/java_packages.zip \
  a7f21bf8bb0e2ff5b81fa6c6c4130a999512edb44a07cd566263bd893707d12e
if [ ! -f app/libs/voicevoxcore-android-0.17.3.aar ]; then
  unzip -oq downloads/java_packages.zip -d downloads/java_packages
  cp "$(find downloads/java_packages -name 'voicevoxcore-android-0.17.3.aar' | head -1)" app/libs/
fi

# VOICEVOX ONNX Runtime 1.23.2 (android-arm64)
fetch "https://github.com/VOICEVOX/onnxruntime-builder/releases/download/voicevox_onnxruntime-1.23.2/voicevox_onnxruntime-android-arm64-1.23.2.tgz" \
  downloads/voicevox_onnxruntime-android-arm64-1.23.2.tgz \
  43e6fc2a89ea6412d4cc20215042a3b34da22fdf05c1bb76256a686f82378d46
if [ ! -f app/src/main/jniLibs/arm64-v8a/libvoicevox_onnxruntime.so ]; then
  tar -xzf downloads/voicevox_onnxruntime-android-arm64-1.23.2.tgz -C downloads
  cp "$(find downloads -name 'libvoicevox_onnxruntime.so' | head -1)" app/src/main/jniLibs/arm64-v8a/
fi

# 音声モデル 0.vvm (voicevox_vvm 0.18.0) — 期待ハッシュ不明のため -f のみ
fetch "https://github.com/VOICEVOX/voicevox_vvm/releases/download/0.18.0/0.vvm" \
  app/src/main/assets/model/0.vvm

# OpenJTalk 辞書 1.11 — 期待ハッシュ不明のため -f のみ
if [ ! -d app/src/main/assets/dict/open_jtalk_dic_utf_8-1.11 ]; then
  fetch "https://sourceforge.net/projects/open-jtalk/files/Dictionary/open_jtalk_dic-1.11/open_jtalk_dic_utf_8-1.11.tar.gz/download" \
    downloads/dict.tar.gz
  mkdir -p app/src/main/assets/dict
  tar -xzf downloads/dict.tar.gz -C app/src/main/assets/dict
fi

echo "done. 次は ./build-manual.sh"
