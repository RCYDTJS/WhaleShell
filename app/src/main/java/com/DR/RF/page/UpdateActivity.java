package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.DR.RF.R;
import com.DR.RF.main.AppState;

import java.io.File;
import java.util.Locale;

/**
 * 检查更新界面：检查版本、展示更新内容、下载进度条、安装 APK。
 *
 * 下载交给 {@link UpdateDownloader}（4 段并行 + 实时速度），下载线程独立于界面，
 * 退出本页不会中断，回来可以继续看进度。
 */
public class UpdateActivity extends AppCompatActivity {

    private static final int STATE_IDLE = 0;
    private static final int STATE_CHECKING = 1;
    private static final int STATE_UP_TO_DATE = 2;
    private static final int STATE_UPDATE_AVAILABLE = 3;
    private static final int STATE_NO_APK = 4;
    private static final int STATE_DOWNLOADING = 5;
    private static final int STATE_READY = 6;
    private static final int STATE_ERROR = 7;

    private TextView tvCurrentVersion;
    private TextView tvLatestVersion;
    private TextView tvStatus;
    private TextView tvReleaseNotes;
    private TextView tvProgress;
    private TextView tvBrowserDownload;
    private ProgressBar progressBar;
    private LinearLayout progressBox;
    private Button btnCheck;
    private Button btnAction;
    private RadioGroup rgSource;
    private RadioButton rbGitCode;
    private RadioButton rbGitHub;

    private int state = STATE_IDLE;
    private int checkGeneration = 0;
    private String preferredSource = UpdateChecker.SOURCE_GITCODE;
    private UpdateChecker.Info info;
    private File apkFile;
    private File pendingApk;

    private final UpdateDownloader.Listener downloadListener = new UpdateDownloader.Listener() {
        @Override
        public void onProgress(long downloaded, long total, long bytesPerSecond) {
            if (isFinishing() || state != STATE_DOWNLOADING) {
                return;
            }
            updateProgress(downloaded, total, bytesPerSecond);
        }

        @Override
        public void onComplete(File apk) {
            if (isFinishing()) {
                return;
            }
            apkFile = apk;
            state = STATE_READY;
            applyState();
            progressBar.setProgress(100);
            tvProgress.setText("100% · " + formatSize(apk.length()));
            tvStatus.setText("下载完成，正在打开安装器…");
            installApk(apk);
        }

        @Override
        public void onFailed(String message) {
            if (isFinishing() || state != STATE_DOWNLOADING) {
                return;
            }
            progressBox.setVisibility(View.GONE);
            if (message != null && message.contains("取消")) {
                state = STATE_UPDATE_AVAILABLE;
                applyState();
                tvStatus.setText("已取消下载");
            } else {
                state = STATE_ERROR;
                applyState();
                tvStatus.setText("下载失败：" + (message == null ? "未知错误" : message));
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);

        tvCurrentVersion = findViewById(R.id.tv_current_version);
        tvLatestVersion = findViewById(R.id.tv_latest_version);
        tvStatus = findViewById(R.id.tv_update_status);
        tvReleaseNotes = findViewById(R.id.tv_release_notes);
        tvProgress = findViewById(R.id.tv_update_progress);
        tvBrowserDownload = findViewById(R.id.tv_browser_download);
        progressBar = findViewById(R.id.update_progress);
        progressBox = findViewById(R.id.update_progress_box);
        btnCheck = findViewById(R.id.btn_update_check);
        btnAction = findViewById(R.id.btn_update_action);
        rgSource = findViewById(R.id.rg_update_source);
        rbGitCode = findViewById(R.id.rb_update_gitcode);
        rbGitHub = findViewById(R.id.rb_update_github);
        preferredSource = UpdateChecker.normalizeSource(getSharedPreferences("settings",
                MODE_PRIVATE).getString("update_source", UpdateChecker.SOURCE_GITCODE));
        rbGitCode.setChecked(UpdateChecker.SOURCE_GITCODE.equals(preferredSource));
        rbGitHub.setChecked(UpdateChecker.SOURCE_GITHUB.equals(preferredSource));
        rgSource.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                String next = checkedId == R.id.rb_update_github
                        ? UpdateChecker.SOURCE_GITHUB : UpdateChecker.SOURCE_GITCODE;
                if (next.equals(preferredSource)) {
                    return;
                }
                preferredSource = next;
                SharedPreferences.Editor editor = getSharedPreferences("settings",
                        MODE_PRIVATE).edit();
                editor.putString("update_source", next);
                editor.apply();
                if (state != STATE_DOWNLOADING && state != STATE_READY) {
                    checkNow();
                }
            }
        });

        tvCurrentVersion.setText(currentVersion());
        tvLatestVersion.setText("最新版本：—");
        tvReleaseNotes.setText("—");

        findViewById(R.id.btn_update_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        btnCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkNow();
            }
        });
        btnAction.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onAction();
            }
        });
        tvBrowserDownload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openApkInBrowser();
            }
        });

        if (!syncWithDownloader()) {
            checkNow();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        UpdateDownloader downloader = UpdateDownloader.get();
        downloader.setListener(downloadListener);
        if (!syncWithDownloader() && state == STATE_DOWNLOADING) {
            state = STATE_UPDATE_AVAILABLE;
            applyState();
        }
    }

    @Override
    protected void onDestroy() {
        UpdateDownloader.get().setListener(null);
        if (!UpdateDownloader.get().isRunning()) {
            AppState.updating = false;
            AppState.updateDetail = "";
        }
        super.onDestroy();
    }

    /**
     * 与下载器状态对齐：正在下载就显示进度，已经下载好就直接给出安装入口。
     *
     * @return true 表示界面已经由下载器接管，不需要重新检查更新
     */
    private boolean syncWithDownloader() {
        UpdateDownloader downloader = UpdateDownloader.get();
        if (downloader.isRunning()) {
            state = STATE_DOWNLOADING;
            applyState();
            tvStatus.setText("正在下载…");
            updateProgress(downloader.getDownloaded(), downloader.getTotal(), downloader.getSpeed());
            return true;
        }
        File result = downloader.getResult();
        String tag = downloader.getCompletedTag();
        if (result != null && result.exists() && result.length() > 0 && tag != null) {
            if (UpdateChecker.compareVersions(tag, currentVersion()) > 0) {
                apkFile = result;
                state = STATE_READY;
                applyState();
                progressBox.setVisibility(View.VISIBLE);
                progressBar.setProgress(100);
                tvLatestVersion.setText("最新版本：" + tag + "（已下载）");
                tvReleaseNotes.setText("安装包已经下载好，点击下方「安装」继续。");
                tvProgress.setText("100% · " + formatSize(result.length()));
                tvStatus.setText("安装包已下载完成，点击「安装」继续");
                return true;
            }
            // 该版本已经装上了，缓存里的安装包可以删掉
            result.delete();
        }
        return false;
    }

    private String currentVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "未知" : info.versionName;
        } catch (Exception e) {
            return "未知";
        }
    }

    private void checkNow() {
        if (UpdateDownloader.get().isRunning()) {
            return;
        }
        final int generation = ++checkGeneration;
        final String source = preferredSource;
        state = STATE_CHECKING;
        applyState();
        // 新一轮检查：清掉上一次结果，出错时「浏览器打开发布页」才不会沿用旧版本链接
        info = null;
        tvStatus.setText("正在检查更新…");
        tvLatestVersion.setText("最新版本：—");
        tvReleaseNotes.setText("—");
        tvProgress.setText("0%");
        progressBar.setProgress(0);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final UpdateChecker.Info fetched = UpdateChecker.fetchLatest(source);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (generation != checkGeneration || isFinishing()) {
                                return;
                            }
                            applyInfo(fetched);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (generation != checkGeneration || isFinishing()) {
                                return;
                            }
                            state = STATE_ERROR;
                            applyState();
                            // UpdateChecker 的失败文案已自带「更新检查失败… / GitCode 接口限流…」，不要重复加前缀
                            String message = e.getMessage();
                            if (message == null || message.trim().isEmpty()) {
                                message = "未知错误";
                            }
                            if (!message.startsWith("更新检查失败")
                                    && !message.contains("接口限流")
                                    && !message.startsWith("GitCode")
                                    && !message.startsWith("GitHub")) {
                                message = "检查失败：" + message;
                            }
                            tvStatus.setText(message);
                            tvLatestVersion.setText("最新版本：—");
                        }
                    });
                }
            }
        }, "update-check").start();
    }

    private void applyInfo(UpdateChecker.Info fetched) {
        if (isFinishing()) {
            return;
        }
        info = fetched;
        String current = currentVersion();
        tvCurrentVersion.setText(current);
        tvLatestVersion.setText("最新版本：" + fetched.tag);
        tvReleaseNotes.setText(fetched.notes == null || fetched.notes.trim().isEmpty()
                ? "（该版本没有填写更新说明）" : fetched.notes);

        // 如实标出这次结果实际来自哪个源、是否走了备用通道（自动切换 / 清单 / git refs）
        String via = "（来源：" + UpdateChecker.sourceLabel(fetched.source)
                + (fetched.fallback ? "，备用通道" : "") + "）";
        if (UpdateChecker.compareVersions(fetched.tag, current) > 0) {
            if (fetched.apkUrl != null) {
                state = STATE_UPDATE_AVAILABLE;
                tvStatus.setText("发现新版本 " + fetched.tag + via);
            } else {
                state = STATE_NO_APK;
                tvStatus.setText("发现新版本，但该版本没有 APK 附件" + via);
            }
        } else {
            state = STATE_UP_TO_DATE;
            tvStatus.setText("已是最新版本" + via);
            // 0.1.21.0：已是最新版本时也保留本次发布说明，而不是用一句冷冰冰的
            // 「无需更新」把已经拉到的内容盖掉，用户仍能回看这个版本改了什么。
        }
        applyState();
    }

    private void applyState() {
        boolean downloading = state == STATE_DOWNLOADING;
        btnCheck.setEnabled(!downloading && state != STATE_CHECKING);
        boolean canSwitchSource = !downloading && state != STATE_CHECKING;
        rgSource.setEnabled(canSwitchSource);
        rbGitCode.setEnabled(canSwitchSource);
        rbGitHub.setEnabled(canSwitchSource);
        btnAction.setVisibility(state == STATE_UPDATE_AVAILABLE || state == STATE_NO_APK
                || state == STATE_READY || state == STATE_DOWNLOADING || state == STATE_ERROR
                ? View.VISIBLE : View.GONE);
        // 0.1.15.1：检查失败（如 429 且备用通道也不可用）时也给一个浏览器打开发布页的出口
        boolean errorState = state == STATE_ERROR;
        tvBrowserDownload.setVisibility(state == STATE_UPDATE_AVAILABLE || state == STATE_DOWNLOADING
                || errorState ? View.VISIBLE : View.GONE);
        if (errorState) {
            tvBrowserDownload.setText(info != null && info.apkUrl != null
                    ? "应用内下载失败？改用浏览器下载 APK"
                    : "打不开发布页？改用浏览器打开 Release 页");
        } else {
            tvBrowserDownload.setText("应用内下载太慢？改用浏览器下载");
        }
        progressBox.setVisibility(downloading || state == STATE_READY
                ? View.VISIBLE : View.GONE);

        switch (state) {
            case STATE_UPDATE_AVAILABLE:
                btnAction.setText("立即更新");
                break;
            case STATE_NO_APK:
                btnAction.setText("打开 Release 页面");
                break;
            case STATE_DOWNLOADING:
                btnAction.setText("取消下载");
                break;
            case STATE_READY:
                btnAction.setText("安装");
                break;
            case STATE_ERROR:
                btnAction.setText("重试");
                break;
            default:
                break;
        }
    }

    private void onAction() {
        switch (state) {
            case STATE_UPDATE_AVAILABLE:
                startDownload();
                break;
            case STATE_NO_APK:
                openReleasePage();
                break;
            case STATE_DOWNLOADING:
                cancelDownload();
                break;
            case STATE_READY:
                installApk(apkFile);
                break;
            case STATE_ERROR:
                checkNow();
                break;
            default:
                break;
        }
    }

    private void openReleasePage() {
        String url = info != null ? info.pageUrl
                : UpdateChecker.releasesPageFor(preferredSource);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 应用内下载慢时的备用方案：交给浏览器（支持多线程 / 断点续传） */
    private void openApkInBrowser() {
        String url = info != null && info.apkUrl != null ? info.apkUrl
                : UpdateChecker.releasesPageFor(preferredSource);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== 下载 ====================

    private void startDownload() {
        if (info == null || info.apkUrl == null) {
            return;
        }
        File dir = new File(getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) {
            Toast.makeText(this, "无法创建下载目录", Toast.LENGTH_SHORT).show();
            return;
        }
        apkFile = new File(dir, "WhaleShell_update.apk");
        if (apkFile.exists()) {
            apkFile.delete();
        }
        AppState.updating = true;
        AppState.updateDetail = "下载更新 " + info.tag;
        state = STATE_DOWNLOADING;
        applyState();
        tvStatus.setText("正在下载…");
        progressBar.setProgress(0);
        tvProgress.setText("0%");

        UpdateDownloader downloader = UpdateDownloader.get();
        downloader.setListener(downloadListener);
        downloader.start(info.apkUrl, apkFile, info.tag);
        updateProgress(0, 0, 0);
    }

    private void cancelDownload() {
        UpdateDownloader.get().cancel();
        AppState.updating = false;
        AppState.updateDetail = "";
        state = STATE_UPDATE_AVAILABLE;
        applyState();
        tvStatus.setText("已取消下载");
        progressBox.setVisibility(View.GONE);
    }

    /** 进度文案：百分比 · 已下载/总大小 · 速度 · 剩余时间 */
    private void updateProgress(long downloaded, long total, long bytesPerSecond) {
        int percent = total > 0 ? (int) (downloaded * 100 / total) : 0;
        progressBar.setProgress(Math.max(0, Math.min(100, percent)));
        StringBuilder sb = new StringBuilder();
        sb.append(percent).append('%');
        if (total > 0) {
            sb.append(" · ").append(formatSize(downloaded)).append(" / ").append(formatSize(total));
        } else {
            sb.append(" · ").append(formatSize(downloaded));
        }
        sb.append(" · ").append(UpdateDownloader.formatSpeed(bytesPerSecond));
        if (bytesPerSecond > 0 && total > downloaded) {
            long remainSeconds = (total - downloaded) / bytesPerSecond;
            sb.append(" · 剩余 ").append(formatEta(remainSeconds));
        }
        tvProgress.setText(sb.toString());
        AppState.updateDetail = "下载更新 " + (info == null ? "" : info.tag) + " " + percent + "%";
    }

    private static String formatEta(long seconds) {
        if (seconds < 60) {
            return Math.max(1, seconds) + " 秒";
        }
        long minutes = seconds / 60;
        long rest = seconds % 60;
        return minutes + " 分 " + rest + " 秒";
    }

    // ==================== 安装 ====================

    private void installApk(File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            pendingApk = file;
            new LocalizedAlertDialogBuilder(this)
                    .setTitle("需要安装权限")
                    .setMessage("请允许「WhaleShell Managet」安装未知应用，然后返回这里继续安装。")
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            try {
                                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                                intent.setData(Uri.parse("package:" + getPackageName()));
                                startActivityForResult(intent, 300);
                            } catch (Exception e) {
                                Toast.makeText(UpdateActivity.this,
                                        "无法打开安装权限设置", Toast.LENGTH_SHORT).show();
                            }
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        try {
            Uri apkUri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "安装失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 300 && pendingApk != null && pendingApk.exists()) {
            installApk(pendingApk);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
