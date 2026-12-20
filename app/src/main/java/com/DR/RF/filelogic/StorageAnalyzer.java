package com.DR.RF.filelogic;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 存储空间分析（0.1.17.0，纯 Java，无 Android 依赖，可在 JVM 上单测）。
 *
 * <p>递归统计 root 下的文件数、子目录数、总字节数以及七类文件的占用大小；
 * 同时给出最大的 topN 个文件（仅文件、仅大小 &gt; 0）与占空间最大的 topN 个
 * 一级子目录。扫描受 {@link #MAX_ENTRIES} 与 {@link #MAX_TIME_MS} 限制，
 * 超限时提前停止并置 {@code truncated = true}，返回已经统计到的部分结果；
 * 监听器要求取消时置 {@code cancelled = true} 并返回部分结果。</p>
 *
 * <p>约定：</p>
 * <ul>
 *   <li>{@code dirCount} 只统计 root 之下的子目录，不包含 root 自身；</li>
 *   <li>{@code fileCount} / {@code totalBytes} / {@code categoryBytes} 只统计文件
 *       （0 字节文件计入文件数与对应分类，但不进入 largestFiles）；</li>
 *   <li>{@code largestDirectories} 只包含 root 的直接子目录（空目录也会以
 *       0 字节列入），递归累计其下所有文件的大小与数量；</li>
 *   <li>无权限、不可列出或读取失败的子项直接跳过，不抛异常；</li>
 *   <li>符号链接 / 目录联接按规范路径去重，不会陷入环。</li>
 * </ul>
 */
public final class StorageAnalyzer {

    public static final int MAX_ENTRIES = 120000;
    public static final long MAX_TIME_MS = 25000L;

    public static final String CAT_IMAGE = "图片";
    public static final String CAT_VIDEO = "视频";
    public static final String CAT_AUDIO = "音频";
    public static final String CAT_DOC = "文档";
    public static final String CAT_ARCHIVE = "压缩包";
    public static final String CAT_APK = "安装包";
    public static final String CAT_OTHER = "其他";

    /** 固定顺序：图片、视频、音频、文档、压缩包、安装包、其他。 */
    public static final String[] CATEGORIES = {
            CAT_IMAGE, CAT_VIDEO, CAT_AUDIO, CAT_DOC, CAT_ARCHIVE, CAT_APK, CAT_OTHER
    };

    private static final int TOP_N_MAX = 100;
    private static final long PROGRESS_INTERVAL_MS = 200L;
    private static final int PROGRESS_ENTRY_STEP = 200;

    private StorageAnalyzer() {
    }

    /** 某个目录（通常是 root 的一级子目录）递归累计的大小与文件数。 */
    public static final class DirSize {
        public final File dir;
        public final long bytes;
        public final long fileCount;

        public DirSize(File dir, long bytes, long fileCount) {
            this.dir = dir;
            this.bytes = bytes;
            this.fileCount = fileCount;
        }
    }

    /** 一次存储分析的结果。所有集合字段都非 null（取消 / 空目录时为空集合）。 */
    public static final class Result {
        public File root;
        public long totalBytes;
        public int fileCount;
        public int dirCount;
        /** LinkedHashMap，按固定顺序包含全部 7 个分类（没有文件的分类为 0）。 */
        public Map<String, Long> categoryBytes;
        /** 按大小降序（大小相同按绝对路径升序），最多 topN 个，仅包含大小 &gt; 0 的文件。 */
        public List<File> largestFiles;
        /** root 的一级子目录按占用大小降序（相同则按绝对路径升序），最多 topN 个。 */
        public List<DirSize> largestDirectories;
        public boolean truncated;
        public boolean cancelled;
        public long elapsedMs;

        public Result() {
            this.categoryBytes = new LinkedHashMap<String, Long>();
            for (String cat : CATEGORIES) {
                this.categoryBytes.put(cat, 0L);
            }
            this.largestFiles = new ArrayList<File>();
            this.largestDirectories = new ArrayList<DirSize>();
        }
    }

    /**
     * 分析 root 的存储占用。
     *
     * @param root       要分析的目录
     * @param topN       最大文件 / 最大一级子目录的数量，自动收敛到 1..100
     * @param excludeDir 可为 null；该目录及其整棵子树会被跳过（按规范路径比较）
     * @param listener   可为 null；进度回调与取消检查
     * @return root 为 null、不是目录或无法列出时返回 null；否则返回结果（可能为部分结果）
     */
    public static Result analyze(File root, int topN, File excludeDir, ScanListener listener) {
        long start = System.currentTimeMillis();
        if (root == null) {
            return null;
        }
        boolean rootIsDir;
        try {
            rootIsDir = root.isDirectory();
        } catch (SecurityException e) {
            return null;
        }
        if (!rootIsDir) {
            return null;
        }
        File[] rootChildren;
        try {
            rootChildren = root.listFiles();
        } catch (SecurityException e) {
            return null;
        }
        if (rootChildren == null) {
            // 不可列出（无权限 / 已删除 / IO 错误）
            return null;
        }

        final int limit = clampTopN(topN);

        final Result result = new Result();
        result.root = root;

        final String rootKey = pathKey(root);
        final String excludeKey = excludeDir == null ? null : pathKey(excludeDir);
        if (excludeKey != null && isExcluded(rootKey, excludeKey)) {
            result.elapsedMs = System.currentTimeMillis() - start;
            return result;
        }

        final Set<String> visited = new HashSet<String>();
        visited.add(rootKey);

        // 最大文件的小顶堆：堆顶是当前 topN 里“最差”的文件（最小，或同大小里路径最大）。
        final PriorityQueue<SizedFile> topFiles =
                new PriorityQueue<SizedFile>(Math.min(limit, 16) + 1, FILE_HEAP_ORDER);
        final List<TopDir> topDirs = new ArrayList<TopDir>();
        final List<Frame> stack = new ArrayList<Frame>();
        stack.add(new Frame(rootChildren, -1));

        long totalBytes = 0L;
        int fileCount = 0;
        int dirCount = 0;
        int entries = 0;
        long lastProgressAt = start;
        int lastProgressEntries = 0;

        notifyProgress(listener, progressMessage(0, 0L));

        while (!stack.isEmpty() && !result.truncated && !result.cancelled) {
            Frame frame = stack.get(stack.size() - 1);
            if (frame.index >= frame.children.length) {
                stack.remove(stack.size() - 1);
                continue;
            }
            long now = System.currentTimeMillis();
            if (now - start >= MAX_TIME_MS) {
                result.truncated = true;
                break;
            }
            if (isCancelled(listener)) {
                result.cancelled = true;
                break;
            }
            if (entries >= MAX_ENTRIES) {
                result.truncated = true;
                break;
            }
            File child = frame.children[frame.index++];
            if (child == null) {
                continue;
            }

            boolean childIsDir = false;
            boolean childIsFile = false;
            try {
                childIsDir = child.isDirectory();
                if (!childIsDir) {
                    childIsFile = child.isFile();
                }
            } catch (SecurityException e) {
                continue;
            }
            if (!childIsDir && !childIsFile) {
                // 断链、设备文件、已消失的条目等
                continue;
            }

            String childKey = null;
            if (childIsDir || excludeKey != null) {
                childKey = pathKey(child);
            }
            if (excludeKey != null && isExcluded(childKey, excludeKey)) {
                continue;
            }
            entries++;

            if (childIsDir) {
                if (!visited.add(childKey)) {
                    // 符号链接环或已访问过的目录：跳过整棵子树，避免重复计数与死循环。
                    continue;
                }
                dirCount++;
                int topIdx = frame.topIdx;
                if (topIdx < 0) {
                    // root 的直接子目录：建立该一级目录的累计器。
                    topIdx = topDirs.size();
                    topDirs.add(new TopDir(child));
                }
                File[] grandChildren;
                try {
                    grandChildren = child.listFiles();
                } catch (SecurityException e) {
                    grandChildren = null;
                }
                if (grandChildren == null) {
                    // 无法列出：目录本身已计数，其内容跳过。
                    continue;
                }
                stack.add(new Frame(grandChildren, topIdx));
            } else {
                long len;
                try {
                    len = child.length();
                } catch (SecurityException e) {
                    len = -1L;
                }
                if (len < 0L) {
                    len = 0L;
                }
                fileCount++;
                totalBytes += len;

                String category = categoryOf(child.getName());
                Long old = result.categoryBytes.get(category);
                result.categoryBytes.put(category, (old == null ? 0L : old.longValue()) + len);

                if (frame.topIdx >= 0) {
                    TopDir td = topDirs.get(frame.topIdx);
                    td.bytes += len;
                    td.fileCount++;
                }

                if (len > 0L) {
                    String path = child.getAbsolutePath();
                    if (topFiles.size() < limit) {
                        topFiles.add(new SizedFile(child, len, path));
                    } else {
                        SizedFile worst = topFiles.peek();
                        if (worst != null && isBetterFile(len, path, worst)) {
                            topFiles.poll();
                            topFiles.add(new SizedFile(child, len, path));
                        }
                    }
                }
            }

            now = System.currentTimeMillis();
            if (now - lastProgressAt >= PROGRESS_INTERVAL_MS
                    || entries - lastProgressEntries >= PROGRESS_ENTRY_STEP) {
                notifyProgress(listener, progressMessage(entries, totalBytes));
                lastProgressAt = now;
                lastProgressEntries = entries;
            }
        }

        result.totalBytes = totalBytes;
        result.fileCount = fileCount;
        result.dirCount = dirCount;

        List<SizedFile> best = new ArrayList<SizedFile>(topFiles);
        Collections.sort(best, FILE_RESULT_ORDER);
        List<File> largestFiles = new ArrayList<File>(best.size());
        for (SizedFile sf : best) {
            largestFiles.add(sf.file);
        }
        result.largestFiles = largestFiles;

        List<DirSize> dirs = new ArrayList<DirSize>(topDirs.size());
        for (TopDir td : topDirs) {
            dirs.add(new DirSize(td.dir, td.bytes, td.fileCount));
        }
        Collections.sort(dirs, DIR_ORDER);
        if (dirs.size() > limit) {
            dirs = new ArrayList<DirSize>(dirs.subList(0, limit));
        }
        result.largestDirectories = dirs;

        result.elapsedMs = Math.max(0L, System.currentTimeMillis() - start);

        notifyProgress(listener, progressMessage(entries, totalBytes));
        return result;
    }

    /** 1024 进制的人类可读大小，例如 "512 B" / "1.5 KB" / "2.0 MB" / "1.00 GB"。负值按 0 处理。 */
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

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private static int clampTopN(int topN) {
        if (topN < 1) {
            return 1;
        }
        return topN > TOP_N_MAX ? TOP_N_MAX : topN;
    }

    private static String progressMessage(int entries, long bytes) {
        return "正在分析… 已检查 " + entries + " 项 · 已统计 " + humanSize(bytes);
    }

    private static void notifyProgress(ScanListener listener, String message) {
        if (listener == null) {
            return;
        }
        try {
            listener.onProgress(message);
        } catch (RuntimeException ignored) {
            // 监听器异常不能中断扫描
        }
    }

    private static boolean isCancelled(ScanListener listener) {
        if (listener == null) {
            return false;
        }
        try {
            return listener.isCancelled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** 规范路径（失败退回绝对路径）；Windows 下统一小写以做大小写不敏感比较。 */
    private static String pathKey(File file) {
        String path;
        try {
            path = file.getCanonicalPath();
        } catch (IOException e) {
            path = file.getAbsolutePath();
        } catch (SecurityException e) {
            path = file.getAbsolutePath();
        }
        if (File.separatorChar == '\\') {
            path = path.toLowerCase(Locale.ROOT);
        }
        return path;
    }

    private static boolean isExcluded(String key, String excludeKey) {
        if (key == null || excludeKey == null) {
            return false;
        }
        if (key.equals(excludeKey)) {
            return true;
        }
        if (excludeKey.endsWith(File.separator)) {
            return key.startsWith(excludeKey);
        }
        return key.startsWith(excludeKey + File.separator);
    }

    /** 小写扩展名（不含点）；无扩展名或隐藏文件（如 ".jpg"）返回空串。 */
    private static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot >= name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 与 FileInspector 相同的分类映射。 */
    private static String categoryOf(String name) {
        String ext = extensionOf(name);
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

    private static boolean isBetterFile(long size, String path, SizedFile worst) {
        if (size != worst.size) {
            return size > worst.size;
        }
        return path.compareTo(worst.path) < 0;
    }

    /** 扫描栈帧：某个目录的孩子列表以及当前处理到的下标；topIdx 指向所属的一级目录累计器（root 为 -1）。 */
    private static final class Frame {
        final File[] children;
        int index;
        final int topIdx;

        Frame(File[] children, int topIdx) {
            this.children = children;
            this.topIdx = topIdx;
        }
    }

    private static final class TopDir {
        final File dir;
        long bytes;
        long fileCount;

        TopDir(File dir) {
            this.dir = dir;
        }
    }

    /** 最大文件小顶堆里的条目：缓存扫描时的大小与绝对路径，避免排序时文件已变化。 */
    private static final class SizedFile {
        final File file;
        final long size;
        final String path;

        SizedFile(File file, long size, String path) {
            this.file = file;
            this.size = size;
            this.path = path;
        }
    }

    /** 小顶堆顺序：大小升序；同大小按路径降序（堆顶是“最差”的一个）。 */
    private static final Comparator<SizedFile> FILE_HEAP_ORDER = new Comparator<SizedFile>() {
        @Override
        public int compare(SizedFile a, SizedFile b) {
            int c = Long.compare(a.size, b.size);
            if (c != 0) {
                return c;
            }
            return b.path.compareTo(a.path);
        }
    };

    /** 最终 largestFiles 顺序：大小降序，同大小按绝对路径升序。 */
    private static final Comparator<SizedFile> FILE_RESULT_ORDER = new Comparator<SizedFile>() {
        @Override
        public int compare(SizedFile a, SizedFile b) {
            int c = Long.compare(b.size, a.size);
            if (c != 0) {
                return c;
            }
            return a.path.compareTo(b.path);
        }
    };

    /** 一级子目录顺序：占用大小降序，同大小按绝对路径升序。 */
    private static final Comparator<DirSize> DIR_ORDER = new Comparator<DirSize>() {
        @Override
        public int compare(DirSize a, DirSize b) {
            int c = Long.compare(b.bytes, a.bytes);
            if (c != 0) {
                return c;
            }
            return a.dir.getAbsolutePath().compareTo(b.dir.getAbsolutePath());
        }
    };
}
