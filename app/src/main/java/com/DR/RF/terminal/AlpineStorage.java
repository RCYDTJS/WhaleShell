package com.DR.RF.terminal;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.File;

/**
 * 手机存储与 Alpine 的互通设置。
 *
 * 挂载模式保存在 settings 的 alpine_sdcard_mode：rw（默认）/ ro / off。
 * 修改后需要重启终端会话（或新开 AI 命令会话）才生效。
 */
public final class AlpineStorage {

    public static final String MODE_RW = "rw";
    public static final String MODE_RO = "ro";
    public static final String MODE_OFF = "off";
    public static final String PREF_KEY = "alpine_sdcard_mode";

    private AlpineStorage() {
    }

    public static String normalizeMode(String raw) {
        if (raw == null) {
            return MODE_RW;
        }
        String mode = raw.trim().toLowerCase();
        if (MODE_RO.equals(mode) || MODE_OFF.equals(mode)) {
            return mode;
        }
        return MODE_RW;
    }

    public static String getMode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        return normalizeMode(prefs.getString(PREF_KEY, MODE_RW));
    }

    public static void setMode(Context context, String mode) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString(PREF_KEY, normalizeMode(mode)).apply();
    }

    public static boolean isMounted(String mode) {
        return !MODE_OFF.equals(normalizeMode(mode));
    }

    public static boolean isReadOnly(String mode) {
        return MODE_RO.equals(normalizeMode(mode));
    }

    /** 给设置列表用的短标签 */
    public static String shortLabel(String mode) {
        String m = normalizeMode(mode);
        if (MODE_RO.equals(m)) {
            return "只读";
        }
        if (MODE_OFF.equals(m)) {
            return "关闭";
        }
        return "读写";
    }

    /** 给提示文字用的完整说明 */
    public static String describe(String mode) {
        String m = normalizeMode(mode);
        if (MODE_RO.equals(m)) {
            return "只读挂载（Landlock 强制，不可写）";
        }
        if (MODE_OFF.equals(m)) {
            return "不挂载（涉及存储的命令走系统 Shell）";
        }
        return "读写挂载";
    }

    /** 手机存储根（Android 主用户外部存储）。 */
    public static File getExternalRoot() {
        return new File(AlpinePathRouter.HOST_ROOT);
    }

    /**
     * 在 rootfs 里准备 /mnt/sdcard 以及 /sdcard、/storage/emulated/0、/storage/self/primary 的软链接。
     * 只在 prepare 时调用（需要重启会话生效）。失败不抛异常，由实际访问结果体现。
     */
    public static void ensureGuestLayout(File root, String mode) {
        if (root == null) {
            return;
        }
        boolean mounted = isMounted(mode);
        try {
            File mnt = new File(root, "mnt/sdcard");
            if (!mnt.exists()) {
                mnt.mkdirs();
            }
            if (!mounted) {
                removeSymlink(new File(root, "sdcard"));
                removeSymlink(new File(root, "storage/emulated/0"));
                removeSymlink(new File(root, "storage/self/primary"));
                return;
            }
            new File(root, "storage/emulated").mkdirs();
            new File(root, "storage/self").mkdirs();
            createOrReplaceSymlink(AlpinePathRouter.GUEST_ROOT, new File(root, "sdcard"));
            createOrReplaceSymlink(AlpinePathRouter.GUEST_ROOT, new File(root, "storage/emulated/0"));
            createOrReplaceSymlink(AlpinePathRouter.GUEST_ROOT, new File(root, "storage/self/primary"));
        } catch (Exception ignored) {
        }
    }

    private static boolean isSymlink(File file) {
        try {
            StructStat stat = Os.lstat(file.getAbsolutePath());
            return (stat.st_mode & OsConstants.S_IFMT) == OsConstants.S_IFLNK;
        } catch (Exception e) {
            return false;
        }
    }

    private static void removeSymlink(File link) {
        try {
            if (isSymlink(link)) {
                link.delete();
            }
        } catch (Exception ignored) {
        }
    }

    private static void createOrReplaceSymlink(String target, File link) {
        try {
            File parent = link.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            if (isSymlink(link)) {
                try {
                    if (target.equals(Os.readlink(link.getAbsolutePath()))) {
                        return;
                    }
                } catch (Exception ignored) {
                }
                link.delete();
            } else if (link.exists()) {
                // 不覆盖真实的文件/目录（正常 rootfs 里不会出现同名实体）
                return;
            }
            Os.symlink(target, link.getAbsolutePath());
        } catch (Exception ignored) {
        }
    }

    /**
     * Landlock 只读模式下允许写入的路径（冒号分隔）：
     * 应用自己的数据目录（rootfs / home / cache / proot-tmp）。手机存储不在其中。
     */
    public static String buildLandlockRwPaths(Context context) {
        StringBuilder sb = new StringBuilder();
        File dataDir = context.getFilesDir().getParentFile();
        if (dataDir != null) {
            appendPath(sb, dataDir.getAbsolutePath());
        }
        File pkgDir = new File("/data/data/" + context.getPackageName());
        if (pkgDir.exists()) {
            appendPath(sb, pkgDir.getAbsolutePath());
        }
        return sb.toString();
    }

    private static void appendPath(StringBuilder sb, String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(':');
        }
        sb.append(path);
    }
}
