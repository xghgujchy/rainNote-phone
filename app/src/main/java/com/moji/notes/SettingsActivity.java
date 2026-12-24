package com.moji.notes;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * 设置页：软件更新（检查 GitHub Releases → 下载 APK → 调起系统安装）
 */
public class SettingsActivity extends Activity {

    private TextView currentView;
    private TextView badgeView;
    private TextView statusView;
    private TextView notesView;
    private TextView progressText;
    private ProgressBar progressBar;
    private View actionsView;
    private Button btnCheck;
    private Button btnUpdate;
    private Button btnRelease;

    private UpdateChecker.Result last;
    private boolean checking = false;
    private boolean downloading = false;
    private boolean installing = false;
    private boolean awaitingInstallPermission = false;
    private boolean downloadFailed = false;
    private String downloadFailReason = "";
    private File apkFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        currentView = (TextView) findViewById(R.id.sCurrentVersion);
        badgeView = (TextView) findViewById(R.id.sBadge);
        statusView = (TextView) findViewById(R.id.sStatus);
        notesView = (TextView) findViewById(R.id.sNotes);
        progressText = (TextView) findViewById(R.id.sProgressText);
        progressBar = (ProgressBar) findViewById(R.id.sProgress);
        actionsView = findViewById(R.id.sActions);
        btnCheck = (Button) findViewById(R.id.sBtnCheck);
        btnUpdate = (Button) findViewById(R.id.sBtnUpdate);
        btnRelease = (Button) findViewById(R.id.sBtnRelease);

        currentView.setText(UpdateChecker.currentVersion(this));

        findViewById(R.id.sBtnBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        btnCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (downloading) { return; }
                startCheck(true);
            }
        });
        btnUpdate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (downloadFailed) {
                    showDownloadFailedDialog();
                } else if (apkFile != null && apkFile.exists()) {
                    installApk();
                } else {
                    startDownload();
                }
            }
        });
        btnRelease.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openRelease(); }
        });

        // 进入页面时若尚未检查过则自动检查一次
        if (last == null) { startCheck(false); }
    }

    /* ------------------------ 检查 ------------------------ */
    private void startCheck(final boolean manual) {
        if (checking) { return; }
        checking = true;
        btnCheck.setEnabled(false);
        btnCheck.setText("检查中…");
        if (manual) { setStatus("正在连接 GitHub 检查更新…", 0); }
        hideProgress();
        UpdateChecker.check(this, new UpdateChecker.Callback() {
            @Override public void onResult(UpdateChecker.Result info) {
                checking = false;
                btnCheck.setEnabled(true);
                btnCheck.setText("检查更新");
                last = info;
                render(info, manual);
            }
        });
    }

    private void setStatus(String text, int color) {
        statusView.setText(text);
        statusView.setTextColor(color == 1 ? 0xFF15803D : color == 2 ? 0xFFDC2626 : color == 3 ? 0xFFB45309 : 0xFF57534E);
    }

    private void hideProgress() {
        progressBar.setVisibility(View.GONE);
        progressText.setVisibility(View.GONE);
    }

    private void render(UpdateChecker.Result r, boolean manual) {
        downloadFailed = false;
        installing = false;
        awaitingInstallPermission = false;
        // 重新检查后，只有已下载的安装包正好就是最新版附件时才保留，否则要求重新下载
        if (apkFile != null && (r.assetName == null || !apkFile.getName().equals(r.assetName))) {
            apkFile = null;
        }
        currentView.setText(r.current);
        if (!r.ok) {
            badgeView.setVisibility(View.GONE);
            setStatus(r.error == null || r.error.length() == 0 ? "检查失败" : r.error, 2);
            notesView.setVisibility(View.GONE);
            actionsView.setVisibility(View.VISIBLE);
            btnUpdate.setVisibility(View.GONE);
            btnRelease.setVisibility(View.VISIBLE);
            return;
        }
        if (r.hasUpdate) {
            badgeView.setVisibility(View.VISIBLE);
            badgeView.setText("有新版本 " + r.latest);
            String msg = "发现新版本 " + r.latest + "（当前 " + r.current + "）";
            if (r.assetSize > 0) { msg += "，安装包 " + TextUtil.fmtSize(r.assetSize); }
            msg += "。";
            setStatus(msg, 1);
            if (r.notes != null && r.notes.length() > 0) {
                notesView.setVisibility(View.VISIBLE);
                notesView.setText("更新说明：\n" + r.notes);
            } else {
                notesView.setVisibility(View.GONE);
            }
            actionsView.setVisibility(View.VISIBLE);
            if (r.assetUrl == null || r.assetUrl.length() == 0) {
                setStatus(msg + " 该版本没有提供 APK 附件，请在发布页手动下载。", 3);
                btnUpdate.setVisibility(View.GONE);
            } else {
                btnUpdate.setVisibility(View.VISIBLE);
                btnUpdate.setEnabled(true);
                if (apkFile != null && apkFile.exists()) {
                    btnUpdate.setText("安装更新");
                    setStatus("安装包已下载完成。点击「安装更新」打开系统安装界面。", 1);
                } else {
                    btnUpdate.setText("立即更新");
                }
            }
            btnRelease.setVisibility(View.VISIBLE);
        } else {
            badgeView.setVisibility(View.GONE);
            setStatus(r.message == null || r.message.length() == 0 ? ("已是最新版本（" + r.current + "）") : r.message, 1);
            notesView.setVisibility(View.GONE);
            actionsView.setVisibility(View.GONE);
        }
    }

    private void openRelease() {
        String url = (last != null && last.htmlUrl != null && last.htmlUrl.length() > 0)
                ? last.htmlUrl
                : "https://github.com/" + UpdateChecker.OWNER + "/" + UpdateChecker.REPO + "/releases";
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "没有可打开网页的应用", Toast.LENGTH_SHORT).show();
        }
    }

    /* ------------------------ 下载 ------------------------ */
    private void startDownload() {
        if (downloading || last == null || !last.hasUpdate || last.assetUrl == null || last.assetUrl.length() == 0) { return; }
        downloading = true;
        downloadFailed = false;
        installing = false;
        btnUpdate.setEnabled(false);
        btnUpdate.setText("下载中…");
        btnCheck.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        progressText.setVisibility(View.VISIBLE);
        progressBar.setProgress(0);
        progressText.setText("正在下载安装包…");
        setStatus("正在下载 " + last.assetName + "…", 0);

        final String url = last.assetUrl;
        final long size = last.assetSize;
        final UpdateChecker.Result info = last;
        new Thread(new Runnable() {
            @Override public void run() {
                File dir = new File(getFilesDir(), "updates");
                if (!dir.exists()) { dir.mkdirs(); }
                final File target = new File(dir, last.assetName == null || last.assetName.length() == 0 ? "rainNote-update.apk" : last.assetName);
                final int[] lastPercent = new int[]{-1};
                final long[] lastTick = new long[]{0};
                final int[] tries = new int[]{0};
                boolean ok = UpdateChecker.downloadWithFallback(url, target, size, new UpdateChecker.Progress() {
                    @Override public void onProgress(final long got, final long total) {
                        long now = System.currentTimeMillis();
                        if (got == 0) {
                            // 切换线路重试
                            tries[0]++;
                            lastPercent[0] = -1;
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    progressBar.setProgress(0);
                                    progressText.setText("直连较慢或不通，正在切换加速线路（第 " + tries[0] + " 条）…");
                                }
                            });
                            return;
                        }
                        int pct = total > 0 ? (int) Math.min(100, got * 100 / total) : 0;
                        if (pct == lastPercent[0] && now - lastTick[0] < 200) { return; }
                        lastPercent[0] = pct; lastTick[0] = now;
                        final String label = total > 0
                                ? "已下载 " + TextUtil.fmtSize(got) + " / " + TextUtil.fmtSize(total) + "（" + pct + "%）"
                                : "已下载 " + TextUtil.fmtSize(got);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                progressBar.setProgress(pct);
                                progressText.setText(label);
                            }
                        });
                    }
                });
                final boolean success = ok;
                final String failReason = UpdateChecker.lastError();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        downloading = false;
                        btnCheck.setEnabled(true);
                        btnUpdate.setEnabled(true);
                        if (success) {
                            apkFile = target;
                            installing = true;
                            progressBar.setProgress(100);
                            progressText.setText("下载完成：" + target.getName() + "（" + TextUtil.fmtSize(target.length()) + "）");
                            setStatus("安装包已下载完成，正在打开系统安装界面…", 1);
                            btnUpdate.setText("安装更新");
                            Toast.makeText(SettingsActivity.this, "下载完成，正在打开系统安装界面", Toast.LENGTH_SHORT).show();
                            // 下载完成直接调起系统安装界面，无需再点一次按钮
                            installApk();
                        } else {
                            hideProgress();
                            downloadFailed = true;
                            downloadFailReason = (failReason == null || failReason.length() == 0) ? "" : failReason;
                            setStatus((failReason == null || failReason.length() == 0)
                                    ? "下载失败，请检查网络后重试。"
                                    : ("下载失败：" + failReason), 2);
                            // 失败后按钮变为「重试 / 手动下载」，点它可选择用浏览器/下载工具从镜像下载
                            btnUpdate.setText("重试 / 手动下载");
                            // 同时直接弹出补救选项，减少一步操作
                            showDownloadFailedDialog();
                        }
                    }
                });
            }
        }, "rainNote-update-download").start();
    }

    /* ------------------------ 下载失败后的补救 ------------------------ */
    private void showDownloadFailedDialog() {
        final String raw = last != null && last.assetUrl != null ? last.assetUrl : "";
        if (raw.length() == 0) { return; }
        final String[] labels = new String[]{"重试（自动，直连不通会切镜像）", "用浏览器 / 下载工具下载（镜像）", "用浏览器 / 下载工具下载（GitHub 直连）"};
        final String[] urls = new String[]{"", UpdateChecker.manualUrl(raw), raw};
        new AlertDialog.Builder(this)
                .setTitle("下载失败")
                .setMessage(downloadFailReason.length() > 0 ? downloadFailReason : "网络无法连接 GitHub 文件服务器，请切换网络后重试。")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) { startDownload(); return; }
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(urls[which])));
                        } catch (Exception e) {
                            Toast.makeText(SettingsActivity.this, "没有可打开网页的应用", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ------------------------ 安装 ------------------------ */
    private void installApk() {
        if (apkFile == null || !apkFile.exists()) {
            installing = false;
            setStatus("安装包不存在，请重新下载。", 2);
            btnUpdate.setText("立即更新");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            // 需要用户允许「安装未知应用」
            awaitingInstallPermission = true;
            new AlertDialog.Builder(this)
                    .setTitle("需要允许安装应用")
                    .setMessage("系统限制：需要允许 rainNote 安装未知来源的应用，才能完成更新。点击「去设置」开启后返回本页，会自动继续打开系统安装界面。")
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            try {
                                Intent it = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                                startActivity(it);
                            } catch (Exception e) {
                                try { startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); } catch (Exception e2) { /* ignore */ }
                            }
                        }
                    })
                    .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            awaitingInstallPermission = false;
                        }
                    })
                    .show();
            return;
        }
        try {
            installing = true;
            Uri uri = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/" + relativeToFilesDir(apkFile));
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            it.setClipData(android.content.ClipData.newUri(getContentResolver(), "rainNote", uri));
            startActivity(it);
        } catch (Exception e) {
            // 部分机型不支持 ACTION_VIEW + package-archive，退回旧版安装 Intent
            try {
                Intent it2 = new Intent(Intent.ACTION_INSTALL_PACKAGE);
                Uri uri2 = Uri.parse("content://" + LocalFileProvider.AUTHORITY + "/" + relativeToFilesDir(apkFile));
                it2.setDataAndType(uri2, "application/vnd.android.package-archive");
                it2.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                it2.setClipData(android.content.ClipData.newUri(getContentResolver(), "rainNote", uri2));
                startActivity(it2);
            } catch (Exception e2) {
                installing = false;
                setStatus("无法打开系统安装界面：" + e2.getMessage(), 2);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从「未知来源安装」设置页返回后，若已授权则自动继续打开系统安装界面
        if (awaitingInstallPermission) {
            awaitingInstallPermission = false;
            if (apkFile != null && apkFile.exists()
                    && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
                installing = true;
                installApk();
            }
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
        } catch (Exception e) { /* ignore */ }
        return f.getName();
    }
}
