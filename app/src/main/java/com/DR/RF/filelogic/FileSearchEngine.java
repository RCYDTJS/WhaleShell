package com.DR.RF.filelogic;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 文件搜索核心：在给定根目录下按「名称包含」递归查找文件与文件夹。
 *
 * <p>设计要点（纯 Java，不依赖 Android，可直接跑 JVM 单元测试）：
 * <ul>
 *   <li>逐层（BFS）扫描，结果顺序稳定（同层按名称忽略大小写排序）；</li>
 *   <li>记录已访问目录的 canonical path，符号链接成环也不会死循环；</li>
 *   <li>每个目录、每个条目都检查取消信号，大目录也能很快停下；</li>
 *   <li>进度回调由引擎节流（首项回调一次，之后约每 50 项或 100ms 一次）；</li>
 *   <li>达到 maxResults 立即停止并标记 truncated。</li>
 * </ul>
 *
 * <p>本类所有方法同步执行，调用方需放在后台线程；取消通过 {@link CancelSignal} 协作完成。
 */
public final class FileSearchEngine {

    /** 进度回调：后台线程回调，由引擎节流 */
    public interface ProgressListener {
        /**
         * @param scanned     已扫描的条目数（文件 + 目录，不含 roots 自身）
         * @param matched     已匹配的条目数
         * @param currentPath 最近扫描的条目路径
         */
        void onProgress(int scanned, int matched, String currentPath);
    }

    /** 取消信号：返回 true 表示调用方要求停止搜索 */
    public interface CancelSignal {
        boolean isCancelled();
    }

    /** 一次搜索的结果快照（不可变） */
    public static final class Outcome {
        /** 匹配到的文件/文件夹，最多 maxResults 个；取消时是已找到的部分结果 */
        public final List<File> matches;
        /** 扫描过的文件 + 目录数（不含 roots 自身） */
        public final int scanned;
        /** 是否因取消而提前结束 */
        public final boolean cancelled;
        /** 是否达到 maxResults 上限而停止 */
        public final boolean truncated;
        /** 总耗时（毫秒） */
        public final long elapsedMs;

        public Outcome(List<File> matches, int scanned, boolean cancelled, boolean truncated, long elapsedMs) {
            List<File> copy = matches == null
                    ? Collections.<File>emptyList()
                    : new ArrayList<File>(matches);
            this.matches = Collections.unmodifiableList(copy);
            this.scanned = scanned;
            this.cancelled = cancelled;
            this.truncated = truncated;
            this.elapsedMs = elapsedMs;
        }
    }

    /** 默认最多返回 500 条结果 */
    public static final int DEFAULT_MAX_RESULTS = 500;

    /** 进度节流：约每 50 项回调一次 */
    private static final int PROGRESS_ITEM_STEP = 50;
    /** 进度节流：约每 100ms 回调一次（目录项少但单次很慢时也能刷新） */
    private static final long PROGRESS_TIME_STEP_MS = 100L;

    /** 同层条目排序：忽略大小写，再按自然顺序兜底，保证结果顺序稳定 */
    private static final Comparator<File> NAME_ORDER = new Comparator<File>() {
        @Override
        public int compare(File a, File b) {
            String na = a.getName();
            String nb = b.getName();
            if (na == null) {
                return nb == null ? 0 : -1;
            }
            if (nb == null) {
                return 1;
            }
            int c = na.compareToIgnoreCase(nb);
            return c != 0 ? c : na.compareTo(nb);
        }
    };

    private FileSearchEngine() {
    }

    /**
     * 在 roots 下递归按「名称包含」搜索（忽略大小写）；文件与文件夹都匹配；roots 自身不参与匹配。
     *
     * @param roots      搜索根目录列表（null / 不存在 / 非目录 / 无权限的项会被跳过）
     * @param query      文件名关键字；trim 后为空则立即返回空结果，不扫描
     * @param maxResults 最多返回多少条；<= 0 时使用 {@link #DEFAULT_MAX_RESULTS}
     * @param cancel     取消信号，可为 null
     * @param listener   进度回调，可为 null（后台线程回调）
     */
    public static Outcome search(List<File> roots, String query, int maxResults,
                                 CancelSignal cancel, ProgressListener listener) {
        long startNs = System.nanoTime();
        String keyword = query == null ? "" : query.trim();
        if (keyword.isEmpty()) {
            // 空关键字：不扫描、不回调
            return new Outcome(null, 0, false, false, elapsedMs(startNs));
        }
        int limit = maxResults <= 0 ? DEFAULT_MAX_RESULTS : maxResults;
        String lowerQuery = keyword.toLowerCase(Locale.ROOT);

        if (isCancelled(cancel)) {
            return new Outcome(null, 0, true, false, elapsedMs(startNs));
        }

        List<File> matches = new ArrayList<File>();
        int scanned = 0;
        boolean cancelled = false;
        boolean truncated = false;

        Set<String> visitedDirs = new HashSet<String>();
        ArrayDeque<File> queue = new ArrayDeque<File>();

        List<File> rootList = roots == null ? Collections.<File>emptyList() : roots;
        for (File root : rootList) {
            if (isCancelled(cancel)) {
                cancelled = true;
                break;
            }
            if (root == null) {
                continue;
            }
            try {
                if (!root.isDirectory()) {
                    continue;
                }
                String key = canonicalKey(root);
                if (key == null || !visitedDirs.add(key)) {
                    continue;
                }
                queue.add(root);
            } catch (SecurityException e) {
                // 根目录不可访问：跳过，不崩溃
            }
        }

        ProgressEmitter emitter = new ProgressEmitter(listener);
        File lastEntry = null;

        outer:
        while (!queue.isEmpty()) {
            if (isCancelled(cancel)) {
                cancelled = true;
                break;
            }
            File dir = queue.poll();
            File[] children;
            try {
                children = dir.listFiles();
            } catch (SecurityException e) {
                children = null;
            }
            if (children == null || children.length == 0) {
                // 无权限 / 目录已被删除 / 空目录：跳过
                continue;
            }
            try {
                Arrays.sort(children, NAME_ORDER);
            } catch (RuntimeException e) {
                // 排序只是为了让结果顺序稳定；失败不影响搜索
            }
            for (File child : children) {
                if (isCancelled(cancel)) {
                    cancelled = true;
                    break outer;
                }
                scanned++;
                lastEntry = child;

                String name;
                try {
                    name = child.getName();
                } catch (SecurityException e) {
                    name = null;
                }
                if (name != null && name.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    matches.add(child);
                    if (matches.size() >= limit) {
                        truncated = true;
                        break outer;
                    }
                }

                // 目录（包括指向目录的符号链接）入队；canonical path 已访问过则跳过，避免成环
                boolean isDir;
                try {
                    isDir = child.isDirectory();
                } catch (SecurityException e) {
                    isDir = false;
                }
                if (isDir) {
                    String key = canonicalKey(child);
                    if (key != null && visitedDirs.add(key)) {
                        queue.add(child);
                    }
                }

                emitter.maybeEmit(scanned, matches.size(), child);
            }
        }

        if (!cancelled) {
            // 正常结束 / 达到上限：补发一次最终进度，让调用方拿到准确的最终计数
            emitter.forceEmit(scanned, matches.size(), lastEntry);
            // 若调用方在最后一次进度回调里才请求取消（目录很小、此前没有触发过节流回调），也按取消返回
            if (isCancelled(cancel)) {
                cancelled = true;
            }
        }

        return new Outcome(matches, scanned, cancelled, truncated, elapsedMs(startNs));
    }

    private static boolean isCancelled(CancelSignal cancel) {
        return cancel != null && cancel.isCancelled();
    }

    private static String canonicalKey(File file) {
        try {
            String canonical = file.getCanonicalPath();
            if (canonical != null && !canonical.isEmpty()) {
                return canonical;
            }
        } catch (IOException e) {
            // 退回绝对路径
        } catch (SecurityException e) {
            // 退回绝对路径
        }
        try {
            return file.getAbsolutePath();
        } catch (SecurityException e) {
            return null;
        }
    }

    private static long elapsedMs(long startNs) {
        long diff = System.nanoTime() - startNs;
        return diff <= 0 ? 0L : diff / 1_000_000L;
    }

    /** 进度节流器：首项立即回调一次，之后约每 50 项或 100ms 一次 */
    private static final class ProgressEmitter {
        private final ProgressListener listener;
        private int lastEmitScanned = -1;
        private long lastEmitNs;

        ProgressEmitter(ProgressListener listener) {
            this.listener = listener;
            this.lastEmitNs = System.nanoTime();
        }

        void maybeEmit(int scanned, int matched, File entry) {
            if (listener == null) {
                return;
            }
            long now = System.nanoTime();
            boolean first = lastEmitScanned < 0;
            boolean due = scanned - lastEmitScanned >= PROGRESS_ITEM_STEP
                    || now - lastEmitNs >= PROGRESS_TIME_STEP_MS * 1_000_000L;
            if (!first && !due) {
                return;
            }
            lastEmitScanned = scanned;
            lastEmitNs = now;
            listener.onProgress(scanned, matched, safePath(entry));
        }

        void forceEmit(int scanned, int matched, File entry) {
            if (listener == null) {
                return;
            }
            lastEmitScanned = scanned;
            lastEmitNs = System.nanoTime();
            listener.onProgress(scanned, matched, safePath(entry));
        }

        private static String safePath(File entry) {
            if (entry == null) {
                return "";
            }
            try {
                return entry.getAbsolutePath();
            } catch (RuntimeException e) {
                return "";
            }
        }
    }
}
