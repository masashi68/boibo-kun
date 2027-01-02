package jp.boibokun.tts;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * どの声とどの声を混ぜてよいか。
 *
 * 決まりはキャラごとに VOICEVOX 公式が定めている。出典は公式の
 * VOICEVOX/voicevox_resource にある各キャラの permitted_synthesis_morphing
 * （2026-12-28 時点の e32182f を 2027-01-02 に確認）。判定のしかたは
 * VOICEVOX ENGINE と同じ:
 * 禁止のキャラは混ぜない。「同じキャラの中だけ」のキャラが入る組は、
 * 同じキャラの別の声だけ。どちらも制限が無ければ混ぜてよい。
 * 決まりの書かれていない春日部つむぎ・波音リツ・WhiteCUL は、ENGINE の
 * 既定どおり制限なしとする。
 *
 * 声を増やすときは、必ずここにも足す。載っていないキャラは混ぜられない
 * （tests/mix で、一覧の全キャラが載っていることを確かめる）。
 */
final class MixRules {
    private MixRules() {}

    enum Permit { ALL, SELF_ONLY, NOTHING }

    private static final Set<String> SELF_ONLY = new HashSet<>(Arrays.asList(
            "四国めたん", "ずんだもん", "九州そら", "中国うさぎ", "もち子さん",
            "ぞん子", "中部つるぎ", "東北ずん子", "東北きりたん", "東北イタコ",
            "あんこもん"));

    private static final Set<String> ALL = new HashSet<>(Arrays.asList(
            "春日部つむぎ", "雨晴はう", "冥鳴ひまり", "波音リツ", "玄野武宏",
            "剣崎雌雄", "No.7", "後鬼", "WhiteCUL", "白上虎太郎", "ちび式じい",
            "櫻歌ミコ", "ナースロボ＿タイプＴ", "†聖騎士 紅桜†", "雀松朱司",
            "麒ヶ島宗麟", "春歌ナナ", "猫使アル", "猫使ビィ", "栗田まろん",
            "あいえるたん", "満別花丸", "琴詠ニア", "青山龍星", "小夜/SAYO",
            "離途", "黒沢冴白", "ユーレイちゃん", "夜語トバリ", "暁記ミタマ",
            "里石ユカ", "ブイブイ・コバコ", "女声1", "女声2", "女声3", "女声4",
            "女声5", "女声6", "男声1", "男声2", "男声3"));

    /** 禁止は Voidoll だけ。載っていないキャラも、分かるまでは禁止とみなす。 */
    static Permit permitOf(String character) {
        if (ALL.contains(character)) return Permit.ALL;
        if (SELF_ONLY.contains(character)) return Permit.SELF_ONLY;
        return Permit.NOTHING;
    }

    static boolean allowed(VoiceCatalog.Entry a, VoiceCatalog.Entry b) {
        if (a == null || b == null || a.styleId == b.styleId) return false;
        Permit pa = permitOf(a.character);
        Permit pb = permitOf(b.character);
        if (pa == Permit.NOTHING || pb == Permit.NOTHING) return false;
        if (pa == Permit.SELF_ONLY || pb == Permit.SELF_ONLY) {
            return a.character.equals(b.character);
        }
        return true;
    }

    /** その声に混ぜられる相手が1つでもあるか。 */
    static boolean hasPartner(VoiceCatalog.Entry a) {
        for (VoiceCatalog.Entry b : VoiceCatalog.ENTRIES) {
            if (allowed(a, b)) return true;
        }
        return false;
    }
}
