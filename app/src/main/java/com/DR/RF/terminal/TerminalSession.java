package com.DR.RF.terminal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 终端会话。
 *
 * 优先运行 proot + Alpine rootfs（依赖库通过 proot 的相对 RUNPATH 解析），
 * 启动失败或环境不支持时回退到系统 /system/bin/sh（工作目录为 Linux/home）。
 *
 * 重要：部分 ROM / 兼容层（例如鸿蒙卓易通）上 proot 能启动、shell 内置命令能跑，
 * 但外部命令或绝对路径会失败，所以启动后先跑一段“自检脚本”（cd /、ls /），
 * 依次尝试不同的 proot 配置（seccomp / link2symlink / /proc 绑定 / 登录 shell），
 * 只有自检通过的配置才真正交给用户使用；通过的配置会缓存，下次启动直接复用。
 */
public class TerminalSession {

    public interface Listener {
        void onReady(String shellName, String abi, String initialCwd);

        void onOutput(String text);

        void onCommandFinished(int exitCode, String cwd);

        void onError(String message);
    }

    /** 诊断回调（都已在主线程） */
    public interface DiagnosticListener {
        void onLine(String line);

        void onFinished(boolean alpineUsable);
    }

    private static final String MARKER = "__DFM_CMD_DONE__";
    private static final String PWD_MARK = "__DFM_PWD__";
    private static final long START_ALIVE_WAIT_MS = 900;
    private static final long FIRST_SELFTEST_TIMEOUT_MS = 6_000;
    private static final long SELFTEST_TIMEOUT_MS = 4_500;
    private static final int MAX_ATTEMPTS = 6;

    private static final java.util.regex.Pattern ANSI_PATTERN =
            java.util.regex.Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");

    /** 自检命令：用 shell 内置命令汇报，检查外部命令 ls 与绝对路径是否正常 */
    private static final String SELFTEST_COMMAND =
            "echo __DFM_ST_BEGIN__; "
            + "cd / && echo __DFM_ST_CD_OK__; "
            + "/bin/ls / >/tmp/.dfm_st 2>&1; echo \"__DFM_ST_LSRC__=$?\"; "
            + "printf \"%s%s%s%s\\n\" \"" + MARKER + "\" \"$?\" \"" + PWD_MARK + "\" \"$PWD\"";

    private static final class Attempt {
        final AlpineRuntime.Variant variant;
        final boolean loginShell;

        Attempt(AlpineRuntime.Variant variant, boolean loginShell) {
            this.variant = variant;
            this.loginShell = loginShell;
        }

        String describe() {
            return "proot 配置「" + variant.label + "」" + (loginShell ? "" : "（不使用登录 shell）");
        }
    }

    private static final class Started {
        final Process process;
        final BufferedWriter writer;
        final BufferedReader reader;
        final boolean selftestOk;
        final String capture;

        Started(Process process, BufferedWriter writer, BufferedReader reader,
                boolean selftestOk, String capture) {
            this.process = process;
            this.writer = writer;
            this.reader = reader;
            this.selftestOk = selftestOk;
            this.capture = capture;
        }
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** 这次会话强制使用系统 Shell（从文件页「用终端打开」时用：Alpine 内看不到 /storage） */
    private final boolean forceSystemShell;
    /** 当前会话是否真的跑在 /system/bin/sh 上（而不是 proot 里的 Alpine） */
    private volatile boolean systemShell = false;

    private Process process;
    private BufferedWriter writer;
    private volatile boolean stopped = false;
    private Listener listener;
    private String shellLabel = "终端";
    private String abi = "";
    private String initialCwd = "/home";
    private AlpineRuntime.ExecSpec spec;
    private AlpineRuntime.Variant variant;
    private String variantLabel = "";

    /** 逐条命令模式 */
    private volatile boolean commandMode = false;
    private volatile Process commandProcess;
    private volatile boolean commandRunning = false;
    private volatile int commandGeneration = 0;
    private String commandModeCwd = "/home";
    private final Map<String, String> commandEnv = new java.util.LinkedHashMap<>();
    /** 交互式 shell 在系统 Shell 回退后，Alpine 常驻 shell 的实际目录与逻辑目录不一致，下一条需要先 cd 同步 */
    private volatile boolean interactiveNeedsSync = false;
    /** 当前这条命令是交互式会话用一次性系统 Shell 回退执行的：不要用宿主机 cwd 覆盖 Alpine 逻辑目录 */
    private volatile boolean interactiveSystemFallback = false;
    /** 存储路径提示每次会话只提醒一次，避免每条命令都刷一行 */
    private volatile boolean storageNoticeShown = false;

    public TerminalSession(Context context) {
        this(context, false);
    }

    public TerminalSession(Context context, boolean forceSystemShell) {
        this.appContext = context.getApplicationContext();
        this.forceSystemShell = forceSystemShell;
    }

    public boolean isSystemShell() {
        return systemShell;
    }

    public boolean isReady() {
        return commandMode || writer != null;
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
        if (forceSystemShell) {
            emit("[*] 从文件页打开：直接使用系统 Shell（/system/bin/sh），"
                    + "这样才能进到手机存储里的目录。\n");
            startSystemShellFallback("系统 Shell（本地文件）");
            return;
        }
        String lastError = null;
        try {
            AlpineRuntime.ExecSpec execSpec = AlpineRuntime.prepare(appContext, new AlpineRuntime.Progress() {
                @Override
                public void onProgress(String message) {
                    emit("[*] " + message + "\n");
                }
            });

            if (execSpec != null) {
                spec = execSpec;
                shellLabel = execSpec.shellName;
                abi = execSpec.abi;
                initialCwd = "/home";
                String storageMode = AlpineStorage.getMode(appContext);
                String storageLine = "手机存储：" + AlpineStorage.describe(storageMode);
                if (AlpineStorage.isMounted(storageMode)) {
                    storageLine += "；Alpine 内路径为 /mnt/sdcard（/sdcard 与 /storage/emulated/0 是软链接）";
                }
                emit("[*] " + storageLine + "\n");
                String execMode = AlpineRuntime.getExecMode(appContext);
                boolean autoMode = AlpineRuntime.EXEC_MODE_AUTO.equals(execMode);
                boolean commandModeOnly = AlpineRuntime.EXEC_MODE_COMMAND.equals(execMode);
                boolean commandModeTried = false;
                if (commandModeOnly) {
                    commandModeTried = true;
                    emit("[*] 使用逐条命令模式（每条命令单独运行 Alpine，兼容性最好）\n");
                    if (adoptCommandMode(execSpec)) {
                        return;
                    }
                    emit("[!] 逐条命令模式验证失败，改为尝试交互式 shell…\n");
                }
                List<Attempt> attempts = buildAttempts(execSpec);
                String lastCapture = null;
                long selftestTimeout = FIRST_SELFTEST_TIMEOUT_MS;
                for (int i = 0; i < attempts.size(); i++) {
                    Attempt attempt = attempts.get(i);
                    emit("[*] 正在启动：" + attempt.describe() + " …\n");
                    Started started = tryStart(execSpec, attempt, selftestTimeout);
                    if (started == null) {
                        continue;
                    }
                    if (started.selftestOk) {
                        if (autoMode && !AlpineRuntime.isInteractiveKnownGood(appContext)
                                && !verifyInteractiveStillWorks(started)) {
                            emit("[!] 交互式 shell 启动后很快失效（当前系统的 proot 兼容层限制），"
                                    + "改用逐条命令模式。\n");
                            AlpineRuntime.setInteractiveKnownGood(appContext, false);
                            if (started.process != null) {
                                started.process.destroy();
                            }
                            if (!commandModeTried) {
                                commandModeTried = true;
                                if (adoptCommandMode(execSpec)) {
                                    return;
                                }
                            }
                            // 连逐条命令模式也不可用：这是系统兼容层整体问题，换 proot 配置也没用，
                            // 不再逐个尝试，直接进入系统 Shell 回退，避免启动等几十秒。
                            emit("[!] 逐条命令模式也不可用，跳过其它 proot 配置。\n");
                            break;
                        }
                        if (autoMode) {
                            AlpineRuntime.setInteractiveKnownGood(appContext, true);
                        }
                        adopt(started, attempt);
                        return;
                    }
                    lastCapture = started.capture;
                    if (started.process != null) {
                        started.process.destroy();
                    }
                    selftestTimeout = SELFTEST_TIMEOUT_MS;
                }

                if (!commandModeTried) {
                    emit("[!] 交互式启动都未通过自检，尝试逐条命令模式…\n");
                    if (adoptCommandMode(execSpec)) {
                        return;
                    }
                }

                if (autoMode) {
                    // 自动模式下发现 proot/Alpine 完全不可用：以后直接用系统 Shell（用户可重新探测）
                    AlpineRuntime.setAlpineAutoDisabled(appContext, true);
                    emit("[!] 当前系统的 proot 兼容层无法正常执行 Alpine 命令，"
                            + "已自动改用系统 Shell（终端可正常使用）。\n"
                            + "    以后启动会直接使用系统 Shell；如需再试 Alpine："
                            + "设置 →「proot 配置：…（点此重新探测）」。\n");
                    lastError = null;
                } else {
                    emit("[!] 没有可用的 proot 配置（自检失败）。\n"
                            + "    仍以 Alpine 启动，但命令很可能不可用；可点「诊断」查看详情，"
                            + "或在「设置 → 启动方式」切换系统 Shell。\n");
                    if (lastCapture != null && !lastCapture.trim().isEmpty()) {
                        emit("[!] 自检输出：\n" + tailLines(lastCapture, 6));
                    }
                    Started degraded = startPlain(execSpec, attempts.get(0));
                    if (degraded != null) {
                        adopt(degraded, attempts.get(0), true);
                        return;
                    }
                }
                lastError = "所有 proot 启动尝试都失败";
            }

            // 回退系统 shell
            if (lastError != null && !lastError.trim().isEmpty()) {
                emit("[!] " + lastError.trim() + "\n");
            }
            startSystemShellFallback((execSpec == null)
                    ? (AlpineRuntime.isSystemShellForced(appContext)
                        ? "系统 Shell（手动选择）"
                        : "系统 Shell（Alpine 不可用，已回退 /system/bin/sh）")
                    : "系统 Shell（Alpine 启动失败，已回退 /system/bin/sh）");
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

    /** 启动 /system/bin/sh 回退会话（Alpine 不可用、用户选择系统 Shell、或从文件页打开时） */
    private void startSystemShellFallback(String label) {
        shellLabel = label;
        abi = "";
        variantLabel = "";
        systemShell = true;
        // 回退 shell 也用 Linux/home 作为工作目录，尽量保持目录结构一致
        File fallbackHome = AlpineRuntime.getHomeDir(appContext);
        if (!fallbackHome.exists()) {
            fallbackHome.mkdirs();
        }
        initialCwd = fallbackHome.getAbsolutePath();
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh");
            pb.environment().put("PATH", "/sbin:/system/sbin:/system/bin:/system/xbin:/vendor/bin");
            pb.environment().put("TERM", "xterm");
            pb.environment().put("HOME", fallbackHome.getAbsolutePath());
            pb.redirectErrorStream(true);
            pb.directory(fallbackHome);
            process = pb.start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), "UTF-8"));
            postReady();
            startReadLoop(new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8")));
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

    /** 生成启动尝试列表：缓存配置优先，其次默认配置，再尝试其它兼容配置（含是否登录 shell） */
    private List<Attempt> buildAttempts(AlpineRuntime.ExecSpec execSpec) {
        List<AlpineRuntime.Variant> variants = AlpineRuntime.buildVariants(execSpec);
        String cachedId = AlpineRuntime.getCachedVariantId(appContext);
        boolean cachedLogin = AlpineRuntime.getCachedLoginShell(appContext);
        AlpineRuntime.Variant preferred = variants.get(0);
        if (cachedId != null) {
            for (AlpineRuntime.Variant candidate : variants) {
                if (candidate.id.equals(cachedId)) {
                    preferred = candidate;
                    break;
                }
            }
        }
        List<Attempt> attempts = new ArrayList<>();
        attempts.add(new Attempt(preferred, cachedLogin));
        attempts.add(new Attempt(preferred, !cachedLogin));
        for (AlpineRuntime.Variant candidate : variants) {
            if (candidate.id.equals(preferred.id)) {
                continue;
            }
            attempts.add(new Attempt(candidate, true));
            attempts.add(new Attempt(candidate, false));
            if (attempts.size() >= MAX_ATTEMPTS) {
                break;
            }
        }
        if (attempts.size() > MAX_ATTEMPTS) {
            attempts = new ArrayList<>(attempts.subList(0, MAX_ATTEMPTS));
        }
        return attempts;
    }

    private static BufferedWriter utf8Writer(OutputStream outputStream) {
        try {
            return new BufferedWriter(new OutputStreamWriter(outputStream, "UTF-8"));
        } catch (java.io.UnsupportedEncodingException e) {
            return new BufferedWriter(new OutputStreamWriter(outputStream));
        }
    }

    private static BufferedReader utf8Reader(InputStream inputStream) {
        try {
            return new BufferedReader(new InputStreamReader(inputStream, "UTF-8"));
        } catch (java.io.UnsupportedEncodingException e) {
            return new BufferedReader(new InputStreamReader(inputStream));
        }
    }

    /** 启动并跑自检；失败时返回带 capture 的结果（process 已销毁） */
    private Started tryStart(AlpineRuntime.ExecSpec execSpec, Attempt attempt, long selftestTimeout) {
        Process started;
        try {
            started = startProcess(execSpec, AlpineRuntime.buildArgsWithLogin(attempt.variant, attempt.loginShell),
                    attempt.variant.environment);
        } catch (Exception e) {
            return null;
        }
        if (started == null) {
            return null;
        }
        try {
            Thread.sleep(START_ALIVE_WAIT_MS);
        } catch (InterruptedException ignored) {
        }
        if (!started.isAlive()) {
            String capture = drain(started);
            started.destroy();
            emit("[!] 启动即退出：" + attempt.describe() + "\n" + tailLines(capture, 4));
            return new Started(null, null, null, false, capture);
        }
        BufferedWriter startedWriter = utf8Writer(started.getOutputStream());
        BufferedReader startedReader = utf8Reader(started.getInputStream());
        StringBuilder capture = new StringBuilder();
        boolean cdOk = false;
        boolean lsOk = false;
        boolean markerSeen = false;
        try {
            startedWriter.write(SELFTEST_COMMAND + "\n");
            startedWriter.flush();
            long deadline = System.currentTimeMillis() + selftestTimeout;
            while (System.currentTimeMillis() < deadline) {
                if (startedReader.ready()) {
                    String line = startedReader.readLine();
                    if (line == null) {
                        break;
                    }
                    String text = stripAnsi(line);
                    if (text.contains("__DFM_ST_CD_OK__")) {
                        cdOk = true;
                    }
                    if (text.contains("__DFM_ST_LSRC__=0")) {
                        lsOk = true;
                    }
                    if (text.contains(MARKER)) {
                        markerSeen = true;
                        break;
                    }
                    capture.append(text).append('\n');
                    if (capture.length() > 4000) {
                        capture.delete(0, capture.length() - 4000);
                    }
                } else if (!started.isAlive()) {
                    break;
                } else {
                    Thread.sleep(40);
                }
            }
        } catch (Exception e) {
            capture.append("自检异常：").append(e).append('\n');
        }
        boolean ok = cdOk && lsOk && markerSeen && started.isAlive();
        if (!ok) {
            emit("[!] 自检未通过：" + attempt.describe()
                    + "（cd / " + (cdOk ? "OK" : "失败") + "，ls / " + (lsOk ? "OK" : "失败")
                    + (markerSeen ? "" : "，无响应") + "）\n");
        }
        return new Started(started, startedWriter, startedReader, ok, capture.toString());
    }

    /** 不跑自检，直接启动（用于所有配置都未通过自检时的兜底） */
    private Started startPlain(AlpineRuntime.ExecSpec execSpec, Attempt attempt) {
        Process started;
        try {
            started = startProcess(execSpec, AlpineRuntime.buildArgsWithLogin(attempt.variant, attempt.loginShell),
                    attempt.variant.environment);
        } catch (Exception e) {
            return null;
        }
        if (started == null) {
            return null;
        }
        try {
            Thread.sleep(START_ALIVE_WAIT_MS);
        } catch (InterruptedException ignored) {
        }
        if (!started.isAlive()) {
            emit("[!] 兜底启动也失败：" + tailLines(drain(started), 4) + "\n");
            started.destroy();
            return null;
        }
        BufferedWriter startedWriter = utf8Writer(started.getOutputStream());
        BufferedReader startedReader = utf8Reader(started.getInputStream());
        return new Started(started, startedWriter, startedReader, false, "");
    }

    private void adopt(Started started, Attempt attempt) {
        adopt(started, attempt, false);
    }

    private void adopt(Started started, Attempt attempt, boolean degraded) {
        process = started.process;
        writer = started.writer;
        variant = attempt.variant;
        variantLabel = attempt.variant.label + (attempt.loginShell ? "" : " · 非登录 shell");
        AlpineRuntime.setCachedVariantId(appContext, attempt.variant.id);
        AlpineRuntime.setCachedLoginShell(appContext, attempt.loginShell);
        if (!degraded) {
            AlpineRuntime.setAlpineAutoDisabled(appContext, false);
        }
        if (degraded) {
            variantLabel += " · 未通过自检";
            emit("[*] 已启动（未通过自检）：" + variantLabel + "\n");
        } else {
            emit("[*] 终端自检通过：" + variantLabel + "\n");
        }
        postReady();
        startReadLoop(started.reader);
    }

    // ==================== 逐条命令模式 ====================
    // 部分兼容层（例如鸿蒙卓易通）上，长驻的 proot 交互式 shell 启动后不久就会失效
    // （绝对路径/外部命令全部 ENOENT 或 ENOSYS），但“每次单独起一个 proot 跑 sh -c”
    // 是可靠的。这里把终端做成“命令执行器”：每条命令一个 proot 进程，
    // cd / export 在本地维护状态，其余交给 /bin/sh -c 执行。

    /** 验证逐条命令模式可用（cd /、ls / 都成功）；可用则切换到该模式并进入就绪状态 */
    private boolean adoptCommandMode(AlpineRuntime.ExecSpec execSpec) {
        List<AlpineRuntime.Variant> variants = AlpineRuntime.buildVariants(execSpec);
        String cachedId = AlpineRuntime.getCachedVariantId(appContext);
        AlpineRuntime.Variant chosen = variants.get(0);
        if (cachedId != null) {
            for (AlpineRuntime.Variant candidate : variants) {
                if (candidate.id.equals(cachedId)) {
                    chosen = candidate;
                    break;
                }
            }
        }
        String script = buildCommandModeScript("ls /");
        StringBuilder output = new StringBuilder();
        int markerExit = Integer.MIN_VALUE;
        Process test = null;
        try {
            String[] args = AlpineRuntime.buildCommandArgs(execSpec, chosen, script, null, "/home");
            String[] command = new String[1 + args.length];
            command[0] = execSpec.prootPath;
            System.arraycopy(args, 0, command, 1, args.length);
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.environment().putAll(chosen.environment);
            pb.redirectErrorStream(true);
            pb.directory(appContext.getFilesDir());
            test = pb.start();
            BufferedReader reader = utf8Reader(test.getInputStream());
            StringBuilder line = new StringBuilder();
            long deadline = System.currentTimeMillis() + 12_000;
            while (System.currentTimeMillis() < deadline) {
                if (reader.ready()) {
                    int ch = reader.read();
                    if (ch < 0) {
                        break;
                    }
                    if (ch == '\n') {
                        String text = stripAnsi(line.toString());
                        line.setLength(0);
                        if (text.contains(MARKER)) {
                            markerExit = parseMarkerExit(text);
                            break;
                        }
                        output.append(text).append('\n');
                    } else if (ch != '\r') {
                        line.append((char) ch);
                    }
                } else if (!test.isAlive()) {
                    break;
                } else {
                    Thread.sleep(30);
                }
            }
        } catch (Exception e) {
            emit("[!] 逐条命令模式验证异常：" + e + "\n");
        } finally {
            if (test != null) {
                test.destroy();
            }
        }
        if (!(markerExit == 0 && output.toString().contains("bin"))) {
            emit("[!] 逐条命令模式验证未通过（Alpine 命令执行异常）\n");
            return false;
        }
        variant = chosen;
        commandMode = true;
        commandModeCwd = "/home";
        variantLabel = "逐条命令模式 · " + chosen.label;
        shellLabel = execSpec.shellName;
        initialCwd = "/home";
        AlpineRuntime.setCachedVariantId(appContext, chosen.id);
        AlpineRuntime.setAlpineAutoDisabled(appContext, false);
        emit("[*] 终端就绪（逐条命令模式）：cd / export 在这边维护，"
                + "其余命令逐条交给 Alpine 执行；vim/top 等交互程序不可用。\n");
        postReady();
        return true;
    }

    /** 判断交互式 shell 启动后是否还能正常工作（部分兼容层上会“启动成功但随即失效”） */
    private boolean verifyInteractiveStillWorks(Started started) {
        if (started.process == null || started.writer == null || started.reader == null) {
            return false;
        }
        // 连续两次用“用户真实输入的命令”（ls /）验证，检查绝对路径/外部命令是否正常
        for (int i = 0; i < 2; i++) {
            try {
                Thread.sleep(i == 0 ? 1000 : 1500);
            } catch (InterruptedException ignored) {
                return false;
            }
            if (!started.process.isAlive()) {
                return false;
            }
            if (!runInteractiveCheck(started)) {
                return false;
            }
        }
        return true;
    }

    private boolean runInteractiveCheck(Started started) {
        String script = "ls / >/tmp/.dfm_v 2>&1; echo \"__DFM_V_LS__=$?\"; "
                + "printf \"%s%s%s%s\\n\" \"" + MARKER + "\" \"$?\" \"" + PWD_MARK + "\" \"$PWD\"";
        boolean lsOk = false;
        try {
            started.writer.write(script + "\n");
            started.writer.flush();
            long deadline = System.currentTimeMillis() + 5_000;
            while (System.currentTimeMillis() < deadline) {
                if (started.reader.ready()) {
                    String line = started.reader.readLine();
                    if (line == null) {
                        return false;
                    }
                    String text = stripAnsi(line);
                    if (text.contains("__DFM_V_LS__=0")) {
                        lsOk = true;
                    }
                    if (text.contains(MARKER)) {
                        break;
                    }
                } else if (!started.process.isAlive()) {
                    return false;
                } else {
                    Thread.sleep(40);
                }
            }
        } catch (Exception e) {
            return false;
        }
        return lsOk;
    }

    private void execCommandMode(final String command) {
        final String trimmed = command.trim();
        if (trimmed.isEmpty()) {
            finishCommand(0, commandModeCwd);
            return;
        }
        if ("pwd".equals(trimmed)) {
            emit(commandModeCwd + "\n");
            finishCommand(0, commandModeCwd);
            return;
        }
        if ("cd".equals(trimmed) || trimmed.startsWith("cd ")) {
            handleCd(trimmed.length() > 2 ? trimmed.substring(2).trim() : "");
            return;
        }
        if (trimmed.startsWith("export ")) {
            handleExport(trimmed.substring("export ".length()).trim());
            return;
        }
        if (trimmed.startsWith("unset ")) {
            handleUnset(trimmed.substring("unset ".length()).trim());
            return;
        }
        if (trimmed.matches("[A-Za-z_][A-Za-z0-9_]*=.*")) {
            // 兼容 VAR=value 形式（不打印，直接写入后续命令的环境）
            handleExport(trimmed);
            return;
        }
        if (commandRunning) {
            emit("[!] 上一条命令还在执行，请等它结束（或点「重启」强制结束）。\n");
            finishCommand(-1, commandModeCwd);
            return;
        }
        String mode = AlpineStorage.getMode(appContext);
        String ext = AlpineExec.externalRoot().getAbsolutePath();
        String home = AlpineRuntime.getHomeDir(appContext).getAbsolutePath();
        AlpinePathRouter.Plan plan = AlpinePathRouter.plan(command, commandModeCwd, mode, ext, home);
        emitRouteNote(plan);
        if (plan.useSystemShell) {
            // 挂载关闭 / 路径 Alpine 映射不了：本次命令单独起一个系统 Shell，不污染 Alpine
            runCommandScript(buildSystemCommandModeScript(plan.command),
                        resolveSystemDir(plan.cwd).getAbsolutePath(), 300_000, true);
        } else {
            runCommandScript(buildCommandModeScript(plan.command), plan.cwd, 300_000, false);
        }
    }

    /**
     * 逐条命令模式下真正执行的脚本：
     * 用户命令交给子 shell（fork+exec 出来的子进程路径翻译正常），
     * 外面用 shell 内置 printf 汇报退出码和当前目录。
     */
    static String buildCommandModeScript(String command) {
        return "/bin/sh -c " + shellSingleQuote(command) + "; __dfm_ec=$?; "
                + "printf \"\\n" + MARKER + "%s" + PWD_MARK + "%s\\n\" \"$__dfm_ec\" \"$PWD\"";
    }

    /** 系统 Shell 回退版本：Android 上 /bin/sh 不一定存在，用 PATH 里的 sh */
    static String buildSystemCommandModeScript(String command) {
        return "sh -c " + shellSingleQuote(command) + "; __dfm_ec=$?; "
                + "printf \"\\n" + MARKER + "%s" + PWD_MARK + "%s\\n\" \"$__dfm_ec\" \"$PWD\"";
    }

    static int parseMarkerExit(String text) {
        int markerIndex = text.indexOf(MARKER);
        if (markerIndex < 0) {
            return Integer.MIN_VALUE;
        }
        String rest = text.substring(markerIndex + MARKER.length());
        int pwdIndex = rest.indexOf(PWD_MARK);
        String exitString = pwdIndex >= 0 ? rest.substring(0, pwdIndex) : rest;
        try {
            return Integer.parseInt(exitString.trim());
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    private void runCommandScript(final String script, final String workingDir, final long timeoutMs,
                                  final boolean useSystemShell) {
        final int generation = ++commandGeneration;
        commandRunning = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                Process p = null;
                try {
                    ProcessBuilder pb;
                    if (useSystemShell) {
                        pb = new ProcessBuilder("/system/bin/sh", "-c", script);
                        pb.environment().put("PATH",
                                "/sbin:/system/sbin:/system/bin:/system/xbin:/vendor/bin");
                        pb.environment().put("HOME", workingDir);
                        pb.environment().put("TERM", "xterm");
                        File dir = new File(workingDir);
                        pb.directory(dir.isDirectory() ? dir : appContext.getFilesDir());
                    } else {
                        String[] args = AlpineRuntime.buildCommandArgs(spec, variant, script, commandEnv, workingDir);
                        String[] command = new String[1 + args.length];
                        command[0] = spec.prootPath;
                        System.arraycopy(args, 0, command, 1, args.length);
                        pb = new ProcessBuilder(command);
                        pb.environment().putAll(variant.environment);
                        pb.directory(appContext.getFilesDir());
                    }
                    pb.redirectErrorStream(true);
                    p = pb.start();
                    commandProcess = p;
                    final Process running = p;
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Thread.sleep(timeoutMs);
                            } catch (InterruptedException ignored) {
                                return;
                            }
                            if (commandGeneration == generation && running.isAlive()) {
                                emit("[!] 命令执行超过 " + (timeoutMs / 1000) + " 秒，已强制结束。\n");
                                running.destroy();
                            }
                        }
                    }, "terminal-command-timeout").start();

                    BufferedReader reader = utf8Reader(p.getInputStream());
                    StringBuilder line = new StringBuilder();
                    boolean finished = false;
                    int ch;
                    while ((ch = reader.read()) != -1) {
                        if (ch == '\n') {
                            String text = stripAnsi(line.toString());
                            line.setLength(0);
                            if (text.contains(MARKER)) {
                                finished = true;
                                applyCommandMarker(text);
                                break;
                            }
                            emit(text + "\n");
                        } else if (ch != '\r') {
                            line.append((char) ch);
                        }
                    }
                    if (!finished) {
                        emit("[!] 命令没有返回结束标记（可能被系统结束或超时）\n");
                        finishCommand(-1, commandModeCwd);
                    }
                } catch (IOException e) {
                    emit("[!] 命令执行失败：" + e.getMessage() + "\n");
                    finishCommand(-1, commandModeCwd);
                } finally {
                    commandProcess = null;
                    commandRunning = false;
                    if (p != null) {
                        p.destroy();
                    }
                }
            }
        }, "terminal-command").start();
    }

    private void applyCommandMarker(String text) {
        int markerIndex = text.indexOf(MARKER);
        String rest = text.substring(markerIndex + MARKER.length());
        int pwdIndex = rest.indexOf(PWD_MARK);
        String exitString = pwdIndex >= 0 ? rest.substring(0, pwdIndex) : rest;
        String cwd = pwdIndex >= 0 ? rest.substring(pwdIndex + PWD_MARK.length()).trim() : "";
        int exitCode;
        try {
            exitCode = Integer.parseInt(exitString.trim());
        } catch (Exception e) {
            exitCode = -1;
        }
        if (interactiveSystemFallback) {
            interactiveSystemFallback = false;
            cwd = commandModeCwd;
        } else if (!cwd.isEmpty() && cwd.startsWith("/")) {
            commandModeCwd = cwd;
        } else {
            cwd = commandModeCwd;
        }
        finishCommand(exitCode, cwd);
    }

    private void finishCommand(final int exitCode, final String cwd) {
        commandRunning = false;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!stopped && listener != null) {
                    listener.onCommandFinished(exitCode, cwd);
                }
            }
        });
    }

    private void handleCd(final String target) {
        String mode = AlpineStorage.getMode(appContext);
        String ext = AlpineExec.externalRoot().getAbsolutePath();
        String homeRoot = AlpineRuntime.getHomeDir(appContext).getAbsolutePath();
        String rawPath = resolveGuestPath(commandModeCwd, target);
        final String newPath;
        File host;
        if (AlpineStorage.MODE_OFF.equals(mode)) {
            // 未挂载：cd 到手机存储时逻辑目录用真实路径，下一条命令会自动走系统 Shell
            newPath = AlpinePathRouter.toSystemPath(rawPath, ext, homeRoot);
            host = new File(newPath);
        } else {
            String alpinePath = AlpinePathRouter.toAlpinePath(rawPath);
            if (alpinePath != null) {
                newPath = alpinePath;
                host = guestToHost(alpinePath);
            } else {
                newPath = rawPath;
                host = guestToHost(rawPath);
            }
        }
        if (host != null && host.isDirectory()) {
            if (!newPath.equals(rawPath)) {
                emitStorageNoticeOnce("已进入 Alpine 路径：" + newPath + "（对应手机存储）");
            }
            commandModeCwd = newPath;
            finishCommand(0, newPath);
            return;
        }
        if (AlpineStorage.MODE_OFF.equals(mode)) {
            emit("cd: " + (target == null || target.isEmpty() ? "/home" : target)
                    + ": No such file or directory\n");
            finishCommand(1, commandModeCwd);
            return;
        }
        // 本地映射判断失败时，用真实的 proot 目录切换验证一次（避免路径映射误判）
        if (commandRunning) {
            emit("[!] 上一条命令还在执行，请稍候。\n");
            finishCommand(-1, commandModeCwd);
            return;
        }
        commandRunning = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                Process p = null;
                try {
                    String[] args = AlpineRuntime.buildCommandArgs(spec, variant,
                            "cd '" + newPath + "' && pwd", null, commandModeCwd);
                    String[] command = new String[1 + args.length];
                    command[0] = spec.prootPath;
                    System.arraycopy(args, 0, command, 1, args.length);
                    ProcessBuilder pb = new ProcessBuilder(command);
                    pb.environment().putAll(variant.environment);
                    pb.redirectErrorStream(true);
                    pb.directory(appContext.getFilesDir());
                    p = pb.start();
                    commandProcess = p;
                    BufferedReader reader = utf8Reader(p.getInputStream());
                    StringBuilder sb = new StringBuilder();
                    long deadline = System.currentTimeMillis() + 8_000;
                    while (System.currentTimeMillis() < deadline) {
                        if (reader.ready()) {
                            String line = reader.readLine();
                            if (line == null) {
                                break;
                            }
                            sb.append(line).append('\n');
                        } else if (!p.isAlive()) {
                            break;
                        } else {
                            Thread.sleep(30);
                        }
                    }
                    String out = sb.toString().trim();
                    ok = !out.isEmpty() && out.endsWith(newPath);
                } catch (Exception ignored) {
                } finally {
                    commandProcess = null;
                    commandRunning = false;
                    if (p != null) {
                        p.destroy();
                    }
                }
                if (ok) {
                    commandModeCwd = newPath;
                    finishCommand(0, newPath);
                } else {
                    emit("cd: " + (target.isEmpty() ? "/home" : target) + ": No such file or directory\n");
                    finishCommand(1, commandModeCwd);
                }
            }
        }, "terminal-cd").start();
    }

    private void handleExport(String assignmentText) {
        for (String part : assignmentText.split("\\s+")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (value.length() > 1) {
                char first = value.charAt(0);
                char last = value.charAt(value.length() - 1);
                if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                    value = value.substring(1, value.length() - 1);
                }
            }
            commandEnv.put(name, value);
        }
        finishCommand(0, commandModeCwd);
    }

    private void handleUnset(String names) {
        for (String name : names.split("\\s+")) {
            commandEnv.remove(name);
        }
        finishCommand(0, commandModeCwd);
    }

    static String shellSingleQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    /** guest 路径规范化（处理 ~、..、.、多余斜杠） */
    static String resolveGuestPath(String cwd, String target) {
        String path = target;
        if (path.isEmpty() || "~".equals(path)) {
            path = "/home";
        } else if (path.startsWith("~/")) {
            path = "/home/" + path.substring(2);
        }
        if (!path.startsWith("/")) {
            path = cwd + "/" + path;
        }
        List<String> parts = new ArrayList<>();
        for (String part : path.split("/")) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!parts.isEmpty()) {
                    parts.remove(parts.size() - 1);
                }
            } else {
                parts.add(part);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            sb.append('/').append(part);
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    /** guest 路径映射到本机的真实路径（用于 cd 判断目录是否存在） */
    private File guestToHost(String guestPath) {
        try {
            if ("/home".equals(guestPath)) {
                return AlpineRuntime.getHomeDir(appContext);
            }
            if (guestPath.startsWith("/home/")) {
                return new File(AlpineRuntime.getHomeDir(appContext), guestPath.substring(6));
            }
            if ("/dev".equals(guestPath) || guestPath.startsWith("/dev/")
                    || "/proc".equals(guestPath) || guestPath.startsWith("/proc/")
                    || "/sys".equals(guestPath) || guestPath.startsWith("/sys/")) {
                return new File(guestPath);
            }
            if ("/mnt/sdcard".equals(guestPath) || guestPath.startsWith("/mnt/sdcard/")
                    || "/sdcard".equals(guestPath) || guestPath.startsWith("/sdcard/")
                    || guestPath.startsWith("/storage/")) {
                String mapped = AlpinePathRouter.toSystemPath(guestPath,
                        AlpineExec.externalRoot().getAbsolutePath(),
                        AlpineRuntime.getHomeDir(appContext).getAbsolutePath());
                return new File(mapped);
            }
            File root = AlpineRuntime.getRootfsDir(appContext);
            String relative = guestPath.startsWith("/") ? guestPath.substring(1) : guestPath;
            return relative.isEmpty() ? root : new File(root, relative);
        } catch (Exception e) {
            return null;
        }
    }

    private Process startProcess(AlpineRuntime.ExecSpec execSpec, String[] prootArgs, Map<String, String> env) {
        try {
            String[] command = new String[1 + prootArgs.length];
            command[0] = execSpec.prootPath;
            System.arraycopy(prootArgs, 0, command, 1, prootArgs.length);
            ProcessBuilder pb = new ProcessBuilder(command);
            if (env != null) {
                for (Map.Entry<String, String> entry : env.entrySet()) {
                    pb.environment().put(entry.getKey(), entry.getValue());
                }
            }
            pb.redirectErrorStream(true);
            pb.directory(appContext.getFilesDir());
            return pb.start();
        } catch (IOException e) {
            return null;
        }
    }

    /** 重新完整探测并自动选择配置（「诊断」按钮） */
    public void runDiagnostics(final DiagnosticListener listener) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                TerminalDiagnostics.Reporter reporter = new TerminalDiagnostics.Reporter() {
                    @Override
                    public void line(String text) {
                        final String value = text;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!stopped && listener != null) {
                                    listener.onLine(value);
                                }
                            }
                        });
                    }
                };
                boolean usable = false;
                try {
                    AlpineRuntime.ExecSpec diagSpec = spec;
                    if (diagSpec == null) {
                        reporter.line("[*] 当前不是 Alpine 会话，正在临时加载 Alpine 环境用于诊断…\n");
                        diagSpec = AlpineRuntime.prepareForDiagnostics(appContext,
                                new AlpineRuntime.Progress() {
                                    @Override
                                    public void onProgress(String message) {
                                        reporter.line("[*] " + message + "\n");
                                    }
                                });
                    }
                    usable = TerminalDiagnostics.runFullDiagnostics(appContext, diagSpec, reporter, 12_000);
                } catch (Exception e) {
                    reporter.line("[!] 诊断失败：" + e + "\n");
                }
                final boolean result = usable;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!stopped && listener != null) {
                            listener.onFinished(result);
                        }
                    }
                });
            }
        }, "terminal-diagnostics").start();
    }

    public String getVariantLabel() {
        return variantLabel;
    }

    public boolean isCommandMode() {
        return commandMode;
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

    private static String tailLines(String text, int maxLines) {
        if (text == null || text.trim().isEmpty()) {
            return "";
        }
        String[] lines = text.trim().split("\n");
        StringBuilder sb = new StringBuilder();
        int start = Math.max(0, lines.length - maxLines);
        for (int i = start; i < lines.length; i++) {
            sb.append("    ").append(lines[i].trim()).append('\n');
        }
        return sb.toString();
    }

    private void postReady() {
        final String label = shellLabel;
        final String abiName = abi;
        final String cwd = initialCwd;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!stopped && listener != null) {
                    listener.onReady(label, abiName, cwd);
                }
            }
        });
    }

    private void startReadLoop(final BufferedReader reader) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                readLoop(reader);
            }
        }, "terminal-reader").start();
    }

    private void readLoop(BufferedReader reader) {
        try {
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
        final String reportedCwd = pwdIndex >= 0 ? rest.substring(pwdIndex + PWD_MARK.length()) : "";
        final int exitCode;
        try {
            exitCode = Integer.parseInt(exitString.trim());
        } catch (Exception e) {
            return;
        }
        final String cwd;
        if (interactiveSystemFallback) {
            interactiveSystemFallback = false;
            cwd = commandModeCwd;
        } else {
            cwd = reportedCwd;
            if (cwd != null && cwd.startsWith("/")) {
                commandModeCwd = cwd;
            }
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

    /**
     * 路由提示：系统 Shell 直接访问手机存储，不需要 Alpine 的 /mnt/sdcard 映射，
     * 因此不回显「已把存储路径映射到 Alpine…」；Alpine 会话里同一条提示只提醒一次。
     */
    private void emitRouteNote(AlpinePathRouter.Plan plan) {
        if (plan == null || plan.note == null || plan.note.isEmpty()) {
            return;
        }
        if (plan.note.startsWith("已把存储路径映射到 Alpine")) {
            if (systemShell) {
                return;
            }
            emitStorageNoticeOnce(plan.note);
            return;
        }
        emit("[*] " + plan.note + "\n");
    }

    private void emitStorageNoticeOnce(String note) {
        if (systemShell || storageNoticeShown || note == null || note.isEmpty()) {
            return;
        }
        storageNoticeShown = true;
        emit("[*] " + note + "\n");
    }

    public void exec(final String command) {
        if (commandMode) {
            execCommandMode(command);
            return;
        }
        if (writer == null) {
            return;
        }
        if (commandRunning) {
            emit("[!] 上一条命令还在执行，请等它结束（或点「重启」强制结束）。\n");
            finishCommand(-1, commandModeCwd);
            return;
        }
        // 手机存储路由：可映射时改写路径后在常驻 Alpine 里执行；需要时用一次性系统 Shell 回退
        AlpinePathRouter.Plan plan = AlpinePathRouter.plan(command, commandModeCwd,
                AlpineStorage.getMode(appContext),
                AlpineExec.externalRoot().getAbsolutePath(),
                AlpineRuntime.getHomeDir(appContext).getAbsolutePath());
        emitRouteNote(plan);
        if (plan.useSystemShell) {
            interactiveNeedsSync = true;
            interactiveSystemFallback = true;
            runCommandScript(buildSystemCommandModeScript(plan.command),
                    resolveSystemDir(plan.cwd).getAbsolutePath(), 300_000, true);
            return;
        }
        // 粘贴进来的多行内容合并成一行（我们的命令通道一次只处理一行）
        String singleLine = plan.command.replace("\r", "").replace("\n", " ; ");
        if (interactiveNeedsSync) {
            // 之前走系统 Shell 时常驻 Alpine shell 没跟着 cd；先同步逻辑目录，再执行用户命令
            singleLine = "cd " + shellSingleQuote(plan.cwd) + " && { " + singleLine + " ; }";
        }
        try {
            writer.write(singleLine + "\n");
            writer.write("printf \"%s%s%s%s\\n\" \"" + MARKER + "\" \"$?\" \"" + PWD_MARK + "\" \"$PWD\"\n");
            writer.flush();
            if (interactiveNeedsSync) {
                interactiveNeedsSync = false;
            }
        } catch (IOException e) {
            emit("[!] 写入命令失败：" + e.getMessage() + "\n");
        }
    }

    /** 系统 Shell 回退时的真实工作目录（把 /home、/mnt/sdcard、/sdcard 等映射到手机路径） */
    private File resolveSystemDir(String requested) {
        File home = AlpineRuntime.getHomeDir(appContext);
        if (!home.exists()) {
            home.mkdirs();
        }
        if (requested == null || requested.trim().isEmpty()) {
            return home;
        }
        File ext = AlpineExec.externalRoot();
        String path = AlpinePathRouter.toSystemPath(requested.trim(), ext.getAbsolutePath(), home.getAbsolutePath());
        File direct = new File(path);
        if (direct.isDirectory()) {
            return direct;
        }
        if (ext.isDirectory() && (path.equals(AlpinePathRouter.HOST_ROOT)
                || path.startsWith(AlpinePathRouter.HOST_ROOT + "/"))) {
            return ext;
        }
        return home;
    }

    public void stop() {
        stopped = true;
        commandGeneration++;
        try {
            if (writer != null) {
                writer.close();
            }
        } catch (IOException ignored) {
        }
        if (commandProcess != null) {
            try {
                commandProcess.destroy();
            } catch (Exception ignored) {
            }
        }
        if (process != null) {
            process.destroy();
        }
    }
}
