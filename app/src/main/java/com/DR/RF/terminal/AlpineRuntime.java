package com.DR.RF.terminal;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * proot + Alpine Linux 运行环境。
 *
 * 文件布局（与用户约定）：
 *   /data/data/<包名>/Linux/root/   Alpine rootfs（解压后）
 *   /data/data/<包名>/Linux/home/   用户 home（挂载为 guest 的 /home，重装不会被清）
 *
 * 支持 ABI：x86_64、arm64-v8a（APK 内 assets/jniLibs 各带一份）。
 * 默认按设备 ABI 自动选择，也可以在终端页「设置」里手动指定（见 SharedPreferences: terminal_abi）。
 */
public final class AlpineRuntime {

    public interface Progress {
        void onProgress(String message);
    }

    public static final class ExecSpec {
        public final String prootPath;
        public final String[] prootArgs;
        public final Map<String, String> environment;
        public final String abi;
        public final String shellName;
        public final File rootfsDir;
        public final File homeDir;

        ExecSpec(String prootPath, String[] prootArgs, Map<String, String> environment,
                 String abi, String shellName, File rootfsDir, File homeDir) {
            this.prootPath = prootPath;
            this.prootArgs = prootArgs;
            this.environment = environment;
            this.abi = abi;
            this.shellName = shellName;
            this.rootfsDir = rootfsDir;
            this.homeDir = homeDir;
        }
    }

    /**
     * proot 启动配置变体。
     *
     * 不同 ROM / 兼容层（如鸿蒙卓易通）对 seccomp 加速、link2symlink、/proc 绑定的支持不一样，
     * 这里给出若干组合，启动时先探测哪个真正能跑外部命令，再把结果缓存起来。
     */
    public static final class Variant {
        public final String id;
        public final String label;
        public final String[] prootArgs;
        public final Map<String, String> environment;

        Variant(String id, String label, String[] prootArgs, Map<String, String> environment) {
            this.id = id;
            this.label = label;
            this.prootArgs = prootArgs;
            this.environment = environment;
        }
    }

    private static final String PREF_PROOT_VARIANT = "terminal_proot_variant";

    /** 支持的 ABI 列表（与 assets/jniLibs 对应） */
    public static final String[] SUPPORTED_ABIS = {"x86_64", "arm64-v8a"};

    private static final String BASE_DIR = "Linux";
    private static final String ROOT_DIR = "root";
    private static final String HOME_DIR = "home";
    private static final String ABI_MARKER = ".dfm_abi";
    private static final String LEGACY_ROOT_DIR = "alpine-rootfs";
    private static final String LEGACY_LIB_DIR = "proot-lib";

    private AlpineRuntime() {
    }

    public static File getBaseDir(Context context) {
        return new File(context.getFilesDir(), BASE_DIR);
    }

    public static File getRootfsDir(Context context) {
        return new File(getBaseDir(context), ROOT_DIR);
    }

    public static File getHomeDir(Context context) {
        return new File(getBaseDir(context), HOME_DIR);
    }

    /** 当前设备的主 ABI（用于界面展示） */
    public static String getDeviceAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        return (abis != null && abis.length > 0) ? abis[0] : "unknown";
    }

    /** 已保存的手动 ABI 选择；"auto" 表示自动 */
    public static String getPreferredAbi(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        return prefs.getString("terminal_abi", "auto");
    }

    public static void setPreferredAbi(Context context, String abi) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString("terminal_abi", abi).apply();
    }

    /** 兼容模式：关闭 proot 的 seccomp 加速（默认关闭，个别 ROM/兼容层需要） */
    public static boolean isNoSeccompEnabled(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("terminal_no_seccomp", false);
    }

    public static void setNoSeccompEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("terminal_no_seccomp", enabled).apply();
    }

    /** 是否强制使用系统 Shell（proot 在部分兼容层不可用时可手动选择） */
    public static boolean isSystemShellForced(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("terminal_system_shell", false);
    }

    public static void setSystemShellForced(Context context, boolean forced) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("terminal_system_shell", forced).apply();
    }

    /** 已探测到的可用 proot 配置 id（null 表示还没探测过） */
    public static String getCachedVariantId(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getString(PREF_PROOT_VARIANT, null);
    }

    public static void setCachedVariantId(Context context, String variantId) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString(PREF_PROOT_VARIANT, variantId).apply();
    }

    public static void resetCachedVariantId(Context context) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().remove(PREF_PROOT_VARIANT).apply();
    }

    private static final String PREF_LOGIN_SHELL = "terminal_login_shell";

    /** 上次自检通过的 proot 配置是否带登录 shell（-l） */
    public static boolean getCachedLoginShell(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean(PREF_LOGIN_SHELL, true);
    }

    public static void setCachedLoginShell(Context context, boolean loginShell) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_LOGIN_SHELL, loginShell).apply();
    }

    /** 按“是否登录 shell”生成最终的 proot 参数（不登录时去掉末尾的 -l） */
    public static String[] buildArgsWithLogin(Variant variant, boolean loginShell) {
        String[] args = variant.prootArgs;
        if (loginShell) {
            return args.clone();
        }
        boolean endsWithLogin = args.length > 0 && "-l".equals(args[args.length - 1]);
        if (!endsWithLogin) {
            return args.clone();
        }
        String[] result = new String[args.length - 1];
        System.arraycopy(args, 0, result, 0, result.length);
        return result;
    }

    // ==================== 终端执行模式 ====================

    public static final String EXEC_MODE_AUTO = "auto";
    public static final String EXEC_MODE_INTERACTIVE = "interactive";
    public static final String EXEC_MODE_COMMAND = "command";

    /** 执行模式：auto（自动检测）/ interactive（长驻交互式 shell）/ command（逐条命令独立进程） */
    public static String getExecMode(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getString("terminal_exec_mode", EXEC_MODE_AUTO);
    }

    public static void setExecMode(Context context, String mode) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString("terminal_exec_mode", mode).apply();
    }

    /** 自动模式下是否已确认交互式 shell 可用（否则直接用逐条命令模式） */
    public static boolean isInteractiveKnownGood(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("terminal_interactive_ok", false);
    }

    public static void setInteractiveKnownGood(Context context, boolean good) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("terminal_interactive_ok", good).apply();
    }

    /**
     * 之前自动检测到 proot/Alpine 在当前系统上不可用：
     * 下次启动直接使用系统 Shell，不再花十几秒重试；重新探测会清除这个标记。
     */
    public static boolean isAlpineAutoDisabled(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("terminal_alpine_auto_disabled", false);
    }

    public static void setAlpineAutoDisabled(Context context, boolean disabled) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("terminal_alpine_auto_disabled", disabled).apply();
    }

    /**
     * 诊断专用：即使当前用系统 Shell / 已标记 Alpine 不可用，也强制准备一次 Alpine 环境，
     * 用来在「诊断」里给出 proot 到底差在哪里的信息。执行完会恢复原来的标记。
     */
    public static ExecSpec prepareForDiagnostics(Context context, Progress progress) {
        boolean systemShellForced = isSystemShellForced(context);
        boolean autoDisabled = isAlpineAutoDisabled(context);
        setSystemShellForced(context, false);
        setAlpineAutoDisabled(context, false);
        try {
            return prepare(context, progress);
        } finally {
            setSystemShellForced(context, systemShellForced);
            setAlpineAutoDisabled(context, autoDisabled);
        }
    }

    /**
     * 逐条命令模式：每条命令单独启动一个 proot 进程执行，
     * 用 /bin/sh -c 传脚本（和“诊断探针”同一条路径，兼容性最好）。
     * 末尾用 marker 汇报退出码和 PWD。
     */
    public static String[] buildCommandArgs(ExecSpec spec, Variant variant, String script,
                                            Map<String, String> extraEnv) {
        return buildCommandArgs(spec, variant, script, extraEnv, null);
    }

    /**
     * 同上，但可以覆盖 guest 工作目录（-w 参数）：逐条命令模式下每条命令用当前 cwd 启动，
     * 避免在命令脚本里再写 cd（某些兼容层上 cd 之后路径翻译会出错）。
     */
    public static String[] buildCommandArgs(ExecSpec spec, Variant variant, String script,
                                            Map<String, String> extraEnv, String workingDir) {
        String[] args = variant.prootArgs;
        int envIndex = -1;
        int shIndex = -1;
        for (int i = 0; i < args.length; i++) {
            if (envIndex < 0 && "/usr/bin/env".equals(args[i])) {
                envIndex = i;
            }
            if ("/bin/sh".equals(args[i])) {
                shIndex = i;
            }
        }
        int prefixEnd = (envIndex >= 0) ? envIndex : ((shIndex >= 0) ? shIndex : args.length);
        List<String> command = new ArrayList<>();
        for (int i = 0; i < prefixEnd; i++) {
            if (workingDir != null && "-w".equals(args[i]) && i + 1 < prefixEnd) {
                command.add("-w");
                command.add(workingDir);
                i++;
                continue;
            }
            command.add(args[i]);
        }
        if (envIndex >= 0 && shIndex > envIndex) {
            for (int i = envIndex; i < shIndex; i++) {
                command.add(args[i]);
            }
        }
        if (extraEnv != null) {
            for (Map.Entry<String, String> entry : extraEnv.entrySet()) {
                command.add(entry.getKey() + "=" + entry.getValue());
            }
        }
        command.add("/bin/sh");
        command.add("-c");
        command.add(script);
        return command.toArray(new String[0]);
    }

    /** 生成 proot 启动配置变体列表（按“最可能可用”排序） */
    public static List<Variant> buildVariants(ExecSpec spec) {
        List<Variant> variants = new ArrayList<>();
        variants.add(new Variant("default", "默认（seccomp 加速）",
                spec.prootArgs.clone(), new HashMap<>(spec.environment)));

        Map<String, String> compatEnv = new HashMap<>(spec.environment);
        compatEnv.put("PROOT_NO_SECCOMP", "1");
        variants.add(new Variant("no_seccomp", "兼容模式（关闭 seccomp 加速）",
                spec.prootArgs.clone(), compatEnv));

        String[] noLink = removeFlag(spec.prootArgs, "--link2symlink");
        variants.add(new Variant("no_link2symlink", "不使用 link2symlink",
                noLink, new HashMap<>(spec.environment)));

        String[] minimal = removeBind(removeBind(noLink, "/proc"), "/sys");
        variants.add(new Variant("minimal", "最小挂载（不绑定 /proc、/sys）",
                minimal, new HashMap<>(compatEnv)));
        return variants;
    }

    /** 在变体参数基础上，把最后的 “/usr/bin/env ... /bin/sh -l” 换成 “/bin/sh -c <script>” */
    public static String[] buildProbeArgs(ExecSpec spec, Variant variant, String script) {
        String[] args = variant.prootArgs;
        int envIndex = -1;
        int shIndex = -1;
        for (int i = 0; i < args.length; i++) {
            if (envIndex < 0 && "/usr/bin/env".equals(args[i])) {
                envIndex = i;
            }
            if ("/bin/sh".equals(args[i])) {
                shIndex = i;
            }
        }
        int prefixEnd = (envIndex >= 0) ? envIndex : ((shIndex >= 0) ? shIndex : args.length);
        List<String> command = new ArrayList<>();
        for (int i = 0; i < prefixEnd; i++) {
            command.add(args[i]);
        }
        if (envIndex >= 0 && shIndex > envIndex) {
            for (int i = envIndex; i < shIndex; i++) {
                command.add(args[i]);
            }
        }
        command.add("/bin/sh");
        command.add("-c");
        command.add(script);
        return command.toArray(new String[0]);
    }

    private static String[] removeFlag(String[] args, String flag) {
        List<String> out = new ArrayList<>();
        for (String arg : args) {
            if (!flag.equals(arg)) {
                out.add(arg);
            }
        }
        return out.toArray(new String[0]);
    }

    private static String[] removeBind(String[] args, String guestPath) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if ("-b".equals(args[i]) && i + 1 < args.length && guestPath.equals(args[i + 1])) {
                i++;
                continue;
            }
            out.add(args[i]);
        }
        return out.toArray(new String[0]);
    }

    /**
     * 是否支持该 ABI：设备本身支持，且 nativeLibraryDir 里确实有 proot 库。
     *
     * 注意：64 位真机的 nativeLibraryDir 通常是 .../lib/arm64（或 lib/arm64-v8a），
     * 不一定等于 ABI 名称 "arm64-v8a"，所以不能拿目录名和 ABI 名直接比较，
     * 否则 arm64 真机会被误判成“不支持”而静默回退到系统 Shell。
     */
    public static boolean isAbiSupported(Context context, String abi) {
        File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
        if (!new File(nativeDir, "libproot.so").isFile()) {
            return false;
        }
        String[] deviceAbis = Build.SUPPORTED_ABIS;
        if (deviceAbis == null) {
            return false;
        }
        for (String deviceAbi : deviceAbis) {
            if (deviceAbi.equals(abi)) {
                return true;
            }
        }
        return false;
    }

    /** 该 ABI 的 rootfs 资产是否在 APK 里 */
    public static boolean hasRootfsAsset(Context context, String abi) {
        return findRootfsAsset(context, abi) != null;
    }

    /** 选择实际使用的 ABI：优先用户指定（且设备/资产支持），否则自动 */
    public static String resolveAbi(Context context, Progress progress) {
        String preferred = getPreferredAbi(context);
        String deviceAbi = deviceSupportedAbi();
        if (preferred != null && !"auto".equals(preferred)) {
            boolean deviceSupports = false;
            if (Build.SUPPORTED_ABIS != null) {
                for (String abi : Build.SUPPORTED_ABIS) {
                    if (abi.equals(preferred)) {
                        deviceSupports = true;
                        break;
                    }
                }
            }
            if (deviceSupports && isAbiSupported(context, preferred) && hasRootfsAsset(context, preferred)) {
                return preferred;
            }
            if (progress != null) {
                progress.onProgress("手动选择的 ABI「" + preferred + "」在当前设备不可用，回退自动选择");
            }
        }
        if (deviceAbi != null && isAbiSupported(context, deviceAbi) && hasRootfsAsset(context, deviceAbi)) {
            return deviceAbi;
        }
        // 设备主 ABI 不在支持列表时，按支持列表逐个尝试
        for (String abi : SUPPORTED_ABIS) {
            boolean deviceSupports = false;
            if (Build.SUPPORTED_ABIS != null) {
                for (String device : Build.SUPPORTED_ABIS) {
                    if (device.equals(abi)) {
                        deviceSupports = true;
                        break;
                    }
                }
            }
            if (deviceSupports && isAbiSupported(context, abi) && hasRootfsAsset(context, abi)) {
                return abi;
            }
        }
        return null;
    }

    private static String deviceSupportedAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis == null) {
            return null;
        }
        for (String abi : abis) {
            for (String supported : SUPPORTED_ABIS) {
                if (supported.equals(abi)) {
                    return abi;
                }
            }
        }
        return null;
    }

    public static ExecSpec prepare(Context context, Progress progress) {
        try {
            // Termux 的 proot 二进制 .note.android.ident = 24，Android 7.0 以下跑不起来
            if (Build.VERSION.SDK_INT < 24) {
                fail(progress, "系统版本低于 Android 7.0，无法运行 proot");
                return null;
            }
            if (isSystemShellForced(context)) {
                if (progress != null) {
                    progress.onProgress("已选择系统 Shell 模式（可在终端设置里切回 Alpine）");
                }
                return null;
            }
            if (isAlpineAutoDisabled(context)) {
                if (progress != null) {
                    progress.onProgress("上次检测到当前系统的 proot 不可用，直接使用系统 Shell"
                            + "（「设置 → 重新探测」可重新尝试 Alpine）");
                }
                return null;
            }
            String abi = resolveAbi(context, progress);
            if (abi == null) {
                File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
                fail(progress, "没有可用的 ABI：设备=" + getDeviceAbi()
                        + "，nativeLibraryDir=" + nativeDir.getAbsolutePath()
                        + "，libproot.so=" + new File(nativeDir, "libproot.so").isFile());
                return null;
            }

            File baseDir = getBaseDir(context);
            File root = getRootfsDir(context);
            File home = getHomeDir(context);
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                fail(progress, "无法创建目录 " + baseDir.getAbsolutePath());
                return null;
            }
            if (!home.exists() && !home.mkdirs()) {
                fail(progress, "无法创建目录 " + home.getAbsolutePath());
                return null;
            }
            cleanLegacyDirs(context);

            File release = new File(root, "etc/alpine-release");
            File abiMarker = new File(root, ABI_MARKER);
            String installedAbi = readFirstLineOrEmpty(abiMarker);
            if (!release.isFile() || (!installedAbi.isEmpty() && !installedAbi.equals(abi))) {
                progress.onProgress("首次启动：正在解压 Alpine 文件系统（" + abi + "，约 8MB）…");
                deleteRecursively(root);
                if (!root.mkdirs()) {
                    fail(progress, "无法创建 Alpine 目录 " + root.getAbsolutePath());
                    return null;
                }
                String assetName = findRootfsAsset(context, abi);
                if (assetName == null) {
                    fail(progress, "APK 内缺少 " + abi + " 的 rootfs 资产");
                    return null;
                }
                boolean ok = extractRootfs(context, root, assetName);
                if (!ok) {
                    fail(progress, "Alpine 文件系统解压失败（" + assetName + "）");
                    deleteRecursively(root);
                    return null;
                }
                writeFile(abiMarker, abi + "\n");
                writeResolvConf(root);
            } else if (!installedAbi.isEmpty() && abi.equals(installedAbi)) {
                // 同一 ABI 已就绪
            } else if (installedAbi.isEmpty()) {
                // 老版本解压的 rootfs，没有 ABI 标记，补一个
                writeFile(abiMarker, abi + "\n");
            }
            ensureResolvConf(root);
            ensureAlpineRepos(root, AlpineMirrors.getId(context));
            String storageMode = AlpineStorage.getMode(context);
            AlpineStorage.ensureGuestLayout(root, storageMode);

            File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
            File proot = new File(nativeDir, "libproot.so");
            File loader = new File(nativeDir, "libproot-loader.so");
            if (!proot.isFile() || !loader.isFile()) {
                fail(progress, "native 库缺失：libproot.so=" + proot.isFile()
                        + "，libproot-loader.so=" + loader.isFile()
                        + "（目录 " + nativeDir.getAbsolutePath() + "）");
                return null;
            }

            File prootTmp = new File(context.getCacheDir(), "proot-tmp");
            if (!prootTmp.exists()) {
                prootTmp.mkdirs();
            }

            // proot 的 DT_RUNPATH 已被改成相对路径 "Linux/L////..."：
            // 以 filesDir 为工作目录执行 proot 时，依赖库从 files/Linux/L 解析，
            // 不再依赖各 ROM 对 LD_LIBRARY_PATH 的不同处理（部分兼容层会忽略它）。
            File libDir = new File(baseDir, "L");
            if (!libDir.exists() && !libDir.mkdirs()) {
                fail(progress, "无法创建 proot 依赖库目录 " + libDir.getAbsolutePath());
                return null;
            }
            copyRuntimeLibs(nativeDir, libDir);
            ensureProfilePrompt(root);

            Map<String, String> env = new HashMap<>();
            env.put("PROOT_LOADER", loader.getAbsolutePath());
            env.put("PROOT_TMP_DIR", prootTmp.getAbsolutePath());
            // 默认使用 proot 的 seccomp 加速（最快）；只有个别 ROM/兼容层不支持时才打开兼容模式
            if (isNoSeccompEnabled(context)) {
                env.put("PROOT_NO_SECCOMP", "1");
            }

            // 注意：/dev/pts 在部分兼容层（如鸿蒙卓易通）不可 bind，这里不再绑定
            List<String> argList = new ArrayList<>();
            argList.add("--kill-on-exit");
            argList.add("--link2symlink");
            argList.add("-0");
            argList.add("-r");
            argList.add(root.getAbsolutePath());
            argList.add("-b");
            argList.add("/dev");
            argList.add("-b");
            argList.add("/proc");
            argList.add("-b");
            argList.add("/sys");
            // 手机存储 → Alpine 的 /mnt/sdcard（读写或只读；off 时不绑定）
            if (AlpineStorage.isMounted(storageMode)) {
                argList.add("-b");
                argList.add(AlpineStorage.getExternalRoot().getAbsolutePath()
                        + ":" + AlpinePathRouter.GUEST_ROOT);
            }
            argList.add("-b");
            argList.add(home.getAbsolutePath() + ":/home");
            argList.add("-w");
            argList.add("/home");
            argList.add("/usr/bin/env");
            argList.add("-i");
            argList.add("HOME=/home");
            argList.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
            argList.add("TERM=xterm-256color");
            argList.add("LANG=C.UTF-8");
            argList.add("PS1=WSM \\[\\e[1;36m\\]\\t \\[\\e[1;32m\\]$? \\[\\e[1;34m\\]\\w \\[\\e[1;31m\\]\\$\\[\\e[0m\\] ");
            argList.add("/bin/sh");
            argList.add("-l");
            String[] prootArgs = argList.toArray(new String[0]);

            // 只读模式：先经过 Landlock 包装器（强制只读），再 exec 真正的 proot。
            // 包装器缺失或内核不支持时直接失败，绝不悄悄以可写方式运行。
            String launchPath = proot.getAbsolutePath();
            if (AlpineStorage.isReadOnly(storageMode)) {
                File wrapper = new File(nativeDir, "liblandlockwrap.so");
                if (!wrapper.isFile()) {
                    fail(progress, "只读挂载需要 Landlock 沙箱组件（liblandlockwrap.so），"
                            + "但当前安装包缺少该文件。请重新安装 APK，或把存储挂载改为「读写 / 关闭」");
                    return null;
                }
                launchPath = wrapper.getAbsolutePath();
                env.put("WHALE_PROOT_REAL", proot.getAbsolutePath());
                env.put("WHALE_LANDLOCK_RW", AlpineStorage.buildLandlockRwPaths(context));
            }

            String version = readFirstLineOrEmpty(release);
            if (version.isEmpty()) {
                version = "?";
            }
            return new ExecSpec(launchPath, prootArgs, env, abi,
                    "Alpine Linux " + version + " (" + abi + " · proot)", root, home);
        } catch (Exception e) {
            fail(progress, "Alpine 初始化异常：" + e);
            return null;
        }
    }

    private static void fail(Progress progress, String message) {
        if (progress != null) {
            progress.onProgress("Alpine 不可用：" + message);
        }
    }

    private static void cleanLegacyDirs(Context context) {
        deleteRecursively(new File(context.getFilesDir(), LEGACY_ROOT_DIR));
        deleteRecursively(new File(context.getFilesDir(), LEGACY_LIB_DIR));
    }

    /** 把 proot 的依赖库复制到 files/Linux/L（配合 proot 的相对 RUNPATH） */
    private static void copyRuntimeLibs(File nativeDir, File libDir) {
        String[] names = {"libtalloc.so", "libandroid-shmem.so"};
        for (String name : names) {
            File src = new File(nativeDir, name);
            File dst = new File(libDir, name);
            if (!src.isFile()) {
                continue;
            }
            try {
                copyFile(src, dst);
                dst.setExecutable(true, false);
            } catch (IOException ignored) {
            }
        }
    }

    /** 写入用户要求的 PS1 到 /etc/profile.d，交互式登录 shell 会用到 */
    private static void ensureProfilePrompt(File root) {
        File profileDir = new File(root, "etc/profile.d");
        if (!profileDir.exists()) {
            profileDir.mkdirs();
        }
        String prompt = "PS1='WSM \\[\\e[1;36m\\]\\t \\[\\e[1;32m\\]$? \\[\\e[1;34m\\]\\w \\[\\e[1;31m\\]\\$\\[\\e[0m\\] '\n";
        writeFile(new File(profileDir, "wsm_prompt.sh"), prompt);
        // 升级后清掉旧前缀（DFM）的脚本，避免两个 profile 同时生效
        File legacy = new File(profileDir, "dfm_prompt.sh");
        if (legacy.isFile()) {
            legacy.delete();
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try {
            byte[] buffer = new byte[64 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    private static String findRootfsAsset(Context context, String abi) {
        String[] candidates = {
                "alpine/" + abi + "/rootfs.tar.gz",
                "alpine/" + abi + "/rootfs.tar"
        };
        for (String name : candidates) {
            if (hasAsset(context, name)) {
                return name;
            }
        }
        return null;
    }

    private static boolean hasAsset(Context context, String path) {
        InputStream in = null;
        try {
            in = context.getAssets().open(path);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            closeQuietly(in);
        }
    }

    private static boolean extractRootfs(Context context, File root, String assetName) {
        boolean gzip = assetName.endsWith(".gz");
        File target = new File(context.getCacheDir(), "alpine-rootfs.tar" + (gzip ? ".gz" : ""));
        InputStream in = null;
        OutputStream out = null;
        try {
            in = context.getAssets().open(assetName);
            out = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
        } catch (IOException e) {
            return false;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }

        boolean ok = false;
        try {
            ok = runTar(root, target, gzip);
            if (!ok) {
                ok = runTar(root, target, !gzip);
            }
        } finally {
            target.delete();
        }
        return ok;
    }

    private static boolean runTar(File root, File archive, boolean gzip) {
        String flag = gzip ? "-xzf" : "-xf";
        String shellCommand = "cd '" + root.getAbsolutePath() + "' && tar " + flag + " '"
                + archive.getAbsolutePath() + "'";
        try {
            Process process = new ProcessBuilder("/system/bin/sh", "-c", shellCommand)
                    .redirectErrorStream(true)
                    .start();
            byte[] buffer = new byte[8 * 1024];
            while (process.getInputStream().read(buffer) != -1) {
                // 丢弃 tar 输出
            }
            return process.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void writeResolvConf(File root) {
        File resolvConf = new File(root, "etc/resolv.conf");
        writeFile(resolvConf, "nameserver 223.5.5.5\nnameserver 119.29.29.29\n");
    }

    /** 解析配置缺失时补上（否则 apk add 无法联网） */
    private static void ensureResolvConf(File root) {
        File resolvConf = new File(root, "etc/resolv.conf");
        String current = readFileContent(resolvConf).trim();
        if (current.isEmpty()) {
            writeResolvConf(root);
        }
    }

    /**
     * 按用户在「Alpine 工具与镜像源」里选择的镜像重写 /etc/apk/repositories。
     * 默认阿里云（模拟器实测清华 TUNA 的 apk 索引会 Permission denied）；切换后新开的会话/工具箱安装会使用新源（旧会话重启后生效）。
     */
    private static void ensureAlpineRepos(File root, String mirrorId) {
        AlpineMirrors.writeRepos(root, mirrorId);
    }

    private static String readFileContent(File file) {
        if (file == null || !file.isFile()) {
            return "";
        }
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (IOException e) {
            return "";
        } finally {
            closeQuietly(in);
        }
    }

    private static void writeFile(File file, String content) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            out.write(content.getBytes("UTF-8"));
        } catch (IOException ignored) {
        } finally {
            closeQuietly(out);
        }
    }

    private static String readFirstLineOrEmpty(File file) {
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(in, "UTF-8"));
            String line = reader.readLine();
            if (line != null) {
                return line.trim();
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(in);
        }
        return "";
    }

    public static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
            }
        }
    }
}
