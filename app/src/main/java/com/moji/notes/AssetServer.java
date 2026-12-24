package com.moji.notes;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 轻量本地文件服务（127.0.0.1 随机端口）
 * 用于向 WebView 提供 assets 里的页面/脚本，以及「当前打开文件」的只读字节流。
 * 路由：
 *   /web/* /js/* /css/*   -> assets 目录
 *   /rich/<name>          -> files/rich/ 下的富文本编辑器页面
 *   /img/<name>           -> files/images/ 下的本地图片（正文图片）
 *   /file                 -> 当前正在查看的文件内容
 *   /text                 -> 当前正在查看的文件内容（强制 UTF-8 文本）
 *   /ping                 -> 健康检查
 */
public class AssetServer {
    private static final String TAG = "MojiAsset";
    private static AssetServer instance;

    private final Context ctx;
    private ServerSocket server;
    private Thread thread;
    private int port = 0;
    private volatile File currentFile;
    /** 阅读模式使用的纯文本（已由原生层统一转成 UTF-8 文本，md/富文本已抽取为纯文本） */
    private volatile String readerText;
    private File richDir;
    private File imagesDir;
    private volatile boolean running = false;
    private volatile boolean starting = false;

    private AssetServer(Context context) {
        this.ctx = context.getApplicationContext();
        this.richDir = new File(ctx.getFilesDir(), "rich");
        this.imagesDir = new File(ctx.getFilesDir(), "images");
        if (!richDir.exists()) { richDir.mkdirs(); }
        if (!imagesDir.exists()) { imagesDir.mkdirs(); }
    }

    public File richDir() { return richDir; }
    public File imagesDir() { return imagesDir; }

    public static synchronized AssetServer get(Context context) {
        if (instance == null) { instance = new AssetServer(context); }
        return instance;
    }

    public void setCurrentFile(File f) { this.currentFile = f; }

    public void setReaderText(String text) { this.readerText = text; }
    public String getReaderText() { return readerText; }

    public int getPort() { return port; }

    public String baseUrl() { return "http://127.0.0.1:" + port; }

    public synchronized void start() {
        if (running || starting) { return; }
        starting = true;
        final Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
                    port = server.getLocalPort();
                    running = true;
                    starting = false;
                    acceptLoop();
                } catch (Exception e) {
                    Log.e(TAG, "start failed: " + e.getMessage());
                    running = false;
                    starting = false;
                }
            }
        }, "moji-asset-server");
        t.setDaemon(true);
        t.start();
    }

    /** 等待服务就绪（最多 timeoutMs 毫秒），返回端口；失败返回 -1 */
    public int awaitPort(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!running && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(15); } catch (InterruptedException e) { break; }
        }
        return running ? port : -1;
    }

    public synchronized void stop() {
        running = false;
        if (server != null) {
            try { server.close(); } catch (Exception e) { /* 忽略 */ }
            server = null;
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket client = server.accept();
                Thread t = new Thread(new Runnable() {
                    @Override public void run() { handle(client); }
                });
                t.setDaemon(true);
                t.start();
            } catch (Exception e) {
                if (running) { Log.w(TAG, "accept: " + e.getMessage()); }
            }
        }
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(8000);
            InputStream in = client.getInputStream();
            String requestLine = readLine(in);
            if (requestLine == null) { return; }
            String path = "/";
            String[] parts = requestLine.split(" ");
            if (parts.length >= 2) { path = parts[1]; }
            // 读掉请求头
            String line;
            while ((line = readLine(in)) != null && line.length() > 0) { /* 丢弃 */ }
            int q = path.indexOf('?');
            if (q >= 0) { path = path.substring(0, q); }
            path = URLDecoder.decode(path, "UTF-8");

            OutputStream out = client.getOutputStream();
            if (path.equals("/ping")) {
                send(out, 200, "text/plain; charset=utf-8", "pong".getBytes("UTF-8"));
            } else if (path.equals("/file")) {
                serveCurrent(out, false);
            } else if (path.equals("/text")) {
                serveCurrent(out, true);
            } else if (path.equals("/reader")) {
                String rt = readerText;
                if (rt == null) {
                    send(out, 404, "text/plain; charset=utf-8", "no reader text".getBytes("UTF-8"));
                } else {
                    send(out, 200, "text/plain; charset=utf-8", rt.getBytes("UTF-8"));
                }
            } else if (path.startsWith("/rich/")) {
                serveLocal(out, richDir, path.substring("/rich/".length()));
            } else if (path.startsWith("/img/")) {
                serveLocal(out, imagesDir, path.substring("/img/".length()));
            } else {
                serveAsset(out, path);
            }
        } catch (Exception e) {
            Log.w(TAG, "handle: " + e.getMessage());
        } finally {
            try { client.close(); } catch (Exception e) { /* 忽略 */ }
        }
    }

    private void serveCurrent(OutputStream out, boolean asText) throws IOException {
        File f = currentFile;
        if (f == null || !f.exists()) {
            send(out, 404, "text/plain; charset=utf-8", "no file".getBytes("UTF-8"));
            return;
        }
        if (asText) {
            // 文本途经统一解码（UTF-8 / GBK / UTF-16）后按 UTF-8 输出，避免中文 txt 乱码
            byte[] text = NoteStore.readText(f).getBytes("UTF-8");
            send(out, 200, "text/plain; charset=utf-8", text);
            return;
        }
        byte[] data = NoteStore.readBytes(f);
        send(out, 200, FileTypes.mimeOf(f.getName()), data);
    }

    /** 提供本地目录（富文本编辑页 / 图片）中的文件，做目录越界校验 */
    private void serveLocal(OutputStream out, File baseDir, String rel) throws IOException {
        String name = rel;
        int slash = name.lastIndexOf('/');
        if (slash >= 0) { name = name.substring(slash + 1); }
        if (name.length() == 0 || name.contains("..") || name.indexOf('\\') >= 0) {
            send(out, 404, "text/plain; charset=utf-8", "not found".getBytes("UTF-8"));
            return;
        }
        File f = new File(baseDir, name);
        if (!f.exists() || !f.isFile()) {
            send(out, 404, "text/plain; charset=utf-8", ("not found: " + name).getBytes("UTF-8"));
            return;
        }
        byte[] data = NoteStore.readBytes(f);
        String mime = mimeForAsset(name);
        if (mime.equals("application/octet-stream")) { mime = NoteStore.mimeOfImage(name); }
        send(out, 200, mime, data);
    }

    private void serveAsset(OutputStream out, String path) throws IOException {
        String rel = path.startsWith("/") ? path.substring(1) : path;
        if (rel.length() == 0 || rel.endsWith("/")) { rel = rel + "index.html"; }
        AssetManager am = ctx.getAssets();
        try {
            InputStream in = am.open(rel);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); }
            in.close();
            send(out, 200, mimeForAsset(rel), bos.toByteArray());
        } catch (IOException e) {
            send(out, 404, "text/plain; charset=utf-8", ("not found: " + rel).getBytes("UTF-8"));
        }
    }

    private static String mimeForAsset(String path) {
        String e = FileTypes.extOf(path);
        if (e.equals("html") || e.equals("htm")) { return "text/html; charset=utf-8"; }
        if (e.equals("js") || e.equals("mjs")) { return "application/javascript; charset=utf-8"; }
        if (e.equals("css")) { return "text/css; charset=utf-8"; }
        if (e.equals("json")) { return "application/json; charset=utf-8"; }
        if (e.equals("png")) { return "image/png"; }
        if (e.equals("jpg") || e.equals("jpeg")) { return "image/jpeg"; }
        if (e.equals("gif")) { return "image/gif"; }
        if (e.equals("webp")) { return "image/webp"; }
        if (e.equals("bmp")) { return "image/bmp"; }
        if (e.equals("svg")) { return "image/svg+xml"; }
        if (e.equals("woff2")) { return "font/woff2"; }
        if (e.equals("ttf")) { return "font/ttf"; }
        return "application/octet-stream";
    }

    private static void send(OutputStream out, int code, String mime, byte[] body) throws IOException {
        String reason = code == 200 ? "OK" : (code == 404 ? "Not Found" : "Error");
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(" ").append(reason).append("\r\n");
        sb.append("Content-Type: ").append(mime).append("\r\n");
        sb.append("Content-Length: ").append(body.length).append("\r\n");
        sb.append("Cache-Control: no-store\r\n");
        sb.append("Access-Control-Allow-Origin: *\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') { break; }
            if (c != '\r') { bos.write(c); }
            if (bos.size() > 16384) { break; }
        }
        if (!any) { return null; }
        return new String(bos.toByteArray(), "UTF-8");
    }
}
