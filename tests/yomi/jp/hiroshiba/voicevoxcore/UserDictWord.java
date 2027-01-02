package jp.hiroshiba.voicevoxcore;
/** 本物と同じところで、使えない読みを断る。 */
public class UserDictWord {
    public final String surface;
    public final String pronunciation;
    public final int accentType;
    public int priority = 5;
    public static final class Type { public static final Type COMMON_NOUN = new Type(); }
    public UserDictWord(String surface, String pronunciation, int accentType) {
        if (!pronunciation.matches("[ァ-ヴー]+")) throw new IllegalArgumentException("読み");
        this.surface = surface;
        this.pronunciation = pronunciation;
        this.accentType = accentType;
    }
    public UserDictWord wordType(Type type) { return this; }
    public UserDictWord priority(int p) { priority = p; return this; }
}
