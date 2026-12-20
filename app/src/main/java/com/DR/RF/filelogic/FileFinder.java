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
import java.util.regex.Pattern;

/**
 * Whale AI「搜索/查找文件」工具的纯 Java 核心（不依赖 Android，可直接跑 JVM 单元测试）。
 *
 * <p>在若干根目录下按「文件名 / 内容关键字 / 大小 / 修改时间」递归查找；多个条件按 AND 组合，
 * 每个命中项只返回一条 {@link Match}。要点：</p>
 * <ul>
 *   <li>逐层（BFS）扫描：同一层按名称忽略大小写排序（再按自然顺序兜底），顺序稳定；</li>
 *   <li>目录只遍历、默认不返回；{@code includeDirs=true} 且没有内容条件时，满足名称/大小/时间条件的目录也会成为结果；</li>
 *   <li>不跟随符号链接 / junction：每个条目都用 canonical path 与「当前目录 canonical + 条目名」比对，
 *       不一致即视为链接并跳过；目录另用 canonical path 去重，重复 root、链接环都不会重复扫描；</li>
 *   <li>自动跳过本应用回收站（{@code .../Android/data/com.DR.RF/files/trash} 等）；如果调用方明确把 root
 *       指到回收站内部，则该 root 正常搜索，不会被整体跳过；</li>
 *   <li>内容搜索只读普通文本文件：先按 {@link TextFile#load(File, int)} 的二进制判定过滤，再按字面 substring
 *       匹配（可区分大小写），给出 1-based 行号和命中行片段；单文件 &gt; 1MB 跳过，所有内容读取共享一个总字节上限；</li>
 *   <li>三重上限：{@code maxResults}、{@code maxScannedFiles}、{@code timeLimitMs}，命中后立即停止并在
 *       {@link Outcome} 里如实标记；</li>
 *   <li>不向调用方抛异常：参数为空、root 无效、目录无权限、单个文件读失败都只影响对应条目。</li>
 * </ul>
 *
 * <p>所有方法同步执行，耗时可能较长（全盘搜索），调用方应放在后台线程；本类无共享可变状态，可并发调用。</p>
 */
public final class FileFinder {

    /** 默认最多返回 50 条结果 */
    public static final int DEFAULT_MAX_RESULTS = 50;
    /** 结果条数硬上限 */
    public static final int MAX_RESULTS_LIMIT = 500;

    /** 默认最大递归层级（root=0，直接子项=1） */
    public static final int DEFAULT_MAX_DEPTH = 32;
    /** 最大递归层级硬上限 */
    public static final int MAX_DEPTH_LIMIT = 64;

    /** 默认最多检查多少个普通文件 */
    public static final int DEFAULT_MAX_SCANNED_FILES = 30000;
    /** 最多检查文件数硬上限 */
    public static final int MAX_SCANNED_FILES_LIMIT = 200000;

    /** 默认搜索时间上限（毫秒） */
    public static final long DEFAULT_TIME_LIMIT_MS = 20000L;
    /** 搜索时间上限硬上限（毫秒） */
    public static final long MAX_TIME_LIMIT_MS = 60000L;

    /** 内容搜索时单个文件的大小上限：超过 1MB 的文本不做内容匹配（按字节数，含等于 1MB 可搜） */
    public static final long MAX_CONTENT_FILE_BYTES = 1024L * 1024L;

    /** 内容搜索默认的总读取字节上限：64MB（按实际读取的文件字节数累计） */
    public static final long DEFAULT_CONTENT_BYTES_LIMIT = 64L * 1024L * 1024L;
    /** 内容搜索总读取字节上限的硬上限：256MB（调用方可以调小做精细控制，不能无限放大） */
    public static final long MAX_CONTENT_BYTES_LIMIT = 256L * 1024L * 1024L;

    /** 命中行片段的最大字符数（含两端的省略号） */
    public static final int SNIPPET_MAX_CHARS = 160;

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

    private FileFinder() {
    }

    // ==================== 查询参数 ====================

    /**
     * 一次搜索的条件。所有字段都是 public 可直接赋值；默认值见各字段说明。
     * 调用方每次搜索应使用新的 Query（本类不会修改它，但字段本身可变，不保证并发安全）。
     */
    public static final class Query {
        /** 搜索根目录列表（必填，至少一个）。null 元素、不存在、不是目录、无权限的项会被跳过。 */
        public List<File> roots = new ArrayList<File>();

        /**
         * 文件名条件；trim 后为空表示不限。默认忽略大小写（由 caseSensitive 控制）。
         * 含 '*' 或 '?' 时按 glob 匹配「整个文件名」（'*' 任意多个字符、'?' 任意一个字符，不支持转义）；
         * 否则按文件名包含匹配。
         */
        public String nameQuery = "";

        /**
         * 文件内容条件；trim 后为空表示不限。按字面 substring 匹配（不解释正则，可跨行），
         * 只对文本文件生效，目录永不因内容命中。trim 后作为搜索词。
         */
        public String contentQuery = "";

        /** 文件最小字节数（含边界）；&lt;=0 不限 */
        public long minSize = 0L;
        /** 文件最大字节数（含边界）；&lt;=0 不限 */
        public long maxSize = 0L;
        /** 修改时间下界，epoch 毫秒（含边界，modifiedTime &gt;= modifiedAfter）；&lt;=0 不限 */
        public long modifiedAfter = 0L;
        /** 修改时间上界，epoch 毫秒（含边界，modifiedTime &lt;= modifiedBefore）；&lt;=0 不限 */
        public long modifiedBefore = 0L;

        /**
         * 是否让目录参与结果，默认 false（只返回文件）。目录只在 includeDirs=true 且没有内容条件、
         * 并满足名称/大小/时间条件时作为 Match 返回；出现 contentQuery 时目录永不匹配。
         * 目录的 size 取 {@code File.length()}（平台相关，通常为 0 或 4096），modifiedTime 取 {@code File.lastModified()}。
         */
        public boolean includeDirs = false;

        /**
         * 是否搜索以 '.' 开头的隐藏文件/目录，默认 true。false 时遍历中遇到的隐藏条目整个跳过
         * （隐藏目录不会被进入）；调用方显式传入的 root 本身即使是隐藏目录也仍会搜索。
         */
        public boolean includeHidden = true;

        /** 名称/内容匹配是否区分大小写，默认 false（忽略大小写，按 Unicode 大小写规则） */
        public boolean caseSensitive = false;

        /** 最多返回多少条结果；默认 50。&lt;=0 用默认值，&gt;500 截到 500。 */
        public int maxResults = DEFAULT_MAX_RESULTS;

        /** 最大递归层级；root=0，直接子项为第 1 层，默认 32。&lt;=0 用默认值，&gt;64 截到 64。 */
        public int maxDepth = DEFAULT_MAX_DEPTH;

        /** 最多检查多少个普通文件（隐藏/链接/回收站等被跳过的条目不计），默认 30000；&lt;=0 用默认值，&gt;200000 截到 200000。 */
        public int maxScannedFiles = DEFAULT_MAX_SCANNED_FILES;

        /** 搜索时间上限（毫秒），默认 20000；&lt;=0 用默认值，&gt;60000 截到 60000。 */
        public long timeLimitMs = DEFAULT_TIME_LIMIT_MS;

        /**
         * 内容搜索总读取字节上限，默认 64MB（{@link #DEFAULT_CONTENT_BYTES_LIMIT}）。
         * &lt;=0 用默认值；大于 256MB 截到 256MB。读下一个文件会超出上限时停止并标记 contentBytesLimitReached。
         * 只影响带 contentQuery 的搜索。
         */
        public long contentBytesLimit = DEFAULT_CONTENT_BYTES_LIMIT;

        public Query() {
        }
    }

    // ==================== 结果 ====================

    /** 一个命中项（文件或目录）；所有字段只读。 */
    public static final class Match {
        /** 命中项本身（由目录列举得到，可能是相对路径形式，取决于调用方传入的 root） */
        public final File file;
        /** 字节数（目录取 File.length()，平台相关） */
        public final long size;
        /** 修改时间 epoch 毫秒（File.lastModified()） */
        public final long modifiedTime;
        /** 是否为目录 */
        public final boolean directory;
        /** 相对命中它的 root 的展示路径，统一用 '/' 分隔（如 "docs/a.txt"）；root 的直接子项就是文件名 */
        public final String relativePath;
        /** 内容命中时命中位置所在的 1-based 行号（按 '\n' 计数，CRLF 视为一行）；非内容命中为 0 */
        public final int lineNumber;
        /** 内容命中所在行去掉首尾空白后的片段，最长 160 字符（过长时围绕关键字截断并加 '…'）；否则为 "" */
        public final String snippet;

        public Match(File file, long size, long modifiedTime, boolean directory,
                     String relativePath, int lineNumber, String snippet) {
            this.file = file;
            this.size = size;
            this.modifiedTime = modifiedTime;
            this.directory = directory;
            this.relativePath = relativePath == null ? "" : relativePath;
            this.lineNumber = lineNumber;
            this.snippet = snippet == null ? "" : snippet;
        }
    }

    /** 一次搜索的结果快照（不可变）。matches 为不可修改列表，按遍历顺序排列。 */
    public static final class Outcome {
        /** 命中项，最多 maxResults 条（有效值）；提前停止时是已找到的部分结果 */
        public final List<Match> matches;
        /** 已检查的普通文件数（达到 maxScannedFiles 时最多等于该上限） */
        public final int scannedFiles;
        /** 已尝试列出内容的目录数（含 root 自身；无法列出的也算一次尝试） */
        public final int scannedDirs;
        /** listFiles() 返回 null 或抛 SecurityException 的目录数（无权限/列目录失败） */
        public final int unreadableDirs;
        /** 带 contentQuery 时，其他条件都满足但文件超过 1MB、未做内容匹配的普通文件数 */
        public final int skippedLargeFiles;
        /** 带 contentQuery 时，按二进制判定跳过（未做内容匹配）的普通文件数 */
        public final int skippedBinaryFiles;
        /** 是否因为达到 maxResults 而提前停止 */
        public final boolean truncated;
        /** 是否因为达到 timeLimitMs 而提前停止（已找到的结果保留） */
        public final boolean timedOut;
        /** 是否因为检查的普通文件数将达到 maxScannedFiles 而提前停止（已找到的结果保留） */
        public final boolean scanLimitReached;
        /** 是否因为内容总读取字节将达到 contentBytesLimit 而提前停止（已找到的结果保留） */
        public final boolean contentBytesLimitReached;
        /** 内容搜索实际累计读取的字节数（按 TextFile.Content.size 累计；没有内容条件时为 0） */
        public final long contentBytesRead;
        /** 总耗时（毫秒），用 System.nanoTime 计算 */
        public final long elapsedMs;

        public Outcome(List<Match> matches, int scannedFiles, int scannedDirs, int unreadableDirs,
                       int skippedLargeFiles, int skippedBinaryFiles, boolean truncated, boolean timedOut,
                       boolean scanLimitReached, boolean contentBytesLimitReached,
                       long contentBytesRead, long elapsedMs) {
            List<Match> copy = matches == null
                    ? Collections.<Match>emptyList()
                    : new ArrayList<Match>(matches);
            this.matches = Collections.unmodifiableList(copy);
            this.scannedFiles = scannedFiles;
            this.scannedDirs = scannedDirs;
            this.unreadableDirs = unreadableDirs;
            this.skippedLargeFiles = skippedLargeFiles;
            this.skippedBinaryFiles = skippedBinaryFiles;
            this.truncated = truncated;
            this.timedOut = timedOut;
            this.scanLimitReached = scanLimitReached;
            this.contentBytesLimitReached = contentBytesLimitReached;
            this.contentBytesRead = contentBytesRead;
            this.elapsedMs = elapsedMs;
        }
    }

    // ==================== 入口 ====================

    /**
     * 执行一次搜索。不抛异常：任何 IO / 权限 / 运行期异常都会被吞掉并转成「跳过该项」或空结果。
     *
     * <p>有效条件 = nameQuery 非空 或 contentQuery 非空 或 minSize/maxSize 至少一个 &gt;0
     * 或 modifiedAfter/modifiedBefore 至少一个 &gt;0。没有任何有效条件时直接返回空结果（0 扫描）。
     * 条件自相矛盾（minSize &gt; maxSize 或 modifiedAfter &gt; modifiedBefore，且两者都 &gt;0）时也直接返回空结果。</p>
     */
    public static Outcome search(Query q) {
        long startNs = System.nanoTime();
        try {
            return doSearch(q, startNs);
        } catch (RuntimeException e) {
            // 兜底：搜索工具不应把异常抛给 AI 调用方；正常路径不会走到这里
            return emptyOutcome(startNs);
        }
    }

    private static Outcome emptyOutcome(long startNs) {
        return new Outcome(null, 0, 0, 0, 0, 0, false, false, false, false, 0L, elapsedMs(startNs));
    }

    private static Outcome doSearch(Query q, long startNs) {
        if (q == null) {
            return emptyOutcome(startNs);
        }
        final String nameQuery = q.nameQuery == null ? "" : q.nameQuery.trim();
        final String contentQuery = q.contentQuery == null ? "" : q.contentQuery.trim();
        final boolean hasName = !nameQuery.isEmpty();
        final boolean hasContent = !contentQuery.isEmpty();
        final long minSize = q.minSize > 0 ? q.minSize : 0L;
        final long maxSize = q.maxSize > 0 ? q.maxSize : 0L;
        final long modifiedAfter = q.modifiedAfter > 0 ? q.modifiedAfter : 0L;
        final long modifiedBefore = q.modifiedBefore > 0 ? q.modifiedBefore : 0L;
        final boolean hasSize = minSize > 0 || maxSize > 0;
        final boolean hasTime = modifiedAfter > 0 || modifiedBefore > 0;
        final boolean hasCondition = hasName || hasContent || hasSize || hasTime;

        // 没有任何有效条件 / 没有 roots：不扫描
        if (!hasCondition || q.roots == null || q.roots.isEmpty()) {
            return emptyOutcome(startNs);
        }
        // 矛盾区间：不可能有命中，直接返回空结果
        if (minSize > 0 && maxSize > 0 && minSize > maxSize) {
            return emptyOutcome(startNs);
        }
        if (modifiedAfter > 0 && modifiedBefore > 0 && modifiedAfter > modifiedBefore) {
            return emptyOutcome(startNs);
        }

        final int maxResults = q.maxResults <= 0 ? DEFAULT_MAX_RESULTS : Math.min(q.maxResults, MAX_RESULTS_LIMIT);
        final int maxDepth = q.maxDepth <= 0 ? DEFAULT_MAX_DEPTH : Math.min(q.maxDepth, MAX_DEPTH_LIMIT);
        final int maxScannedFiles = q.maxScannedFiles <= 0
                ? DEFAULT_MAX_SCANNED_FILES : Math.min(q.maxScannedFiles, MAX_SCANNED_FILES_LIMIT);
        final long timeLimitMs = q.timeLimitMs <= 0
                ? DEFAULT_TIME_LIMIT_MS : Math.min(q.timeLimitMs, MAX_TIME_LIMIT_MS);
        final long timeLimitNs = timeLimitMs * 1000000L;
        final long contentBytesLimit = q.contentBytesLimit <= 0
                ? DEFAULT_CONTENT_BYTES_LIMIT : Math.min(q.contentBytesLimit, MAX_CONTENT_BYTES_LIMIT);
        final boolean includeDirs = q.includeDirs;
        final boolean includeHidden = q.includeHidden;
        final boolean caseSensitive = q.caseSensitive;

        // 名称条件：含 * 或 ? 时编译成全名匹配的 glob（普通字符全部按字面转义），否则用 contains
        Pattern globPattern = null;
        boolean nameIsGlob = hasName && (nameQuery.indexOf('*') >= 0 || nameQuery.indexOf('?') >= 0);
        if (nameIsGlob) {
            try {
                globPattern = compileGlob(nameQuery, caseSensitive);
            } catch (RuntimeException e) {
                globPattern = null; // 退回按字面包含匹配，保证不抛异常
            }
        }

        final List<Match> matches = new ArrayList<Match>();
        int scannedFiles = 0;
        int scannedDirs = 0;
        int unreadableDirs = 0;
        int skippedLargeFiles = 0;
        int skippedBinaryFiles = 0;
        long contentBytesRead = 0L;
        boolean truncated = false;
        boolean timedOut = false;
        boolean scanLimitReached = false;
        boolean contentBytesLimitReached = false;

        final Set<String> visitedDirs = new HashSet<String>();
        final ArrayDeque<DirTask> queue = new ArrayDeque<DirTask>();

        // 收集有效 roots（按调用方给定顺序）；root 本身不参与匹配，只遍历其子项
        for (File root : q.roots) {
            if (root == null) {
                continue;
            }
            try {
                if (!root.isDirectory()) {
                    continue;
                }
                File canonicalRoot = root.getCanonicalFile();
                String key = canonicalRoot.getPath();
                if (key.isEmpty() || !visitedDirs.add(key)) {
                    continue;
                }
                // 如果 root 本身就在回收站内，允许正常搜索它；否则遍历时跳过回收站子树
                boolean allowTrash = isInsideOwnTrash(key);
                queue.add(new DirTask(root, 0, "", canonicalRoot, allowTrash));
            } catch (IOException e) {
                // 无效 root（路径无法解析）：跳过
            } catch (RuntimeException e) {
                // 无权限 root 或其他运行期异常：跳过
            }
        }
        if (queue.isEmpty()) {
            return new Outcome(null, 0, 0, 0, 0, 0, false, false, false, false, 0L, elapsedMs(startNs));
        }

        outer:
        while (!queue.isEmpty()) {
            if (System.nanoTime() - startNs >= timeLimitNs) {
                timedOut = true;
                break;
            }
            final DirTask task = queue.poll();
            scannedDirs++;
            File[] children;
            try {
                children = task.dir.listFiles();
            } catch (RuntimeException e) {
                // SecurityException（无权限）或其他列目录异常：按不可读目录计数后继续
                children = null;
            }
            if (children == null) {
                // 无权限 / 目录刚被删除 / 列目录失败：计数后继续，不影响其他目录
                unreadableDirs++;
                continue;
            }
            if (children.length == 0) {
                continue;
            }
            try {
                Arrays.sort(children, NAME_ORDER);
            } catch (RuntimeException e) {
                // 排序只为顺序稳定；失败不影响搜索
            }

            for (File child : children) {
                if (child == null) {
                    continue;
                }
                if (System.nanoTime() - startNs >= timeLimitNs) {
                    timedOut = true;
                    break outer;
                }
                String name;
                try {
                    name = child.getName();
                } catch (RuntimeException e) {
                    continue;
                }
                if (name == null || name.isEmpty()) {
                    continue;
                }
                // 隐藏条目（文件或目录）整体跳过；调用方显式传入的 root 不受此限
                if (!includeHidden && name.startsWith(".")) {
                    continue;
                }

                // 解析 canonical 路径：既用于链接检测，也用于目录去重 / 回收站判断
                File canonicalChild;
                try {
                    canonicalChild = child.getCanonicalFile();
                } catch (IOException e) {
                    continue;
                } catch (RuntimeException e) {
                    continue;
                }
                String canonicalPath = canonicalChild.getPath();
                if (canonicalPath.isEmpty()) {
                    continue;
                }
                // 符号链接 / junction 不跟随：真实位置的父目录或文件名与词法位置不一致即视为链接
                if (!isSameEntry(task.canonicalDir, canonicalChild, name)) {
                    continue;
                }
                if (!task.allowTrash && isInsideOwnTrash(canonicalPath)) {
                    continue;
                }

                final boolean isDir;
                final boolean isFile;
                final long size;
                final long modifiedTime;
                try {
                    isDir = child.isDirectory();
                    isFile = !isDir && child.isFile();
                    if (!isDir && !isFile) {
                        continue; // 设备文件 / 管道 / 失效链接等：不参与匹配也不计数
                    }
                    size = child.length();
                    modifiedTime = child.lastModified();
                } catch (RuntimeException e) {
                    // 无权限或条目刚被删除：跳过该条目，不影响其他结果
                    continue;
                }

                // 名称条件
                boolean nameOk;
                if (!hasName) {
                    nameOk = true;
                } else if (globPattern != null) {
                    try {
                        nameOk = globPattern.matcher(name).matches();
                    } catch (RuntimeException e) {
                        nameOk = false;
                    }
                } else if (nameIsGlob) {
                    // glob 编译意外失败：退回按字面包含匹配
                    nameOk = caseSensitive ? name.contains(nameQuery) : containsIgnoreCase(name, nameQuery);
                } else if (caseSensitive) {
                    nameOk = name.contains(nameQuery);
                } else {
                    nameOk = containsIgnoreCase(name, nameQuery);
                }

                // 名称、大小、时间按 AND 组合；内容条件稍后对普通文件单独检查
                final boolean filtersOk = nameOk
                        && (minSize <= 0 || size >= minSize)
                        && (maxSize <= 0 || size <= maxSize)
                        && (modifiedAfter <= 0 || modifiedTime >= modifiedAfter)
                        && (modifiedBefore <= 0 || modifiedTime <= modifiedBefore);

                final String relPath = task.relativePath.isEmpty()
                        ? name : task.relativePath + "/" + name;

                if (isFile) {
                    // 文件数上限：在检查下一个普通文件之前判断，达到后不再检查新文件
                    if (scannedFiles >= maxScannedFiles) {
                        scanLimitReached = true;
                        break outer;
                    }
                    scannedFiles++;
                    if (!filtersOk) {
                        continue;
                    }
                    if (!hasContent) {
                        matches.add(new Match(child, size, modifiedTime, false, relPath, 0, ""));
                        if (matches.size() >= maxResults) {
                            truncated = true;
                            break outer;
                        }
                        continue;
                    }

                    // 内容搜索：单文件超过 1MB 跳过（计入 skippedLargeFiles），不做内容匹配
                    if (size > MAX_CONTENT_FILE_BYTES) {
                        skippedLargeFiles++;
                        continue;
                    }
                    // 总读取字节上限：读下一个文件会超出则停止（宁可不读，也不半截搜索）
                    if (contentBytesRead >= contentBytesLimit || size > contentBytesLimit - contentBytesRead) {
                        contentBytesLimitReached = true;
                        break outer;
                    }
                    TextFile.Content content;
                    try {
                        content = TextFile.load(child, (int) MAX_CONTENT_FILE_BYTES + 1);
                    } catch (IOException e) {
                        continue; // 单文件读取失败：跳过，不影响其他结果
                    } catch (RuntimeException e) {
                        continue; // 无权限或其他运行期异常：同样只跳过该文件
                    }
                    contentBytesRead += content.size;
                    if (content.truncated) {
                        // 检查大小之后文件又变大了：按大文件跳过，避免只搜到前半截
                        skippedLargeFiles++;
                        continue;
                    }
                    if (content.binary) {
                        skippedBinaryFiles++;
                        continue;
                    }
                    String text = content.text;
                    int matchIndex = indexOfLiteral(text, contentQuery, caseSensitive);
                    if (matchIndex < 0) {
                        continue;
                    }
                    int lineNumber = 1;
                    for (int i = 0; i < matchIndex; i++) {
                        if (text.charAt(i) == '\n') {
                            lineNumber++;
                        }
                    }
                    String snippet = buildSnippet(text, matchIndex, contentQuery.length());
                    matches.add(new Match(child, size, modifiedTime, false, relPath, lineNumber, snippet));
                    if (matches.size() >= maxResults) {
                        truncated = true;
                        break outer;
                    }
                    continue;
                }

                // 目录：仅在 includeDirs=true、无内容条件且满足名称/大小/时间条件时成为结果
                if (includeDirs && !hasContent && filtersOk) {
                    matches.add(new Match(child, size, modifiedTime, true, relPath, 0, ""));
                    if (matches.size() >= maxResults) {
                        truncated = true;
                        break outer;
                    }
                }
                // 只有层级还允许看到下一层的目录才入队；深度等于 maxDepth 的目录本身可命中但不再展开
                if (task.depth + 1 < maxDepth) {
                    if (visitedDirs.add(canonicalPath)) {
                        queue.add(new DirTask(child, task.depth + 1, relPath, canonicalChild, task.allowTrash));
                    }
                }
            }
        }

        return new Outcome(matches, scannedFiles, scannedDirs, unreadableDirs, skippedLargeFiles,
                skippedBinaryFiles, truncated, timedOut, scanLimitReached, contentBytesLimitReached,
                contentBytesRead, elapsedMs(startNs));
    }

    // ==================== 遍历辅助 ====================

    /** BFS 队列元素：目录、相对 root 的深度、相对展示路径、canonical 目录、是否允许进入回收站子树 */
    private static final class DirTask {
        final File dir;
        final int depth;
        final String relativePath;
        final File canonicalDir;
        final boolean allowTrash;

        DirTask(File dir, int depth, String relativePath, File canonicalDir, boolean allowTrash) {
            this.dir = dir;
            this.depth = depth;
            this.relativePath = relativePath;
            this.canonicalDir = canonicalDir;
            this.allowTrash = allowTrash;
        }
    }

    /** child 的真实位置是否就是「canonicalDir 下的 childName」；不一致说明是符号链接 / junction（不跟随） */
    private static boolean isSameEntry(File canonicalDir, File canonicalChild, String childName) {
        File parent = canonicalChild.getParentFile();
        if (parent == null || !parent.equals(canonicalDir)) {
            return false;
        }
        String canonicalName = canonicalChild.getName();
        return canonicalName != null && canonicalName.equals(childName);
    }

    /**
     * 本应用回收站路径标记（统一小写、'/' 分隔后比较）。
     * 同时覆盖外部专属目录 {@code .../Android/data/com.DR.RF/files/trash}、
     * 内部目录 {@code .../data/data/com.DR.RF/files/trash}、{@code .../data/user/N/com.DR.RF/files/trash}。
     */
    private static final String OWN_TRASH_MARKER = "/com.dr.rf/files/trash";

    /** 判断 canonical 路径是否就是本应用回收站目录或位于其内部 */
    private static boolean isInsideOwnTrash(String canonicalPath) {
        if (canonicalPath == null || canonicalPath.isEmpty()) {
            return false;
        }
        String p = canonicalPath.replace('\\', '/').toLowerCase(Locale.ROOT);
        int idx = p.indexOf(OWN_TRASH_MARKER);
        if (idx < 0) {
            return false;
        }
        int end = idx + OWN_TRASH_MARKER.length();
        return end == p.length() || p.charAt(end) == '/';
    }

    private static boolean containsIgnoreCase(String haystack, String needle) {
        int max = haystack.length() - needle.length();
        for (int i = 0; i <= max; i++) {
            if (haystack.regionMatches(true, i, needle, 0, needle.length())) {
                return true;
            }
        }
        return false;
    }

    /** 把含 '*' / '?' 的名称条件编译成整名匹配的正则；其余字符（含正则元字符）全部按字面转义 */
    private static Pattern compileGlob(String glob, boolean caseSensitive) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*' || c == '?') {
                if (literal.length() > 0) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(c == '*' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }
        if (literal.length() > 0) {
            regex.append(Pattern.quote(literal.toString()));
        }
        int flags = Pattern.DOTALL;
        if (!caseSensitive) {
            flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        }
        return Pattern.compile(regex.toString(), flags);
    }

    /** 内容条件：字面 substring 查找，返回第一个命中的下标；未命中返回 -1。不解释正则。 */
    private static int indexOfLiteral(String text, String needle, boolean caseSensitive) {
        if (needle.isEmpty()) {
            return 0;
        }
        if (caseSensitive) {
            return text.indexOf(needle);
        }
        int max = text.length() - needle.length();
        for (int i = 0; i <= max; i++) {
            if (text.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 生成命中所在行的片段：去掉首尾空白（含 '\r'），整行不超过 160 字符则原样返回；
     * 超过时以命中位置为中心截取 158 个字符并视情况在两端加 '…'，保证总长 &lt;= 160 且尽量包含关键字。
     */
    private static String buildSnippet(String text, int matchStart, int matchLength) {
        int lineStart = text.lastIndexOf('\n', matchStart - 1) + 1;
        int lineEnd = text.indexOf('\n', matchStart);
        if (lineEnd < 0) {
            lineEnd = text.length();
        }
        int s = lineStart;
        int e = lineEnd;
        while (s < e && text.charAt(s) <= ' ') {
            s++;
        }
        while (e > s && text.charAt(e - 1) <= ' ') {
            e--;
        }
        int lineLen = e - s;
        if (lineLen <= SNIPPET_MAX_CHARS) {
            return text.substring(s, e);
        }
        int matchPos = matchStart - s;
        if (matchPos < 0) {
            matchPos = 0;
        }
        // 留两个字符给两端可能出现的省略号
        int core = SNIPPET_MAX_CHARS - 2;
        int start = matchPos - 50;
        if (start < 0) {
            start = 0;
        }
        if (start + core > lineLen) {
            start = lineLen - core;
        }
        if (matchPos + matchLength > start + core) {
            // 关键字靠近窗口尾部或关键字本身很长：让窗口从关键字开头（或尽量靠前）开始
            start = Math.min(matchPos, lineLen - core);
            if (start < 0) {
                start = 0;
            }
        }
        int end = start + core;
        if (end > lineLen) {
            end = lineLen;
        }
        StringBuilder sb = new StringBuilder(SNIPPET_MAX_CHARS);
        if (start > 0) {
            sb.append('…');
        }
        sb.append(text, s + start, s + end);
        if (end < lineLen) {
            sb.append('…');
        }
        return sb.toString();
    }

    private static long elapsedMs(long startNs) {
        long diff = System.nanoTime() - startNs;
        return diff <= 0 ? 0L : diff / 1000000L;
    }
}
