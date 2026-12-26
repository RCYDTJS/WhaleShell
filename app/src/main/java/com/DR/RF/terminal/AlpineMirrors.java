package com.DR.RF.terminal;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;

/**
 * Alpine apk 软件源（镜像）管理。
 *
 * 镜像选择保存在 settings 的 alpine_mirror；默认阿里云（清华 TUNA 作备用）。
 * 每次 AlpineRuntime.prepare 都会按当前选择重写 /etc/apk/repositories，
 * 所以切换镜像后新开的终端 / AI 命令 / 工具箱安装立即使用新源。
 */
public final class AlpineMirrors {

    public static final String PREF_KEY = "alpine_mirror";
    public static final String DEFAULT_ID = "aliyun";

    /** 与 IDS 一一对应；第一个是默认项。 */
    private static final String[] IDS = {"aliyun", "tuna", "ustc", "official"};
    private static final String[] NAMES = {
            "阿里云（默认，推荐）",
            "清华 TUNA（备用）",
            "中科大 USTC",
            "Alpine 官方（海外）"
    };
    private static final String[] BASES = {
            "https://mirrors.aliyun.com/alpine",
            "https://mirrors.tuna.tsinghua.edu.cn/alpine",
            "https://mirrors.ustc.edu.cn/alpine",
            "https://dl-cdn.alpinelinux.org/alpine"
    };
    private static final String FALLBACK_BRANCH = "v3.20";

    private AlpineMirrors() {
    }

    public static String[] ids() {
        return IDS.clone();
    }

    public static String[] names() {
        return NAMES.clone();
    }

    public static String nameOf(String id) {
        String normalized = normalize(id);
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(normalized)) {
                return NAMES[i];
            }
        }
        return NAMES[0];
    }

    /** 未知/空的镜像 ID 一律回退到阿里云（默认）。 */
    public static String normalize(String id) {
        if (id != null) {
            String trimmed = id.trim().toLowerCase();
            for (String candidate : IDS) {
                if (candidate.equals(trimmed)) {
                    return candidate;
                }
            }
        }
        return DEFAULT_ID;
    }

    /** 当前保存的镜像 ID（纯读取；不访问网络）。 */
    public static String getId(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        return normalize(prefs.getString(PREF_KEY, DEFAULT_ID));
    }

    public static void setId(Context context, String id) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString(PREF_KEY, normalize(id)).apply();
    }

    public static String baseUrl(String id) {
        String normalized = normalize(id);
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(normalized)) {
                return BASES[i];
            }
        }
        return BASES[0];
    }

    /** Alpine 版本号（如 "3.20.3"）→ 仓库分支（"v3.20"）；解析失败回退 v3.20。 */
    public static String branchFromVersion(String version) {
        if (version != null) {
            String trimmed = version.trim();
            if (!trimmed.isEmpty()) {
                String[] parts = trimmed.split("\\.");
                if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                    return "v" + parts[0] + "." + parts[1];
                }
            }
        }
        return FALLBACK_BRANCH;
    }

    public static String branchForRoot(File root) {
        return branchFromVersion(readFirstLine(new File(root, "etc/alpine-release")));
    }

    public static String reposContent(String branch, String id) {
        String base = baseUrl(id) + "/" + branch;
        return base + "/main\n" + base + "/community\n";
    }

    /**
     * 按所选镜像覆盖 rootfs 的 /etc/apk/repositories。
     * 返回 true 表示写入成功；失败不抛异常（由后续 apk 命令的输出体现）。
     */
    public static boolean writeRepos(File root, String id) {
        if (root == null) {
            return false;
        }
        try {
            String content = reposContent(branchForRoot(root), id);
            File apkDir = new File(root, "etc/apk");
            if (!apkDir.exists() && !apkDir.mkdirs()) {
                return false;
            }
            FileOutputStream stream = null;
            try {
                stream = new FileOutputStream(new File(apkDir, "repositories"));
                stream.write(content.getBytes("UTF-8"));
                stream.flush();
                return true;
            } catch (IOException e) {
                return false;
            } finally {
                if (stream != null) {
                    try {
                        stream.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static String readFirstLine(File file) {
        if (file == null || !file.isFile()) {
            return "";
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(file));
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (IOException e) {
            return "";
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
