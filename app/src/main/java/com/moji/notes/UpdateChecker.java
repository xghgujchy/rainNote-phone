package com.moji.notes;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 软件更新检查（GitHub Releases，公开仓库无需登录）
 *   检查：GET https://api.github.com/repos/<owner>/<repo>/releases/latest
 *   下载：Release 附件里的 rainNote-phone-v<版本>.apk（也可用任意 *.apk 附件）
 * 结果通过 Handler 回到主线程。
 */
public class UpdateChecker {

    public static final String OWNER = "xghgujchy";
    public static final String REPO = "rainNote-phone";

    public interface Callback {
        /** ok=false 时 info.error 有原因 */
        void onResult(Result info);
    }

    public static class Result {
        public boolean ok;
        public String current = "";
        public String latest = "";
        public boolean hasUpdate;
        public String notes = "";
        public String htmlUrl = "";
        public String assetName = "";
        public String assetUrl = "";
        public long assetSize = 0;
        public String publishedAt = "";
        public String error = "";
        public String message = "";
    }

    private static final Handler main = new Handler(Looper.getMainLooper());

    public static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "1.0.0" : pi.versionName;
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    /* ------------------------ 版本比较 ------------------------ */
    static int[] parseVersion(String v) {
        if (v == null) { return new int[]{0, 0, 0}; }
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) { s = s.substring(1); }
        String[] parts = s.split("[^0-9]+");
        int[] out = new int[]{0, 0, 0};
        int idx = 0;
        for (String p : parts) {
            if (p.length() == 0) { continue; }
            if (idx >= 3) { break; }
            try { out[idx] = Integer.parseInt(p); } catch (Exception e) { out[idx] = 0; }
            idx++;
        }
        return out;
    }

    /** a>b 返回 1，a<b 返回 -1，相等 0 */
    public static int compareVersions(String a, String b) {
        int[] pa = parseVersion(a), pb = parseVersion(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) { return pa[i] > pb[i] ? 1 : -1; }
        }
        return 0;
    }

    public static boolean isNewer(String remote, String current) {
        return compareVersions(remote, current) > 0;
    }

    /* ------------------------ 检查更新 ------------------------ */
    public static void check(final Context ctx, final Callback cb) {
        final Result base = new Result();
        base.current = currentVersion(ctx);
        new Thread(new Runnable() {
            @Override public void run() {
                final Result info = doCheck(base);
                main.post(new Runnable() { @Override public void run() { cb.onResult(info); } });
            }
        }, "rainNote-update-check").start();
    }

    private static Result doCheck(Result info) {
        HttpURLConnection conn = null;
        try {
            String api = "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases/latest";
            String body = httpGet(api, "application/vnd.github+json", 15000);
            JSONObject rel = null;
            if (body != null) {
                rel = new JSONObject(body);
            }
            if (rel == null) {
                // 没有正式 latest 时取 releases 列表第一个非草稿
                String listBody = httpGet("https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases?per_page=5", "application/vnd.github+json", 15000);
                if (listBody != null) {
                    JSONArray arr = new JSONArray(listBody);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null && !o.optBoolean("draft", false)) { rel = o; break; }
                    }
                }
            }
            info.ok = true;
            if (rel == null) {
                info.message = "仓库还没有发布任何版本";
                return info;
            }
            String tag = rel.optString("tag_name", "");
            if (tag.length() == 0) { tag = rel.optString("name", ""); }
            info.latest = tag.trim();
            info.notes = rel.optString("body", "").trim();
            info.htmlUrl = rel.optString("html_url", "");
            info.publishedAt = rel.optString("published_at", "");
            info.hasUpdate = isNewer(info.latest, info.current);

            JSONArray assets = rel.optJSONArray("assets");
            if (assets != null) {
                JSONObject apk = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) { continue; }
                    String name = a.optString("name", "");
                    if (name.startsWith("rainNote-phone") && name.toLowerCase(Locale.ROOT).endsWith(".apk")) { apk = a; break; }
                    if (apk == null && name.toLowerCase(Locale.ROOT).endsWith(".apk")) { apk = a; }
                }
                if (apk != null) {
                    info.assetName = apk.optString("name", "");
                    info.assetUrl = apk.optString("browser_download_url", "");
                    info.assetSize = apk.optLong("size", 0);
                }
            }
            if (info.hasUpdate && info.assetUrl.length() == 0) {
                info.message = "新版本没有提供 APK 附件，请到发布页手动下载";
            } else if (!info.hasUpdate) {
                info.message = "已经是最新版本";
            }
            return info;
        } catch (Exception e) {
            info.ok = false;
            info.error = friendly(e);
            return info;
        } finally {
            if (conn != null) { try { conn.disconnect(); } catch (Exception e) { /* ignore */ } }
        }
    }

    private static String friendly(Exception e) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        if (m.contains("Unable to resolve host") || m.contains("UnknownHost") || m.contains("timeout") || m.contains("timed out")) {
            return "网络连接失败，请检查网络后重试";
        }
        return "检查失败：" + m;
    }

    private static String httpGet(String url, String accept, int timeoutMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            for (int redirect = 0; redirect < 4; redirect++) {
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setRequestProperty("User-Agent", "rainNote-Updater");
                conn.setRequestProperty("Accept", accept);
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null) { break; }
                    u = new URL(loc);
                    continue;
                }
                if (code == 404) { return null; }
                if (code != 200) { throw new Exception("HTTP " + code); }
                InputStream in = conn.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
                in.close();
                return new String(bos.toByteArray(), "UTF-8");
            }
            return null;
        } finally {
            if (conn != null) { try { conn.disconnect(); } catch (Exception e) { /* ignore */ } }
        }
    }

    /* ------------------------ 下载 APK ------------------------ */
    public interface Progress {
        void onProgress(long got, long total);
    }

    /** 同步下载到 file；返回 true 成功 */
    public static boolean download(String url, File target, long expectedSize, Progress cb) {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            URL u = new URL(url);
            for (int redirect = 0; redirect < 4; redirect++) {
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "rainNote-Updater");
                conn.setRequestProperty("Accept", "application/octet-stream");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null) { return false; }
                    u = new URL(loc);
                    continue;
                }
                if (code != 200) { return false; }
                break;
            }
            long total = conn.getContentLength();
            if (total <= 0) { total = expectedSize; }
            File tmp = new File(target.getAbsolutePath() + ".part");
            if (tmp.exists()) { tmp.delete(); }
            in = conn.getInputStream();
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[16384];
            long got = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
                if (cb != null) { cb.onProgress(got, total); }
            }
            out.flush();
            out.close();
            out = null;
            if (target.exists()) { target.delete(); }
            if (!tmp.renameTo(target)) {
                // 重命名失败时退回复制
                FileOutputStream fo = new FileOutputStream(target);
                java.io.FileInputStream fi = new java.io.FileInputStream(tmp);
                byte[] b2 = new byte[16384];
                int k;
                while ((k = fi.read(b2)) > 0) { fo.write(b2, 0, k); }
                fo.close(); fi.close();
                tmp.delete();
            }
            return target.exists() && target.length() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (in != null) { in.close(); } } catch (Exception e) { /* ignore */ }
            try { if (out != null) { out.close(); } } catch (Exception e) { /* ignore */ }
            if (conn != null) { try { conn.disconnect(); } catch (Exception e) { /* ignore */ } }
        }
    }
}
