package com.DR.RF.page;

import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.DR.RF.R;
import com.DR.RF.main.AppState;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 检查更新界面：检查版本、展示更新内容、下载进度条、安装 APK。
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
    private ProgressBar progressBar;
    private LinearLayout progressBox;
    private Button btnCheck;
    private Button btnAction;

    private int state = STATE_IDLE;
    private UpdateChecker.Info info;
    private File apkFile;
    private File pendingApk;
    private DownloadTask downloadTask;
    private volatile boolean cancelRequested = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);

        tvCurrentVersion = findViewById(R.id.tv_current_version);
        tvLatestVersion = findViewById(R.id.tv_latest_version);
        tvStatus = findViewById(R.id.tv_update_status);
        tvReleaseNotes = findViewById(R.id.tv_release_notes);
        tvProgress = findViewById(R.id.tv_update_progress);
        progressBar = findViewById(R.id.update_progress);
        progressBox = findViewById(R.id.update_progress_box);
        btnCheck = findViewById(R.id.btn_update_check);
        btnAction = findViewById(R.id.btn_update_action);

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

        checkNow();
    }

    @Override
    protected void onDestroy() {
        AppState.updating = false;
        AppState.updateDetail = "";
        super.onDestroy();
        cancelRequested = true;
        if (downloadTask != null) {
            downloadTask.cancel(true);
            downloadTask.disconnect();
        }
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
        if (state == STATE_DOWNLOADING) {
            return;
        }
        state = STATE_CHECKING;
        applyState();
        tvStatus.setText("正在检查更新…");
        tvLatestVersion.setText("最新版本：—");
        tvReleaseNotes.setText("—");
        tvProgress.setText("0%");
        progressBar.setProgress(0);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final UpdateChecker.Info fetched = UpdateChecker.fetchLatest();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            applyInfo(fetched);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            state = STATE_ERROR;
                            applyState();
                            tvStatus.setText("检查失败：" + e.getMessage());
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

        if (UpdateChecker.compareVersions(fetched.tag, current) > 0) {
            if (fetched.apkUrl != null) {
                state = STATE_UPDATE_AVAILABLE;
                tvStatus.setText("发现新版本 " + fetched.tag);
            } else {
                state = STATE_NO_APK;
                tvStatus.setText("发现新版本，但该版本没有 APK 附件");
            }
        } else {
            state = STATE_UP_TO_DATE;
            tvStatus.setText("已是最新版本");
            tvReleaseNotes.setText("当前已是最新版本，无需更新。");
        }
        applyState();
    }

    private void applyState() {
        boolean downloading = state == STATE_DOWNLOADING;
        btnCheck.setEnabled(!downloading && state != STATE_CHECKING);
        btnAction.setVisibility(state == STATE_UPDATE_AVAILABLE || state == STATE_NO_APK
                || state == STATE_READY || state == STATE_DOWNLOADING || state == STATE_ERROR
                ? View.VISIBLE : View.GONE);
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
        String url = info != null ? info.pageUrl : UpdateChecker.RELEASES_PAGE;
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
        cancelRequested = false;
        AppState.updating = true;
        AppState.updateDetail = "下载更新 " + (info == null ? "" : info.tag);
        state = STATE_DOWNLOADING;
        applyState();
        tvStatus.setText("正在下载…");
        progressBar.setProgress(0);
        tvProgress.setText("0%");
        downloadTask = new DownloadTask();
        downloadTask.execute(info.apkUrl);
    }

    private void cancelDownload() {
        cancelRequested = true;
        AppState.updating = false;
        AppState.updateDetail = "";
        if (downloadTask != null) {
            downloadTask.disconnect();
            downloadTask.cancel(true);
        }
        state = STATE_UPDATE_AVAILABLE;
        applyState();
        tvStatus.setText("已取消下载");
        progressBox.setVisibility(View.GONE);
    }

    private final class DownloadTask extends AsyncTask<String, int[], File> {
        private volatile HttpURLConnection connection;

        void disconnect() {
            try {
                if (connection != null) {
                    connection.disconnect();
                }
            } catch (Exception ignored) {
            }
        }

        @Override
        protected File doInBackground(String... urls) {
            InputStream input = null;
            FileOutputStream output = null;
            try {
                URL url = new URL(urls[0]);
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setInstanceFollowRedirects(true);
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) {
                    return null;
                }
                long totalSize = connection.getContentLength();

                input = connection.getInputStream();
                output = new FileOutputStream(apkFile);
                byte[] buffer = new byte[8192];
                long totalRead = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (cancelRequested || isCancelled()) {
                        return null;
                    }
                    output.write(buffer, 0, read);
                    totalRead += read;
                    int percent = totalSize > 0 ? (int) (totalRead * 100 / totalSize) : -1;
                    publishProgress(new int[]{percent, (int) totalRead, (int) totalSize});
                }
                output.flush();
                return apkFile;
            } catch (Exception e) {
                return null;
            } finally {
                try {
                    if (output != null) output.close();
                } catch (Exception ignored) {
                }
                try {
                    if (input != null) input.close();
                } catch (Exception ignored) {
                }
                disconnect();
            }
        }

        @Override
        protected void onProgressUpdate(int[]... values) {
            if (state != STATE_DOWNLOADING) {
                return;
            }
            int percent = values[0][0];
            int read = values[0][1];
            int total = values[0][2];
            if (percent >= 0) {
                progressBar.setProgress(percent);
                tvProgress.setText(percent + "% · " + formatSize(read)
                        + (total > 0 ? " / " + formatSize(total) : ""));
            } else {
                tvProgress.setText("已下载 " + formatSize(read));
            }
        }

        @Override
        protected void onPostExecute(File result) {
            AppState.updating = false;
            AppState.updateDetail = "";
            if (isFinishing()) {
                return;
            }
            if (cancelRequested) {
                state = STATE_UPDATE_AVAILABLE;
                applyState();
                tvStatus.setText("已取消下载");
                progressBox.setVisibility(View.GONE);
                return;
            }
            if (result == null || !result.exists()) {
                state = STATE_ERROR;
                applyState();
                tvStatus.setText("下载失败，请重试");
                progressBox.setVisibility(View.GONE);
                return;
            }
            state = STATE_READY;
            applyState();
            progressBar.setProgress(100);
            tvProgress.setText("100% · " + formatSize(result.length()));
            tvStatus.setText("下载完成，正在打开安装器…");
            installApk(result);
        }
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
            new AlertDialog.Builder(this)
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
