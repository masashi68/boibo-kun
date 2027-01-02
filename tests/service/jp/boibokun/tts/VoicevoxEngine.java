package jp.boibokun.tts;
import android.content.Context;
import java.util.*;
public class VoicevoxEngine {
    static final int SAMPLE_RATE=24000;
    static volatile long synthSleepMs=0;
    private static final List<String> REGISTRY=
        Collections.synchronizedList(new ArrayList<>());
    static VoicevoxEngine get(Context c){return new VoicevoxEngine();}
    byte[] synthesizePcm(String t,int r,int p,VoiceTuning v) throws Exception{
        if(synthSleepMs>0) Thread.sleep(synthSleepMs);
        int idx; synchronized(REGISTRY){ idx=REGISTRY.size(); REGISTRY.add(t); }
        return new byte[10000+idx*2]; }
    byte[] synthesizePcmForEntry(String t,int r,int p,VoiceTuning v,VoiceCatalog.Entry e)
            throws Exception{ return synthesizePcm(t,r,p,v); }
    public static String sentenceForPcmLength(int len){
        int idx=(len-10000)/2;
        synchronized(REGISTRY){
            return idx>=0&&idx<REGISTRY.size()?REGISTRY.get(idx):null; } }
}
