package com.moji.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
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
    private Button btnEdit;
    private Button btnShare;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean webReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_viewer);
        store = NoteStore.get(this);

        titleView = (TextView) findViewById(R.id.vTitle);
        subView = (TextView) findViewById(R.id.vSub);
        content = (FrameLayout) findViewById(R.id.vContent);
        btnRead = (Button) findViewById(R.id.vBtnRead);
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
