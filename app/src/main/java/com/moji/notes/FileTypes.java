package com.moji.notes;

import java.util.Locale;

/** 文件类型判定：把扩展名归并为内置查看器可处理的 kind */
public class FileTypes {

    public static final String MD = "md";
    public static final String TEXT = "text";
    public static final String DOCX = "docx";
    public static final String SHEET = "sheet";
    public static final String PPTX = "pptx";
    public static final String EPUB = "epub";
    public static final String PDF = "pdf";
    public static final String IMAGE = "image";
    public static final String AUDIO = "audio";
    public static final String VIDEO = "video";
    public static final String LEGACY = "legacy";
    public static final String UNKNOWN = "unknown";

    public static String extOf(String path) {
        if (path == null) { return ""; }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot <= 0) { return ""; }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static String nameOf(String path) {
        if (path == null) { return ""; }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    public static String kindOf(String path) {
        String e = extOf(path);
        if (e.length() == 0) { return UNKNOWN; }
        if (e.equals("md") || e.equals("markdown") || e.equals("mdown")) { return MD; }
        if (e.equals("txt") || e.equals("log") || e.equals("ini") || e.equals("cfg") || e.equals("conf")
                || e.equals("csv") || e.equals("tsv") || e.equals("html") || e.equals("htm")
                || e.equals("xml") || e.equals("svg") || e.equals("json") || e.equals("js") || e.equals("mjs")
                || e.equals("ts") || e.equals("css") || e.equals("scss") || e.equals("less")
                || e.equals("py") || e.equals("java") || e.equals("c") || e.equals("h") || e.equals("cpp")
                || e.equals("cc") || e.equals("hpp") || e.equals("cs") || e.equals("go") || e.equals("rs")
                || e.equals("rb") || e.equals("php") || e.equals("sh") || e.equals("sql") || e.equals("yml")
                || e.equals("yaml") || e.equals("toml") || e.equals("kt") || e.equals("swift")
                || e.equals("lua") || e.equals("r") || e.equals("dart") || e.equals("bat") || e.equals("ps1")
                || e.equals("vue") || e.equals("jsx") || e.equals("gradle") || e.equals("properties")) {
            return TEXT;
        }
        if (e.equals("docx")) { return DOCX; }
        if (e.equals("xlsx") || e.equals("xlsm") || e.equals("xls") || e.equals("ods")) { return SHEET; }
        if (e.equals("pptx")) { return PPTX; }
        if (e.equals("epub")) { return EPUB; }
        if (e.equals("pdf")) { return PDF; }
        if (e.equals("png") || e.equals("jpg") || e.equals("jpeg") || e.equals("gif")
                || e.equals("webp") || e.equals("bmp") || e.equals("ico") || e.equals("heic")) {
            return IMAGE;
        }
        if (e.equals("mp3") || e.equals("wav") || e.equals("ogg") || e.equals("m4a")
                || e.equals("flac") || e.equals("aac") || e.equals("amr")) {
            return AUDIO;
        }
        if (e.equals("mp4") || e.equals("webm") || e.equals("mkv") || e.equals("3gp")
                || e.equals("mov") || e.equals("avi")) {
            return VIDEO;
        }
        if (e.equals("doc") || e.equals("xls") || e.equals("ppt") || e.equals("rtf")
                || e.equals("odt") || e.equals("ods") || e.equals("odp") || e.equals("wps")
                || e.equals("et") || e.equals("dps") || e.equals("zip") || e.equals("rar")
                || e.equals("7z") || e.equals("tar") || e.equals("gz")) {
            return LEGACY;
        }
        return UNKNOWN;
    }

    public static String labelOf(String path) {
        String e = extOf(path);
        return e.length() == 0 ? "文件" : e.toUpperCase(Locale.ROOT);
    }

    public static String mimeOf(String path) {
        String e = extOf(path);
        if (e.equals("pdf")) { return "application/pdf"; }
        if (e.equals("png")) { return "image/png"; }
        if (e.equals("jpg") || e.equals("jpeg")) { return "image/jpeg"; }
        if (e.equals("gif")) { return "image/gif"; }
        if (e.equals("webp")) { return "image/webp"; }
        if (e.equals("svg")) { return "image/svg+xml"; }
        if (e.equals("html") || e.equals("htm")) { return "text/html"; }
        if (e.equals("txt") || e.equals("md") || e.equals("log")) { return "text/plain"; }
        if (e.equals("json")) { return "application/json"; }
        if (e.equals("docx")) { return "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; }
        if (e.equals("xlsx")) { return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"; }
        if (e.equals("pptx")) { return "application/vnd.openxmlformats-officedocument.presentationml.presentation"; }
        if (e.equals("epub")) { return "application/epub+zip"; }
        if (e.equals("zip")) { return "application/zip"; }
        if (e.equals("mp3")) { return "audio/mpeg"; }
        if (e.equals("mp4")) { return "video/mp4"; }
        if (e.equals("apk")) { return "application/vnd.android.package-archive"; }
        return "application/octet-stream";
    }

    public static boolean isEditableText(String path) {
        String k = kindOf(path);
        return k.equals(MD) || k.equals(TEXT);
    }

    /** 可以把该文件「转为笔记」的类型 */
    public static boolean canConvertToNote(String kind) {
        return kind.equals(MD) || kind.equals(TEXT) || kind.equals(DOCX)
                || kind.equals(SHEET) || kind.equals(PPTX) || kind.equals(EPUB);
    }
}
