package android.media;
import java.util.*;
/** write された PCM 長から文を復元して「実際に鳴った文」を記録する。 */
public class AudioTrack {
    public static final int MODE_STREAM=1;
    public static final List<String> SPOKEN=Collections.synchronizedList(new ArrayList<>());
    public static int getMinBufferSize(int r,int c,int e){return 4096;}
    public static class Builder{
        public Builder setAudioAttributes(AudioAttributes a){return this;}
        public Builder setAudioFormat(AudioFormat f){return this;}
        public Builder setBufferSizeInBytes(int b){return this;}
        public Builder setTransferMode(int m){return this;}
        public AudioTrack build(){return new AudioTrack();} }
    private String last;
    public void play() {}
    public int write(byte[] b,int off,int len){
        String s=jp.boibokun.tts.VoicevoxEngine.sentenceForPcmLength(len);
        if(s!=null) synchronized(SPOKEN){
            // 1回の再生の中で読点で分けた分は、1つの文としてつなぐ
            int n=SPOKEN.size();
            if(last!=null&&last.endsWith("、")&&n>0&&SPOKEN.get(n-1).equals(last)){
                last+=s; SPOKEN.set(n-1,last);
            } else { last=s; SPOKEN.add(s); }
        }
        return len; }
    public static final int WRITE_NON_BLOCKING=1;
    public int write(byte[] b,int off,int len,int mode){return len;}
    public int getBufferSizeInFrames(){return 24000;}
    public int setStartThresholdInFrames(int n){return n;}
    public int getPlaybackHeadPosition(){return Integer.MAX_VALUE;}
    public void setVolume(float v) {}
    public void pause() {} public void flush() {} public void release() {}
}
