package com.moji.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_OPEN_FILE = 1001;

    private NoteStore store;
    private ListView listView;
    private TextView subtitle;
    private View emptyState;
    private EditText searchInput;
    private LinearLayout nbRow;
    private LinearLayout secRow;
    private TextView emptyTitle;
    private TextView emptyHint;

    private final List<Note> shown = new ArrayList<Note>();
    private NoteAdapter adapter;
    private String query = "";
    private String currentNotebookId = "";
    private String currentSectionId = "";
    /** 拖动条筛选到的分区：仅高亮、不参与过滤（点分区则切换） */
    private String flashNoteId = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = NoteStore.get(this);
        listView = (ListView) findViewById(R.id.noteList);
        subtitle = (TextView) findViewById(R.id.homeSubtitle);
        emptyState = findViewById(R.id.emptyState);
        searchInput = (EditText) findViewById(R.id.searchInput);
        nbRow = (LinearLayout) findViewById(R.id.nbRow);
        secRow = (LinearLayout) findViewById(R.id.secRow);
        ViewGroup emptyGroup = (ViewGroup) emptyState;
        emptyTitle = (TextView) emptyGroup.getChildAt(0);
        emptyHint = (TextView) emptyGroup.getChildAt(1);

        adapter = new NoteAdapter();
        listView.setAdapter(adapter);

        findViewById(R.id.btnManageTree).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showTreeMenu(); }
        });
        findViewById(R.id.btnNewNote).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseNewNote(); }
        });
        findViewById(R.id.btnSettings).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        findViewById(R.id.btnOpenFile).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAnyFile(); }
        });
        findViewById(R.id.btnEmptyNew).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseNewNote(); }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase();
                refreshList();
            }
        });

        listView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= shown.size()) { return; }
                openNote(shown.get(position));
            }
        });
        listView.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= shown.size()) { return true; }
                showNoteActions(shown.get(position));
                return true;
            }
        });

        initSelection();
        handleViewIntent(getIntent());
        setupUpdateBanner();
        silentCheckUpdate();
    }

    /* ------------------------ 三级结构：选择与渲染 ------------------------ */
    private void initSelection() {
        List<Notebook> nbs = store.getNotebooks();
        if (!nbs.isEmpty()) {
            String id = getPreferences(MODE_PRIVATE).getString("lastNotebookId", "");
            if (store.findNotebook(id) == null) { id = nbs.get(0).id; }
            currentNotebookId = id;
            Notebook nb = store.findNotebook(id);
            String sec = getPreferences(MODE_PRIVATE).getString("lastSectionId", "");
            if (NoteStore.findSection(nb, sec) == null) { sec = nb.sections.get(0).id; }
            currentSectionId = sec;
        }
    }

    private void saveSelection() {
        getPreferences(MODE_PRIVATE).edit()
                .putString("lastNotebookId", currentNotebookId)
                .putString("lastSectionId", currentSectionId)
                .apply();
    }

    private Notebook currentNotebook() {
        Notebook nb = store.findNotebook(currentNotebookId);
        if (nb == null) {
            List<Notebook> all = store.getNotebooks();
            if (all.isEmpty()) { nb = store.addNotebook("我的笔记本"); }
            else { nb = all.get(0); }
            currentNotebookId = nb.id;
        }
        if (NoteStore.findSection(nb, currentSectionId) == null) {
            currentSectionId = nb.sections.get(0).id;
        }
        return nb;
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    private TextView makeChip(String text, boolean active, final Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setSingleLine(true);
        int padH = dp(this, 12), padV = dp(this, 6);
        tv.setPadding(padH, padV, padH, padV);
        if (active) {
            tv.setBackgroundResource(R.drawable.bg_primary);
            tv.setTextColor(0xFFF7F3EA);
            tv.setTypeface(null, android.graphics.Typeface.BOLD);
        } else {
            tv.setBackgroundResource(R.drawable.bg_chip);
            tv.setTextColor(0xFF57534E);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(this, 6);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onClick.run(); }
        });
        return tv;
    }

    private void renderNav() {
        Notebook nb = currentNotebook();
        nbRow.removeAllViews();
        for (final Notebook n : store.getNotebooks()) {
            int count = store.countInNotebook(n.id);
            String label = n.name + " " + count;
            nbRow.addView(makeChip(label, n.id.equals(nb.id), new Runnable() {
                @Override public void run() {
                    if (n.id.equals(currentNotebookId)) { return; }
                    currentNotebookId = n.id;
                    currentSectionId = n.sections.get(0).id;
                    saveSelection();
                    refreshList();
                }
            }));
        }
        final TextView add = new TextView(this);
        add.setText("＋");
        add.setTextSize(13);
        add.setGravity(Gravity.CENTER);
        add.setTextColor(0xFF57534E);
        add.setBackgroundResource(R.drawable.bg_chip);
        add.setPadding(dp(this, 10), dp(this, 6), dp(this, 10), dp(this, 6));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.rightMargin = dp(this, 6);
        add.setLayoutParams(alp);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptAddNotebook(); }
        });
        nbRow.addView(add);

        secRow.removeAllViews();
        for (final Notebook.Section s : nb.sections) {
            int count = store.countInSection(nb.id, s.id);
            String label = s.name + " " + count;
            secRow.addView(makeChip(label, s.id.equals(currentSectionId), new Runnable() {
                @Override public void run() {
                    currentSectionId = s.id;
                    saveSelection();
                    refreshList();
                }
            }));
        }
        final TextView addSec = new TextView(this);
        addSec.setText("＋ 新分区");
        addSec.setTextSize(13);
        addSec.setTextColor(0xFF57534E);
        addSec.setBackgroundResource(R.drawable.bg_chip);
        addSec.setPadding(dp(this, 10), dp(this, 6), dp(this, 10), dp(this, 6));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(this, 6);
        addSec.setLayoutParams(slp);
        addSec.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptAddSection(); }
        });
        secRow.addView(addSec);
    }

    /* ------------------------ 笔记本 / 分区管理 ------------------------ */
    private void showTreeMenu() {
        final Notebook nb = currentNotebook();
        final Notebook.Section sec = NoteStore.findSection(nb, currentSectionId);
        final String[] items = new String[]{
                "新建笔记本", "重命名当前笔记本", "删除当前笔记本",
                "新建分区", "重命名当前分区" + (sec != null ? "（" + sec.name + "）" : ""), "删除当前分区"
        };
        new AlertDialog.Builder(this)
                .setTitle("笔记本与分区")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) { promptAddNotebook(); }
                        else if (which == 1) { promptRenameNotebook(nb); }
                        else if (which == 2) { confirmDeleteNotebook(nb); }
                        else if (which == 3) { promptAddSection(); }
                        else if (which == 4) { promptRenameSection(nb, sec); }
                        else if (which == 5) { confirmDeleteSection(nb, sec); }
                    }
                })
                .show();
    }

    private void promptText(String title, String initial, final TextCallback cb) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(initial == null ? "" : initial);
        input.setSelectAllOnFocus(true);
        input.setHint("请输入名称");
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String v = input.getText().toString().trim();
                        if (v.length() > 0) { cb.onText(v); }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private interface TextCallback { void onText(String text); }

    private void promptAddNotebook() {
        promptText("新建笔记本", "", new TextCallback() {
            @Override public void onText(String text) {
                Notebook nb = store.addNotebook(text);
                currentNotebookId = nb.id;
                currentSectionId = nb.sections.get(0).id;
                saveSelection();
                refreshList();
                Toast.makeText(MainActivity.this, "已创建笔记本「" + nb.name + "」", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void promptRenameNotebook(final Notebook nb) {
        promptText("重命名笔记本", nb.name, new TextCallback() {
            @Override public void onText(String text) {
                store.renameNotebook(nb.id, text);
                refreshList();
            }
        });
    }

    private void confirmDeleteNotebook(final Notebook nb) {
        if (store.getNotebooks().size() <= 1) {
            Toast.makeText(this, "至少保留一个笔记本", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除笔记本")
                .setMessage("删除笔记本「" + nb.name + "」后，其中的页面会移动到其他笔记本，确定删除吗？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        store.deleteNotebook(nb.id);
                        currentNotebookId = "";
                        initSelection();
                        saveSelection();
                        refreshList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptAddSection() {
        final Notebook nb = currentNotebook();
        promptText("新建分区（" + nb.name + "）", "", new TextCallback() {
            @Override public void onText(String text) {
                Notebook.Section s = store.addSection(nb.id, text);
                if (s != null) {
                    currentSectionId = s.id;
                    saveSelection();
                    refreshList();
                }
            }
        });
    }

    private void promptRenameSection(final Notebook nb, final Notebook.Section sec) {
        if (sec == null) { return; }
        promptText("重命名分区", sec.name, new TextCallback() {
            @Override public void onText(String text) {
                store.renameSection(nb.id, sec.id, text);
                refreshList();
            }
        });
    }

    private void confirmDeleteSection(final Notebook nb, final Notebook.Section sec) {
        if (sec == null) { return; }
        if (nb.sections.size() <= 1) {
            Toast.makeText(this, "至少保留一个分区", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除分区")
                .setMessage("删除分区「" + sec.name + "」后，其中的页面会移动到第一个分区，确定删除吗？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        store.deleteSection(nb.id, sec.id);
                        currentSectionId = nb.sections.get(0).id;
                        saveSelection();
                        refreshList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ------------------------ 更新提示 ------------------------ */
    private View updateBanner;
    private void setupUpdateBanner() {
        updateBanner = findViewById(R.id.updateBanner);
        updateBanner.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
    }

    private void silentCheckUpdate() {
        UpdateChecker.check(this, new UpdateChecker.Callback() {
            @Override public void onResult(final UpdateChecker.Result info) {
                if (isFinishing() || isDestroyed()) { return; }
                if (info.ok && info.hasUpdate) {
                    TextView t = (TextView) findViewById(R.id.updateBannerText);
                    t.setText("发现新版本 " + info.latest + "（当前 " + info.current + "），点击查看");
                    updateBanner.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleViewIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
    }

    /* ------------------------ 外部打开 ------------------------ */
    private void handleViewIntent(Intent intent) {
        if (intent == null) { return; }
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) {
            Uri data = intent.getData();
            if (data != null) { openUri(data); }
        } else if (Intent.ACTION_SEND.equals(action)) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null && text.length() > 0) {
                String title = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                Notebook nb = currentNotebook();
                Note n = store.createNote(title != null && title.length() > 0 ? title : "分享的笔记", text,
                        "md", nb.id, currentSectionId);
                Intent it = new Intent(this, NoteEditActivity.class);
                it.putExtra("noteId", n.id);
                startActivity(it);
            }
        }
    }

    private void pickAnyFile() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("*/*");
        it.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/*", "application/pdf", "application/msword",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.ms-excel",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-powerpoint",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/epub+zip", "application/json", "application/xml",
                "image/*", "audio/*", "video/*"
        });
        try {
            startActivityForResult(it, REQ_OPEN_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            openUri(data.getData());
        }
    }

    /** 把外部 Uri 复制到 files/open/ 后交给查看/编辑流程 */
    private void openUri(Uri uri) {
        try {
            String name = queryName(uri);
            File target = store.newOpenFile(name);
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) { throw new Exception("无法读取文件"); }
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
            in.close();
            NoteStore.writeBytes(target, bos.toByteArray());
            String kind = FileTypes.kindOf(target.getName());
            if (FileTypes.MD.equals(kind)) {
                // Markdown 打开即编辑
                Intent it = new Intent(this, NoteEditActivity.class);
                it.putExtra("openFilePath", target.getAbsolutePath());
                it.putExtra("notebookId", currentNotebookId);
                it.putExtra("sectionId", currentSectionId);
                startActivity(it);
            } else {
                // 其它（含 txt 等纯文本）进入查看页：可「阅读」（小说阅读器风格）/「转笔记」/「用其他应用打开」
                Intent it = new Intent(this, ViewerActivity.class);
                it.putExtra("filePath", target.getAbsolutePath());
                startActivity(it);
            }
        } catch (Exception e) {
            Toast.makeText(this, "打开失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String queryName(Uri uri) {
        String name = null;
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) { name = c.getString(idx); }
            }
        } catch (Exception e) { /* 忽略 */ }
        if (c != null) { try { c.close(); } catch (Exception e) { /* 忽略 */ } }
        if (name == null || name.length() == 0) {
            String last = uri.getLastPathSegment();
            name = last != null && last.length() > 0 ? FileTypes.nameOf(last) : "file";
        }
        return name;
    }

    /* ------------------------ 列表 ------------------------ */
    private void refreshList() {
        Notebook nb = currentNotebook();
        final String title = nb.name + " / " + NoteStore.findSection(nb, currentSectionId).name;
        renderNav();
        List<Note> list;
        if (query.length() > 0) {
            // 全局搜索：标题 + 正文（富文本先剥标签），不限当前分区
            list = store.getNotes();
            shown.clear();
            for (Note n : list) {
                if (matches(n, query)) { shown.add(n); }
            }
            subtitle.setText("搜索「" + query + "」· " + shown.size() + " 篇结果");
        } else {
            list = store.getNotesIn(nb.id, currentSectionId);
            shown.clear();
            shown.addAll(list);
            subtitle.setText(title + " · " + list.size() + " 篇");
        }
        adapter.notifyDataSetChanged();
        boolean empty = shown.isEmpty();
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        // 空状态时也保留「新建」按钮可用（btnEmptyNew 在 emptyState 内）
        if (empty) {
            if (query.length() > 0) {
                emptyTitle.setText("没有找到相关笔记");
                emptyHint.setText("换个关键词试试，搜索会同时匹配标题和正文");
            } else {
                emptyTitle.setText("这个分区还没有页面");
                emptyHint.setText("点击右上角 + 新建 Markdown 页面或富文本页面，\n或点击文件夹图标打开 TXT / PDF / Word / Excel 等文件");

            }
        }
        if (flashNoteId != null) {
            for (int i = 0; i < shown.size(); i++) {
                if (shown.get(i).id.equals(flashNoteId)) {
                    final int pos = i;
                    listView.post(new Runnable() {
                        @Override public void run() {
                            try { listView.smoothScrollToPosition(pos); } catch (Exception e) { /* 忽略 */ }
                        }
                    });
                    break;
                }
            }
            flashNoteId = null;
        }
    }

    private boolean matches(Note n, String q) {
        if (n.title != null && n.title.toLowerCase().contains(q)) { return true; }
        String content = store.readNoteContent(n);
        String plain = plainOf(n, content).toLowerCase();
        return plain.contains(q);
    }

    private static String plainOf(Note n, String content) {
        if (n != null && "html".equals(n.format)) { return NoteEditActivity.htmlToText(content); }
        return content == null ? "" : content;
    }

    private void chooseNewNote() {
        final String[] items = new String[]{"Markdown 笔记", "富文本页面"};
        new AlertDialog.Builder(this)
                .setTitle("新建")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        Intent it = new Intent(MainActivity.this, NoteEditActivity.class);
                        it.putExtra("format", which == 1 ? "html" : "md");
                        it.putExtra("notebookId", currentNotebookId);
                        it.putExtra("sectionId", currentSectionId);
                        startActivity(it);
                    }
                })
                .show();
    }

    private void openNote(Note n) {
        Intent it = new Intent(this, NoteEditActivity.class);
        it.putExtra("noteId", n.id);
        startActivity(it);
    }

    /** 列表长按 → 阅读模式 */
    private void openReaderFor(Note n) {
        String content = store.readNoteContent(n);
        String text = "html".equals(n.format) ? NoteEditActivity.htmlToText(content) : content;
        Intent it = new Intent(this, ReaderActivity.class);
        it.putExtra("text", text == null ? "" : text);
        it.putExtra("name", n.title == null || n.title.length() == 0 ? "未命名笔记" : n.title);
        startActivity(it);
    }

    /* ------------------------ 页面操作（长按） ------------------------ */
    private void showNoteActions(final Note n) {
        boolean rich = "html".equals(n.format);
        final String[] items = new String[]{
                "阅读模式", "重命名", "移动到其他分区 / 笔记本", "导出为 " + (rich ? "HTML (.html)" : "Markdown (.md)"), "分享", "删除"
        };
        new AlertDialog.Builder(this)
                .setTitle(n.title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) { openReaderFor(n); }
                        else if (which == 1) { promptRename(n); }
                        else if (which == 2) { showMoveDialog(n); }
                        else if (which == 3) { exportNote(n); }
                        else if (which == 4) { shareNote(n); }
                        else { confirmDelete(n); }
                    }
                })
                .show();
    }

    private void showMoveDialog(final Note n) {
        final List<Notebook> nbs = store.getNotebooks();
        final List<String[]> targets = new ArrayList<String[]>(); // [nbId, secId, label]
        final String current = n.notebookId + "/" + n.sectionId;
        int checked = -1;
        for (Notebook nb : nbs) {
            for (Notebook.Section s : nb.sections) {
                String id = nb.id + "/" + s.id;
                if (id.equals(current)) { checked = targets.size(); }
                targets.add(new String[]{nb.id, s.id, nb.name + " / " + s.name});
            }
        }
        final String[] labels = new String[targets.size()];
        for (int i = 0; i < targets.size(); i++) { labels[i] = targets.get(i)[2]; }
        new AlertDialog.Builder(this)
                .setTitle("移动页面到")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        store.moveNote(n, targets.get(which)[0], targets.get(which)[1]);
                        dialog.dismiss();
                        flashNoteId = n.id;
                        Toast.makeText(MainActivity.this, "已移动到「" + labels[which] + "」", Toast.LENGTH_SHORT).show();
                        refreshList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void shareNote(Note n) {
        String content = plainOf(n, store.readNoteContent(n));
        Intent it = new Intent(Intent.ACTION_SEND);
        it.setType("text/plain");
        it.putExtra(Intent.EXTRA_SUBJECT, n.title);
        it.putExtra(Intent.EXTRA_TEXT, content);
        startActivity(Intent.createChooser(it, "分享笔记"));
    }

    private void promptRename(final Note n) {
        promptText("重命名笔记", n.title, new TextCallback() {
            @Override public void onText(String text) {
                store.renameNote(n, text);
                refreshList();
            }
        });
    }

    private void confirmDelete(final Note n) {
        new AlertDialog.Builder(this)
                .setTitle("删除笔记")
                .setMessage("确定删除「" + n.title + "」吗？此操作不可撤销。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        store.deleteNote(n);
                        store.gcImages();
                        refreshList();
                        Toast.makeText(MainActivity.this, "已删除", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void exportNote(Note n) {
        try {
            String content = store.readNoteContent(n);
            String safe = NoteStore.sanitizeName(n.title);
            boolean rich = "html".equals(n.format);
            if (rich) {
                if (!safe.toLowerCase().endsWith(".html")) { safe = safe + ".html"; }
                File target = new File(store.exportDir(), safe);
                NoteStore.writeText(target, buildChecklistHtml(n.title, inlineImages(content)));
                Toast.makeText(this, "已导出到 " + target.getAbsolutePath(), Toast.LENGTH_LONG).show();
            } else {
                if (!safe.toLowerCase().endsWith(".md")) { safe = safe + ".md"; }
                File target = new File(store.exportDir(), safe);
                NoteStore.writeText(target, content);
                Toast.makeText(this, "已导出到 " + target.getAbsolutePath(), Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private String inlineImages(String html) {
        if (html == null) { return ""; }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(src\\s*=\\s*[\"'])([^\"']*?/img/([^\"'/?#]+))([\"'])")
                .matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String data = store.imageDataUrl(m.group(3));
            if (data != null) {
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(1) + data + m.group(4)));
            } else {
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String buildChecklistHtml(String title, String body) {
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                "<title>" + TextUtil.esc(title) + "</title>" +
                "<style>body{font-family:-apple-system,'Noto Sans SC','Microsoft YaHei',sans-serif;max-width:820px;margin:0 auto;padding:24px 18px;line-height:1.75;color:#1c1b19;background:#f6f5f2}" +
                "img{max-width:100%;height:auto;border-radius:8px}table{border-collapse:collapse;width:100%}th,td{border:1px solid #e3dfd6;padding:6px 9px;text-align:left}" +
                "blockquote{border-left:3px solid #c9c3b8;margin:.8em 0;padding:.4em .9em;background:#faf8f3;color:#57534e}</style></head><body><div id=\"doc\">" +
                (body == null ? "" : body) + "</div></body></html>";
    }

    /* ------------------------ 适配器 ------------------------ */
    private class NoteAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_note, parent, false);
            }
            Note n = shown.get(position);
            TextView title = (TextView) v.findViewById(R.id.noteTitle);
            TextView kind = (TextView) v.findViewById(R.id.noteKind);
            TextView excerpt = (TextView) v.findViewById(R.id.noteExcerpt);
            TextView meta = (TextView) v.findViewById(R.id.noteMeta);

            boolean rich = "html".equals(n.format);
            title.setText(n.title == null || n.title.length() == 0 ? "未命名笔记" : n.title);
            kind.setText(rich ? "富文本" : "MD");
            String content = store.readNoteContent(n);
            String plain = plainOf(n, content);
            excerpt.setText(excerptOf(plain));
            StringBuilder m = new StringBuilder();
            m.append(TimeUtil.fmt(n.updatedAt)).append(" · ").append(plain.replaceAll("\\s+", "").length()).append(" 字");
            if (query.length() > 0) {
                // 搜索结果标明所在「笔记本 / 分区」
                Notebook nb = store.findNotebook(n.notebookId);
                if (nb != null) {
                    Notebook.Section sec = NoteStore.findSection(nb, n.sectionId);
                    m.append(" · ").append(nb.name).append(" / ").append(sec != null ? sec.name : "默认分区");
                }
            }
            meta.setText(m.toString());
            return v;
        }
    }

    private static String excerptOf(String text) {
        if (text == null) { return ""; }
        String s = text.replaceAll("```[\\s\\S]*?```", " ")
                .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", " ")
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("[*_`>#\\-\\|]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (s.length() > 110) { s = s.substring(0, 110) + "…"; }
        return s.length() == 0 ? "（空白笔记）" : s;
    }
}
