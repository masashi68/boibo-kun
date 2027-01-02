package jp.hiroshiba.voicevoxcore;
/** CORE の AudioFeature の代用品。中身は、もう出来上がった音。 */
public final class AudioFeature {
    public final byte[] sound;
    public AudioFeature(byte[] sound) { this.sound = sound; }
    public int length() { return sound.length / 512; }
    public Slice slice(int from, int to) {
        Slice s = new Slice();
        s.sound = java.util.Arrays.copyOfRange(sound, from * 512, to * 512);
        return s;
    }
    public static final class Slice { public byte[] sound; }
}
