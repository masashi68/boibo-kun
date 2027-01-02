#!/usr/bin/env python3
"""再発防止テスト。

SelectionReadService の純粋関数を実コードから抽出して JVM で実行し、
TextPlayer は Android スタブと一緒に実コードをコンパイルして
試聴切り替え・フォーカス失敗を実際に動かす。さらに
SelectionReadService 本体を Android スタブ＋仮想時計
（tests/service/）で動かし、キュー・ウォッチドッグ・LINE判定の
実経路を通すシナリオテストを実行する。TTSエンジン（tests/tts/）は、
Androidが音を受け取って鳴らす動きの代わりを置いて実コードを動かす。
声の調整（tests/tuning/）は、合成へ渡す値・間・保存を調べる。
読み方の辞書（tests/yomi/）は、本物の表で文の直し方を、COREの代わりを
置いて登録した言葉の効き方を調べる。
声を混ぜる機能（tests/mix/）は、混ぜてよい相手の決まりと、準備から
読み上げまでを、合成の代用品とつないで調べる。
LINEの顔文字と絵文字（tests/line/）は、外すものと、外してはいけない
普通のかっこや式を調べる。
アプリの更新（tests/update/）は、GitHubの返事の読み方、新しい版の決め方、
通信の行き先と失敗の扱いを、GitHubの代わりを置いて調べる（つながない）。
LINEの未読を読む順番（tests/service/ の LineUnreadTest と LineOrderTest）は、
トークの開き方と送り方を変えて、上から1回ずつ読むかを調べる。
LINEのリンクのカードとリプライ（LineCardTest と LineReplyTextTest）は、部品の
届き方を変えて、カードと元の文を読まず、ふつうの発言が抜けないかを調べる。
画面（tests/ui/）は、状態の言葉、声の検索、コピーする診断の文のほか、画面の登録漏れと
版の番号の食い違い、顔の絵と出典の食い違いを調べる。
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
            "museIdleLength", "museShortReady",
            "museHeadingReady", "isMuseButtonLabel", "isMuseLatinEnd",
            "isMuseLineBreak",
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
        check(cleanForReading("詳しくは https://example.com/a?b=1を見てほしいのだ。").contains("を見てほしいのだ。"), "url keeps following text");
        check(!cleanForReading("詳しくは https://example.com/a?b=1を見てほしいのだ。").contains("example"), "url itself removed");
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

        // アイドル時（何も再生しておらずキュー空）は「、」でもすぐ読む
        check(museIdleLength("これは長い返信の最初の部分で、次を", 0)
                == "これは長い返信の最初の部分で、".length(),
              "idle comma starts immediately");
        check(museIdleLength("短い、次を説明しているところ", 0) == 0,
              "idle comma under 8 chars waits");
        check(museIdleLength("区切りのない長い返信の文章なのだ", 299) == 0,
              "idle no-comma waits before 0.3s quiet");
        check(museIdleLength("区切りのない長い返信の文章なのだ", 300)
                == "区切りのない長い返信の文章なのだ".length(),
              "idle no-comma reads after 0.3s quiet");
        check(museIdleLength("文末のある返信なのだ。続きは", 5000) == 0,
              "idle sentence end defers to sentence rule");

        // v0.6.16: 短い返事は語尾で判定しない（口調を選ばない）
        String[] shortReplies = {"了解", "うん", "いいと思う", "ええで",
            "終わったぞ", "承知しましたわ", "わかったにゃ",
            "承知したでござる", "Sure, done", "できたよ〜"};
        for (String r : shortReplies) {
            check(museShortReady(r, 800, true, true),
                  "short reply ready after quiet: " + r);
            check(!museShortReady(r, 799, true, true),
                  "short reply waits 0.8s quiet: " + r);
            check(!museShortReady(r, 5000, true, false),
                  "short non-reply not read: " + r);
        }
        String[] shortUi = {"考え中", "検索しています", "検索中…",
            "Thinking", "Thinking...", "コピー", "再試行", "Copy", "Retry"};
        for (String r : shortUi) {
            check(!museShortReady(r, 5000, true, true),
                  "short ui/status not read: " + r);
        }
        // v0.6.20: 返事の枠の中の見出しは読み、経過表示・ボタン名は読まない
        for (String r : new String[]{"注文", "配送", "セキュリティ通知", "対応中", "Orders"}) {
            check(museHeadingReady(r), "heading ready: " + r);
        }
        for (String r : shortUi) {
            check(!museHeadingReady(r), "ui/status not heading: " + r);
        }
        // 英文の文末「英字＋. ＋空白」。「...」は文末にしない
        String en = "This is the first sentence. And this continues";
        check(museConfirmLength(en, 0, 0)
                == "This is the first sentence.".length(),
              "latin sentence end confirms first sentence");
        check(museIdleLength(en, 5000) == 0,
              "idle latin end defers to sentence rule");
        check(!isMuseLatinEnd("Wait... next", 6),
              "ellipsis is not latin sentence end");
        check(museConfirmLength("Wait... next part continues here", 0, 0) == 0,
              "ellipsis does not confirm");

        // v0.6.17: 空白に変換された改行だけを区切りとして扱う
        check(museConfirmLength("- 先読み合成を入れた - 読点で読み始める", 0, 0) == 12,
              "line break before dash");
        check(museConfirmLength("1. 設定を開いてみる 2. 読み上げを選ぶ", 0, 0) == 12,
              "line break before number");
        for (String n : new String[]{"ここでは Claude Code の設定を説明して",
                "待ち時間はだいたい 3 分くらいなので", "今回の版は v0.6.15 を入れて"}) {
            check(museConfirmLength(n, 0, 0) == 0, "space is not line break: " + n);
        }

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
"android/os/Build.java": """
package android.os;
public class Build { public static class VERSION { public static final int SDK_INT = 35; } }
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
import java.util.*;
public class AudioTrack {
    public static final int MODE_STREAM = 1;
    public static final List<String> SPOKEN =
            Collections.synchronizedList(new ArrayList<>());
    // 鳴らした順の記録。文はそのまま、無音は「無音 バイト数」
    public static final List<String> EVENTS =
            Collections.synchronizedList(new ArrayList<>());
    public static int getMinBufferSize(int r, int c, int e) { return 4096; }
    public static class Builder {
        public Builder setAudioAttributes(AudioAttributes a) { return this; }
        public Builder setAudioFormat(AudioFormat f) { return this; }
        int bytes;
        public Builder setBufferSizeInBytes(int b) { bytes = b; return this; }
        public Builder setTransferMode(int m) { return this; }
        public AudioTrack build() {
            AudioTrack t = new AudioTrack();
            t.capacity = bytes / 2;
            t.threshold = t.capacity;
            return t;
        }
    }
    // 実機と同じく、書いた量が開始しきい値（既定はバッファ容量）に
    // 達するまで再生位置は進まない。
    public static final int WRITE_NON_BLOCKING = 1;
    public static volatile boolean thresholdSupported = true;
    private int capacity, threshold;
    private long written;
    private boolean started;
    public int getBufferSizeInFrames() { return capacity; }
    public int setStartThresholdInFrames(int n) {
        if (thresholdSupported) threshold = n;
        return threshold;
    }
    private void wrote(int bytes) {
        written += bytes / 2;
        if (written >= threshold) started = true;
    }
    public void play() {}
    public int write(byte[] b, int off, int len) {
        String s = jp.boibokun.tts.VoicevoxEngine.sentenceForPcmLength(len);
        if (s != null) SPOKEN.add(s);
        EVENTS.add(s != null ? s : "無音 " + len);
        wrote(len);
        return len;
    }
    public int write(byte[] b, int off, int len, int mode) {
        wrote(len);
        return len;
    }
    public int getPlaybackHeadPosition() { return started ? (int) written : 0; }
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
class VoiceCatalog { static class Entry { int styleId = 3; } }
class VoicePrefs {
    static int speedPercent(Context c) { return 100; }
    static volatile VoiceTuning tuning = VoiceTuning.STANDARD;
    static VoiceTuning tuning(Context c) { return tuning; }
    static VoiceCatalog.Entry selectedEntry(Context c) {
        return new VoiceCatalog.Entry();
    }
}
class YomiDict {
    static volatile int revision = 0;
    static int revision() { return revision; }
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
""",
"jp/boibokun/tts/VoicevoxEngine.java": """
package jp.boibokun.tts;
import android.content.Context;
import java.util.*;
public class VoicevoxEngine {
    static final int SAMPLE_RATE = 24000;
    static volatile long synthSleepMs = 0;
    // 合成を開始した順（優先順位の確認用）と、PCM長→文の対応
    static final List<String> SYNTH_ORDER =
            Collections.synchronizedList(new ArrayList<>());
    private static final List<String> REGISTRY =
            Collections.synchronizedList(new ArrayList<>());
    // 1回だけ失敗させる文（先読み失敗→作り直しの確認用）
    static final Set<String> FAIL_ONCE =
            Collections.synchronizedSet(new HashSet<>());
    static VoicevoxEngine get(Context c) { return new VoicevoxEngine(); }
    byte[] synthesizePcm(String t, int r, int p, VoiceTuning v) throws Exception {
        SYNTH_ORDER.add(t);
        if (synthSleepMs > 0) Thread.sleep(synthSleepMs);
        if (FAIL_ONCE.remove(t)) throw new Exception("synth failed once");
        int idx;
        // 標準でない調整で作った音は、文の頭に調整の値を付けて見分ける
        String made = v.isStandard() ? t : "[" + v.summary() + "]" + t;
        synchronized (REGISTRY) { idx = REGISTRY.size(); REGISTRY.add(made); }
        return new byte[10000 + idx * 2];
    }
    byte[] synthesizePcmForEntry(String t, int r, int p,
            VoiceTuning v, VoiceCatalog.Entry e) throws Exception {
        return synthesizePcm(t, r, p, v);
    }
    public static String sentenceForPcmLength(int len) {
        int idx = (len - 10000) / 2;
        synchronized (REGISTRY) {
            return idx >= 0 && idx < REGISTRY.size() ? REGISTRY.get(idx) : null;
        }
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

        // 先読み: 今の再生の全文が先に合成され、次項目の最初の文は
        // その後で合成される。次startでは合成待ちがほぼ0msになる。
        VoicevoxEngine.synthSleepMs = 200;
        VoicevoxEngine.SYNTH_ORDER.clear();
        android.media.AudioTrack.SPOKEN.clear();
        String[] cur = {"今の文その一なのだ。", "今の文その二なのだ。",
                "今の文その三なのだ。", "今の文その四なのだ。",
                "今の文その五なのだ。"};
        CountDownLatch latch4 = new CountDownLatch(1);
        TextPlayer p3 = new TextPlayer(ctx, e -> latch4.countDown());
        p3.start(String.join("", cur));
        Thread.sleep(50);
        p3.prefetch("次の項目の最初の文なのだ。次の項目の二文目なのだ。");
        check(latch4.await(15, TimeUnit.SECONDS), "prefetch current done");
        java.util.List<String> order =
                new java.util.ArrayList<>(VoicevoxEngine.SYNTH_ORDER);
        check(order.size() >= 6
                        && order.subList(0, 5).equals(java.util.Arrays.asList(cur))
                        && order.get(5).equals("次の項目の最初の文なのだ。"),
                "prefetch current sentences synthesized first: " + order);
        // 実機では最後の文の再生中に先読みが終わる。スタブは再生が
        // 即終わるので、その分だけ待ってから次を開始する。
        Thread.sleep(300);
        AtomicLong nextSynthMs = new AtomicLong(-1);
        CountDownLatch latch5 = new CountDownLatch(1);
        p3.start("次の項目の最初の文なのだ。次の項目の二文目なのだ。", null,
                new TextPlayer.Listener() {
                    public void onPlaybackStarted(long synthMs) {
                        nextSynthMs.set(synthMs);
                    }
                    public void onDone(Exception e) { latch5.countDown(); }
                });
        check(latch5.await(15, TimeUnit.SECONDS), "prefetch next done");
        check(nextSynthMs.get() >= 0 && nextSynthMs.get() < 100,
                "prefetch next starts with ~0ms synth wait: "
                        + nextSynthMs.get());
        check(android.media.AudioTrack.SPOKEN.contains("次の項目の最初の文なのだ。")
                        && android.media.AudioTrack.SPOKEN.contains("次の項目の二文目なのだ。"),
                "prefetch next spoken in full");

        // v0.6.18: 1秒に満たない短い音声も鳴り、打ち切り（10秒）を待たない
        VoicevoxEngine.synthSleepMs = 0;
        for (boolean threshold : new boolean[]{true, false}) {
            android.media.AudioTrack.thresholdSupported = threshold;
            CountDownLatch shortDone = new CountDownLatch(1);
            AtomicReference<Exception> shortErr = new AtomicReference<>();
            long t0 = System.currentTimeMillis();
            new TextPlayer(ctx, e -> { shortErr.set(e); shortDone.countDown(); })
                    .start("はい");
            check(shortDone.await(15, TimeUnit.SECONDS) && shortErr.get() == null
                            && System.currentTimeMillis() - t0 < 3000,
                    "short audio plays without stall (threshold=" + threshold
                            + "): " + (System.currentTimeMillis() - t0) + "ms");
        }
        android.media.AudioTrack.thresholdSupported = true;

        // v0.6.18: 長い文は読点でも分けて、読み始めを早くする
        check(TextPlayer.playUnits("診断の先頭を見て、短い返事と長めの返事をもらって、画像を送る。")
                        .equals(java.util.Arrays.asList("診断の先頭を見て、",
                                "短い返事と長めの返事をもらって、", "画像を送る。")),
                "units split long sentence at commas");
        check(TextPlayer.playUnits("はい、それで大丈夫なのだ。").size() == 1,
                "units keep short sentence");
        String units = "はい、ええと、これは短い区切りが多い長めの文章なのだ、うん。次の文なのだ。";
        check(String.join("", TextPlayer.playUnits(units)).equals(units),
                "units keep full text");

        // 先読みした文と違う文を始めたら、先読みは捨てて正しく読む
        VoicevoxEngine.synthSleepMs = 100;
        android.media.AudioTrack.SPOKEN.clear();
        CountDownLatch latch6 = new CountDownLatch(1);
        TextPlayer p4 = new TextPlayer(ctx, e -> latch6.countDown());
        p4.start("今の文なのだ。");
        p4.prefetch("先読みした文なのだ。");
        check(latch6.await(15, TimeUnit.SECONDS), "prefetch-diff current done");
        Thread.sleep(250);
        CountDownLatch latch7 = new CountDownLatch(1);
        AtomicReference<Exception> err7 = new AtomicReference<>();
        p4.start("違う文なのだ。", null,
                e -> { err7.set(e); latch7.countDown(); });
        check(latch7.await(15, TimeUnit.SECONDS), "prefetch-diff next done");
        check(err7.get() == null
                        && android.media.AudioTrack.SPOKEN.contains("違う文なのだ。")
                        && !android.media.AudioTrack.SPOKEN.contains("先読みした文なのだ。"),
                "prefetch-diff reads actual sentence: "
                        + android.media.AudioTrack.SPOKEN);

        // 先読みが失敗していたら、その文だけ作り直して読む
        android.media.AudioTrack.SPOKEN.clear();
        VoicevoxEngine.FAIL_ONCE.add("失敗する先読みの文なのだ。");
        CountDownLatch latch8 = new CountDownLatch(1);
        TextPlayer p5 = new TextPlayer(ctx, e -> latch8.countDown());
        p5.start("今の文その二なのだ。");
        p5.prefetch("失敗する先読みの文なのだ。");
        check(latch8.await(15, TimeUnit.SECONDS), "prefetch-fail current done");
        Thread.sleep(250);
        CountDownLatch latch9 = new CountDownLatch(1);
        AtomicReference<Exception> err9 = new AtomicReference<>();
        p5.start("失敗する先読みの文なのだ。", null,
                e -> { err9.set(e); latch9.countDown(); });
        check(latch9.await(15, TimeUnit.SECONDS), "prefetch-fail next done");
        check(err9.get() == null
                        && android.media.AudioTrack.SPOKEN.contains("失敗する先読みの文なのだ。"),
                "prefetch-fail rebuilt and read");

        // 先読みした後で声の調整を変えたら、古い音を使わず作り直す
        android.media.AudioTrack.SPOKEN.clear();
        CountDownLatch latch10 = new CountDownLatch(1);
        TextPlayer p7 = new TextPlayer(ctx, e -> latch10.countDown());
        p7.start("今の文その三なのだ。");
        p7.prefetch("調整の前に先読みした文なのだ。");
        check(latch10.await(15, TimeUnit.SECONDS), "tuning-change current done");
        Thread.sleep(250);
        VoicePrefs.tuning = VoiceTuning.STANDARD.with(VoiceTuning.Item.INTONATION, 150);
        CountDownLatch latch11 = new CountDownLatch(1);
        p7.start("調整の前に先読みした文なのだ。", null, e -> latch11.countDown());
        check(latch11.await(15, TimeUnit.SECONDS)
                        && android.media.AudioTrack.SPOKEN.contains(
                                "[抑揚 150%]調整の前に先読みした文なのだ。")
                        && !android.media.AudioTrack.SPOKEN.contains(
                                "調整の前に先読みした文なのだ。"),
                "tuning-change uses the new tuning: "
                        + android.media.AudioTrack.SPOKEN);
        // 調整を変えていなければ、先読みした音をそのまま使う
        VoicevoxEngine.SYNTH_ORDER.clear();
        p7.prefetch("調整の後に先読みした文なのだ。");
        Thread.sleep(250);
        CountDownLatch latch12 = new CountDownLatch(1);
        p7.start("調整の後に先読みした文なのだ。", null, e -> latch12.countDown());
        check(latch12.await(15, TimeUnit.SECONDS)
                        && VoicevoxEngine.SYNTH_ORDER.size() == 1,
                "tuning-same reuses prefetch: " + VoicevoxEngine.SYNTH_ORDER);
        // 先読みした後で読みを登録したら、古い読みの音を使わず作り直す
        VoicevoxEngine.SYNTH_ORDER.clear();
        p7.prefetch("登録の前に先読みした文なのだ。");
        Thread.sleep(250);
        YomiDict.revision++;
        CountDownLatch latchY = new CountDownLatch(1);
        p7.start("登録の前に先読みした文なのだ。", null, e -> latchY.countDown());
        check(latchY.await(15, TimeUnit.SECONDS)
                        && VoicevoxEngine.SYNTH_ORDER.size() == 2,
                "dictionary change drops prefetch: " + VoicevoxEngine.SYNTH_ORDER);
        // 読んでいる途中で変えても、その読み上げの中では声を変えない
        VoicePrefs.tuning = VoiceTuning.STANDARD;
        android.media.AudioTrack.SPOKEN.clear();
        CountDownLatch latch13 = new CountDownLatch(1);
        p7.start("途中で変える文その一。途中で変える文その二。途中で変える文その三。",
                null, e -> latch13.countDown());
        Thread.sleep(50);
        VoicePrefs.tuning = VoiceTuning.STANDARD.withUpspeak(false);
        check(latch13.await(15, TimeUnit.SECONDS)
                        && android.media.AudioTrack.SPOKEN.equals(java.util.Arrays.asList(
                                "途中で変える文その一。", "途中で変える文その二。",
                                "途中で変える文その三。")),
                "tuning is fixed during one reading: "
                        + android.media.AudioTrack.SPOKEN);

        // 間: 標準では、読点で分けた所だけに前と同じ長さの間が入る
        VoicevoxEngine.synthSleepMs = 0;
        String[] parts = {"診断の先頭を見て、", "短い返事と長めの返事をもらって、",
                "画像を送る。", "次の文なのだ。"};
        String whole = String.join("", parts);
        VoicePrefs.tuning = VoiceTuning.STANDARD;
        check(events(ctx, null, whole).equals(java.util.Arrays.asList(
                        parts[0], "無音 7200", parts[1], "無音 7200",
                        parts[2], parts[3])),
                "silence standard: " + android.media.AudioTrack.EVENTS);
        // 長くすると、文の後・読点・読み始めに入る。続けて読むときは
        // 読み始めの間を入れない
        VoicePrefs.tuning = VoiceTuning.STANDARD
                .with(VoiceTuning.Item.GAP, 103).with(VoiceTuning.Item.PAUSE, 200)
                .with(VoiceTuning.Item.LEAD, 51).withUpspeak(false);
        String tag = "[" + VoicePrefs.tuning.summary() + "]";
        java.util.List<String> spoken = java.util.Arrays.asList(
                tag + parts[0], "無音 14400", tag + parts[1], "無音 14400",
                tag + parts[2], "無音 48000", tag + parts[3], "無音 48000");
        java.util.List<String> first = new java.util.ArrayList<>(spoken);
        first.add(0, "無音 24000");
        TextPlayer p8 = new TextPlayer(ctx, e -> {});
        check(events(ctx, p8, whole).equals(first),
                "silence tuned: " + android.media.AudioTrack.EVENTS);
        check(events(ctx, p8, whole).equals(spoken),
                "silence tuned, reading on: " + android.media.AudioTrack.EVENTS);
        // 書きかけの返事を読点まで読んだ所（次の項目へ続く）には、文と文の間は
        // 入れず、「、」の間を長くした分だけ足す
        check(events(ctx, p8, "これは長い返信の最初の部分で、").equals(
                        java.util.Arrays.asList(
                                tag + "これは長い返信の最初の部分で、", "無音 7200")),
                "no sentence gap when the reply continues: "
                        + android.media.AudioTrack.EVENTS);
        VoicePrefs.tuning = VoiceTuning.STANDARD;

        // shutdown後の先読みで例外にならない
        TextPlayer p6 = new TextPlayer(ctx, e -> {});
        p6.shutdown();
        p6.prefetch("終了後の先読みなのだ。");
        check(true, "prefetch after shutdown does not throw");
        VoicevoxEngine.synthSleepMs = 0;
        System.out.println("ALL PASS (player)");
    }

    /** 1回読んで、鳴らした文と無音を順に返す。 */
    static java.util.List<String> events(Context ctx, TextPlayer player, String text)
            throws Exception {
        android.media.AudioTrack.EVENTS.clear();
        CountDownLatch done = new CountDownLatch(1);
        (player != null ? player : new TextPlayer(ctx, e -> {}))
                .start(text, null, e -> done.countDown());
        check(done.await(15, TimeUnit.SECONDS), "events done");
        return new java.util.ArrayList<>(android.media.AudioTrack.EVENTS);
    }
}
""",
}

# ---- 画面: 登録漏れ・版の番号（どちらのビルド方法でも同じ版になること） ----
def read(rel):
    return open(os.path.join(ROOT, rel), encoding="utf-8").read()

JAVA_DIR = "app/src/main/java/jp/boibokun/tts"
manifest = read("app/src/main/AndroidManifest.xml")
for path in sorted(glob.glob(os.path.join(ROOT, JAVA_DIR, "*Activity.java"))):
    name = os.path.basename(path)[:-5]
    if "abstract class" in open(path, encoding="utf-8").read():
        continue
    assert f'android:name=".{name}"' in manifest, f"not in manifest: {name}"
gradle = read("app/build.gradle")
version = (re.search(r"versionCode (\d+)", gradle).group(1),
           re.search(r"versionName '([^']+)'", gradle).group(1))
manual = re.search(r"--version-code (\d+) --version-name (\S+)",
                   read("build-manual.sh")).groups()
assert version == manual, f"version differs: build.gradle {version} / build-manual.sh {manual}"
assert f"### {version[1]} (versionCode {version[0]})" in read("README.md"), \
    f"README has no entry for {version}"
print("PASS screens registered, version", version)

# ---- アプリの更新: 権限・ファイルの窓口・読み上げとの切り離し ----
permissions = re.findall(r'<uses-permission android:name="android\.permission\.(\w+)"', manifest)
assert sorted(permissions) == ["INTERNET", "POST_NOTIFICATIONS", "REQUEST_INSTALL_PACKAGES"], \
    f"permissions changed (確認なしに更新する UPDATE_PACKAGES_WITHOUT_USER_ACTION は使わない): {permissions}"
provider = re.search(r"<provider(.*?)/>", manifest, re.S).group(1)
assert 'android:name=".UpdateFileProvider"' in provider and 'android:exported="false"' in provider \
    and 'android:authorities="jp.boibokun.tts.update"' in provider \
    and 'android:grantUriPermissions="true"' in provider, f"provider: {provider}"
for name in ["SelectionReadService", "BoiboTtsService", "TextPlayer", "VoicevoxEngine"]:
    assert not re.search(r"\bUpdate\w*\b|\bGitHub\b", read(f"{JAVA_DIR}/{name}.java")), \
        f"reading must not wait for updates: {name}"
print("PASS update: permissions", permissions)

# ---- 顔の絵: 使うキャラ・入っている絵・出典の記載がそろっていること ----
faces = dict(re.findall(r'case "([^"]+)": return R\.drawable\.(face_\w+);',
                        read(JAVA_DIR + "/FaceIcon.java")))
files = {os.path.basename(p): os.path.getsize(p) for p in
         glob.glob(os.path.join(ROOT, "app/src/main/res/drawable*/face_*"))}
assert faces and {f + ".webp" for f in faces.values()} == set(files), \
    f"face files differ: {sorted(faces.values())} / {sorted(files)}"
names = set(re.findall(r'L, "([^"]+)",', read(JAVA_DIR + "/VoiceCatalog.java")))
notice = [" ".join(l.split()) for l in read("app/src/main/assets/faces/NOTICE.txt").split("\n")]
for character, face in faces.items():
    assert character in names, f"face of unknown character: {character}"
    assert any(f"{l} ".startswith(f"{character} {face}.webp ") for l in notice), \
        f"face without source in NOTICE: {character} {face}"
assert sum(files.values()) < 150_000, f"faces too large: {sum(files.values())}"
def light(c):
    v = [int(c[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    v = [x / 12.92 if x <= 0.04045 else ((x + 0.055) / 1.055) ** 2.4 for x in v]
    return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2] + 0.05
initial = read(JAVA_DIR + "/FaceInitial.java")
tones = re.search(r"enum Tone \{(.*?)\}", initial, re.S).group(1).replace(",", " ").split()
colors = re.search(r'name="face_colors">(.*?)</array>',
                   read("app/src/main/res/values/colors.xml"), re.S).group(1)
colors = re.findall(r"<item>(#[0-9A-F]{6})</item> <!-- (\w+) ", colors)
assert [tone for _, tone in colors] == tones, f"face colors differ from tones: {colors} / {tones}"
night = re.search(r'name="card">(#\w+)', read("app/src/main/res/values-night/colors.xml")).group(1)
letter = "#" + re.search(r"DARK_LETTER = 0xFF(\w{6})", read(JAVA_DIR + "/FaceIcon.java")).group(1)
for c, tone in colors:
    assert max(1.05 / light(c), light(c) / light(letter)) >= 4.5 \
        and light(c) / light(night) >= 3, f"face color hard to see: {tone} {c}"
toned = re.findall(r'case "([^"]+)":', initial)
assert sorted(toned) == sorted(names - set(faces)), \
    f"initials without color, or color without use: {set(toned) ^ (names - set(faces))}"
pages = read(JAVA_DIR + "/OfficialPage.java")
page_of, note_of = pages.split("static String noteOf(")
paged = re.findall(r'case "([^"]+)":', page_of)
assert sorted(paged) == sorted(names), f"official page missing or unused: {set(paged) ^ names}"
noted = re.findall(r'case "([^"]+)":', note_of)
# 公式の絵ではない絵（NOTICE の「公式の絵ではないもの」より後ろに書く）にも、説明を付ける
_, fan = "\n".join(notice).split("公式の絵ではないもの")
fan = {c for c, face in faces.items() if f"{c} {face}.webp" in fan}
assert sorted(noted) == sorted((names - set(faces)) | fan), \
    f"reason for no official picture missing or unused: {set(noted) ^ ((names - set(faces)) | fan)}"
print("PASS face icons:", len(faces), "images with source (fan art", len(fan), "),", len(names) - len(faces), "initials")

# ---- 読みの表: 書き間違い・重なり・カタカナ以外の混入 ----
def table(name, most):
    seen = {}
    for n, line in enumerate(read("app/src/main/assets/yomi/" + name).split("\n"), 1):
        if not line or line.startswith("#"):
            continue
        row = line.split("\t")
        assert 2 <= len(row) <= most and row[-1], f"{name}:{n} 列の数: {line}"
        assert row[0] not in seen, f"{name}:{n} 重なり: {row[0]}"
        seen[row[0]] = row[1:]
    return seen

words = table("english.tsv", 2)
for word, (kana,) in words.items():
    assert re.fullmatch(r"[a-z][a-z' -]*|[A-Z]{2,3}", word), f"英単語の書き方: {word}"
    assert kana == "-" or re.fullmatch(r"[ァ-ヴー]+", kana), f"読み: {word} {kana}"
fixes = table("fixes.tsv", 4)
for old, (new, *_) in fixes.items():
    assert new and new != old, f"直していない: {old}"
print("PASS reading tables:", len(words), "words,", len(fixes), "fixes")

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
    for name in ["VoiceTuning.java", "VoiceMix.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name), os.path.dirname(tp))
    sources = []
    for root, _, files in os.walk(pd):
        for f in files:
            if f.endswith(".java"):
                sources.append(os.path.relpath(os.path.join(root, f), pd))
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=pd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.PlayerTest"], cwd=pd, check=True)

    # ---- LINEの文から顔文字と絵文字を外す ----
    ld = os.path.join(d, "line")
    shutil.copytree(os.path.join(ROOT, "tests", "line"), ld)
    shutil.copy(os.path.join(ROOT, JAVA_DIR, "LineSpeech.java"),
                os.path.join(ld, "jp/boibokun/tts", "LineSpeech.java"))
    subprocess.run([JAVAC, "-encoding", "UTF-8", "jp/boibokun/tts/LineSpeech.java",
                    "jp/boibokun/tts/LineSpeechTest.java"], cwd=ld, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.LineSpeechTest"], cwd=ld, check=True)

    # ---- SelectionReadService 本体の実動テスト（スタブ＋仮想時計） ----
    sd = os.path.join(d, "service")
    shutil.copytree(os.path.join(ROOT, "tests", "service"), sd)
    for name in ["SelectionReadService.java", "TextPlayer.java",
                 "VoiceTuning.java", "VoiceMix.java",
                 "LineSpeech.java", "LineReply.java", "LineOrder.java",
                 "LineCard.java", "LineReplyText.java"]:
        shutil.copy(os.path.join(
            ROOT, "app/src/main/java/jp/boibokun/tts", name),
            os.path.join(sd, "jp/boibokun/tts", name))
    sources = []
    for root, _, files in os.walk(sd):
        for f in files:
            if f.endswith(".java"):
                sources.append(os.path.relpath(os.path.join(root, f), sd))
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=sd, check=True)
    for test in ["LineOrderTest", "LineReplyTextTest", "LineCardTest", "LineUnreadTest",
                 "ServiceTest"]:
        subprocess.run([JAVA, "jp.boibokun.tts." + test], cwd=sd, check=True)

    # ---- TTSエンジン（小説アプリなどからの読み上げ）の実動テスト ----
    td = os.path.join(d, "tts")
    shutil.copytree(os.path.join(ROOT, "tests", "tts"), td)
    for name in ["BoiboTtsService.java", "SpeechStream.java", "SpeechPace.java",
                 "VoiceTuning.java", "VoiceMix.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name),
                    os.path.join(td, "jp/boibokun/tts", name))
    sources = [os.path.relpath(p, td) for p in
               glob.glob(os.path.join(td, "**", "*.java"), recursive=True)]
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=td, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.TtsTest"], cwd=td, check=True)

    # ---- 声の調整（合成へ渡す値・間・保存） ----
    vd = os.path.join(d, "tuning")
    shutil.copytree(os.path.join(ROOT, "tests", "tuning"), vd)
    for name in ["VoiceTuning.java", "VoiceMix.java", "AudioQueryTuner.java",
                 "VoicePrefs.java", "VoiceCatalog.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name),
                    os.path.join(vd, "jp/boibokun/tts", name))
    sources = [os.path.relpath(p, vd) for p in
               glob.glob(os.path.join(vd, "**", "*.java"), recursive=True)]
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=vd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.TuningTest"], cwd=vd, check=True)

    # ---- 読み方の辞書（文の直し・登録した言葉・英単語の推測） ----
    yd = os.path.join(d, "yomi")
    shutil.copytree(os.path.join(ROOT, "tests", "yomi"), yd)
    for name in ["Yomi.java", "WordFinder.java", "YomiKana.java", "UserWords.java",
                 "YomiReading.java", "YomiDict.java", "Kanalizer.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name),
                    os.path.join(yd, "jp/boibokun/tts", name))
    sources = [os.path.relpath(p, yd) for p in
               glob.glob(os.path.join(yd, "**", "*.java"), recursive=True)]
    subprocess.run([JAVAC, "-nowarn", "-encoding", "UTF-8"] + sources, cwd=yd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.YomiTest",
                    os.path.join(ROOT, "app/src/main/assets")], cwd=yd, check=True)

    # ---- 声を混ぜる（決まり・計算・準備から読み上げまで） ----
    xd = os.path.join(d, "mix")
    shutil.copytree(os.path.join(ROOT, "tests", "mix"), xd)
    for name in ["Fft.java", "MixBands.java", "MixFilter.java", "MixEnvelope.java",
                 "MixProfile.java", "MixRules.java", "MixPrefs.java", "MixMaker.java", "VoiceMix.java",
                 "PhonemeFrames.java", "VoicevoxEngine.java", "SpeechPace.java",
                 "VoiceTuning.java", "AudioQueryTuner.java", "VoicePrefs.java",
                 "VoiceCatalog.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name),
                    os.path.join(xd, "jp/boibokun/tts", name))
    sources = [os.path.relpath(p, xd) for p in
               glob.glob(os.path.join(xd, "**", "*.java"), recursive=True)]
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=xd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.MixTest"], cwd=xd, check=True)

    # ---- アプリの更新（GitHubの返事・版の比べ方・言葉・通信） ----
    gd = os.path.join(d, "update")
    shutil.copytree(os.path.join(ROOT, "tests", "update"), gd)
    for name in ["Release.java", "GitHub.java", "UpdateProblem.java", "UpdateState.java",
                 "HomeState.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name),
                    os.path.join(gd, "jp/boibokun/tts", name))
    sources = [os.path.relpath(p, gd) for p in
               glob.glob(os.path.join(gd, "**", "*.java"), recursive=True)]
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=gd, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.UpdateTest", "latest-v0.5.6.json"], cwd=gd, check=True)

    # ---- 画面の言葉とキャラ検索 ----
    ud = os.path.join(d, "ui")
    shutil.copytree(os.path.join(ROOT, "tests", "ui"), ud)
    for name in ["HomeState.java", "VoiceSearch.java", "FaceInitial.java", "OfficialPage.java",
                 "VoiceCatalog.java", "DiagText.java"]:
        shutil.copy(os.path.join(ROOT, JAVA_DIR, name),
                    os.path.join(ud, "jp/boibokun/tts", name))
    sources = [os.path.relpath(p, ud) for p in
               glob.glob(os.path.join(ud, "**", "*.java"), recursive=True)]
    subprocess.run([JAVAC, "-encoding", "UTF-8"] + sources, cwd=ud, check=True)
    subprocess.run([JAVA, "jp.boibokun.tts.UiTest"], cwd=ud, check=True)
print("ALL TESTS PASS")
