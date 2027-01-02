package com.DR.RF.terminal;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.main.AppState;
import com.DR.RF.main.BottomNavHelper;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 终端页面（Termux 风格）：点击终端区域直接用软键盘输入，回车执行，
 * 执行完不需要再次点击，可以继续输入下一条命令。
 *
 * 另外提供快捷按键栏（粘贴/复制/键盘/诊断、历史命令、常用符号），
 * 用来弥补部分系统输入法（如鸿蒙安全键盘）没有剪贴板粘贴的问题。
 *
 * 提示符格式：WSM <时间> <退出码> <当前目录> $
 */
public class TerminalActivity extends AppCompatActivity {

    /** 可选：打开终端后自动进入这个文件/目录（文件页「用终端打开」、跨应用分享用） */
    public static final String EXTRA_PATH = "term_path";
    /** 可选：强制这次会话使用系统 Shell（Alpine 内看不到 /storage） */
    public static final String EXTRA_FORCE_SYSTEM = "term_force_system";
    /** 可选：启动完成后自动执行一条命令 */
    public static final String EXTRA_COMMAND = "term_command";

    private static final int MAX_OUTPUT_CHARS = 200_000;

    /** 「命令查询」页返回命令示例的请求码 */
    private static final int REQUEST_COMMAND_LOOKUP = 2101;

    private static final int COLOR_PROMPT = 0xFFE0E0E0;
    private static final int COLOR_TIME = 0xFF00E5FF;
    private static final int COLOR_EXIT = 0xFF66FF66;
    private static final int COLOR_CWD = 0xFF66A0FF;
    private static final int COLOR_DOLLAR = 0xFFFF6666;
    private static final int COLOR_COMMAND = 0xFFFFFFFF;
    private static final int COLOR_CURSOR = 0xFF33FF77;

    private static final String[] SYMBOL_KEYS = {
            "/", "|", "-", "_", "~", ">", "<", "*", "&", "$", "#", "=", "+", "@",
            ":", ";", ".", ",", "\"", "'", "`", "\\", "(", ")", "[", "]", "{", "}",
            "!", "?", "^", "%"
    };

    private TextView output;
    private TextView status;
    private ScrollView scroll;
    private TerminalInputView inputView;
    private View bottomNav;
    private boolean keyboardVisible = false;

    private TerminalSession session;
    private final SpannableStringBuilder outputBuffer = new SpannableStringBuilder();

    private String inputLine = "";
    private String composingText = "";

    private String currentCwd = "/home";
    private int lastExitCode = 0;
    private boolean commandRunning = false;
    private boolean diagnosing = false;

    /** 启动后要进入的位置 / 自动执行的命令（来自 Intent） */
    private String pendingPath;
    private String pendingCommand;
    private boolean forceSystemShell;

    private final List<String> history = new ArrayList<>();
    private int historyIndex = -1;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    /** 命令长时间没结束时给出提示（某些环境 proot 执行外部命令可能非常慢） */
    private final Runnable commandTimeoutNotice = new Runnable() {
        @Override
        public void run() {
            if (commandRunning) {
                commandRunning = false;
                appendOutput("[*] 命令执行时间较长：可能在该系统上很慢或受系统限制，"
                        + "可继续等待，或点「重启」重新连接\n");
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_terminal);

        if (getIntent() != null) {
            pendingPath = getIntent().getStringExtra(EXTRA_PATH);
            pendingCommand = getIntent().getStringExtra(EXTRA_COMMAND);
            forceSystemShell = getIntent().getBooleanExtra(EXTRA_FORCE_SYSTEM, false);
        }

        output = findViewById(R.id.term_output);
        status = findViewById(R.id.term_status);
        scroll = findViewById(R.id.term_scroll);
        inputView = findViewById(R.id.term_hidden_input);

        bottomNav = findViewById(R.id.bottom_nav);
        BottomNavHelper.setup(this, bottomNav, R.id.Linux_container, true);

        setupTapToKeyboard();
        setupQuickKeys();
        setupKeyboardWatcher();

        // 长按终端内容：弹出一个可选择的文本对话框（方便复制）
        output.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showTranscriptDialog();
                return true;
            }
        });

        inputView.setListener(new TerminalInputView.Listener() {
            @Override
            public void onCommittedText(String text) {
                inputLine += text;
                composingText = "";
                render();
            }

            @Override
            public void onComposingText(String text) {
                composingText = text == null ? "" : text;
                render();
            }

            @Override
            public void onBackspace(int count) {
                if (!composingText.isEmpty()) {
                    composingText = "";
                } else {
                    int remove = Math.min(count, inputLine.length());
                    if (remove > 0) {
                        inputLine = inputLine.substring(0, inputLine.length() - remove);
                    }
                }
                render();
            }

            @Override
            public void onEnter() {
                submitCurrentInput();
            }

            @Override
            public void onTap() {
                focusInput();
            }
        });

        findViewById(R.id.btn_clear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                outputBuffer.clear();
                appendPrompt();
                focusInput();
            }
        });

        findViewById(R.id.btn_restart).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restartSession();
            }
        });

        findViewById(R.id.btn_command_lookup).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 先收起键盘，避免命令查询页一打开就被键盘挡住列表
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && inputView != null) {
                    imm.hideSoftInputFromWindow(inputView.getWindowToken(), 0);
                }
                startActivityForResult(new Intent(TerminalActivity.this, CommandLookupActivity.class),
                        REQUEST_COMMAND_LOOKUP);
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

    /**
     * 命令查询页返回：把选中的命令示例填进输入框（不自动回车、不写历史、不触发危险命令确认）。
     * 输入框已有内容时用空格分隔后追加，方便一次组合多条命令；用户可继续修改后再自己回车执行。
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_COMMAND_LOOKUP || resultCode != RESULT_OK || data == null) {
            return;
        }
        String command = data.getStringExtra(CommandLookupActivity.EXTRA_COMMAND);
        if (command == null) {
            return;
        }
        command = command.trim();
        if (command.isEmpty()) {
            return;
        }
        if (inputLine.isEmpty()) {
            inputLine = command;
        } else {
            if (!inputLine.endsWith(" ")) {
                inputLine += " ";
            }
            inputLine += command;
        }
        composingText = "";
        historyIndex = -1;
        render();
        focusInput();
        Toast.makeText(this, "已填入命令，确认后按回车执行", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bottomNav != null) {
            // 自绘悬浮导航：回到本页时重新套用选中态（替代旧的 setSelectedItemId）
            BottomNavHelper.setup(this, bottomNav, R.id.Linux_container, true);
        }
    }

    // ==================== 输入 / 键盘 ====================

    /** 点击终端任意处弹出软键盘（包括文字下面的空白区域） */
    private void setupTapToKeyboard() {
        // ScrollView / TextView 不参与焦点竞争，否则会抢走隐藏输入视图的焦点，
        // 导致输入法键盘弹出但回车/文字进不去（HarmonyOS 等系统上尤其明显）
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        output.setFocusable(false);
        output.setFocusableInTouchMode(false);
        final GestureDetector detector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapUp(MotionEvent e) {
                        focusInput();
                        return true;
                    }
                });
        View.OnTouchListener listener = new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                detector.onTouchEvent(event);
                return false;
            }
        };
        scroll.setOnTouchListener(listener);
        output.setOnTouchListener(listener);
    }

    private void focusInput() {
        if (inputView == null) {
            return;
        }
        inputView.setFocusableInTouchMode(true);
        if (!inputView.hasFocus()) {
            inputView.requestFocus();
            if (!inputView.hasFocus()) {
                inputView.requestFocusFromTouch();
            }
        }
        // 输入法在部分 ROM 上需要延迟一点再 show，否则会被系统忽略
        inputView.postDelayed(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm =
                        (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(inputView, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        }, 60);
        inputView.postDelayed(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm =
                        (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && !imm.isAcceptingText() && inputView.hasFocus()) {
                    imm.showSoftInput(inputView, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        }, 400);
    }

    private void toggleKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) {
            return;
        }
        if (imm.isAcceptingText()) {
            imm.hideSoftInputFromWindow(inputView.getWindowToken(), 0);
        } else {
            focusInput();
        }
    }

    // ==================== 快捷按键栏 ====================

    private void setupQuickKeys() {
        LinearLayout row1 = findViewById(R.id.term_keys_row1);
        LinearLayout row2 = findViewById(R.id.term_keys_row2);
        if (row1 == null || row2 == null) {
            return;
        }
        addKey(row1, "粘贴", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteFromClipboard(false);
            }
        }, new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                pasteFromClipboard(true);
                return true;
            }
        });
        addKey(row1, "复制", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyTranscript();
            }
        }, null);
        addKey(row1, "键盘", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleKeyboard();
            }
        }, null);
        addKey(row1, "诊断", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runDiagnostics();
            }
        }, null);
        addKey(row1, "↑", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                historyPrev();
            }
        }, null);
        addKey(row1, "↓", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                historyNext();
            }
        }, null);
        addKey(row1, "符号", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSymbolPicker();
            }
        }, null);

        final String[] common = {"/", "|", "-", "~", "&", "$", "*"};
        for (final String symbol : common) {
            addKey(row2, symbol, false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    insertSymbol(symbol);
                }
            }, null);
        }
    }

    /** Termux 风格按键：两行、等宽、深海玻璃圆角键（按下有青色水波） */
    private void addKey(LinearLayout row, String label, boolean function,
                        View.OnClickListener click, View.OnLongClickListener longClick) {
        TextView key = new TextView(this);
        key.setText(label);
        key.setTextColor(ContextCompat.getColor(this,
                function ? R.color.ui_term_key_func_text : R.color.ui_term_key_symbol_text));
        key.setTextSize(function ? 12f : 14f);
        key.setTypeface(Typeface.MONOSPACE);
        key.setGravity(Gravity.CENTER);
        key.setSingleLine(true);
        key.setIncludeFontPadding(false);
        key.setPadding(dp(2), 0, dp(2), 0);
        key.setBackgroundResource(R.drawable.bg_term_key);
        key.setOnClickListener(click);
        if (longClick != null) {
            key.setOnLongClickListener(longClick);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        params.setMargins(dp(3), 0, dp(3), 0);
        row.addView(key, params);
    }

    private void insertSymbol(String symbol) {
        inputLine += symbol;
        composingText = "";
        render();
        focusInput();
    }

    /** 符号面板：键盘打不出来的字符都在这里 */
    private void showSymbolPicker() {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(16), dp(8), dp(16), dp(8));

        LinearLayout row = null;
        for (int i = 0; i < SYMBOL_KEYS.length; i++) {
            if (i % 8 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row);
            }
            final String symbol = SYMBOL_KEYS[i];
            TextView cell = new TextView(this);
            cell.setText(symbol);
            cell.setTextColor(ContextCompat.getColor(this, R.color.app_accent));
            cell.setTextSize(16f);
            cell.setTypeface(Typeface.MONOSPACE);
            cell.setGravity(Gravity.CENTER);
            cell.setBackgroundResource(R.drawable.ui_term_symbol_cell);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    insertSymbol(symbol);
                }
            });
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
            cellParams.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(cell, cellParams);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(grid);
        new LocalizedAlertDialogBuilder(this)
                .setTitle("插入符号")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show();
    }

    /**
     * 键盘弹出时隐藏底部导航（文件 / Whale / 终端），把空间让给终端和键盘；
     * 键盘收起后恢复。
     */
    private void setupKeyboardWatcher() {
        final View root = findViewById(R.id.terminal_root);
        if (root == null) {
            return;
        }
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        if (isFinishing()) {
                            return;
                        }
                        Rect visibleFrame = new Rect();
                        root.getWindowVisibleDisplayFrame(visibleFrame);
                        int screenHeight = root.getRootView().getHeight();
                        int hiddenHeight = screenHeight - visibleFrame.bottom;
                        boolean visible = hiddenHeight > screenHeight * 0.15;
                        if (visible == keyboardVisible) {
                            return;
                        }
                        keyboardVisible = visible;
                        if (bottomNav != null) {
                            bottomNav.setVisibility(visible ? View.GONE : View.VISIBLE);
                        }
                    }
                });
    }

    // ==================== 剪贴板 ====================

    private String readClipboard() {
        try {
            ClipboardManager manager =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager == null || !manager.hasPrimaryClip()) {
                return null;
            }
            ClipData clip = manager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return null;
            }
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            return text == null ? null : text.toString();
        } catch (Exception e) {
            // 部分系统（如鸿蒙、部分 ROM）会限制剪贴板读取
            return null;
        }
    }

    private void pasteFromClipboard(boolean execute) {
        String text = readClipboard();
        if (text == null || text.trim().isEmpty()) {
            Toast.makeText(this, "剪贴板为空（可能被系统限制读取，可长按终端选文字复制）",
                    Toast.LENGTH_SHORT).show();
            focusInput();
            return;
        }
        String sanitized = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (sanitized.contains("\n")) {
            // 多行内容合并成一行执行（命令通道一次只处理一行）
            StringBuilder joined = new StringBuilder();
            for (String line : sanitized.split("\n")) {
                String value = line.trim();
                if (value.isEmpty()) {
                    continue;
                }
                if (joined.length() > 0) {
                    joined.append(" ; ");
                }
                joined.append(value);
            }
            sanitized = joined.toString();
        }
        inputLine += sanitized;
        composingText = "";
        render();
        if (execute) {
            submitCurrentInput();
        } else {
            focusInput();
        }
    }

    private void copyTranscript() {
        String text = outputBuffer.toString();
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "终端还没有内容", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ClipboardManager manager =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager == null) {
                return;
            }
            manager.setPrimaryClip(ClipData.newPlainText("终端输出", text));
            Toast.makeText(this, "已复制终端内容（" + text.length() + " 字符）",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "复制失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 长按终端：弹出可选择文本的对话框 */
    private void showTranscriptDialog() {
        final TextView transcript = new TextView(this);
        transcript.setText(outputBuffer.toString());
        transcript.setTypeface(android.graphics.Typeface.MONOSPACE);
        transcript.setTextSize(12);
        transcript.setTextColor(0xFFDDDDDD);
        transcript.setTextIsSelectable(true);
        transcript.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView container = new ScrollView(this);
        container.addView(transcript);
        new LocalizedAlertDialogBuilder(this)
                .setTitle("终端内容（可长按选择）")
                .setView(container)
                .setPositiveButton("复制全部", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        copyTranscript();
                    }
                })
                .setNegativeButton("关闭", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        focusInput();
                    }
                })
                .show();
    }

    // ==================== 历史命令 ====================

    private void historyPrev() {
        if (history.isEmpty()) {
            return;
        }
        historyIndex = Math.min(historyIndex + 1, history.size() - 1);
        inputLine = history.get(history.size() - 1 - historyIndex);
        composingText = "";
        render();
    }

    private void historyNext() {
        if (historyIndex < 0) {
            return;
        }
        historyIndex--;
        inputLine = historyIndex < 0 ? "" : history.get(history.size() - 1 - historyIndex);
        composingText = "";
        render();
    }

    // ==================== 命令执行 ====================

    /** 回车：把当前输入（含输入法组字）作为一条命令执行 */
    private void submitCurrentInput() {
        String command = (inputLine + composingText).trim();
        inputLine = "";
        composingText = "";
        if (command.isEmpty()) {
            render();
            return;
        }
        historyIndex = -1;
        DangerGuard.Risk risk = DangerGuard.check(command,
                session != null && session.isSystemShell());
        if (risk != null) {
            showDangerCommandConfirm(command, risk);
            return;
        }
        executeWithHistory(command);
    }

    /** 记录历史并执行一条命令 */
    private void executeWithHistory(String command) {
        if (history.isEmpty() || !history.get(history.size() - 1).equals(command)) {
            history.add(command);
        }
        historyIndex = -1;
        executeCommand(command);
    }

    /**
     * 危险命令（清空根目录 / 手机存储 / home 等）先弹确认框：
     * 说明当前是系统 Shell 还是 Alpine、删掉会有什么后果；取消则把命令放回输入框。
     */
    private void showDangerCommandConfirm(final String command, final DangerGuard.Risk risk) {
        render();
        new LocalizedAlertDialogBuilder(this)
                .setTitle("危险命令确认：" + risk.title)
                .setMessage(risk.detail + "\n\n命令：\n" + command)
                .setPositiveButton("仍要执行", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        executeWithHistory(command);
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        inputLine = command;
                        render();
                        focusInput();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        inputLine = command;
                        render();
                        focusInput();
                    }
                })
                .show();
    }

    private void executeCommand(String command) {
        if (session == null || !session.isReady()) {
            appendOutput("[!] 终端还在启动中，请稍等…\n");
            focusInput();
            return;
        }
        appendColored(outputBuffer, command + "\n", COLOR_COMMAND, false);
        render();
        session.exec(command);
        commandRunning = true;
        uiHandler.removeCallbacks(commandTimeoutNotice);
        long noticeDelay = (session != null && session.isCommandMode()) ? 45000 : 12000;
        uiHandler.postDelayed(commandTimeoutNotice, noticeDelay);
        focusInput();
    }

    /** 从文件页 / 跨应用打开时：自动 cd 到文件所在目录并列出来；也可以带一条要执行的命令 */
    private void runPendingActions() {
        if (session == null) {
            return;
        }
        if (pendingPath != null && !pendingPath.trim().isEmpty()) {
            String path = pendingPath.trim();
            pendingPath = null;
            File target = new File(path);
            File dir = target.isDirectory() ? target : target.getParentFile();
            if (dir != null && dir.isDirectory()) {
                if (session.isSystemShell()) {
                    String listing = target.isFile()
                            ? " && ls -l " + shellQuote(target.getName()) : " && ls -l";
                    executeCommand("cd " + shellQuote(dir.getAbsolutePath()) + listing);
                } else {
                    String mode = AlpineStorage.getMode(TerminalActivity.this);
                    String guest = AlpinePathRouter.toAlpinePath(dir.getAbsolutePath());
                    if (AlpineStorage.isMounted(mode) && guest != null) {
                        String listing = target.isFile()
                                ? " && ls -l " + shellQuote(target.getName()) : " && ls -l";
                        executeCommand("cd " + shellQuote(guest) + listing);
                    } else if (!AlpineStorage.isMounted(mode)) {
                        appendOutput("[*] 手机存储挂载已关闭，Alpine 内访问不了 "
                                + dir.getAbsolutePath() + "。可在 设置 → 手机存储挂载 里开启，"
                                + "或把 设置 → 启动方式 切到系统 Shell 再打开。\n");
                    } else {
                        appendOutput("[*] 这个位置不在 Alpine 可映射的手机主存储内："
                                + dir.getAbsolutePath() + "。可在 设置 → 启动方式 切换到系统 Shell 查看。\n");
                    }
                }
            } else {
                appendOutput("[*] 目录不存在：" + path + "\n");
            }
        }
        if (pendingCommand != null && !pendingCommand.trim().isEmpty()) {
            String command = pendingCommand.trim();
            pendingCommand = null;
            executeCommand(command);
        }
    }

    /** 单引号转义，路径里有空格/中文也安全 */
    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private void startSession() {
        status.setText("正在准备终端…");
        appendOutput("正在启动终端会话…\n");

        session = new TerminalSession(this, forceSystemShell);
        session.start(new TerminalSession.Listener() {
            @Override
            public void onReady(String shellName, String abi, String initialCwd) {
                String label = shellName;
                if (session.getVariantLabel() != null && !session.getVariantLabel().isEmpty()) {
                    label = shellName + " · " + session.getVariantLabel();
                }
                status.setText(label);
                AppState.terminalRunning = true;
                AppState.terminalDetail = label;
                currentCwd = (initialCwd == null || initialCwd.isEmpty()) ? "/home" : initialCwd;
                lastExitCode = 0;
                appendPrompt();
                uiHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        focusInput();
                    }
                }, 400);
                uiHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        runPendingActions();
                    }
                }, 600);
            }

            @Override
            public void onOutput(String text) {
                appendOutput(text);
            }

            @Override
            public void onCommandFinished(int exitCode, String cwd) {
                commandRunning = false;
                uiHandler.removeCallbacks(commandTimeoutNotice);
                lastExitCode = exitCode;
                if (cwd != null && !cwd.isEmpty()) {
                    currentCwd = cwd;
                }
                appendPrompt();
                focusInput();
            }

            @Override
            public void onError(String message) {
                status.setText("终端异常");
                appendOutput("[错误] " + message + "\n");
            }
        });
    }

    private void restartSession() {
        commandRunning = false;
        uiHandler.removeCallbacks(commandTimeoutNotice);
        if (session != null) {
            session.stop();
        }
        outputBuffer.clear();
        inputLine = "";
        composingText = "";
        appendOutput("\n[*] 正在重启终端…\n");
        startSession();
    }

    /** 运行 proot 兼容性诊断：把每种配置的探测结果打印到终端 */
    private void runDiagnostics() {
        if (session == null) {
            appendOutput("[!] 终端未启动，无法诊断\n");
            return;
        }
        if (diagnosing) {
            Toast.makeText(this, "诊断正在进行中…", Toast.LENGTH_SHORT).show();
            return;
        }
        diagnosing = true;
        Toast.makeText(this, "诊断中，可能需要 10~40 秒，结果会打印在终端里",
                Toast.LENGTH_LONG).show();
        session.runDiagnostics(new TerminalSession.DiagnosticListener() {
            @Override
            public void onLine(String line) {
                appendOutput(line);
            }

            @Override
            public void onFinished(boolean alpineUsable) {
                diagnosing = false;
                if (alpineUsable) {
                    appendOutput("[*] Alpine 可用：点「重启」后生效\n");
                } else if (AlpineRuntime.isSystemShellForced(TerminalActivity.this)
                        || AlpineRuntime.isAlpineAutoDisabled(TerminalActivity.this)) {
                    appendOutput("[!] 当前使用系统 Shell；想再试 Alpine：设置 →「proot 配置：…（点此重新探测）」\n");
                } else {
                    appendOutput("[!] 如果 Alpine 不可用，可到「设置 → 启动方式」切换系统 Shell\n");
                }
                focusInput();
            }
        });
    }

    // ==================== 输出渲染 ====================

    /** 把用户输入的字符实时显示在提示符后面（没有可见输入框） */
    private void render() {
        SpannableStringBuilder full = new SpannableStringBuilder(outputBuffer);
        if (!inputLine.isEmpty()) {
            appendColored(full, inputLine, COLOR_COMMAND, false);
        }
        if (!composingText.isEmpty()) {
            appendColored(full, composingText, COLOR_COMMAND, false);
        }
        appendColored(full, "▍", COLOR_CURSOR, false);
        output.setText(full);
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void appendPrompt() {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        appendColored(outputBuffer, "WSM ", COLOR_PROMPT, true);
        appendColored(outputBuffer, time, COLOR_TIME, true);
        outputBuffer.append(' ');
        appendColored(outputBuffer, String.valueOf(lastExitCode), COLOR_EXIT, true);
        outputBuffer.append(' ');
        appendColored(outputBuffer, currentCwd, COLOR_CWD, true);
        outputBuffer.append(' ');
        appendColored(outputBuffer, "$", COLOR_DOLLAR, true);
        outputBuffer.append(' ');
        trimBuffer();
        render();
    }

    private void appendOutput(String text) {
        outputBuffer.append(text);
        trimBuffer();
        render();
    }

    private static void appendColored(SpannableStringBuilder target, String text, int color, boolean bold) {
        int start = target.length();
        target.append(text);
        target.setSpan(new ForegroundColorSpan(color), start, target.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (bold) {
            target.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, target.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void trimBuffer() {
        if (outputBuffer.length() > MAX_OUTPUT_CHARS) {
            outputBuffer.delete(0, outputBuffer.length() - MAX_OUTPUT_CHARS);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ==================== 设置 ====================

    private void showSettingsDialog() {
        String variant = AlpineRuntime.getCachedVariantId(this);
        String[] items = {
                "ABI 选择（当前：" + abiLabel() + "）",
                "兼容模式（关闭 seccomp 加速）：" + (AlpineRuntime.isNoSeccompEnabled(this) ? "开" : "关"),
                "启动方式：" + (AlpineRuntime.isSystemShellForced(this) ? "系统 Shell" : "Alpine (proot)"),
                "执行模式：" + execModeLabel(),
                "手机存储挂载：" + AlpineStorage.shortLabel(AlpineStorage.getMode(this)) + "（读写 / 只读 / 关闭）",
                "后台保活：" + AlpineKeepAlive.label(AlpineKeepAlive.isEnabled(this)),
                "Alpine 工具与镜像源…",
                "proot 配置：" + variantLabel(variant) + "（点此重新探测）",
                "运行兼容性诊断（外部命令 / apk）",
                "查看存储路径",
                "清除 Alpine 文件系统（重新解压）",
                "重启终端"
        };
        new LocalizedAlertDialogBuilder(this)
                .setTitle("终端设置")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showAbiDialog();
                        } else if (which == 1) {
                            boolean enabled = !AlpineRuntime.isNoSeccompEnabled(TerminalActivity.this);
                            AlpineRuntime.setNoSeccompEnabled(TerminalActivity.this, enabled);
                            AlpineRuntime.setInteractiveKnownGood(TerminalActivity.this, false);
                            AlpineRuntime.setAlpineAutoDisabled(TerminalActivity.this, false);
                            appendOutput("\n[*] 兼容模式已" + (enabled ? "开启" : "关闭")
                                    + "，重新探测后重启终端…\n");
                            AlpineRuntime.resetCachedVariantId(TerminalActivity.this);
                            restartSession();
                        } else if (which == 2) {
                            boolean useSystemShell = !AlpineRuntime.isSystemShellForced(TerminalActivity.this);
                            AlpineRuntime.setSystemShellForced(TerminalActivity.this, useSystemShell);
                            if (!useSystemShell) {
                                // 手动切回 Alpine：清掉“自动禁用/已知可用”标记，重新完整探测
                                AlpineRuntime.setAlpineAutoDisabled(TerminalActivity.this, false);
                                AlpineRuntime.setInteractiveKnownGood(TerminalActivity.this, false);
                            }
                            appendOutput("\n[*] 启动方式已切换为：" + (useSystemShell ? "系统 Shell" : "Alpine (proot)")
                                    + "，正在重启终端…\n");
                            restartSession();
                        } else if (which == 3) {
                            showExecModeDialog();
                        } else if (which == 4) {
                            showStorageModeDialog();
                        } else if (which == 5) {
                            boolean enabled = !AlpineKeepAlive.isEnabled(TerminalActivity.this);
                            AlpineKeepAlive.setEnabled(TerminalActivity.this, enabled);
                            if (enabled) {
                                appendOutput("\n[*] 后台保活已开启：前台保活服务 + CPU 唤醒锁正在运行。"
                                        + "切到别的 App 或熄屏后，AI 长任务、装包和长命令会尽量继续（通知栏会显示常驻通知）。\n");
                            } else {
                                appendOutput("\n[*] 后台保活已关闭：保活服务已停止，CPU 唤醒锁已释放。\n");
                            }
                        } else if (which == 6) {
                            startActivity(new Intent(TerminalActivity.this, AlpineToolboxActivity.class));
                        } else if (which == 7) {
                            AlpineRuntime.resetCachedVariantId(TerminalActivity.this);
                            AlpineRuntime.setInteractiveKnownGood(TerminalActivity.this, false);
                            AlpineRuntime.setAlpineAutoDisabled(TerminalActivity.this, false);
                            appendOutput("\n[*] 已清除缓存的 proot 配置，正在重新探测并重启终端…\n");
                            restartSession();
                        } else if (which == 8) {
                            runDiagnostics();
                        } else if (which == 9) {
                            showPathsDialog();
                        } else if (which == 10) {
                            clearRootfs();
                        } else {
                            restartSession();
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        focusInput();
                    }
                })
                .show();
    }

    /** 手机存储挂载方式：读写 / 只读（Landlock 强制）/ 关闭（涉及存储的命令走系统 Shell） */
    private void showStorageModeDialog() {
        final String mode = AlpineStorage.getMode(this);
        final String[] modes = {AlpineStorage.MODE_RW, AlpineStorage.MODE_RO, AlpineStorage.MODE_OFF};
        String[] labels = {
                "读写挂载（推荐）",
                "只读挂载（Landlock 强制）",
                "关闭挂载（涉及存储的命令走系统 Shell）"
        };
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(mode)) {
                checked = i;
                break;
            }
        }
        new LocalizedAlertDialogBuilder(this)
                .setTitle("手机存储挂载")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String selected = modes[which];
                        dialog.dismiss();
                        if (selected.equals(AlpineStorage.getMode(TerminalActivity.this))) {
                            return;
                        }
                        AlpineStorage.setMode(TerminalActivity.this, selected);
                        appendOutput("\n[*] 手机存储挂载已改为："
                                + AlpineStorage.shortLabel(selected) + "，正在重启终端使设置生效…\n");
                        if (AlpineStorage.MODE_RO.equals(selected)) {
                            appendOutput("    只读模式由 Landlock 在内核层强制："
                                    + "Alpine 可以读 /mnt/sdcard，但任何写入都会被拒绝。\n");
                        } else if (AlpineStorage.MODE_OFF.equals(selected)) {
                            appendOutput("    Alpine 内不挂载手机存储；涉及 /sdcard 的命令会自动改用系统 Shell 执行。\n");
                        } else {
                            appendOutput("    Alpine 内可用 /mnt/sdcard 读写手机主存储"
                                    + "（/sdcard 与 /storage/emulated/0 指向同一位置）。\n");
                        }
                        restartSession();
                    }
                })
                .setNegativeButton("取消", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        focusInput();
                    }
                })
                .show();
    }

    private String execModeLabel() {
        String mode = AlpineRuntime.getExecMode(this);
        if (AlpineRuntime.EXEC_MODE_INTERACTIVE.equals(mode)) {
            return "交互式 shell（固定）";
        }
        if (AlpineRuntime.EXEC_MODE_COMMAND.equals(mode)) {
            return "逐条命令（固定，兼容性最好）";
        }
        return "自动（推荐）";
    }

    private void showExecModeDialog() {
        final String[] values = {
                AlpineRuntime.EXEC_MODE_AUTO,
                AlpineRuntime.EXEC_MODE_INTERACTIVE,
                AlpineRuntime.EXEC_MODE_COMMAND
        };
        final String[] labels = {
                "自动（先试交互式，不可用时自动切逐条命令）",
                "交互式 shell（固定，可运行交互程序）",
                "逐条命令（固定，每条命令单独运行，兼容性最好）"
        };
        String current = AlpineRuntime.getExecMode(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                checked = i;
                break;
            }
        }
        new LocalizedAlertDialogBuilder(this)
                .setTitle("执行模式")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        AlpineRuntime.setExecMode(TerminalActivity.this, values[which]);
                        AlpineRuntime.setInteractiveKnownGood(TerminalActivity.this, false);
                        AlpineRuntime.setAlpineAutoDisabled(TerminalActivity.this, false);
                        dialog.dismiss();
                        appendOutput("\n[*] 执行模式已切换为：" + execModeLabelShort(values[which])
                                + "，正在重启终端…\n");
                        restartSession();
                    }
                })
                .setNegativeButton("取消", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        focusInput();
                    }
                })
                .show();
    }

    private static String execModeLabelShort(String mode) {
        if (AlpineRuntime.EXEC_MODE_INTERACTIVE.equals(mode)) {
            return "交互式 shell";
        }
        if (AlpineRuntime.EXEC_MODE_COMMAND.equals(mode)) {
            return "逐条命令";
        }
        return "自动";
    }

    private String variantLabel(String variantId) {
        if (variantId == null) {
            return "未探测（首次启动自动探测）";
        }
        if ("default".equals(variantId)) {
            return "默认（seccomp 加速）";
        }
        if ("no_seccomp".equals(variantId)) {
            return "兼容模式（关闭 seccomp）";
        }
        if ("no_link2symlink".equals(variantId)) {
            return "不使用 link2symlink";
        }
        if ("minimal".equals(variantId)) {
            return "最小挂载（不绑定 /proc、/sys）";
        }
        return variantId;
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
        new LocalizedAlertDialogBuilder(this)
                .setTitle("选择 ABI（设备支持：" + AlpineRuntime.getDeviceAbi() + "）")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        AlpineRuntime.setPreferredAbi(TerminalActivity.this, values[which]);
                        AlpineRuntime.setInteractiveKnownGood(TerminalActivity.this, false);
                        AlpineRuntime.setAlpineAutoDisabled(TerminalActivity.this, false);
                        dialog.dismiss();
                        restartSession();
                    }
                })
                .setNegativeButton("取消", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        focusInput();
                    }
                })
                .show();
    }

    private void showPathsDialog() {
        File base = AlpineRuntime.getBaseDir(this);
        String message = "Alpine 根文件系统：\n" + new File(base, "root").getAbsolutePath()
                + "\n\n用户 home（重装应用也保留）：\n" + new File(base, "home").getAbsolutePath()
                + "\n\nproot 依赖库：\n" + new File(base, "L").getAbsolutePath();
        new LocalizedAlertDialogBuilder(this)
                .setTitle("存储路径")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        focusInput();
                    }
                })
                .show();
    }

    private void clearRootfs() {
        File root = new File(AlpineRuntime.getBaseDir(this), "root");
        AlpineRuntime.deleteRecursively(root);
        AlpineRuntime.resetCachedVariantId(this);
        AlpineRuntime.setInteractiveKnownGood(this, false);
        AlpineRuntime.setAlpineAutoDisabled(this, false);
        appendOutput("\n[*] 已清除 Alpine 文件系统，正在重新解压…\n");
        restartSession();
    }

    @Override
    protected void onDestroy() {
        AppState.terminalRunning = false;
        AppState.terminalDetail = "";
        uiHandler.removeCallbacks(commandTimeoutNotice);
        if (session != null) {
            session.stop();
        }
        super.onDestroy();
    }
}
