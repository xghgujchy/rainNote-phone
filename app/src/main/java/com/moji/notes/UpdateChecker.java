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

    /** 惰性创建主线程 Handler（避免类加载时就依赖 Android 框架，方便在 JVM 上做下载逻辑测试） */
    private static Handler mainHandler() {
        return new Handler(Looper.getMainLooper());
    }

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
                mainHandler().post(new Runnable() { @Override public void run() { cb.onResult(info); } });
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

    /**
     * 下载加速镜像：直连 github.com → release-assets.githubusercontent.com 在部分网络下会被阻断，
     * 直连失败后按顺序换这些镜像重试（均为公开的 GitHub 文件加速服务，只做 302 或转发）。
     * 可用 RAINNOTE_MIRRORS 环境变量之外的常量修改；留空表示只用直连。
     */
    static String[] MIRRORS = new String[]{
            "https://ghproxy.net/",
            "https://gh-proxy.com/",
            "https://ghfast.top/"
    };

    private static String lastError = "";

    /** 最近一次下载失败的原因（friendly 文案），供界面显示 */
    public static String lastError() { return lastError == null ? "" : lastError; }

    /** 供「手动下载」使用：优先返回第一条镜像地址，没有可用镜像时原样返回 */
    public static String manualUrl(String url) {
        if (url == null || url.length() == 0) { return ""; }
        if (url.startsWith("https://github.com/") && MIRRORS.length > 0) {
            return viaMirror(MIRRORS[0], url);
        }
        return url;
    }

    /** 把下载地址包成镜像地址：镜像前缀 + 原始完整地址 */
    static String viaMirror(String mirror, String url) {
        if (mirror == null || mirror.length() == 0) { return url; }
        if (!mirror.endsWith("/")) { mirror = mirror + "/"; }
        return mirror + url;
    }

    /**
     * 带镜像重试的下载：依次尝试直连与各镜像，任何一次成功即返回 true。
     * 每次尝试都会清掉半成品（.part），避免残留文件被误判为成功。
     */
    public static boolean downloadWithFallback(String url, File target, long expectedSize, Progress cb) {
        java.util.List<String> urls = new java.util.ArrayList<String>();
        urls.add(url);
        if (url != null && (url.startsWith("https://github.com/") || url.startsWith("http://github.com/"))) {
            for (String m : MIRRORS) { urls.add(viaMirror(m, url)); }
        }
        // 优先保留"更能说明问题"的失败原因：数据校验失败(size/badapk) > HTTP 状态码 > 连接失败
        String best = "";
        for (int i = 0; i < urls.size(); i++) {
            if (i > 0 && cb != null) {
                // 通知界面已切换线路（got=0 表示重新开始）
                try { cb.onProgress(0, expectedSize); } catch (Exception e) { /* ignore */ }
            }
            String err = downloadOne(urls.get(i), target, expectedSize, cb, i == 0 ? 12000 : 8000);
            if (err == null) {
                lastError = "";
                return true;
            }
            if (best.length() == 0) { best = err; continue; }
            int rankNew = errRank(best);
            int rankCur = errRank(err);
            if (rankCur > rankNew) { best = err; }
        }
        lastError = describeFailure(best, urls.size());
        return false;
    }

    /** 失败原因的"信息量"排序：数字越大越优先展示 */
    private static int errRank(String err) {
        if (err == null) { return 0; }
        if (err.startsWith("size:") || err.startsWith("badapk")) { return 4; }
        if (err.startsWith("http:")) { return 3; }
        if (err.startsWith("empty")) { return 2; }
        return 1; // conn:...
    }

    /** 兼容旧调用：只走直连，但底层同样带上失败原因 */
    public static boolean download(String url, File target, long expectedSize, Progress cb) {
        String err = downloadOne(url, target, expectedSize, cb, 12000);
        if (err == null) { lastError = ""; return true; }
        lastError = describeFailure(err, 1);
        return false;
    }

    private static String describeFailure(String err, int attempts) {
        if (err == null) { return ""; }
        if (err.startsWith("conn:")) {
            return attempts > 1
                    ? "网络无法连接 GitHub 文件服务器（已尝试直连与 " + (attempts - 1) + " 个镜像），请切换网络后重试，或到发布页手动下载"
                    : "网络无法连接 GitHub 文件服务器，请切换网络后重试，或到发布页手动下载";
        }
        if (err.startsWith("http:")) {
            return "下载失败（服务器返回" + err.substring(5) + "），请稍后重试或到发布页手动下载";
        }
        if (err.startsWith("empty:")) { return "下载得到的安装包为空，请稍后重试"; }
        if (err.startsWith("badapk:")) { return "下载的文件不是有效的 APK（可能被网络劫持或镜像返回了错误页面），请重试或到发布页手动下载"; }
        if (err.startsWith("size:")) { return "下载不完整（" + err.substring(5) + "），请检查网络后重试"; }
        return "下载失败，请检查网络后重试";
    }

    /**
     * 单次下载尝试（跟随最多 3 次重定向）。
     * 成功返回 null；失败返回 "conn:..." / "http:404" / "empty" / "size:got/total" 等原因。
     */
    private static String downloadOne(String url, File target, long expectedSize, Progress cb, int connectTimeout) {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        File tmp = new File(target.getAbsolutePath() + ".part");
        try {
            URL u = new URL(url);
            int code = -1;
            for (int redirect = 0; redirect < 4; redirect++) {
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(connectTimeout);
                conn.setReadTimeout(45000);
                conn.setRequestProperty("User-Agent", "rainNote-Updater");
                conn.setRequestProperty("Accept", "application/octet-stream,*/*");
                code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null) { return "http:redirect"; }
                    u = new URL(loc);
                    continue;
                }
                break;
            }
            if (code != 200) { return "http:" + code; }
            long total = conn.getContentLength();
            if (total <= 0) { total = expectedSize; }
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
            if (got <= 0) { tmp.delete(); return "empty"; }
            // 完整性校验：GitHub 会给准确长度；镜像若截断这里能发现
            long expect = expectedSize > 0 ? expectedSize : total;
            if (expect > 0 && got != expect) {
                tmp.delete();
                return "size:" + got + "/" + expect;
            }
            // APK 头校验：本地文件头应为 "PK"
            if (!looksLikeApk(tmp)) { tmp.delete(); return "badapk"; }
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
            return target.exists() && target.length() > 0 ? null : "empty";
        } catch (Exception e) {
            // 连接类异常（DNS / 超时 / TLS 握手失败 / 连接重置）
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            return "conn:" + m;
        } finally {
            try { if (in != null) { in.close(); } } catch (Exception e) { /* ignore */ }
            try { if (out != null) { out.close(); } } catch (Exception e) { /* ignore */ }
            if (conn != null) { try { conn.disconnect(); } catch (Exception e) { /* ignore */ } }
        }
    }

    private static boolean looksLikeApk(File f) {
        java.io.FileInputStream fis = null;
        try {
            fis = new java.io.FileInputStream(f);
            byte[] b = new byte[4];
            int n = fis.read(b);
            return n >= 2 && b[0] == 'P' && b[1] == 'K';
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fis != null) { fis.close(); } } catch (Exception e) { /* ignore */ }
        }
    }
}
