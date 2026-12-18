package com.DR.RF.filelogic;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * 压缩 / 解压核心库（WhaleShell 0.1.14.0）。
 *
 * <p>设计约束：
 * <ul>
 *   <li>纯 Java 实现，不 import 任何 {@code android.*}，可直接在 JVM 单元测试中运行；</li>
 *   <li>所有公开方法都是同步阻塞的，调用方必须放在后台线程；</li>
 *   <li>{@code listener} / {@code cancel} 均可为 {@code null}；</li>
 *   <li>所有中文 {@code message} 都可以直接展示给用户；</li>
 *   <li>失败、取消、单条目异常都不会向外抛异常，统一用 {@link Result} 返回。</li>
 * </ul>
 *
 * <p>支持格式：
 * <ul>
 *   <li>解压：{@code .zip}、{@code .tar}、{@code .tar.gz}/{@code .tgz}、{@code .tar.bz2}/{@code .tbz2}、单文件 {@code .gz}；</li>
 *   <li>压缩：{@code zip}（{@link #FORMAT_ZIP}）与 {@code tar.gz}（{@link #FORMAT_TAR_GZ}），
 *       源可以是单个文件或整个文件夹（递归，空目录也会写入）。</li>
 * </ul>
 *
 * <p>安全约定：
 * <ul>
 *   <li>解压时严格防 Zip Slip：拒绝绝对路径、盘符、任何 {@code ..} 路径段、含冒号/NUL 的段，
 *       并额外用 canonical path 校验最终路径必须位于目标目录之下；不安全条目跳过并记入 errors；</li>
 *   <li>tar 中的符号链接 / 硬链接 / 设备文件等特殊条目一律跳过，不创建链接；zip 中的 Unix 符号链接条目同样跳过；</li>
 *   <li>取消或致命失败时清理本次新建的文件和空目录（原本就存在的文件/目录不动；被覆盖的旧文件无法还原，保持现状）；</li>
 *   <li>压缩先写同目录的 {@code <destName>.part} 临时文件，成功后再 rename 成目标文件，失败/取消不会留下半成品；</li>
 *   <li>解压资源限制：条目数上限 200000、写出总字节上限 8 GiB（防压缩炸弹）。</li>
 * </ul>
 *
 * <p>已知限制：
 * <ul>
 *   <li>依赖 commons-compress 1.27.1；该库使用 {@code java.nio.file}，因此压缩/解压功能需要 Android 8.0（API 26）及以上。
 *       更低版本系统上本类会捕获 {@link LinkageError} 并返回中文失败 Result（不会崩溃，但功能不可用）；</li>
 *   <li>不保留 Unix 权限位与时间戳（解压后文件按当前用户重新创建、时间不还原）；不跟随/不打包符号链接目录；</li>
 *   <li>不支持 rar / 7z / xz 等格式；</li>
 *   <li>zip 文件名先按 UTF-8 读取，疑似乱码或解码失败时回退 GBK 再试一次（至少保证 UTF-8 中文名正确；
 *       极少数 GBK 文件名在按 UTF-8 解码时恰好不出现 '?'/扩展拉丁字符时可能漏判）；</li>
 *   <li>解压时单个条目失败（如 zip 加密/不支持的压缩方法/目标同名文件夹冲突/读写失败）计入 {@link Result#failed} 并继续；
 *       全部文件都失败（{@code files==0 && failed>0}，即使建出过空目录 dirs&gt;0）时整体 success=false 并清理本次新建内容；
 *       部分成功（files&gt;0）时 success=true 且 message 含「失败 N 项」。
 *       {@link Result#skipped} 只统计「已存在且不覆盖 / 不安全条目 / 符号链接等」，「失败条目」单独计入 failed，两者不重叠；</li>
 *   <li>压缩时单个源文件读取失败计入 failed；没有任何文件压缩成功且存在失败条目（{@code files==0 && failed>0}）时整体失败；
 *       部分成功时 message 含「失败 N 项」；</li>
 *   <li>取消/失败时被覆盖的旧文件无法还原，保持现状（可能为不完整的新内容）；</li>
 *   <li>压缩临时文件使用唯一名字 {@code ws-<destName>.<随机数>.part}（与目标同目录），只清理本次创建的临时文件，
 *       不会删除用户已有的 {@code <destName>.part}；进程被强杀时可能残留 {@code ws-*.part}（不会自动清理）；</li>
 *   <li>进度/bytes 统计口径：压缩的 totalBytes 与 bytes 含扫描时被跳过的源文件大小；解压的 bytes 为实际写出字节；</li>
 *   <li>不校验压缩包数字签名，不保留 NTFS/Unix 扩展属性。</li>
 * </ul>
 */
public final class ArchiveManager {

    /** 压缩格式：zip */
    public static final String FORMAT_ZIP = "zip";
    /** 压缩格式：tar.gz */
    public static final String FORMAT_TAR_GZ = "tar.gz";

    /** 压缩 / 解压进度回调（在后台线程被调用） */
    public interface ProgressListener {
        /**
         * 后台线程回调；totalBytes&lt;=0 表示总量未知（解压时传 -1）；filesDone 为已完成的文件数。
         *
         * @param currentName 当前正在处理的条目名（相对路径）
         * @param filesDone   已完成的文件数
         * @param doneBytes   已处理的字节数（解压=已写出；压缩=已读取的源字节）
         * @param totalBytes  压缩=源文件总字节（可能为 0）；解压=-1
         */
        void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes);
    }

    /** 取消信号；由调用方在后台线程之外置位，本类在条目之间与拷贝循环中频繁检查 */
    public interface CancelSignal {
        boolean isCancelled();
    }

    /** 压缩 / 解压结果；所有字段只读，errors 永不为 null（最多约 10 条） */
    public static final class Result {
        /** 是否成功完成（取消或失败时为 false） */
        public final boolean success;
        /** 是否被取消（取消时 success=false 且 cancelled=true） */
        public final boolean cancelled;
        /** 成功处理的文件数（取消时为取消前已完成的文件数） */
        public final int files;
        /** 目录数（解压=解压出的目录数；压缩=写入的文件夹条目数） */
        public final int dirs;
        /** 跳过的条目数（已存在且不覆盖 / 不安全条目 / 符号链接等）；与 failed 分开统计、不重叠 */
        public final int skipped;
        /**
         * 失败的条目数（单条目失败：坏条目 / 加密或不支持的压缩方法 / 读写失败 / 目标同名文件夹冲突等）。
         * 解压：files==0 且 failed&gt;0 时整体 success=false；部分成功时 success=true 且 message 含「失败 N 项」。
         * 压缩：源文件读取失败计入此字段；files==0 且 failed&gt;0 时整体失败。
         * 取消 / 致命失败时如实上报此前已失败的条目数；errors 最多 10 条，failed 可能大于 errors.size()。
         */
        public final int failed;
        /** 解压=已写出字节；压缩=源文件总字节 */
        public final long bytes;
        /** 压缩=压缩包绝对路径；解压=目标目录绝对路径（失败/取消时也尽量给出预期路径） */
        public final String outputPath;
        /** 中文一句话结果 / 错误，可直接展示 */
        public final String message;
        /** 少量错误说明（最多约 10 条，永不为 null） */
        public final List<String> errors;

        /**
         * 兼容旧调用的构造器（不传 failed，默认 failed=0）。
         * 参数顺序：({@code success, cancelled, files, dirs, skipped, bytes, outputPath, message, errors})。
         */
        public Result(boolean success, boolean cancelled, int files, int dirs, int skipped, long bytes,
                      String outputPath, String message, List<String> errors) {
            this(success, cancelled, files, dirs, skipped, 0, bytes, outputPath, message, errors);
        }

        /**
         * 完整构造器（带 failed 字段）。
         * 参数顺序：({@code success, cancelled, files, dirs, skipped, failed, bytes, outputPath, message, errors})。
         */
        public Result(boolean success, boolean cancelled, int files, int dirs, int skipped, int failed,
                      long bytes, String outputPath, String message, List<String> errors) {
            this.success = success;
            this.cancelled = cancelled;
            this.files = files;
            this.dirs = dirs;
            this.skipped = skipped;
            this.failed = failed;
            this.bytes = bytes;
            this.outputPath = outputPath;
            this.message = message == null ? "" : message;
            if (errors == null || errors.isEmpty()) {
                this.errors = Collections.emptyList();
            } else {
                this.errors = Collections.unmodifiableList(new ArrayList<String>(errors));
            }
        }
    }

    private static final String MSG_UNSUPPORTED = "暂不支持该压缩格式，支持 zip / tar / tar.gz / tar.bz2 / gz";
    private static final String MSG_CANCEL_EXTRACT = "已取消解压";
    private static final String MSG_CANCEL_COMPRESS = "已取消压缩";
    private static final String MSG_COMPRESS_INSIDE = "压缩包不能放在要压缩的文件夹里面";
    private static final String MSG_TOO_OLD_ANDROID = "当前系统版本过低，压缩/解压功能需要 Android 8.0 及以上";
    private static final String DEFAULT_GZ_OUTPUT = "解压结果";

    /** 拷贝缓冲区 / 取消检查粒度（64 KB，比要求的 256 KB 更密） */
    private static final int BUFFER_SIZE = 64 * 1024;
    /** errors 最多保留条数 */
    private static final int MAX_ERRORS = 10;
    /** 解压条目数上限（防压缩炸弹） */
    private static final int MAX_ENTRIES = 200000;
    /** 解压写出总字节上限：8 GiB（防压缩炸弹） */
    private static final long MAX_TOTAL_BYTES = 8L * 1024L * 1024L * 1024L;

    /** 命名辅助识别顺序：长后缀优先，避免 ".tar.gz" 被当成 ".gz" */
    private static final String[] ARCHIVE_SUFFIXES = {
            ".tar.gz", ".tar.bz2", ".tgz", ".tbz2", ".zip", ".tar", ".gz"
    };

    private ArchiveManager() {
        // 工具类，不实例化
    }

    // ===================== 命名辅助 =====================

    /**
     * 是否是可解压的压缩包（按后缀判断，不区分大小写）：
     * .zip / .tar / .tar.gz / .tgz / .tar.bz2 / .tbz2 / .gz。
     */
    public static boolean isSupportedArchive(String fileName) {
        return archiveFormatLabel(fileName) != null;
    }

    /**
     * 压缩格式标签：ZIP / TAR / TAR.GZ / TAR.BZ2 / GZ；不支持返回 null。
     * 例如 "a.tgz" 返回 "TAR.GZ"，"a.txt.gz" 返回 "GZ"。
     */
    public static String archiveFormatLabel(String fileName) {
        if (fileName == null) {
            return null;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) {
            return "TAR.GZ";
        }
        if (lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2")) {
            return "TAR.BZ2";
        }
        if (lower.endsWith(".zip")) {
            return "ZIP";
        }
        if (lower.endsWith(".tar")) {
            return "TAR";
        }
        if (lower.endsWith(".gz")) {
            return "GZ";
        }
        return null;
    }

    /**
     * 去掉压缩包后缀（不区分大小写），依次处理 .tar.gz / .tar.bz2 / .tgz / .tbz2 / .zip / .tar / .gz；
     * 其它名字原样返回。例："a.tar.gz"→"a"；"a.zip"→"a"；"note.txt.gz"→"note.txt"；"a.rar"→"a.rar"。
     */
    public static String stripArchiveExt(String fileName) {
        if (fileName == null) {
            return null;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (int i = 0; i < ARCHIVE_SUFFIXES.length; i++) {
            String suffix = ARCHIVE_SUFFIXES[i];
            if (lower.endsWith(suffix)) {
                return fileName.substring(0, fileName.length() - suffix.length());
            }
        }
        return fileName;
    }

    /**
     * 默认解压目录：{@code <archive 父目录>/<stripArchiveExt(name)>}。
     * 若该路径不存在、或是空目录，直接使用；否则依次尝试 {@code "<base> (1)"}、{@code "<base> (2)"}…；
     * 父目录为 null 时用 {@code new File(".")}。
     */
    public static File suggestExtractDir(File archive) {
        if (archive == null) {
            return null;
        }
        File parent = archive.getParentFile();
        if (parent == null) {
            parent = new File(".");
        }
        String base = sanitizeSuggestedName(stripArchiveExt(archive.getName()));
        if (base == null) {
            base = DEFAULT_GZ_OUTPUT;
        }
        File candidate = new File(parent, base);
        if (isUsableExtractDir(candidate)) {
            return candidate;
        }
        for (int i = 1; i < 100000; i++) {
            candidate = new File(parent, base + " (" + i + ")");
            if (isUsableExtractDir(candidate)) {
                return candidate;
            }
        }
        return new File(parent, base + " (" + System.currentTimeMillis() + ")");
    }

    /**
     * 默认压缩包路径：{@code <source 父目录>/<source 名字>.<zip|tar.gz>}；
     * 已存在则依次尝试 {@code "<名字> (1).<ext>"}、{@code "<名字> (2).<ext>"}…；source 名字为空用 "archive"。
     * format 为 {@link #FORMAT_TAR_GZ}（或 "tgz"）时后缀为 tar.gz，其它按 zip 处理。
     */
    public static File suggestArchiveFile(File source, String format) {
        if (source == null) {
            return null;
        }
        File parent = source.getParentFile();
        if (parent == null) {
            parent = new File(".");
        }
        String ext = normalizeCompressFormat(format);
        if (ext == null) {
            ext = FORMAT_ZIP;
        }
        String name = source.getName();
        if (name == null || name.isEmpty()) {
            name = "archive";
        }
        File candidate = new File(parent, name + "." + ext);
        for (int i = 1; candidate.exists() && i < 100000; i++) {
            candidate = new File(parent, name + " (" + i + ")." + ext);
        }
        return candidate;
    }

    // ===================== 解压 =====================

    /**
     * 解压 {@code archive} 到 {@code destDir}（同步执行，调用方放后台线程）。
     *
     * <p>目标目录不存在会自动创建；{@code destDir} 是已存在的普通文件时失败。
     * {@code overwrite=false} 时已存在的文件跳过并计入 skipped；{@code overwrite=true} 时覆盖。
     * 单个条目失败（坏条目 / 加密或不支持的压缩方法 / 读写失败 / 目标同名文件夹冲突）计入 failed 并继续，
     * 同时记录 errors（最多 10 条）；skipped 只统计已存在跳过 / 不安全条目 / 链接等，与 failed 不重叠。
     * 全部文件都失败（{@code files==0 && failed>0}，即使建出过空目录 dirs&gt;0）→ success=false、清理本次新建内容、
     * message 形如「解压失败：N 项未能解压（首条原因）」；部分成功（files&gt;0）→ success=true，message 追加「，失败 N 项」。
     * 致命错误（格式不支持、压缩包损坏、目标不可写）返回 success=false。
     * 取消后清理本次新建的文件和空目录，返回 success=false、cancelled=true、message="已取消解压"。
     *
     * @param archive   压缩包文件
     * @param destDir   目标目录（相对路径按当前工作目录解析；建议传绝对路径）
     * @param overwrite 是否覆盖已存在的文件
     * @param listener  进度回调，可为 null
     * @param cancel    取消信号，可为 null
     */
    public static Result extract(File archive, File destDir, boolean overwrite,
                                 ProgressListener listener, CancelSignal cancel) {
        final String outputPath = destDir == null ? null : destDir.getAbsolutePath();
        if (archive == null) {
            return failure("压缩包不存在", outputPath, null);
        }
        if (!archive.exists() || !archive.isFile()) {
            return failure("压缩包不存在或不是文件：" + archive.getName(), outputPath, null);
        }
        if (destDir == null) {
            return failure("未指定解压目标文件夹", null, null);
        }
        final String label = archiveFormatLabel(archive.getName());
        if (label == null) {
            return failure(MSG_UNSUPPORTED, outputPath, null);
        }
        if (destDir.exists() && !destDir.isDirectory()) {
            return failure("目标路径已存在同名文件，不是文件夹：" + destDir.getAbsolutePath(), outputPath, null);
        }
        if (destDir.exists() && !destDir.canWrite()) {
            return failure("目标文件夹不可写：" + destDir.getAbsolutePath(), outputPath, null);
        }
        if (isCancelled(cancel)) {
            return new Result(false, true, 0, 0, 0, 0, 0L, outputPath, MSG_CANCEL_EXTRACT,
                    Collections.<String>emptyList());
        }

        ExtractState st = new ExtractState(destDir, overwrite, listener, cancel);
        try {
            if (!ensureDirectory(destDir, st.createdDirs)) {
                cleanupCreated(Collections.<File>emptyList(), st.createdDirs);
                return failure("无法创建目标文件夹：" + destDir.getAbsolutePath(), outputPath, null);
            }
            String destCanonical = canonicalPath(destDir);
            st.destCanonical = destCanonical == null ? destDir.getAbsolutePath() : destCanonical;

            if ("ZIP".equals(label)) {
                extractZip(archive, st);
            } else if ("TAR".equals(label)) {
                extractTar(archive, st, null);
            } else if ("TAR.GZ".equals(label)) {
                extractTar(archive, st, "gz");
            } else if ("TAR.BZ2".equals(label)) {
                extractTar(archive, st, "bz2");
            } else if ("GZ".equals(label)) {
                extractGz(archive, st);
            } else {
                throw new FatalException(MSG_UNSUPPORTED);
            }
        } catch (CancelException e) {
            cleanupCreated(st.createdFiles, st.createdDirs);
            return new Result(false, true, st.files, st.dirs(), st.skipped, st.failed, st.bytes,
                    outputPath, MSG_CANCEL_EXTRACT, st.errors);
        } catch (FatalException e) {
            cleanupCreated(st.createdFiles, st.createdDirs);
            return new Result(false, false, 0, 0, st.skipped, st.failed, 0L,
                    outputPath, e.getMessage(), st.errors);
        } catch (RuntimeException e) {
            // 兜底：任何未预期异常都转成失败 Result，不把异常抛给 UI 线程调用方
            cleanupCreated(st.createdFiles, st.createdDirs);
            return new Result(false, false, 0, 0, st.skipped, st.failed, 0L,
                    outputPath, "解压失败：" + describe(e), st.errors);
        } catch (LinkageError e) {
            // Android 8.0 以下缺少 java.nio.file（commons-compress 1.27.1 依赖）：给出可读中文提示而不是崩溃
            cleanupCreated(st.createdFiles, st.createdDirs);
            return failure(MSG_TOO_OLD_ANDROID, outputPath, null);
        }

        // 全部失败：没有任何文件成功、但存在失败条目（即使压缩包里有目录条目建出过空目录 dirs>0）→ 整体失败并清理
        if (st.files == 0 && st.failed > 0) {
            cleanupCreated(st.createdFiles, st.createdDirs);
            String reason = st.firstFailure == null ? "未知原因" : abbreviate(st.firstFailure, 140);
            String failMessage = "解压失败：" + st.failed + " 项未能解压（" + reason + "）";
            return new Result(false, false, 0, 0, st.skipped, st.failed, 0L,
                    outputPath, failMessage, st.errors);
        }

        String message = "已解压 " + st.files + " 个文件到 " + destinationLabel(destDir);
        if (st.skipped > 0) {
            message += "，跳过 " + st.skipped + " 项";
        }
        if (st.failed > 0) {
            message += "，失败 " + st.failed + " 项";
        }
        return new Result(true, false, st.files, st.dirs(), st.skipped, st.failed, st.bytes,
                outputPath, message, st.errors);
    }

    // --------------------- ZIP 解压 ---------------------

    private static void extractZip(File archive, ExtractState st) throws CancelException, FatalException {
        OpenedZip opened;
        try {
            opened = openZip(archive, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException utf8NameError) {
            // UTF-8 解码文件名失败：退回 GBK 再试一次
            opened = openZipWithGbkOrFail(archive);
        } catch (IOException e) {
            throw new FatalException("无法打开压缩包（可能已损坏或不是有效的 ZIP 文件）：" + describe(e));
        }

        // UTF-8 能打开但文件名明显乱码（典型：GBK 编码且没有 EFS 标记的 zip）→ 换 GBK 再读一次
        if (looksGarbled(opened.entries)) {
            OpenedZip gbk = null;
            try {
                gbk = openZip(archive, gbkCharset());
            } catch (Exception ignored) {
                // GBK 也打不开时保留 UTF-8 结果（至少 ASCII 文件名可用）
            }
            if (gbk != null) {
                closeQuietly(opened.zipFile);
                opened = gbk;
            }
        }

        final OpenedZip oz = opened;
        try {
            for (int idx = 0; idx < oz.entries.size(); idx++) {
                if (isCancelled(st.cancel)) {
                    throw new CancelException();
                }
                if (st.entryCount >= MAX_ENTRIES) {
                    throw new FatalException("压缩包内条目过多（超过 " + MAX_ENTRIES + " 个），已停止解压");
                }
                st.entryCount++;
                final ZipArchiveEntry entry = oz.entries.get(idx);
                final String rawName = entry.getName();
                boolean isDir = entry.isDirectory()
                        || (rawName != null && (rawName.endsWith("/") || rawName.endsWith("\\")));
                if (isDir && isSelfDirectoryEntry(rawName)) {
                    // tar/zip 里常见的 "./" 根目录条目：不是越界，静默忽略
                    continue;
                }
                SafeTarget target = resolveEntryTarget(st.destDir, st.destCanonical, rawName);
                if (target == null) {
                    st.skipped++;
                    st.addError("跳过不安全的条目：" + abbreviate(rawName, 120));
                    continue;
                }
                String display = target.displayName;
                if (isZipSymlink(entry)) {
                    st.skipped++;
                    st.addError("跳过符号链接：" + abbreviate(display, 120));
                    continue;
                }
                if (isDir) {
                    extractDirectory(st, target, display);
                    continue;
                }
                EntryData data = new EntryData() {
                    @Override
                    public InputStream open() throws IOException {
                        return oz.zipFile.getInputStream(entry);
                    }
                };
                writeExtractFile(st, target, display, data, true);
            }
        } finally {
            closeQuietly(oz.zipFile);
        }
    }

    private static OpenedZip openZipWithGbkOrFail(File archive) throws FatalException {
        try {
            return openZip(archive, gbkCharset());
        } catch (IllegalArgumentException e) {
            throw new FatalException("压缩包中的文件名编码无法识别，无法解压");
        } catch (IOException e) {
            throw new FatalException("无法打开压缩包（可能已损坏或不是有效的 ZIP 文件）：" + describe(e));
        }
    }

    private static OpenedZip openZip(File archive, Charset charset) throws IOException {
        ZipFile zf = ZipFile.builder().setFile(archive).setCharset(charset).get();
        try {
            List<ZipArchiveEntry> list = new ArrayList<ZipArchiveEntry>();
            Enumeration<ZipArchiveEntry> en = zf.getEntries();
            while (en.hasMoreElements()) {
                list.add(en.nextElement());
            }
            return new OpenedZip(zf, list);
        } catch (RuntimeException e) {
            closeQuietly(zf);
            throw e;
        }
    }

    private static Charset gbkCharset() {
        try {
            return Charset.forName("GBK");
        } catch (RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }

    /**
     * 判断按 UTF-8 解出的文件名是否“明显乱码”。
     * 只检查没有 EFS（UTF-8 标记，0x800）的条目——带 EFS 的条目一定是 UTF-8，不会误判。
     * 实测 commons-compress 对无效 UTF-8 字节不会抛异常，而是替换成 '?' 或 Latin Extended / 希腊字母等乱码字符，
     * 因此用“? / U+FFFD / C1 控制符 / U+0100–U+04FF”作为回退 GBK 的信号。
     */
    private static boolean looksGarbled(List<ZipArchiveEntry> entries) {
        for (int i = 0; i < entries.size(); i++) {
            ZipArchiveEntry e = entries.get(i);
            int flags = 0;
            try {
                flags = e.getRawFlag();
            } catch (RuntimeException ignored) {
            }
            if ((flags & 0x800) != 0) {
                continue;
            }
            String name = e.getName();
            if (name == null) {
                continue;
            }
            for (int j = 0; j < name.length(); j++) {
                char c = name.charAt(j);
                if (c == '?' || c == '\uFFFD') {
                    return true;
                }
                if (c >= 0x0080 && c <= 0x009F) {
                    return true;
                }
                if (c >= 0x0100 && c <= 0x04FF) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isZipSymlink(ZipArchiveEntry entry) {
        try {
            int mode = entry.getUnixMode();
            return mode != 0 && (mode & 0170000) == 0120000;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // --------------------- TAR / TAR.GZ / TAR.BZ2 解压 ---------------------

    private static void extractTar(File archive, ExtractState st, String compression)
            throws CancelException, FatalException {
        InputStream raw = null;
        InputStream body = null;
        TarArchiveInputStream tin = null;
        try {
            raw = new BufferedInputStream(new FileInputStream(archive), BUFFER_SIZE);
            if ("gz".equals(compression)) {
                body = new GzipCompressorInputStream(raw, true);
            } else if ("bz2".equals(compression)) {
                body = new BZip2CompressorInputStream(raw, true);
            } else {
                body = raw;
            }
            tin = new TarArchiveInputStream(body, "UTF-8");
            final TarArchiveInputStream tarIn = tin;
            while (true) {
                if (isCancelled(st.cancel)) {
                    throw new CancelException();
                }
                final TarArchiveEntry entry;
                try {
                    entry = tarIn.getNextEntry();
                } catch (IOException e) {
                    throw new FatalException("解压失败：压缩包已损坏或无法读取（" + describe(e) + "）");
                }
                if (entry == null) {
                    break;
                }
                if (st.entryCount >= MAX_ENTRIES) {
                    throw new FatalException("压缩包内条目过多（超过 " + MAX_ENTRIES + " 个），已停止解压");
                }
                st.entryCount++;
                String rawName = entry.getName();
                if (entry.isDirectory() && isSelfDirectoryEntry(rawName)) {
                    continue;
                }
                SafeTarget target = resolveEntryTarget(st.destDir, st.destCanonical, rawName);
                if (target == null) {
                    st.skipped++;
                    st.addError("跳过不安全的条目：" + abbreviate(rawName, 120));
                    continue;
                }
                String display = target.displayName;
                if (entry.isSymbolicLink() || entry.isLink()) {
                    st.skipped++;
                    st.addError((entry.isSymbolicLink() ? "跳过符号链接：" : "跳过硬链接：")
                            + abbreviate(display, 120));
                    continue;
                }
                if (entry.isDirectory()) {
                    extractDirectory(st, target, display);
                    continue;
                }
                if (!entry.isFile()) {
                    st.skipped++;
                    st.addError("跳过特殊文件条目：" + abbreviate(display, 120));
                    continue;
                }
                EntryData data = new EntryData() {
                    @Override
                    public InputStream open() {
                        return tarIn;
                    }
                };
                writeExtractFile(st, target, display, data, false);
            }
        } catch (IOException e) {
            throw new FatalException("解压失败：压缩包已损坏或无法读取（" + describe(e) + "）");
        } finally {
            closeQuietly(tin != null ? tin : body);
            closeQuietly(raw);
        }
    }

    // --------------------- 单文件 .gz 解压 ---------------------

    private static void extractGz(File archive, ExtractState st) throws CancelException, FatalException {
        String outName = singleGzOutputName(archive);
        SafeTarget target = resolveEntryTarget(st.destDir, st.destCanonical, outName);
        if (target == null) {
            outName = DEFAULT_GZ_OUTPUT;
            target = resolveEntryTarget(st.destDir, st.destCanonical, outName);
        }
        if (target == null) {
            throw new FatalException("无法确定解压输出文件名");
        }
        if (target.file.isDirectory()) {
            if (!st.overwrite) {
                st.skipped++;
                st.entryCount++;
                safeProgress(st.listener, outName, st.files, st.bytes, -1L);
                return;
            }
            throw new FatalException("目标路径已存在同名文件夹，无法解压：" + outName);
        }
        st.entryCount++;
        if (target.file.exists() && !st.overwrite) {
            st.skipped++;
            safeProgress(st.listener, outName, st.files, st.bytes, -1L);
            return;
        }

        final boolean existedBefore = target.file.exists();
        if (!existedBefore) {
            st.createdFiles.add(target.file);
        }
        safeProgress(st.listener, outName, st.files, st.bytes, -1L);
        if (isCancelled(st.cancel)) {
            throw new CancelException();
        }

        InputStream in = null;
        FileOutputStream fos = null;
        long written = 0L;
        try {
            try {
                in = new GzipCompressorInputStream(
                        new BufferedInputStream(new FileInputStream(archive), BUFFER_SIZE), true);
            } catch (IOException e) {
                throw new FatalException("解压失败：压缩包已损坏或无法读取（" + describe(e) + "）");
            }
            try {
                fos = new FileOutputStream(target.file, false);
            } catch (IOException e) {
                throw new FatalException("无法写入目标文件：" + outName + "（" + describe(e) + "）");
            }
            try {
                written = copyExtract(in, fos, st, outName);
            } catch (IOException e) {
                throw new FatalException("解压失败：压缩包已损坏或无法读取（" + describe(e) + "）");
            }
        } finally {
            closeQuietly(fos);
            closeQuietly(in);
        }

        st.files++;
        st.bytes += written;
        safeProgress(st.listener, outName, st.files, st.bytes, -1L);
        if (isCancelled(st.cancel)) {
            throw new CancelException();
        }
    }

    // --------------------- 解压公共逻辑 ---------------------

    /** 单个文件条目的数据来源（ZIP 用 getInputStream，TAR 直接用当前流） */
    private interface EntryData {
        InputStream open() throws IOException;
    }

    /**
     * 处理目录条目：创建目录、计数、进度、取消检查。
     * 目录已存在视为正常；若同名路径是普通文件或无法创建，则计入 failed 并记错误。
     */
    private static void extractDirectory(ExtractState st, SafeTarget target, String display)
            throws CancelException {
        safeProgress(st.listener, display + "/", st.files, st.bytes, -1L);
        if (isCancelled(st.cancel)) {
            throw new CancelException();
        }
        int before = st.createdDirs.size();
        if (!ensureDirectory(target.file, st.createdDirs)) {
            st.recordFailure(display, "无法创建目录（可能存在同名文件）");
            return;
        }
        countCreatedDirs(st, before);
        st.countedDirs.add(target.canonical);
        if (isCancelled(st.cancel)) {
            throw new CancelException();
        }
    }

    /**
     * 写入一个文件条目：处理跳过 / 覆盖 / 创建父目录 / 取消 / 单条目失败 / 进度。
     * 单条目 IOException 或 RuntimeException（坏条目、加密/不支持的压缩方法、目标被占用等）
     * 计入 failed 并记 errors，然后继续后续条目，不中断整体解压。
     * 已存在且不覆盖计入 skipped（不计 failed）；目标同名文件夹冲突、父目录无法创建计入 failed。
     */
    private static void writeExtractFile(ExtractState st, SafeTarget target, String display,
                                         EntryData data, boolean closeInput)
            throws CancelException, FatalException {
        final File file = target.file;
        if (file.isDirectory()) {
            st.recordFailure(display, "目标已存在同名文件夹");
            return;
        }
        if (file.exists() && !st.overwrite) {
            st.skipped++;
            return;
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            int before = st.createdDirs.size();
            if (!ensureDirectory(parent, st.createdDirs)) {
                st.recordFailure(display, "无法创建父目录（可能存在同名文件）");
                return;
            }
            countCreatedDirs(st, before);
        }
        // 创建父目录后兜底再判断一次（防并发/同名变化）
        if (file.isDirectory()) {
            st.recordFailure(display, "目标已存在同名文件夹");
            return;
        }
        if (file.exists() && !st.overwrite) {
            st.skipped++;
            return;
        }

        final boolean newFile = !file.exists();
        if (newFile) {
            st.createdFiles.add(file);
        }
        safeProgress(st.listener, display, st.files, st.bytes, -1L);
        if (isCancelled(st.cancel)) {
            throw new CancelException();
        }

        InputStream in = null;
        FileOutputStream fos = null;
        long written = 0L;
        try {
            in = data.open();
            fos = new FileOutputStream(file, false);
            written = copyExtract(in, fos, st, display);
        } catch (CancelException e) {
            throw e;
        } catch (FatalException e) {
            throw e;
        } catch (IOException e) {
            // 坏条目 / 加密或不支持的压缩方法（UnsupportedZipFeatureException 也是 IOException）/ 目标被占用等
            if (newFile) {
                file.delete();
                st.createdFiles.remove(file);
            }
            st.recordFailure(display, describe(e));
            return;
        } catch (RuntimeException e) {
            // 其它单条目异常同样算失败条目，继续后续条目
            if (newFile) {
                file.delete();
                st.createdFiles.remove(file);
            }
            st.recordFailure(display, describe(e));
            return;
        } finally {
            if (closeInput) {
                closeQuietly(in);
            }
            closeQuietly(fos);
        }

        st.files++;
        st.bytes += written;
        safeProgress(st.listener, display, st.files, st.bytes, -1L);
        if (isCancelled(st.cancel)) {
            throw new CancelException();
        }
    }

    /**
     * 把当前条目数据从 in 拷贝到 out；每 64 KB 检查取消、累计上限并回调进度。
     * 进度：totalBytes 固定传 -1（解压总量未知）；filesDone 为当前已完成的文件数。
     */
    private static long copyExtract(InputStream in, OutputStream out, ExtractState st, String entryName)
            throws IOException, CancelException, FatalException {
        byte[] buf = new byte[BUFFER_SIZE];
        long written = 0L;
        while (true) {
            if (isCancelled(st.cancel)) {
                throw new CancelException();
            }
            int n = in.read(buf);
            if (n < 0) {
                break;
            }
            if (n == 0) {
                continue;
            }
            if (isCancelled(st.cancel)) {
                throw new CancelException();
            }
            out.write(buf, 0, n);
            written += n;
            if (st.bytes + written > MAX_TOTAL_BYTES) {
                throw new FatalException("解压内容超过 8 GB 限制，已停止解压");
            }
            safeProgress(st.listener, entryName, st.files, st.bytes + written, -1L);
            if (isCancelled(st.cancel)) {
                throw new CancelException();
            }
        }
        return written;
    }

    private static void countCreatedDirs(ExtractState st, int fromIndex) {
        for (int i = fromIndex; i < st.createdDirs.size(); i++) {
            String canonical = canonicalPath(st.createdDirs.get(i));
            if (canonical != null && !canonical.equals(st.destCanonical)) {
                st.countedDirs.add(canonical);
            }
        }
    }

    // ===================== 压缩 =====================

    /**
     * 压缩 {@code source} 到 {@code destFile}（同步执行，调用方放后台线程）。
     *
     * <p>format 支持 {@link #FORMAT_ZIP} 与 {@link #FORMAT_TAR_GZ}。
     * destFile 必须不存在（父目录会自动创建）；若 destFile 位于要压缩的源文件夹内部则失败。
     * 压缩文件夹时条目相对源文件夹（不含源文件夹名本身），空目录也会写入；单文件时条目就是文件名。
     * 先写同目录下的唯一临时文件 {@code ws-<destName>.<随机数>.part}（不会动用户已有的 {@code <destName>.part}），
     * 成功后 rename 成 destFile；失败/取消只删除本次创建的临时文件，不留下半成品 destFile。
     * 源文件读取失败计入 failed 并继续；若没有任何文件压缩成功且存在失败条目（{@code files==0 && failed>0}）→ 整体失败并清理；
     * 部分成功时 success=true，message 追加「，失败 N 项」。
     * 取消返回 success=false、cancelled=true、message="已取消压缩"，failed/计数如实上报取消前已处理量。
     *
     * @param source   源文件或源文件夹
     * @param destFile 目标压缩包（必须不存在）
     * @param format   {@link #FORMAT_ZIP} 或 {@link #FORMAT_TAR_GZ}
     * @param listener 进度回调，可为 null
     * @param cancel   取消信号，可为 null
     */
    public static Result compress(File source, File destFile, String format,
                                  ProgressListener listener, CancelSignal cancel) {
        final String outputPath = destFile == null ? null : destFile.getAbsolutePath();
        if (source == null || !source.exists()) {
            return failure("源文件或文件夹不存在", outputPath, null);
        }
        if (destFile == null) {
            return failure("未指定压缩包保存路径", null, null);
        }
        final String fmt = normalizeCompressFormat(format);
        if (fmt == null) {
            return failure("不支持的压缩格式：" + (format == null ? "（空）" : format) + "，支持 zip / tar.gz",
                    outputPath, null);
        }
        if (destFile.exists()) {
            return failure("目标文件已存在：" + destFile.getName(), outputPath, null);
        }
        final boolean sourceIsDir = source.isDirectory();
        if (sourceIsDir) {
            try {
                String srcCanonical = source.getCanonicalPath();
                String dstCanonical = destFile.getCanonicalPath();
                if (dstCanonical.equals(srcCanonical) || isInside(srcCanonical, dstCanonical)) {
                    return failure(MSG_COMPRESS_INSIDE, outputPath, null);
                }
            } catch (IOException e) {
                String srcAbs = source.getAbsolutePath();
                String dstAbs = destFile.getAbsolutePath();
                if (dstAbs.equals(srcAbs) || dstAbs.startsWith(srcAbs + File.separator)) {
                    return failure(MSG_COMPRESS_INSIDE, outputPath, null);
                }
            }
        }

        final List<String> errors = new ArrayList<String>();
        final int[] skippedRef = new int[1];
        final List<CompressEntry> entries;
        try {
            entries = buildCompressPlan(source, cancel, errors, skippedRef);
        } catch (CancelException e) {
            return new Result(false, true, 0, 0, skippedRef[0], 0L, outputPath, MSG_CANCEL_COMPRESS, errors);
        } catch (RuntimeException e) {
            return failure("压缩失败：" + describe(e), outputPath, errors);
        }
        int skipped = skippedRef[0];
        if (entries.isEmpty() && skipped > 0) {
            return failure("压缩失败：没有可读取的文件", outputPath, errors);
        }
        if (isCancelled(cancel)) {
            return new Result(false, true, 0, 0, skipped, 0L, outputPath, MSG_CANCEL_COMPRESS, errors);
        }

        long totalBytes = 0L;
        for (int i = 0; i < entries.size(); i++) {
            CompressEntry ce = entries.get(i);
            if (!ce.dir) {
                totalBytes += ce.size;
            }
        }

        File parent = destFile.getParentFile();
        if (parent == null) {
            parent = new File(".");
        }
        List<File> createdDirs = new ArrayList<File>();
        if (!ensureDirectory(parent, createdDirs)) {
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return failure("无法创建压缩包保存目录：" + parent.getAbsolutePath(), outputPath, errors);
        }
        // 唯一临时文件：File.createTempFile 原子创建，避免覆盖/删除用户已有的 <destName>.part，
        // 也避免并发/旧 worker 互相删对方的临时文件。只清理本次创建的 temp。
        final File temp;
        try {
            temp = File.createTempFile("ws-" + destFile.getName() + ".", ".part", parent);
        } catch (IOException e) {
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return failure("无法创建压缩临时文件：" + describe(e), outputPath, errors);
        } catch (RuntimeException e) {
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return failure("无法创建压缩临时文件：" + describe(e), outputPath, errors);
        }

        final boolean isZip = FORMAT_ZIP.equals(fmt);
        OutputStream fileOut = null;
        ZipArchiveOutputStream zos = null;
        GZIPOutputStream gzos = null;
        TarArchiveOutputStream tos = null;
        int filesDone = 0;
        int dirsDone = 0;
        int failed = 0;
        String firstFailure = null;
        long doneBytes = 0L;

        try {
            fileOut = new BufferedOutputStream(new FileOutputStream(temp), BUFFER_SIZE);
            if (isZip) {
                zos = new ZipArchiveOutputStream(fileOut);
                zos.setEncoding("UTF-8");
                zos.setUseLanguageEncodingFlag(true);
            } else {
                gzos = new GZIPOutputStream(fileOut);
                tos = new TarArchiveOutputStream(gzos, "UTF-8");
                tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                tos.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            }

            for (int i = 0; i < entries.size(); i++) {
                if (isCancelled(cancel)) {
                    throw new CancelException();
                }
                final CompressEntry ce = entries.get(i);
                if (ce.dir) {
                    safeProgress(listener, ce.name, filesDone, doneBytes, totalBytes);
                    if (isCancelled(cancel)) {
                        throw new CancelException();
                    }
                    if (zos != null) {
                        ZipArchiveEntry ze = new ZipArchiveEntry(ce.name);
                        ze.setSize(0L);
                        ze.setTime(ce.file.lastModified());
                        ze.setUnixMode(040755);
                        zos.putArchiveEntry(ze);
                        zos.closeArchiveEntry();
                    } else {
                        TarArchiveEntry te = new TarArchiveEntry(ce.name);
                        te.setMode(040755);
                        te.setSize(0L);
                        te.setModTime(ce.file.lastModified());
                        tos.putArchiveEntry(te);
                        tos.closeArchiveEntry();
                    }
                    dirsDone++;
                    safeProgress(listener, ce.name, filesDone, doneBytes, totalBytes);
                    if (isCancelled(cancel)) {
                        throw new CancelException();
                    }
                    continue;
                }

                FileInputStream fin = null;
                try {
                    fin = new FileInputStream(ce.file);
                } catch (IOException e) {
                    // 源文件打不开：计入 failed（不计 skipped），继续其余条目；全部失败时下面会整体失败
                    failed++;
                    if (firstFailure == null) {
                        firstFailure = abbreviate(ce.name, 120) + "：" + describe(e);
                    }
                    addError(errors, "压缩失败：" + abbreviate(ce.name, 120) + "（" + describe(e) + "）");
                    continue;
                }
                try {
                    final OutputStream entryOut;
                    final long limit = ce.size;
                    if (zos != null) {
                        ZipArchiveEntry ze = new ZipArchiveEntry(ce.name);
                        ze.setTime(ce.file.lastModified());
                        ze.setUnixMode(0100644);
                        zos.putArchiveEntry(ze);
                        entryOut = zos;
                    } else {
                        TarArchiveEntry te = new TarArchiveEntry(ce.name);
                        te.setMode(0100644);
                        te.setSize(limit);
                        te.setModTime(ce.file.lastModified());
                        tos.putArchiveEntry(te);
                        entryOut = tos;
                    }
                    safeProgress(listener, ce.name, filesDone, doneBytes, totalBytes);
                    if (isCancelled(cancel)) {
                        throw new CancelException();
                    }
                    byte[] buf = new byte[BUFFER_SIZE];
                    long copied = 0L;
                    while (true) {
                        if (isCancelled(cancel)) {
                            throw new CancelException();
                        }
                        int n = fin.read(buf);
                        if (n < 0) {
                            break;
                        }
                        if (n == 0) {
                            continue;
                        }
                        if (tos != null && copied + n > limit) {
                            // 文件在压缩期间变长：只写计划大小，保证 tar 头里的 size 一致
                            n = (int) (limit - copied);
                            if (n <= 0) {
                                break;
                            }
                        }
                        if (isCancelled(cancel)) {
                            throw new CancelException();
                        }
                        entryOut.write(buf, 0, n);
                        copied += n;
                        doneBytes += n;
                        safeProgress(listener, ce.name, filesDone, doneBytes, totalBytes);
                        if (isCancelled(cancel)) {
                            throw new CancelException();
                        }
                        if (tos != null && copied >= limit) {
                            break;
                        }
                    }
                    if (tos != null && copied < limit) {
                        // 文件在压缩期间变短：补 0 到声明大小，保证 tar 结构合法
                        byte[] zeros = new byte[BUFFER_SIZE];
                        long pad = limit - copied;
                        while (pad > 0) {
                            int n = (int) Math.min(zeros.length, pad);
                            entryOut.write(zeros, 0, n);
                            pad -= n;
                            doneBytes += n;
                        }
                    }
                    if (zos != null) {
                        zos.closeArchiveEntry();
                    } else {
                        tos.closeArchiveEntry();
                    }
                    filesDone++;
                    safeProgress(listener, ce.name, filesDone, doneBytes, totalBytes);
                    if (isCancelled(cancel)) {
                        throw new CancelException();
                    }
                } catch (CancelException e) {
                    throw e;
                } catch (IOException e) {
                    // 读取源文件/写入压缩包中途出错：该条目计入 failed，且压缩包已无法保证完整 → 致命失败并清理
                    failed++;
                    if (firstFailure == null) {
                        firstFailure = abbreviate(ce.name, 120) + "：" + describe(e);
                    }
                    addError(errors, "压缩失败：" + abbreviate(ce.name, 120) + "（" + describe(e) + "）");
                    throw new FatalException("压缩失败：处理文件 " + abbreviate(ce.name, 120)
                            + " 时出错（" + describe(e) + "）");
                } finally {
                    closeQuietly(fin);
                }
            }

            if (isCancelled(cancel)) {
                throw new CancelException();
            }
            if (filesDone == 0 && dirsDone == 0 && skipped > 0) {
                throw new FatalException("压缩失败：没有可读取的文件");
            }
            // 全部失败：没有任何文件压缩成功且存在失败条目（即使只写入过空目录条目）→ 整体失败并清理，不报成功
            if (filesDone == 0 && failed > 0) {
                throw new FatalException("压缩失败：" + failed + " 项未能压缩（"
                        + abbreviate(firstFailure == null ? "未知原因" : firstFailure, 140) + "）");
            }
            if (zos != null) {
                zos.finish();
                zos.close();
                zos = null;
            }
            if (tos != null) {
                tos.finish();
                tos.close();
                tos = null;
            }
            closeQuietly(fileOut);
            fileOut = null;
            closeQuietly(gzos);
            gzos = null;
        } catch (CancelException e) {
            closeCompressStreams(zos, tos, gzos, fileOut);
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, true, filesDone, dirsDone, skipped, failed, doneBytes,
                    outputPath, MSG_CANCEL_COMPRESS, errors);
        } catch (FatalException e) {
            closeCompressStreams(zos, tos, gzos, fileOut);
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, false, 0, 0, skipped, failed, 0L, outputPath, e.getMessage(), errors);
        } catch (IOException e) {
            closeCompressStreams(zos, tos, gzos, fileOut);
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, false, 0, 0, skipped, failed, 0L, outputPath,
                    "压缩失败：" + describe(e), errors);
        } catch (RuntimeException e) {
            closeCompressStreams(zos, tos, gzos, fileOut);
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, false, 0, 0, skipped, failed, 0L, outputPath,
                    "压缩失败：" + describe(e), errors);
        } catch (LinkageError e) {
            // Android 8.0 以下缺少 java.nio.file（commons-compress 1.27.1 依赖）：给出可读中文提示而不是崩溃
            closeCompressStreams(zos, tos, gzos, fileOut);
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return failure(MSG_TOO_OLD_ANDROID, outputPath, null);
        }

        // 全部写完：改名成目标文件（先再确认一次目标不存在，避免覆盖别人刚创建的文件）
        if (isCancelled(cancel)) {
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, true, filesDone, dirsDone, skipped, failed, doneBytes,
                    outputPath, MSG_CANCEL_COMPRESS, errors);
        }
        if (destFile.exists()) {
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, false, 0, 0, skipped, failed, 0L, outputPath,
                    "目标文件已存在：" + destFile.getName(), errors);
        }
        if (!temp.renameTo(destFile)) {
            temp.delete();
            cleanupCreated(Collections.<File>emptyList(), createdDirs);
            return new Result(false, false, 0, 0, skipped, failed, 0L, outputPath,
                    "压缩失败：无法生成压缩包文件（重命名失败）", errors);
        }

        String message = "已压缩 " + filesDone + " 个文件";
        if (dirsDone > 0) {
            message += "、" + dirsDone + " 个文件夹";
        }
        message += "（" + formatSize(totalBytes) + "）";
        if (skipped > 0) {
            message += "，跳过 " + skipped + " 项";
        }
        if (failed > 0) {
            message += "，失败 " + failed + " 项";
        }
        return new Result(true, false, filesDone, dirsDone, skipped, failed, totalBytes, outputPath, message, errors);
    }

    // --------------------- 压缩：扫描源 ---------------------

    private static final class CompressEntry {
        final File file;
        /** 条目名：相对源文件夹，'/' 分隔；目录以 '/' 结尾 */
        final String name;
        final boolean dir;
        final long size;

        CompressEntry(File file, String name, boolean dir, long size) {
            this.file = file;
            this.name = name;
            this.dir = dir;
            this.size = size;
        }
    }

    /**
     * 遍历源，生成压缩条目与源文件总字节数。
     * 排序稳定（同一目录内按名字排序）；不跟随目录符号链接，用已访问 canonical 集合防循环。
     */
    private static List<CompressEntry> buildCompressPlan(File source, CancelSignal cancel,
                                                         List<String> errors, int[] skippedRef)
            throws CancelException {
        List<CompressEntry> entries = new ArrayList<CompressEntry>();
        if (!source.isDirectory()) {
            String name = sanitizeEntryName(source.getName());
            if (name.isEmpty()) {
                name = "file";
            }
            long size = source.length();
            if (size < 0) {
                size = 0;
            }
            entries.add(new CompressEntry(source, name, false, size));
            return entries;
        }
        String rootCanonical = canonicalPath(source);
        if (rootCanonical == null) {
            rootCanonical = source.getAbsolutePath();
        }
        Set<String> visited = new HashSet<String>();
        visited.add(rootCanonical);
        scanCompressDirectory(source, rootCanonical, "", visited, entries, cancel, errors, skippedRef);
        return entries;
    }

    private static void scanCompressDirectory(File dir, String dirCanonical, String prefix,
                                              Set<String> visited, List<CompressEntry> entries,
                                              CancelSignal cancel, List<String> errors, int[] skippedRef)
            throws CancelException {
        if (isCancelled(cancel)) {
            throw new CancelException();
        }
        File[] children;
        try {
            children = dir.listFiles();
        } catch (SecurityException e) {
            children = null;
        }
        final String dirLabel = prefix.isEmpty() ? dir.getName() : prefix;
        if (children == null) {
            skippedRef[0]++;
            addError(errors, "无法读取文件夹：" + abbreviate(dirLabel, 120));
            return;
        }
        Arrays.sort(children, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                String na = a == null ? "" : a.getName();
                String nb = b == null ? "" : b.getName();
                return na.compareTo(nb);
            }
        });
        for (int i = 0; i < children.length; i++) {
            if (isCancelled(cancel)) {
                throw new CancelException();
            }
            File child = children[i];
            if (child == null) {
                continue;
            }
            String childName = child.getName();
            if (childName == null || childName.isEmpty()) {
                continue;
            }
            String safeName = sanitizeEntryName(childName);
            if (safeName.isEmpty()) {
                continue;
            }
            String rel = prefix.isEmpty() ? safeName : prefix + "/" + safeName;

            boolean childIsDir;
            try {
                childIsDir = child.isDirectory();
            } catch (SecurityException e) {
                childIsDir = false;
            }
            if (childIsDir) {
                String childCanonical = canonicalPath(child);
                if (childCanonical == null) {
                    skippedRef[0]++;
                    addError(errors, "跳过无法访问的文件夹：" + abbreviate(rel, 120));
                    continue;
                }
                String expected = childCanonicalExpectation(dirCanonical, childName);
                if (expected != null && !samePath(childCanonical, expected)) {
                    // canonical 与“父目录 + 名字”不一致：说明是符号链接目录 / junction，不跟随
                    skippedRef[0]++;
                    addError(errors, "跳过符号链接目录：" + abbreviate(rel, 120));
                    continue;
                }
                if (!visited.add(childCanonical)) {
                    skippedRef[0]++;
                    addError(errors, "跳过重复或循环的目录：" + abbreviate(rel, 120));
                    continue;
                }
                entries.add(new CompressEntry(child, rel + "/", true, 0L));
                scanCompressDirectory(child, childCanonical, rel, visited, entries, cancel, errors, skippedRef);
            } else {
                boolean childIsFile;
                try {
                    childIsFile = child.isFile();
                } catch (SecurityException e) {
                    childIsFile = false;
                }
                if (childIsFile) {
                    long size = child.length();
                    if (size < 0) {
                        size = 0;
                    }
                    entries.add(new CompressEntry(child, rel, false, size));
                } else {
                    skippedRef[0]++;
                    addError(errors, "跳过特殊文件或失效链接：" + abbreviate(rel, 120));
                }
            }
        }
    }

    // ===================== 通用工具 =====================

    private static final class ExtractState {
        final File destDir;
        String destCanonical = "";
        final boolean overwrite;
        final ProgressListener listener;
        final CancelSignal cancel;
        final List<String> errors = new ArrayList<String>();
        /** 本次新建的文件（取消/失败时删除；被覆盖的旧文件不在此列） */
        final List<File> createdFiles = new ArrayList<File>();
        /** 本次新建的目录，按“浅 → 深”记录（取消/失败时倒序删除） */
        final List<File> createdDirs = new ArrayList<File>();
        /** 已计数目录（canonical path） */
        final Set<String> countedDirs = new HashSet<String>();
        int files;
        /** 已存在跳过 / 不安全条目 / 链接等（不计 failed） */
        int skipped;
        /** 单条目失败数（不计 skipped） */
        int failed;
        /** 首条失败原因（如「bad.txt：Unsupported compression method 99」），用于「全部失败」时的 message */
        String firstFailure;
        long bytes;
        int entryCount;

        ExtractState(File destDir, boolean overwrite, ProgressListener listener, CancelSignal cancel) {
            this.destDir = destDir;
            this.overwrite = overwrite;
            this.listener = listener;
            this.cancel = cancel;
        }

        int dirs() {
            return countedDirs.size();
        }

        void addError(String message) {
            ArchiveManager.addError(errors, message);
        }

        /**
         * 记录一个失败条目：failed++；errors 最多保留 10 条；firstFailure 始终记录首条原因
         * （即使 errors 已满也要能给出失败原因）。
         */
        void recordFailure(String display, String reason) {
            failed++;
            String safeName = abbreviate(display, 120);
            String safeReason = abbreviate(reason, 160);
            if (firstFailure == null) {
                firstFailure = safeName + "：" + abbreviate(reason, 120);
            }
            addError("解压失败：" + safeName + "（" + safeReason + "）");
        }
    }

    private static final class SafeTarget {
        final File file;
        final String canonical;
        /** 归一化后的相对显示名（'/' 分隔，无前导斜杠，无 . / .. 段） */
        final String displayName;

        SafeTarget(File file, String canonical, String displayName) {
            this.file = file;
            this.canonical = canonical;
            this.displayName = displayName;
        }
    }

    private static final class OpenedZip {
        final ZipFile zipFile;
        final List<ZipArchiveEntry> entries;

        OpenedZip(ZipFile zipFile, List<ZipArchiveEntry> entries) {
            this.zipFile = zipFile;
            this.entries = entries;
        }
    }

    /** 内部：取消控制流 */
    private static final class CancelException extends Exception {
        private static final long serialVersionUID = 1L;

        CancelException() {
            super("cancelled");
        }
    }

    /** 内部：致命错误（直接决定 success=false 的失败） */
    private static final class FatalException extends Exception {
        private static final long serialVersionUID = 1L;

        FatalException(String message) {
            super(message);
        }
    }

    private static Result failure(String message, String outputPath, List<String> errors) {
        return new Result(false, false, 0, 0, 0, 0L, outputPath, message, errors);
    }

    /**
     * 把压缩包条目名解析为 destDir 内的安全目标路径；任何可疑路径返回 null（调用方跳过并记 errors）。
     *
     * <p>规则：反斜杠统一成 '/'；拒绝绝对路径（前导 '/'）、盘符（第二字符 ':'）、NUL、含 ':' 的路径段、
     * 任何 '..' 路径段；忽略 '.' 与空段；最终用 canonical path 校验必须严格位于 destDir 之下
     * （可防止已存在的符号链接把写入带出目标目录）。目录条目名末尾的 '/' 会被忽略。
     */
    private static SafeTarget resolveEntryTarget(File destDir, String destCanonical, String rawName) {
        if (rawName == null || destCanonical == null || destCanonical.isEmpty()) {
            return null;
        }
        String name = rawName.replace('\\', '/');
        if (name.isEmpty()) {
            return null;
        }
        if (name.charAt(0) == '/') {
            return null;
        }
        if (name.length() >= 2 && name.charAt(1) == ':') {
            return null;
        }
        if (name.indexOf('\0') >= 0) {
            return null;
        }
        String[] parts = name.split("/", -1);
        StringBuilder rel = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                return null;
            }
            if (part.indexOf(':') >= 0) {
                return null;
            }
            if (rel.length() > 0) {
                rel.append('/');
            }
            rel.append(part);
        }
        if (rel.length() == 0) {
            return null;
        }
        String relPath = rel.toString();
        File target = new File(destDir, relPath.replace('/', File.separatorChar));
        String canonical = canonicalPath(target);
        if (canonical == null) {
            return null;
        }
        if (!isInside(destCanonical, canonical) || samePath(canonical, destCanonical)) {
            return null;
        }
        return new SafeTarget(target, canonical, relPath);
    }

    /** childCanonical 是否位于 dirCanonical 之内（含相等）；Windows 下大小写不敏感兜底。 */
    private static boolean isInside(String dirCanonical, String childCanonical) {
        if (dirCanonical == null || childCanonical == null) {
            return false;
        }
        if (childCanonical.equals(dirCanonical)) {
            return true;
        }
        String prefix = dirCanonical.endsWith(File.separator) ? dirCanonical : dirCanonical + File.separator;
        if (childCanonical.startsWith(prefix)) {
            return true;
        }
        if (File.separatorChar == '\\') {
            String d = dirCanonical.toLowerCase(Locale.ROOT);
            String c = childCanonical.toLowerCase(Locale.ROOT);
            if (c.equals(d)) {
                return true;
            }
            String p = d.endsWith("\\") ? d : d + "\\";
            return c.startsWith(p);
        }
        return false;
    }

    private static boolean samePath(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        return File.separatorChar == '\\' && a.equalsIgnoreCase(b);
    }

    /** 目录符号链接判断：期望的 canonical 应为 “父目录 canonical + 分隔符 + 子目录名”。 */
    private static String childCanonicalExpectation(String parentCanonical, String childName) {
        if (parentCanonical == null || childName == null) {
            return null;
        }
        if (parentCanonical.endsWith(File.separator)) {
            return parentCanonical + childName;
        }
        return parentCanonical + File.separator + childName;
    }

    /**
     * 确保 dir 存在（逐级创建）；新建的目录按“浅 → 深”顺序加入 createdDirs，供取消/失败时倒序删除。
     * 若沿途遇到同名普通文件或无法创建，返回 false。
     */
    private static boolean ensureDirectory(File dir, List<File> createdDirs) {
        if (dir == null) {
            return false;
        }
        if (dir.isDirectory()) {
            return true;
        }
        if (dir.exists()) {
            return false; // 同名普通文件
        }
        List<File> missing = new ArrayList<File>();
        File cur = dir;
        while (cur != null && !cur.exists()) {
            missing.add(cur);
            cur = cur.getParentFile();
        }
        if (cur != null && !cur.isDirectory()) {
            return false; // 祖先路径上有同名普通文件
        }
        for (int i = missing.size() - 1; i >= 0; i--) {
            File d = missing.get(i);
            if (d.mkdir()) {
                if (createdDirs != null) {
                    createdDirs.add(d);
                }
            } else if (!d.isDirectory()) {
                if (d.mkdirs() && d.isDirectory()) {
                    if (createdDirs != null) {
                        createdDirs.add(d);
                    }
                } else {
                    return false;
                }
            }
        }
        return dir.isDirectory();
    }

    /**
     * 清理本次新建的文件与目录：先删新建文件，再倒序删新建目录（只删空目录，原存在的文件/目录不受影响）。
     * 被覆盖的旧文件不在此列，保持现状。
     */
    private static void cleanupCreated(List<File> createdFiles, List<File> createdDirs) {
        if (createdFiles != null) {
            for (int i = createdFiles.size() - 1; i >= 0; i--) {
                File f = createdFiles.get(i);
                try {
                    if (f != null && f.exists() && !f.isDirectory()) {
                        f.delete();
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        if (createdDirs != null) {
            for (int i = createdDirs.size() - 1; i >= 0; i--) {
                File d = createdDirs.get(i);
                try {
                    if (d != null && d.isDirectory()) {
                        d.delete(); // 非空目录 delete 会失败，保留原存在内容
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static void closeCompressStreams(Closeable... streams) {
        if (streams == null) {
            return;
        }
        for (int i = 0; i < streams.length; i++) {
            closeQuietly(streams[i]);
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (IOException ignored) {
        } catch (RuntimeException ignored) {
        }
    }

    private static boolean isCancelled(CancelSignal cancel) {
        if (cancel == null) {
            return false;
        }
        try {
            return cancel.isCancelled();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void safeProgress(ProgressListener listener, String currentName, int filesDone,
                                     long doneBytes, long totalBytes) {
        if (listener == null) {
            return;
        }
        try {
            listener.onProgress(currentName, filesDone, doneBytes, totalBytes);
        } catch (RuntimeException ignored) {
            // 进度回调异常不影响压缩/解压本身
        }
    }

    private static String canonicalPath(File file) {
        if (file == null) {
            return null;
        }
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 压缩格式归一化：zip / tar.gz（含 tgz）；其它返回 null。 */
    private static String normalizeCompressFormat(String format) {
        if (format == null) {
            return null;
        }
        String f = format.trim().toLowerCase(Locale.ROOT);
        if (FORMAT_ZIP.equals(f)) {
            return FORMAT_ZIP;
        }
        if (FORMAT_TAR_GZ.equals(f) || "tgz".equals(f)) {
            return FORMAT_TAR_GZ;
        }
        return null;
    }

    /**
     * 清理条目名（用于压缩时写入压缩包）：'\\'、'/'、':'、NUL 替换为 '_'，
     * 避免在另一平台解压时被当成路径分隔符/盘符；"." / ".." 替换为 "_"。
     */
    private static String sanitizeEntryName(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '\\' || c == '/' || c == ':' || c == '\0') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String s = sb.toString();
        if (s.equals(".") || s.equals("..")) {
            return "_";
        }
        return s;
    }

    /** 单文件 .gz 的输出文件名：去掉 .gz；为空/含路径分隔符/盘符/冒号/以点结尾等异常情况回退为“解压结果”。 */
    private static String singleGzOutputName(File archive) {
        String base = stripArchiveExt(archive.getName());
        if (base == null) {
            base = "";
        }
        if (base.isEmpty() || base.equals(".") || base.equals("..") || base.trim().isEmpty()) {
            return DEFAULT_GZ_OUTPUT;
        }
        if (base.indexOf('/') >= 0 || base.indexOf('\\') >= 0 || base.indexOf(':') >= 0
                || base.indexOf('\0') >= 0) {
            return DEFAULT_GZ_OUTPUT;
        }
        if (base.endsWith(".") || base.endsWith(" ")) {
            return DEFAULT_GZ_OUTPUT;
        }
        return base;
    }

    /** 默认解压目录名清理：空/./.. 返回 null；路径分隔符/盘符替换为 '_'；去掉结尾的点与空格（Windows 限制）。 */
    private static String sanitizeSuggestedName(String name) {
        if (name == null) {
            return null;
        }
        String n = name;
        if (n.isEmpty() || n.equals(".") || n.equals("..") || n.trim().isEmpty()) {
            return null;
        }
        if (n.indexOf('/') >= 0 || n.indexOf('\\') >= 0 || n.indexOf(':') >= 0 || n.indexOf('\0') >= 0) {
            StringBuilder sb = new StringBuilder(n.length());
            for (int i = 0; i < n.length(); i++) {
                char c = n.charAt(i);
                if (c == '/' || c == '\\' || c == ':' || c == '\0') {
                    sb.append('_');
                } else {
                    sb.append(c);
                }
            }
            n = sb.toString();
        }
        while (n.endsWith(".") || n.endsWith(" ")) {
            n = n.substring(0, n.length() - 1);
        }
        if (n.isEmpty() || n.equals(".") || n.equals("..") || n.trim().isEmpty()) {
            return null;
        }
        return n;
    }

    private static boolean isUsableExtractDir(File dir) {
        if (dir == null) {
            return false;
        }
        if (!dir.exists()) {
            return true;
        }
        if (!dir.isDirectory()) {
            return false;
        }
        File[] children = dir.listFiles();
        return children != null && children.length == 0;
    }

    /** 形如 "."、"./"、"././" 的根目录条目：不是越界，静默忽略。 */
    private static boolean isSelfDirectoryEntry(String rawName) {
        if (rawName == null) {
            return false;
        }
        String n = rawName.replace('\\', '/');
        if (n.isEmpty() || n.charAt(0) == '/') {
            return false;
        }
        if (n.length() >= 2 && n.charAt(1) == ':') {
            return false;
        }
        if (n.indexOf('\0') >= 0) {
            return false;
        }
        boolean sawDot = false;
        String[] parts = n.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty()) {
                continue;
            }
            if (part.equals(".")) {
                sawDot = true;
                continue;
            }
            return false;
        }
        return sawDot;
    }

    private static void addError(List<String> errors, String message) {
        if (errors != null && errors.size() < MAX_ERRORS) {
            errors.add(message);
        }
    }

    private static String destinationLabel(File destDir) {
        if (destDir == null) {
            return "";
        }
        String name = destDir.getName();
        if (name != null && !name.isEmpty()) {
            return name;
        }
        return destDir.getAbsolutePath();
    }

    private static String formatSize(long bytes) {
        if (bytes < 0) {
            bytes = 0;
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String m = t.getMessage();
        if (m == null || m.isEmpty()) {
            m = t.getClass().getSimpleName();
        }
        return abbreviate(m, 200);
    }

    /** 截断过长的名字/错误信息，并把控制字符替换成 '?'，避免污染对话框显示。 */
    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        if (max <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(s.length(), max + 1));
        for (int i = 0; i < s.length() && sb.length() < max; i++) {
            char c = s.charAt(i);
            sb.append(c < 0x20 ? '?' : c);
        }
        if (s.length() > sb.length()) {
            sb.append('…');
        }
        return sb.toString();
    }
}
