package jp.boibokun.tts;

import java.util.Locale;

/**
 * 「アプリの更新」の画面の一番上に出す答え。いまどうなっていて、次に何を押せば
 * よいかを1つにまとめる。Androidの部品を使わないので、tests/update で全部の
 * 組み合わせを確かめられる。
 */
final class UpdateState {
    /** いましていること。 */
    enum Phase { IDLE, CHECKING, DOWNLOADING, VERIFYING }

    /** ボタン1つ分の、次の操作。 */
    enum Next { NONE, CHECK, DOWNLOAD, INSTALL, CANCEL }

    final HomeState.Kind kind;
    final String title;
    final String detail;
    final Next next;
    final String button;

    private UpdateState(HomeState.Kind kind, String title, String detail,
            Next next, String button) {
        this.kind = kind;
        this.title = title;
        this.detail = detail;
        this.next = next;
        this.button = button;
    }

    /**
     * @param current 使っている版（「0.6.32」）。分からなければ null
     * @param asked   公開されている版を聞けたことがあるか
     * @param latest  公開されている最新の版。1つも無ければ null
     * @param done    ダウンロードしたバイト数
     * @param ready   入れる準備のできたファイルがあるか
     * @param opened  Androidの確認画面を出したあとか（戻ってきたら、まだ入っていない）
     * @param allowed 「この提供元のアプリを許可」がオンか
     * @param problem 直前にうまくいかなかった理由。無ければ null
     */
    static UpdateState of(String current, boolean asked, Release latest, Phase phase,
            long done, boolean ready, boolean opened, boolean allowed,
            UpdateProblem problem) {
        boolean newer = latest != null && latest.isNewerThan(current);
        if (phase == Phase.CHECKING) {
            return new UpdateState(HomeState.Kind.IDLE, "確かめています",
                    "GitHubに、公開されている最新の版を聞いています。", Next.NONE, "");
        }
        if (phase == Phase.DOWNLOADING) {
            return new UpdateState(HomeState.Kind.IDLE, "ダウンロードしています",
                    megabytes(done) + " / " + megabytes(latest.bytes) + "MB\n"
                            + "ほかの画面に移っても続きます。この画面のまま待つと、"
                            + "終わったときにAndroidの確認画面が出ます。",
                    Next.CANCEL, "やめる");
        }
        if (phase == Phase.VERIFYING) {
            return new UpdateState(HomeState.Kind.IDLE, "ファイルを確かめています",
                    "壊れていないか、このアプリの新しい版かを調べています。",
                    Next.NONE, "");
        }
        if (problem != null) {
            boolean again = newer && latest.hasApk() && problem.again;
            return new UpdateState(HomeState.Kind.WARN,
                    newer ? "まだ更新できていません" : "確かめられませんでした",
                    problem.getMessage(), again ? Next.DOWNLOAD : Next.CHECK,
                    again ? "もう一度やってみる" : "もう一度確かめる");
        }
        if (!asked) {
            return new UpdateState(HomeState.Kind.IDLE, "まだ確かめていません",
                    "下のボタンで、新しい版があるかを調べます。",
                    Next.CHECK, "いま確かめる");
        }
        if (latest == null) {
            return new UpdateState(HomeState.Kind.IDLE, "公開されている版がありません",
                    "いまの版（v" + current + "）のまま使えます。",
                    Next.CHECK, "もう一度確かめる");
        }
        if (!newer) {
            return new UpdateState(HomeState.Kind.OK, "更新はありません",
                    Release.compare(latest.version, current) == 0
                            ? "いまの版（v" + current + "）が最新です。"
                            : "いまの版（v" + current + "）のほうが、公開されている版（v"
                                    + latest.version + "）より新しいです。",
                    Next.CHECK, "もう一度確かめる");
        }
        String name = "新しい版 v" + latest.version + " があります";
        if (!latest.hasApk()) {
            return new UpdateState(HomeState.Kind.IDLE, name,
                    "ただ、入れるためのファイルがまだ付いていません。"
                            + "時間をおいて、もう一度確かめてください。",
                    Next.CHECK, "もう一度確かめる");
        }
        if (ready) {
            return new UpdateState(HomeState.Kind.IDLE,
                    opened ? "まだ更新していません" : "更新の準備ができました",
                    opened && !allowed
                            ? "Androidの許可がまだオフです。下のボタンを押し、"
                                    + "「設定」から「この提供元のアプリを許可」を"
                                    + "オンにしてください。"
                            : "下のボタンを押すと、Androidの確認画面が出ます。"
                                    + "そこで「更新」を押すと、v" + latest.version
                                    + " になります。",
                    Next.INSTALL, "Androidの確認画面を出す");
        }
        return new UpdateState(HomeState.Kind.IDLE, name,
                "いまは v" + current + " です。大きなファイルなので、"
                        + "Wi-Fiにつないでいるときがおすすめです。",
                Next.DOWNLOAD, "ダウンロードして更新する（"
                        + megabytes(latest.bytes) + "MB）");
    }

    static String megabytes(long bytes) {
        return String.format(Locale.US, "%.0f", bytes / 1e6);
    }
}
