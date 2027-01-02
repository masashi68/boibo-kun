package jp.boibokun.tts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHubで公開されている、いちばん新しい版（Release）。
 * 下書きと「Pre-release」は、GitHubが最新の版として返さないので入らない。
 */
final class Release {
    static final String PAGES = "https://github.com/masashi68/boibo-kun/releases";
    /** ファイルはこの場所のものだけを使う。 */
    private static final String FILES = PAGES + "/download/";
    private static final Pattern TAG = Pattern.compile("v?(\\d{1,6}(?:\\.\\d{1,6}){1,3})");
    private static final Pattern VERSION = Pattern.compile("\\d{1,6}(?:\\.\\d{1,6}){1,3}");

    final String tag;
    /** 「0.6.33」の形。 */
    final String version;
    /** APKの場所。まだ付いていない、または1つに決まらなければ空。 */
    final String apkUrl;
    final long bytes;
    /** GitHubが計算したSHA-256（小文字の16進64文字）。無ければ空。 */
    final String sha256;

    Release(String tag, String apkUrl, long bytes, String sha256) {
        this.tag = tag;
        this.version = tag.startsWith("v") ? tag.substring(1) : tag;
        this.apkUrl = apkUrl;
        this.bytes = bytes;
        this.sha256 = sha256;
    }

    /** GitHubの返事を読む。版の番号を読み取れなければ UpdateProblem。 */
    static Release parse(String json) throws UpdateProblem {
        try {
            JSONObject all = new JSONObject(json);
            String tag = all.getString("tag_name");
            if (!TAG.matcher(tag).matches()) {
                throw new UpdateProblem("公開されている版の番号を読み取れませんでした（"
                        + tag.substring(0, Math.min(20, tag.length())) + "）。");
            }
            JSONArray assets = all.getJSONArray("assets");
            JSONObject apk = null;
            int apks = 0;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.getString("name").endsWith(".apk")
                        && "uploaded".equals(a.optString("state"))) {
                    apk = a;
                    apks++;
                }
            }
            if (apks != 1 || !apk.getString("browser_download_url").startsWith(FILES)
                    || apk.getLong("size") <= 0) {
                return new Release(tag, "", 0, "");
            }
            // 古いReleaseには digest が無い（null）
            Matcher digest = Pattern.compile("sha256:([0-9a-f]{64})")
                    .matcher(apk.optString("digest"));
            return new Release(tag, apk.getString("browser_download_url"),
                    apk.getLong("size"), digest.matches() ? digest.group(1) : "");
        } catch (JSONException e) {
            throw new UpdateProblem("GitHubの返事を読み取れませんでした。");
        }
    }

    boolean hasApk() {
        return !apkUrl.isEmpty();
    }

    /** この版の変更点とファイルが載っているページ。 */
    String page() {
        return PAGES + "/tag/" + tag;
    }

    /**
     * いまの版より新しいか。数字ごとに比べる（0.6.9 より 0.6.10 が新しい）。
     * 番号として読めないものは、勧めないよう false にする。
     */
    boolean isNewerThan(String current) {
        return compare(version, current) > 0;
    }

    /** a が新しければ正、同じなら0、古い・比べられないなら負。 */
    static int compare(String a, String b) {
        if (a == null || b == null || !VERSION.matcher(a).matches()
                || !VERSION.matcher(b).matches()) return -1;
        int[] x = numbers(a);
        int[] y = numbers(b);
        for (int i = 0; i < x.length; i++) {
            if (x[i] != y[i]) return x[i] < y[i] ? -1 : 1;
        }
        return 0;
    }

    private static int[] numbers(String version) {
        int[] out = new int[4];
        String[] parts = version.split("\\.");
        for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i]);
        return out;
    }
}
