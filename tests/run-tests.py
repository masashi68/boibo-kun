#!/usr/bin/env python3
"""レビュー再発防止テスト (項目1・2・5)。

SelectionReadService の純粋関数 (cleanForReading / cardUiReason /
splitForQueue と補助関数) を実コードから抽出して JVM で実行する。
項目5 (TextPlayer の世代分離) は構造チェック。
使い方: python3 tests/run-tests.py
"""
import re, subprocess, sys, tempfile, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = open(os.path.join(ROOT, "app/src/main/java/jp/boibokun/tts/SelectionReadService.java")).read()
PLAYER = open(os.path.join(ROOT, "app/src/main/java/jp/boibokun/tts/TextPlayer.java")).read()

def extract(name):
    m = re.search(r"\n    (?:private|static|private static|public)[^\n]*\b" + name + r"\s*\(", SRC)
    assert m, f"method not found: {name}"
    start = SRC.index("{", m.start())
    depth = 0
    for i in range(start, len(SRC)):
        if SRC[i] == "{": depth += 1
        elif SRC[i] == "}":
            depth -= 1
            if depth == 0:
                sig = SRC[m.start():start].strip()
                sig = re.sub(r"^(private|public|protected)\s+", "", sig)
                if "static" not in sig: sig = "static " + sig
                return sig + " " + SRC[start:i+1]
    raise AssertionError(name)

methods = [extract(n) for n in
           ["hasSentenceParticle", "isJapaneseChar", "hasJapaneseSentence", "markerUsedInSentence",
            "isPreviewSuffix", "findPreviewCut", "isPreviewOnlyBlock",
            "cleanForReading", "cardUiReason", "splitForQueue"]]
# splitForQueue が使う定数
consts = "\n".join(re.findall(r"static final int AUTO_\w+ = [0-9_]+;", SRC))

harness = """
import java.util.*;
public class T {
%s
%s
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }
    public static void main(String[] a) {
        // 項目2: github.com を含む普通の文が途中で切られない
        String ex = "原因が分かったのだ。github.comの設定が古かったので、"
                + "トークンを作り直す必要があるのだ。手順は三つあるのだ。";
        check(cleanForReading(ex).contains("手順は三つあるのだ"), "item2 clean keeps tail");
        check(cardUiReason(ex) == null, "item2 cardUiReason null");
        check(cardUiReason("github.comの設定を見てほしいのだ") == null,
              "item2 no-period sentence not excluded");
        // リンクプレビューだけのブロックは除外される
        check(cardUiReason("New Release v0.5.0 読み上げボイボ君 github.com") != null,
              "preview-only excluded");
        // 項目1: 4000字超は分割され、全文が残る
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 500; i++) sb.append("これはテストの文なのだ。");
        List<String> chunks = splitForQueue(sb.toString());
        int total = 0; for (String c : chunks) total += c.length();
        check(chunks.size() > 1, "item1 split into chunks");
        check(total >= sb.length() - chunks.size(), "item1 no text lost");
        System.out.println("ALL PASS");
    }
}
""" % (consts, "\n".join(methods))

# 項目5: 世代分離の構造チェック
assert re.search(r"generation|世代", PLAYER), "item5: generation guard missing"
print("PASS item5 generation guard present")

with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "T.java"), "w").write(harness)
    subprocess.run(["javac", "-encoding", "UTF-8", "T.java"], cwd=d, check=True)
    subprocess.run(["java", "T"], cwd=d, check=True)
