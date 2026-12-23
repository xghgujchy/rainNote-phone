package com.moji.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * 笔记编辑页：Markdown 文本 + 实时预览 + 工具栏
 * 入口参数：
 *   noteId       已有笔记
 *   openFilePath 从外部打开的文本文件（另存为新笔记）
 */
public class NoteEditActivity extends Activity {

    private static final int REQ_GUIDE = 2001;

    private NoteStore store;
    private Note note;          // 已有笔记（null 表示新建）
    private File openFile;      // 外部打开的文件
    private String initialTitle = "";
    private String initialContent = "";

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

        if (previewWeb != null) {
            previewWeb.setVisibility(View.GONE);
        }

        // 初始化参数
        String noteId = getIntent().getStringExtra("noteId");
        String path = getIntent().getStringExtra("openFilePath");
        if (noteId != null && noteId.length() > 0) {
            note = store.getNote(noteId);
            if (note != null) {
                initialTitle = note.title;
                initialContent = store.readNoteContent(note);
            }
        } else if (path != null && path.length() > 0) {
            openFile = new File(path);
            if (openFile.exists()) {
                initialTitle = stripExt(openFile.getName());
                try { initialContent = NoteStore.readText(openFile); } catch (Exception e) { initialContent = ""; }
            }
        }

        titleInput.setText(initialTitle);
        contentInput.setText(initialContent);
        updateHeader();
        updateStat();

        // 按钮
        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        findViewById(R.id.btnSave).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (saveNote(true)) { Toast.makeText(NoteEditActivity.this, "已保存", Toast.LENGTH_SHORT).show(); }
            }
        });
        findViewById(R.id.btnToggleView).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePreview(); }
        });
        findViewById(R.id.btnMore).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoreMenu(); }
        });
        findViewById(R.id.btnGuide).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openGuide(); }
        });

        buildToolbar();

        titleInput.addTextChangedListener(new SimpleWatcher() {
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!loading) { dirty = true; }
            }
        });
        contentInput.addTextChangedListener(new SimpleWatcher() {
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!loading) { dirty = true; }
                updateStat();
                schedulePreview();
            }
        });

        loading = false;

        // 新建时自动聚焦内容
        if (note == null && openFile == null) {
            titleInput.requestFocus();
        }
    }

    private static abstract class SimpleWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
        @Override public void afterTextChanged(Editable s) { }
    }

    private void updateHeader() {
        if (note != null) {
            statusView.setText(note.title + " · " + TimeUtil.fmt(note.updatedAt));
        } else if (openFile != null) {
            statusView.setText("另存为笔记 · " + openFile.getName());
        } else {
            statusView.setText("新建笔记");
        }
    }

    private void updateStat() {
        String t = contentInput.getText().toString();
        int words = t.replaceAll("\\s+", "").length();
        int lines = t.length() == 0 ? 0 : t.split("\n", -1).length;
        statView.setText(words + " 字 · " + lines + " 行" + (dirty ? " · 未保存" : ""));
    }

    /* ------------------------ 预览 ------------------------ */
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

    private void ensurePreviewWeb() {
        if (previewWeb == null) { return; }
        if (previewWeb.getUrl() != null) { return; }
        AssetServer server = AssetServer.get(this);
        server.start();
        previewWeb.getSettings().setJavaScriptEnabled(true);
        previewWeb.getSettings().setDomStorageEnabled(true);
        previewWeb.getSettings().setAllowFileAccess(false);
        previewWeb.getSettings().setAllowContentAccess(false);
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
        }
    }

    /* ------------------------ 工具栏 ------------------------ */
    private void buildToolbar() {
        LinearLayout row = (LinearLayout) findViewById(R.id.toolRow);
        String[][] items = new String[][]{
                {"H1", "# 标题\n"}, {"H2", "## 标题\n"}, {"H3", "### 标题\n"},
                {"B", "**加粗**"}, {"I", "*斜体*"}, {"代码", "`代码`"},
                {"代码块", "```\n\n```"}, {"引用", "> 引用\n"},
                {"列表", "- 项目\n"}, {"有序", "1. 项目\n"}, {"待办", "- [ ] 待办\n"},
                {"表格", "__TABLE_PICKER__"},
                {"链接", "[文字](https://)"}, {"分割线", "\n---\n"}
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
        if (snippet.startsWith("```")) {
            insertSnippet("\n```\n\n```\n", 5, 5);
            return;
        }
        if (snippet.startsWith("# ")) {
            insertAtLineStart(snippet);
            return;
        }
        if (snippet.startsWith("> ")) {
            insertAtLineStart(snippet);
            return;
        }
        if (snippet.startsWith("- ")) {
            insertAtLineStart(snippet);
            return;
        }
        if (snippet.startsWith("1. ")) {
            insertAtLineStart(snippet);
            return;
        }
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
        // 找到当前行行首
        int lineStart = start;
        while (lineStart > 0 && e.charAt(lineStart - 1) != '\n') { lineStart--; }
        e.insert(lineStart, prefix);
        contentInput.setSelection(start + prefix.length());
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
        String title = titleInput.getText().toString().trim();
        String content = contentInput.getText().toString();
        if (note == null) {
            if (title.length() == 0) { title = extractTitle(content); }
            if (title.length() == 0) { title = "未命名笔记"; }
            note = store.createNote(title, content);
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
            if (l.startsWith("#")) {
                l = l.replaceAll("^#+\\s*", "").trim();
            }
            if (l.length() > 0) {
                return l.length() > 40 ? l.substring(0, 40) : l;
            }
        }
        return "";
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /* ------------------------ 更多菜单 ------------------------ */
    private void showMoreMenu() {
        final String[] items = new String[]{
                "Markdown 语法提示",
                "导出为 Markdown (.md)", "导出为纯文本 (.txt)", "导出为 HTML (.html)",
                "复制全部内容", "分享", "删除这篇笔记"
        };
        new AlertDialog.Builder(this)
                .setTitle("更多操作")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) { openGuide(); }
                        else if (which == 1) { exportAs("md"); }
                        else if (which == 2) { exportAs("txt"); }
                        else if (which == 3) { exportAs("html"); }
                        else if (which == 4) { copyContent(); }
                        else if (which == 5) { shareContent(); }
                        else if (which == 6) { confirmDelete(); }
                    }
                })
                .show();
    }

    private void exportAs(String target) {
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
                NoteStore.writeText(out, buildHtmlDoc(note.title, content));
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

    private static String buildHtmlDoc(String title, String md) {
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
        sb.append("document.getElementById('doc').innerHTML=md.render(").append(jsStringInHtml(md)).append(");</script></body></html>");
        return sb.toString();
    }

    private static String jsStringInHtml(String s) {
        return jsString(s).replace("</", "<\\/");
    }

    private void copyContent() {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("笔记", contentInput.getText().toString()));
        Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
    }

    private void shareContent() {
        saveNote(false);
        Intent it = new Intent(Intent.ACTION_SEND);
        it.setType("text/plain");
        it.putExtra(Intent.EXTRA_SUBJECT, note.title);
        it.putExtra(Intent.EXTRA_TEXT, contentInput.getText().toString());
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
        if (dirty && !skippedSave) { saveNote(false); }
    }

    @Override
    public void onBackPressed() {
        if (dirty) {
            new AlertDialog.Builder(this)
                    .setTitle("保存修改")
                    .setMessage("笔记有未保存的修改，是否保存？")
                    .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            saveNote(true);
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
        super.onDestroy();
    }
}
