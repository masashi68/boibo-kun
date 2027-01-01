package android.app;
import android.content.Context;
public class Notification {
    public static class BigTextStyle { public BigTextStyle bigText(CharSequence t){return this;} }
    public static class Builder {
        public Builder(Context c) {}
        public Builder(Context c,String ch) {}
        public Builder setSmallIcon(int i){return this;}
        public Builder setContentTitle(CharSequence t){return this;}
        public Builder setContentText(CharSequence t){return this;}
        public Builder setStyle(BigTextStyle s){return this;}
        public Builder setContentIntent(PendingIntent p){return this;}
        public Builder setAutoCancel(boolean b){return this;}
        public Notification build(){return new Notification();}
    }
}
