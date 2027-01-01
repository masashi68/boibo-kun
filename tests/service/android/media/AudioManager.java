package android.media;
public class AudioManager {
    public static final int AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK=3;
    public static final int AUDIOFOCUS_REQUEST_GRANTED=1;
    public static final int AUDIOFOCUS_REQUEST_FAILED=0;
    public static final int AUDIOFOCUS_LOSS=-1;
    public static final int AUDIOFOCUS_LOSS_TRANSIENT=-2;
    public static final int AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK=-3;
    public static final int AUDIOFOCUS_GAIN=1;
    public interface OnAudioFocusChangeListener{ void onAudioFocusChange(int c); }
    public static volatile int requestResult=AUDIOFOCUS_REQUEST_GRANTED;
    public int requestAudioFocus(AudioFocusRequest r){return requestResult;}
    public int abandonAudioFocusRequest(AudioFocusRequest r){return 1;}
}
