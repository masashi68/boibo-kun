package jp.boibokun.tts;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LINEの発言から、声にしない顔文字と絵文字を外す。声にする直前の文にだけ
 * 使い、前に読んだ文かどうかを調べる文には使わない（外すと、別の発言が
 * 同じ文に見えてしまう）。
 *
 * 顔文字かどうか迷うものは残す。「（明日）」「(仮)」「(3人)」「(x^2)」の
 * ような普通のかっこや式を消すと、話の中身が抜けるため。かっこの中は、
 * 左右の目がそろっているなど、顔の形になっているときだけ外す。
 */
final class LineSpeech {
    private LineSpeech() { }

    /** 声にする文。顔文字と絵文字を外したら何も残らないときは空文字。 */
    static String of(String text) {
        if (isPlain(text)) return text;
        char[] c = text.toCharArray();
        byte[] cut = new byte[c.length];
        cutFaces(shape(text), cut);
        cutEmoji(text, c, cut);
        String s = join(c, cut);
        if (s.equals(text)) return text;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) return s;
        }
        return "";
    }

    /** 顔文字にも絵文字にもならない字だけの文か（多くの発言はこれで済む）。 */
    private static boolean isPlain(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (!((ch >= 'ぁ' && ch <= 'ヿ') || (ch >= '一' && ch <= '鿿')
                    || (ch < 128 && Character.isLetterOrDigit(ch))
                    || " ,.!?、。！？々「」".indexOf(ch) >= 0)) return false;
        }
        return !s.contains("rz") && !s.contains("OTZ");
    }

    // 1文字ごとの扱い。CUT は外す。HIDE は外して、前後をそのままつなぐ。
    private static final byte CUT = 1;
    private static final byte HIDE = 2;

    private static void mark(byte[] cut, int from, int to, byte how) {
        for (int i = from; i < to; i++) cut[i] = how;
    }

    /** 外した所をつなぐ。前後の空白と句読点が、続いたり余ったりしないようにする。 */
    private static String join(char[] c, byte[] cut) {
        StringBuilder out = new StringBuilder();
        boolean gap = false;
        for (int i = 0; i < c.length; i++) {
            if (cut[i] == HIDE) continue;
            if (cut[i] == CUT) {
                gap = true;
                continue;
            }
            if (!gap) {
                out.append(c[i]);
                continue;
            }
            if (isSpace(c[i])) continue;
            trimEnd(out);
            char last = out.length() == 0 ? 0 : out.charAt(out.length() - 1);
            int pair = last == 0 ? -1 : "(（「『【[［".indexOf(last);
            if (pair >= 0 && ")）」』】]］".charAt(pair) == c[i]) {
                out.setLength(out.length() - 1); // 中身が無くなったかっこ
                continue;
            }
            boolean stop = "、。，．".indexOf(c[i]) >= 0;
            if (stop && (last == 0 || "。！？!?".indexOf(last) >= 0)) continue;
            if (stop && "、，".indexOf(last) >= 0) out.setLength(out.length() - 1);
            // 絵文字は句点の代わりに使われることが多いので、文の間では空白に
            // する（声では短い間になる）
            if (last != 0 && pair < 0 && !stop && "、。，．！？!?…".indexOf(last) < 0
                    && "！？!?….,）)」』】］]".indexOf(c[i]) < 0) out.append(' ');
            out.append(c[i]);
            gap = false;
        }
        if (gap) {
            trimEnd(out);
            int n = out.length();
            if (n > 0 && "、，".indexOf(out.charAt(n - 1)) >= 0) out.setLength(n - 1);
        }
        return out.toString();
    }

    private static void trimEnd(StringBuilder s) {
        while (s.length() > 0 && isSpace(s.charAt(s.length() - 1))) s.setLength(s.length() - 1);
    }

    private static boolean isSpace(char ch) {
        return ch == ' ' || ch == '　' || ch == '\u00a0' || ch == '\n';
    }

    // ---- 絵文字 ----

    /**
     * 絵文字を外す。❓や❗は、外すと質問が質問でなくなるので「？」「！」に
     * 替える（この2つは声にならず、語尾の上げ下げだけに効く）。
     */
    private static void cutEmoji(String s, char[] c, byte[] cut) {
        for (int i = 0; i < c.length; ) {
            int end = cut[i] != 0 ? i : emojiEnd(s, i);
            if (end == i) {
                i += Character.charCount(s.codePointAt(i));
                continue;
            }
            char mark = markOf(c[i]);
            if (mark != 0) c[i] = mark;
            if (mark != 0 || isCounted(s, i, end)) {
                mark(cut, i + 1, end, HIDE);
            } else {
                mark(cut, i, end, isJoiner(c[i]) ? HIDE : CUT);
            }
            i = end;
        }
    }

    private static char markOf(char ch) {
        switch (ch) {
            case '\u2753': case '\u2754': case '\u2049': return '？';
            case '\u2755': case '\u2757': case '\u203C': return '！';
            default: return 0;
        }
    }

    /** 絵文字をつなぐ字と、見た目を選ぶ字。 */
    private static boolean isJoiner(int cp) {
        return cp == 0x200D || cp == 0xFE0F || cp == 0xFE0E;
    }

    /** 数字のキーの絵文字が、時刻や数として使われているか（「3️⃣時」「1️⃣0️⃣人」）。 */
    private static boolean isCounted(String s, int start, int end) {
        if (s.charAt(start) < '0' || s.charAt(start) > '9') return false;
        while (end < s.length() && s.charAt(end) >= '0' && s.charAt(end) <= '9') {
            int next = emojiEnd(s, end);
            if (next == end) return true; // ふつうの数字が続く
            end = next;
        }
        return end < s.length()
                && "時分秒日月年週人名個回番円歳才枚本階号点位泊度倍割話巻%％".indexOf(s.charAt(end)) >= 0;
    }

    /** i から始まる絵文字の終わり。絵文字でなければ i。 */
    private static int emojiEnd(String s, int i) {
        int cp = s.codePointAt(i);
        int p = i + Character.charCount(cp);
        int next = p < s.length() ? s.charAt(p) : 0;
        if (isJoiner(cp)) return p; // 絵文字の一部だけが残ったもの
        if (cp == '#' || cp == '*' || (cp >= '0' && cp <= '9')) {
            int q = next == 0xFE0F ? p + 1 : p;
            return q < s.length() && s.charAt(q) == 0x20E3 ? q + 1 : i;
        }
        if (!isEmoji(cp) && !(next == 0xFE0F && canBeEmoji(cp))) return i;
        while (p < s.length()) {
            int n = s.codePointAt(p);
            if (n == 0xFE0F || n == 0xFE0E || n == 0x20E3
                    || (n >= 0x1F3FB && n <= 0x1F3FF) || (n >= 0xE0020 && n <= 0xE007F)) {
                p += Character.charCount(n); // 見た目・肌の色・旗の地域
            } else if (n == 0x200D && p + 1 < s.length()
                    && !Character.isLetterOrDigit(s.codePointAt(p + 1))) {
                p += 1 + Character.charCount(s.codePointAt(p + 1)); // つないだ絵文字
            } else {
                break;
            }
        }
        return p;
    }

    /** それだけで絵文字として外すもの。 */
    private static boolean isEmoji(int cp) {
        if (cp >= 0x10000) {
            return cp == 0x1F004 || cp == 0x1F0CF || cp == 0x1F170 || cp == 0x1F171
                    || cp == 0x1F17E || cp == 0x1F17F || cp == 0x1F18E
                    || (cp >= 0x1F191 && cp <= 0x1F19A) || (cp >= 0x1F1E6 && cp <= 0x1F1FF)
                    || (cp >= 0x1F201 && cp <= 0x1F265) || (cp >= 0x1F300 && cp <= 0x1F64F)
                    || (cp >= 0x1F680 && cp <= 0x1F6FF) || (cp >= 0x1F7E0 && cp <= 0x1F7FF)
                    || (cp >= 0x1F900 && cp <= 0x1FAFF);
        }
        return cp >= 0x2000 && cp < 0x3000 && EMOJI.indexOf(cp) >= 0;
    }

    // ☆ ★ ♪ ♡ → ① ※ ✓ のような記号は絵文字ではないので入れない。計算に使う
    // ➕ ➖ ➗ と、後ろに字の付かない ♠ ♣ ♦ ☑ ✔ も残す。
    private static final String EMOJI = "⌚⌛⏩⏪⏫⏬⏰⏳◽◾☀☁☂☃☄☎☔☕☘☝☠☢☣☮☯☹☺"
            + "♈♉♊♋♌♍♎♏♐♑♒♓♥♨♻♿⚓⚙⚠⚡⚪⚫⚰⚱⚽⚾⛄⛅⛈⛎⛏⛑⛓⛔⛩⛪"
            + "⛰⛱⛲⛳⛴⛵⛷⛸⛹⛺⛽✂✅✈✉✊✋✌✍✏✒✨✳✴❄❇❌❎❓❔❕❗❣❤➰➿⬛⬜⭐⭕";

    /** 後ろに「絵文字で表示」の字が付けば絵文字になる記号か（「➡️」「©️」など）。 */
    private static boolean canBeEmoji(int cp) {
        return cp == 0xA9 || cp == 0xAE || (cp >= 0x2000 && cp < 0x2C00)
                || cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299;
    }

    // ---- 顔文字 ----
    // 正規表現は、shape で形の似た字を1つにまとめた文に使う。全角・半角や
    // 点の種類の違いを書き分けなくてよい。

    /** 顔文字でしか使わない口。 */
    private static final String MOUTH = "ωд▽△∀ε﹏‿ᴗ◡";
    /** はっきりした目の間の口。無くてもよく、字を使った口は1つまで（「(^o^)」「(´_ゝ`)」）。 */
    private static final String ANY = "[_\\-.。、・~\\^'\",*○◇¬∩∪" + MOUTH + "]{0,2}"
            + "[3oOvVuUnwmMqQpPxXcCaA人へ皿益艸ェワ口曲ゝ]?[_\\-.。・~]?";
    /** 顔の左右に付く字（頬・汗・手など）。 */
    private static final String SIDE =
            "[*/\\\\;:'\"`´,、.。=#♡☆★✿♪~?!|oOノっつ⊂⊃∩σ_・°\\^+@…彡灬汗〃≡¦メς○ゞ]{0,5}";

    /** 目と口の並びに、左右の飾りと、2つ目の顔（「(^ω^≡^ω^)」）を付けた形。 */
    private static Pattern face(String eyes) {
        return Pattern.compile(SIDE + "(?:" + eyes + ")(?:" + SIDE + "(?:" + eyes + "))?" + SIDE);
    }

    /** かっこの中が顔か。左右の目がそろっていることを条件にする。 */
    private static final Pattern[] FACES = {
            // 顔文字らしい目
            face("([\\^°⌒˘╹╥ಠಥ◕])" + ANY + "\\1|´" + ANY + "[`´]|`" + ANY + "´"
                    + "|`[_\\-.。oO口" + MOUTH + "]?`|[>≧]" + ANY + "[<≦]|◜" + ANY + "◝"),
            // ふつうの記号でもある目。間に口が要る
            face("・[_\\-.。3oOvVuUxXw×人へ皿益艸ェワ口~\\^'" + MOUTH + "]・"
                    + "|-[_.。、oOvVuUx人へ皿益艸ェ口~\"\\^" + MOUTH + "]-"
                    + "|;[_.。\\-\\^oO人へ皿益艸ェ口" + MOUTH + "];|=[_.。\\-\\^oOxェ" + MOUTH + "]="
                    + "|@[_.。oO" + MOUTH + "]?@|~[_.。oO" + MOUTH + "]~|¬[_‿]¬"
                    + "|(['\"○+$*☆★♡#×.。!?%])[_ω▽∀﹏‿]\\1"),
            // 字の形の目（「(T_T)」「(o_o)」「(ToT)」）
            face("T[_\\-.\\^o口皿益" + MOUTH + "]T|[oO][_.。" + MOUTH + "][oO]"
                    + "|([0xXuUnvVqQiI])[_" + MOUTH + "]\\1"),
            // 片目をつぶった顔（「(^_-)」「(・ω<)」）
            face("[\\^・°´`>≧\\-][_ω▽∀﹏‿][\\-~<≦\\^・°*☆`´]"),
            // 手で目をおさえた顔（「(つд⊂)」「(/_;)」）
            Pattern.compile("[*]?(?:[ノっつ⊂\\\\/σ][ωд▽∀﹏皿][`´'・°<>;,、。.\\\\/⊂⊃っつノ]{1,3}"
                    + "|[ノっつ/]_(?:[`´;<・]|・。)[。,、.]?)[*;]?"),
            // 汗などが付いて顔になる、目だけのもの（「(・・;)」「(ーー;)」）
            Pattern.compile("[;*]?・・[;?!。\"]{1,2}|[;\"]・・|--[;\"〃メ]{1,2}|;--"),
    };

    // 閉じかっこの無い昔からの形（「(^^ゞ」「(^^;」「(・・?」）。「?」は文に残す。
    private static final Pattern OPEN_ENDED = Pattern.compile(
            "[(][*o;]?(?:(\\^)[_\\-.oωд▽∀]?\\1|・_?・|-_?-)(?:;+|ゞ|♪|(?=\\?))|[(]´д⊂ヽ?");

    /** かっこの無い顔。前後が英数字のときは、式や名前かもしれないので外さない。 */
    private static final Pattern BARE = Pattern.compile(
            "(?<![\\^(])(?:\\^[_\\-.oOωд▽∀ワ]?\\^;{0,9}){1,9}(?![A-Za-z0-9\\^])"
            + "|(?<![A-Za-z0-9_Α-ω])(?:(?:T[_\\^口ωд▽∀﹏]T|[oO]_[oO]|([xXuUn])_\\1"
            + "|([;=\\-@])[_ωд▽∀﹏]\\2|>[_.ω▽∀﹏]?<|≧[_ω▽∀]?≦|[´`]?([・°~˘])[ωд▽∀﹏]\\3[´`]?"
            + "|´[・\\-]?[ωд▽∀ε﹏][・\\-]?`|`[・\\-]?[ωд▽∀ε][・\\-]?´"
            + "|([ಠಥ◕¬ㅠㅜ])[_ω▽益‿.]?\\4);{0,9}){1,9}(?![A-Za-z0-9_Α-ω])"
            + "|(?<![A-Za-z0-9_.@/\\-])(?:[oO]r[zZ]|OTZ){1,9}(?![A-Za-z0-9_@/\\-]|\\.[A-Za-z])"
            + "|(?<![A-Za-z0-9])[;:]-[)DPp(](?![A-Za-z0-9])"
            + "|⌒?\\\\?_[(]ツ[)]_/?⌒?"               // 肩をすくめる
            + "|_?[(](?::3」|」?「ε:)[^()]{0,4}[)]_?" // 寝転がる
            + "|\\|・?[ω▽∀д][・°`][`;・*]?[)]");    // 壁からのぞく

    /** 顔のすぐ後に続く飾り（「/~~~」「ノシ」「-☆」「zzz」「=3」など）。 */
    private static final Pattern TAIL = Pattern.compile(
            "/~*|[\\\\ゞヽ┐┌└┘┛┗╯╮彡σو✧_]|ノ[シ彡]?(?![ァ-ヺ口へっ]|-[ァ-ヺ口])"
            + "|[っつ](?:旦~*|(?![ぁ-ゖァ-ヺ一-鿿\\-]))|y-[°・.o○]+|[bdvVoOmyqp](?:(?![A-Za-z0-9])|(?=[oOm][(]))"
            + "|[zZ]+(?![A-Za-z0-9])|-?[☆★♪](?![0-9])|~+[☆★♪]?(?![0-9])|(?:[≡=]3)+(?![0-9])"
            + "| ?_?[旦U]~+|[。.]{1,3}[oO○]{2,}(?![A-Za-z0-9])|-{2,}");

    /** かっこの中にあれば、形を問わず顔とみなす字（日本語の文では使わない）。 */
    private static final String RARE = "﹏‿◡◠ᴗᴖ꒳◕ಠಥ˘ᵔᵕ◔╥╹ʘᴥㅅㅂㅁㅇㅠㅜ๑ڡᐛᐢᐡᐤᗜᗨөɷ૩";

    /** z（shape を通した文）から顔文字を見つけて、印を付ける。 */
    private static void cutFaces(String z, byte[] cut) {
        for (int i = 0; i < z.length(); i++) {
            if ("([{ʕ꒰".indexOf(z.charAt(i)) < 0) continue;
            int end = faceEnd(z, i);
            if (end < 0) continue;
            int left = leftHand(z, cut, i, end);
            end = rightHand(z, left, i, end);
            mark(cut, left, end, CUT);
            i = end - 1;
        }
        Matcher m = BARE.matcher(z);
        while (m.find()) {
            boolean free = true;
            for (int k = m.start(); k < m.end(); k++) free &= cut[k] == 0;
            if (free) mark(cut, m.start(), m.end(), CUT);
        }
    }

    /** i のかっこが顔なら、その終わり。違えば -1。 */
    private static int faceEnd(String z, int i) {
        char open = z.charAt(i);
        for (int k = i + 1; k < z.length() && k <= i + 26; k++) {
            char ch = z.charAt(k);
            if ("([{".indexOf(ch) >= 0) break; // 内側のかっこを先に見る
            if (")]}ʔ꒱".indexOf(ch) < 0) continue;
            String face = core(z, i + 1, k);
            boolean bow = (i > 0 && z.charAt(i - 1) == 'm' && z.startsWith("m", k + 1))
                    || z.substring(i, k).contains("_ _");
            boolean ok = open == '(' ? isFace(face) || (bow && isBow(face))
                    : open == 'ʕ' || open == '꒰' ? !hasWord(face)
                    : hasAny(face, "ωд▽∀﹏´`°") && isFace(face);
            if (ok) return k + 1;
            break;
        }
        Matcher m = OPEN_ENDED.matcher(z).region(i, z.length());
        return m.lookingAt() ? m.end() : -1;
    }

    private static boolean isFace(String face) {
        if (face.length() < 2 || face.length() > 16) return false;
        for (Pattern f : FACES) {
            if (f.matcher(face).matches()) return true;
        }
        return !hasWord(face) && hasAny(face, RARE);
    }

    /** おじぎの顔（「m(_ _)m」「m(..)m」「(_ _)」）の形か。 */
    private static boolean isBow(String face) {
        return face.matches("[oO]?[_.。・\\-]{2,3}[;°。.]*");
    }

    private static boolean hasAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) return true;
        }
        return false;
    }

    /** 顔に使わない、ふつうの言葉の字があるか。 */
    private static boolean hasWord(String face) {
        for (int i = 0; i < face.length(); i++) {
            char ch = face.charAt(i);
            if (Character.isLetterOrDigit(ch)
                    && RARE.indexOf(ch) < 0 && "ωдεoOTノっつ艸口皿".indexOf(ch) < 0) return true;
        }
        return false;
    }

    /**
     * 顔の左の手や飾りの始まり。言葉の終わりの字（「パンノ(^^)」の「ノ」、
     * 「5m(^^)」の「m」など）は残す。
     */
    private static int leftHand(String z, byte[] cut, int start, int end) {
        int p = start;
        while (p > 0 && cut[p - 1] == 0 && start - p < 6) {
            char q = z.charAt(p - 1);
            char before = p > 1 ? z.charAt(p - 2) : ' ';
            char right = end < z.length() ? z.charAt(end) : ' ';
            boolean word = Character.isLetterOrDigit(before);
            boolean latin = word && before < 128;
            boolean same = right == q || (q == '(' && right == ')') || (q == '<' && right == '>');
            if ("\\ヽ┐┌└┘┗┏╰╯╮╭⊂Σ٩".indexOf(q) >= 0
                    || ("/_".indexOf(q) >= 0 && !latin)
                    || ("oOdbqp".indexOf(q) >= 0 && (same ? !latin : !word))
                    || ("ノっつ".indexOf(q) >= 0 && !word)
                    || (q == 'm' && same && !latin)
                    || (q == 'へ' && same && !word)
                    || (q == '<' && same)
                    || (q == '(' && (same || before == '('))) {
                p--;
            } else if (q == '=' && (before == 'ε' || before == '三' || before == '≡')) {
                p -= 2;
            } else {
                break;
            }
            if (same) end++;
        }
        return p;
    }

    /** 顔の右の手や飾りの終わり。 */
    private static int rightHand(String z, int left, int start, int end) {
        int opens = 0;
        for (int k = left; k < start; k++) {
            if (z.charAt(k) == '(') opens++;
        }
        char first = left < start ? z.charAt(left) : ' ';
        for (int turn = 0; turn < 8 && end < z.length(); turn++) {
            char q = z.charAt(end);
            if (q == ')' && opens > 0) {
                opens--;
                end++;
            } else if ((q == '>' && first == '<') || (q == 'へ' && first == 'へ')
                    || ("っつ".indexOf(q) >= 0 && z.charAt(start + 1) == q)) {
                end++;
            } else {
                Matcher m = TAIL.matcher(z).region(end, z.length());
                if (!m.lookingAt()) break;
                end = m.end();
            }
        }
        return end;
    }

    /** 空白・アクセント記号・見えない字を除いた、かっこの中身。 */
    private static String core(String z, int from, int to) {
        StringBuilder out = new StringBuilder();
        for (int i = from; i < to; i++) {
            char ch = z.charAt(i);
            int type = Character.getType(ch);
            if (!isSpace(ch) && type != Character.NON_SPACING_MARK && type != Character.ENCLOSING_MARK
                    && type != Character.COMBINING_SPACING_MARK && type != Character.FORMAT) out.append(ch);
        }
        return out.toString();
    }

    /** 形の似た字。先頭の字にまとめる。 */
    private static final String[] SAME = {
            "`ˋ‘", "´ˊ", "'’′", "・･·•‧∙⋅●", "_‗", "\\¥￥", "^ˆ", "°゜ﾟº˚˙", "⌒￣¯‾◠", "-ーｰ−―‐–—─━",
            "~〜", "ノﾉ", "ヽヾ", "っッｯ", "дД", "ωΩ", "▽∇▿▾", "口ロﾛ□", "ェエｪｴ", "ワヮﾜ", "へヘﾍ",
            "εзЗɛ", "○◯〇◎◉⊙◍", "×✕✖╳", "♡♥❤", "(〔", "[【", "]】", "、､", "。｡", "\"”“゛",
            "oоο", "OО", "TТ", "✿❀❁", "シｼ", "ツﾂ", "「｢", "」｣",
    };

    private static final char[] SHAPE = new char[0x10000];
    static {
        for (int ch = 0; ch < SHAPE.length; ch++) SHAPE[ch] = (char) ch;
        for (char ch = '！'; ch <= '～'; ch++) SHAPE[ch] = (char) (ch - '！' + '!');
        for (char ch = 0xC0; ch < 0x250; ch++) { // 「ò」「ŏ」は「o」とみなす
            char base = Normalizer.normalize(String.valueOf(ch), Normalizer.Form.NFD).charAt(0);
            if (base < 128) SHAPE[ch] = base;
        }
        for (String group : SAME) {
            for (int i = 1; i < group.length(); i++) SHAPE[group.charAt(i)] = group.charAt(0);
        }
    }

    /** 形の似た字を1つにまとめた文。長さと位置は元の文と同じ。 */
    private static String shape(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) c[i] = SHAPE[c[i]];
        return new String(c);
    }
}
