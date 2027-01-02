package jp.boibokun.tts;

/**
 * 声を少しずつ作るとき、次にどれだけの長さを作るかを決める。
 *
 * 最初を短くするほど早く鳴るが、短すぎると次を作り終える前に鳴り終わり、
 * 言葉の途中で音が切れる。端末が音を作る速さを測り続け、最後まで切れない
 * 見込みの立つ一番短い長さから始めて、手持ちの音が増えるにつれて長くする。
 *
 * 長さの単位は VOICEVOX のフレーム（1秒 = 93.75フレーム）。
 */
final class SpeechPace {
    static final double FRAME_MS = 1000 / 93.75;
    /** CORE は区切りの前後14フレームずつを余分に計算し、つなぎ目を合わせる。 */
    static final int EXTRA = 28;
    /** Android は約0.17秒分たまるまで鳴らし始めないので、それより少し長く。 */
    static final int MIN = 20;
    /** 約2秒。長いほど余分な計算は減るが、止めてから次を読むまでが延びる。 */
    static final int MAX = 188;
    /** まだ測っていないときの見込み（1フレームあたりのミリ秒）。 */
    static final double DEFAULT_COST = 6.5;
    /** 端末の速さのむら（ほかのアプリの負荷、発熱）への余裕。 */
    private static final double SAFETY = 1.25;

    /** 途切れに備える余裕の上限（ミリ秒）。 */
    private static final double MAX_RESERVE = 1000;

    private double cost;
    /** 鳴り終わりより、これだけ早く作り終えるようにする（ミリ秒）。 */
    private double reserve;
    /** いま作っているのが、無音からの最初の1区切りか。 */
    private boolean fromSilence;

    SpeechPace(double cost) {
        this.cost = cost > 0.2 && cost < 100 ? cost : DEFAULT_COST;
    }

    /** 1フレームを作るのにかかる時間の見込み（ミリ秒）。 */
    synchronized double cost() {
        return cost;
    }

    /**
     * 作るのにかかった時間を覚える。遅くなったときは早めに効かせるが、
     * 1回だけの大きな遅れと、CPUが休んでいた直後の遅さ（最初の1区切り）には
     * 引きずられすぎないようにする。
     */
    synchronized void record(int frames, double ms) {
        double c = Math.min(ms / (frames + EXTRA), cost * 2.5);
        cost += (c - cost) * (c > cost && !fromSilence ? 0.7 : 0.3);
        reserve *= 0.98;
    }

    /**
     * 文の途中で音が ms だけ途切れたことを覚える。次からは余裕を増やし、
     * 途切れなければ少しずつ元の早さに戻す。
     */
    synchronized void gap(double ms) {
        reserve = Math.min(MAX_RESERVE, reserve + ms * 0.6);
    }

    /**
     * 次に作る長さを返す。
     *
     * @param remaining 文の残り（フレーム）
     * @param leftMs    まだ鳴っていない手持ちの音（ミリ秒）。無音なら0
     * @param start     文の最初の1区切りか
     */
    synchronized int next(int remaining, double leftMs, boolean start) {
        fromSilence = leftMs <= 0;
        int n = Math.min(fit(leftMs - reserve), MAX);
        if (start) {
            // 前の文の音が少し残っているだけのときに短く始めると、この文の
            // 途中で足りなくなる。途中で切れるより、文の前が空くほうを選ぶ
            if (n >= MIN && lasts(remaining - n, after(n, leftMs))) {
                return whole(n, remaining);
            }
            n = 0;
        } else {
            if (n < MIN) n = fit(leftMs);
            // 余裕は無いが、短く作れば間に合いそうなら間に合わせる
            if (n < MIN && leftMs > (MIN + EXTRA) * cost) n = MIN;
        }
        if (n < MIN) {
            // 最後まで切れない見込みの立つ、一番短い長さを探す。
            // 作るのが再生より遅い端末では、文の全部に近づく
            n = MIN;
            while (n < remaining && !lasts(remaining - n, after(n, leftMs))) n += 2;
        }
        return whole(n, remaining);
    }

    /** 端数だけを別に作る無駄を省く。 */
    private static int whole(int n, int remaining) {
        return remaining - n < 8 ? remaining : n;
    }

    /** 手持ちが leftMs のときに長さ n を作り終えた時点の、手持ちの音。 */
    private double after(int n, double leftMs) {
        return Math.max(0, leftMs - (n + EXTRA) * cost * SAFETY) + n * FRAME_MS;
    }

    /** 手持ちの音が鳴り終わるまでに作れる長さ。 */
    private int fit(double leftMs) {
        return (int) (leftMs / (cost * SAFETY)) - EXTRA;
    }

    /** 手持ちの音 leftMs から続けて、残りを切れずに作り終えられるか。 */
    private boolean lasts(int remaining, double leftMs) {
        while (remaining > 0) {
            int n = Math.min(Math.min(fit(leftMs - reserve), MAX), remaining);
            if (n < Math.min(MIN, remaining)) return false;
            leftMs += n * FRAME_MS - (n + EXTRA) * cost * SAFETY;
            remaining -= n;
        }
        return true;
    }
}
