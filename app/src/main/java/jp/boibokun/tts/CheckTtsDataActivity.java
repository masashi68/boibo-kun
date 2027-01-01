package jp.boibokun.tts;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;

/** CHECK_TTS_DATA / INSTALL_TTS_DATA への応答。音声データは同梱済みとして返す。 */
public class CheckTtsDataActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent result = new Intent();
        ArrayList<String> available = new ArrayList<>();
        // CHECK_TTS_DATA の音声名は ISO 639-2/T + ISO 3166（3文字）形式。
        available.add("jpn-JPN");
        result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, available);
        result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES,
                new ArrayList<>());
        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, result);
        finish();
    }
}
