package com.moji.notes;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 笔记与文件存储
 * 结构：
 *   files/notes/<id>.md        笔记正文（Markdown）
 *   files/notes.json           笔记元数据（标题/文件名/时间）
 *   files/open/<name>          从外部打开后复制的文件副本
 *   files/exports/<name>       导出文件
 */
public class NoteStore {
    private static NoteStore instance;

    private final Context ctx;
    private final File root;
    private final File notesDir;
    private final File openDir;
    private final File exportDir;
    private final File indexFile;

    private final List<Note> notes = new ArrayList<Note>();

    private NoteStore(Context context) {
        this.ctx = context.getApplicationContext();
        this.root = new File(ctx.getFilesDir(), "");
        this.notesDir = new File(root, "notes");
        this.openDir = new File(root, "open");
        this.exportDir = new File(root, "exports");
        this.indexFile = new File(root, "notes.json");
        if (!notesDir.exists()) { notesDir.mkdirs(); }
        if (!openDir.exists()) { openDir.mkdirs(); }
        if (!exportDir.exists()) { exportDir.mkdirs(); }
        loadIndex();
    }

    public static synchronized NoteStore get(Context context) {
        if (instance == null) {
            instance = new NoteStore(context);
        }
        return instance;
    }

    /* ------------------------ 索引 ------------------------ */
    private void loadIndex() {
        notes.clear();
        if (!indexFile.exists()) { return; }
        try {
            String json = readText(indexFile);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Note n = new Note();
                n.id = o.optString("id");
                n.title = o.optString("title");
                n.fileName = o.optString("fileName");
                n.createdAt = o.optLong("createdAt");
                n.updatedAt = o.optLong("updatedAt");
                if (n.id.length() > 0) { notes.add(n); }
            }
        } catch (Exception e) {
            notes.clear();
        }
    }

    public synchronized void saveIndex() {
        try {
            JSONArray arr = new JSONArray();
            for (Note n : notes) {
                JSONObject o = new JSONObject();
                o.put("id", n.id);
                o.put("title", n.title);
                o.put("fileName", n.fileName);
                o.put("createdAt", n.createdAt);
                o.put("updatedAt", n.updatedAt);
                arr.put(o);
            }
            File tmp = new File(indexFile.getAbsolutePath() + ".tmp");
            writeText(tmp, arr.toString());
            if (indexFile.exists()) { indexFile.delete(); }
            tmp.renameTo(indexFile);
        } catch (Exception e) {
            /* 忽略：下次保存会重试 */
        }
    }

    /* ------------------------ 笔记 ------------------------ */
    public synchronized List<Note> getNotes() {
        List<Note> copy = new ArrayList<Note>(notes);
        java.util.Collections.sort(copy, new java.util.Comparator<Note>() {
            @Override public int compare(Note a, Note b) {
                if (a.updatedAt == b.updatedAt) { return 0; }
                return a.updatedAt > b.updatedAt ? -1 : 1;
            }
        });
        return copy;
    }

    public synchronized Note getNote(String id) {
        for (Note n : notes) {
            if (n.id.equals(id)) { return n; }
        }
        return null;
    }

    public synchronized File noteFile(Note n) {
        return new File(notesDir, n.fileName);
    }

    public synchronized String readNoteContent(Note n) {
        File f = noteFile(n);
        if (!f.exists()) { return ""; }
        try { return readText(f); } catch (Exception e) { return ""; }
    }

    public synchronized Note createNote(String title, String content) {
        long now = System.currentTimeMillis();
        Note n = new Note();
        n.id = "n" + now + "_" + Integer.toHexString((int) (Math.random() * 0xFFFFFF));
        n.title = (title == null || title.length() == 0) ? "未命名笔记" : title;
        n.fileName = n.id + ".md";
        n.createdAt = now;
        n.updatedAt = now;
        notes.add(n);
        try {
            writeText(new File(notesDir, n.fileName), content == null ? "" : content);
        } catch (Exception e) { /* 忽略 */ }
        saveIndex();
        return n;
    }

    public synchronized void updateNote(Note n, String title, String content) {
        if (title != null && title.length() > 0) { n.title = title; }
        n.updatedAt = System.currentTimeMillis();
        try {
            writeText(new File(notesDir, n.fileName), content == null ? "" : content);
        } catch (Exception e) { /* 忽略 */ }
        saveIndex();
    }

    public synchronized void renameNote(Note n, String title) {
        if (title != null && title.length() > 0) {
            n.title = title;
            n.updatedAt = System.currentTimeMillis();
            saveIndex();
        }
    }

    public synchronized void deleteNote(Note n) {
        notes.remove(n);
        File f = noteFile(n);
        if (f.exists()) { f.delete(); }
        saveIndex();
    }

    /* ------------------------ 外部文件副本 ------------------------ */
    public File openDir() { return openDir; }

    public File exportDir() { return exportDir; }

    public File newOpenFile(String name) {
        String safe = sanitizeName(name);
        File f = new File(openDir, safe);
        // 同名则加序号
        int idx = 1;
        String base = safe;
        String ext = "";
        int dot = safe.lastIndexOf('.');
        if (dot > 0) { base = safe.substring(0, dot); ext = safe.substring(dot); }
        while (f.exists()) {
            f = new File(openDir, base + "_" + (idx++) + ext);
        }
        return f;
    }

    public static String sanitizeName(String name) {
        if (name == null || name.length() == 0) { return "file"; }
        return name.replace('/', '_').replace('\\', '_').replace(':', '_')
                .replace('*', '_').replace('?', '_').replace('"', '_')
                .replace('<', '_').replace('>', '_').replace('|', '_').trim();
    }

    /* ------------------------ 工具 ------------------------ */
    public static String readText(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }

    public static void writeText(File f, String text) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) { parent.mkdirs(); }
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            try { out.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }

    public static void writeBytes(File f, byte[] data) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) { parent.mkdirs(); }
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(data == null ? new byte[0] : data);
            out.flush();
        } finally {
            try { out.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }

    public static byte[] readBytes(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
            return bos.toByteArray();
        } finally {
            try { in.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }
}
