package com.DR.RF.filelogic;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 重复文件查找（0.1.17.0，纯 Java，无 Android 依赖，可在 JVM 上单测）。
 *
 * <p>只读扫描，不删除任何文件。流程：</p>
 * <ol>
 *   <li>递归收集 root 下大小 &gt; 0 且 &gt;= minSize 的普通文件（跳过 excludeDir 子树、
 *       不可读目录与符号链接环；受 {@link #MAX_FILES} / {@link #MAX_TIME_MS} / 取消约束）；</li>
 *   <li>先按文件大小精确分组，只有同大小候选 &ge; 2 的组才读取内容；</li>
 *   <li>对候选流式计算 SHA-256（64KB 缓冲），按哈希分组，&ge; 2 个文件的哈希组即为重复组。</li>
 * </ol>
 *
 * <p>结果按浪费空间（{@code size * (count - 1)}）降序排列，同浪费空间按文件大小降序，
 * 再按组内第一个文件的绝对路径升序；最多保留 maxGroups 组，但 {@code totalGroups} 与
 * {@code duplicateBytes} 始终反映裁剪前的全部重复组。读取 / 哈希失败的文件被忽略，
 * 不计入 {@code hashedFiles}。</p>
 */
public final class DuplicateFinder {

    public static final int MAX_FILES = 30000;
    public static final long MAX_TIME_MS = 25000L;

    private static final int MAX_GROUPS_LIMIT = 200;
    private static final long PROGRESS_INTERVAL_MS = 200L;
    private static final int PROGRESS_STEP = 200;

    private DuplicateFinder() {
    }

    /** 一组内容完全相同的重复文件。{@code files} 按绝对路径升序且不可修改。 */
    public static final class Group {
        public final long size;
        public final String sha256;
        public final List<File> files;

        public Group(long size, String sha256, List<File> files) {
            this.size = size;
            this.sha256 = sha256;
            List<File> copy = new ArrayList<File>();
            if (files != null) {
                copy.addAll(files);
            }
            this.files = Collections.unmodifiableList(copy);
        }

        /** 除保留一份外可回收的字节数：size * max(0, files.size() - 1)。 */
        public long wastedBytes() {
            return size * Math.max(0, files.size() - 1);
        }
    }

    /** 一次重复文件查找的结果。{@code groups} 非 null（无重复时为空列表）。 */
    public static final class Result {
        /** 按浪费空间降序，最多 maxGroups（收敛到 1..200）组。 */
        public List<Group> groups;
        /** 裁剪前找到的全部重复组数量。 */
        public int totalGroups;
        /** 裁剪前全部重复组的浪费字节总数：sum(size * (count - 1))。 */
        public long duplicateBytes;
        /** 通过过滤条件被收集的候选文件数（普通文件、大小 &gt; 0 且 &gt;= minSize、不在排除目录）。 */
        public int scannedFiles;
        /** 实际成功完成 SHA-256 的文件数（仅统计进入内容比对阶段的文件）。 */
        public int hashedFiles;
        public boolean truncated;
        public boolean cancelled;
        public long elapsedMs;

        public Result() {
            this.groups = new ArrayList<Group>();
        }
    }

    /**
     * 查找 root 下的重复文件。
     *
     * @param root       要扫描的目录
     * @param minSize    最小文件大小（字节），负值按 0 处理；大小 &gt; 0 且 &gt;= minSize 才会被收集
     * @param maxGroups  最多返回的重复组数，自动收敛到 1..200
     * @param excludeDir 可为 null；该目录及其整棵子树会被跳过（按规范路径比较）
     * @param listener   可为 null；进度回调与取消检查
     * @return root 为 null、不是目录或无法列出时返回 null；否则返回结果（可能为部分结果）
     */
    public static Result find(File root, long minSize, int maxGroups, File excludeDir, ScanListener listener) {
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
            return null;
        }

        final int groupLimit = clampMaxGroups(maxGroups);
        final long min = minSize < 0L ? 0L : minSize;

        final Result result = new Result();
        final String rootKey = pathKey(root);
        final String excludeKey = excludeDir == null ? null : pathKey(excludeDir);
        if (excludeKey != null && isExcluded(rootKey, excludeKey)) {
            result.elapsedMs = Math.max(0L, System.currentTimeMillis() - start);
            return result;
        }

        // 第一遍：按大小收集候选文件（保持首次遇到顺序，便于结果稳定）。
        final LinkedHashMap<Long, List<File>> bySize = new LinkedHashMap<Long, List<File>>();
        final Set<String> visited = new HashSet<String>();
        visited.add(rootKey);
        final List<Frame> stack = new ArrayList<Frame>();
        stack.add(new Frame(rootChildren));

        int scanned = 0;
        long lastScanProgressAt = start;
        int lastScanCount = 0;

        notifyProgress(listener, scanMessage(0));

        while (!stack.isEmpty()) {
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

            if (childIsDir) {
                String key = pathKey(child);
                if (excludeKey != null && isExcluded(key, excludeKey)) {
                    continue;
                }
                if (!visited.add(key)) {
                    // 符号链接环或已访问过的目录
                    continue;
                }
                File[] grandChildren;
                try {
                    grandChildren = child.listFiles();
                } catch (SecurityException e) {
                    grandChildren = null;
                }
                if (grandChildren != null) {
                    stack.add(new Frame(grandChildren));
                }
                continue;
            }
            if (!childIsFile) {
                continue;
            }
            if (excludeKey != null && isExcluded(pathKey(child), excludeKey)) {
                continue;
            }

            long len;
            try {
                len = child.length();
            } catch (SecurityException e) {
                continue;
            }
            if (len <= 0L || len < min) {
                continue;
            }
            if (scanned >= MAX_FILES) {
                result.truncated = true;
                break;
            }
            scanned++;

            Long sizeKey = Long.valueOf(len);
            List<File> bucket = bySize.get(sizeKey);
            if (bucket == null) {
                bucket = new ArrayList<File>();
                bySize.put(sizeKey, bucket);
            }
            bucket.add(child);

            now = System.currentTimeMillis();
            if (now - lastScanProgressAt >= PROGRESS_INTERVAL_MS
                    || scanned - lastScanCount >= PROGRESS_STEP) {
                notifyProgress(listener, scanMessage(scanned));
                lastScanProgressAt = now;
                lastScanCount = scanned;
            }
        }

        if (!result.cancelled) {
            notifyProgress(listener, scanMessage(scanned));
        }

        // 第二遍：仅对同大小候选 >= 2 的组计算 SHA-256 并按哈希分组。
        boolean hasCandidates = false;
        for (List<File> bucket : bySize.values()) {
            if (bucket.size() >= 2) {
                hasCandidates = true;
                break;
            }
        }

        int hashed = 0;
        final List<Group> found = new ArrayList<Group>();

        if (!result.cancelled && hasCandidates) {
            notifyProgress(listener, hashMessage(0));
            long lastHashProgressAt = System.currentTimeMillis();
            int lastHashCount = 0;
            boolean stopHash = false;

            for (Map.Entry<Long, List<File>> entry : bySize.entrySet()) {
                if (stopHash) {
                    break;
                }
                List<File> sameSize = entry.getValue();
                if (sameSize.size() < 2) {
                    continue;
                }
                long size = entry.getKey().longValue();
                LinkedHashMap<String, List<File>> byHash = new LinkedHashMap<String, List<File>>();

                for (File candidate : sameSize) {
                    long now = System.currentTimeMillis();
                    if (now - start >= MAX_TIME_MS) {
                        result.truncated = true;
                        stopHash = true;
                        break;
                    }
                    if (isCancelled(listener)) {
                        result.cancelled = true;
                        stopHash = true;
                        break;
                    }
                    String hash = sha256(candidate);
                    if (hash == null) {
                        // 读取 / 哈希失败：忽略该文件
                        continue;
                    }
                    hashed++;
                    List<File> sameHash = byHash.get(hash);
                    if (sameHash == null) {
                        sameHash = new ArrayList<File>();
                        byHash.put(hash, sameHash);
                    }
                    sameHash.add(candidate);

                    now = System.currentTimeMillis();
                    if (now - lastHashProgressAt >= PROGRESS_INTERVAL_MS
                            || hashed - lastHashCount >= PROGRESS_STEP) {
                        notifyProgress(listener, hashMessage(hashed));
                        lastHashProgressAt = now;
                        lastHashCount = hashed;
                    }
                }
                if (stopHash) {
                    // 被取消 / 超时：当前大小组尚未比对完，不产生半成品重复组。
                    break;
                }

                for (Map.Entry<String, List<File>> hashEntry : byHash.entrySet()) {
                    List<File> sameHash = hashEntry.getValue();
                    if (sameHash.size() >= 2) {
                        List<File> files = new ArrayList<File>(sameHash);
                        Collections.sort(files, PATH_ORDER);
                        found.add(new Group(size, hashEntry.getKey(), files));
                    }
                }
            }

            if (!result.cancelled) {
                notifyProgress(listener, hashMessage(hashed));
            }
        }

        // 汇总全部重复组，再按 maxGroups 裁剪（totalGroups / duplicateBytes 反映裁剪前的值）。
        Collections.sort(found, GROUP_ORDER);
        long duplicateBytes = 0L;
        for (Group group : found) {
            duplicateBytes += group.wastedBytes();
        }
        int totalGroups = found.size();
        List<Group> groups = new ArrayList<Group>(found);
        if (groups.size() > groupLimit) {
            groups = new ArrayList<Group>(groups.subList(0, groupLimit));
        }

        result.groups = groups;
        result.totalGroups = totalGroups;
        result.duplicateBytes = duplicateBytes;
        result.scannedFiles = scanned;
        result.hashedFiles = hashed;
        result.elapsedMs = Math.max(0L, System.currentTimeMillis() - start);
        return result;
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private static int clampMaxGroups(int maxGroups) {
        if (maxGroups < 1) {
            return 1;
        }
        return maxGroups > MAX_GROUPS_LIMIT ? MAX_GROUPS_LIMIT : maxGroups;
    }

    private static String scanMessage(int scanned) {
        return "正在扫描文件… 已检查 " + scanned + " 个文件";
    }

    private static String hashMessage(int hashed) {
        return "正在比对内容… 已校验 " + hashed + " 个候选文件";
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

    /** 流式计算 SHA-256（64KB 缓冲），返回 64 位小写十六进制；IO / 读取失败返回 null。 */
    private static String sha256(File file) {
        InputStream in = null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            in = new FileInputStream(file);
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (n > 0) {
                    digest.update(buffer, 0, n);
                }
            }
            byte[] raw = digest.digest();
            char[] digits = "0123456789abcdef".toCharArray();
            char[] hex = new char[raw.length * 2];
            for (int i = 0; i < raw.length; i++) {
                int v = raw[i] & 0xFF;
                hex[i * 2] = digits[v >>> 4];
                hex[i * 2 + 1] = digits[v & 0x0F];
            }
            return new String(hex);
        } catch (IOException e) {
            return null;
        } catch (NoSuchAlgorithmException e) {
            return null;
        } catch (SecurityException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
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

    private static final class Frame {
        final File[] children;
        int index;

        Frame(File[] children) {
            this.children = children;
        }
    }

    private static String firstPath(Group group) {
        if (group == null || group.files == null || group.files.isEmpty()) {
            return "";
        }
        return group.files.get(0).getAbsolutePath();
    }

    /** 组内文件：绝对路径升序。 */
    private static final Comparator<File> PATH_ORDER = new Comparator<File>() {
        @Override
        public int compare(File a, File b) {
            return a.getAbsolutePath().compareTo(b.getAbsolutePath());
        }
    };

    /** 重复组顺序：浪费空间降序 → 文件大小降序 → 组内第一个文件绝对路径升序。 */
    private static final Comparator<Group> GROUP_ORDER = new Comparator<Group>() {
        @Override
        public int compare(Group a, Group b) {
            int c = Long.compare(b.wastedBytes(), a.wastedBytes());
            if (c != 0) {
                return c;
            }
            c = Long.compare(b.size, a.size);
            if (c != 0) {
                return c;
            }
            return firstPath(a).compareTo(firstPath(b));
        }
    };
}
