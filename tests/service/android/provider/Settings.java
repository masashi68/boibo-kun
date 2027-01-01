package android.provider;
import android.content.ContentResolver;
public class Settings {
    public static final String ACTION_ACCESSIBILITY_SETTINGS="android.settings.ACCESSIBILITY_SETTINGS";
    public static class Secure {
        public static final String ENABLED_ACCESSIBILITY_SERVICES="enabled_accessibility_services";
        public static String getString(ContentResolver r,String name){
            return "jp.boibokun.tts/jp.boibokun.tts.SelectionReadService"; }
    }
}
