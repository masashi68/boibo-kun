package android.content;
import android.content.res.Resources;
public class Context {
    public static final int MODE_PRIVATE=0;
    public static final String AUDIO_SERVICE="audio";
    public static final String NOTIFICATION_SERVICE="notification";
    public static final String WINDOW_SERVICE="window";
    public Context getApplicationContext(){ return this; }
    public SharedPreferences getSharedPreferences(String n,int m){ return SharedPreferences.get(n); }
    public Object getSystemService(String name){
        if(AUDIO_SERVICE.equals(name)) return new android.media.AudioManager();
        if(NOTIFICATION_SERVICE.equals(name)) return new android.app.NotificationManager();
        if(WINDOW_SERVICE.equals(name)) return new android.view.WindowManager();
        return null; }
    public Resources getResources(){ return new Resources(); }
    public String getPackageName(){ return "jp.boibokun.tts"; }
    public int checkSelfPermission(String p){ return android.content.pm.PackageManager.PERMISSION_GRANTED; }
    public ContentResolver getContentResolver(){ return new ContentResolver(); }
    public void startActivity(Intent i) {}
}
