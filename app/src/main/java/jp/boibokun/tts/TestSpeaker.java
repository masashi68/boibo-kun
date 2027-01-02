package jp.boibokun.tts;

import android.app.Activity;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Button;
import android.widget.Toast;

import java.util.Locale;

/**
 * 「聞いてみる」ボタン。AndroidのTTS経由で今の声と速さを鳴らし、
 * 準備中・読み上げ中・失敗をボタンの文字で知らせる
 * （最初の1回は声の準備に時間がかかり、無反応に見えるため）。
 */
final class TestSpeaker {
    private final Activity activity;
    private final Button button;
    private String idleText;
    private TextToSpeech tts;
    private boolean ready;
    private boolean active;
    private int generation;

    TestSpeaker(Activity activity, Button button, String idleText) {
        this.activity = activity;
        this.button = button;
        setIdleText(idleText);
    }

    void setIdleText(String text) {
        idleText = text;
        if (!active) button.setText(text);
    }

    /** 鳴っていなければ text を読み、鳴っていれば止める。 */
    void toggle(String text) {
        if (active) {
            if (ready) tts.stop(); else shutdown();
            finish(null);
            return;
        }
        active = true;
        int id = ++generation;
        button.setText("声を準備しています…");
        if (ready) {
            speak(text, id);
            return;
        }
        shutdown();
        tts = new TextToSpeech(activity, result -> {
            if (id != generation) return;
            // 失敗はコンストラクタの中から（tts が null のまま）届くことがある
            if (result != TextToSpeech.SUCCESS) {
                shutdown();
                finish("TTS初期化失敗: " + result);
                return;
            }
            int lang = tts.setLanguage(Locale.JAPAN);
            if (lang == TextToSpeech.LANG_MISSING_DATA
                    || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                shutdown();
                finish("日本語（jpn-JPN）が利用できません: " + lang);
                return;
            }
            ready = true;
            speak(text, id);
        }, activity.getPackageName());
    }

    private void speak(String text, int id) {
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String u) { }
            @Override public void onAudioAvailable(String u, byte[] audio) {
                ui(u, () -> button.setText("止める"));
            }
            @Override public void onDone(String u) { ui(u, () -> finish(null)); }
            @Override public void onStop(String u, boolean interrupted) {
                ui(u, () -> finish(null));
            }
            @Override public void onError(String u) { onError(u, -1); }
            @Override public void onError(String u, int code) {
                ui(u, () -> finish("声を出せませんでした（" + code
                        + "）。理由は「診断」に出ます。"));
            }
            private void ui(String u, Runnable r) {
                activity.runOnUiThread(() -> {
                    if (active && String.valueOf(generation).equals(u)) r.run();
                });
            }
        });
        tts.setSpeechRate(VoicePrefs.speedPercent(activity) / 100f);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, String.valueOf(id))
                != TextToSpeech.SUCCESS) {
            shutdown();
            finish("声を出せませんでした。もう一度押してください。");
        }
    }

    private void finish(String error) {
        active = false;
        generation++;
        button.setText(idleText);
        if (error != null) {
            Toast.makeText(activity, error, Toast.LENGTH_LONG).show();
        }
    }

    void shutdown() {
        ready = false;
        if (tts == null) return;
        tts.stop();
        tts.shutdown();
        tts = null;
    }

    /** 声の調整を確かめる文。「、」・疑問文・文の切れ目が1つずつ入っている。 */
    static final String TUNE_TEXT = "ねえ、ぼくの声は聞こえているのだ？"
            + "抑揚や高さは、このくらいなのだ。次の文との間も、確かめてほしいのだ。";

    /** 声と速さを確かめる短い文。 */
    static String shortText(Activity a) {
        VoiceCatalog.Entry e = VoicePrefs.selectedEntry(a);
        return e.character + "の声なのだ。速度は" + VoicePrefs.speedPercent(a)
                + "パーセントなのだ。このくらいの速さで読むのだ。";
    }

    /** 途切れずに読めるかまで確かめる長めの文（診断用）。 */
    static String longText(Activity a) {
        return "ぼくは読み上げボイボ君なのだ。"
                + VoicePrefs.selectedEntry(a).character
                + "の声で、小説を読み上げるのだ。速度は"
                + VoicePrefs.speedPercent(a)
                + "パーセントなのだ。途切れずに読めるか、試してほしいのだ。";
    }
}
