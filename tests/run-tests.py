#!/usr/bin/env python3
"""再発防止テスト。

SelectionReadService の純粋関数を実コードから抽出して JVM で実行し、
TextPlayer は Android スタブと一緒に実コードをコンパイルして
試聴切り替え・フォーカス失敗を実際に動かす。さらに
SelectionReadService 本体を Android スタブ＋仮想時計
（tests/service/）で動かし、キュー・ウォッチドッグ・LINE判定の
実経路を通すシナリオテストを実行する。
使い方: python3 tests/run-tests.py
"""
import re, subprocess, sys, tempfile, os, shutil, glob
JAVAC = shutil.which("javac")
JAVA = shutil.which("java")
if not JAVAC:
    for cand in [os.environ.get("JAVA_HOME", "")] + sorted(
            glob.glob(os.path.expanduser("~/tools/jdk-*")), reverse=True):
        if cand and os.path.exists(os.path.join(cand, "bin/javac")):
            JAVAC = os.path.join(cand, "bin/javac")
            JAVA = os.path.join(cand, "bin/java")
            break
assert JAVAC, "javac not found (JAVA_HOME or ~/tools/jdk-*)"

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
           ["hasSentenceParticle", "isJapaneseChar", "hasJapaneseSentence",
            "markerUsedInSentence", "isPreviewSuffix", "findPreviewCut",
            "isPreviewOnlyBlock", "cleanForReading", "cardUiReason",
            "splitForQueue", "compareOrder", "shouldRequeueFocus",
            "focusRetryDelayMs", "lineSeenKey", "isLineRepeatOccurrence",
            "isLineShortHold", "isLineShortJudgeRead", "museConfirmLength",
            "commonPrefixLen", "fuzzyPrefixLen", "lineUiReason",
            "quoteStripCandidate"]]
consts = "\n".join(re.findall(r"static final int AUTO_\w+ = [0-9_]+;", SRC))

harness = r"""
import java.util.*;
public class T {
%s
%s
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }
    // キュー項目: {batch, orderTop, chain, chainIndex, first, seq, 現在top}
    static int cmp(long[] a, long[] b) {
        return compareOrder(a[0], (int) a[1], a[2], (int) a[3], a[4], a[5],
                            b[0], (int) b[1], b[2], (int) b[3], b[4], b[5]);
    }
    public static void main(String[] a) {
        // 項目2: github.com を含む普通の文が途中で切られない
        String ex = "原因が分かったのだ。github.comの設定が古かったので、"
                + "トークンを作り直す必要があるのだ。手順は三つあるのだ。";
        check(cleanForReading(ex).contains("手順は三つあるのだ"), "item2 clean keeps tail");
        check(cardUiReason(ex) == null, "item2 cardUiReason null");
        check(cardUiReason("github.comの設定を見てほしいのだ") == null,
              "item2 no-period sentence not excluded");
        check(cardUiReason("New Release v0.5.0 読み上げボイボ君 github.com") != null,
              "preview-only excluded");
        // 項目1: 4000字超は分割され、全文が残る
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 500; i++) sb.append("これはテストの文なのだ。");
        List<String> chunks = splitForQueue(sb.toString());
        int total = 0; for (String c : chunks) total += c.length();
        check(chunks.size() > 1, "item1 split into chunks");
        check(total >= sb.length() - chunks.size(), "item1 no text lost");

        // A: 自動スクロールで続きの現在topが小さくなっても順番が崩れない
        // チェーン1 (orderTop=1000) の断片0..3、現在topは 1000,700,400,100
        List<long[]> q = new ArrayList<>(Arrays.asList(
            new long[]{1, 1000, 1, 3, 100, 3, 100},
            new long[]{1, 1000, 1, 1, 100, 1, 700},
            new long[]{1, 1500, 2, 0, 200, 4, 1500},
            new long[]{1, 1000, 1, 0, 100, 0, 1000},
            new long[]{1, 500, 3, 0, 50, 5, 500},
            new long[]{1, 1000, 1, 2, 100, 2, 400}));
        q.sort(T::cmp);
        StringBuilder order = new StringBuilder();
        for (long[] it : q) order.append(it[2]).append('.').append(it[3]).append(' ');
        check(order.toString().equals("3.0 1.0 1.1 1.2 1.3 2.0 "),
              "A chain order survives autoscroll: " + order);

        // B: 返信の目印が無ければ普通の文を削らない（再レビューの3例）
        String[][] cases = {
            {"おはようございます。今日もよろしくお願いします",
             "おはようございます。今日は15時に駅前でお願いします"},
            {"明日は何時に集合ですか", "明日は何時に集合でもいいよ"},
            {"ありがとうございます", "ありがとうございます、明日の件は中止になりました"}};
        for (String[] c : cases) {
            check(quoteStripCandidate(c[1], c[0], false) == null,
                  "B no-marker keeps full text: " + c[1]);
        }
        // 目印があれば引用として剥がせる
        String[] stripped = quoteStripCandidate(cases[2][1], cases[2][0], true);
        check(stripped != null && stripped[1].contains("中止"),
              "B with-marker strips quote");

        // C: 同じ短文でも文脈が違えば別キー、長文は文脈で変わらない
        check(!lineSeenKey("了解です", "前の発言A")
                .equals(lineSeenKey("了解です", "前の発言B")),
              "C short text key depends on context");
        String longText = "これは三十文字を超える長いメッセージなので文脈では変わらないのだ";
        check(lineSeenKey(longText, "A").equals(lineSeenKey(longText, "B")),
              "C long text key ignores context");
        check(isLineRepeatOccurrence(true, false, 60000, 0.8f, 0, true, false, 1000, 1000),
              "C repeat at bottom after absence");
        check(!isLineRepeatOccurrence(true, false, 60000, 0.8f, -1, true, false, 1000, 1000),
              "C upward scroll is not repeat");
        check(isLineRepeatOccurrence(true, true, 60000, 0.8f, 0, true, false, 1000, 1000),
              "C context-seen repeat while watching continuously");
        check(!isLineRepeatOccurrence(true, true, 60000, 0.8f, 0, false, false, 1000, 2000),
              "C context-seen after scan gap (other app) is not repeat");
        check(!isLineRepeatOccurrence(true, true, 60000, 0.8f, 0, true, true, 1000, 1000),
              "C context-seen after up-scroll return is not repeat");
        check(!isLineRepeatOccurrence(true, false, 1000, 0.8f, 0, true, false, 1000, 1000),
              "C still-visible is not repeat");
        check(!isLineRepeatOccurrence(true, true, 60000, 0.8f, 0, true, false, 1000, 2000),
              "C context-seen staged return is not repeat");
        check(!isLineRepeatOccurrence(true, false, 60000, 0.8f, 0, false, false, 1000, 2000),
              "C plain-seen staged return is not repeat");

        // 復帰直後の短文保留と2秒後の判断
        check(isLineShortHold(true, false, true, 3000, 2000, 1000),
              "hold plain-seen context-unseen within 2s");
        check(!isLineShortHold(true, false, false, 3000, 2000, 1000),
              "hold no-prev not held");
        check(!isLineShortHold(true, true, true, 3000, 2000, 1000),
              "hold context-seen not held");
        check(isLineShortJudgeRead(true, false, true, 4000, 2000, 1000),
              "judge read after 2s with prev visible");
        check(!isLineShortJudgeRead(true, true, true, 4000, 2000, 1000),
              "judge context-seen not read");
        check(!isLineShortJudgeRead(true, false, false, 4000, 2000, 1000),
              "judge no-prev not read");

        // Muse文末待ち: 文末まで先に読み、残りは待つ
        check(museConfirmLength("設定ファイルの読み込み方法を説明するのだ。まず場", 0, 0)
                == "設定ファイルの読み込み方法を説明するのだ。".length(),
              "muse confirm up to sentence end");
        check(museConfirmLength("設定ファイルの読み込み方法", 0, 0) == 0,
              "muse mid-sentence waits");
        check(museConfirmLength("設定ファイルの読み込み方法", 800, 0)
                == "設定ファイルの読み込み方法".length(),
              "muse quiet 0.8s reads remainder");
        check(museConfirmLength("設定ファイルの読み込み方法は、まず場所を", 0, 2000)
                == "設定ファイルの読み込み方法は、".length(),
              "muse comma cut after 2s");
        check(museConfirmLength("設定ファイルの読み込み方法はまず場所を", 0, 5000) == 0,
              "muse no comma waits for growth stop");

        // E: フォーカス失敗の再キュー判定（実経路はサービス実動テスト）
        check(shouldRequeueFocus(true, true), "E requeue decision");
        check(focusRetryDelayMs(1) == 5000 && focusRetryDelayMs(2) == 10000
                && focusRetryDelayMs(10) == 30000, "E retry backoff capped");
        check(!shouldRequeueFocus(false, true), "E non-focus error not requeued");
        System.out.println("ALL PASS (logic)");
    }
}
""" % (consts, "\n".join(methods))

# ---- TextPlayer 実動テスト（Androidスタブで実コードを実行） ----
STUBS = {
"android/content/Context.java": """
package android.content;
public class Context {
    public static final String AUDIO_SERVICE = "audio";
    public Context getApplicationContext() { return this; }
    public Object getSystemService(String name) {
        return new android.media.AudioManager();
    }
}
""",
"android/os/Looper.java": """
package android.os;
public class Looper { public static Looper getMainLooper() { return new Looper(); } }
""",
"android/os/Handler.java": """
package android.os;
public class Handler { public Handler(Looper l) {} }
""",
"android/util/Log.java": """
package android.util;
public class Log {
    public static int e(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable e) { return 0; }
    public static int i(String t, String m) { return 0; }
}
""",
"android/media/AudioAttributes.java": """
package android.media;
public class AudioAttributes {
    public static final int USAGE_MEDIA = 1;
    public static final int CONTENT_TYPE_SPEECH = 2;
    public static class Builder {
        public Builder setUsage(int u) { return this; }
        public Builder setContentType(int c) { return this; }
        public AudioAttributes build() { return new AudioAttributes(); }
    }
}
""",
"android/media/AudioFormat.java": """
package android.media;
public class AudioFormat {
    public static final int CHANNEL_OUT_MONO = 4;
    public static final int ENCODING_PCM_16BIT = 2;
    public static class Builder {
        public Builder setEncoding(int e) { return this; }
        public Builder setSampleRate(int r) { return this; }
        public Builder setChannelMask(int m) { return this; }
        public AudioFormat build() { return new AudioFormat(); }
    }
}
""",
"android/media/AudioManager.java": """
package android.media;
public class AudioManager {
    public static final int AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK = 3;
    public static final int AUDIOFOCUS_REQUEST_GRANTED = 1;
    public static final int AUDIOFOCUS_REQUEST_FAILED = 0;
    public static final int AUDIOFOCUS_LOSS = -1;
    public static final int AUDIOFOCUS_LOSS_TRANSIENT = -2;
    public static final int AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK = -3;
    public static final int AUDIOFOCUS_GAIN = 1;
    public interface OnAudioFocusChangeListener {
        void onAudioFocusChange(int focusChange);
    }
    public static volatile int requestResult = AUDIOFOCUS_REQUEST_GRANTED;
    public int requestAudioFocus(AudioFocusRequest r) { return requestResult; }
    public int abandonAudioFocusRequest(AudioFocusRequest r) { return 1; }
}
""",
"android/media/AudioFocusRequest.java": """
package android.media;
public class AudioFocusRequest {
    public static class Builder {
        public Builder(int gain) {}
        public Builder setAudioAttributes(AudioAttributes a) { return this; }
        public Builder setWillPauseWhenDucked(boolean b) { return this; }
        public Builder setOnAudioFocusChangeListener(
                AudioManager.OnAudioFocusChangeListener l,
                android.os.Handler h) { return this; }
        public AudioFocusRequest build() { return new AudioFocusRequest(); }
    }
}
""",
"android/media/AudioTrack.java": """
package android.media;
public class AudioTrack {
    public static final int MODE_STREAM = 1;
    public static int getMinBufferSize(int r, int c, int e) { return 4096; }
    public static class Builder {
        public Builder setAudioAttributes(AudioAttributes a) { return this; }
        public Builder setAudioFormat(AudioFormat f) { return this; }
        public Builder setBufferSizeInBytes(int b) { return this; }
        public Builder setTransferMode(int m) { return this; }
        public AudioTrack build() { return new AudioTrack(); }
    }
    public void play() {}
    public int write(byte[] b, int off, int len) { return len; }
    public int getPlaybackHeadPosition() { return Integer.MAX_VALUE; }
    public void setVolume(float v) {}
    public void pause() {}
    public void flush() {}
    public void release() {}
}
""",
"jp/boibokun/tts/Stubs.java": """
package jp.boibokun.tts;
import android.content.Context;
import java.util.*;
class VoiceCatalog { static class Entry {} }
class VoicePrefs {
    static int speedPercent(Context c) { return 100; }
}
class BoiboTtsService {
    static List<String> splitSentences(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.split("(?<=。)")) {
            if (!s.trim().isEmpty()) out.add(s);
        }
        return out;
    }
}
class VoicevoxEngine {
    static final int SAMPLE_RATE = 24000;
    static volatile long synthSleepMs = 0;
    static VoicevoxEngine get(Context c) { return new VoicevoxEngine(); }
    byte[] synthesizePcm(String t, int r, int p) throws Exception {
        if (synthSleepMs > 0) Thread.sleep(synthSleepMs);
        return new byte[4800];
    }
    byte[] synthesizePcmForEntry(String t, int r, int p,
            VoiceCatalog.Entry e) throws Exception {
        return synthesizePcm(t, r, p);
    }
}
""",
"jp/boibokun/tts/PlayerTest.java": """
package jp.boibokun.tts;
import android.content.Context;
import android.media.AudioManager;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
public class PlayerTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }
    public static void main(String[] args) throws Exception {
        Context ctx = new Context();
        // E: フォーカスが取れなければ FocusUnavailableException で終わる
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        CountDownLatch latch1 = new CountDownLatch(1);
        AtomicReference<Exception> err1 = new AtomicReference<>();
        TextPlayer p1 = new TextPlayer(ctx, e -> { err1.set(e); latch1.countDown(); });
        p1.start("通話中のテストなのだ。");
        check(latch1.await(10, TimeUnit.SECONDS), "E focus-fail callback arrives");
        check(err1.get() instanceof TextPlayer.FocusUnavailableException,
              "E focus-fail error type");
        check(!p1.isPlaying(), "E not playing after focus failure");

        // 試聴切り替え: 再生中に次を始めると、旧onDoneは来ず新onDoneだけ来る
        AudioManager.requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        VoicevoxEngine.synthSleepMs = 300;
        AtomicInteger doneCount = new AtomicInteger();
        CountDownLatch latch2 = new CountDownLatch(1);
        AtomicReference<Exception> err2 = new AtomicReference<>();
        TextPlayer p2 = new TextPlayer(ctx, e -> {
            doneCount.incrementAndGet(); err2.set(e); latch2.countDown();
        });
        p2.start("最初の声の試聴なのだ。");
        Thread.sleep(50);
        p2.start("次の声の試聴なのだ。");
        check(latch2.await(15, TimeUnit.SECONDS), "preview switch callback arrives");
        Thread.sleep(700);
        check(doneCount.get() == 1, "preview switch: only latest onDone, got "
              + doneCount.get());
        check(err2.get() == null, "preview switch: latest succeeds");
        check(!p2.isPlaying(), "preview switch: not playing at end");

        // 2回目の試聴でも終了コールバックが来る（ボタンが戻る）
        VoicevoxEngine.synthSleepMs = 0;
        CountDownLatch latch3 = new CountDownLatch(1);
        p2.start("もう一度の試聴なのだ。", null, e -> latch3.countDown());
        check(latch3.await(10, TimeUnit.SECONDS), "preview second run callback");
        System.out.println("ALL PASS (player)");
    }
}
""",
}

with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "T.java"), "w").write(harness)
    subprocess.run([JAVAC, "-encoding", "UTF-8", "T.java"], cwd=d, check=True)
    subprocess.run([JAVA, "T"], cwd=d, check=True)

    pd = os.path.join(d, "player")
    for rel, content in STUBS.items():
        path = os.path.join(pd, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        open(path, "w").write(content)
    tp = os.path.join(pd, "jp/boibokun/tts/TextPlayer.java")
    open(tp, "w").write(PLAYER)
    sources = []
    for root, _, files in os.walk(pd):
        for f in files:
            if f.endswith(".java"):
                sources.append(os.path.relpath(os.path.join(root, f), pd))
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=pd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.PlayerTest"], cwd=pd, check=True)

    # ---- SelectionReadService 本体の実動テスト（スタブ＋仮想時計） ----
    sd = os.path.join(d, "service")
    shutil.copytree(os.path.join(ROOT, "tests", "service"), sd)
    for name in ["SelectionReadService.java", "TextPlayer.java"]:
        shutil.copy(os.path.join(
            ROOT, "app/src/main/java/jp/boibokun/tts", name),
            os.path.join(sd, "jp/boibokun/tts", name))
    sources = []
    for root, _, files in os.walk(sd):
        for f in files:
            if f.endswith(".java"):
                sources.append(os.path.relpath(os.path.join(root, f), sd))
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=sd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.ServiceTest"], cwd=sd, check=True)
print("ALL TESTS PASS")
