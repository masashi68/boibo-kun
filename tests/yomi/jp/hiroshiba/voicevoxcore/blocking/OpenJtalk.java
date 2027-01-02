package jp.hiroshiba.voicevoxcore.blocking;
import java.util.*;
import jp.hiroshiba.voicevoxcore.*;
public class OpenJtalk {
    public UserDict dict;
    public int used;
    /** 辞書を作る途中でアプリが落ちる、の代わり。 */
    public boolean crash;
    /** 辞書を渡すのに失敗する、の代わり。 */
    public boolean fail;
    public void useUserDict(UserDict d) {
        if (crash) throw new ThreadDeath();
        if (fail) throw new IllegalStateException("辞書");
        dict = d;
        used++;
    }
    /**
     * 渡された文を、1つの句として返す。登録した言葉は登録した読みにする。
     * 本物と同じく「ー」は前の母音、「ヲ」は「オ」になる。アクセントは2。
     */
    public List<AccentPhrase> analyze(String text) {
        AccentPhrase p = new AccentPhrase();
        StringBuilder read = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            UserDictWord hit = null;
            for (UserDictWord w : dict == null ? new ArrayList<UserDictWord>() : dict.words) {
                if (text.startsWith(w.surface, i)) hit = w;
            }
            char c = text.charAt(i);
            read.append(hit != null ? hit.pronunciation
                    : String.valueOf(c >= 'ぁ' && c <= 'ゖ' ? (char) (c + 'ァ' - 'ぁ') : c));
            i += hit != null ? hit.surface.length() : 1;
        }
        char before = 0;
        for (char c : read.toString().replace('ヲ', 'オ').toCharArray()) {
            for (String row : new String[]{"アカサタナハマヤラワァャ", "イキシチニヒミリギジピ",
                    "ウクスツヌフムユルゥュ", "エケセテネヘメレェ", "オコソトノホモヨロドォョ"}) {
                if (c == 'ー' && row.indexOf(before) >= 0) c = row.charAt(0);
            }
            if ("クォ フュ デェ".contains("" + before + c) && "ォュェ".indexOf(c) >= 0) {
                p.moras.add(new Mora(c == 'ォ' ? "オ" : c == 'ュ' ? "ユ" : "エ")); // 本物も分ける
            } else if ("ァィゥェォャュョ".indexOf(c) >= 0 && !p.moras.isEmpty()) {
                p.moras.get(p.moras.size() - 1).text += c;
            } else {
                p.moras.add(new Mora(String.valueOf(c)));
            }
            before = c;
        }
        p.accent = Math.min(2, p.moras.size());
        return new ArrayList<>(Collections.singletonList(p));
    }
}
