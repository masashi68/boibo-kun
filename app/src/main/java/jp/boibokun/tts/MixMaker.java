package jp.boibokun.tts;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import jp.hiroshiba.voicevoxcore.AudioQuery;

/**
 * 声を混ぜる準備。例文を2つの声で1回ずつ作り、音色の差を記録する。
 * 組み合わせごとに初めの1回だけ、裏で行う。読み上げ中は休み、終わるまでの
 * 読み上げはいつもの声のまま続ける。
 */
final class MixMaker {
    private static final String TAG = "BoiboKun";
    /** 読み上げが止まってから、これだけ待って準備を進める。 */
    private static final long IDLE_MS = 1500;

    /** めずらしい音も含めて、VOICEVOX の音がひととおり出てくる文。 */
    static final String[] SAMPLES = {
            "青い海の上を、白い船がゆっくり進んでいく。",
            "昨日の夜は、急に寒くなって、手袋を探した。",
            "お母さんは、台所で温かいスープを作っている。",
            "駅前の本屋で、珍しい図鑑を見つけました。",
            "牛乳とぎょうざを買って、自転車で病院へ向かう。",
            "料理の前に、包丁とまな板をきれいに洗おう。",
            "ファンの皆さん、フォークとナイフを使ってください。",
            "パーティーの予定は、ちょうど金曜日の午後です。",
            "ヴァイオリンの音が、百メートル先まで響いてくる。",
            "ピョンピョン跳ねるウサギを、みんなで追いかけた。",
            "デュエットの曲に、クォーツ時計の音を重ねる。",
            "つつじの花が咲く頃、妙な夢を見た。",
            "グァムの写真を、全部アルバムに入れた。",
    };

    /** 準備の様子。画面の表示に使う。 */
    static final class State {
        final int baseId;
        final int partnerId;
        /** 0から100。 */
        final int progress;
        /** うまくいかなかったときの理由。進んでいる間は null。 */
        final String error;

        private State(int baseId, int partnerId, int progress, String error) {
            this.baseId = baseId;
            this.partnerId = partnerId;
            this.progress = progress;
            this.error = error;
        }

        boolean isFor(VoiceCatalog.Entry base, VoiceCatalog.Entry partner) {
            return base.styleId == baseId && partner.styleId == partnerId;
        }
    }

    /** 準備中でも、失敗した後でもなければ null。 */
    private static volatile State state;
    private static volatile Runnable listener;
    private static Thread worker;

    private MixMaker() {}

    static State state() {
        return state;
    }

    /** 様子が変わるたびに、画面のスレッドで呼ぶ。1画面だけ。 */
    static void listen(Runnable r) {
        listener = r;
    }

    private static void report(State s) {
        state = s;
        new Handler(Looper.getMainLooper()).post(() -> {
            Runnable r = listener;
            if (r != null) r.run();
        });
    }

    /**
     * いまの設定で準備が要るなら始める。設定を変えたときと、画面を開いた
     * ときに呼ぶ。別の組の準備中なら、そちらをやめて始め直す。
     */
    static synchronized void ensure(Context context) {
        Context app = context.getApplicationContext();
        VoiceCatalog.Entry base = VoicePrefs.selectedEntry(app);
        VoiceCatalog.Entry partner = MixPrefs.partner(app);
        boolean wanted = MixPrefs.isOn(app) && partner != null
                && !MixPrefs.isReady(app, base, partner)
                && VoicePrefs.isDownloaded(app, base)
                && VoicePrefs.isDownloaded(app, partner);
        State now = state;
        boolean running = worker != null && worker.isAlive() && now != null
                && now.error == null;
        if (wanted && running && now.isFor(base, partner)) return;
        if (worker != null) worker.interrupt();
        worker = null;
        if (!wanted) {
            if (now != null) report(null);
            return;
        }
        report(new State(base.styleId, partner.styleId, 0, null));
        worker = new Thread(() -> make(app, base, partner), "boibokun-mix");
        worker.start();
    }

    private static void make(Context app, VoiceCatalog.Entry base,
            VoiceCatalog.Entry partner) {
        Thread me = Thread.currentThread();
        try {
            VoicevoxEngine engine = VoicevoxEngine.get(app);
            MixProfile profile = learn(engine, base, partner, SAMPLES, () -> {
                do {
                    // 1区切りごとに必ず手を離し、待っている読み上げを先に通す
                    Thread.sleep(5);
                } while (VoicevoxEngine.idleMs() < IDLE_MS);
            }, percent -> {
                if (!me.isInterrupted()) {
                    report(new State(base.styleId, partner.styleId, percent, null));
                }
            });
            MixPrefs.save(app, base, partner, profile);
            finish(me, null);
            // 次の読み始めが声の読み込みを待たないよう、元の声に戻しておく
            engine.ensureEntryLoaded(base);
        } catch (InterruptedException e) {
            Log.i(TAG, "mix preparation cancelled");
        } catch (Exception e) {
            Log.e(TAG, "mix preparation failed", e);
            finish(me, new State(base.styleId, partner.styleId, 0, String.valueOf(e)));
        }
    }

    /** 途中で別の準備に替わっていたら、そちらの表示を消さない。 */
    private static synchronized void finish(Thread me, State s) {
        if (worker == me) {
            worker = null;
            report(s);
        }
    }

    interface Progress {
        void at(int percent);
    }

    /** 例文を2つの声で作り、音色の差をまとめる。 */
    static MixProfile learn(VoicevoxEngine engine, VoiceCatalog.Entry base,
            VoiceCatalog.Entry partner, String[] samples,
            VoicevoxEngine.Pause pause, Progress progress) throws Exception {
        List<AudioQuery> queries = new ArrayList<>();
        List<byte[]> sounds = new ArrayList<>();
        int total = samples.length * 2;
        // 声のファイルの入れ替えが1回で済むよう、1人分をまとめて作る
        for (String text : samples) {
            pause.await();
            AudioQuery query = engine.mixSampleQuery(text, base);
            queries.add(query);
            sounds.add(engine.mixSample(query, base, pause));
            progress.at(100 * sounds.size() / total);
        }
        MixProfile.Learner learner = new MixProfile.Learner();
        for (int i = 0; i < samples.length; i++) {
            byte[] sound = engine.mixSample(queries.get(i), partner, pause);
            PhonemeFrames frames = PhonemeFrames.of(queries.get(i), true);
            int size = frames.length * MixFilter.HOP * 2;
            if (sound.length != size || sounds.get(i).length != size) {
                throw new IllegalStateException("音の長さが合いません: " + frames.length
                        + " / " + sounds.get(i).length + " / " + sound.length);
            }
            learner.add(frames, sounds.get(i), sound);
            progress.at(100 * (samples.length + i + 1) / total);
        }
        return learner.finish();
    }
}
