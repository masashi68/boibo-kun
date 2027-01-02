package jp.boibokun.tts;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Button;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 読み方の画面の試し読み。今の声と速さで鳴らし、準備中・読み上げ中・
 * 失敗をボタンの文字で知らせる。読みを調べる仕事は裏で1つずつ行い、
 * 古い答えは捨てる。
 */
final class YomiVoice {
    interface Answer {
        /** 調べられなかったときは null が届く。 */
        void got(String kana);
    }

    private final Activity activity;
    private final Button button;
    private final String idleText;
    private final TextPlayer player;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "boibokun-yomi-ui");
        t.setDaemon(true);
        return t;
    });
    private int playing;
    private int asked;
    private boolean active;
    private boolean closed;

    YomiVoice(Activity activity, Button button, String idleText) {
        this.activity = activity;
        this.button = button;
        this.idleText = idleText;
        button.setText(idleText);
        player = new TextPlayer(activity, error -> { });
    }

    boolean active() {
        return active;
    }

    /** 鳴っていれば止め、いなければ text を読む。 */
    void toggle(String text) {
        if (active) stop(); else play(text);
    }

    /** 今の音を止めて text を読む。 */
    void play(String text) {
        if (closed) return;
        int id = ++playing;
        active = true;
        button.setText("声を準備しています…");
        player.start(text, null, new TextPlayer.Listener() {
            @Override
            public void onPlaybackStarted(long synthMs) {
                main.post(() -> {
                    if (id == playing && active) button.setText("止める");
                });
            }

            @Override
            public void onDone(Exception error) {
                main.post(() -> finish(id, error));
            }
        });
    }

    void stop() {
        if (!active) return;
        playing++;
        active = false;
        button.setText(idleText);
        player.stop();
    }

    private void finish(int id, Exception error) {
        if (id != playing || closed) return;
        active = false;
        button.setText(idleText);
        if (error == null) return;
        Toast.makeText(activity, error instanceof TextPlayer.FocusUnavailableException
                ? "通話中などのため、いまは鳴らせません。"
                : "声を出せませんでした。理由は「診断」に出ます。", Toast.LENGTH_LONG).show();
    }

    /** 今の辞書での読みを調べる。続けて呼ぶと、最後の1つだけ答える。 */
    void reading(String text, Answer answer) {
        int id = ++asked;
        ask(id, () -> YomiDict.get(activity).reading(text), answer);
    }

    /** カナの言葉に合いそうな高さを調べる（答えは数字の文字列）。 */
    void accent(String kana, Answer answer) {
        ask(0, () -> String.valueOf(YomiDict.get(activity).suggestAccent(kana)), answer);
    }

    private void ask(int id, java.util.concurrent.Callable<String> work, Answer answer) {
        if (closed) return;
        worker.execute(() -> {
            if (closed || (id != 0 && id != asked)) return;
            String found = null;
            try {
                found = work.call();
            } catch (Exception e) {
                Log.e("BoiboKun", "yomi lookup failed", e);
            }
            String result = found;
            main.post(() -> {
                if (!closed && (id == 0 || id == asked)) answer.got(result);
            });
        });
    }

    void shutdown() {
        closed = true;
        player.shutdown();
        worker.shutdownNow();
    }
}
