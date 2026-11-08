package com.DR.RF.terminal;

import android.content.DialogInterface;
import android.os.Bundle;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.main.BottomNavHelper;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 终端页面：proot + Alpine Linux。
 *
 * 提示符格式（按用户指定 PS1 模拟显示）：
 *   DFM <时间> <退出码> <当前目录> $
 */
public class TerminalActivity extends AppCompatActivity {

    private static final int MAX_OUTPUT_CHARS = 200_000;

    private static final int COLOR_PLAIN = 0xFF33FF77;
    private static final int COLOR_PROMPT = 0xFFE0E0E0;
    private static final int COLOR_TIME = 0xFF00E5FF;
    private static final int COLOR_EXIT = 0xFF66FF66;
    private static final int COLOR_CWD = 0xFF66A0FF;
    private static final int COLOR_DOLLAR = 0xFFFF6666;
    private static final int COLOR_COMMAND = 0xFFFFFFFF;

    private TextView output;
    private TextView status;
    private ScrollView scroll;
    private EditText input;
    private Button btnRun;
    private BottomNavigationView bottomNav;

    private TerminalSession session;
    private final SpannableStringBuilder buffer = new SpannableStringBuilder();

    private String currentCwd = "/home";
    private int lastExitCode = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_terminal);

        output = findViewById(R.id.term_output);
        status = findViewById(R.id.term_status);
        scroll = findViewById(R.id.term_scroll);
        input = findViewById(R.id.term_input);
        btnRun = findViewById(R.id.btn_run);

        bottomNav = findViewById(R.id.bottom_nav);
        BottomNavHelper.setup(this, bottomNav, R.id.Linux_container);

        btnRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCommand();
            }
        });

        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    runCommand();
                    return true;
                }
                return false;
            }
        });

        findViewById(R.id.btn_clear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                buffer.clear();
                output.setText("");
            }
        });

        findViewById(R.id.btn_restart).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restartSession();
            }
        });

        findViewById(R.id.btn_terminal_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettingsDialog();
            }
        });

        startSession();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bottomNav != null) {
            bottomNav.setSelectedItemId(R.id.Linux_container);
        }
    }

    private void startSession() {
        status.setText("正在准备终端…");
        appendPlain("正在启动终端会话…\n");

        session = new TerminalSession(this);
        session.start(new TerminalSession.Listener() {
            @Override
            public void onReady(String shellName, String abi) {
                status.setText(shellName);
                currentCwd = "/home";
                lastExitCode = 0;
                appendPrompt();
            }

            @Override
            public void onOutput(String text) {
                appendPlain(text);
            }

            @Override
            public void onCommandFinished(int exitCode, String cwd) {
                lastExitCode = exitCode;
                if (cwd != null && !cwd.isEmpty()) {
                    currentCwd = cwd;
                }
                appendPrompt();
                btnRun.setEnabled(true);
            }

            @Override
            public void onError(String message) {
                status.setText("终端异常");
                appendPlain("[错误] " + message + "\n");
                btnRun.setEnabled(true);
            }
        });
    }

    private void restartSession() {
        if (session != null) {
            session.stop();
        }
        buffer.clear();
        output.setText("");
        appendPlain("\n[*] 正在重启终端…\n");
        startSession();
    }

    private void runCommand() {
        String command = input.getText().toString().trim();
        if (command.isEmpty()) {
            return;
        }
        if (session == null || !session.isReady()) {
            appendPlain("[!] 终端还在启动中，请稍等…\n");
            return;
        }
        input.setText("");
        appendColored(command + "\n", COLOR_COMMAND, false);
        btnRun.setEnabled(false);
        session.exec(command);
    }

    /** 显示用户指定的 PS1 风格提示符：DFM 时间 退出码 目录 $ */
    private void appendPrompt() {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        appendColored("DFM ", COLOR_PROMPT, true);
        appendColored(time, COLOR_TIME, true);
        buffer.append(' ');
        appendColored(String.valueOf(lastExitCode), COLOR_EXIT, true);
        buffer.append(' ');
        appendColored(currentCwd, COLOR_CWD, true);
        buffer.append(' ');
        appendColored("$", COLOR_DOLLAR, true);
        buffer.append(' ');
        render();
    }

    private void appendPlain(String text) {
        buffer.append(text);
        trimBuffer();
        render();
    }

    private void appendColored(String text, int color, boolean bold) {
        int start = buffer.length();
        buffer.append(text);
        buffer.setSpan(new ForegroundColorSpan(color), start, buffer.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (bold) {
            buffer.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, buffer.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        trimBuffer();
    }

    private void trimBuffer() {
        if (buffer.length() > MAX_OUTPUT_CHARS) {
            buffer.delete(0, buffer.length() - MAX_OUTPUT_CHARS);
        }
    }

    private void render() {
        output.setText(buffer);
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void showSettingsDialog() {
        String[] items = {
                "ABI 选择（当前：" + abiLabel() + "）",
                "查看存储路径",
                "清除 Alpine 文件系统（重新解压）",
                "重启终端"
        };
        new AlertDialog.Builder(this)
                .setTitle("终端设置")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showAbiDialog();
                        } else if (which == 1) {
                            showPathsDialog();
                        } else if (which == 2) {
                            clearRootfs();
                        } else {
                            restartSession();
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private String abiLabel() {
        String preferred = AlpineRuntime.getPreferredAbi(this);
        String device = AlpineRuntime.getDeviceAbi();
        if (preferred == null || "auto".equals(preferred)) {
            return "自动（设备 ABI: " + device + "）";
        }
        return preferred + "（设备 ABI: " + device + "）";
    }

    private void showAbiDialog() {
        final String[] values = {"auto", "x86_64", "arm64-v8a"};
        final String[] labels = {"自动（推荐，按设备 ABI）", "x86_64", "arm64-v8a"};
        String current = AlpineRuntime.getPreferredAbi(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("选择 ABI（设备支持：" + AlpineRuntime.getDeviceAbi() + "）")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        AlpineRuntime.setPreferredAbi(TerminalActivity.this, values[which]);
                        dialog.dismiss();
                        appendPlain("\n[*] ABI 已切换为：" + labels[which] + "，正在重启终端（如 ABI 变化会重新解压 rootfs）…\n");
                        restartSession();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showPathsDialog() {
        File base = AlpineRuntime.getBaseDir(this);
        String message = "Alpine 根文件系统：\n" + new File(base, "root").getAbsolutePath()
                + "\n\n用户 home（重装应用也保留）：\n" + new File(base, "home").getAbsolutePath()
                + "\n\nproot 依赖库：\n" + new File(base, "L").getAbsolutePath();
        new AlertDialog.Builder(this)
                .setTitle("存储路径")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void clearRootfs() {
        File root = new File(AlpineRuntime.getBaseDir(this), "root");
        AlpineRuntime.deleteRecursively(root);
        appendPlain("\n[*] 已清除 Alpine 文件系统，正在重新解压…\n");
        restartSession();
    }

    @Override
    protected void onDestroy() {
        if (session != null) {
            session.stop();
        }
        super.onDestroy();
    }
}
