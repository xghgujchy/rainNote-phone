package com.moji.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.io.IOException;

/**
 * 文件查看页：按类型分发
 *   md/text/docx/sheet/pptx/epub/html -> WebView + assets/web 渲染器
 *   pdf  -> PdfRenderer 原生逐页渲染
 *   image -> ImageView
 *   audio/video -> 系统媒体控件
 *   旧格式/未知 -> 说明 + 系统打开
 */
public class ViewerActivity extends Activity {

    private File file;
    private String kind;
    private NoteStore store;

    private TextView titleView;
    private TextView subView;
    private FrameLayout content;
    private WebView web;
    private Button btnRead;
    private Button btnConvert;
    private Button btnEdit;
    private Button btnShare;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean webReady = false;

    /* 格式转换（Word ↔ PDF）状态 */
    private WebView convWeb;
    private View savedContent;
    private boolean converting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_viewer);
        store = NoteStore.get(this);

        titleView = (TextView) findViewById(R.id.vTitle);
        subView = (TextView) findViewById(R.id.vSub);
        content = (FrameLayout) findViewById(R.id.vContent);
        btnRead = (Button) findViewById(R.id.vBtnRead);
        btnConvert = (Button) findViewById(R.id.vBtnConvert);
        btnEdit = (Button) findViewById(R.id.vBtnEdit);
        btnShare = (Button) findViewById(R.id.vBtnShare);

        String path = getIntent().getStringExtra("filePath");
        if (path == null) { finish(); return; }
        file = new File(path);
        if (!file.exists()) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        kind = FileTypes.kindOf(file.getName());

        titleView.setText(file.getName());
        subView.setText(FileTypes.labelOf(file.getName()) + " · " + TextUtil.fmtSize(file.length()));

        findViewById(R.id.vBtnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        btnShare.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shareFile(); }
        });

        // 「阅读」：小说阅读器风格（md / txt 等纯文本类）
        if (canReadMode()) {
            btnRead.setVisibility(View.VISIBLE);
            btnRead.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openReader(); }
            });
        } else {
            btnRead.setVisibility(View.GONE);
        }

        // 「编辑」仅对 md/文本 类可用
        if (FileTypes.isEditableText(file.getName())) {
            btnEdit.setVisibility(View.VISIBLE);
            btnEdit.setText("编辑");
            btnEdit.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent it = new Intent(ViewerActivity.this, NoteEditActivity.class);
                    it.putExtra("openFilePath", file.getAbsolutePath());
                    startActivity(it);
                }
            });
        } else if (kind.equals(FileTypes.DOCX) || kind.equals(FileTypes.SHEET)
                || kind.equals(FileTypes.PPTX) || kind.equals(FileTypes.EPUB)
                || kind.equals(FileTypes.TEXT)) {
            btnEdit.setVisibility(View.VISIBLE);
            btnEdit.setText("转笔记");
            btnEdit.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { convertToNote(); }
            });
        } else {
            btnEdit.setVisibility(View.GONE);
        }

        // 「转 PDF / 转 Word」：Word 文档与 PDF 双向转换
        btnConvert.setVisibility(View.GONE);
        if (kind.equals(FileTypes.DOCX)) {
            btnConvert.setVisibility(View.VISIBLE);
            btnConvert.setText("转 PDF");
            btnConvert.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { convertDocxToPdf(); }
            });
        } else if (kind.equals(FileTypes.PDF)) {
            btnConvert.setVisibility(View.VISIBLE);
            btnConvert.setText("转 Word");
            btnConvert.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { convertPdfToWord(); }
            });
        }

        // 更多操作
        btnShare.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { showActions(); return true; }
        });

        openByKind();
    }

    /* ------------------------ 阅读模式 ------------------------ */
    /** 可作为「阅读模式」打开：md 与文本类（html/svg 这类标记源码不适合当小说读，排除） */
    private boolean canReadMode() {
        if (kind.equals(FileTypes.MD)) { return true; }
        if (kind.equals(FileTypes.TEXT)) {
            String e = FileTypes.extOf(file.getName());
            return !(e.equals("html") || e.equals("htm") || e.equals("svg") || e.equals("svgz"));
        }
        return false;
    }

    private void openReader() {
        try {
            String text = NoteStore.readText(file);
            if (kind.equals(FileTypes.MD)) { text = ReaderActivity.markdownToPlain(text); }
            Intent it = new Intent(ViewerActivity.this, ReaderActivity.class);
            it.putExtra("text", text);
            it.putExtra("filePath", file.getAbsolutePath());
            it.putExtra("name", stripExt(file.getName()));
            startActivity(it);
        } catch (Exception e) {
            Toast.makeText(this, "无法进入阅读模式：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /* ------------------------ 分发 ------------------------ */
    private void openByKind() {
        if (kind.equals(FileTypes.PDF)) {
            openPdf();
        } else if (kind.equals(FileTypes.IMAGE)) {
            openImage();
        } else if (kind.equals(FileTypes.AUDIO) || kind.equals(FileTypes.VIDEO)) {
            openMedia();
        } else if (kind.equals(FileTypes.MD) || kind.equals(FileTypes.TEXT)
                || kind.equals(FileTypes.DOCX) || kind.equals(FileTypes.SHEET)
                || kind.equals(FileTypes.PPTX) || kind.equals(FileTypes.EPUB)) {
            openWeb();
        } else {
            showUnsupported();
        }
    }

    /* ------------------------ Web 渲染 ------------------------ */
    private void openWeb() {
        final AssetServer server = AssetServer.get(this);
        server.setCurrentFile(file);
        server.start();

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#F6F5F2"));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        web.getSettings().setLoadWithOverviewMode(true);
        web.getSettings().setUseWideViewPort(true);

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                webReady = true;
            }
            @Override public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                Toast.makeText(ViewerActivity.this, "加载失败：" + description, Toast.LENGTH_SHORT).show();
            }
        });

        content.removeAllViews();
        content.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final String ext = FileTypes.extOf(file.getName());
        final WebView wv = web;
        new Thread(new Runnable() {
            @Override public void run() {
                final int port = server.awaitPort(3000);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (wv == null) { return; }
                        if (port <= 0) {
                            showMessage("本地渲染服务启动失败，请重试或使用「分享」用其他应用打开。");
                            return;
                        }
                        String url = "http://127.0.0.1:" + port + "/web/viewer.html?kind=" + Uri.encode(kind)
                                + "&ext=" + Uri.encode(ext) + "&name=" + Uri.encode(file.getName());
                        wv.loadUrl(url);
                    }
                });
            }
        }, "moji-viewer-load").start();
    }

    /* ------------------------ PDF ------------------------ */
    private void openPdf() {
        final ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#E9E6E0"));
        scroll.setFillViewport(true);
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(10), dp(10), dp(20));
        scroll.addView(box, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.removeAllViews();
        content.addView(scroll);

        final int width = getResources().getDisplayMetrics().widthPixels - dp(20);
        final int maxPages = 60;
        final java.io.File target = file;
        new Thread(new Runnable() {
            @Override public void run() {
                ParcelFileDescriptor pfd = null;
                PdfRenderer renderer = null;
                try {
                    pfd = ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
                    renderer = new PdfRenderer(pfd);
                    final int count = renderer.getPageCount();
                    final int pages = Math.min(count, maxPages);
                    // 逐页渲染：每页完成后回主线程加入视图
                    for (int i = 0; i < pages; i++) {
                        PdfRenderer.Page page = renderer.openPage(i);
                        float ratio = (float) page.getHeight() / (float) page.getWidth();
                        final int h = Math.max(1, (int) (width * ratio));
                        final Bitmap bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888);
                        bmp.eraseColor(Color.WHITE);
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        page.close();
                        final int pageNo = i;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                if (isFinishing()) { bmp.recycle(); return; }
                                ImageView iv = new ImageView(ViewerActivity.this);
                                iv.setImageBitmap(bmp);
                                iv.setAdjustViewBounds(true);
                                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, h);
                                lp.bottomMargin = dp(10);
                                box.addView(iv, lp);
                                subView.setText(FileTypes.labelOf(target.getName()) + " · " + TextUtil.fmtSize(target.length())
                                        + " · " + (pageNo + 1) + "/" + count + " 页");
                            }
                        });
                    }
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (isFinishing()) { return; }
                            if (count > maxPages) {
                                TextView more = new TextView(ViewerActivity.this);
                                more.setText("（共 " + count + " 页，仅渲染前 " + maxPages + " 页）");
                                more.setTextColor(Color.parseColor("#57534E"));
                                more.setTextSize(12);
                                more.setGravity(Gravity.CENTER);
                                box.addView(more);
                            }
                            if (count == 0) { showMessage("PDF 没有页面或无法解析"); }
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            showMessage("无法渲染 PDF：" + e.getMessage() + "\n可点击「分享」用其他应用打开。");
                        }
                    });
                } finally {
                    try { if (renderer != null) { renderer.close(); } } catch (Exception e) { /* 忽略 */ }
                    try { if (pfd != null) { pfd.close(); } } catch (Exception e) { /* 忽略 */ }
                }
            }
        }, "moji-pdf-render").start();
    }

    /* ------------------------ 图片 ------------------------ */
    private void openImage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F6F5F2"));
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try {
            Bitmap bmp = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp == null) {
                showMessage("无法解码该图片");
                return;
            }
            iv.setImageBitmap(bmp);
        } catch (Exception e) {
            showMessage("图片加载失败：" + e.getMessage());
            return;
        }
        scroll.addView(iv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.removeAllViews();
        content.addView(scroll);
    }

    /* ------------------------ 音视频 ------------------------ */
    private void openMedia() {
        if (kind.equals(FileTypes.VIDEO)) {
            VideoView vv = new VideoView(this);
            MediaController mc = new MediaController(this);
            vv.setMediaController(mc);
            mc.setAnchorView(vv);
            vv.setVideoURI(Uri.fromFile(file));
            content.removeAllViews();
            content.addView(vv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            vv.start();
        } else {
            showMessage("正在用系统播放器播放音频…");
            try {
                Uri uri = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/" + relativeToFilesDir(file));
                Intent it = new Intent(Intent.ACTION_VIEW);
                it.setDataAndType(uri, FileTypes.mimeOf(file.getName()));
                it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(it);
            } catch (Exception e) {
                showMessage("没有可用的音频播放器，可点击「分享」尝试其他应用。");
            }
        }
    }

    /* ------------------------ 不支持的类型 ------------------------ */
    private void showUnsupported() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));
        TextView t = new TextView(this);
        t.setText("暂不支持在应用内直接预览该格式\n" + FileTypes.labelOf(file.getName()) + " · " + TextUtil.fmtSize(file.length()));
        t.setTextColor(Color.parseColor("#1C1B19"));
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        box.addView(t);

        TextView tip = new TextView(this);
        tip.setText("\n可以点击右上角「分享」选择其他应用打开\n（如 WPS Office、系统文档查看器等）");
        tip.setTextColor(Color.parseColor("#8A8580"));
        tip.setTextSize(13);
        tip.setGravity(Gravity.CENTER);
        box.addView(tip);

        Button btn = new Button(this);
        btn.setText("用其他应用打开");
        btn.setBackgroundResource(R.drawable.bg_primary);
        btn.setTextColor(Color.parseColor("#F7F3EA"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(20);
        box.addView(btn, lp);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openWithSystem(); }
        });

        content.removeAllViews();
        content.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showMessage(String msg) {
        ScrollView sv = new ScrollView(this);
        TextView t = new TextView(this);
        t.setText(msg);
        t.setTextColor(Color.parseColor("#57534E"));
        t.setTextSize(14);
        t.setPadding(dp(20), dp(20), dp(20), dp(20));
        sv.addView(t);
        content.removeAllViews();
        content.addView(sv);
    }

    /* ------------------------ 转为笔记 ------------------------ */
    private void convertToNote() {
        if (web == null || !webReady) {
            Toast.makeText(this, "预览尚未加载完成，请稍后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        // 静默读取原始字节并提取 Markdown（不依赖当前渲染结果）
        if (kind.equals(FileTypes.SHEET)) {
            web.evaluateJavascript("(function(){return window.__mojiSpreadsheetMarkdown().then(function(m){return m;}).catch(function(e){return 'ERR:'+e.message;});})()",
                    new android.webkit.ValueCallback<String>() {
                        @Override public void onReceiveValue(String value) { onExtracted(value); }
                    });
            return;
        }
        web.evaluateJavascript("(function(){return window.__mojiExtractMarkdown().then(function(m){return m===null?'':m;}).catch(function(e){return 'ERR:'+e.message;});})()",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) { onExtracted(value); }
                });
    }

    private void onExtracted(String value) {
        if (value == null) { value = "null"; }
        String md = decodeJsString(value).trim();
        if (md.startsWith("ERR:")) {
            Toast.makeText(this, "提取失败：" + md.substring(4), Toast.LENGTH_LONG).show();
            return;
        }
        if (md.length() == 0) {
            // 解密后仍为空，尝试使用已渲染 DOM
            if (web != null && webReady) {
                web.evaluateJavascript("(function(){try{return window.__mojiToMarkdown?window.__mojiToMarkdown():''}catch(e){return ''}})()",
                        new android.webkit.ValueCallback<String>() {
                            @Override public void onReceiveValue(String v) {
                                String fallback = decodeJsString(v).trim();
                                if (fallback.length() == 0) {
                                    Toast.makeText(ViewerActivity.this, "该文件没有可提取的文本内容", Toast.LENGTH_SHORT).show();
                                } else {
                                    createNoteFromMarkdown(fallback);
                                }
                            }
                        });
            } else {
                Toast.makeText(this, "该文件没有可提取的文本内容", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        createNoteFromMarkdown(md);
    }

    private void createNoteFromMarkdown(String md) {
        if (md == null || md.trim().length() == 0) {
            Toast.makeText(this, "该文件没有可提取的文本内容", Toast.LENGTH_SHORT).show();
            return;
        }
        String title = stripExt(file.getName());
        Note n = store.createNote(title, md);
        Toast.makeText(this, "已转为笔记：" + title, Toast.LENGTH_SHORT).show();
        openEditorFor(n);
    }

    private void openEditorFor(Note n) {
        Intent it = new Intent(this, NoteEditActivity.class);
        it.putExtra("noteId", n.id);
        startActivity(it);
        finish();
    }

    /** evaluateJavascript 返回的是 JSON 编码的 JS 字符串，简单解码 */
    private static String decodeJsString(String json) {
        if (json == null) { return ""; }
        String s = json.trim();
        if (s.equals("null")) { return ""; }
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (Exception e) { sb.append('u'); }
                        }
                        break;
                    default: sb.append(n); break;
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /* ------------------------ Word ↔ PDF 转换 ------------------------ */
    /** Word (.docx) → PDF：WebView 排版 → 系统打印适配器写入本地 PDF（失败回退纯文字排版） */
    private void convertDocxToPdf() {
        if (converting) { return; }
        startConvertPage("docx2pdf.html");
    }

    /** PDF → Word (.docx)：pdf.js 提取文字重组段落 → JSZip 生成 docx 回传保存 */
    private void convertPdfToWord() {
        if (converting) { return; }
        startConvertPage("pdf2docx.html");
    }

    private void startConvertPage(final String page) {
        converting = true;
        if (btnConvert != null) { btnConvert.setEnabled(false); }
        final AssetServer server = AssetServer.get(this);
        server.setCurrentFile(file);
        server.start();
        showConvertPage();
        final WebView wv = convWeb;
        wv.setWebViewClient(new WebViewClient() {
            @Override public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (converting) { onConvertError("页面加载失败：" + description); }
            }
        });
        new Thread(new Runnable() {
            @Override public void run() {
                final int port = server.awaitPort(3000);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (convWeb == null || !converting) { return; }
                        if (port <= 0) { onConvertError("本地渲染服务启动失败，请重试"); return; }
                        convWeb.loadUrl("http://127.0.0.1:" + port + "/web/" + page + "?name=" + Uri.encode(file.getName()));
                    }
                });
            }
        }, "moji-convert-load").start();
    }

    private void showConvertPage() {
        if (content.getChildCount() > 0) { savedContent = content.getChildAt(0); }
        content.removeAllViews();
        WebView wv = new WebView(this);
        wv.setBackgroundColor(Color.parseColor("#F6F5F2"));
        wv.getSettings().setJavaScriptEnabled(true);
        wv.getSettings().setDomStorageEnabled(true);
        wv.getSettings().setAllowFileAccess(false);
        wv.getSettings().setAllowContentAccess(false);
        wv.addJavascriptInterface(new ConvertBridge(), "MojiConvert");
        convWeb = wv;
        content.addView(wv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** 销毁转换页并把原来的查看视图放回去 */
    private void restoreViewerAfterConvert() {
        if (convWeb != null) {
            try {
                content.removeView(convWeb);
                convWeb.removeJavascriptInterface("MojiConvert");
                convWeb.loadUrl("about:blank");
                convWeb.destroy();
            } catch (Exception e) { /* 忽略 */ }
            convWeb = null;
        }
        content.removeAllViews();
        if (savedContent != null) {
            try {
                ViewGroup parent = (ViewGroup) savedContent.getParent();
                if (parent != null) { parent.removeView(savedContent); }
            } catch (Exception e) { /* 忽略 */ }
            content.addView(savedContent, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            savedContent = null;
        }
    }

    private class ConvertBridge {
        @JavascriptInterface
        public void onReady() {
            ui.post(new Runnable() { @Override public void run() { renderDocxFromPage(); } });
        }

        @JavascriptInterface
        public void onDocx(final String base64, final String baseName) {
            ui.post(new Runnable() { @Override public void run() { saveConvertedDocx(base64, baseName); } });
        }

        @JavascriptInterface
        public void onError(final String msg) {
            ui.post(new Runnable() { @Override public void run() { onConvertError(msg); } });
        }
    }

    /** 从转换页面取结构化模型（window.__mojiDocModel），在后台用 PdfDocument 绘制成 PDF */
    private void renderDocxFromPage() {
        final WebView wv = convWeb;
        if (wv == null) { return; }
        final File out;
        try {
            out = newExportFile(stripExt(file.getName()) + ".pdf");
        } catch (Exception e) {
            onConvertError("无法创建输出文件：" + e.getMessage());
            return;
        }
        wv.evaluateJavascript("(function(){try{return JSON.stringify(window.__mojiDocModel?window.__mojiDocModel():null)}catch(e){return ''}})()",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        final String json = decodeJsString(value);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                boolean ok = false;
                                try { ok = writeDocxModelPdf(json, out); } catch (Throwable t) { ok = false; }
                                final boolean success = ok;
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        if (success && out.length() > 600) { onConvertSuccess(out, "PDF"); }
                                        else { fallbackTextPdf(out, "文档排版失败"); }
                                    }
                                });
                            }
                        }, "moji-docx-pdf").start();
                    }
                });
    }

    /** 按结构化模型（标题/段落/列表/表格/图片/引用/代码块）用系统字体绘制多页 A4 PDF */
    private boolean writeDocxModelPdf(String json, File out) {
        if (json == null || json.trim().length() == 0) { return false; }
        PdfDocument pdf = new PdfDocument();
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONArray blocks = root.optJSONArray("blocks");
            if (blocks == null || blocks.length() == 0) { return false; }
            PdfCanvas pc = new PdfCanvas(pdf);
            for (int i = 0; i < blocks.length(); i++) {
                org.json.JSONObject b = blocks.optJSONObject(i);
                if (b == null) { continue; }
                String type = b.optString("t", "p");
                if ("h".equals(type)) {
                    int lvl = b.optInt("l", 1);
                    float size = lvl <= 1 ? 20f : (lvl == 2 ? 15.5f : (lvl == 3 ? 13.5f : 12f));
                    pc.drawText(b.optString("text", ""), size, true, 0xFF0F172A, lvl <= 2 ? 14f : 10f, 6f, 0f, 1.45f);
                } else if ("li".equals(type)) {
                    boolean ordered = b.optInt("o", 0) == 1;
                    String prefix;
                    if (ordered) { pc.orderedCount++; prefix = pc.orderedCount + ". "; }
                    else { pc.orderedCount = 0; prefix = "• "; }
                    pc.drawText(prefix + b.optString("text", ""), 11f, false, 0xFF1F2328, 2f, 4f, 14f, 1.6f);
                } else if ("table".equals(type)) {
                    pc.orderedCount = 0;
                    org.json.JSONArray rows = b.optJSONArray("rows");
                    if (rows != null) { pc.drawTable(rows); }
                } else if ("img".equals(type)) {
                    pc.orderedCount = 0;
                    pc.drawImage(b.optString("data", ""));
                } else if ("quote".equals(type)) {
                    pc.orderedCount = 0;
                    pc.drawQuote(b.optString("text", ""));
                } else if ("pre".equals(type)) {
                    pc.orderedCount = 0;
                    pc.drawPre(b.optString("text", ""));
                } else {
                    pc.orderedCount = 0;
                    pc.drawText(b.optString("text", ""), 11f, false, 0xFF1F2328, 2f, 7f, 0f, 1.65f);
                }
            }
            pc.finish();
            java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
            try {
                pdf.writeTo(fos);
            } finally {
                try { fos.close(); } catch (Exception e) { /* 忽略 */ }
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { pdf.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }

    /** A4 PDF 排版画布（PdfDocument + StaticLayout） */
    private class PdfCanvas {
        final PdfDocument pdf;
        final int pageW = 595, pageH = 842, margin = 42;
        final int contentW = pageW - margin * 2, contentH = pageH - margin * 2;
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        PdfDocument.Page page;
        Canvas canvas;
        float y;
        int pageNo = 1;
        int orderedCount = 0;

        PdfCanvas(PdfDocument pdf) {
            this.pdf = pdf;
            newPage();
        }

        void newPage() {
            if (page != null) { pdf.finishPage(page); }
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, pageNo++).create();
            page = pdf.startPage(info);
            canvas = page.getCanvas();
            y = margin;
        }

        void finish() {
            if (page != null) { pdf.finishPage(page); page = null; }
        }

        StaticLayout makeLayout(String text, float size, boolean bold, int color, float width, float lineMul, boolean mono) {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setTextSize(size);
            tp.setColor(color);
            tp.setTypeface(mono ? Typeface.MONOSPACE : (bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT));
            return StaticLayout.Builder.obtain(text, 0, text.length(), tp, Math.max(1, Math.round(width)))
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, lineMul)
                    .setIncludePad(false)
                    .build();
        }

        /** 绘制一个已排版块（自动分页；bgColor 非 0 时画浅色底） */
        void drawLayout(StaticLayout layout, float indent, float before, float after, int bgColor) {
            int lines = layout.getLineCount();
            if (lines <= 0) { return; }
            float minH = Math.min(layout.getHeight(), contentH);
            if (y + before + minH > pageH - margin && y > margin + 0.5f) {
                newPage();
            } else {
                y += before;
            }
            int line = 0;
            while (line < lines) {
                int start = line;
                float top = layout.getLineTop(start);
                float avail = pageH - margin - y;
                while (line < lines && layout.getLineBottom(line) - top <= avail) { line++; }
                if (line == start) {
                    if (y > margin + 0.5f) { newPage(); continue; }
                    line++; // 单行高于整页：画出来并前进
                }
                float bottom = layout.getLineBottom(line - 1);
                float chunkH = bottom - top;
                if (bgColor != 0) {
                    fill.setColor(bgColor);
                    canvas.drawRect(margin + indent - 4, y - 2, margin + contentW, y + chunkH + 2, fill);
                }
                canvas.save();
                canvas.translate(margin + indent, y - top);
                canvas.clipRect(0, top - 1, contentW, bottom + 1);
                layout.draw(canvas);
                canvas.restore();
                y += chunkH;
                if (line < lines) { newPage(); }
            }
            y += after;
        }

        void drawText(String text, float size, boolean bold, int color, float before, float after, float indent, float lineMul) {
            if (text == null || text.length() == 0) { return; }
            StaticLayout layout = makeLayout(text, size, bold, color, contentW - indent, lineMul, false);
            drawLayout(layout, indent, before, after, 0);
        }

        void drawQuote(String text) {
            if (text == null || text.length() == 0) { return; }
            StaticLayout layout = makeLayout(text, 10.5f, false, 0xFF334155, contentW - 18, 1.6f, false);
            drawLayout(layout, 12f, 4f, 8f, 0xFFF1F5FF);
        }

        void drawPre(String text) {
            if (text == null || text.length() == 0) { return; }
            StaticLayout layout = makeLayout(text, 9.5f, false, 0xFF1F2328, contentW - 18, 1.4f, true);
            drawLayout(layout, 10f, 4f, 8f, 0xFFF6F8FA);
        }

        void drawImage(String dataUrl) {
            if (dataUrl == null) { return; }
            try {
                int comma = dataUrl.indexOf(',');
                if (comma < 0) { return; }
                String head = dataUrl.substring(0, comma);
                if (head.indexOf("base64") < 0) { return; }
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp == null) { return; }
                float ratio = (float) bmp.getHeight() / Math.max(1, bmp.getWidth());
                float w = contentW;
                float h = w * ratio;
                float maxH = contentH - 8;
                if (h > maxH) {
                    h = maxH;
                    w = h / Math.max(0.0001f, ratio);
                }
                if (y + h + 8 > pageH - margin && y > margin + 0.5f) { newPage(); }
                float left = margin + (contentW - w) / 2f;
                canvas.drawBitmap(bmp, null, new RectF(left, y, left + w, y + h), bmpPaint);
                bmp.recycle();
                y += h + 8;
            } catch (Throwable t) { /* 跳过无法绘制的图片 */ }
        }

        void drawTable(org.json.JSONArray rows) {
            if (rows == null || rows.length() == 0) { return; }
            int cols = 0;
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONArray r = rows.optJSONArray(i);
                if (r != null) { cols = Math.max(cols, r.length()); }
            }
            if (cols == 0) { return; }
            float[] weights = new float[cols];
            for (int c = 0; c < cols; c++) { weights[c] = 4f; }
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONArray r = rows.optJSONArray(i);
                if (r == null) { continue; }
                for (int c = 0; c < r.length() && c < cols; c++) {
                    String t = r.optString(c, "");
                    weights[c] = Math.max(weights[c], Math.min(24f, 4f + t.length() * 0.8f));
                }
            }
            float total = 0;
            for (int c = 0; c < cols; c++) { total += weights[c]; }
            float[] colW = new float[cols];
            for (int c = 0; c < cols; c++) { colW[c] = contentW * weights[c] / total; }
            Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setStyle(Paint.Style.STROKE);
            line.setColor(0xFF9AA4B2);
            line.setStrokeWidth(0.8f);
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONArray r = rows.optJSONArray(i);
                if (r == null) { continue; }
                boolean header = i == 0;
                StaticLayout[] lays = new StaticLayout[cols];
                float rowH = 0;
                for (int c = 0; c < cols; c++) {
                    String t = r.optString(c, "");
                    if (t.length() == 0) { t = " "; }
                    lays[c] = makeLayout(t, 10f, header, 0xFF1F2328, Math.max(10, colW[c] - 8), 1.45f, false);
                    rowH = Math.max(rowH, lays[c].getHeight());
                }
                rowH += 8;
                if (y + rowH > pageH - margin && y > margin + 0.5f) { newPage(); }
                if (header) {
                    fill.setColor(0xFFEEF2F7);
                    canvas.drawRect(margin, y, margin + contentW, y + rowH, fill);
                }
                float x = margin;
                for (int c = 0; c < cols; c++) {
                    canvas.save();
                    canvas.translate(x + 4, y + 4);
                    canvas.clipRect(0, 0, colW[c] - 8, rowH - 8);
                    lays[c].draw(canvas);
                    canvas.restore();
                    canvas.drawRect(x, y, x + colW[c], y + rowH, line);
                    x += colW[c];
                }
                y += rowH + 6;
            }
            y += 4;
        }
    }

    /** 从转换页面取纯文字回退：用 PdfDocument + StaticLayout 排成 PDF */
    private void fallbackTextPdf(final File out, final String reason) {
        final WebView wv = convWeb;
        if (wv == null) { return; }
        wv.evaluateJavascript("(function(){try{return window.__mojiPlainText?window.__mojiPlainText():''}catch(e){return ''}})()",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        final String text = decodeJsString(value).trim();
                        if (text.length() == 0) {
                            onConvertError("生成 PDF 失败：" + reason);
                            return;
                        }
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final boolean ok = writeTextPdf(text, out);
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        if (ok && out.length() > 600) { onConvertSuccess(out, "PDF"); }
                                        else { onConvertError("生成 PDF 失败：" + reason); }
                                    }
                                });
                            }
                        }, "moji-text-pdf").start();
                    }
                });
    }

    /** 纯文字生成 A4 多页 PDF（不依赖 WebView 打印） */
    private boolean writeTextPdf(String text, File out) {
        PdfDocument pdf = new PdfDocument();
        try {
            final int pageW = 595, pageH = 842, margin = 42;
            final int contentW = pageW - margin * 2, contentH = pageH - margin * 2;
            TextPaint paint = new TextPaint();
            paint.setAntiAlias(true);
            paint.setTextSize(12f);
            paint.setColor(Color.BLACK);
            StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, contentW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, 1.4f)
                    .setIncludePad(false)
                    .build();
            int line = 0, pageNo = 1;
            final int totalLines = layout.getLineCount();
            while (line < totalLines) {
                int startLine = line;
                while (line < totalLines && layout.getLineBottom(line) - layout.getLineTop(startLine) <= contentH) {
                    line++;
                }
                if (line == startLine) { line++; } // 单行超高时也至少前进一行
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, pageNo++).create();
                PdfDocument.Page page = pdf.startPage(info);
                Canvas canvas = page.getCanvas();
                canvas.save();
                canvas.translate(margin, margin);
                canvas.clipRect(0, 0, contentW, contentH);
                canvas.translate(0, -layout.getLineTop(startLine));
                layout.draw(canvas);
                canvas.restore();
                pdf.finishPage(page);
            }
            java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
            try {
                pdf.writeTo(fos);
            } finally {
                try { fos.close(); } catch (Exception e) { /* 忽略 */ }
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { pdf.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }

    private void saveConvertedDocx(String base64, String baseName) {
        try {
            if (base64 == null || base64.length() == 0) { throw new IOException("转换结果为空"); }
            byte[] data = Base64.decode(base64, Base64.DEFAULT);
            if (data == null || data.length == 0) { throw new IOException("转换结果为空"); }
            String name = (baseName == null || baseName.trim().length() == 0) ? stripExt(file.getName()) : baseName.trim();
            File out = newExportFile(name + ".docx");
            NoteStore.writeBytes(out, data);
            onConvertSuccess(out, "Word 文档");
        } catch (Exception e) {
            onConvertError("保存 Word 文档失败：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private File newExportFile(String name) throws IOException {
        File dir = store.exportDir();
        if (!dir.exists() && !dir.mkdirs()) { throw new IOException("无法创建导出目录"); }
        String safe = NoteStore.sanitizeName(name == null || name.length() == 0 ? ("convert" + System.currentTimeMillis()) : name);
        File f = new File(dir, safe);
        String base = safe, ext = "";
        int dot = safe.lastIndexOf('.');
        if (dot > 0) { base = safe.substring(0, dot); ext = safe.substring(dot); }
        int idx = 1;
        while (f.exists()) { f = new File(dir, base + "_" + (idx++) + ext); }
        return f;
    }

    private void onConvertSuccess(final File out, final String label) {
        converting = false;
        if (btnConvert != null) { btnConvert.setEnabled(true); }
        restoreViewerAfterConvert();
        new AlertDialog.Builder(this)
                .setTitle("已生成 " + label)
                .setMessage("已保存到：\n" + out.getAbsolutePath())
                .setPositiveButton("打开", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { openConvertedFile(out); }
                })
                .setNeutralButton("分享", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { shareConvertedFile(out); }
                })
                .setNegativeButton("好", null)
                .show();
    }

    private void onConvertError(String msg) {
        if (!converting && convWeb == null) { return; } // 页面报错与桥接报错可能重复，只处理一次
        converting = false;
        if (btnConvert != null) { btnConvert.setEnabled(true); }
        restoreViewerAfterConvert();
        Toast.makeText(this, "转换失败：" + (msg == null ? "未知错误" : msg), Toast.LENGTH_LONG).show();
    }

    private void openConvertedFile(File f) {
        try {
            Uri uri = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/" + relativeToFilesDir(f));
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, FileTypes.mimeOf(f.getName()));
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(it);
        } catch (Exception e) {
            Toast.makeText(this, "没有可打开该文件的应用，已保存到：" + f.getAbsolutePath(), Toast.LENGTH_LONG).show();
        }
    }

    private void shareConvertedFile(File f) {
        try {
            Uri uri = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/" + relativeToFilesDir(f));
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType(FileTypes.mimeOf(f.getName()));
            it.putExtra(Intent.EXTRA_STREAM, uri);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            it.setClipData(ClipData.newUri(getContentResolver(), "rainNote", uri));
            startActivity(Intent.createChooser(it, "分享文件"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /* ------------------------ 分享 / 系统打开 ------------------------ */
    private void shareFile() {
        try {
            Uri uri = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/"
                    + relativeToFilesDir(file));
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType(FileTypes.mimeOf(file.getName()));
            it.putExtra(Intent.EXTRA_STREAM, uri);
            it.setType(FileTypes.mimeOf(file.getName()));
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            it.setClipData(ClipData.newUri(getContentResolver(), "rainNote", uri));
            startActivity(Intent.createChooser(it, "分享文件"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openWithSystem() {
        try {
            Uri uri = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/"
                    + relativeToFilesDir(file));
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, FileTypes.mimeOf(file.getName()));
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(it);
        } catch (Exception e) {
            Toast.makeText(this, "没有可打开该文件的应用", Toast.LENGTH_SHORT).show();
        }
    }

    private String relativeToFilesDir(File f) {
        try {
            String root = getFilesDir().getCanonicalPath();
            String p = f.getCanonicalPath();
            if (p.startsWith(root)) {
                String rel = p.substring(root.length());
                if (rel.startsWith(File.separator)) { rel = rel.substring(1); }
                return rel.replace(File.separatorChar, '/');
            }
        } catch (Exception e) { /* 忽略 */ }
        return f.getName();
    }

    private void showActions() {
        final boolean canSave = FileTypes.canConvertToNote(kind) || kind.equals(FileTypes.TEXT);
        final boolean canRead = canReadMode();
        java.util.List<String> list = new java.util.ArrayList<String>();
        if (canRead) { list.add("阅读模式"); }
        if (canSave) { list.add("另存为笔记"); }
        if (kind.equals(FileTypes.DOCX)) { list.add("转为 PDF"); }
        if (kind.equals(FileTypes.PDF)) { list.add("转为 Word"); }
        list.add("用其他应用打开");
        list.add("分享");
        list.add("详细信息");
        final String[] items = list.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(file.getName())
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String act = items[which];
                        if (act.equals("阅读模式")) { openReader(); return; }
                        if (act.equals("另存为笔记")) { convertToNote(); return; }
                        if (act.equals("转为 PDF")) { convertDocxToPdf(); return; }
                        if (act.equals("转为 Word")) { convertPdfToWord(); return; }
                        if (act.equals("用其他应用打开")) { openWithSystem(); return; }
                        if (act.equals("分享")) { shareFile(); return; }
                        new AlertDialog.Builder(ViewerActivity.this)
                                .setTitle("文件信息")
                                .setMessage("名称：" + file.getName() + "\n类型：" + FileTypes.labelOf(file.getName())
                                        + "\n大小：" + TextUtil.fmtSize(file.length())
                                        + "\n路径：" + file.getAbsolutePath())
                                .setPositiveButton("好", null)
                                .show();
                    }
                })
                .show();
    }

    /* ------------------------ 工具 ------------------------ */
    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    @Override
    protected void onDestroy() {
        if (convWeb != null) {
            try {
                content.removeView(convWeb);
                convWeb.removeJavascriptInterface("MojiConvert");
                convWeb.destroy();
            } catch (Exception e) { /* 忽略 */ }
            convWeb = null;
        }
        if (web != null) {
            try {
                content.removeAllViews();
                web.loadUrl("about:blank");
                web.destroy();
            } catch (Exception e) { /* 忽略 */ }
            web = null;
        }
        super.onDestroy();
    }
}
