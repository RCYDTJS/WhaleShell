package com.DR.RF.terminal;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * proot 兼容性诊断。
 *
 * 部分 ROM / 兼容层（如鸿蒙卓易通）上 proot 可以启动、shell 内置命令（cd、pwd、echo）能跑，
 * 但 fork+exec 出来的外部命令（ls、apk …）没有输出或卡住。
 * 这里直接用 proot 执行一段“只用 shell 内置命令汇报结果”的探测脚本，
 * 依次尝试若干种 proot 配置，找出当前系统真正可用的那一种。
 */
public final class TerminalDiagnostics {

    public interface Reporter {
        void line(String text);
    }

    public static final class ProbeResult {
        public final String variantId;
        public final String variantLabel;
        public boolean sawBegin;
        public boolean sawEnd;
        public boolean timedOut;
        public int echoRc = -1;
        public boolean echoPayloadOk;
        public boolean echoOk;
        public int lsRc = -1;
        public int lsLines;
        public boolean lsOk;
        public int apkRc = -1;
        public boolean apkOk;
        public String apkVersion = "";
        public long elapsedMs;
        public String error;
        public final List<String> output = new ArrayList<>();

        ProbeResult(String variantId, String variantLabel) {
            this.variantId = variantId;
            this.variantLabel = variantLabel;
        }

        /** 外部命令能执行（最基本的可用性） */
        public boolean usable() {
            return echoOk;
        }

        public int rank() {
            return (echoOk ? 1 : 0) + (lsOk ? 2 : 0) + (apkOk ? 4 : 0);
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            if (timedOut) {
                sb.append("超时");
            } else if (error != null) {
                sb.append("异常：").append(error);
            } else {
                sb.append("完成");
            }
            sb.append("（耗时 ").append(elapsedMs).append("ms）");
            sb.append("；外部命令：").append(echoOk ? "可执行" : "不可执行");
            if (lsOk) {
                sb.append("；ls 正常（").append(lsLines).append(" 行）");
            } else if (echoOk) {
                sb.append("；ls 无输出");
            }
            if (apkOk) {
                sb.append("；apk 可用（").append(apkVersion).append("）");
            } else {
                sb.append("；apk 不可用");
            }
            return sb.toString();
        }
    }

    private static final String BEGIN = "__DFM_DIAG_BEGIN__";
    private static final String END = "__DFM_DIAG_END__";
    private static final String ECHO_MARK = "__DFM_ECHO_OK__";

    /**
     * 探测脚本：只用 shell 内置命令（echo / read / while / 重定向）汇报，
     * 这样即使外部命令的输出通道不工作，也能拿到退出码和文件内容。
     * 顺序：外部 echo → apk --version → ls /bin（把最可能卡住的 ls 放最后）。
     */
    private static final String SCRIPT =
            "echo " + BEGIN + "; "
            + "/bin/echo " + ECHO_MARK + " >/tmp/.dfm_p0 2>&1; echo \"__DFM_ECHORC__=$?\"; "
            + "while IFS= read -r l; do echo \"__DFM_ECHOOUT__=$l\"; done </tmp/.dfm_p0; "
            + "apk --version >/tmp/.dfm_p2 2>&1; echo \"__DFM_APKRC__=$?\"; "
            + "while IFS= read -r l; do echo \"__DFM_APKOUT__=$l\"; done </tmp/.dfm_p2; "
            + "/bin/ls /bin >/tmp/.dfm_p1 2>&1; echo \"__DFM_LSRC__=$?\"; "
            + "while IFS= read -r l; do echo \"__DFM_LSOUT__=$l\"; done </tmp/.dfm_p1; "
            + "echo " + END;

    private TerminalDiagnostics() {
    }

    /** 启动时调用：依次探测各配置，返回第一个可用（或最好的）配置；结果写入缓存 */
    public static ProbeResult probeAndChoose(Context context, AlpineRuntime.ExecSpec spec,
                                             long timeoutMs, Reporter reporter) {
        List<AlpineRuntime.Variant> variants = AlpineRuntime.buildVariants(spec);
        ProbeResult best = null;
        for (AlpineRuntime.Variant variant : variants) {
            if (reporter != null) {
                reporter.line("[*] 探测 proot 配置：" + variant.label + " …");
            }
            ProbeResult result = probeOne(context, spec, variant, timeoutMs);
            if (reporter != null) {
                reporter.line("[*]   → " + result.summary());
            }
            if (result.usable() && (best == null
                    || result.rank() > best.rank()
                    || (result.rank() == best.rank() && result.elapsedMs < best.elapsedMs))) {
                best = result;
            }
            if (result.usable() && result.lsOk && result.apkOk) {
                break;
            }
        }
        if (best != null) {
            AlpineRuntime.setCachedVariantId(context, best.variantId);
        }
        return best;
    }

    /** 「诊断」按钮调用：完整跑一遍所有配置，并把详细结果打印到终端；返回是否有可用配置 */
    public static boolean runFullDiagnostics(Context context, AlpineRuntime.ExecSpec spec,
                                             Reporter reporter, long timeoutMs) {
        reporter.line("\n[*] ===== proot 兼容性诊断 =====\n");
        reporter.line("[*] 设备 ABI：" + deviceAbi() + "，Android " + Build.VERSION.RELEASE
                + "（SDK " + Build.VERSION.SDK_INT + "），" + Build.MANUFACTURER + " " + Build.MODEL + "\n");
        reporter.line("[*] 兼容模式开关：" + (AlpineRuntime.isNoSeccompEnabled(context) ? "开" : "关")
                + "，已缓存配置：" + (AlpineRuntime.getCachedVariantId(context) == null ? "未探测" : AlpineRuntime.getCachedVariantId(context)) + "\n");
        if (spec == null) {
            reporter.line("[!] 当前没有 Alpine 环境（系统 Shell 模式，或 Alpine 初始化失败）\n");
            return false;
        }
        reporter.line("[*] Alpine 根文件系统：" + spec.rootfsDir.getAbsolutePath() + "\n");
        reporter.line("[*] proot：" + spec.prootPath + "\n");

        List<AlpineRuntime.Variant> variants = AlpineRuntime.buildVariants(spec);
        ProbeResult best = null;
        AlpineRuntime.Variant bestVariant = variants.get(0);
        for (AlpineRuntime.Variant variant : variants) {
            reporter.line("[*] ---- 配置：" + variant.label + " ----\n");
            ProbeResult result = probeOne(context, spec, variant, timeoutMs);
            reporter.line("[*] 结果：" + result.summary() + "\n");
            int shown = 0;
            for (String line : result.output) {
                if (shown >= 12) {
                    break;
                }
                if (line.contains(BEGIN) || line.contains(END)) {
                    continue;
                }
                reporter.line("[*]   | " + line + "\n");
                shown++;
            }
            if (result.output.size() > shown) {
                reporter.line("[*]   | …（共 " + result.output.size() + " 行输出，已省略）\n");
            }
            if (result.usable() && (best == null
                    || result.rank() > best.rank()
                    || (result.rank() == best.rank() && result.elapsedMs < best.elapsedMs))) {
                best = result;
                bestVariant = variant;
            }
            if (result.usable() && result.lsOk && result.apkOk) {
                break;
            }
        }

        // 关键一步：按“逐条命令模式”的真实执行方式跑一条 ls /，
        // 探针能通过但真实命令失败的情况（鸿蒙卓易通等兼容层）只有这里能测出来。
        reporter.line("\n[*] ---- 实际命令执行测试（ls /）----\n");
        RealExecResult real = probeRealCommand(context, spec, bestVariant, "ls /", 15_000);
        reporter.line("[*] 结果：" + real.summary() + "\n");
        for (String line : real.output) {
            reporter.line("[*]   | " + line + "\n");
        }

        boolean usable = best != null && real.ok;
        if (usable) {
            AlpineRuntime.setCachedVariantId(context, best.variantId);
            AlpineRuntime.setAlpineAutoDisabled(context, false);
            AlpineRuntime.setInteractiveKnownGood(context, false);
            reporter.line("[*] 已选用配置：" + best.variantLabel + "\n");
            reporter.line("[*] 结论：Alpine 命令可以正常执行。重启终端后生效\n");
        } else if (best != null) {
            AlpineRuntime.setAlpineAutoDisabled(context, true);
            reporter.line("[!] 结论：探针能过，但真实命令执行失败（" + real.summary() + "）。\n"
                    + "[!] 说明当前系统的 proot 兼容层不可用（cd / ls / apk 等会失败），"
                    + "已标记为直接使用系统 Shell。\n"
                    + "[!] 想跑完整 Alpine 只能用 QEMU 虚拟机方案（需要另外确认）。\n");
        } else {
            reporter.line("[!] 结论：所有 proot 配置都无法执行外部命令，"
                    + "Alpine 只能跑 shell 内置命令。可到「设置 → 启动方式」切换系统 Shell，"
                    + "或改用 QEMU 虚拟机方案。\n");
        }
        reporter.line("[*] ===== 诊断结束（可截图反馈）=====\n");
        return usable;
    }

    /** 逐条命令模式的真实执行测试结果 */
    public static final class RealExecResult {
        public int rc = -1;
        public boolean ok;
        public final List<String> output = new ArrayList<>();

        public String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append(rc == 0 ? "退出码 0" : "退出码 " + rc);
            sb.append(ok ? "，命令与输出正常" : "，命令执行失败/无输出");
            return sb.toString();
        }
    }

    /** 用“逐条命令模式”的方式（子 shell + 内置 echo 汇报）真实执行一条命令 */
    public static RealExecResult probeRealCommand(Context context, AlpineRuntime.ExecSpec spec,
                                                  AlpineRuntime.Variant variant, String command,
                                                  long timeoutMs) {
        RealExecResult result = new RealExecResult();
        if (spec == null || variant == null) {
            return result;
        }
        String escaped = "'" + command.replace("'", "'\\''") + "'";
        String script = "/bin/sh -c " + escaped + "; echo \"__DFM_REAL_RC__=$?\"";
        String[] args = AlpineRuntime.buildCommandArgs(spec, variant, script, null, "/home");
        String[] fullCommand = new String[args.length + 1];
        fullCommand[0] = spec.prootPath;
        System.arraycopy(args, 0, fullCommand, 1, args.length);

        Process process = null;
        StringBuilder captured = new StringBuilder();
        try {
            ProcessBuilder builder = new ProcessBuilder(fullCommand);
            builder.environment().putAll(variant.environment);
            builder.redirectErrorStream(true);
            builder.directory(context.getFilesDir());
            process = builder.start();
            InputStream in = process.getInputStream();
            byte[] buffer = new byte[8192];
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (true) {
                long now = System.currentTimeMillis();
                if (now >= deadline) {
                    break;
                }
                int available = in.available();
                if (available > 0) {
                    int len = in.read(buffer, 0, Math.min(buffer.length, available));
                    if (len < 0) {
                        break;
                    }
                    captured.append(new String(buffer, 0, len, "UTF-8"));
                } else if (hasExited(process)) {
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    if (in.available() <= 0) {
                        break;
                    }
                } else {
                    try {
                        Thread.sleep(30);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } catch (Exception e) {
            result.output.add("异常：" + e);
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Exception ignored) {
                }
            }
        }
        for (String line : captured.toString().split("\n")) {
            String text = line.replace("\r", "");
            if (text.isEmpty()) {
                continue;
            }
            if (text.startsWith("__DFM_REAL_RC__=")) {
                result.rc = parseInt(text.substring("__DFM_REAL_RC__=".length()));
            } else if (result.output.size() < 30) {
                result.output.add(text);
            }
        }
        result.ok = result.rc == 0 && !result.output.isEmpty();
        return result;
    }

    public static ProbeResult probeOne(Context context, AlpineRuntime.ExecSpec spec,
                                       AlpineRuntime.Variant variant, long timeoutMs) {
        ProbeResult result = new ProbeResult(variant.id, variant.label);
        String[] probeArgs = AlpineRuntime.buildProbeArgs(spec, variant, SCRIPT);
        String[] command = new String[probeArgs.length + 1];
        command[0] = spec.prootPath;
        System.arraycopy(probeArgs, 0, command, 1, probeArgs.length);

        Process process = null;
        StringBuilder captured = new StringBuilder();
        long start = System.currentTimeMillis();
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.environment().putAll(variant.environment);
            builder.redirectErrorStream(true);
            builder.directory(context.getFilesDir());
            process = builder.start();
            InputStream in = process.getInputStream();
            byte[] buffer = new byte[8192];
            long deadline = start + timeoutMs;
            while (true) {
                long now = System.currentTimeMillis();
                if (now >= deadline) {
                    result.timedOut = !hasExited(process);
                    break;
                }
                int available = in.available();
                if (available > 0) {
                    int len = in.read(buffer, 0, Math.min(buffer.length, available));
                    if (len < 0) {
                        break;
                    }
                    captured.append(new String(buffer, 0, len, "UTF-8"));
                } else if (hasExited(process)) {
                    // 进程已退出：稍等一下把管道里的剩余输出读完，然后结束
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    int remaining = in.available();
                    if (remaining > 0) {
                        int len = in.read(buffer, 0, Math.min(buffer.length, remaining));
                        if (len > 0) {
                            captured.append(new String(buffer, 0, len, "UTF-8"));
                        }
                        continue;
                    }
                    break;
                } else {
                    try {
                        Thread.sleep(30);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } catch (Exception e) {
            result.error = e.toString();
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Exception ignored) {
                }
            }
        }
        result.elapsedMs = System.currentTimeMillis() - start;
        parse(result, captured.toString());
        return result;
    }

    private static void parse(ProbeResult result, String raw) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String[] lines = raw.split("\n", -1);
        for (String line : lines) {
            String text = line.replace("\r", "");
            if (text.isEmpty()) {
                continue;
            }
            if (result.output.size() < 60) {
                result.output.add(text);
            }
            if (text.contains(BEGIN)) {
                result.sawBegin = true;
            } else if (text.contains(END)) {
                result.sawEnd = true;
            } else if (text.startsWith("__DFM_ECHORC__=")) {
                result.echoRc = parseInt(text.substring("__DFM_ECHORC__=".length()));
            } else if (text.startsWith("__DFM_ECHOOUT__=")) {
                if (text.contains(ECHO_MARK)) {
                    result.echoPayloadOk = true;
                }
            } else if (text.startsWith("__DFM_APKRC__=")) {
                result.apkRc = parseInt(text.substring("__DFM_APKRC__=".length()));
            } else if (text.startsWith("__DFM_APKOUT__=")) {
                String value = text.substring("__DFM_APKOUT__=".length()).trim();
                if (value.contains("apk-tools")) {
                    result.apkVersion = value;
                }
            } else if (text.startsWith("__DFM_LSRC__=")) {
                result.lsRc = parseInt(text.substring("__DFM_LSRC__=".length()));
            } else if (text.startsWith("__DFM_LSOUT__=")) {
                String value = text.substring("__DFM_LSOUT__=".length()).trim();
                if (!value.isEmpty()) {
                    result.lsLines++;
                }
            }
        }
        result.echoOk = result.sawBegin && result.echoRc == 0 && result.echoPayloadOk;
        result.lsOk = result.lsRc == 0 && result.lsLines > 0;
        result.apkOk = result.apkRc == 0 && !result.apkVersion.isEmpty();
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static boolean hasExited(Process process) {
        try {
            process.exitValue();
            return true;
        } catch (IllegalThreadStateException e) {
            return false;
        }
    }

    private static String deviceAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        return (abis == null || abis.length == 0) ? "unknown" : abis[0];
    }

    /** 给用户看的简要结论（显示在终端状态行下面） */
    public static String quickApkHint(ProbeResult result) {
        if (result == null) {
            return null;
        }
        if (result.apkOk) {
            return "apk 包管理器可用：" + result.apkVersion;
        }
        if (result.usable()) {
            return "apk 包管理器无法执行（但外部命令可用）";
        }
        return null;
    }

    /** 诊断入口用：当前是否有 rootfs 目录 */
    public static boolean hasRootfs(Context context) {
        File root = AlpineRuntime.getRootfsDir(context);
        return new File(root, "etc/alpine-release").isFile();
    }
}
