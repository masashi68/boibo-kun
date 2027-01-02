package jp.boibokun.tts;

/**
 * 「いま自動で読むのか、読まないなら何をすればよいか」を1つの答えにまとめる。
 * メイン画面の一番上とホーム画面ウィジェットが、同じ答えを出すために使う。
 * Androidの部品を使わないので、tests/ui で全部の組み合わせを確かめられる。
 */
final class HomeState {
    /** OK=自動で読む / IDLE=読まないが故障ではない / WARN=読むはずが読めない。 */
    enum Kind { OK, IDLE, WARN }

    /** 次にしてもらうこと（ボタン1つ分）。 */
    enum Next { NONE, SETUP, ACCESSIBILITY, DIAG }

    final Kind kind;
    final String title;
    final String detail;
    final Next next;

    private HomeState(Kind kind, String title, String detail, Next next) {
        this.kind = kind;
        this.title = title;
        this.detail = detail;
        this.next = next;
    }

    /**
     * @param serviceOn     常駐読み上げ（ユーザー補助）がオンか
     * @param everConnected 以前に一度でもオンになったことがあるか
     * @param muse          Museの自動読み上げスイッチ
     * @param line          LINEの自動読み上げスイッチ
     * @param engineFailed  声の準備（エンジンの初期化）に失敗しているか
     */
    static HomeState of(boolean serviceOn, boolean everConnected,
            boolean muse, boolean line, boolean engineFailed) {
        String apps = apps(muse, line);
        if (engineFailed) {
            return new HomeState(Kind.WARN, "声の準備に失敗しました",
                    "いまは声を出せません。初めて使うときは約160MBの空き容量が"
                            + "必要です。詳しい理由は「診断」に出ます。",
                    Next.DIAG);
        }
        if (!serviceOn && !everConnected) {
            return new HomeState(Kind.IDLE, "まだ準備ができていません",
                    "常駐読み上げをオンにすると、"
                            + (apps.isEmpty() ? "MuseやLINE" : apps)
                            + "を自動で読んだり、ほかのアプリで選んだ文字を"
                            + "読んだりできます。",
                    Next.SETUP);
        }
        if (!serviceOn) {
            return new HomeState(Kind.WARN,
                    apps.isEmpty() ? "常駐読み上げがオフです" : "いまは自動で読めません",
                    (apps.isEmpty() ? "" : apps + "のスイッチはオンですが、")
                            + "Androidの設定で常駐読み上げがオフになっています。"
                            + "アプリの更新のあとに起きることがあります。\n"
                            + "下のボタンを押し、「インストール済みアプリ」の中の"
                            + "「読み上げボイボ君（常駐読み上げ）」をオンに戻してください。",
                    Next.ACCESSIBILITY);
        }
        if (apps.isEmpty()) {
            return new HomeState(Kind.IDLE, "自動読み上げはオフです",
                    "下のスイッチでオンにできます。ほかのアプリで文字を選ぶと出る"
                            + "「読む」ボタンは、このままでも使えます。",
                    Next.NONE);
        }
        return new HomeState(Kind.OK, apps + "を自動で読みます",
                "読んでいる間は「止める」ボタンが出ます。",
                Next.NONE);
    }

    /** 自動で読むアプリの名前。どちらもオフなら空。 */
    static String apps(boolean muse, boolean line) {
        return muse && line ? "MuseとLINE" : muse ? "Muse" : line ? "LINE" : "";
    }

    /** ウィジェットの2行目。 */
    static String widgetSub(boolean serviceOn, boolean muse, boolean line) {
        if (!serviceOn) return "タップしてオンに戻す";
        String apps = apps(muse, line);
        return apps.isEmpty() ? "自動で読むアプリなし" : "自動: " + apps;
    }
}
