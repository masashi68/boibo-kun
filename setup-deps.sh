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
  # -C - で中断した取得を再開しながら繰り返す（SourceForge等で
  # 転送が途中で切れる対策。ハッシュ照合があるので壊れた再開は検出できる）
  local attempt=0
  until curl -fL --retry 3 --retry-all-errors -C - -o "$dest.tmp" "$url"; do
    attempt=$((attempt + 1))
    if [ "$attempt" -ge 10 ]; then
      echo "fetch failed after retries: $url" >&2
      return 1
    fi
    echo "retry $attempt: $url"
    sleep 2
  done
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

# Javaライブラリ6jar (build-manual.sh / app/build.gradle が使う) — Maven Central公式
# SHA256は手元で動作確認済みの app/libs/*.jar から記録したもの
fetch "https://repo1.maven.org/maven2/com/google/code/gson/gson/2.10.1/gson-2.10.1.jar" \
  app/libs/gson-2.10.1.jar \
  4241c14a7727c34feea6507ec801318a3d4a90f070e4525681079fb94ee4c593
fetch "https://repo1.maven.org/maven2/jakarta/validation/jakarta.validation-api/3.0.2/jakarta.validation-api-3.0.2.jar" \
  app/libs/jakarta.validation-api-3.0.2.jar \
  291c25e6910cc6a7ebd96d4c6baebf6d7c37676c5482c2d96146e901b62c1fc9
fetch "https://repo1.maven.org/maven2/jakarta/annotation/jakarta.annotation-api/2.1.1/jakarta.annotation-api-2.1.1.jar" \
  app/libs/jakarta.annotation-api-2.1.1.jar \
  5f65fdaf424eee2b55e1d882ba9bb376be93fb09b37b808be6e22e8851c909fe
fetch "https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.10/kotlin-stdlib-1.9.10.jar" \
  app/libs/kotlin-stdlib-1.9.10.jar \
  55e989c512b80907799f854309f3bc7782c5b3d13932442d0379d5c472711504
fetch "https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk8/1.9.10/kotlin-stdlib-jdk8-1.9.10.jar" \
  app/libs/kotlin-stdlib-jdk8-1.9.10.jar \
  a4c74d94d64ce1abe53760fe0389dd941f6fc558d0dab35e47c085a11ec80f28
fetch "https://repo1.maven.org/maven2/org/jetbrains/annotations/13.0/annotations-13.0.jar" \
  app/libs/annotations-13.0.jar \
  ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478

# 音声モデル 0.vvm (voicevox_vvm 0.18.0)
# SHA256は手元で動作確認済みの app/src/main/assets/model/0.vvm
# (downloads/0.vvm と同一) から記録したもの
fetch "https://github.com/VOICEVOX/voicevox_vvm/releases/download/0.18.0/0.vvm" \
  app/src/main/assets/model/0.vvm \
  ecd35374d4182cd883cba5040376f7f888cc6ba248b1c2f4cea07cdb34bb1318

# 日本語の辞書: PyPI の pyopenjtalk-plus 0.4.1.post11 に入っているもの
# （Open JTalk 1.11 の辞書の読みとアクセントを改良したもの。形式と容量は同じ）
fetch "https://files.pythonhosted.org/packages/70/78/17557c47e57cb28d923326f6b7437316a634cdff269106b20fab44105731/pyopenjtalk_plus-0.4.1.post11.tar.gz" \
  downloads/pyopenjtalk_plus-0.4.1.post11.tar.gz \
  030f774945f967ce8e15a7c014ecfb0d2ed0ed01c74777ae21721a03590dfbf1
DICT_SHA=672fb2ebf08f11aaa0644c792303260ccc29ca0acdea708c3f2fdb1580c8207d
if ! echo "$DICT_SHA  app/src/main/assets/dict/pyopenjtalk-plus-0.4.1.post11/sys.dic" \
    | sha256sum -c - >/dev/null 2>&1; then
  mkdir -p app/src/main/assets/dict/pyopenjtalk-plus-0.4.1.post11
  tar -xzf downloads/pyopenjtalk_plus-0.4.1.post11.tar.gz \
    -C app/src/main/assets/dict/pyopenjtalk-plus-0.4.1.post11 --strip-components=3 \
    pyopenjtalk_plus-0.4.1.post11/pyopenjtalk/dictionary
  echo "$DICT_SHA  app/src/main/assets/dict/pyopenjtalk-plus-0.4.1.post11/sys.dic" \
    | sha256sum -c -
fi
# 0.6.26 までの辞書が残っていると、APKに両方入ってしまう
rm -rf app/src/main/assets/dict/open_jtalk_dic_utf_8-1.11

# 英単語の読みを推測するモデル: VOICEVOX公式の kanalizer（MIT、v5）
# Hugging Face から取れないときは、同じモデルが入っている公式の
# PyPI パッケージから取り出す
KANA=app/src/main/assets/yomi/c2k.safetensors
KANA_SHA=b0a86e9c0b0df54c33d8ed7e78540df1f874f5eabaedc168b53b4b1ec5890513
kana_ok() { echo "$KANA_SHA  $1" | sha256sum -c - >/dev/null 2>&1; }
if kana_ok "$KANA"; then
  echo "skip (hash ok): $KANA"
else
  echo "fetch: kanalizer c2k.safetensors"
  curl -fL --retry 3 -o downloads/c2k.safetensors \
    "https://huggingface.co/VOICEVOX/kanalizer-model/resolve/v5/model/c2k.safetensors" || true
  if ! kana_ok downloads/c2k.safetensors; then
    echo "Hugging Face から取れないため、PyPI の kanalizer 0.1.1 から取り出します"
    fetch "https://files.pythonhosted.org/packages/a9/82/5c93ae789fa44f3615ee465e36ce39ea4c3973d597a93dfa4c8ba4ff6edf/kanalizer-0.1.1-cp39-abi3-manylinux_2_28_x86_64.whl" \
      downloads/kanalizer-0.1.1.whl \
      bb86f3fa2cfe4034fa68f3035e3235bb6ee314e1957aac9c0426d651e473709a
    unzip -oq downloads/kanalizer-0.1.1.whl kanalizer/_rust.abi3.so -d downloads/kanalizer
    # ライブラリの中に brotli で圧縮されて入っている（806634バイト目から）
    if command -v node >/dev/null; then
      node -e '
        const fs = require("fs"), zlib = require("zlib");
        const so = fs.readFileSync("downloads/kanalizer/kanalizer/_rust.abi3.so");
        const d = zlib.createBrotliDecompress(), out = [];
        d.on("data", c => out.push(c));
        // 後ろに続くライブラリの中身は、モデルの終わりで無視される
        const save = () => fs.writeFileSync("downloads/c2k.safetensors", Buffer.concat(out));
        d.on("end", save); d.on("error", save);
        d.end(so.subarray(806634));'
    else
      python3 -c '
import brotli
so = open("downloads/kanalizer/kanalizer/_rust.abi3.so", "rb").read()[806634:]
d, out = brotli.Decompressor(), []
# 後ろに続くライブラリの中身まで渡すと失敗するので、1バイトずつ進める
for i in range(len(so)):
    if d.is_finished(): break
    out.append(d.process(so[i:i + 1]))
open("downloads/c2k.safetensors", "wb").write(b"".join(out))' || true
    fi
    if ! kana_ok downloads/c2k.safetensors; then
      echo "kanalizer のモデルを取れませんでした: $KANA" >&2
      exit 1
    fi
  fi
  cp downloads/c2k.safetensors "$KANA"
fi

echo "done. 次は ./build-manual.sh"
