package com.DR.RF.terminal;

import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 0.1.19.0「Alpine 工具与镜像源」：
 * - 在 proot 内通过 apk 一键安装 git / curl / Python 3 / Vim / unzip / p7zip / tmux
 * - 切换国内 apk 镜像并立即刷新索引
 * - 展示准备进度和安装日志（大输出只保留尾部）
 */
public class AlpineToolboxActivity extends AppCompatActivity {

    private static final int MAX_LOG_CHARS = 26000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder log = new StringBuilder();
    private final List<CheckBox> toolChecks = new ArrayList<>();

    private RadioGroup mirrorGroup;
    private TextView mirrorHint;
    private TextView statusView;
    private TextView logView;
    private ScrollView logScroll;
    private Button applyMirrorButton;
    private Button installSelectedButton;
    private Button installAllButton;

    /** 只有 UI 线程读写。 */
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_alpine_toolbox);

        androidx.appcompat.app.ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.hide();
        }

        findViewById(R.id.btn_toolbox_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onBackPressed();
            }
        });

        mirrorGroup = findViewById(R.id.rg_mirror);
        mirrorHint = findViewById(R.id.tv_mirror_hint);
        statusView = findViewById(R.id.tv_toolbox_status);
        logView = findViewById(R.id.tv_toolbox_log);
        logScroll = findViewById(R.id.sv_toolbox_log);
        applyMirrorButton = findViewById(R.id.btn_apply_mirror);
        installSelectedButton = findViewById(R.id.btn_install_selected);
        installAllButton = findViewById(R.id.btn_install_all);
        LinearLayout toolsBox = findViewById(R.id.ll_tools);

        buildMirrorOptions();
        buildToolOptions(toolsBox);
        updateMirrorHint();

        applyMirrorButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onApplyMirrorClicked();
            }
        });
        installSelectedButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onInstallSelectedClicked();
            }
        });
        installAllButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onInstallAllClicked();
            }
        });

        appendLog("就绪。选择镜像后点「切换并刷新软件包索引」，或直接勾选工具安装。\n");
        AlpineKeepAlive.startIfEnabled(getApplicationContext());
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (busy) {
            Toast.makeText(this, "正在安装/刷新，请等待完成再返回（可点 Home 切到后台）", Toast.LENGTH_SHORT).show();
            return;
        }
        super.onBackPressed();
    }

    private void buildMirrorOptions() {
        String[] ids = AlpineMirrors.ids();
        String[] names = AlpineMirrors.names();
        String current = AlpineMirrors.getId(this);
        for (int i = 0; i < ids.length; i++) {
            RadioButton button = new RadioButton(this);
            button.setId(View.generateViewId());
            button.setTag(ids[i]);
            button.setText(names[i]);
            button.setTextSize(14f);
            button.setTextColor(getResources().getColor(R.color.app_text_primary));
            button.setPadding(0, 4, 0, 4);
            button.setChecked(ids[i].equals(current));
            mirrorGroup.addView(button);
        }
    }

    private void buildToolOptions(LinearLayout toolsBox) {
        for (AlpineToolbox.Tool tool : AlpineToolbox.tools()) {
            CheckBox checkBox = new CheckBox(this);
            checkBox.setTag(tool.id);
            String label = tool.name + " · " + tool.summary + "  [" + tool.packages + "]";
            checkBox.setText(label);
            checkBox.setTextSize(13f);
            checkBox.setTextColor(getResources().getColor(R.color.app_text_primary));
            checkBox.setPadding(0, 3, 0, 3);
            checkBox.setChecked(false);
            toolsBox.addView(checkBox);
            toolChecks.add(checkBox);
        }
    }

    private void updateMirrorHint() {
        String id = currentMirrorId();
        mirrorHint.setText("当前使用：" + AlpineMirrors.nameOf(id) + "\n" + AlpineMirrors.baseUrl(id) + "/<分支>/main + community");
    }

    private String currentMirrorId() {
        int checked = mirrorGroup.getCheckedRadioButtonId();
        if (checked != -1) {
            View view = mirrorGroup.findViewById(checked);
            if (view != null && view.getTag() != null) {
                return AlpineMirrors.normalize(String.valueOf(view.getTag()));
            }
        }
        return AlpineMirrors.getId(this);
    }

    private void onApplyMirrorClicked() {
        if (busy) {
            return;
        }
        String selected = currentMirrorId();
        AlpineMirrors.setId(this, selected);
        updateMirrorHint();
        appendLog("\n[*] 已选择镜像：" + AlpineMirrors.nameOf(selected) + "\n    " + AlpineMirrors.baseUrl(selected) + "\n");
        runApkCommand("mirror", AlpineToolbox.updateCommand(), null);
    }

    private void onInstallSelectedClicked() {
        if (busy) {
            return;
        }
        List<String> ids = selectedToolIds();
        if (ids.isEmpty()) {
            Toast.makeText(this, "请先勾选要安装的工具", Toast.LENGTH_SHORT).show();
            return;
        }
        runApkCommand("install", AlpineToolbox.installCommand(ids), ids);
    }

    private void onInstallAllClicked() {
        if (busy) {
            return;
        }
        List<String> ids = Arrays.asList(AlpineToolbox.ids());
        runApkCommand("install", AlpineToolbox.allInstallCommand(), ids);
    }

    private List<String> selectedToolIds() {
        List<String> ids = new ArrayList<>();
        for (CheckBox checkBox : toolChecks) {
            if (checkBox.isChecked()) {
                ids.add(String.valueOf(checkBox.getTag()));
            }
        }
        return ids;
    }

    /**
     * 后台准备 Alpine → 执行 apk 命令（apk update / apk add）→ 把日志回填 UI。
     * note：安装/刷新失败时给出可操作提示（换镜像、检查网络、开后台保活）。
     */
    private void runApkCommand(final String kind, final String command, final List<String> ids) {
        if (busy) {
            return;
        }
        busy = true;
        setControlsEnabled(false);
        final boolean installing = "install".equals(kind);
        statusView.setText(installing ? "正在准备并安装…（首次启动需解压/探测 Alpine，请稍候）"
                : "正在准备并刷新软件包索引…");
        appendLog("\n$ " + command + "\n");

        if (AlpineKeepAlive.isEnabled(this)) {
            AlpineKeepAlive.startIfEnabled(getApplicationContext());
        }

        final Context app = getApplicationContext();
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AlpineExec exec = new AlpineExec(app, new AlpineExec.Progress() {
                        @Override
                        public void onProgress(final String message) {
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    appendLog("[准备] " + message + "\n");
                                    if (!message.contains("重试")) {
                                        statusView.setText(message);
                                    }
                                }
                            });
                        }
                    });
                    exec.prepare();
                    if (!exec.isAlpine()) {
                        postFinish(installing, false, -1, "✗ Alpine 不可用：当前无法在 proot 内执行 apk。"
                                + "请在终端设置 → 启动方式 切换到 Alpine，或确认设备支持 proot。", null);
                        return;
                    }
                    AlpineExec.Result result = exec.run(command, null, 600_000L);
                    final String output = result.output == null ? "" : result.output;
                    if (!output.isEmpty()) {
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                appendLog(output);
                                if (!output.endsWith("\n")) {
                                    appendLog("\n");
                                }
                            }
                        });
                    }
                    boolean ok = result.completed && result.exitCode == 0;
                    String message;
                    if (ok) {
                        if (installing) {
                            message = "✓ 安装命令执行完成。可在终端里运行刚装好的命令验证（如 git --version / python3 --version）。"
                                    + "如果命令还没出现，请重启终端（或重新打开终端页）。";
                        } else {
                            message = "✓ 软件包索引已刷新。当前镜像：" + AlpineMirrors.nameOf(currentMirrorId())
                                    + "，现在可以勾选工具安装了。";
                        }
                    } else if (result.timedOut) {
                        message = "✗ 操作超时（10 分钟）：网络太慢或镜像不可用。可以换一个镜像后重试；已下载的包通常不会丢。";
                    } else {
                        message = "✗ 操作失败（退出码 " + result.exitCode + "）。请检查网络，或换一个镜像后点「切换并刷新软件包索引」再试。"
                                + "若提示空间不足，请先清理存储。";
                    }
                    postFinish(installing, ok, result.exitCode, message, ids);
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            appendLog("[异常] " + e + "\n");
                            finishUi("✗ 发生异常：" + e.getClass().getSimpleName()
                                    + "。请重试，或换镜像/重启终端后再试。");
                        }
                    });
                }
            }
        }, "whale-alpine-toolbox");
        worker.start();
    }

    private void postFinish(final boolean installing, final boolean ok, final int exitCode,
                            final String message, final List<String> ids) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                finishUi(message);
                if (ok && installing && ids != null) {
                    appendLog("\n✓ 加装完成：" + String.valueOf(ids) + "\n");
                }
            }
        });
    }

    private void finishUi(String message) {
        appendLog("\n" + message + "\n");
        statusView.setText(message);
        busy = false;
        setControlsEnabled(true);
        if (message.startsWith("✓")) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
    }

    private void setControlsEnabled(boolean enabled) {
        applyMirrorButton.setEnabled(enabled);
        installSelectedButton.setEnabled(enabled);
        installAllButton.setEnabled(enabled);
        for (int i = 0; i < mirrorGroup.getChildCount(); i++) {
            mirrorGroup.getChildAt(i).setEnabled(enabled);
        }
        for (CheckBox checkBox : toolChecks) {
            checkBox.setEnabled(enabled);
        }
    }

    private void appendLog(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        log.append(text);
        if (log.length() > MAX_LOG_CHARS) {
            log.delete(0, log.length() - MAX_LOG_CHARS);
        }
        logView.setText(log.toString());
        logScroll.post(new Runnable() {
            @Override
            public void run() {
                logScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }
}
