package android.os;
import java.util.*;
/** 仮想時計で進める Handler スタブ。テストが advance して due を実行する。 */
public class Handler {
    static class Task{ long due; long seq; Runnable r; }
    public static long nowMs=0;
    static final List<Task> QUEUE=new ArrayList<>();
    static long seqCounter=0;
    public Handler(Looper l) {}
    public boolean post(Runnable r){ return postDelayed(r,0); }
    public boolean postDelayed(Runnable r,long delay){
        Task t=new Task(); t.due=nowMs+Math.max(0,delay); t.seq=seqCounter++; t.r=r;
        QUEUE.add(t); return true; }
    public void removeCallbacks(Runnable r){ QUEUE.removeIf(t->t.r==r); }
    public static void clearAll(){ QUEUE.clear(); }
    /** 仮想時刻を ms 進め、期限の来たタスクを順に実行する。 */
    public static void advance(long ms){
        long target=nowMs+ms;
        while(true){
            Task next=null;
            for(Task t:QUEUE) if(t.due<=target && (next==null||t.due<next.due
                    ||(t.due==next.due&&t.seq<next.seq))) next=t;
            if(next==null) break;
            QUEUE.remove(next); nowMs=next.due; next.r.run();
        }
        nowMs=target;
    }
}
