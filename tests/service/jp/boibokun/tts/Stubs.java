package jp.boibokun.tts;
import android.content.Context;
import java.util.*;
class MainActivity {}
class StatusWidgetProvider { static void refresh(Context c) {} }
class VoiceCatalog { static class Entry {} }
class VoicePrefs { static int speedPercent(Context c){return 100;} }
class BoiboTtsService {
    static List<String> splitSentences(String text){
        List<String> out=new ArrayList<>();
        for(String s:text.split("(?<=。)")) if(!s.trim().isEmpty()) out.add(s);
        return out; }
}
