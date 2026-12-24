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
import android.text.TextWatcher;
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
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_OPEN_FILE = 1001;

    private NoteStore store;
    private ListView listView;
    private TextView subtitle;
    private View emptyState;
    private EditText searchInput;

    private final List<Note> shown = new ArrayList<Note>();
    private NoteAdapter adapter;
    private String query = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = NoteStore.get(this);
        listView = (ListView) findViewById(R.id.noteList);
        subtitle = (TextView) findViewById(R.id.homeSubtitle);
        emptyState = findViewById(R.id.emptyState);
        searchInput = (EditText) findViewById(R.id.searchInput);

        adapter = new NoteAdapter();
        listView.setAdapter(adapter);

        findViewById(R.id.btnNewNote).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startNewNote(); }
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
            @Override public void onClick(View v) { startNewNote(); }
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

        handleViewIntent(getIntent());
        setupUpdateBanner();
        silentCheckUpdate();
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
                Note n = store.createNote(title != null && title.length() > 0 ? title : "分享的笔记", text);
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
            if (FileTypes.MD.equals(kind) || FileTypes.TEXT.equals(kind)) {
                // 文本类：直接进编辑器（另存为笔记）
                Intent it = new Intent(this, NoteEditActivity.class);
                it.putExtra("openFilePath", target.getAbsolutePath());
                startActivity(it);
            } else {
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
        List<Note> all = store.getNotes();
        shown.clear();
        for (Note n : all) {
            if (query.length() == 0 || matches(n, query)) { shown.add(n); }
        }
        adapter.notifyDataSetChanged();
        subtitle.setText("共 " + all.size() + " 篇笔记");
        boolean empty = shown.isEmpty();
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private boolean matches(Note n, String q) {
        if (n.title != null && n.title.toLowerCase().contains(q)) { return true; }
        String content = store.readNoteContent(n);
        return content.toLowerCase().contains(q);
    }

    private void startNewNote() {
        Intent it = new Intent(this, NoteEditActivity.class);
        startActivity(it);
    }

    private void openNote(Note n) {
        Intent it = new Intent(this, NoteEditActivity.class);
        it.putExtra("noteId", n.id);
        startActivity(it);
    }

    private void showNoteActions(final Note n) {
        final String[] items = new String[]{"重命名", "导出为 Markdown (.md)", "分享", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(n.title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) { promptRename(n); }
                        else if (which == 1) { exportNote(n); }
                        else if (which == 2) { shareNote(n); }
                        else { confirmDelete(n); }
                    }
                })
                .show();
    }

    private void shareNote(Note n) {
        String content = store.readNoteContent(n);
        Intent it = new Intent(Intent.ACTION_SEND);
        it.setType("text/plain");
        it.putExtra(Intent.EXTRA_SUBJECT, n.title);
        it.putExtra(Intent.EXTRA_TEXT, content);
        startActivity(Intent.createChooser(it, "分享笔记"));
    }

    private void promptRename(final Note n) {
        final EditText input = new EditText(this);
        input.setText(n.title);
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("重命名笔记")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String t = input.getText().toString().trim();
                        if (t.length() > 0) {
                            store.renameNote(n, t);
                            refreshList();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(final Note n) {
        new AlertDialog.Builder(this)
                .setTitle("删除笔记")
                .setMessage("确定删除「" + n.title + "」吗？此操作不可撤销。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        store.deleteNote(n);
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
            if (!safe.toLowerCase().endsWith(".md")) { safe = safe + ".md"; }
            File target = new File(store.exportDir(), safe);
            NoteStore.writeText(target, content);
            Toast.makeText(this, "已导出到 " + target.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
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

            title.setText(n.title == null || n.title.length() == 0 ? "未命名笔记" : n.title);
            kind.setText("MD");
            String content = store.readNoteContent(n);
            excerpt.setText(excerptOf(content));
            meta.setText(TimeUtil.fmt(n.updatedAt) + " · " + wordCount(content) + " 字");
            return v;
        }
    }

    private static String excerptOf(String md) {
        if (md == null) { return ""; }
        String s = md.replaceAll("```[\\s\\S]*?```", " ")
                .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", " ")
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("^#{1,6}\\s*", "")
                .replaceAll("[*_`>#\\-\\|]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (s.length() > 110) { s = s.substring(0, 110) + "…"; }
        return s.length() == 0 ? "（空白笔记）" : s;
    }

    private static int wordCount(String s) {
        if (s == null) { return 0; }
        String t = s.replaceAll("\\s+", "");
        return t.length();
    }
}
