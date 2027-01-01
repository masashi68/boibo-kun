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
    public void play() {}
    public int write(byte[] b,int off,int len){
        String s=jp.boibokun.tts.VoicevoxEngine.sentenceForPcmLength(len);
        if(s!=null) SPOKEN.add(s);
        return len; }
    public int getPlaybackHeadPosition(){return Integer.MAX_VALUE;}
    public void setVolume(float v) {}
    public void pause() {} public void flush() {} public void release() {}
}
