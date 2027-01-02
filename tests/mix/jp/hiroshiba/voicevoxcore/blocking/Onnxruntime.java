package jp.hiroshiba.voicevoxcore.blocking;
public class Onnxruntime {
    public static class Load {
        public Load filename(String s) { return this; }
        public Onnxruntime perform() { return new Onnxruntime(); }
    }
    public static Load loadOnce() { return new Load(); }
}
