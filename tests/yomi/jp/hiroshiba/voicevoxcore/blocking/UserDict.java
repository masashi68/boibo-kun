package jp.hiroshiba.voicevoxcore.blocking;
import java.util.*;
import jp.hiroshiba.voicevoxcore.UserDictWord;
public class UserDict {
    public final List<UserDictWord> words = new ArrayList<>();
    public UUID addWord(UserDictWord w) { words.add(w); return UUID.randomUUID(); }
}
