package com.DR.RF.filelogic;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 文件 / 文件夹详情与 SHA-256 校验（0.1.17.0，纯 Java，可在 JVM 上单测）。
 *
 * <p>文件：大小、修改时间、类型分类、SHA-256。文件夹：递归统计文件数、子文件夹数与总大小
 * （受权限限制的目录会跳过；达到 10 万项上限会标记 truncated）。</p>
 */
public final class FileInspector {

    public static final int MAX_SCAN_ENTRIES = 100000;

    public static final String CAT_IMAGE = "图片";
    public static final String CAT_VIDEO = "视频";
    public static final String CAT_AUDIO = "音频";
    public static final String CAT_DOC = "文档";
    public static final String CAT_ARCHIVE = "压缩包";
    public static final String CAT_APK = "安装包";
    public static final String CAT_OTHER = "其他";

    /** 固定顺序，供存储分析 / 详情展示使用。 */
    public static final String[] CATEGORIES = {
            CAT_IMAGE, CAT_VIDEO, CAT_AUDIO, CAT_DOC, CAT_ARCHIVE, CAT_APK, CAT_OTHER
    };

    private FileInspector() {
    }

    public static final class Info {
        public File file;
        public boolean directory;
        public long size;
        public long lastModified;
        public long fileCount;
        public long dirCount;
        /** 递归统计是否因条目过多 / 不可读而提前停止 */
        public boolean truncated;
        /** 仅文件：SHA-256（小写十六进制）；未计算或读取失败为 null */
        public String sha256;
        /** 文件类型分类（图片/视频/…）；文件夹为「文件夹」 */
        public String category;
    }

    /**
     * 读取详情。
     *
     * @param includeHash 文件是否计算 SHA-256（文件夹忽略）
     * @return 文件不存在返回 null；其余不会抛异常（读不了的部分跳过）
     */
    public static Info inspect(File file, boolean includeHash) {
        if (file == null || !file.exists()) {
            return null;
        }
        Info info = new Info();
        info.file = file;
        info.lastModified = file.lastModified();
        info.directory = file.isDirectory();
        if (info.directory) {
            info.category = "文件夹";
            Set<String> visited = new HashSet<String>();
            int[] entries = new int[]{0};
            walk(file, info, visited, entries);
            info.truncated = entries[0] >= MAX_SCAN_ENTRIES;
        } else {
            info.size = file.length();
            info.fileCount = 1;
            info.category = categoryOf(file.getName());
            if (includeHash) {
                try {
                    info.sha256 = sha256(file);
                } catch (Exception ignored) {
                    info.sha256 = null;
                }
            }
        }
        return info;
    }

    private static void walk(File dir, Info info, Set<String> visited, int[] entries) {
        if (entries[0] >= MAX_SCAN_ENTRIES) {
            info.truncated = true;
            return;
        }
        String key;
        try {
            key = dir.getCanonicalPath();
        } catch (IOException e) {
            key = dir.getAbsolutePath();
        }
        if (!visited.add(key)) {
            return;
        }
        File[] children;
        try {
            children = dir.listFiles();
        } catch (SecurityException e) {
            children = null;
        }
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (entries[0]++ >= MAX_SCAN_ENTRIES) {
                info.truncated = true;
                return;
            }
            try {
                if (child.isDirectory()) {
                    info.dirCount++;
                    walk(child, info, visited, entries);
                    if (info.truncated) {
                        return;
                    }
                } else if (child.isFile()) {
                    info.fileCount++;
                    info.size += child.length();
                }
            } catch (SecurityException ignored) {
            }
        }
    }

    /** 流式计算 SHA-256，返回小写十六进制。 */
    public static String sha256(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IOException("当前系统不支持 SHA-256");
        }
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                digest.update(buffer, 0, n);
            }
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
        return toHex(digest.digest());
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** 按扩展名分类（小写；不带点）；未知归入「其他」。 */
    public static String categoryOf(String name) {
        String ext = FileSort.extension(name);
        switch (ext) {
            case "jpg": case "jpeg": case "png": case "gif": case "webp":
            case "bmp": case "heic": case "heif": case "avif": case "svg": case "ico":
                return CAT_IMAGE;
            case "mp4": case "mkv": case "avi": case "mov": case "webm":
            case "3gp": case "flv": case "m4v": case "ts":
                return CAT_VIDEO;
            case "mp3": case "wav": case "flac": case "aac": case "ogg":
            case "m4a": case "amr": case "wma": case "opus":
                return CAT_AUDIO;
            case "txt": case "md": case "pdf": case "doc": case "docx":
            case "xls": case "xlsx": case "ppt": case "pptx": case "csv":
            case "json": case "xml": case "html": case "htm": case "epub":
            case "log": case "ini": case "conf": case "yml": case "yaml":
            case "java": case "kt": case "py": case "js":
            case "css": case "sh": case "c": case "cpp": case "h":
                return CAT_DOC;
            case "zip": case "rar": case "7z": case "tar": case "gz":
            case "bz2": case "xz": case "tgz": case "tbz2": case "jar":
                return CAT_ARCHIVE;
            case "apk": case "apks": case "xapk": case "aab":
                return CAT_APK;
            default:
                return CAT_OTHER;
        }
    }

    /** 供详情弹窗 / AI 工具共用的中文说明。 */
    public static String describe(Info info) {
        if (info == null) {
            return "文件不存在。";
        }
        File file = info.file;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("名称：").append(file.getName()).append('\n');
        sb.append("路径：").append(file.getAbsolutePath()).append('\n');
        sb.append("类型：").append(info.directory ? "文件夹" : info.category + "文件").append('\n');
        if (info.directory) {
            sb.append("总大小：").append(humanSize(info.size)).append("（").append(info.size).append(" 字节，递归统计）\n");
            sb.append("包含：").append(info.fileCount).append(" 个文件 · ").append(info.dirCount).append(" 个子文件夹\n");
            if (info.truncated) {
                sb.append("注：目录内容过多或部分无权限，统计可能不完整。\n");
            }
        } else {
            sb.append("大小：").append(humanSize(info.size)).append("（").append(info.size).append(" 字节）\n");
        }
        sb.append("修改时间：").append(fmt.format(new Date(info.lastModified))).append('\n');
        if (!info.directory) {
            if (info.sha256 != null) {
                sb.append("SHA-256：").append(info.sha256).append('\n');
            } else {
                sb.append("SHA-256：未计算\n");
            }
        }
        return sb.toString().trim();
    }

    /** 1024 进制，例如 "512 B" / "1.5 KB" / "2.0 MB" / "1.00 GB"。 */
    public static String humanSize(long bytes) {
        if (bytes < 0) {
            return "0 B";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }
}
