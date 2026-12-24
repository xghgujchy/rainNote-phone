package com.moji.notes;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;

/**
 * 阅读模式（小说阅读器风格）：全屏沉浸 + 舒适排版 + 主题 / 字号 / 行距 / 缩进 + 进度记忆。
 * 入口参数（二选一）：
 *   filePath  本地文本类文件（md / txt 等）——自动解码 UTF-8 / GBK / UTF-16，Markdown 去标记后纯文本阅读
 *   text      直接传入的纯文本正文（笔记正文、富文本抽取后的纯文本）
 * 可选：name 标题
 */
public class ReaderActivity extends Activity {

    private static final String URL_BASE = "http://127.0.0.1:";

    private FrameLayout root;
    private WebView web;
    private String docTitle = "";
    private volatile String contentText = null;
    private volatile boolean closed = false;

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 沉浸式状态栏
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);

        String filePath = getIntent().getStringExtra("filePath");
        String text = getIntent().getStringExtra("text");
        String name = getIntent().getStringExtra("name");

        if (filePath != null && filePath.length() > 0) {
            File f = new File(filePath);
            if (!f.exists()) {
                Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            if (name == null || name.length() == 0) { name = stripExt(f.getName()); }
            try {
                String raw = NoteStore.readText(f);
                String ext = FileTypes.extOf(f.getName());
                if ("md".equals(ext) || "markdown".equals(ext) || "mdown".equals(ext)) {
                    contentText = markdownToPlain(raw);
                } else {
                    contentText = raw;
                }
            } catch (Exception e) {
                contentText = "";
            }
        } else if (text != null) {
            contentText = text;
        } else {
            Toast.makeText(this, "没有可阅读的内容", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        docTitle = name == null ? "" : name;

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F1E9D8"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#F1E9D8"));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setBuiltInZoomControls(false);
        web.getSettings().setSupportZoom(false);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "MojiReader");

        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        final AssetServer server = AssetServer.get(this);
        server.setCurrentFile(filePath != null ? new File(filePath) : null);
        server.setReaderText(contentText == null ? "" : contentText);
        server.start();

        final WebView wv = web;
        final String titleParam = UriEncode(docTitle);
        final String fileKey = filePath != null ? UriEncode(new File(filePath).getName()) : ("note:" + UriEncode(docTitle));
        new Thread(new Runnable() {
            @Override public void run() {
                final int port = server.awaitPort(3000);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (closed || isFinishing()) { return; }
                        if (port <= 0) {
                            Toast.makeText(ReaderActivity.this, "阅读服务启动失败，请重试", Toast.LENGTH_SHORT).show();
                            finish();
                            return;
                        }
                        String url = URL_BASE + port + "/web/reader.html?file=" + fileKey
                                + "&name=" + titleParam + "&restore=1";
                        wv.loadUrl(url);
                    }
                });
            }
        }, "moji-reader-load").start();
    }

    private final class Bridge {
        @JavascriptInterface
        public void onReady() { /* 页面就绪，可留作扩展 */ }

        @JavascriptInterface
        public void onProgress(final int pct) { /* 进度由页面自行保存，原生端可留作扩展 */ }

        @JavascriptInterface
        public void onClose() {
            ui.post(new Runnable() {
                @Override public void run() {
                    closed = true;
                    finish();
                }
            });
        }
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String UriEncode(String s) {
        if (s == null) { return ""; }
        try { return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }

    /**
     * Markdown → 阅读用纯文本：
     * 保留章节标题（单独成行），去掉代码围栏、行内标记、链接地址、图片语法等。
     */
    static String markdownToPlain(String md) {
        if (md == null) { return ""; }
        String s = md.replace("\r\n", "\n").replace("\r", "\n");
        // 先用占位符保护代码块内容
        StringBuilder sb = new StringBuilder();
        boolean inCode = false;
        String[] lines = s.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inCode = !inCode;
                continue;
            }
            if (inCode) {
                // 代码块原样保留（缩进感）
                sb.append(line).append('\n');
                continue;
            }
            line = line.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "");
            line = line.replaceAll("(?m)^\\s{0,3}>\\s?", "");
            line = line.replaceAll("(?m)^\\s*[-*+]\\s+\\[[ xX]\\]\\s+", "☐ ");
            line = line.replaceAll("(?m)^\\s*[-*+]\\s+\\[[xX]\\]\\s+", "☑ ");
            line = line.replaceAll("(?m)^\\s*[-*+]\\s+", "· ");
            line = line.replaceAll("(?m)^\\s*\\d+\\.\\s+", "");
            // 行内：链接 / 图片 / 强调 / 行内代码
            line = line.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
            line = line.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
            line = line.replaceAll("`([^`]*)`", "$1");
            line = line.replaceAll("(\\*\\*|__)(.*?)\\1", "$2");
            line = line.replaceAll("(?<![*\\w])\\*(?!\\s)([^*]+)\\*", "$1");
            line = line.replaceAll("~~(.*?)~~", "$1");
            line = line.replaceAll("(?m)^\\s*([-*_]){3,}\\s*$", "");
            // 表格分隔行去掉
            if (line.matches("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")) { continue; }
            line = line.replace("|", " ");
            sb.append(line).append('\n');
        }
        String out = sb.toString();
        out = out.replaceAll("\n{3,}", "\n\n");
        return out.trim();
    }

    @Override
    protected void onDestroy() {
        closed = true;
        if (web != null) {
            try {
                root.removeAllViews();
                web.loadUrl("about:blank");
                web.destroy();
            } catch (Exception e) { /* 忽略 */ }
            web = null;
        }
        super.onDestroy();
    }
}
