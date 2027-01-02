package jp.boibokun.tts;

import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;

import java.util.*;

/** TTSエンジン（小説アプリなどからの読み上げ）の実動テスト。 */
public class TtsTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }

    /** 受け取った音が、渡した文の全部を順に1回ずつ並べたものか。 */
    static String heard(byte[] pcm) {
        StringBuilder out = new StringBuilder();
        int id = -1, next = 0;
        for (int at = 0; at < pcm.length; at += VoicevoxEngine.FRAME_BYTES) {
            int i = (pcm[at] & 255) | (pcm[at + 1] & 255) << 8;
            int f = (pcm[at + 2] & 255) | (pcm[at + 3] & 255) << 8;
            if (i != id) { id = i; next = 0; }
            if (f != next++) return "順番が違う: 文" + i + " フレーム" + f;
            String s = VoicevoxEngine.SENTENCES.get(i);
            if (next == s.length() * VoicevoxEngine.PER_CHAR) out.append(s);
        }
        return out.toString();
    }

    /** 音の間に入った無音の長さ（バイト数）を、入った順に並べる。 */
    static List<Integer> silences(Player p) {
        byte[] pcm = p.received.toByteArray();
        List<Integer> out = new ArrayList<>();
        int at = 0;
        while (at < pcm.length) {
            if (at + 4 < pcm.length && pcm[at + 4] == 1) {
                at += VoicevoxEngine.FRAME_BYTES;
                continue;
            }
            int from = at;
            // 次の音の印（5バイト目の1）まで2バイトずつ進む
            while (at < pcm.length && !(at + 4 < pcm.length && pcm[at + 4] == 1)) at += 2;
            out.add(at - from);
        }
        return out;
    }

    static final BoiboTtsService SERVICE = new BoiboTtsService();

    static Player speak(String text) {
        Player p = new Player();
        SERVICE.onSynthesizeText(new SynthesisRequest(text, 100, 100), p);
        return p;
    }

    static String log() {
        return SERVICE.getSharedPreferences("diag", 0)
                .getString(BoiboTtsService.TTS_LOG_KEY, "");
    }

    public static void main(String[] args) throws Exception {
        pace();
        String text = "彼女が振り返ると、そこには見知らぬ男が立っていた。「誰だ」と彼は言った。"
                + "返事はない。";

        // 1フレーム3ms。丸ごとなら最初の文（25字・350フレーム）だけで約1.1秒かかる
        VoicevoxEngine.cost = 3;
        speak("はい。").await(); // 端末の速さを測らせる
        Player p = speak(text);
        p.await();
        check(heard(p.received.toByteArray()).equals(text), "全文を順に1回ずつ読む");
        check(p.firstSoundMs < 400, "最初の文を作り終える前に鳴る: " + (int) p.firstSoundMs + "ms");
        check(p.gaps.isEmpty() && p.doneCalled && !p.error, "途中で途切れない: " + p.gaps);
        check(log().split("\n")[0].contains("読み始めまで") && log().contains("・3文")
                && !log().contains("彼女"), "診断に時間だけを残す: " + log().split("\n")[0]);

        // アプリが1文ずつ先に頼んでくる場合も、文の間が空かない
        VoicevoxEngine.REQUESTS.clear();
        List<Player> queue = new ArrayList<>();
        for (String s : new String[]{"一つ目の文なのだ。", "二つ目の文なのだ。", "三つ目の文なのだ。"}) {
            queue.add(speak(s));
        }
        for (Player q : queue) q.await();
        check(heard(queue.get(2).received.toByteArray()).equals("三つ目の文なのだ。")
                && queue.get(1).firstSoundMs < 500, "1文ずつの依頼も続けて読む");
        check(log().split("\n").length == 5, "診断は直近5回だけ残す");

        // 速度と高さの指定は、そのまま渡る
        VoicevoxEngine.REQUESTS.clear();
        Player rate = new Player();
        SERVICE.onSynthesizeText(new SynthesisRequest("速い。", 230, 80), rate);
        rate.await();
        check(VoicevoxEngine.REQUESTS.equals(List.of("速い。|230|80")), "速度と高さを渡す");

        // 止めたら、作りかけの1区切りで終わり、次の依頼をすぐ読む。前の文は混ざらない
        VoicevoxEngine.cost = 2;
        StringBuilder novel = new StringBuilder();
        for (int i = 0; i < 40; i++) novel.append("長い小説の").append(i).append("番目の文なのだ。");
        for (int delay : new int[]{0, 30, 150, 700, 1500}) {
            Player old = new Player();
            Thread t = new Thread(() -> SERVICE.onSynthesizeText(
                    new SynthesisRequest(novel.toString(), 100, 100), old));
            t.start();
            Thread.sleep(delay);
            long at = System.nanoTime();
            old.stop();
            SERVICE.onStop();
            t.join();
            double back = (System.nanoTime() - at) / 1e6;
            Player next = speak("止めたあとの文なのだ。");
            next.await();
            check(back < 200 && heard(next.received.toByteArray()).equals("止めたあとの文なのだ。")
                            && next.firstSoundMs < 900,
                    "停止(" + delay + "ms後)→次をすぐ読む: 戻り" + (int) back
                            + "ms 次の音" + (int) next.firstSoundMs + "ms");
        }

        // 止めたときの作りかけを、途切れと数えない
        check(!log().replace("途切れ0", "").contains("途切れ"), "停止は途切れに数えない: " + log());

        // アプリ側が先に音を受け取らなくなっても戻る
        Player closed = new Player();
        closed.stop();
        SERVICE.onSynthesizeText(new SynthesisRequest(text, 100, 100), closed);
        check(closed.received.size() == 0 && closed.doneCalled, "始まる前に止められたら何も渡さない");

        // 途中の文の合成に失敗したら、そこまで読んでエラーを返す
        VoicevoxEngine.failOn = "失敗する文。";
        Player bad = speak("最初の文。失敗する文。後の文。");
        bad.await();
        check(heard(bad.received.toByteArray()).equals("最初の文。") && bad.error
                && !bad.doneCalled, "合成の失敗をアプリに伝える");
        check(heard(speak("そのあとの文。").received.toByteArray()).equals("そのあとの文。"),
                "失敗の次の依頼は読む");

        // 記号だけの文は無音で終わる
        Player none = speak("……。\n――");
        none.await();
        check(none.received.size() == 0 && none.doneCalled, "記号だけなら音なしで終わる");

        // 音声ファイルへの書き出し（受け取りを待たせない）は、再生の速さに縛られない
        VoicevoxEngine.cost = 0.2;
        int[] bytes = {0};
        long t0 = System.nanoTime();
        SERVICE.onSynthesizeText(new SynthesisRequest(novel.toString(), 100, 100),
                new SynthesisCallback() {
                    public int getMaxBufferSize() { return 8192; }
                    public int start(int r, int f, int c) { return TextToSpeech.SUCCESS; }
                    public int audioAvailable(byte[] b, int o, int l) { bytes[0] += l; return 0; }
                    public int done() { return 0; }
                    public void error() { }
                });
        double fileMs = (System.nanoTime() - t0) / 1e6;
        check(bytes[0] / 48 > 60000 && fileMs < 10000,
                "ファイルへの書き出しは再生より速い: 音声" + bytes[0] / 48000 + "秒を" + (int) fileMs + "ms");

        // 再生が追いつくまで先を作りすぎない（止めたときの無駄と発熱を抑える）
        VoicevoxEngine.SIZES.clear();
        Player ahead = new Player();
        Thread t = new Thread(() -> SERVICE.onSynthesizeText(
                new SynthesisRequest(novel.toString(), 100, 100), ahead));
        t.start();
        Thread.sleep(1500);
        int made = VoicevoxEngine.SIZES.stream().mapToInt(i -> i).sum();
        ahead.stop();
        SERVICE.onStop();
        t.join();
        check(made * SpeechPace.FRAME_MS < 12000, "先に作るのは数秒分まで: "
                + (int) (made * SpeechPace.FRAME_MS / 1000) + "秒分");

        // 短い文のすぐ後に長い文が来ても、長い文の途中では途切れない
        VoicevoxEngine.cost = 7;
        for (int i = 0; i < 4; i++) speak("速さを測る文なのだ。").await();
        for (String head : new String[]{"はい。", "なるほどね。", "そうだったのか。"}) {
            Player d = speak(head + "彼女がゆっくりと振り返ると、そこには見知らぬ背の高い男が"
                    + "一人で静かに立っていたのである。");
            d.await();
            check(log().split("\n")[0].contains("途切れ0 "),
                    "「" + head + "」の後の長い文が途切れない: " + log().split("\n")[0]);
        }

        // 声の調整: 抑揚などは読書アプリの依頼にも効き、間は標準より長い分だけ足す
        VoicevoxEngine.cost = 1;
        VoicevoxEngine.TUNINGS.clear();
        check(silences(speak("最初の文。次の文？")).equals(List.of()), "標準では無音を足さない");
        VoicePrefs.tuning = VoiceTuning.STANDARD.with(VoiceTuning.Item.INTONATION, 130)
                .with(VoiceTuning.Item.GAP, 53).with(VoiceTuning.Item.LEAD, 31);
        Thread.sleep(VoiceTuning.LEAD_AFTER_MS + 100);
        Player tuned = speak("最初の文。次の文？");
        tuned.await();
        check(silences(tuned).equals(List.of(14400, 24000, 24000)),
                "読み始めの間と、文ごとの間: " + silences(tuned));
        check(VoicevoxEngine.TUNINGS.subList(2, 4).equals(List.of(
                        VoicePrefs.tuning.summary(), VoicePrefs.tuning.summary()))
                && VoicevoxEngine.TUNINGS.get(0).isEmpty(), "調整を合成に渡す");
        check(silences(speak("続けて読む文。")).equals(List.of(24000)),
                "続けて読むときは、読み始めの間を入れない");
        VoicePrefs.tuning = VoiceTuning.STANDARD;

        SERVICE.onDestroy();
        System.out.println("ALL PASS (tts)");
    }

    /** 長さの決め方を、仮の時計でいろいろな速さの端末について確かめる。 */
    static void pace() {
        Random r = new Random(1);
        double worstStart = 0;
        int mid = 0, runs = 0;
        // 1フレームを10.67ms未満で作れる端末なら、速さに2割のむらがあっても途切れない
        for (double cost : new double[]{0.5, 1.3, 3, 5, 6.5, 7.5}) {
            SpeechPace pace = new SpeechPace(cost);
            for (int i = 0; i < 400; i++) {
                int total = 20 + r.nextInt(1400), made = 0;
                double now = 0, end = 0, start = -1;
                while (made < total) {
                    int n = pace.next(total - made, Math.max(0, end - now), made == 0);
                    check2(n > 0 && n <= total - made, "長さの範囲 " + n);
                    double ms = (n + SpeechPace.EXTRA) * cost * (0.9 + 0.3 * r.nextDouble());
                    now += ms;
                    pace.record(n, ms);
                    if (start < 0) start = end = now;
                    else if (now > end) { mid++; end = now; }
                    end += n * SpeechPace.FRAME_MS;
                    made += n;
                }
                double whole = (total + SpeechPace.EXTRA) * cost * 1.2;
                check2(start <= whole, "丸ごとより遅い " + start + " > " + whole);
                if (cost == 5) worstStart = Math.max(worstStart, start);
                runs++;
            }
        }
        check(mid == 0, "速さの違う端末" + runs + "通りで、文の途中で途切れない: " + mid);
        check(worstStart < 600, "1フレーム5msの端末では0.6秒以内に最初の音: " + (int) worstStart + "ms");

        // 短い文のすぐ後の長い文（会話と地の文など）でも、文の途中では途切れない。
        // 前の文の音が足りなければ、文の前が空く
        mid = 0;
        runs = 0;
        for (double cost : new double[]{3, 5, 6.5, 7.5, 9}) {
            for (int i = 0; i < 200; i++) {
                SpeechPace pace = new SpeechPace(cost);
                double now = 0, end = 0;
                for (int j = 0; j < 12; j++) {
                    int total = j % 2 == 0 ? 25 + r.nextInt(60) : 300 + r.nextInt(700);
                    for (int made = 0; made < total; ) {
                        int n = pace.next(total - made, Math.max(0, end - now), made == 0);
                        double ms = (n + SpeechPace.EXTRA) * cost * (0.9 + 0.3 * r.nextDouble());
                        now += ms;
                        pace.record(n, ms);
                        if (now > end) {
                            if (made > 0 && now - end > 50) mid++;
                            end = now;
                        }
                        end += n * SpeechPace.FRAME_MS;
                        made += n;
                    }
                    runs++;
                }
            }
        }
        check(mid <= runs / 1000, "短い文の後の長い文も、途中で途切れない: " + mid + "/" + runs);

        // 作るのが再生より遅い端末では、言葉の途中で切れないよう長めに作ってから鳴らす
        SpeechPace slow = new SpeechPace(14);
        check(slow.next(300, 0, true) > 150, "遅い端末では長く作ってから鳴らす: " + slow.next(300, 0, true));
        // 途切れたら次から余裕を増やし、続けて途切れなければ元の早さに戻す
        SpeechPace uneven = new SpeechPace(5);
        int quick = uneven.next(700, 0, true);
        uneven.gap(300);
        int careful = uneven.next(700, 0, true);
        for (int i = 0; i < 200; i++) uneven.record(100, 128 * 5);
        check(careful > quick + 10 && uneven.next(700, 0, true) < quick + 4, "途切れたあとは余裕を増やし、やがて戻す: "
                + quick + "→" + careful + "→" + uneven.next(700, 0, true));
        // CPUが休んでいた直後の遅さを、続きの見込みに使いすぎない
        SpeechPace cold = new SpeechPace(5);
        int n = cold.next(700, 0, true);
        cold.record(n, (n + SpeechPace.EXTRA) * 8);
        check(cold.next(700, n * SpeechPace.FRAME_MS, false) < n + 10, "最初の1区切りが遅くても、続きは間に合う長さ");
        // 1回だけの大きな遅れのあと、元に戻る
        SpeechPace spike = new SpeechPace(3);
        spike.record(50, 5000);
        for (int i = 0; i < 8; i++) spike.record(50, 78 * 3);
        check(spike.cost() < 3.5, "一度の遅れを引きずらない: " + spike.cost());
        check(new SpeechPace(0).cost() == SpeechPace.DEFAULT_COST
                && new SpeechPace(Double.NaN).cost() == SpeechPace.DEFAULT_COST, "初回は標準の見込み");
    }

    static void check2(boolean ok, String name) { if (!ok) check(false, name); }
}
