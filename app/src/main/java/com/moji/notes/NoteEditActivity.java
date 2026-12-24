package com.moji.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * 笔记编辑页：Markdown 文本 + 实时预览 + 工具栏；富文本页面使用 WebView 富文本编辑器
 * 入口参数：
 *   noteId       已有笔记
 *   openFilePath 从外部打开的文本文件（另存为新笔记）
 *   format       新建时的格式："md"（默认）或 "html"（富文本）
 *   notebookId / sectionId 新建页面的归属
 */
public class NoteEditActivity extends Activity implements RichEditorBridge.Host {

    private static final int REQ_GUIDE = 2001;
    private static final int REQ_PICK_IMAGE = 2002;

    private NoteStore store;
    private Note note;          // 已有笔记（null 表示新建）
    private File openFile;      // 外部打开的文件
    private String initialTitle = "";
    private String initialContent = "";
    private String newFormat = "md";
    private String newNotebookId = null;
    private String newSectionId = null;

    private EditText titleInput;
    private EditText contentInput;
    private TextView statusView;
    private TextView statView;
    private WebView previewWeb;
    private ScrollView previewScroll;
    private boolean previewMode = false;
    private boolean previewReady = false;
    private boolean dirty = false;
    private boolean loading = true;
    private boolean skippedSave = false;

    /* ---- 富文本模式 ---- */
    private boolean richMode = false;
    private WebView richWeb;
    private RichEditorBridge richBridge;
    private String richHtml = null;       // 最近一次从页面同步到的 HTML（null 表示未同步）
    private int richWords = 0;
    private boolean suppressTitleEvent = false;
    private String pendingImageAction = null; // "rich"（富文本）或 "md"（Markdown）

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable previewRunner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_editor);
        store = NoteStore.get(this);

        titleInput = (EditText) findViewById(R.id.edTitle);
        contentInput = (EditText) findViewById(R.id.edInput);
        statusView = (TextView) findViewById(R.id.edStatus);
        statView = (TextView) findViewById(R.id.edStat);
        previewWeb = (WebView) findViewById(R.id.previewWeb);
        previewScroll = (ScrollView) findViewById(R.id.previewScroll);
        richWeb = (WebView) findViewById(R.id.richWeb);

        if (previewWeb != null) { previewWeb.setVisibility(View.GONE); }
        if (richWeb != null) { richWeb.setVisibility(View.GONE); }

        // 初始化参数
        String noteId = getIntent().getStringExtra("noteId");
        String path = getIntent().getStringExtra("openFilePath");
        String fmt = getIntent().getStringExtra("format");
        newNotebookId = getIntent().getStringExtra("notebookId");
        newSectionId = getIntent().getStringExtra("sectionId");
        if (fmt != null && fmt.equals("html")) { newFormat = "html"; }
        if (noteId != null && noteId.length() > 0) {
            note = store.getNote(noteId);
            if (note != null) {
                initialTitle = note.title;
                initialContent = store.readNoteContent(note);
                if ("html".equals(note.format)) { newFormat = "html"; }
            }
        } else if (path != null && path.length() > 0) {
            openFile = new File(path);
            if (openFile.exists()) {
                initialTitle = stripExt(openFile.getName());
                try { initialContent = NoteStore.readText(openFile); } catch (Exception e) { initialContent = ""; }
            }
        }
        richMode = "html".equals(newFormat);

        titleInput.setText(initialTitle);
        contentInput.setText(initialContent);
        updateHeader();

        // 按钮
        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        findViewById(R.id.btnSave).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (richMode) { askRichSave(); return; }
                if (saveNote(true)) { Toast.makeText(NoteEditActivity.this, "已保存", Toast.LENGTH_SHORT).show(); }
            }
        });
        findViewById(R.id.btnToggleView).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (richMode) { richExec("window.MojiRichEditor && window.MojiRichEditor.setPreview(!document.body.classList.contains('previewing'))"); return; }
                togglePreview();
            }
        });
        findViewById(R.id.btnMore).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoreMenu(); }
        });
        findViewById(R.id.btnGuide).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (richMode) {
                    Toast.makeText(NoteEditActivity.this, "富文本页面无需 Markdown 语法，直接使用工具栏即可", Toast.LENGTH_SHORT).show();
                    return;
                }
                openGuide();
            }
        });

        buildToolbar();
        applyModeUi();

        titleInput.addTextChangedListener(new SimpleWatcher() {
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (loading || suppressTitleEvent) { return; }
                dirty = true;
                updateStat();
            }
        });
        contentInput.addTextChangedListener(new SimpleWatcher() {
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (loading) { return; }
                dirty = true;
                updateStat();
                schedulePreview();
            }
        });

        loading = false;

        if (richMode) {
            setupRichEditor();
        } else {
            updateStat();
            // 新建时自动聚焦内容
            if (note == null && openFile == null) { titleInput.requestFocus(); }
        }
    }

    private static abstract class SimpleWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
        @Override public void afterTextChanged(Editable s) { }
    }

    /* ------------------------ 模式切换 UI ------------------------ */
    private void applyModeUi() {
        View toolScroll = findViewById(R.id.toolScroll);
        if (richMode) {
            contentInput.setVisibility(View.GONE);
            previewScroll.setVisibility(View.GONE);
            if (previewWeb != null) { previewWeb.setVisibility(View.GONE); }
            if (toolScroll != null) { toolScroll.setVisibility(View.GONE); }
            if (richWeb != null) { richWeb.setVisibility(View.VISIBLE); }
            ((ImageButton) findViewById(R.id.btnToggleView)).setImageResource(R.drawable.ic_eye);
        } else {
            contentInput.setVisibility(View.VISIBLE);
            if (toolScroll != null) { toolScroll.setVisibility(View.VISIBLE); }
            if (richWeb != null) { richWeb.setVisibility(View.GONE); }
        }
    }

    private void updateHeader() {
        if (note != null) {
            statusView.setText(note.title + " · " + TimeUtil.fmt(note.updatedAt));
        } else if (openFile != null) {
            statusView.setText("另存为笔记 · " + openFile.getName());
        } else {
            statusView.setText(richMode ? "新建富文本页面" : "新建笔记");
        }
    }

    private void updateStat() {
        if (richMode) {
            statView.setText(richWords + " 字 · 富文本" + (dirty ? " · 未保存" : ""));
            return;
        }
        String t = contentInput.getText().toString();
        int words = t.replaceAll("\\s+", "").length();
        int lines = t.length() == 0 ? 0 : t.split("\n", -1).length;
        statView.setText(words + " 字 · " + lines + " 行" + (dirty ? " · 未保存" : ""));
    }

    /* ------------------------ 富文本模式 ------------------------ */
    @SuppressWarnings("SetJavaScriptEnabled")
    private void setupRichEditor() {
        if (richWeb == null) { return; }
        richWeb.setBackgroundColor(Color.WHITE);
        richWeb.getSettings().setJavaScriptEnabled(true);
        richWeb.getSettings().setDomStorageEnabled(true);
        richWeb.getSettings().setAllowFileAccess(false);
        richWeb.getSettings().setAllowContentAccess(false);
        richWeb.getSettings().setTextZoom(100);
        richWeb.setWebViewClient(new WebViewClient());
        richBridge = new RichEditorBridge(this, this);
        richBridge.setInitial(normalizeRichInitial(initialContent, initialTitle), initialTitle);
        richWeb.addJavascriptInterface(richBridge, "mojiRich");

        final String url = AssetServer.get(this).baseUrl() + "/web/rich.html";
        if (AssetServer.get(this).getPort() > 0) {
            richWeb.loadUrl(url);
        } else {
            new Thread(new Runnable() {
                @Override public void run() {
                    final int p = AssetServer.get(NoteEditActivity.this).awaitPort(3000);
                    if (p <= 0) { return; }
                    handler.post(new Runnable() {
                        @Override public void run() {
                            try { richWeb.loadUrl("http://127.0.0.1:" + p + "/web/rich.html"); } catch (Exception e) { /* 忽略 */ }
                        }
                    });
                }
            }, "moji-rich-load").start();
        }
        updateStat();
    }

    /** 旧数据兼容：富文本页面若实际是空内容，用标题生成一个 h1 作为初始正文 */
    private static String normalizeRichInitial(String content, String title) {
        String c = content == null ? "" : content.trim();
        if (c.length() > 0) { return content; }
        String t = title == null ? "" : title.trim();
        if (t.length() == 0) { t = "未命名页面"; }
        return "<h1>" + TextUtil.esc(t) + "</h1><p><br></p>";
    }

    private String currentRichHtml() {
        if (richHtml != null) { return richHtml; }
        return normalizeRichInitial(initialContent, titleInput.getText().toString());
    }

    private void richExec(final String js) {
        if (richWeb == null) { return; }
        richWeb.post(new Runnable() {
            @Override public void run() {
                try { richWeb.evaluateJavascript(js, null); } catch (Exception e) { /* 忽略 */ }
            }
        });
    }

    /** 点保存按钮：让页面把最新 HTML 回传 */
    private void askRichSave() {
        if (richWeb == null) { return; }
        richExec("(function(){try{document.getElementById('toolbar').querySelector('[data-act=\"save\"]').click();}catch(e){}})()");
    }

    @Override
    public void onRichChanged(String html, int words) {
        // 页面只在用户编辑后回传（初始化不触发 onChanged）
        richHtml = html;
        richWords = words;
        dirty = true;
        updateStat();
    }

    @Override
    public void onRichSave(String html, String title) {
        richHtml = html == null ? "" : html;
        // 从内容里推导标题
        String derived = extractTitleFromHtml(richHtml);
        String t = titleInput.getText().toString().trim();
        if (t.length() == 0) {
            t = (title != null && title.trim().length() > 0) ? title.trim() : derived;
            if (t.length() == 0) { t = "未命名页面"; }
            suppressTitleEvent = true;
            titleInput.setText(t);
            suppressTitleEvent = false;
        }
        saveRichNote(t, richHtml);
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onRichCancel() {
        onBackPressed();
    }

    @Override
    public void onRichPreview(boolean preview) {
        ((ImageButton) findViewById(R.id.btnToggleView)).setImageResource(
                preview ? R.drawable.ic_edit : R.drawable.ic_eye);
    }

    @Override
    public void onRichPickImage() {
        pendingImageAction = "rich";
        pickImage();
    }

    @Override
    public void onRichGuide() {
        openGuide();
    }

    private void saveRichNote(String title, String html) {
        if (note == null) {
            note = store.createNote(title, html, "html", newNotebookId, newSectionId);
        } else {
            store.updateNote(note, title, html);
        }
        dirty = false;
        updateHeader();
        updateStat();
    }

    /* ------------------------ 图片选取 ------------------------ */
    private void pickImage() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("image/*");
        try {
            startActivityForResult(it, REQ_PICK_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void onImagePicked(Uri uri) {
        String name = store.importImageUri(this, uri);
        if (name == null || name.length() == 0) {
            Toast.makeText(this, "图片保存失败", Toast.LENGTH_SHORT).show();
            return;
        }
        if ("md".equals(pendingImageAction)) {
            // 存相对路径 /img/<name>，换端口/重启后仍有效（预览与导出时解析到本地图片）
            insertSnippet("\n![" + name + "](/img/" + name + ")\n", 0, 0);
            Toast.makeText(this, "已插入图片", Toast.LENGTH_SHORT).show();
        } else {
            final String js = "window.MojiRichEditor && window.MojiRichEditor.insertImage('/img/" + name.replace("'", "") + "')";
            richExec(js);
        }
        pendingImageAction = null;
    }

    /* ------------------------ Markdown 预览 ------------------------ */
    private void schedulePreview() {
        if (!previewMode) { return; }
        if (previewRunner != null) { handler.removeCallbacks(previewRunner); }
        previewRunner = new Runnable() {
            @Override public void run() { pushPreview(); }
        };
        handler.postDelayed(previewRunner, 320);
    }

    private void togglePreview() {
        previewMode = !previewMode;
        if (previewMode) {
            contentInput.setVisibility(View.GONE);
            if (previewWeb != null) {
                previewWeb.setVisibility(View.VISIBLE);
                ensurePreviewWeb();
            } else {
                previewScroll.setVisibility(View.VISIBLE);
            }
            pushPreview();
        } else {
            contentInput.setVisibility(View.VISIBLE);
            if (previewWeb != null) { previewWeb.setVisibility(View.GONE); }
            previewScroll.setVisibility(View.GONE);
        }
        ((ImageButton) findViewById(R.id.btnToggleView)).setImageResource(
                previewMode ? R.drawable.ic_edit : R.drawable.ic_eye);
    }

    @SuppressWarnings("SetJavaScriptEnabled")
    private void ensurePreviewWeb() {
        if (previewWeb == null) { return; }
        if (previewWeb.getUrl() != null) { return; }
        AssetServer server = AssetServer.get(this);
        server.start();
        previewWeb.getSettings().setJavaScriptEnabled(true);
        previewWeb.getSettings().setDomStorageEnabled(true);
        previewWeb.getSettings().setAllowFileAccess(false);
        previewWeb.getSettings().setAllowContentAccess(false);
        previewWeb.setBackgroundColor(Color.TRANSPARENT);
        previewWeb.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                previewReady = true;
                pushPreview();
            }
        });
        final WebView wv = previewWeb;
        new Thread(new Runnable() {
            @Override public void run() {
                final int p = server.awaitPort(3000);
                if (p <= 0) { return; }
                handler.post(new Runnable() {
                    @Override public void run() {
                        try { wv.loadUrl("http://127.0.0.1:" + p + "/web/preview.html"); } catch (Exception e) { /* 忽略 */ }
                    }
                });
            }
        }, "moji-preview-load").start();
    }

    private void pushPreview() {
        if (!previewMode || previewWeb == null || !previewReady) { return; }
        final String text = contentInput.getText().toString();
        final String js = "window.MojiPreview && window.MojiPreview.set(" + jsString(text) + ");";
        previewWeb.post(new Runnable() {
            @Override public void run() {
                try { previewWeb.evaluateJavascript(js, null); } catch (Exception e) { /* 忽略 */ }
            }
        });
    }

    private static String jsString(String s) {
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') { sb.append('\\').append(c); }
            else if (c == '\n') { sb.append("\\n"); }
            else if (c == '\r') { sb.append("\\r"); }
            else if (c == '\t') { sb.append("\\t"); }
            else if (c == '\u2028') { sb.append("\\u2028"); }
            else if (c == '\u2029') { sb.append("\\u2029"); }
            else { sb.append(c); }
        }
        sb.append('"');
        return sb.toString();
    }

    /* ------------------------ 语法提示页 ------------------------ */
    private void openGuide() {
        Intent it = new Intent(this, MdGuideActivity.class);
        try {
            startActivityForResult(it, REQ_GUIDE);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开语法提示", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_GUIDE && resultCode == RESULT_OK && data != null) {
            String md = data.getStringExtra("md");
            if (md != null && md.length() > 0) {
                String block = "\n\n" + md + "\n";
                insertSnippet(block, block.length(), 0);
                Toast.makeText(this, "已插入示例", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            onImagePicked(data.getData());
        }
    }

    /* ------------------------ 工具栏（Markdown） ------------------------ */
    private void buildToolbar() {
        LinearLayout row = (LinearLayout) findViewById(R.id.toolRow);
        String[][] items = new String[][]{
                {"H1", "# 标题\n"}, {"H2", "## 标题\n"}, {"H3", "### 标题\n"},
                {"B", "**加粗**"}, {"I", "*斜体*"}, {"代码", "`代码`"},
                {"代码块", "```\n\n```"}, {"引用", "> 引用\n"},
                {"列表", "- 项目\n"}, {"有序", "1. 项目\n"}, {"待办", "- [ ] 待办\n"},
                {"表格", "__TABLE_PICKER__"},
                {"链接", "[文字](https://)"}, {"图片", "__PICK_IMAGE__"}, {"分割线", "\n---\n"}
        };
        for (final String[] it : items) {
            TextView tv = new TextView(this);
            tv.setText(it[0]);
            tv.setTextSize(13);
            tv.setTextColor(Color.parseColor("#1C1B19"));
            tv.setBackgroundResource(R.drawable.bg_toolbtn);
            int padH = (int) (11 * getResources().getDisplayMetrics().density);
            int padV = (int) (7 * getResources().getDisplayMetrics().density);
            tv.setPadding(padH, padV, padH, padV);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = (int) (6 * getResources().getDisplayMetrics().density);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { applyAction(it[1]); }
            });
            row.addView(tv);
        }
    }

    private void applyAction(String snippet) {
        if (snippet.equals("__TABLE_PICKER__")) {
            TableSizeDialog.show(this, new TableSizeDialog.Callback() {
                @Override public void onConfirm(int rows, int cols) {
                    insertSnippet("\n" + buildTableMarkdown(rows, cols) + "\n", 0, 0);
                }
            });
            return;
        }
        if (snippet.equals("__PICK_IMAGE__")) {
            pickImageForMarkdown();
            return;
        }
        if (snippet.startsWith("```")) {
            insertSnippet("\n```\n\n```\n", 5, 5);
            return;
        }
        if (snippet.startsWith("# ")) { insertAtLineStart(snippet); return; }
        if (snippet.startsWith("> ")) { insertAtLineStart(snippet); return; }
        if (snippet.startsWith("- ")) { insertAtLineStart(snippet); return; }
        if (snippet.startsWith("1. ")) { insertAtLineStart(snippet); return; }
        if (snippet.startsWith("| ")) {
            insertSnippet("\n" + snippet, snippet.length(), 0);
            return;
        }
        if (snippet.startsWith("\n---")) {
            insertSnippet("\n---\n", 5, 0);
            return;
        }
        // 行内插入并选中占位内容
        int start = contentInput.getSelectionStart();
        int end = contentInput.getSelectionEnd();
        if (start < 0) { start = contentInput.getText().length(); end = start; }
        Editable e = contentInput.getText();
        if (snippet.equals("[文字](https://)")) {
            e.replace(start, end, "[]()");
            contentInput.setSelection(start + 1);
            return;
        }
        e.replace(start, end, snippet);
        // 选中占位文字
        int caretStart;
        int caretEnd;
        if (snippet.equals("**加粗**")) { caretStart = start + 2; caretEnd = start + 4; }
        else if (snippet.equals("*斜体*")) { caretStart = start + 1; caretEnd = start + 3; }
        else if (snippet.equals("`代码`")) { caretStart = start + 1; caretEnd = start + 3; }
        else { caretStart = start + snippet.length(); caretEnd = caretStart; }
        contentInput.setSelection(caretStart, caretEnd);
    }

    private void pickImageForMarkdown() {
        final String[] opts = new String[]{"从相册 / 文件选择图片", "输入网络图片地址"};
        new AlertDialog.Builder(this)
                .setTitle("插入图片")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            pendingImageAction = "md";
                            pickImage();
                        } else {
                            final EditText input = new EditText(NoteEditActivity.this);
                            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                            input.setHint("https://example.com/img.png");
                            new AlertDialog.Builder(NoteEditActivity.this)
                                    .setTitle("网络图片地址")
                                    .setView(input)
                                    .setPositiveButton("插入", new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) {
                                            String u = input.getText().toString().trim();
                                            if (u.length() > 0) { insertSnippet("\n![](" + u + ")\n", 0, 0); }
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        }
                    }
                })
                .show();
    }

    /** 按行数列数生成 Markdown 表格（rows 为数据行，不含表头） */
    private static String buildTableMarkdown(int rows, int cols) {
        rows = Math.max(1, Math.min(30, rows));
        cols = Math.max(1, Math.min(12, cols));
        StringBuilder head = new StringBuilder("|");
        StringBuilder sep = new StringBuilder("|");
        for (int c = 1; c <= cols; c++) {
            head.append(" 列").append(c).append(" |");
            sep.append(" --- |");
        }
        StringBuilder sb = new StringBuilder();
        sb.append(head).append("\n").append(sep).append("\n");
        for (int r = 0; r < rows; r++) {
            sb.append("|");
            for (int c = 1; c <= cols; c++) { sb.append("  |"); }
            sb.append("\n");
        }
        return sb.toString();
    }

    private void insertAtLineStart(String prefix) {
        int start = contentInput.getSelectionStart();
        if (start < 0) { start = contentInput.getText().length(); }
        Editable e = contentInput.getText();
        int lineStart = start;
        while (lineStart > 0 && e.charAt(lineStart - 1) != '\n') { lineStart--; }
        e.insert(lineStart, prefix);
        contentInput.setSelection(Math.min(start + prefix.length(), e.length()));
    }

    private void insertSnippet(String snippet, int selectOffset, int selectLen) {
        int start = contentInput.getSelectionStart();
        if (start < 0) { start = contentInput.getText().length(); }
        int end = contentInput.getSelectionEnd();
        if (end < start) { end = start; }
        contentInput.getText().replace(start, end, snippet);
        int caret = start + selectOffset;
        if (selectLen > 0) { contentInput.setSelection(caret, caret + selectLen); }
        else { contentInput.setSelection(Math.min(caret, contentInput.getText().length())); }
    }

    /* ------------------------ 保存 ------------------------ */
    private boolean saveNote(boolean notifyStore) {
        if (richMode) {
            String title = titleInput.getText().toString().trim();
            if (title.length() == 0) {
                String derived = extractTitleFromHtml(currentRichHtml());
                if (derived.length() > 0) { title = derived; }
            }
            if (title.length() == 0) { title = "未命名页面"; }
            saveRichNote(title, currentRichHtml());
            return true;
        }
        String title = titleInput.getText().toString().trim();
        String content = contentInput.getText().toString();
        if (note == null) {
            if (title.length() == 0) { title = extractTitle(content); }
            if (title.length() == 0) { title = "未命名笔记"; }
            note = store.createNote(title, content, "md", newNotebookId, newSectionId);
        } else {
            if (title.length() == 0) { title = extractTitle(content); }
            store.updateNote(note, title.length() == 0 ? "未命名笔记" : title, content);
        }
        dirty = false;
        updateHeader();
        updateStat();
        return true;
    }

    private static String extractTitle(String content) {
        if (content == null) { return ""; }
        String[] lines = content.split("\n");
        for (int i = 0; i < Math.min(lines.length, 8); i++) {
            String l = lines[i].trim();
            if (l.length() == 0) { continue; }
            if (l.startsWith("#")) { l = l.replaceAll("^#+\\s*", "").trim(); }
            if (l.length() > 0) { return l.length() > 40 ? l.substring(0, 40) : l; }
        }
        return "";
    }

    /** 从富文本 HTML 的第一个 h1/h2 或首行文字生成标题 */
    public static String extractTitleFromHtml(String html) {
        if (html == null || html.length() == 0) { return ""; }
        String h = html;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?is)<h[1-3][^>]*>(.*?)</h[1-3]>").matcher(h);
        String cand = null;
        if (m.find()) { cand = m.group(1); }
        if (cand == null) {
            m = java.util.regex.Pattern.compile("(?is)<p[^>]*>(.*?)</p>").matcher(h);
            if (m.find()) { cand = m.group(1); }
        }
        if (cand == null) { cand = h; }
        String t = htmlToText(cand);
        t = t.replaceAll("\\s+", " ").trim();
        if (t.length() > 40) { t = t.substring(0, 40); }
        return t;
    }

    /** 富文本 HTML → 纯文本（去标签、保留段落换行） */
    public static String htmlToText(String html) {
        if (html == null) { return ""; }
        String s = html;
        s = s.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)</(p|div|h[1-6]|li|tr|blockquote|pre|figure|figcaption)>", "\n");
        s = s.replaceAll("(?i)<(?:td|th)[^>]*>", " ");
        s = s.replaceAll("(?i)<img[^>]*alt=\"([^\"]*)\"[^>]*>", " $1 ");
        s = s.replaceAll("(?i)<img[^>]*>", " ");
        s = s.replaceAll("(?s)<[^>]+>", "");
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        s = s.replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        s = s.replaceAll("\\n\\s*\\n+", "\n");
        return s.trim();
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /* ------------------------ 更多菜单 ------------------------ */
    private void showMoreMenu() {
        final String[] items = new String[]{
                "进入阅读模式",
                "Markdown 语法提示",
                "导出为 Markdown (.md)", "导出为纯文本 (.txt)", "导出为 HTML (.html)",
                "复制全部内容", "分享", "删除这篇笔记"
        };
        new AlertDialog.Builder(this)
                .setTitle("更多操作")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) { openReaderMode(); }
                        else if (which == 1) {
                            if (richMode) { Toast.makeText(NoteEditActivity.this, "富文本页面无需 Markdown 语法，直接使用工具栏即可", Toast.LENGTH_SHORT).show(); }
                            else { openGuide(); }
                        }
                        else if (which == 2) { exportAs("md"); }
                        else if (which == 3) { exportAs("txt"); }
                        else if (which == 4) { exportAs("html"); }
                        else if (which == 5) { copyContent(); }
                        else if (which == 6) { shareContent(); }
                        else if (which == 7) { confirmDelete(); }
                    }
                })
                .show();
    }

    /** 进入阅读模式：Markdown/纯文本直接读，富文本先转纯文本 */
    private void openReaderMode() {
        String title = titleInput.getText().toString().trim();
        if (title.length() == 0) {
            if (note != null) { title = note.title; }
            else if (openFile != null) { title = stripExt(openFile.getName()); }
            else { title = richMode ? "未命名页面" : "未命名笔记"; }
        }
        String text;
        if (richMode) {
            String html = currentRichHtml();
            text = htmlToText(html == null || html.length() == 0 ? initialContent : html);
        } else {
            text = contentInput.getText().toString();
        }
        // 正文为空时回退到已保存的内容（如 openFile 初始内容）
        if (text == null || text.trim().length() == 0) {
            text = richMode ? htmlToText(initialContent) : initialContent;
        }
        Intent it = new Intent(this, ReaderActivity.class);
        it.putExtra("text", text == null ? "" : text);
        it.putExtra("name", title);
        startActivity(it);
    }

    private void exportAs(String target) {
        if (richMode) { exportRichAs(target); return; }
        if (!saveNote(false)) { return; }
        try {
            String content = contentInput.getText().toString();
            String base = NoteStore.sanitizeName(note.title);
            File out;
            if (target.equals("md")) {
                out = new File(store.exportDir(), base + ".md");
                NoteStore.writeText(out, content);
            } else if (target.equals("txt")) {
                out = new File(store.exportDir(), base + ".txt");
                NoteStore.writeText(out, stripMarkdown(content));
            } else {
                out = new File(store.exportDir(), base + ".html");
                NoteStore.writeText(out, buildHtmlDoc(note.title, content, true));
            }
            Toast.makeText(this, "已导出：" + out.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void exportRichAs(String target) {
        saveNote(false);
        try {
            String html = currentRichHtml();
            String title = titleInput.getText().toString().trim();
            if (title.length() == 0) { title = note != null ? note.title : "未命名页面"; }
            String base = NoteStore.sanitizeName(title);
            File out;
            if (target.equals("html")) {
                out = new File(store.exportDir(), base + ".html");
                NoteStore.writeText(out, buildRichHtmlDoc(title, html));
            } else if (target.equals("md")) {
                out = new File(store.exportDir(), base + ".md");
                NoteStore.writeText(out, htmlToText(html) + "\n");
            } else {
                out = new File(store.exportDir(), base + ".txt");
                NoteStore.writeText(out, htmlToText(html) + "\n");
            }
            Toast.makeText(this, "已导出：" + out.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static String stripMarkdown(String md) {
        String s = md;
        s = s.replaceAll("```[\\s\\S]*?```", "\n[代码块]\n");
        s = s.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("(?m)^#{1,6}\\s*", "");
        s = s.replaceAll("(?m)^>\\s?", "");
        s = s.replaceAll("(?m)^[-*+]\\s+\\[[ xX]\\]\\s+", "- ");
        s = s.replaceAll("(?m)^[-*+]\\s+", "• ");
        s = s.replaceAll("[*_`~]", "");
        s = s.replaceAll("\\n{3,}", "\n\n");
        return s.trim() + "\n";
    }

    /** 导出 HTML：把 /img/<name> 替换为内嵌 dataURL，图片随文件独立可用 */
    private String inlineImages(String html) {
        if (html == null) { return ""; }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(\\b(?:src|href)\\s*=\\s*[\"'])([^\"']*?/img/([^\"'/?#]+))([\"'])")
                .matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String name = m.group(3);
            String data = store.imageDataUrl(name);
            if (data != null) {
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(1) + data + m.group(4)));
            } else {
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String buildRichHtmlDoc(String title, String html) {
        String body = inlineImages(html == null ? "" : html);
        body = body.replaceAll("(?is)<script[^>]*>.*?</script>", "")
                .replaceAll("(?i)\\son\\w+\\s*=\\s*\"[^\"]*\"", "")
                .replaceAll("(?i)javascript:", "");
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">");
        sb.append("<title>").append(TextUtil.esc(title)).append("</title>");
        sb.append("<style>body{font-family:-apple-system,'Noto Sans SC','Microsoft YaHei',sans-serif;max-width:820px;margin:0 auto;padding:24px 18px;line-height:1.75;color:#1c1b19;background:#f6f5f2}");
        sb.append("h1,h2,h3{line-height:1.35}pre{background:#1f1e1c;color:#e8e4da;padding:12px;border-radius:8px;overflow:auto;white-space:pre-wrap}");
        sb.append("code{background:#f4f1ea;padding:.1em .35em;border-radius:4px;font-family:Consolas,monospace}");
        sb.append("blockquote{border-left:3px solid #c9c3b8;margin:.8em 0;padding:.4em .9em;background:#faf8f3;color:#57534e}");
        sb.append("table{border-collapse:collapse;width:100%}th,td{border:1px solid #e3dfd6;padding:6px 9px;text-align:left}th{background:#f7f5f0}");
        sb.append("img{max-width:100%;height:auto;border-radius:8px}</style></head><body><div id=\"doc\">");
        sb.append(body);
        sb.append("</div></body></html>");
        return sb.toString();
    }

    private String buildHtmlDoc(String title, String md) {
        return buildHtmlDoc(title, md, false);
    }

    /** 导出的 Markdown → HTML；inlineImages=true 时把 Markdown 里的 /img/<name> 图片内嵌为 dataURL */
    private String buildHtmlDoc(String title, String md, boolean inlineImg) {
        String source = md;
        if (inlineImg && source != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)\\]\\(([^)\\s]*?/img/([^)/?#\\s]+))\\)")
                    .matcher(source);
            StringBuffer imgSb = new StringBuffer();
            while (m.find()) {
                String data = store.imageDataUrl(m.group(2));
                if (data != null) {
                    m.appendReplacement(imgSb, java.util.regex.Matcher.quoteReplacement("](" + data + ")"));
                } else {
                    m.appendReplacement(imgSb, java.util.regex.Matcher.quoteReplacement(m.group(0)));
                }
            }
            m.appendTail(imgSb);
            source = imgSb.toString();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">");
        sb.append("<title>").append(TextUtil.esc(title)).append("</title>");
        sb.append("<style>body{font-family:-apple-system,'Noto Sans SC','Microsoft YaHei',sans-serif;max-width:820px;margin:0 auto;padding:24px 18px;line-height:1.75;color:#1c1b19;background:#f6f5f2}");
        sb.append("h1,h2,h3{line-height:1.35}pre{background:#1f1e1c;color:#e8e4da;padding:12px;border-radius:8px;overflow:auto}");
        sb.append("code{background:#f4f1ea;padding:.1em .35em;border-radius:4px;font-family:Consolas,monospace}");
        sb.append("pre code{background:transparent;padding:0}blockquote{border-left:3px solid #c9c3b8;margin:.8em 0;padding:.4em .9em;background:#faf8f3;color:#57534e}");
        sb.append("table{border-collapse:collapse;width:100%}th,td{border:1px solid #e3dfd6;padding:6px 9px;text-align:left}th{background:#f7f5f0}");
        sb.append("</style></head><body><div id=\"doc\"></div>");
        sb.append("<script src=\"markdown-it.min.js\"></script><script src=\"hljs.min.js\"></script>");
        sb.append("<script>var md=markdownit({html:true,linkify:true});md.options.highlight=function(s,l){try{if(l&&hljs.getLanguage(l))return '<pre><code>'+hljs.highlight(s,{language:l}).value+'</code></pre>'}catch(e){}return ''};");
        sb.append("document.getElementById('doc').innerHTML=md.render(").append(jsStringInHtml(source)).append(");</script></body></html>");
        return sb.toString();
    }

    private static String jsStringInHtml(String s) {
        return jsString(s).replace("</", "<\\/");
    }

    private void copyContent() {
        String text = richMode ? htmlToText(currentRichHtml()) : contentInput.getText().toString();
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("笔记", text));
        Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
    }

    private void shareContent() {
        saveNote(false);
        String text = richMode ? htmlToText(currentRichHtml()) : contentInput.getText().toString();
        Intent it = new Intent(Intent.ACTION_SEND);
        it.setType("text/plain");
        it.putExtra(Intent.EXTRA_SUBJECT, note != null ? note.title : titleInput.getText().toString());
        it.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(it, "分享笔记"));
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("删除笔记")
                .setMessage("确定删除这篇笔记吗？此操作不可撤销。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (note != null) { store.deleteNote(note); }
                        dirty = false;
                        skippedSave = true;
                        finish();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ------------------------ 生命周期 ------------------------ */
    @Override
    protected void onPause() {
        super.onPause();
        if (dirty && !skippedSave) {
            if (richMode) {
                // 富文本页面：用最近同步到的 HTML 保存
                String title = titleInput.getText().toString().trim();
                if (title.length() == 0) {
                    String derived = extractTitleFromHtml(currentRichHtml());
                    title = derived.length() > 0 ? derived : "未命名页面";
                }
                saveRichNote(title, currentRichHtml());
            } else {
                saveNote(false);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (dirty) {
            new AlertDialog.Builder(this)
                    .setTitle("保存修改")
                    .setMessage("笔记有未保存的修改，是否保存？")
                    .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            if (richMode) { saveNote(true); } else { saveNote(true); }
                            finish();
                        }
                    })
                    .setNegativeButton("不保存", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            skippedSave = true;
                            finish();
                        }
                    })
                    .setNeutralButton("取消", null)
                    .show();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (previewWeb != null) {
            try {
                previewWeb.loadUrl("about:blank");
                previewWeb.destroy();
            } catch (Exception e) { /* 忽略 */ }
        }
        if (richWeb != null) {
            try {
                richWeb.loadUrl("about:blank");
                richWeb.destroy();
            } catch (Exception e) { /* 忽略 */ }
        }
        super.onDestroy();
    }
}
