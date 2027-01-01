package jp.boibokun.tts;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import jp.hiroshiba.voicevoxcore.AccelerationMode;
import jp.hiroshiba.voicevoxcore.AudioQuery;
import jp.hiroshiba.voicevoxcore.OnExistingVoiceModelId;
import jp.hiroshiba.voicevoxcore.blocking.Onnxruntime;
import jp.hiroshiba.voicevoxcore.blocking.OpenJtalk;
import jp.hiroshiba.voicevoxcore.blocking.Synthesizer;
import jp.hiroshiba.voicevoxcore.blocking.VoiceModelFile;

/**
 * VOICEVOX CORE の初期化と1文合成を担うシングルトン。
 * 初回に assets の辞書と音声モデルを内部ストレージへ展開する。
 */
final class VoicevoxEngine {
    private static final String TAG = "BoiboKun";
    static final int STYLE_ID = 3; // ずんだもん ノーマル
    static final int SAMPLE_RATE = 24000;

    private static VoicevoxEngine instance;
    private final Synthesizer synthesizer;
    private final Context appContext;
    /** 読み込み済みモデル: ファイル名 -> VoiceModelFile.id */
    private final Map<String, UUID> loadedModels = new HashMap<>();
    private String currentFile;

    // 診断用: 直近の合成実績（MainActivityとLogcatで確認する）
    static volatile long lastSynthMs = -1;
    static volatile double lastAudioSec = -1;
    static volatile double lastRtf = -1;
    static volatile int lastChars = -1;
    static volatile int cpuThreads = -1;

    private VoicevoxEngine(Synthesizer synthesizer, Context appContext) {
        this.synthesizer = synthesizer;
        this.appContext = appContext;
    }

    static synchronized VoicevoxEngine get(Context context) throws Exception {
        if (instance == null) {
            instance = create(context.getApplicationContext());
        }
        return instance;
    }

    private static VoicevoxEngine create(Context context) throws Exception {
        File base = new File(context.getFilesDir(), "voicevox");
        File dictDir = new File(base, "dict/open_jtalk_dic_utf_8-1.11");
        File modelFile = new File(base, "model/0.vvm");
        if (!new File(dictDir, "sys.dic").exists()) {
            Log.i(TAG, "extracting dictionary...");
            copyAssetTree(context, "dict", new File(base, "dict"));
        }
        if (!modelFile.exists() || modelFile.length() == 0) {
            Log.i(TAG, "extracting voice model...");
            modelFile.getParentFile().mkdirs();
            copyAsset(context, "model/0.vvm", modelFile);
        }

        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String ortPath = nativeDir + "/libvoicevox_onnxruntime.so";
        Log.i(TAG, "onnxruntime: " + ortPath + " exists=" + new File(ortPath).exists());
        Onnxruntime ort = Onnxruntime.loadOnce().filename(ortPath).perform();
        OpenJtalk openJtalk = new OpenJtalk(dictDir.getAbsolutePath());
        // 全コア（0指定）はbig.LITTLEで遅いコアに引きずられ競合しやすいため4に制限。
        // GPUはAndroid向けビルドで使えないのでCPUを明示し、AUTOの判定を省く。
        cpuThreads = Math.min(4, Runtime.getRuntime().availableProcessors());
        Synthesizer synth = Synthesizer.builder(ort, openJtalk)
                .accelerationMode(AccelerationMode.CPU)
                .cpuNumThreads(cpuThreads)
                .build();
        VoicevoxEngine engine = new VoicevoxEngine(synth, context);
        engine.loadModelFile(VoiceCatalog.BUNDLED_FILE);
        // 選択中の声がダウンロード済みなら最初からそちらを読み込む
        VoiceCatalog.Entry selected = VoicePrefs.selectedEntry(context);
        if (!VoiceCatalog.BUNDLED_FILE.equals(selected.file)
                && VoicePrefs.isDownloaded(context, selected)) {
            try {
                engine.ensureEntryLoaded(selected);
            } catch (Exception e) {
                Log.e(TAG, "selected voice load failed, fallback to bundled", e);
            }
        }
        Log.i(TAG, "synthesizer ready cpuThreads=" + cpuThreads);
        return engine;
    }

    private void loadModelFile(String fileName) throws Exception {
        File f = VoicePrefs.modelFile(appContext, fileName);
        try (VoiceModelFile model = new VoiceModelFile(f.getAbsolutePath())) {
            synthesizer.loadVoiceModel(model)
                    .onExisting(OnExistingVoiceModelId.SKIP)
                    .perform();
            loadedModels.put(fileName, model.id);
        }
        currentFile = fileName;
        Log.i(TAG, "voice model loaded: " + fileName);
    }

    /**
     * 選択中の声のモデルが読み込まれていなければ切り替える。
     * 合成と同じロック（synchronized）の中で呼ぶこと。
     * メモリ節約のため、同梱以外の旧モデルはアンロードする。
     */
    synchronized void ensureEntryLoaded(VoiceCatalog.Entry entry) throws Exception {
        if (entry.file.equals(currentFile) && loadedModels.containsKey(entry.file)) {
            return;
        }
        String previous = currentFile;
        if (!loadedModels.containsKey(entry.file)) {
            loadModelFile(entry.file);
        } else {
            currentFile = entry.file;
        }
        if (previous != null && !previous.equals(entry.file)
                && !VoiceCatalog.BUNDLED_FILE.equals(previous)) {
            UUID id = loadedModels.remove(previous);
            if (id != null) {
                try {
                    synthesizer.unloadVoiceModel(id);
                    Log.i(TAG, "voice model unloaded: " + previous);
                } catch (Exception e) {
                    Log.w(TAG, "unload failed: " + previous, e);
                }
            }
        }
    }

    /**
     * 1文を合成して PCM 16bit mono 24kHz のバイト列を返す。
     *
     * @param speechRate Android TTS の速度 (100 = 等速, 166 = 1.66倍)
     * @param pitch      Android TTS のピッチ (100 = 標準)
     */
    synchronized byte[] synthesizePcm(String text, int speechRate, int pitch) throws Exception {
        // 選択中の声を毎回確認し、変更されていたらモデルを切り替える。
        // 未ダウンロードなら同梱ずんだもんにフォールバックする。
        VoiceCatalog.Entry entry = VoicePrefs.selectedEntry(appContext);
        if (!VoicePrefs.isDownloaded(appContext, entry)) {
            Log.w(TAG, "selected voice not downloaded: " + entry.file + ", fallback");
            entry = VoiceCatalog.findByStyleId(STYLE_ID);
        }
        return synthesizePcmForEntry(text, speechRate, pitch, entry);
    }

    /**
     * 指定した声で1文を合成する（試聴用。選択状態は変えない）。
     * entry はダウンロード済み（同梱含む）であること。
     * 試聴で別モデルに切り替わっても、次回の通常合成で選択中の声に戻る。
     */
    synchronized byte[] synthesizePcmForEntry(String text, int speechRate, int pitch,
                                              VoiceCatalog.Entry entry) throws Exception {
        long t0 = System.nanoTime();
        int styleId = entry.styleId;
        ensureEntryLoaded(entry);
        AudioQuery query = synthesizer.createAudioQuery(text, styleId);
        double speed = speechRate / 100.0;
        if (speed < 0.5) speed = 0.5;
        if (speed > 2.0) speed = 2.0;
        query.speedScale = speed;
        double pitchScale = (pitch / 100.0 - 1.0) * 0.2;
        if (pitchScale < -0.15) pitchScale = -0.15;
        if (pitchScale > 0.15) pitchScale = 0.15;
        query.pitchScale = pitchScale;
        // 文の切れ目の無音をさらに短くして、連続読み上げの間延びを減らす
        query.prePhonemeLength = 0.01;
        query.postPhonemeLength = 0.03;
        query.outputSamplingRate = SAMPLE_RATE;
        query.outputStereo = false;
        byte[] wav = synthesizer.synthesis(query, styleId).perform();
        byte[] pcm = extractPcm(wav);
        long synthMs = (System.nanoTime() - t0) / 1_000_000;
        double audioSec = pcm.length / 2.0 / SAMPLE_RATE;
        double rtf = audioSec > 0 ? (synthMs / 1000.0) / audioSec : -1;
        lastSynthMs = synthMs;
        lastAudioSec = audioSec;
        lastRtf = rtf;
        lastChars = text.length();
        Log.i(TAG, String.format(java.util.Locale.US,
                "synth chars=%d synthMs=%d audioSec=%.2f RTF=%.2f rate=%d",
                text.length(), synthMs, audioSec, rtf, speechRate));
        SharedPreferences prefs = appContext.getSharedPreferences("diag", Context.MODE_PRIVATE);
        prefs.edit()
                .putLong("lastSynthMs", synthMs)
                .putFloat("lastAudioSec", (float) audioSec)
                .putFloat("lastRtf", (float) rtf)
                .putInt("lastChars", text.length())
                .putInt("cpuThreads", cpuThreads)
                .apply();
        return pcm;
    }

    /** WAV の data チャンクを取り出す。 */
    static byte[] extractPcm(byte[] wav) {
        if (wav.length < 44) return new byte[0];
        int pos = 12;
        while (pos + 8 <= wav.length) {
            String id = new String(wav, pos, 4);
            long size = (wav[pos + 4] & 0xffL) | ((wav[pos + 5] & 0xffL) << 8)
                    | ((wav[pos + 6] & 0xffL) << 16) | ((wav[pos + 7] & 0xffL) << 24);
            if ("data".equals(id)) {
                int start = pos + 8;
                int len = (int) Math.min(size, wav.length - start);
                byte[] pcm = new byte[len];
                System.arraycopy(wav, start, pcm, 0, len);
                return pcm;
            }
            pos += 8 + size + (size % 2);
        }
        // フォールバック: 標準44バイトヘッダとして扱う
        byte[] pcm = new byte[wav.length - 44];
        System.arraycopy(wav, 44, pcm, 0, pcm.length);
        return pcm;
    }

    private static void copyAssetTree(Context context, String assetPath, File destDir) throws IOException {
        String[] children = context.getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            destDir.getParentFile().mkdirs();
            copyAsset(context, assetPath, destDir);
            return;
        }
        destDir.mkdirs();
        for (String child : children) {
            copyAssetTree(context, assetPath + "/" + child, new File(destDir, child));
        }
    }

    private static void copyAsset(Context context, String assetPath, File dest) throws IOException {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try (InputStream in = context.getAssets().open(assetPath);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        if (!tmp.renameTo(dest)) {
            throw new IOException("rename failed: " + dest);
        }
    }
}
