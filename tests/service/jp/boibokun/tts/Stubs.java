package jp.boibokun.tts;
import android.content.Context;
import java.util.*;
class MainActivity {}
class YomiDict { static int revision() { return 0; } }
class StatusWidgetProvider { static void refresh(Context c) {} }
class VoiceCatalog { static class Entry { int styleId = 3; String character; } }
class VoicePrefs {
    static int speedPercent(Context c){return 100;}
    static VoiceTuning tuning(Context c){return VoiceTuning.STANDARD;}
    static final String STYLE_KEY = "styleId";
    static android.content.SharedPreferences prefs(Context c){
        return c.getSharedPreferences("voice", 0); }
    static VoiceCatalog.Entry selectedEntry(Context c){
        VoiceCatalog.Entry e = new VoiceCatalog.Entry();
        e.character = prefs(c).getInt(STYLE_KEY, 3) == 2 ? "四国めたん" : "ずんだもん";
        return e; }
}
/** 顔の絵の代わり。読み込んだ回数と、そのとき読み上げ中だったかを数える。 */
class FaceIcon {
    static class Face extends android.graphics.drawable.Drawable {
        final String character;
        Face(String character) { this.character = character; } }
    static int loads;
    static android.graphics.drawable.Drawable of(Context c, String character) {
        loads++; return new Face(character); }
}
/** 画面の端の丸の代わり。輪の変わり方を記録する。 */
class ReadingMark extends android.graphics.drawable.Drawable {
    static final int SIZE_DP = 40;
    static ReadingMark last;
    static final List<String> CHANGES = new ArrayList<>();
    private android.graphics.drawable.Drawable face;
    private boolean reading;
    ReadingMark(float density, android.graphics.drawable.Drawable face) {
        this.face = face; last = this; }
    void setFace(android.graphics.drawable.Drawable face) { this.face = face; }
    void setReading(boolean now) {
        if (now != reading) CHANGES.add(now ? "読み上げ中" : "待機");
        reading = now; }
    String character() { return ((FaceIcon.Face) face).character; }
    boolean reading() { return reading; }
}
class BoiboTtsService {
    static List<String> splitSentences(String text){
        List<String> out=new ArrayList<>();
        for(String s:text.split("(?<=。)")) if(!s.trim().isEmpty()) out.add(s);
        return out; }
}
