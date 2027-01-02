package jp.boibokun.tts;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * 新しい版を調べるときの、GitHubとのやりとり。送るのは「このファイルをください」
 * という要求だけで、使い方や設定、機種の名前は送らない。行き先はGitHubの場所の
 * HTTPSだけにし、別の場所へ移されそうになったら止める。
 * Androidの部品を使わないので、tests/update で確かめられる。
 */
final class GitHub {
    static final String LATEST =
            "https://api.github.com/repos/masashi68/boibo-kun/releases/latest";
    /** 版の情報の大きさの上限。変更点の文が長くても足りる。 */
    private static final int MAX_INFO_BYTES = 2_000_000;
    private static final int MAX_MOVES = 5;
    static final String NOT_SAVED = "ファイルを保存できませんでした。"
            + "空き容量を確かめて、もう一度押してください。";

    /** 接続を開くところ。テストでは、ここを代用品にする。 */
    interface Opener {
        HttpURLConnection open(URL url) throws IOException;
    }

    private final Opener opener;

    GitHub(Opener opener) {
        this.opener = opener;
    }

    /** いちばん新しい版。まだ1つも公開されていなければ null。 */
    Release latest() throws IOException {
        HttpURLConnection c = connect(LATEST);
        try {
            if (c.getResponseCode() == 404) return null;
            checkOk(c);
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    all.write(buf, 0, n);
                    if (all.size() > MAX_INFO_BYTES) {
                        throw new UpdateProblem("GitHubの返事を読み取れませんでした。");
                    }
                }
            }
            return Release.parse(all.toString("UTF-8"));
        } finally {
            c.disconnect();
        }
    }

    /**
     * APKを to に保存する。大きさとSHA-256が公開情報と違えば UpdateProblem。
     *
     * @param progress  受け取ったバイト数（約1MBごと）
     * @param cancelled true になったら途中でやめる
     * @return 最後まで受け取ったら true、途中でやめたら false
     */
    boolean download(Release r, File to, LongConsumer progress,
            BooleanSupplier cancelled) throws IOException {
        MessageDigest sha = sha256();
        long done = 0;
        HttpURLConnection c = connect(r.apkUrl);
        try {
            checkOk(c);
            try (InputStream in = c.getInputStream();
                 OutputStream out = create(to)) {
                byte[] buf = new byte[64 * 1024];
                long told = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancelled.getAsBoolean()) return false;
                    done += n;
                    if (done > r.bytes) break; // 下の大きさの確認で止める
                    try {
                        out.write(buf, 0, n);
                    } catch (IOException e) {
                        throw new UpdateProblem(NOT_SAVED);
                    }
                    sha.update(buf, 0, n);
                    if (done - told >= 1_000_000) {
                        told = done;
                        progress.accept(done);
                    }
                }
            }
        } finally {
            c.disconnect();
        }
        if (done < r.bytes) {
            throw new UpdateProblem("ダウンロードが途中で切れました。"
                    + "電波やWi-Fiを確かめて、もう一度押してください。");
        }
        if (done > r.bytes || !r.sha256.isEmpty() && !r.sha256.equals(hex(sha))) {
            throw new UpdateProblem("ダウンロードしたファイルが、公開されているものと"
                    + "違いました。入れずに消しました。もう一度試してください。");
        }
        return true;
    }

    private static OutputStream create(File to) throws UpdateProblem {
        try {
            return new FileOutputStream(to);
        } catch (IOException e) {
            throw new UpdateProblem(NOT_SAVED);
        }
    }

    /** 保存ずみのファイルが、公開情報と同じものか。 */
    static boolean matches(File file, Release r) throws IOException {
        if (file.length() != r.bytes) return false;
        if (r.sha256.isEmpty()) return true;
        MessageDigest sha = sha256();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) sha.update(buf, 0, n);
        }
        return r.sha256.equals(hex(sha));
    }

    /** 別の場所へ移されるときは、行き先を1回ずつ確かめてからついていく。 */
    private HttpURLConnection connect(String address) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i <= MAX_MOVES; i++) {
            if (!isAllowed(url)) {
                throw new UpdateProblem("GitHubではない場所へ移されそうになったので、"
                        + "止めました。");
            }
            HttpURLConnection c = opener.open(url);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            // 何も決めないと、機種の名前が入った値が送られる
            c.setRequestProperty("User-Agent", "boibo-kun");
            int code = c.getResponseCode();
            String next = code >= 301 && code <= 308 && code != 304
                    ? c.getHeaderField("Location") : null;
            if (next == null) return c;
            c.disconnect();
            url = new URL(url, next);
        }
        throw new UpdateProblem("GitHubから返事をもらえませんでした。");
    }

    static boolean isAllowed(URL url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(url.getProtocol())
                && (url.getPort() == -1 || url.getPort() == 443)
                && url.getUserInfo() == null
                && (host.equals("api.github.com") || host.equals("github.com")
                        || host.endsWith(".githubusercontent.com"));
    }

    private static void checkOk(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code == 200) return;
        if (code == 403 || code == 429) {
            throw new UpdateProblem("いまGitHubが混み合っていて、聞けませんでした。"
                    + "1時間ほどあけて、もう一度押してください。");
        }
        if (code == 404) {
            throw new UpdateProblem("ファイルが見つかりませんでした。"
                    + "公開し直しているところかもしれません。時間をおいて、"
                    + "もう一度確かめてください。");
        }
        throw new UpdateProblem("GitHubから返事をもらえませんでした（番号 " + code
                + "）。時間をおいて、もう一度押してください。");
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // どのAndroidにも必ずある
        }
    }

    private static String hex(MessageDigest sha) {
        StringBuilder b = new StringBuilder();
        for (byte x : sha.digest()) b.append(String.format(Locale.ROOT, "%02x", x));
        return b.toString();
    }
}
