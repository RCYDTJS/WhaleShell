package com.DR.RF.terminal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Map;

/**
 * 终端会话。
 *
 * 优先运行 proot + Alpine rootfs：
 *   1) 先尝试用 /system/bin/linker64 --library-path <nativeLibDir> 启动 proot（部分 ROM/兼容层会忽略 LD_LIBRARY_PATH）；
 *   2) 失败再用普通方式直接 exec proot；
 *   3) 都不行则回退到系统 /system/bin/sh。
 *
 * 命令结束判断：命令执行后向 shell 发送 printf 输出 "__DFM_CMD_DONE__<exit>__DFM_PWD__<cwd>" 标记。
 */
public class TerminalSession {

    public interface Listener {
        void onReady(String shellName, String abi);

        void onOutput(String text);

        void onCommandFinished(int exitCode, String cwd);

        void onError(String message);
    }

    private static final String MARKER = "__DFM_CMD_DONE__";
    private static final String PWD_MARK = "__DFM_PWD__";
    private static final java.util.regex.Pattern ANSI_PATTERN =
            java.util.regex.Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Process process;
    private BufferedWriter writer;
    private volatile boolean stopped = false;
    private Listener listener;
    private String shellLabel = "终端";
    private String abi = "";

    public TerminalSession(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public boolean isReady() {
        return writer != null;
    }

    public void start(final Listener listener) {
        this.listener = listener;
        new Thread(new Runnable() {
            @Override
            public void run() {
                startInternal();
            }
        }, "terminal-starter").start();
    }

    private void startInternal() {
        String lastError = null;
        try {
            AlpineRuntime.ExecSpec spec = AlpineRuntime.prepare(appContext, new AlpineRuntime.Progress() {
                @Override
                public void onProgress(String message) {
                    emit("[*] " + message + "\n");
                }
            });

            if (spec != null) {
                shellLabel = spec.shellName;
                abi = spec.abi;
                Process p = startProcess(spec, buildDirectCommand(spec));
                if (p != null) {
                    // 等一会儿看是否立刻失败（例如 "CANNOT LINK EXECUTABLE" / 权限问题）
                    try {
                        Thread.sleep(900);
                    } catch (InterruptedException ignored) {
                    }
                    if (p.isAlive()) {
                        process = p;
                        writer = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), "UTF-8"));
                        postReady();
                        startReadLoop();
                        return;
                    }
                    lastError = drain(p);
                    p.destroy();
                }
            }

            // 回退系统 shell
            shellLabel = (spec == null)
                    ? "系统 Shell（Alpine 不可用，已回退 /system/bin/sh）"
                    : "系统 Shell（Alpine 启动失败，已回退 /system/bin/sh）";
            abi = "";
            if (lastError != null && !lastError.trim().isEmpty()) {
                emit("[!] Alpine 启动失败：" + lastError.trim() + "\n");
            }
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh");
            pb.environment().put("PATH", "/sbin:/system/sbin:/system/bin:/system/xbin:/vendor/bin");
            pb.environment().put("TERM", "xterm");
            pb.environment().put("HOME", appContext.getFilesDir().getAbsolutePath());
            pb.redirectErrorStream(true);
            pb.directory(appContext.getFilesDir());
            process = pb.start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), "UTF-8"));
            postReady();
            startReadLoop();
        } catch (final Exception e) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (listener != null) {
                        listener.onError("终端启动失败：" + e.getMessage());
                    }
                }
            });
        }
    }

    private String[] buildDirectCommand(AlpineRuntime.ExecSpec spec) {
        String[] command = new String[1 + spec.prootArgs.length];
        command[0] = spec.prootPath;
        System.arraycopy(spec.prootArgs, 0, command, 1, spec.prootArgs.length);
        return command;
    }

    private Process startProcess(AlpineRuntime.ExecSpec spec, String[] command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            for (Map.Entry<String, String> entry : spec.environment.entrySet()) {
                pb.environment().put(entry.getKey(), entry.getValue());
            }
            pb.redirectErrorStream(true);
            pb.directory(appContext.getFilesDir());
            return pb.start();
        } catch (IOException e) {
            return null;
        }
    }

    private String drain(Process p) {
        StringBuilder sb = new StringBuilder();
        try {
            byte[] buffer = new byte[4096];
            long deadline = System.currentTimeMillis() + 500;
            while (System.currentTimeMillis() < deadline) {
                if (p.getInputStream().available() > 0) {
                    int len = p.getInputStream().read(buffer);
                    if (len < 0) {
                        break;
                    }
                    sb.append(new String(buffer, 0, len, "UTF-8"));
                } else {
                    Thread.sleep(20);
                }
            }
        } catch (Exception ignored) {
        }
        return stripAnsi(sb.toString());
    }

    private void postReady() {
        final String label = shellLabel;
        final String abiName = abi;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!stopped && listener != null) {
                    listener.onReady(label, abiName);
                }
            }
        });
    }

    private void startReadLoop() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                readLoop();
            }
        }, "terminal-reader").start();
    }

    private void readLoop() {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), "UTF-8"));
            StringBuilder line = new StringBuilder();
            int ch;
            while ((ch = reader.read()) != -1) {
                if (ch == '\n') {
                    final String text = stripAnsi(line.toString());
                    line.setLength(0);
                    handleLine(text);
                } else if (ch != '\r') {
                    line.append((char) ch);
                }
            }
        } catch (IOException ignored) {
        }
        emit("\n[*] 终端会话已结束，可点「重启」重新连接\n");
    }

    private void handleLine(String text) {
        int markerIndex = text.indexOf(MARKER);
        if (markerIndex < 0) {
            emit(text + "\n");
            return;
        }
        String before = text.substring(0, markerIndex);
        if (!before.isEmpty()) {
            emit(before + "\n");
        }
        String rest = text.substring(markerIndex + MARKER.length());
        int pwdIndex = rest.indexOf(PWD_MARK);
        String exitString = pwdIndex >= 0 ? rest.substring(0, pwdIndex) : rest;
        final String cwd = pwdIndex >= 0 ? rest.substring(pwdIndex + PWD_MARK.length()) : "";
        final int exitCode;
        try {
            exitCode = Integer.parseInt(exitString.trim());
        } catch (Exception e) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!stopped && listener != null) {
                    listener.onCommandFinished(exitCode, cwd);
                }
            }
        });
    }

    private static String stripAnsi(String value) {
        return ANSI_PATTERN.matcher(value).replaceAll("");
    }

    private void emit(final String text) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!stopped && listener != null) {
                    listener.onOutput(text);
                }
            }
        });
    }

    public void exec(final String command) {
        if (writer == null) {
            return;
        }
        try {
            writer.write(command + "\n");
            writer.write("printf \"%s%s%s%s\\n\" \"" + MARKER + "\" \"$?\" \"" + PWD_MARK + "\" \"$PWD\"\n");
            writer.flush();
        } catch (IOException e) {
            emit("[!] 写入命令失败：" + e.getMessage() + "\n");
        }
    }

    public void stop() {
        stopped = true;
        try {
            if (writer != null) {
                writer.close();
            }
        } catch (IOException ignored) {
        }
        if (process != null) {
            process.destroy();
        }
    }
}
