package com.DR.RF.filelogic;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 0.1.26.4：把已安装应用的 APK 提取到 /storage/emulated/0/WhaleShell/apks。
 *
 * 不需要列出 /data/app（普通应用做不到，目录是 0711）：
 * 系统通过 PackageManager 告诉我们每个应用的 sourceDir 精确路径，知道路径就能读取 APK 文件。
 * 拆分安装的应用还会把 split APK 一并复制到同目录（xxx.split.1.apk ...）。
 */
public final class ApkExtractor {

    public static final String OUTPUT_SUBDIR = "WhaleShell/apks";

    public static final class Result {
        public final boolean ok;
        public final String error;
        /** 主 APK 的完整路径；失败时为空串。 */
        public final String path;
        public final long bytes;
        public final String directory;
        public final int splitCount;
        public final int splitFailures;

        private Result(boolean ok, String error, String path, long bytes, String directory,
                       int splitCount, int splitFailures) {
            this.ok = ok;
            this.error = error == null ? "" : error;
            this.path = path == null ? "" : path;
            this.bytes = bytes;
            this.directory = directory == null ? "" : directory;
            this.splitCount = splitCount;
            this.splitFailures = splitFailures;
        }

        static Result fail(String error) {
            return new Result(false, error, "", 0L, "", 0, 0);
        }
    }

    private ApkExtractor() {
    }

    /** 输出目录：外部存储根下的 WhaleShell/apks。 */
    public static File outputDir(File externalStorageRoot) {
        return new File(externalStorageRoot, OUTPUT_SUBDIR);
    }

    /**
     * 由应用名 / 版本 / 包名生成安全的文件名前缀（不含 .apk）。
     * 例如 "WhaleShell Managet" + "0.1.26.4" -> "WhaleShell_Managet_0.1.26.4"。
     */
    public static String safeBaseName(String label, String version, String packageName) {
        String base = label == null ? "" : label.trim();
        if (base.isEmpty()) {
            base = packageName == null ? "" : packageName.trim();
        }
        if (base.isEmpty()) {
            base = "app";
        }
        String ver = version == null ? "" : version.trim();
        if (!ver.isEmpty()) {
            base = base + "_" + ver;
        }
        StringBuilder sb = new StringBuilder(base.length());
        boolean lastUnderscore = false;
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            boolean bad = c < 0x20 || c == 0x7f || "/\\:*?\"<>|".indexOf(c) >= 0;
            if (bad || Character.isWhitespace(c)) {
                if (!lastUnderscore) {
                    sb.append('_');
                    lastUnderscore = true;
                }
            } else {
                sb.append(c);
                lastUnderscore = c == '_';
            }
        }
        String out = sb.toString();
        // 去掉开头/结尾的点、下划线、空格，避免隐藏文件或 Windows 非法结尾
        int start = 0;
        int end = out.length();
        while (start < end && (out.charAt(start) == '.' || out.charAt(start) == '_'
                || out.charAt(start) == ' ')) {
            start++;
        }
        while (end > start && (out.charAt(end - 1) == '.' || out.charAt(end - 1) == '_'
                || out.charAt(end - 1) == ' ')) {
            end--;
        }
        out = out.substring(start, end);
        if (out.length() > 80) {
            out = out.substring(0, 80);
        }
        return out.isEmpty() ? "app" : out;
    }

    /** 在 outDir 里找一个还没被占用的 "<base>.apk" / "<base> (2).apk" ... 文件。 */
    private static File uniqueApk(File outDir, String base) {
        File f = new File(outDir, base + ".apk");
        int n = 2;
        while (f.exists()) {
            f = new File(outDir, base + " (" + n + ").apk");
            n++;
        }
        return f;
    }

    private static String stem(String fileName) {
        return fileName.endsWith(".apk") ? fileName.substring(0, fileName.length() - 4) : fileName;
    }

    /**
     * 纯文件逻辑：把 sourceApk 复制到 outDir，文件名由 label/version/packageName 生成；
     * 同目录已有同名文件时追加 " (2)" 等，不覆盖。
     * splitApks 非空时，依次复制到同目录，命名为 "<主文件名前缀>.split.N.apk"。
     * 出错时不会留下半截目标文件，也不会覆盖已有 APK。
     */
    public static Result extract(File sourceApk, File[] splitApks, File outDir,
                                 String label, String version, String packageName) {
        if (sourceApk == null || !sourceApk.isFile()) {
            return Result.fail("找不到这个应用的 APK（系统没有提供可读的文件路径）");
        }
        if (!sourceApk.canRead()) {
            return Result.fail("系统不允许读取这个应用的 APK：" + sourceApk.getAbsolutePath());
        }
        if (outDir == null) {
            return Result.fail("APK 输出目录不可用");
        }
        if (!outDir.exists() && !outDir.mkdirs() && !outDir.isDirectory()) {
            return Result.fail("无法创建 APK 输出目录：" + outDir.getAbsolutePath()
                    + "（请确认已授予「所有文件访问权限」）");
        }
        if (!outDir.isDirectory()) {
            return Result.fail("APK 输出路径不是文件夹：" + outDir.getAbsolutePath());
        }
        File dest = uniqueApk(outDir, safeBaseName(label, version, packageName));
        File part = new File(outDir, dest.getName() + ".part");
        long copied = copyFile(sourceApk, part);
        if (copied < 0) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return Result.fail("复制 APK 失败，请检查存储空间与权限");
        }
        if (!part.renameTo(dest)) {
            // 某些文件系统不支持 rename 覆盖已有文件；这里目标本来就不存在
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return Result.fail("保存 APK 失败（无法写入 " + outDir.getAbsolutePath() + "）");
        }
        String baseStem = stem(dest.getName());
        int splitCount = 0;
        int splitFailures = 0;
        if (splitApks != null) {
            int index = 1;
            for (File split : splitApks) {
                if (split == null || !split.isFile() || !split.canRead()) {
                    splitFailures++;
                    continue;
                }
                File splitDest = new File(outDir, baseStem + ".split." + index + ".apk");
                File splitPart = new File(outDir, splitDest.getName() + ".part");
                long n = copyFile(split, splitPart);
                if (n < 0 || !splitPart.renameTo(splitDest)) {
                    //noinspection ResultOfMethodCallIgnored
                    splitPart.delete();
                    splitFailures++;
                } else {
                    splitCount++;
                }
                index++;
            }
        }
        return new Result(true, "", dest.getAbsolutePath(), copied, outDir.getAbsolutePath(),
                splitCount, splitFailures);
    }

    /** 复制到 part 文件；成功返回字节数，失败返回 -1。调用方负责清理 part。 */
    private static long copyFile(File src, File dst) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            out.flush();
            return total;
        } catch (IOException e) {
            return -1;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * 从系统 PackageManager 取应用的真实 APK 路径（必要时退回 AppTools 的 pm path / root 路径），
     * 再复制到外部存储的 WhaleShell/apks。耗时操作，请在后台线程调用。
     */
    public static Result extractInstalledApp(Context context, String packageName,
                                              String label, String version) {
        File outDir = outputDir(Environment.getExternalStorageDirectory());
        File source = null;
        List<File> splits = new ArrayList<>();
        PackageManager pm = context.getPackageManager();
        try {
            ApplicationInfo ai = pm.getApplicationInfo(packageName, 0);
            File f = readableFile(ai.sourceDir);
            if (f == null) {
                f = readableFile(ai.publicSourceDir);
            }
            source = f;
            addSplits(splits, ai.splitSourceDirs);
            addSplits(splits, ai.splitPublicSourceDirs);
        } catch (Exception ignored) {
        }
        if (source == null) {
            // 部分容器里 PackageManager 不给路径，AppTools 会用 `pm path` 补一次
            try {
                AppTools.AppDetails d = AppTools.getAppInfo(context, packageName);
                if (d != null && d.apkPath != null) {
                    source = readableFile(d.apkPath);
                }
            } catch (Exception ignored) {
            }
        }
        if (source == null) {
            return Result.fail("系统没有提供这个应用的 APK 路径（可能是拆分安装或容器限制）");
        }
        // 去掉与 base 重复的 split
        List<File> extra = new ArrayList<>();
        for (File s : splits) {
            if (s.equals(source)) {
                continue;
            }
            boolean dup = false;
            for (File e : extra) {
                if (e.equals(s)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                extra.add(s);
            }
        }
        return extract(source, extra.toArray(new File[0]), outDir, label, version, packageName);
    }

    private static File readableFile(String path) {
        if (path == null || path.trim().isEmpty()) {
            return null;
        }
        File f = new File(path.trim());
        return (f.isFile() && f.canRead()) ? f : null;
    }

    private static void addSplits(List<File> out, String[] paths) {
        if (paths == null) {
            return;
        }
        for (String p : paths) {
            File f = readableFile(p);
            if (f != null) {
                out.add(f);
            }
        }
    }
}
