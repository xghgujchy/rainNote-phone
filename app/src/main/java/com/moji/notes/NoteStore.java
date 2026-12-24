package com.moji.notes;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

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
 *   files/notes/<id>.md|.html  笔记正文（Markdown 或富文本 HTML）
 *   files/notes.json           笔记元数据（标题/文件名/格式/归属笔记本与分区/时间）
 *   files/notebooks.json       笔记本/分区结构
 *   files/images/              正文引用的本地图片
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
    private final File imagesDir;
    private final File indexFile;
    private final File notebooksFile;

    private final List<Note> notes = new ArrayList<Note>();
    private final List<Notebook> notebooks = new ArrayList<Notebook>();

    private NoteStore(Context context) {
        this.ctx = context.getApplicationContext();
        this.root = new File(ctx.getFilesDir(), "");
        this.notesDir = new File(root, "notes");
        this.openDir = new File(root, "open");
        this.exportDir = new File(root, "exports");
        this.imagesDir = new File(root, "images");
        this.indexFile = new File(root, "notes.json");
        this.notebooksFile = new File(root, "notebooks.json");
        if (!notesDir.exists()) { notesDir.mkdirs(); }
        if (!openDir.exists()) { openDir.mkdirs(); }
        if (!exportDir.exists()) { exportDir.mkdirs(); }
        if (!imagesDir.exists()) { imagesDir.mkdirs(); }
        loadNotebooks();
        loadIndex();
        migrate();
    }

    public static synchronized NoteStore get(Context context) {
        if (instance == null) {
            instance = new NoteStore(context);
        }
        return instance;
    }

    private static String newId(String prefix) {
        return prefix + System.currentTimeMillis() + "_" + Integer.toHexString((int) (Math.random() * 0xFFFFFF));
    }

    /* ------------------------ 笔记本 / 分区 ------------------------ */
    private void loadNotebooks() {
        notebooks.clear();
        if (!notebooksFile.exists()) { return; }
        try {
            String json = readText(notebooksFile);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Notebook nb = new Notebook();
                nb.id = o.optString("id");
                nb.name = o.optString("name");
                nb.createdAt = o.optLong("createdAt");
                JSONArray secs = o.optJSONArray("sections");
                if (secs != null) {
                    for (int j = 0; j < secs.length(); j++) {
                        JSONObject s = secs.getJSONObject(j);
                        Notebook.Section sec = new Notebook.Section();
                        sec.id = s.optString("id");
                        sec.name = s.optString("name");
                        sec.createdAt = s.optLong("createdAt");
                        if (sec.id.length() > 0) { nb.sections.add(sec); }
                    }
                }
                if (nb.id.length() > 0) { notebooks.add(nb); }
            }
        } catch (Exception e) {
            notebooks.clear();
        }
    }

    public synchronized void saveNotebooks() {
        try {
            JSONArray arr = new JSONArray();
            for (Notebook nb : notebooks) {
                JSONObject o = new JSONObject();
                o.put("id", nb.id);
                o.put("name", nb.name);
                o.put("createdAt", nb.createdAt);
                JSONArray secs = new JSONArray();
                for (Notebook.Section s : nb.sections) {
                    JSONObject so = new JSONObject();
                    so.put("id", s.id);
                    so.put("name", s.name);
                    so.put("createdAt", s.createdAt);
                    secs.put(so);
                }
                o.put("sections", secs);
                arr.put(o);
            }
            File tmp = new File(notebooksFile.getAbsolutePath() + ".tmp");
            writeText(tmp, arr.toString());
            if (notebooksFile.exists()) { notebooksFile.delete(); }
            tmp.renameTo(notebooksFile);
        } catch (Exception e) { /* 忽略 */ }
    }

    /** 补齐默认笔记本/分区，并为缺失归属的旧笔记分配默认位置 */
    private void migrate() {
        boolean changed = false;
        if (notebooks.isEmpty()) {
            notebooks.add(newDefaultNotebook("我的笔记本"));
            changed = true;
        }
        for (Notebook nb : notebooks) {
            if (nb.sections.isEmpty()) {
                nb.sections.add(newSection("默认分区"));
                changed = true;
            }
        }
        Notebook first = notebooks.get(0);
        for (Note n : notes) {
            if (n.format == null || (!n.format.equals("html") && !n.format.equals("md"))) { n.format = "md"; changed = true; }
            Notebook nb = findNotebook(n.notebookId);
            if (nb == null) {
                n.notebookId = first.id;
                n.sectionId = first.sections.get(0).id;
                changed = true;
            } else if (findSection(nb, n.sectionId) == null) {
                n.sectionId = nb.sections.get(0).id;
                changed = true;
            }
        }
        if (changed) { saveNotebooks(); saveIndex(); }
    }

    private static Notebook newDefaultNotebook(String name) {
        Notebook nb = new Notebook();
        nb.id = newId("nb");
        nb.name = name;
        nb.createdAt = System.currentTimeMillis();
        nb.sections.add(newSection("默认分区"));
        return nb;
    }

    private static Notebook.Section newSection(String name) {
        Notebook.Section s = new Notebook.Section();
        s.id = newId("sec");
        s.name = name;
        s.createdAt = System.currentTimeMillis();
        return s;
    }

    public synchronized List<Notebook> getNotebooks() {
        return new ArrayList<Notebook>(notebooks);
    }

    public synchronized Notebook findNotebook(String id) {
        for (Notebook nb : notebooks) { if (nb.id.equals(id)) { return nb; } }
        return null;
    }

    public static Notebook.Section findSection(Notebook nb, String sectionId) {
        if (nb == null) { return null; }
        for (Notebook.Section s : nb.sections) { if (s.id.equals(sectionId)) { return s; } }
        return null;
    }

    public synchronized Notebook addNotebook(String name) {
        Notebook nb = newDefaultNotebook(name == null || name.trim().length() == 0 ? "未命名笔记本" : name.trim());
        notebooks.add(nb);
        saveNotebooks();
        return nb;
    }

    public synchronized Notebook renameNotebook(String id, String name) {
        Notebook nb = findNotebook(id);
        if (nb == null || name == null || name.trim().length() == 0) { return null; }
        nb.name = name.trim();
        saveNotebooks();
        return nb;
    }

    public synchronized boolean deleteNotebook(String id) {
        Notebook nb = findNotebook(id);
        if (nb == null) { return false; }
        notebooks.remove(nb);
        if (notebooks.isEmpty()) { notebooks.add(newDefaultNotebook("我的笔记本")); }
        Notebook target = notebooks.get(0);
        String targetSec = target.sections.get(0).id;
        for (Note n : notes) {
            if (id.equals(n.notebookId)) { n.notebookId = target.id; n.sectionId = targetSec; }
        }
        saveNotebooks();
        saveIndex();
        return true;
    }

    public synchronized Notebook.Section addSection(String notebookId, String name) {
        Notebook nb = findNotebook(notebookId);
        if (nb == null) { return null; }
        Notebook.Section s = newSection(name == null || name.trim().length() == 0 ? "未命名分区" : name.trim());
        nb.sections.add(s);
        saveNotebooks();
        return s;
    }

    public synchronized Notebook.Section renameSection(String notebookId, String sectionId, String name) {
        Notebook nb = findNotebook(notebookId);
        Notebook.Section s = findSection(nb, sectionId);
        if (s == null || name == null || name.trim().length() == 0) { return null; }
        s.name = name.trim();
        saveNotebooks();
        return s;
    }

    public synchronized boolean deleteSection(String notebookId, String sectionId) {
        Notebook nb = findNotebook(notebookId);
        Notebook.Section s = findSection(nb, sectionId);
        if (s == null) { return false; }
        nb.sections.remove(s);
        if (nb.sections.isEmpty()) { nb.sections.add(newSection("默认分区")); }
        String target = nb.sections.get(0).id;
        for (Note n : notes) {
            if (notebookId.equals(n.notebookId) && sectionId.equals(n.sectionId)) { n.sectionId = target; }
        }
        saveNotebooks();
        saveIndex();
        return true;
    }

    public synchronized void moveNote(Note n, String notebookId, String sectionId) {
        Notebook nb = findNotebook(notebookId);
        if (nb == null) { return; }
        Notebook.Section s = findSection(nb, sectionId);
        if (s == null) { s = nb.sections.get(0); }
        n.notebookId = nb.id;
        n.sectionId = s.id;
        saveIndex();
    }

    /** 笔记本下所有页面数量（含全部分区） */
    public synchronized int countInNotebook(String notebookId) {
        int c = 0;
        for (Note n : notes) { if (notebookId.equals(n.notebookId)) { c++; } }
        return c;
    }

    public synchronized int countInSection(String notebookId, String sectionId) {
        int c = 0;
        for (Note n : notes) { if (notebookId.equals(n.notebookId) && sectionId.equals(n.sectionId)) { c++; } }
        return c;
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
                String fmt = o.optString("format", "md");
                n.format = "html".equals(fmt) ? "html" : "md";
                n.notebookId = o.optString("notebookId", "");
                n.sectionId = o.optString("sectionId", "");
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
                o.put("format", "html".equals(n.format) ? "html" : "md");
                o.put("notebookId", n.notebookId == null ? "" : n.notebookId);
                o.put("sectionId", n.sectionId == null ? "" : n.sectionId);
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

    /** 某笔记本 / 分区下的页面（notebookId 为 null 时返回全部） */
    public synchronized List<Note> getNotesIn(String notebookId, String sectionId) {
        List<Note> all = getNotes();
        if (notebookId == null) { return all; }
        List<Note> out = new ArrayList<Note>();
        for (Note n : all) {
            if (!notebookId.equals(n.notebookId)) { continue; }
            if (sectionId != null && !sectionId.equals(n.sectionId)) { continue; }
            out.add(n);
        }
        return out;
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
        return createNote(title, content, "md", null, null);
    }

    /** 在指定笔记本 / 分区下新建页面；format 为 'md' 或 'html' */
    public synchronized Note createNote(String title, String content, String format, String notebookId, String sectionId) {
        long now = System.currentTimeMillis();
        Note n = new Note();
        n.id = "n" + now + "_" + Integer.toHexString((int) (Math.random() * 0xFFFFFF));
        n.title = (title == null || title.length() == 0) ? ("html".equals(format) ? "未命名页面" : "未命名笔记") : title;
        n.format = "html".equals(format) ? "html" : "md";
        n.fileName = n.id + ("html".equals(n.format) ? ".html" : ".md");
        Notebook nb = findNotebook(notebookId);
        if (nb == null) { nb = notebooks.get(0); }
        Notebook.Section sec = findSection(nb, sectionId);
        if (sec == null) { sec = nb.sections.get(0); }
        n.notebookId = nb.id;
        n.sectionId = sec.id;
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

    /* ------------------------ 本地图片（正文中引用） ------------------------ */
    public File imagesDir() { return imagesDir; }

    public static String mimeOfImage(String name) {
        String e = FileTypes.extOf(name);
        if (e.equals("png")) { return "image/png"; }
        if (e.equals("jpg") || e.equals("jpeg")) { return "image/jpeg"; }
        if (e.equals("gif")) { return "image/gif"; }
        if (e.equals("webp")) { return "image/webp"; }
        if (e.equals("bmp")) { return "image/bmp"; }
        if (e.equals("svg")) { return "image/svg+xml"; }
        return "application/octet-stream";
    }

    private static String imageExt(String mime) {
        if (mime == null) { return "png"; }
        String m = mime.toLowerCase();
        if (m.contains("jpeg") || m.contains("jpg")) { return "jpg"; }
        if (m.contains("gif")) { return "gif"; }
        if (m.contains("webp")) { return "webp"; }
        if (m.contains("bmp")) { return "bmp"; }
        if (m.contains("svg")) { return "svg"; }
        return "png";
    }

    private String uniqueImageName(String ext) {
        return "img_" + System.currentTimeMillis() + "_" + Integer.toHexString((int) (Math.random() * 0xFFFFFF)) + "." + ext;
    }

    /** 把外部 Uri 的图片复制到 files/images/，返回保存后的文件名；失败返回 null */
    public synchronized String importImageUri(Context context, android.net.Uri uri) {
        try {
            InputStream in = context.getContentResolver().openInputStream(uri);
            if (in == null) { return null; }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
            in.close();
            byte[] data = bos.toByteArray();
            String mime = context.getContentResolver().getType(uri);
            if (mime == null || !mime.startsWith("image/")) {
                // 从字节头推断常见格式
                if (data.length > 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P') { mime = "image/png"; }
                else if (data.length > 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) { mime = "image/jpeg"; }
                else if (data.length > 4 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F') { mime = "image/gif"; }
                else if (data.length > 12 && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') { mime = "image/webp"; }
                else { mime = "image/png"; }
            }
            String name = uniqueImageName(imageExt(mime));
            writeBytes(new File(imagesDir, name), data);
            return name;
        } catch (Exception e) {
            return null;
        }
    }

    /** 把 base64 dataURL 图片保存到 files/images/ */
    public synchronized String saveImageDataUrl(String dataUrl) {
        try {
            if (dataUrl == null) { return null; }
            int comma = dataUrl.indexOf(',');
            String head = comma > 0 ? dataUrl.substring(0, comma) : "data:image/png;base64";
            String b64 = comma > 0 ? dataUrl.substring(comma + 1) : dataUrl;
            String mime = head;
            int semi = head.indexOf(';');
            if (semi > 0) { mime = head.substring(0, semi); }
            byte[] data = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            if (data.length == 0) { return null; }
            String name = uniqueImageName(imageExt(mime));
            writeBytes(new File(imagesDir, name), data);
            return name;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 读取本地图片为 base64 dataURL（用于导出时内嵌图片 / 预览） */
    public synchronized String imageDataUrl(String name) {
        if (name == null) { return null; }
        name = name.replace("!", "").replace("\\", "/");
        int slash = name.lastIndexOf('/');
        if (slash >= 0) { name = name.substring(slash + 1); }
        File f = new File(imagesDir, name);
        if (!f.exists()) { return null; }
        try {
            byte[] data = readBytes(f);
            return "data:" + mimeOfImage(name) + ";base64," + android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized File imageFile(String name) {
        if (name == null) { return null; }
        name = name.replace("\\", "/");
        int slash = name.lastIndexOf('/');
        if (slash >= 0) { name = name.substring(slash + 1); }
        if (name.length() == 0 || name.contains("..")) { return null; }
        return new File(imagesDir, name);
    }

    /** 删除未被任何正文引用的图片，返回删除数量 */
    public synchronized int gcImages() {
        int removed = 0;
        File[] files = imagesDir.listFiles();
        if (files == null) { return 0; }
        List<String> contents = new ArrayList<String>();
        for (Note n : notes) { contents.add(readNoteContent(n)); }
        for (File f : files) {
            boolean used = false;
            for (String c : contents) { if (c.contains(f.getName())) { used = true; break; } }
            if (!used && f.delete()) { removed++; }
        }
        return removed;
    }

    /** 读图片并按最大尺寸采样压缩成 JPEG 字节（用于 OCR / 压缩上传等扩展场景，保留备用） */
    public static byte[] downscaleImage(File f, int maxSide, int quality) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
            int sample = 1;
            int side = Math.max(opts.outWidth, opts.outHeight);
            while (side / sample > maxSide) { sample *= 2; }
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (bmp == null) { return null; }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Throwable e) {
            return null;
        }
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
        return decodeText(readBytes(f));
    }

    /**
     * 字节 → 文本：自动识别 BOM / UTF-8 / GB18030（GBK 超集，Windows 中文 txt 常见）、UTF-16。
     * 严格按 UTF-8 解码失败（存在非法字节）时才回退 GB18030，避免正常 UTF-8 被误判。
     */
    public static String decodeText(byte[] data) {
        if (data == null || data.length == 0) { return ""; }
        int n = data.length;
        if (n >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, n - 3, StandardCharsets.UTF_8);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, 2, n - 2, StandardCharsets.UTF_16LE);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, 2, n - 2, StandardCharsets.UTF_16BE);
        }
        // 无 BOM 的 UTF-16：ASCII 文本会出现大量 NUL 字节（奇/偶位为 0）
        if (n >= 4) {
            int zerosEven = 0, zerosOdd = 0;
            int sample = Math.min(n, 4096);
            for (int i = 0; i < sample; i++) {
                if (data[i] == 0) {
                    if ((i & 1) == 0) { zerosEven++; } else { zerosOdd++; }
                }
            }
            if (zerosOdd > sample / 4 || zerosEven > sample / 4) {
                String u16 = decodeStrict(data, zerosOdd > zerosEven ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE);
                if (u16 != null) { return u16; }
            }
        }
        String utf8 = decodeStrict(data, StandardCharsets.UTF_8);
        if (utf8 != null) { return utf8; }
        try {
            String gb = decodeStrict(data, java.nio.charset.Charset.forName("GB18030"));
            if (gb != null) { return gb; }
        } catch (Exception e) { /* 无 GB18030 支持时忽略 */ }
        return new String(data, StandardCharsets.UTF_8);
    }

    private static String decodeStrict(byte[] data, java.nio.charset.Charset cs) {
        try {
            java.nio.charset.CharsetDecoder dec = cs.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            return dec.decode(java.nio.ByteBuffer.wrap(data)).toString();
        } catch (Exception e) {
            return null;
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
