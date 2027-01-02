package jp.boibokun.tts;
import android.content.Context;
import java.util.*;
class MainActivity {}
class YomiDict { static int revision() { return 0; } }
class StatusWidgetProvider { static void refresh(Context c) {} }
class VoiceCatalog { static class Entry { int styleId = 3; } }
class VoicePrefs {
    static int speedPercent(Context c){return 100;}
    static VoiceTuning tuning(Context c){return VoiceTuning.STANDARD;}
    static VoiceCatalog.Entry selectedEntry(Context c){
        return new VoiceCatalog.Entry(); }
}
class BoiboTtsService {
    static List<String> splitSentences(String text){
        List<String> out=new ArrayList<>();
        for(String s:text.split("(?<=。)")) if(!s.trim().isEmpty()) out.add(s);
        return out; }
}
