package jp.boibokun.tts;

import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * LINEのリプライの吹き出しを、文字の位置から見つける。
 *
 * 吹き出しの中は、上に引用（相手の小さな顔、相手の名前、元の文の順）、下に
 * 返信の本文が並ぶ。引用の2行は、顔の幅の分だけ本文より右から始まる。
 * 実機の画面（2027-01-02）では、画面幅に対して本文が0.144、引用が0.217、
 * 引用の下端から本文の上端までが画面高の0.03だった。
 *
 * 吹き出しの枠は、Androidが「読み上げに要らない部品」として渡さないことが
 * あるので、枠には頼らない。
 */
final class LineReply {
    /** 画面の文字（または画像）1つ分。 */
    static final class Piece {
        final String text;
        final Rect at;
        final boolean plain;   // 説明文ではなく、画面の文字として届いたか
        final boolean picture; // 写真・スタンプなどの画像か
        final boolean icon;    // ボタンや顔の画像など、発言ではない部品の説明文か
        final boolean reply;   // 説明文から返信の本文だけを取り出した、リプライの吹き出しか

        Piece(String text, Rect at, boolean plain, boolean picture, boolean icon) {
            this(text, at, plain, picture, icon, false);
        }

        private Piece(String text, Rect at, boolean plain, boolean picture, boolean icon,
                      boolean reply) {
            this.text = text;
            this.at = at;
            this.plain = plain;
            this.picture = picture;
            this.icon = icon;
            this.reply = reply;
        }

        /** 同じ場所で、文を返信の本文だけにしたもの。 */
        Piece replyOnly(String body) {
            return new Piece(body, at, plain, picture, icon, true);
        }
    }

    final Piece body;       // 返信の本文
    final String quoted;    // 引用の一番下の行
    final String to;        // 引用された人の名前（わからなければ空）
    final boolean own;      // 自分の返信か
    private final Rect quote; // 引用のある範囲

    private LineReply(Piece body, Piece text, Piece name, String to, int w, int h) {
        this.body = body;
        this.quoted = text.text;
        this.to = to;
        this.own = isOwnSide(body, w);
        this.quote = new Rect(body.at.left - Math.round(w * 0.01f),
                (name != null ? name : text).at.top - Math.round(h * 0.012f),
                w, body.at.top + Math.round(h * 0.006f));
    }

    /** r が引用の中（名前・元の文・顔や写真の小さな画像）か。 */
    boolean covers(Rect r) {
        return r.left >= quote.left && r.top >= quote.top && r.bottom <= quote.bottom;
    }

    /** 相手の発言の文字は必ず画面幅の0.144から始まるので、それより右なら自分側。 */
    private static boolean isOwnSide(Piece body, int w) {
        return body.at.left >= w * 0.18f;
    }

    /**
     * 画面にあるリプライを全部見つける。names はこれまでに見えた人の名前。
     * 引用が1行しか見えないときは、それが名前だとわかる場合だけ名前とする。
     */
    static List<LineReply> find(List<Piece> pieces, int w, int h, Set<String> names) {
        List<LineReply> found = new ArrayList<>();
        if (w <= 0 || h <= 0) return found;
        for (Piece body : pieces) {
            boolean picture = body.text.isEmpty(); // 写真やスタンプでの返信
            if (body.at.left < w * (picture ? 0.10f : 0.12f)) continue; // 発言者の名前など
            Piece text = quoteAbove(pieces, body, w, h);
            if (text == null) continue;
            Piece name = nameAbove(pieces, text, w, h);
            if (name != null) {
                found.add(new LineReply(body, text, name, name.text, w, h));
            } else if (!picture && isLoneQuote(body, text, w)) {
                found.add(new LineReply(body, text, null,
                        names.contains(text.text) ? text.text : "", w, h));
            }
        }
        return found;
    }

    /** 本文のすぐ上にあり、顔の幅の分だけ右から始まる文字。 */
    private static Piece quoteAbove(List<Piece> pieces, Piece body, int w, int h) {
        Piece best = null;
        for (Piece p : pieces) {
            float indent = (p.at.left - body.at.left) / (float) w;
            int gap = body.at.top - p.at.bottom;
            if (p.text.isEmpty() || indent < 0.045f || indent > 0.11f || gap < -h * 0.006f || gap > h * 0.05f
                    || p.at.right > w * (isOwnSide(body, w) ? 0.96f : 0.85f)) continue;
            if (best == null || p.at.bottom > best.at.bottom) best = p;
        }
        return best;
    }

    /** 引用の文のすぐ上にそろう、1行の名前。 */
    private static Piece nameAbove(List<Piece> pieces, Piece text, int w, int h) {
        for (Piece p : pieces) {
            int gap = text.at.top - p.at.bottom;
            if (p != text && !p.text.isEmpty() && Math.abs(p.at.left - text.at.left) <= w * 0.012f
                    && gap >= -h * 0.006f && gap <= h * 0.015f
                    && p.at.height() <= h * 0.035f) return p;
        }
        return null;
    }

    /**
     * 引用が1行だけ見えているとき（元が文字でない、上が画面から出ている等）。
     * 1行では、自分の長い発言や、中央に出る「○○が参加しました」とも位置が
     * 似るので、相手のリプライの位置に合うものだけにする。
     */
    private static boolean isLoneQuote(Piece body, Piece text, int w) {
        float left = text.at.left / (float) w;
        return !isOwnSide(body, w) && left >= 0.19f && left <= 0.25f
                && (text.at.left + text.at.right) / 2f < w * 0.49f;
    }
}
