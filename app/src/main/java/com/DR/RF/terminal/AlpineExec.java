package com.DR.RF.terminal;

import android.content.Context;
import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 无界面的命令执行器，供 Whale（AI 助手）调用内置 Alpine Linux 虚拟机。
 *
 * 与终端页的区别：
 *  - 不创建 Activity、不维护交互式 shell，每条命令单独起一个 proot 进程（逐条命令模式，
 *    在鸿蒙卓易通等兼容层上最稳）；
 *  - 用随机 marker 精确拿到退出码与执行后的工作目录；
 *  - Alpine 不可用时自动回退到系统 Shell，并把实际使用的后端告诉调用方。
 *
 * 线程模型：{@link #prepare()}、{@link #run(String, String, long)} 都会阻塞，
 * 必须在后台线程调用。
 */
public final class AlpineExec {

    public interface Progress {
        void onProgress(String message);
    }

    /** 一次命令执行的结果 */
    public static final class Result {
        /** 是否看到了结束 marker（命令正常收尾；false 表示超时/进程被杀/脚本提前退出） */
        public final boolean completed;
        /** 是否因为超时被强制结束 */
        public final boolean timedOut;
        public final int exitCode;
        /** 合并后的 stdout + stderr（已去除 ANSI 转义） */
        public final String output;
        /** 命令执行后的工作目录（Alpine 里是 guest 路径，系统 Shell 里是手机真实路径） */
        public final String cwd;
        /** 实际使用的后端，例如 "Alpine Linux 3.20.3 (x86_64 · proot)" 或 "系统 Shell" */
        public final String backend;
        public final long durationMs;

        Result(boolean completed, boolean timedOut, int exitCode, String output,
               String cwd, String backend, long durationMs) {
            this.completed = completed;
            this.timedOut = timedOut;
            this.exitCode = exitCode;
            this.output = output;
            this.cwd = cwd;
            this.backend = backend;
            this.durationMs = durationMs;
        }

        public boolean ok() {
            return completed && !timedOut && exitCode == 0;
        }
    }

    /** marker 里报告工作目录的分隔符 */
    static final String PWD_MARK = "__WHALE_PWD__";

    private static final int MAX_OUTPUT_CHARS = 200_000;

    private static final Pattern ANSI_PATTERN =
            Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");

    private final Context context;
    private final Progress progress;

    private boolean prepared;
    private boolean alpineUsable;
    private AlpineRuntime.ExecSpec spec;
    private AlpineRuntime.Variant variant;
    private String backendLabel = "系统 Shell";
    private String cwd = "/home";
    /** 用户明确选择「仅系统 Shell」（鸿蒙卓易通等 proot 不可用的环境） */
    private final boolean forceSystemShell;

    public AlpineExec(Context context, Progress progress) {
        this(context, progress, false);
    }

    public AlpineExec(Context context, Progress progress, boolean forceSystemShell) {
        this.context = context.getApplicationContext();
        this.progress = progress;
        this.forceSystemShell = forceSystemShell;
    }

    public synchronized boolean isPrepared() {
        return prepared;
    }

    public synchronized boolean isAlpine() {
        return prepared && alpineUsable;
    }

    public synchronized String getBackendLabel() {
        return backendLabel;
    }

    public synchronized String getCwd() {
        return cwd;
    }

    /**
     * 准备运行环境：解压/复用 Alpine rootfs，并挑一个真正能执行外部命令的 proot 配置。
     * 若 Alpine 不可用，则标记为系统 Shell 后端（仍然可以执行命令）。
     */
    public synchronized void prepare() {
        if (prepared) {
            return;
        }
        if (forceSystemShell) {
            // 用户选择「仅系统 Shell」：跳过 Alpine，直接使用 /system/bin/sh
            alpineUsable = false;
            spec = null;
            variant = null;
            backendLabel = "系统 Shell（/system/bin/sh）";
            File homeDir = AlpineRuntime.getHomeDir(context);
            if (!homeDir.exists()) {
                homeDir.mkdirs();
            }
            cwd = homeDir.getAbsolutePath();
            emitProgress("已选择「仅系统 Shell」，AI 命令将在 /system/bin/sh 中执行");
            prepared = true;
            return;
        }
        boolean ready = false;
        try {
            AlpineRuntime.ExecSpec preparedSpec = AlpineRuntime.prepare(context,
                    new AlpineRuntime.Progress() {
                        @Override
                        public void onProgress(String message) {
                            emitProgress(message);
                        }
                    });
            if (preparedSpec != null) {
                List<AlpineRuntime.Variant> variants = orderVariants(preparedSpec);
                // 最多探测 2 个配置：鸿蒙卓易通等兼容层上反正都跑不起来，
                // 不再逐个等 10 秒，尽快回退系统 Shell。
                int attempts = 0;
                for (AlpineRuntime.Variant candidate : variants) {
                    if (attempts++ >= 2) {
                        break;
                    }
                    String marker = newMarker();
                    Result probe = runWithVariant(preparedSpec, candidate,
                            buildCommandScript("ls /", marker), "/home", 8_000,
                            marker, preparedSpec.shellName + " · proot");
                    if (probe.completed && probe.exitCode == 0 && probe.output.contains("bin")) {
                        spec = preparedSpec;
                        variant = candidate;
                        alpineUsable = true;
                        backendLabel = preparedSpec.shellName + " · proot";
                        cwd = "/home";
                        AlpineRuntime.setCachedVariantId(context, candidate.id);
                        AlpineRuntime.setAlpineAutoDisabled(context, false);
                        ready = true;
                        emitProgress("Alpine 虚拟机已就绪：" + backendLabel);
                        break;
                    }
                    emitProgress("proot 配置「" + candidate.label + "」自检未通过，继续尝试…");
                }
            }
        } catch (Exception e) {
            emitProgress("Alpine 准备异常：" + e);
        }
        if (!ready) {
            alpineUsable = false;
            spec = null;
            variant = null;
            backendLabel = "系统 Shell（Alpine 不可用）";
            File home = AlpineRuntime.getHomeDir(context);
            if (!home.exists()) {
                home.mkdirs();
            }
            cwd = home.getAbsolutePath();
            emitProgress("Alpine 不可用，AI 将使用系统 Shell 执行命令");
        }
        prepared = true;
    }

    /** 缓存里记录的可用配置优先，其余按默认顺序 */
    private List<AlpineRuntime.Variant> orderVariants(AlpineRuntime.ExecSpec execSpec) {
        List<AlpineRuntime.Variant> variants = AlpineRuntime.buildVariants(execSpec);
        String cachedId = AlpineRuntime.getCachedVariantId(context);
        if (cachedId != null) {
            for (int i = 0; i < variants.size(); i++) {
                if (cachedId.equals(variants.get(i).id)) {
                    AlpineRuntime.Variant chosen = variants.remove(i);
                    variants.add(0, chosen);
                    break;
                }
            }
        }
        return variants;
    }

    /**
     * 执行一条命令（阻塞）。
     *
     * @param command   要执行的 shell 命令
     * @param workDir   工作目录；null/空表示沿用上次目录（首次为 /home）
     * @param timeoutMs 超时时间（毫秒）
     */
    public Result run(String command, String workDir, long timeoutMs) {
        prepare();
        String target = (workDir == null || workDir.trim().isEmpty()) ? cwd : workDir.trim();
        if (timeoutMs <= 0) {
            timeoutMs = 120_000;
        }
        String marker = newMarker();
        long start = System.currentTimeMillis();
        Result result;
        String externalRoot = externalRoot().getAbsolutePath();
        String homeRoot = AlpineRuntime.getHomeDir(context).getAbsolutePath();
        String routeNote = "";
        if (alpineUsable) {
            // 手机存储路由：可映射时在 Alpine 内走 /mnt/sdcard；否则（或挂载关闭时）回退系统 Shell
            AlpinePathRouter.Plan plan = AlpinePathRouter.plan(
                    command, target, AlpineStorage.getMode(context), externalRoot, homeRoot);
            routeNote = plan.note;
            if (plan.useSystemShell) {
                String backend = backendLabel + " → 系统 Shell（存储回退）";
                result = runSystemShell(buildSystemScript(plan.command, marker),
                        resolveSystemCwd(plan.cwd), timeoutMs, marker, backend);
            } else {
                String backend = backendLabel;
                result = runWithVariant(spec, variant, buildCommandScript(plan.command, marker), plan.cwd,
                        timeoutMs, marker, backend);
            }
        } else {
            // 没有 Alpine 时始终是系统 Shell：把 /mnt/sdcard、/sdcard、/home 等统一改写成真实路径
            String systemCommand = AlpinePathRouter.rewriteForSystem(command, externalRoot, homeRoot);
            File dir = resolveSystemCwd(target);
            String backend = backendLabel;
            result = runSystemShell(buildSystemScript(systemCommand, marker), dir, timeoutMs, marker, backend);
        }
        if (result.completed && result.cwd != null && !result.cwd.isEmpty()) {
            synchronized (this) {
                cwd = result.cwd;
            }
        }
        // 用最终耗时重建结果，避免把读循环里的时间算漏
        String output = result.output == null ? "" : result.output;
        if (routeNote != null && !routeNote.isEmpty()) {
            output = "[路由] " + routeNote + "\n" + output;
        }
        return new Result(result.completed, result.timedOut, result.exitCode, output,
                result.cwd, result.backend, System.currentTimeMillis() - start);
    }

    private void emitProgress(String message) {
        if (progress != null) {
            progress.onProgress(message);
        }
    }

    // ==================== 进程执行 ====================

    private Result runWithVariant(AlpineRuntime.ExecSpec execSpec, AlpineRuntime.Variant chosen,
                                  String script, String workDir, long timeoutMs,
                                  String marker, String backend) {
        Process process = null;
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = null;
        try {
            String[] args = AlpineRuntime.buildCommandArgs(execSpec, chosen, script, null, workDir);
            String[] command = new String[1 + args.length];
            command[0] = execSpec.prootPath;
            System.arraycopy(args, 0, command, 1, args.length);

            ProcessBuilder pb = new ProcessBuilder(command);
            Map<String, String> env = pb.environment();
            env.putAll(chosen.environment);
            pb.redirectErrorStream(true);
            pb.directory(context.getFilesDir());
            process = pb.start();

            watchdog = startWatchdog(process, timeoutMs, timedOut);
            return readResult(process, marker, timedOut, backend);
        } catch (Exception e) {
            return new Result(false, timedOut.get(), -1,
                    "启动命令失败：" + e, workDir, backend, 0);
        } finally {
            stopWatchdog(watchdog, process);
        }
    }

    private Result runSystemShell(String script, File workDir, long timeoutMs,
                                  String marker, String backend) {
        Process process = null;
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", script);
            Map<String, String> env = pb.environment();
            env.put("PATH", "/sbin:/system/sbin:/system/bin:/system/xbin:/vendor/bin");
            env.put("HOME", workDir.getAbsolutePath());
            env.put("TERM", "xterm");
            pb.redirectErrorStream(true);
            pb.directory(workDir);
            process = pb.start();

            watchdog = startWatchdog(process, timeoutMs, timedOut);
            return readResult(process, marker, timedOut, backend);
        } catch (Exception e) {
            return new Result(false, timedOut.get(), -1,
                    "启动系统 Shell 失败：" + e, workDir.getAbsolutePath(), backend, 0);
        } finally {
            stopWatchdog(watchdog, process);
        }
    }

    private Thread startWatchdog(final Process process, final long timeoutMs,
                                 final AtomicBoolean timedOut) {
        Thread watchdog = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(timeoutMs);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (process.isAlive()) {
                    timedOut.set(true);
                    try {
                        process.destroy();
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "whale-exec-timeout");
        watchdog.setDaemon(true);
        watchdog.start();
        return watchdog;
    }

    private void stopWatchdog(Thread watchdog, Process process) {
        if (watchdog != null) {
            watchdog.interrupt();
        }
        if (process != null) {
            try {
                process.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    private Result readResult(Process process, String marker, AtomicBoolean timedOut,
                              String backend) {
        StringBuilder output = new StringBuilder();
        boolean completed = false;
        int exitCode = -1;
        String resultCwd = null;
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                line = stripAnsi(line);
                if (marker != null) {
                    int markerIndex = line.indexOf(marker);
                    if (markerIndex >= 0) {
                        String before = line.substring(0, markerIndex);
                        if (!before.isEmpty()) {
                            output.append(before).append('\n');
                        }
                        MarkerInfo info = parseMarkerLine(line, marker);
                        completed = info.found;
                        exitCode = info.exitCode;
                        resultCwd = info.cwd;
                        break;
                    }
                }
                output.append(line).append('\n');
                if (output.length() > MAX_OUTPUT_CHARS * 2) {
                    output.delete(0, output.length() - MAX_OUTPUT_CHARS);
                }
            }
        } catch (Exception e) {
            output.append("\n[读取命令输出失败：").append(e).append("]");
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
        String text = truncate(output.toString(), MAX_OUTPUT_CHARS);
        String reportedCwd = (resultCwd == null || resultCwd.isEmpty())
                ? currentCwdForBackend(backend) : resultCwd;
        return new Result(completed, timedOut.get(), exitCode, text, reportedCwd, backend, 0);
    }

    private String currentCwdForBackend(String backend) {
        synchronized (this) {
            return cwd;
        }
    }

    /** 系统 Shell 下把 guest / 存储路径（/home、/mnt/sdcard、/sdcard 等）映射到手机真实路径 */
    private File resolveSystemCwd(String requested) {
        File home = AlpineRuntime.getHomeDir(context);
        if (!home.exists()) {
            home.mkdirs();
        }
        if (requested == null || requested.trim().isEmpty()) {
            return home;
        }
        String path = AlpinePathRouter.toSystemPath(requested.trim(),
                externalRoot().getAbsolutePath(), home.getAbsolutePath());
        File direct = new File(path);
        if (direct.isDirectory()) {
            return direct;
        }
        // 目录不存在（比如刚删掉）：回退到手机存储根或 Alpine home，避免 ProcessBuilder 直接失败
        File ext = externalRoot();
        if (ext.isDirectory() && (path.equals(AlpinePathRouter.HOST_ROOT)
                || path.startsWith(AlpinePathRouter.HOST_ROOT + "/"))) {
            return ext;
        }
        return home;
    }

    // ==================== 脚本 / marker（纯逻辑，可单测） ====================

    private static final java.util.concurrent.atomic.AtomicLong MARKER_SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    /** 生成一次运行的唯一 marker */
    static String newMarker() {
        return "__WHALE_" + Long.toHexString(System.currentTimeMillis())
                + "_" + MARKER_SEQ.incrementAndGet() + "__";
    }

    /** Alpine：内层 /bin/sh -c 执行命令，外层汇报退出码和 PWD（与终端逐条命令模式一致） */
    static String buildCommandScript(String command, String marker) {
        return "/bin/sh -c " + shellSingleQuote(command) + "; __whale_ec=$?; "
                + "printf \"\\n" + marker + "%s" + PWD_MARK + "%s\\n\" \"$__whale_ec\" \"$PWD\"";
    }

    /** 系统 Shell：sh 由 PATH 解析（Android 上 /bin/sh 不一定存在） */
    static String buildSystemScript(String command, String marker) {
        return "sh -c " + shellSingleQuote(command) + "; __whale_ec=$?; "
                + "printf \"\\n" + marker + "%s" + PWD_MARK + "%s\\n\" \"$__whale_ec\" \"$PWD\"";
    }

    static String shellSingleQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    /** marker 行解析结果 */
    static final class MarkerInfo {
        final boolean found;
        final int exitCode;
        final String cwd;

        MarkerInfo(boolean found, int exitCode, String cwd) {
            this.found = found;
            this.exitCode = exitCode;
            this.cwd = cwd;
        }
    }

    static MarkerInfo parseMarkerLine(String line, String marker) {
        int markerIndex = line.indexOf(marker);
        if (markerIndex < 0) {
            return new MarkerInfo(false, -1, "");
        }
        String rest = line.substring(markerIndex + marker.length());
        int pwdIndex = rest.indexOf(PWD_MARK);
        String exitString = (pwdIndex >= 0) ? rest.substring(0, pwdIndex) : rest;
        String cwd = (pwdIndex >= 0) ? rest.substring(pwdIndex + PWD_MARK.length()).trim() : "";
        int exitCode;
        try {
            exitCode = Integer.parseInt(exitString.trim());
        } catch (Exception e) {
            return new MarkerInfo(false, -1, cwd);
        }
        return new MarkerInfo(true, exitCode, cwd);
    }

    static String stripAnsi(String value) {
        return ANSI_PATTERN.matcher(value).replaceAll("");
    }

    /** 超长输出保留头尾，中间折叠（避免一次命令把内存/上下文撑爆） */
    static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        int head = maxChars * 7 / 10;
        int tail = maxChars - head;
        return text.substring(0, head)
                + "\n…（输出过长，中间省略 " + (text.length() - maxChars) + " 个字符）…\n"
                + text.substring(text.length() - tail);
    }

    /** 外部存储根目录（AI 读写文件时的默认根） */
    public static File externalRoot() {
        return Environment.getExternalStorageDirectory();
    }
}
