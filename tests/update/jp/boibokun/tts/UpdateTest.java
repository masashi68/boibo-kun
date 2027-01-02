package jp.boibokun.tts;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * アプリの更新のうち、Androidの部品を使わない所。GitHubの返事の読み方、
 * 新しい版かどうかの決め方、画面の言葉、通信の行き先と失敗の扱いを調べる。
 * GitHubには、つながずに代用品で答える。
 */
public class UpdateTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }

    // ---- GitHubの代用品 ----

    /** 場所ごとに決めた返事を返す。送られた要求を覚えておく。 */
    static final class Web implements GitHub.Opener {
        final Map<String, Reply> replies = new HashMap<>();
        final List<String> asked = new ArrayList<>();
        final Map<String, String> sent = new TreeMap<>();

        Web put(String url, int code, byte[] body, String location) {
            replies.put(url, new Reply(code, body, location));
            return this;
        }

        @Override public HttpURLConnection open(URL url) throws IOException {
            asked.add(url.toString());
            Reply r = replies.get(url.toString());
            if (r == null) throw new java.net.UnknownHostException(url.getHost());
            return new HttpURLConnection(url) {
                @Override public void connect() { }
                @Override public void disconnect() { }
                @Override public boolean usingProxy() { return false; }
                @Override public void setRequestProperty(String k, String v) { sent.put(k, v); }
                @Override public int getResponseCode() {
                    if (getInstanceFollowRedirects() || getConnectTimeout() == 0
                            || getReadTimeout() == 0) {
                        check(false, "no blind redirect, limited waiting");
                    }
                    return r.code;
                }
                @Override public String getHeaderField(String k) {
                    return "Location".equals(k) ? r.location : null;
                }
                @Override public InputStream getInputStream() {
                    return new ByteArrayInputStream(r.body);
                }
            };
        }
    }

    static final class Reply {
        final int code;
        final byte[] body;
        final String location;
        Reply(int code, byte[] body, String location) {
            this.code = code;
            this.body = body;
            this.location = location;
        }
    }

    static final String APK = "https://github.com/masashi68/boibo-kun/releases/"
            + "download/v0.6.33/boibo-kun-0.6.33-debug.apk";
    static final String STORE =
            "https://release-assets.githubusercontent.com/production/1?sp=r&sig=a%2Fb";

    static String asset(String name, String state, long size, String digest, String url) {
        return "{\"name\":\"" + name + "\",\"state\":\"" + state + "\",\"size\":" + size
                + ",\"digest\":" + digest + ",\"browser_download_url\":\"" + url + "\"}";
    }

    static String json(String tag, String... assets) {
        return "{\"tag_name\":\"" + tag + "\",\"assets\":["
                + String.join(",", assets) + "]}";
    }

    static String problem(Call c) throws Exception {
        try {
            c.run();
            return null;
        } catch (UpdateProblem e) {
            return e.getMessage();
        }
    }

    interface Call { void run() throws Exception; }

    static String hex(byte[] data) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(data)) {
            b.append(String.format("%02x", x));
        }
        return b.toString();
    }

    public static void main(String[] args) throws Exception {
        parse(args[0]);
        versions();
        words();
        network();
        System.out.println("UPDATE TESTS PASS");
    }

    // ---- GitHubの返事 ----

    static void parse(String real) throws Exception {
        // 2027-01-02に実際に返ってきたもの（人の情報と変更点の文は省いた）
        Release r = Release.parse(new String(Files.readAllBytes(Path.of(real)), "UTF-8"));
        check(r.version.equals("0.5.6") && r.bytes == 110079486L && r.hasApk()
                && r.apkUrl.endsWith("/v0.5.6/boibo-kun-0.5.6-debug.apk")
                && r.sha256.startsWith("029ace97") && r.sha256.length() == 64,
                "real reply of GitHub is read");
        check(r.page().equals("https://github.com/masashi68/boibo-kun/releases/tag/v0.5.6"),
                "page of the version");
        check(!r.isNewerThan("0.6.32"), "v0.5.6 is not offered to v0.6.32");

        String good = asset("boibo-kun-0.6.33-debug.apk", "uploaded", 5, "null", APK);
        r = Release.parse(json("v0.6.33", asset("notes.txt", "uploaded", 1, "null", "x"), good));
        check(r.hasApk() && r.sha256.isEmpty(), "other files are ignored, digest may be null");
        check(!Release.parse(json("v0.6.33")).hasApk(), "no file yet");
        check(!Release.parse(json("v0.6.33", asset("a.apk", "starter", 5, "null", APK))).hasApk(),
                "file still uploading");
        check(!Release.parse(json("v0.6.33", good, good)).hasApk(), "two APKs: not chosen");
        check(!Release.parse(json("v0.6.33", asset("a.apk", "uploaded", 5, "null",
                "https://github.com/other/app/releases/download/v1/a.apk"))).hasApk(),
                "file of another place");
        check(!Release.parse(json("v0.6.33", asset("a.apk", "uploaded", 0, "null", APK)))
                .hasApk(), "empty file");
        for (String bad : new String[]{"", "<html>", "[]", "{}", "{\"tag_name\":\"v0.6.33\"}",
                json("nightly"), json("v1"), json("v0.6.33-beta"), json("v0.6.33/../x"),
                json("v9999999999.1")}) {
            check(problem(() -> Release.parse(bad)) != null, "unreadable: " + bad);
        }
    }

    // ---- 新しいかどうか ----

    static void versions() {
        String[] order = {"0.5.6", "0.6.9", "0.6.10", "0.6.31", "0.6.32", "0.6.32.1",
                "0.6.33", "0.7", "1.0.0", "1.0.10"};
        for (int i = 0; i < order.length; i++) {
            for (int j = 0; j < order.length; j++) {
                boolean newer = new Release("v" + order[i], "", 0, "").isNewerThan(order[j]);
                check(newer == i > j, "v" + order[i] + " for v" + order[j] + ": " + newer);
            }
        }
        check(Release.compare("0.7", "0.7.0") == 0, "0.7 is 0.7.0");
        for (String s : new String[]{null, "", "不明", "0.6.32-test"}) {
            check(!new Release("v9.9.9", "", 0, "").isNewerThan(s), "not offered to " + s);
        }
    }

    // ---- 画面の言葉 ----

    static void words() {
        Release old = new Release("v0.5.6", APK, 110079486, "");
        Release same = new Release("v0.6.32", APK, 110079486, "");
        Release next = new Release("v0.6.33", APK, 110079486, "");
        Release empty = new Release("v0.6.33", "", 0, "");
        boolean[] both = {false, true};
        int n = 0;
        for (Release r : new Release[]{null, old, same, next, empty})
            for (UpdateState.Phase p : UpdateState.Phase.values())
                for (boolean ready : both) for (boolean opened : both) for (boolean ok : both)
                    for (UpdateProblem e : new UpdateProblem[]{null, new UpdateProblem("理由。"),
                            UpdateProblem.wrongFile("理由。")}) {
                        boolean loading = p == UpdateState.Phase.DOWNLOADING
                                || p == UpdateState.Phase.VERIFYING;
                        if (loading && r != next) continue; // 起きない
                        UpdateState s = UpdateState.of("0.6.32", true, r, p, 42_000_000,
                                ready, opened, ok, e);
                        n++;
                        boolean goes = s.next == UpdateState.Next.DOWNLOAD
                                || s.next == UpdateState.Next.INSTALL;
                        boolean fine = !s.title.isEmpty() && !s.detail.isEmpty()
                                && s.button.isEmpty() == (s.next == UpdateState.Next.NONE)
                                && !(goes && r != next)
                                && !(s.title + s.detail + s.button).matches("(?s).*(null|—|–).*");
                        if (!fine) check(false, "words: " + s.title + " / " + s.detail
                                + " / " + s.button);
                    }
        check(n > 100, "words for " + n + " situations, never offering an old version");
        UpdateState s = say(next, UpdateState.Phase.IDLE, false, false, true, null);
        check(s.button.equals("ダウンロードして更新する（110MB）"), "size before starting");
        s = say(old, UpdateState.Phase.IDLE, false, false, true, null);
        check(s.kind == HomeState.Kind.OK && s.detail.contains("v0.5.6）より新しい"),
                "own build newer than published: " + s.detail);
        s = say(same, UpdateState.Phase.IDLE, false, false, true, null);
        check(s.detail.equals("いまの版（v0.6.32）が最新です。"), "latest");
        s = say(next, UpdateState.Phase.DOWNLOADING, false, false, true, null);
        check(s.detail.startsWith("42 / 110MB") && s.next == UpdateState.Next.CANCEL,
                "progress and stop");
        s = say(next, UpdateState.Phase.IDLE, true, true, false, null);
        check(s.next == UpdateState.Next.INSTALL && s.detail.contains("許可がまだオフ"),
                "permission still off");
        s = say(next, UpdateState.Phase.IDLE, false, false, true,
                UpdateProblem.wrongFile("違う。"));
        check(s.next == UpdateState.Next.CHECK && s.detail.contains("このまま使えます"),
                "wrong file is not downloaded again and again");
        s = UpdateState.of(null, false, null, UpdateState.Phase.IDLE, 0, false, false, true, null);
        check(s.next == UpdateState.Next.CHECK, "never asked");
    }

    static UpdateState say(Release r, UpdateState.Phase p, boolean ready, boolean opened,
            boolean allowed, UpdateProblem e) {
        return UpdateState.of("0.6.32", true, r, p, 42_000_000, ready, opened, allowed, e);
    }

    // ---- 通信 ----

    static void network() throws Exception {
        byte[] data = new byte[3_500_000];
        new Random(1).nextBytes(data);
        String info = json("v0.6.33", asset("boibo-kun-0.6.33-debug.apk", "uploaded",
                data.length, "\"sha256:" + hex(data) + "\"", APK));
        Web web = new Web().put(GitHub.LATEST, 200, info.getBytes("UTF-8"), null)
                .put(APK, 302, null, STORE).put(STORE, 200, data, null);
        GitHub hub = new GitHub(web);
        Release r = hub.latest();
        File to = File.createTempFile("update", ".part");
        to.deleteOnExit();
        List<Long> progress = new ArrayList<>();
        check(hub.download(r, to, progress::add, () -> false)
                && Arrays.equals(Files.readAllBytes(to.toPath()), data), "download");
        check(progress.size() == 3 && progress.get(0) >= 1_000_000
                && progress.get(2) <= data.length, "progress " + progress);
        check(web.asked.equals(Arrays.asList(GitHub.LATEST, APK, STORE)),
                "asked only what is needed: " + web.asked);
        check(web.sent.toString().equals("{User-Agent=boibo-kun}"),
                "nothing else is sent: " + web.sent);
        check(GitHub.matches(to, r), "saved file matches");
        Files.write(to.toPath(), new byte[data.length]);
        check(!GitHub.matches(to, r), "saved file changed");
        check(!GitHub.matches(new File(to.getPath() + ".none"), r), "saved file missing");

        check(!hub.download(r, to, d -> { }, () -> true), "stopped on the way");
        byte[] other = data.clone();
        other[2_000_000]++;
        web.put(STORE, 200, other, null);
        check(problem(() -> hub.download(r, to, d -> { }, () -> false)).contains("違いました"),
                "one byte differs");
        web.put(STORE, 200, Arrays.copyOf(data, 2_000_000), null);
        check(problem(() -> hub.download(r, to, d -> { }, () -> false))
                .contains("途中で切れました"), "cut on the way");
        web.put(STORE, 200, Arrays.copyOf(data, data.length + 1), null);
        check(problem(() -> hub.download(r, to, d -> { }, () -> false)).contains("違いました")
                && to.length() <= data.length, "longer than announced");
        check(problem(() -> hub.download(r, new File("/nowhere/x"), d -> { }, () -> false))
                .contains("保存できません"), "cannot save");

        // 行き先。GitHubの外、暗号化なし、回り続ける移動は止める
        for (String bad : new String[]{"https://example.com/a.apk",
                "http://release-assets.githubusercontent.com/a", "https://githubusercontent.com.evil.example/a",
                "https://evilgithubusercontent.com/a", "https://github.com@evil.example/a",
                "https://api.github.com:8443/a"}) {
            web.put(APK, 302, null, bad);
            int before = web.asked.size();
            check(problem(() -> hub.download(r, to, d -> { }, () -> false)).contains("止めました")
                    && web.asked.size() == before + 1, "does not go to " + bad);
        }
        web.put(APK, 302, null, APK);
        check(problem(() -> hub.download(r, to, d -> { }, () -> false)) != null, "endless moves");
        web.put(APK, 404, null, null);
        check(problem(() -> hub.download(r, to, d -> { }, () -> false))
                .contains("見つかりません"), "file removed");

        web.put(GitHub.LATEST, 404, null, null);
        check(hub.latest() == null, "nothing published");
        for (int code : new int[]{403, 429}) {
            web.put(GitHub.LATEST, code, null, null);
            check(problem(hub::latest).contains("混み合って"), "busy " + code);
        }
        for (int code : new int[]{304, 500, 503}) {
            web.put(GitHub.LATEST, code, null, null);
            check(problem(hub::latest).contains("番号 " + code), "error " + code);
        }
        web.put(GitHub.LATEST, 200, new byte[3_000_000], null);
        check(problem(hub::latest) != null, "too long reply");
        web.replies.clear();
        boolean io = false;
        try {
            hub.latest();
        } catch (UpdateProblem e) {
            throw e;
        } catch (IOException e) {
            io = true;
        }
        check(io, "no connection is an IOException");
    }
}
