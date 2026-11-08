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
import java.util.HashMap;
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

    /** 是否支持该 ABI（APK 里带了该 ABI 的 proot 库） */
    public static boolean isAbiSupported(Context context, String abi) {
        File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
        return new File(nativeDir, "libproot.so").isFile() && nativeDir.getName().equals(abi);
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
                return null;
            }
            String abi = resolveAbi(context, progress);
            if (abi == null) {
                return null;
            }

            File baseDir = getBaseDir(context);
            File root = getRootfsDir(context);
            File home = getHomeDir(context);
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                return null;
            }
            if (!home.exists() && !home.mkdirs()) {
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
                    return null;
                }
                String assetName = findRootfsAsset(context, abi);
                if (assetName == null) {
                    return null;
                }
                boolean ok = extractRootfs(context, root, assetName);
                if (!ok) {
                    progress.onProgress("Alpine 解压失败");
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

            File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
            File proot = new File(nativeDir, "libproot.so");
            File loader = new File(nativeDir, "libproot-loader.so");
            if (!proot.isFile() || !loader.isFile()) {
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
                return null;
            }
            copyRuntimeLibs(nativeDir, libDir);
            ensureProfilePrompt(root);

            Map<String, String> env = new HashMap<>();
            env.put("PROOT_LOADER", loader.getAbsolutePath());
            env.put("PROOT_TMP_DIR", prootTmp.getAbsolutePath());

            // 注意：/dev/pts 在部分兼容层（如鸿蒙卓易通）不可 bind，这里不再绑定
            String[] prootArgs = new String[]{
                    "--kill-on-exit",
                    "--link2symlink",
                    "-0",
                    "-r", root.getAbsolutePath(),
                    "-b", "/dev",
                    "-b", "/proc",
                    "-b", "/sys",
                    "-b", home.getAbsolutePath() + ":/home",
                    "-w", "/home",
                    "/usr/bin/env", "-i",
                    "HOME=/home",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                    "TERM=xterm-256color",
                    "LANG=C.UTF-8",
                    "PS1=DFM \\[\\e[1;36m\\]\\t \\[\\e[1;32m\\]$? \\[\\e[1;34m\\]\\w \\[\\e[1;31m\\]\\$\\[\\e[0m\\] ",
                    "/bin/sh", "-l"
            };

            String version = readFirstLineOrEmpty(release);
            if (version.isEmpty()) {
                version = "?";
            }
            return new ExecSpec(proot.getAbsolutePath(), prootArgs, env, abi,
                    "Alpine Linux " + version + " (" + abi + " · proot)", root, home);
        } catch (Exception e) {
            return null;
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
        String prompt = "PS1='DFM \\[\\e[1;36m\\]\\t \\[\\e[1;32m\\]$? \\[\\e[1;34m\\]\\w \\[\\e[1;31m\\]\\$\\[\\e[0m\\] '\n";
        writeFile(new File(profileDir, "dfm_prompt.sh"), prompt);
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
        writeFile(resolvConf, "nameserver 223.5.5.5\nnameserver 8.8.8.8\n");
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
