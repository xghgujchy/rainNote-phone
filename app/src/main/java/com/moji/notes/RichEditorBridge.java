package com.moji.notes;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;

/**
 * 富文本编辑页（WebView contenteditable）与原生层的桥接：
 *  - 读取初始内容 / 标题（同步）
 *  - 保存 / 取消 / 切换预览 / 字数统计
 *  - 从相册选图（异步回调页面插入）/ 粘贴图片（同步保存）
 *  - 接入 Markdown 语法提示页
 */
public class RichEditorBridge {

    public interface Host {
        void onRichChanged(String html, int words);
        void onRichSave(String html, String title);
        void onRichCancel();
        void onRichPreview(boolean preview);
        void onRichPickImage();
        void onRichGuide();
    }

    private final Activity activity;
    private final Host host;
    private final NoteStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String initialHtml = "";
    private volatile String initialTitle = "";
    private volatile boolean pageReady = false;

    public RichEditorBridge(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.store = NoteStore.get(activity);
    }

    public void setInitial(String html, String title) {
        this.initialHtml = html == null ? "" : html;
        this.initialTitle = title == null ? "" : title;
    }

    public void setPageReady(boolean v) { this.pageReady = v; }
    public boolean isPageReady() { return pageReady; }

    /* ---------- 以下方法由页面 JS 调用（WebView 的 JavaBridge 线程） ---------- */

    @JavascriptInterface
    public String getInitialHtml() { return initialHtml; }

    @JavascriptInterface
    public String getInitialTitle() { return initialTitle; }

    @JavascriptInterface
    public void onReady() {
        pageReady = true;
    }

    @JavascriptInterface
    public void onChanged(final String html, final int words) {
        main.post(new Runnable() {
            @Override public void run() { host.onRichChanged(html == null ? "" : html, words); }
        });
    }

    @JavascriptInterface
    public void save(final String html, final String title) {
        main.post(new Runnable() {
            @Override public void run() { host.onRichSave(html == null ? "" : html, title == null ? "" : title); }
        });
    }

    @JavascriptInterface
    public void cancel() {
        main.post(new Runnable() {
            @Override public void run() { host.onRichCancel(); }
        });
    }

    @JavascriptInterface
    public void onPreview(final boolean preview) {
        main.post(new Runnable() {
            @Override public void run() { host.onRichPreview(preview); }
        });
    }

    @JavascriptInterface
    public void pickImage() {
        main.post(new Runnable() {
            @Override public void run() { host.onRichPickImage(); }
        });
    }

    /** 粘贴的 base64 图片同步保存到本地 images/，返回文件名（失败返回空串） */
    @JavascriptInterface
    public String saveImageDataUrl(String dataUrl) {
        try {
            String name = store.saveImageDataUrl(dataUrl);
            return name == null ? "" : name;
        } catch (Throwable e) {
            return "";
        }
    }

    @JavascriptInterface
    public void openGuide() {
        main.post(new Runnable() {
            @Override public void run() { host.onRichGuide(); }
        });
    }

    @JavascriptInterface
    public void toast(final String msg) {
        if (msg == null) { return; }
        main.post(new Runnable() {
            @Override public void run() { android.widget.Toast.makeText(activity, msg, android.widget.Toast.LENGTH_SHORT).show(); }
        });
    }
}
