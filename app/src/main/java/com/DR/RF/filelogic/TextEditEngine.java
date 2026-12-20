package com.DR.RF.filelogic;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Whale AI「文本精细编辑」工具的纯 Java 核心（不依赖 Android；只用 java.io / java.nio.charset，
 * 不使用 API 26 才有的 java.nio.file，minSdk 21 可用）。
 *
 * <p>提供 5 个操作：字面替换 {@link #replace}、末尾追加 {@link #append}、按行插入 {@link #insertLines}、
 * 替换连续行 {@link #replaceLines}、删除连续行 {@link #deleteLines}。所有方法同步执行、不向调用方抛异常
 * （IO / 参数 / 编码错误都返回 success=false 和中文 message）。</p>
 *
 * <h3>安全写入</h3>
 * <ul>
 *   <li>先把新内容写成同目录临时文件，再 rename 覆盖目标；直接 rename 失败时（典型是 Windows 上
 *       目标已存在），先把旧文件改名为隐藏的回滚文件，再把临时文件改名为目标名，成功后再删除回滚文件；
 *       第二步失败则把回滚文件改回原名。并发/断电不是事务级的，但普通失败不会留下半截文件。</li>
 *   <li>backup=true 时先在同目录写 {@code <原文件名>.whale.bak}（已有则覆盖为本次的旧内容）；备份失败
 *       （包括备份路径被文件夹占用）立即中止，不改原文件。backup=false 不创建也不删除已有备份。</li>
 *   <li>失败时尽量保证原文件未被修改；若极端情况下回滚也失败，message 会给出回滚文件的位置。</li>
 * </ul>
 *
 * <h3>编码与换行</h3>
 * <ul>
 *   <li>支持 UTF-8（含 BOM）、带 BOM 的 UTF-16LE / UTF-16BE、GB18030（GBK 的超集）；写回时沿用原编码，
 *       原文件有 BOM 则保留同样的 BOM。无 BOM 的 UTF-16 会因 NUL 字节被当作二进制拒绝。</li>
 *   <li>解码与编码都用 REPORT 严格模式：无法解码的字节或无法用原编码表示的字符会直接报错，绝不带着
 *       替换字符 '?' 写回，避免悄悄改坏原文。</li>
 *   <li>换行：按 CRLF / LF / CR 统计「主导换行」（数量最多者；数量并列时 CRLF &gt; LF &gt; CR）；
 *       文件完全没有换行时默认用 "\n"（不依赖操作系统）。新写入内容里的 \r\n / \r / \n 统一转成主导换行；
 *       未被编辑的原有行保留各自原来的换行符（混合换行文件不会被整体改写）。</li>
 *   <li>replace 的 oldText 按文件当前真实文本做字面匹配（CRLF 文件里写 "\n" 不会匹配 "\r\n"，
 *       不解释正则、不支持通配）；newText 中的换行会按主导换行写入。</li>
 * </ul>
 *
 * <h3>行模型（行号 1-based）</h3>
 * <ul>
 *   <li>空文本（0 字节）lineCount=0；每个换行符结束一行，末尾换行不再额外算一行：
 *       "a\nb\n" 是 2 行，"a\nb" 也是 2 行，"\n" 是 1 个空行。</li>
 *   <li>insertLines：beforeLine ∈ [1, lineCount+1]；lineCount+1 表示追加到末尾。在行首插入时，新内容
 *       之后会补一个主导换行（若新内容自身已以换行结尾则不补），原行及其换行保持不变。追加到末尾时：
 *       原文件非空且末尾没有换行 → 先补一个主导换行再写；原文件以换行结尾且新内容末尾没有换行 → 补一个
 *       主导换行以保留「文件末尾有换行」；空文件直接写入新内容。</li>
 *   <li>replaceLines：startLine/endLine ∈ [1, lineCount] 且 startLine &lt;= endLine。新内容按行拆开后，
 *       最后一行沿用被替换区域最后一行的原换行符（因此文件末尾有没有换行保持不变），新内容内部各行之间
 *       用主导换行。newContent 为空字符串时等同于删除这些行（同 deleteLines）；newContent 末尾的一个换行
 *       只作为最后一行的结束符，不会多出一个空行（"X\n" 只替换成一行 X）；"\n" 表示插入一个空行。</li>
 *   <li>deleteLines：删除 [startLine, endLine] 整段行（连同这些行的换行符）；删掉最后一行且原文件末尾
 *       没有换行时，新的最后一行也没有换行。空文件不能替换/删除行（行号越界）。</li>
 *   <li>replace：replaceAll=true 时替换所有不重叠匹配并忽略 occurrence；否则只替换第 occurrence 个
 *       （1-based，occurrence 必须 &gt;= 1）。未找到 / occurrence 越界 → 失败且不改文件。oldText 为空
 *       → 失败；newText 为 null 当作 ""。oldText 与（按主导换行归一化后的）newText 完全相同时返回
 *       success=true、changed=false、replacements=0，不改文件、不建备份。</li>
 * </ul>
 *
 * <h3>Result.replacements 含义</h3>
 * <ul>
 *   <li>replace：实际替换的出现次数；无变化时为 0。</li>
 *   <li>replaceLines：被替换掉的旧行数（endLine - startLine + 1）；无变化时为 0。</li>
 *   <li>deleteLines：删除的行数。</li>
 *   <li>append / insertLines：成功且 changed=true 时为 1，无变化时为 0。</li>
 * </ul>
 *
 * <h3>大小限制</h3>
 * <ul>
 *   <li>原文件字节数 &gt; {@link #MAX_FILE_BYTES}（2MB，与 {@link TextFile#EDITOR_LIMIT} 一致）拒绝；
 *       等于 2MB 允许。编辑后的文件字节数（含 BOM）也不得超过 2MB，否则拒绝且不修改原文件。</li>
 *   <li>单次传入的新文本（newText / content）归一化后不得超过 {@link #MAX_NEW_TEXT_CHARS}（约 1M 字符），
 *       防止 AI 传入超大参数耗尽内存。</li>
 * </ul>
 */
public final class TextEditEngine {

    /** 可编辑文件的字节上限：2MB，与 {@link TextFile#EDITOR_LIMIT} 一致；超过（&gt;）拒绝，等于允许 */
    public static final int MAX_FILE_BYTES = 2 * 1024 * 1024;

    /** 单次传入的新文本（newText / content）的字符数上限，与 {@link TextFile#WRITE_LIMIT} 对齐（约 1M 字符） */
    public static final int MAX_NEW_TEXT_CHARS = 1024 * 1024;

    /** 备份文件后缀：同目录下的 {@code <原文件名>.whale.bak} */
    public static final String BACKUP_SUFFIX = ".whale.bak";

    /** 没有任何换行信息时使用的默认换行符（与操作系统无关） */
    private static final String DEFAULT_NEWLINE = "\n";

    private TextEditEngine() {
    }

    // ==================== 结果 ====================

    /** 一次编辑操作的结果；所有字段只读，message / backupPath 永远不为 null。 */
    public static final class Result {
        /** 是否成功（参数/IO/编码/大小等任何错误都为 false） */
        public final boolean success;
        /** 中文结果说明；失败时说明原因，尽量注明「原文件未修改」或备份/回滚位置 */
        public final String message;
        /** 文件内容是否真的发生了变化；false 表示未写文件、未建备份 */
        public final boolean changed;
        /** 替换/删除的计数，含义见类注释；无变化时为 0 */
        public final int replacements;
        /** 操作完成后（失败时为原文件）的行数；空文件为 0，失败且未读到文件时为 0 */
        public final int lineCount;
        /** 操作前文件字节数；失败且未读到文件时为 0 */
        public final long bytesBefore;
        /** 操作后文件字节数；失败时等于 bytesBefore（表示未改动） */
        public final long bytesAfter;
        /** 备份文件绝对路径；"" 表示没有备份（未请求备份、参数校验失败、无变化或备份尚未创建成功） */
        public final String backupPath;

        public Result(boolean success, String message, boolean changed, int replacements, int lineCount,
                      long bytesBefore, long bytesAfter, String backupPath) {
            this.success = success;
            this.message = message == null ? "" : message;
            this.changed = changed;
            this.replacements = replacements;
            this.lineCount = lineCount;
            this.bytesBefore = bytesBefore;
            this.bytesAfter = bytesAfter;
            this.backupPath = backupPath == null ? "" : backupPath;
        }
    }

    // ==================== 公开操作 ====================

    /**
     * 字面替换。不解释正则；oldText 必须与文件真实文本完全一致（区分大小写，换行符也要一致）。
     *
     * @param file      要编辑的文本文件
     * @param oldText   要查找的原文，不能为空
     * @param newText   替换后的文本，null 当作 ""；其中的换行会按文件主导换行写入
     * @param occurrence 仅 replaceAll=false 时使用：替换第几个匹配（1-based；越界报错并告知实际匹配数）
     * @param replaceAll true 替换全部不重叠匹配并忽略 occurrence；false 只替换 occurrence 指定的一个
     * @param backup     true 时覆盖前把原文件备份为同目录的 {@code <文件名>.whale.bak}
     * @return 结果；任何错误都通过 success=false + 中文 message 返回，不抛异常
     */
    public static Result replace(File file, String oldText, String newText, int occurrence,
                                 boolean replaceAll, boolean backup) {
        try {
            return doReplace(file, oldText, newText, occurrence, replaceAll, backup);
        } catch (RuntimeException e) {
            return unexpected(e);
        }
    }

    /**
     * 末尾追加 content。content 为 null 或空字符串 → 失败。
     * ensureNewline=true 且原文件非空且末尾不是换行符（\n 或 \r）时，先补一个主导换行再追加；
     * 原文件为空时不会加前导换行。追加内容中的换行按主导换行写入；不会删除或改写原内容。
     *
     * @param backup true 时覆盖前备份为 {@code <文件名>.whale.bak}
     */
    public static Result append(File file, String content, boolean ensureNewline, boolean backup) {
        try {
            return doAppend(file, content, ensureNewline, backup);
        } catch (RuntimeException e) {
            return unexpected(e);
        }
    }

    /**
     * 在 beforeLine 行之前插入 content（beforeLine ∈ [1, lineCount+1]；lineCount+1 表示追加到末尾）。
     * content 为 null 或空字符串 → 失败（要插入空行请传换行符）。空文件 lineCount=0，只允许 beforeLine=1。
     * content 中的换行按主导换行写入；新插入的多行之间用主导换行，原有其他行的换行保持不变。
     *
     * @param backup true 时覆盖前备份为 {@code <文件名>.whale.bak}
     */
    public static Result insertLines(File file, int beforeLine, String content, boolean backup) {
        try {
            return doInsertLines(file, beforeLine, content, backup);
        } catch (RuntimeException e) {
            return unexpected(e);
        }
    }

    /**
     * 把 [startLine, endLine] 整段行替换为 newContent（行号 1-based，包含两端；startLine &lt;= endLine）。
     * newContent 为 null → 失败；为空字符串时等同于删除这些行；其中的换行按主导换行写入，最后一行沿用
     * 被替换区域最后一行的原换行符（文件末尾是否有换行保持不变）。
     *
     * @param backup true 时覆盖前备份为 {@code <文件名>.whale.bak}
     */
    public static Result replaceLines(File file, int startLine, int endLine, String newContent, boolean backup) {
        try {
            return doReplaceLines(file, startLine, endLine, newContent, backup);
        } catch (RuntimeException e) {
            return unexpected(e);
        }
    }

    /**
     * 删除 [startLine, endLine] 整段行（行号 1-based，包含两端；startLine &lt;= endLine）。
     * 空文件、越界或 startLine &gt; endLine → 失败且不改文件。
     *
     * @param backup true 时覆盖前备份为 {@code <文件名>.whale.bak}
     */
    public static Result deleteLines(File file, int startLine, int endLine, boolean backup) {
        try {
            return doDeleteLines(file, startLine, endLine, backup);
        } catch (RuntimeException e) {
            return unexpected(e);
        }
    }

    // ==================== replace ====================

    private static Result doReplace(File file, String oldText, String newText, int occurrence,
                                    boolean replaceAll, boolean backup) {
        if (oldText == null || oldText.isEmpty()) {
            return failure("要替换的原文 oldText 不能为空；原文件未修改");
        }
        if (!replaceAll && occurrence < 1) {
            return failure("occurrence 必须是从 1 开始的序号（当前为 " + occurrence
                    + "）；如需替换全部请传 replaceAll=true；原文件未修改");
        }
        String rawNew = newText == null ? "" : newText;
        if (rawNew.length() > MAX_NEW_TEXT_CHARS) {
            return failure("替换内容过长（" + rawNew.length() + " 个字符，最多 " + MAX_NEW_TEXT_CHARS
                    + " 个字符）；原文件未修改");
        }

        Loaded loaded;
        try {
            loaded = loadForEdit(file);
        } catch (EditException e) {
            return failure(e.getMessage());
        }
        String text = loaded.text;
        int total = countOccurrences(text, oldText);
        if (total == 0) {
            return failureAfterLoad(loaded,
                    "未找到要替换的原文（按字面匹配：大小写、空格、缩进、换行符都必须与文件完全一致）；原文件未修改", "");
        }
        if (!replaceAll && occurrence > total) {
            return failureAfterLoad(loaded, "第 " + occurrence + " 个匹配不存在：实际共匹配 " + total
                    + " 次；原文件未修改", "");
        }

        String newNorm = normalizeNewlines(rawNew, loaded.newline);
        if (newNorm.length() > MAX_NEW_TEXT_CHARS) {
            return failureAfterLoad(loaded, "替换内容过长（按文件换行风格展开后 " + newNorm.length()
                    + " 个字符，最多 " + MAX_NEW_TEXT_CHARS + " 个字符）；原文件未修改", "");
        }
        if (oldText.equals(newNorm)) {
            return new Result(true, "原文与替换内容相同，无需修改（共匹配 " + total + " 次）", false, 0,
                    loaded.lineCount, loaded.bytes.length, loaded.bytes.length, "");
        }

        final String newTextResult;
        final int replacements;
        if (replaceAll) {
            StringBuilder sb = new StringBuilder(
                    text.length() + Math.max(0, newNorm.length() - oldText.length()) * total);
            int from = 0;
            int idx;
            while ((idx = text.indexOf(oldText, from)) >= 0) {
                sb.append(text, from, idx).append(newNorm);
                from = idx + oldText.length();
            }
            sb.append(text, from, text.length());
            newTextResult = sb.toString();
            replacements = total;
        } else {
            int idx = -1;
            int from = 0;
            for (int k = 0; k < occurrence; k++) {
                idx = text.indexOf(oldText, from);
                if (idx < 0) {
                    break;
                }
                from = idx + oldText.length();
            }
            if (idx < 0) {
                return failureAfterLoad(loaded, "第 " + occurrence + " 个匹配不存在：实际共匹配 " + total
                        + " 次；原文件未修改", "");
            }
            newTextResult = text.substring(0, idx) + newNorm + text.substring(idx + oldText.length());
            replacements = 1;
        }
        return commit(loaded, newTextResult, backup, replacements, "替换成功：共替换 " + replacements + " 处");
    }

    // ==================== append ====================

    private static Result doAppend(File file, String content, boolean ensureNewline, boolean backup) {
        if (content == null || content.isEmpty()) {
            return failure("追加内容 content 不能为空；原文件未修改");
        }
        if (content.length() > MAX_NEW_TEXT_CHARS) {
            return failure("追加内容过长（" + content.length() + " 个字符，最多 " + MAX_NEW_TEXT_CHARS
                    + " 个字符）；原文件未修改");
        }
        Loaded loaded;
        try {
            loaded = loadForEdit(file);
        } catch (EditException e) {
            return failure(e.getMessage());
        }
        String norm = normalizeNewlines(content, loaded.newline);
        if (norm.length() > MAX_NEW_TEXT_CHARS) {
            return failureAfterLoad(loaded, "追加内容过长（按文件换行风格展开后 " + norm.length()
                    + " 个字符，最多 " + MAX_NEW_TEXT_CHARS + " 个字符）；原文件未修改", "");
        }
        String text = loaded.text;
        StringBuilder sb = new StringBuilder(text.length() + norm.length() + 4);
        sb.append(text);
        // 只有原文件非空、末尾不是换行、且调用方要求 ensureNewline 时才补分隔换行
        if (ensureNewline && !text.isEmpty() && !endsWithLineBreak(text)) {
            sb.append(loaded.newline);
        }
        sb.append(norm);
        String newText = sb.toString();
        return commit(loaded, newText, backup, 1, "追加成功");
    }

    // ==================== insertLines ====================

    private static Result doInsertLines(File file, int beforeLine, String content, boolean backup) {
        if (content == null || content.isEmpty()) {
            return failure("插入内容 content 不能为空（插入空行请传一个换行符）；原文件未修改");
        }
        if (content.length() > MAX_NEW_TEXT_CHARS) {
            return failure("插入内容过长（" + content.length() + " 个字符，最多 " + MAX_NEW_TEXT_CHARS
                    + " 个字符）；原文件未修改");
        }
        Loaded loaded;
        try {
            loaded = loadForEdit(file);
        } catch (EditException e) {
            return failure(e.getMessage());
        }
        int total = loaded.lineCount;
        if (beforeLine < 1 || beforeLine > total + 1) {
            return failureAfterLoad(loaded, "插入位置 beforeLine=" + beforeLine + " 超出范围：文件共 " + total
                    + " 行，允许 1.." + (total + 1) + "（" + (total + 1) + " 表示追加到末尾）；原文件未修改", "");
        }
        String norm = normalizeNewlines(content, loaded.newline);
        if (norm.length() > MAX_NEW_TEXT_CHARS) {
            return failureAfterLoad(loaded, "插入内容过长（按文件换行风格展开后 " + norm.length()
                    + " 个字符，最多 " + MAX_NEW_TEXT_CHARS + " 个字符）；原文件未修改", "");
        }
        String text = loaded.text;
        int offset = loaded.starts[beforeLine - 1];
        String prefix = text.substring(0, offset);
        String suffix = text.substring(offset);
        StringBuilder sb = new StringBuilder(text.length() + norm.length() + 2);
        sb.append(prefix);
        if (beforeLine <= total) {
            // 插在某一行的行首：原行（含它自己的换行符）原样后移；新内容后面需要有一个换行来分隔
            sb.append(norm);
            if (!endsWithLineBreak(norm)) {
                sb.append(loaded.newline);
            }
            sb.append(suffix);
        } else {
            // 追加到文件末尾：原文件末尾没有换行时先补一个换行，避免新内容粘到最后一行上
            if (!text.isEmpty() && !endsWithLineBreak(text)) {
                sb.append(loaded.newline);
            }
            sb.append(norm);
            // 原文件本来以换行结尾：为保留「末尾有换行」，新内容末尾没有换行时补一个
            if (!text.isEmpty() && endsWithLineBreak(text) && !endsWithLineBreak(norm)) {
                sb.append(loaded.newline);
            }
        }
        String newText = sb.toString();
        return commit(loaded, newText, backup, 1, "插入成功：已在第 " + beforeLine + " 行前插入内容");
    }

    // ==================== replaceLines ====================

    private static Result doReplaceLines(File file, int startLine, int endLine, String newContent, boolean backup) {
        if (newContent == null) {
            return failure("替换内容 newContent 不能为空（要删除这些行请用 deleteLines，或传空字符串）；原文件未修改");
        }
        if (newContent.length() > MAX_NEW_TEXT_CHARS) {
            return failure("替换内容过长（" + newContent.length() + " 个字符，最多 " + MAX_NEW_TEXT_CHARS
                    + " 个字符）；原文件未修改");
        }
        Loaded loaded;
        try {
            loaded = loadForEdit(file);
        } catch (EditException e) {
            return failure(e.getMessage());
        }
        String rangeError = validateLineRange(loaded, startLine, endLine);
        if (rangeError != null) {
            return failureAfterLoad(loaded, rangeError, "");
        }
        String norm = normalizeNewlines(newContent, loaded.newline);
        if (norm.length() > MAX_NEW_TEXT_CHARS) {
            return failureAfterLoad(loaded, "替换内容过长（按文件换行风格展开后 " + norm.length()
                    + " 个字符，最多 " + MAX_NEW_TEXT_CHARS + " 个字符）；原文件未修改", "");
        }
        String text = loaded.text;
        int replaceStart = loaded.starts[startLine - 1];
        int replaceEnd = loaded.starts[endLine];
        List<Line> newLines = parseLines(norm);
        StringBuilder sb = new StringBuilder(text.length() + norm.length() + 8);
        sb.append(text, 0, replaceStart);
        if (!newLines.isEmpty()) {
            // 新内容的最后一行沿用被替换区域最后一行的原换行符：文件末尾有无换行保持不变
            String lastEol = loaded.lines.get(endLine - 1).eol;
            for (int i = 0; i < newLines.size(); i++) {
                sb.append(newLines.get(i).text);
                if (i < newLines.size() - 1) {
                    sb.append(loaded.newline);
                } else {
                    sb.append(lastEol);
                }
            }
        }
        // newLines 为空（newContent 为空字符串）：整段连同换行一起删除，效果同 deleteLines
        sb.append(text, replaceEnd, text.length());
        String newText = sb.toString();
        int replacedLines = endLine - startLine + 1;
        if (newText.equals(text)) {
            return new Result(true, "替换后的内容与原文件相同，无需修改", false, 0,
                    loaded.lineCount, loaded.bytes.length, loaded.bytes.length, "");
        }
        return commit(loaded, newText, backup, replacedLines, "替换行成功：已替换第 " + startLine + "-" + endLine
                + " 行（共 " + replacedLines + " 行）");
    }

    // ==================== deleteLines ====================

    private static Result doDeleteLines(File file, int startLine, int endLine, boolean backup) {
        Loaded loaded;
        try {
            loaded = loadForEdit(file);
        } catch (EditException e) {
            return failure(e.getMessage());
        }
        String rangeError = validateLineRange(loaded, startLine, endLine);
        if (rangeError != null) {
            return failureAfterLoad(loaded, rangeError, "");
        }
        String text = loaded.text;
        int replaceStart = loaded.starts[startLine - 1];
        int replaceEnd = loaded.starts[endLine];
        String newText = text.substring(0, replaceStart) + text.substring(replaceEnd);
        int deleted = endLine - startLine + 1;
        return commit(loaded, newText, backup, deleted, "删除成功：已删除第 " + startLine + "-" + endLine
                + " 行（共 " + deleted + " 行）");
    }

    // ==================== 行号校验 ====================

    private static String validateLineRange(Loaded loaded, int startLine, int endLine) {
        int total = loaded.lineCount;
        if (total == 0) {
            return "文件为空（共 0 行），无法按行替换或删除；原文件未修改";
        }
        if (startLine < 1 || startLine > total) {
            return "起始行号 startLine=" + startLine + " 超出范围：文件共 " + total + " 行，有效范围 1.."
                    + total + "；原文件未修改";
        }
        if (endLine < 1 || endLine > total) {
            return "结束行号 endLine=" + endLine + " 超出范围：文件共 " + total + " 行，有效范围 1.."
                    + total + "；原文件未修改";
        }
        if (startLine > endLine) {
            return "startLine（" + startLine + "）不能大于 endLine（" + endLine + "）；原文件未修改";
        }
        return null;
    }

    // ==================== 提交（编码、备份、安全写回） ====================

    private static Result commit(Loaded loaded, String newText, boolean backup, int replacements, String okPrefix) {
        byte[] body;
        try {
            body = encodeStrict(newText, loaded.charset);
        } catch (CharacterCodingException e) {
            return failureAfterLoad(loaded, "新内容包含无法用原文件编码（" + loaded.charset.name()
                    + "）表示的字符；为避免写坏原文，已取消编辑，原文件未修改", "");
        }
        long totalLen = (long) loaded.bom.length + (long) body.length;
        if (totalLen > MAX_FILE_BYTES) {
            return failureAfterLoad(loaded, "编辑后的文件为 " + totalLen + " 字节，超过 " + MAX_FILE_BYTES
                    + " 字节（2MB）上限；原文件未修改", "");
        }
        byte[] newBytes = new byte[(int) totalLen];
        System.arraycopy(loaded.bom, 0, newBytes, 0, loaded.bom.length);
        System.arraycopy(body, 0, newBytes, loaded.bom.length, body.length);
        if (Arrays.equals(newBytes, loaded.bytes)) {
            // 兜底：编码后的字节和原来完全一样，不写文件、不建备份
            return new Result(true, "内容没有变化，无需修改", false, 0,
                    loaded.lineCount, loaded.bytes.length, loaded.bytes.length, "");
        }

        File target = loaded.target;
        String backupPath = "";
        if (backup) {
            File backupFile = new File(target.getParentFile(), target.getName() + BACKUP_SUFFIX);
            try {
                if (backupFile.exists() && !backupFile.isFile()) {
                    return failureAfterLoad(loaded, "无法创建备份：备份路径已存在且不是普通文件："
                            + backupFile.getAbsolutePath() + "；原文件未修改", "");
                }
            } catch (SecurityException e) {
                return failureAfterLoad(loaded, "无法创建备份：没有访问备份路径的权限；原文件未修改", "");
            }
            String backupError = replaceContent(backupFile, loaded.bytes);
            if (backupError != null) {
                return failureAfterLoad(loaded, "创建备份失败：" + backupError + "；原文件未修改", "");
            }
            backupPath = backupFile.getAbsolutePath();
        }

        String writeError = replaceContent(target, newBytes);
        if (writeError != null) {
            StringBuilder msg = new StringBuilder("写入失败：").append(writeError);
            if (backupPath.isEmpty()) {
                msg.append("；原文件未修改");
            } else {
                msg.append("；原文件备份保留在：").append(backupPath);
            }
            return new Result(false, msg.toString(), false, 0, loaded.lineCount,
                    loaded.bytes.length, loaded.bytes.length, backupPath);
        }

        int newLineCount = countLines(newText);
        String msg = okPrefix + "，文件共 " + newLineCount + " 行（编码 " + loaded.charset.name() + "，"
                + loaded.bytes.length + " → " + newBytes.length + " 字节）";
        if (!backupPath.isEmpty()) {
            msg += "；原文件已备份为 " + backupPath;
        }
        return new Result(true, msg, true, replacements, newLineCount,
                loaded.bytes.length, newBytes.length, backupPath);
    }

    /**
     * 用 data 覆盖 dest：先写同目录临时文件，再 rename。直接 renameTo(dest) 失败时（Windows 上目标已存在
     * 有时会失败），改用「旧文件改名到回滚文件 → 临时文件改名到 dest → 删除回滚文件」；第二步失败则恢复旧文件。
     *
     * @return null 表示成功；否则返回中文错误说明（尽量保证 dest 仍是旧内容）
     */
    private static String replaceContent(File dest, byte[] data) {
        File parent = dest.getParentFile();
        if (parent == null || !parent.isDirectory()) {
            return "目标文件所在目录不存在或不可访问";
        }
        File temp = new File(parent, "." + dest.getName() + ".whale-" + System.nanoTime() + ".tmp");
        try {
            writeBytes(temp, data);
        } catch (Exception e) {
            temp.delete();
            return "写入同目录临时文件失败（" + describe(e) + "）";
        }

        // 1) 先直接 rename（Linux / Android 上通常原子覆盖；部分 Windows 情况覆盖已有文件会失败）
        boolean direct = false;
        try {
            direct = temp.renameTo(dest);
        } catch (SecurityException e) {
            direct = false;
        }
        if (direct) {
            return null;
        }

        // 2) 回滚法：旧文件先改名为隐藏的回滚文件，再把临时文件改名为目标名
        File rollback = new File(parent, "." + dest.getName() + ".whale-" + System.nanoTime() + ".rollback");
        boolean movedOld = false;
        if (dest.exists()) {
            try {
                movedOld = dest.renameTo(rollback);
            } catch (SecurityException e) {
                movedOld = false;
            }
            if (!movedOld) {
                temp.delete();
                return "无法替换目标文件（原文件可能被占用或没有写入权限）";
            }
        }
        boolean movedNew = false;
        try {
            movedNew = temp.renameTo(dest);
        } catch (SecurityException e) {
            movedNew = false;
        }
        if (movedNew) {
            if (movedOld) {
                deleteQuietly(rollback);
            }
            return null;
        }
        temp.delete();
        if (!movedOld) {
            return "无法替换目标文件（原文件可能被占用或没有写入权限）";
        }
        boolean restored = false;
        try {
            restored = rollback.renameTo(dest);
        } catch (SecurityException e) {
            restored = false;
        }
        if (restored) {
            return "无法替换目标文件，已恢复原文件";
        }
        return "无法替换目标文件，且恢复失败，原内容保存在回滚文件：" + rollback.getAbsolutePath();
    }

    /** 写入临时文件并尽量 fsync；失败抛 IOException。 */
    private static void writeBytes(File file, byte[] data) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(data);
            out.flush();
            try {
                out.getFD().sync();
            } catch (IOException ignored) {
                // 某些文件系统不支持 sync（如部分虚拟文件系统），数据已通过 close 交给系统，忽略
            }
        }
    }

    /** 删除回滚文件；只读属性导致删不掉时尝试去掉只读再删一次，仍失败则留下隐藏文件（不影响编辑结果）。 */
    private static void deleteQuietly(File file) {
        boolean deleted = false;
        try {
            deleted = file.delete();
        } catch (SecurityException ignored) {
            // 下面再尝试去掉只读
        }
        if (!deleted) {
            try {
                file.setWritable(true);
                file.delete();
            } catch (SecurityException ignored) {
                // 尽力而为：回滚文件是隐藏文件，残留不影响新文件内容
            }
        }
    }

    // ==================== 读取与解码 ====================

    /** 读取文本文件并解析出编码、BOM、行结构；无法安全编辑时抛 EditException（中文说明）。 */
    private static Loaded loadForEdit(File file) throws EditException {
        if (file == null) {
            throw new EditException("文件路径为空，无法编辑");
        }
        final File target;
        try {
            if (!file.exists()) {
                throw new EditException("文件不存在：" + safePath(file) + "；原文件未修改");
            }
            if (!file.isFile()) {
                throw new EditException("不是普通文件（可能是文件夹），无法编辑：" + safePath(file));
            }
            target = file.getCanonicalFile();
            if (!target.isFile()) {
                throw new EditException("不是普通文件（可能是文件夹），无法编辑：" + safePath(file));
            }
        } catch (SecurityException e) {
            throw new EditException("无法访问文件（权限不足）：" + safePath(file));
        } catch (IOException e) {
            throw new EditException("无法解析文件路径：" + safePath(file));
        }
        long declared = 0L;
        try {
            declared = target.length();
        } catch (SecurityException ignored) {
            // length() 失败就当未知，交给实际读取时的上限判断
        }
        if (declared > MAX_FILE_BYTES) {
            throw new EditException("文件太大（" + declared + " 字节），文本精细编辑最多支持 " + MAX_FILE_BYTES
                    + " 字节（2MB）；原文件未修改");
        }
        byte[] bytes;
        try {
            bytes = readAllLimited(target, MAX_FILE_BYTES);
        } catch (IOException e) {
            throw new EditException("读取文件失败：" + describe(e) + "；原文件未修改");
        } catch (SecurityException e) {
            throw new EditException("读取文件失败：权限不足 " + safePath(target) + "；原文件未修改");
        }
        if (bytes == null) {
            throw new EditException("文件太大（超过 " + MAX_FILE_BYTES + " 字节 / 2MB 上限），文本精细编辑不支持；"
                    + "原文件未修改");
        }

        // 1) 识别 BOM 与编码：UTF-8 BOM / UTF-16LE BOM / UTF-16BE BOM 优先，其次严格 UTF-8，再退到 GB18030
        final Charset charset;
        final int bomLen;
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            charset = StandardCharsets.UTF_8;
            bomLen = 3;
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            charset = StandardCharsets.UTF_16LE;
            bomLen = 2;
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            charset = StandardCharsets.UTF_16BE;
            bomLen = 2;
        } else {
            charset = TextFile.detectCharset(bytes);
            bomLen = 0;
        }

        // 2) 二进制判定：先按原始字节（TextFile 的规则；UTF-16 BOM 不会被误判），解码后再兜底检查 NUL/控制字符
        if (TextFile.looksBinary(bytes)) {
            throw new EditException("这是二进制文件（或包含 NUL/大量控制字节），不能用文本编辑工具修改；原文件未修改");
        }
        byte[] bom = bomLen == 0 ? new byte[0] : Arrays.copyOfRange(bytes, 0, bomLen);
        String text;
        if (bytes.length == bomLen) {
            text = ""; // 只有 BOM 或完全空文件
        } else {
            try {
                CharsetDecoder decoder = charset.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT);
                text = decoder.decode(ByteBuffer.wrap(bytes, bomLen, bytes.length - bomLen)).toString();
            } catch (CharacterCodingException e) {
                throw new EditException("文件内容不是有效的 " + charset.name() + " 文本（编码识别失败或文件已损坏）；"
                        + "为避免破坏原文，已拒绝编辑，原文件未修改");
            } catch (RuntimeException e) {
                throw new EditException("文件内容解码失败（" + charset.name() + "）；为避免破坏原文，已拒绝编辑，"
                        + "原文件未修改");
            }
        }
        if (looksBinaryText(text)) {
            throw new EditException("这是二进制文件（解码后包含 NUL 或大量控制字符），不能用文本编辑工具修改；原文件未修改");
        }

        // 3) 行结构、每行起始偏移、主导换行
        List<Line> lines = parseLines(text);
        int[] starts = new int[lines.size() + 1];
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            starts[i + 1] = starts[i] + line.text.length() + line.eol.length();
        }
        return new Loaded(target, bytes, text, charset, bom, lines, starts, detectNewline(lines));
    }

    /** 最多读 limit 字节；发现超过 limit 返回 null（表示文件过大），不把超大文件读进内存。 */
    private static byte[] readAllLimited(File file, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                (int) Math.min(Math.max(file.length(), 0L), 8192L));
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n == 0) {
                    continue;
                }
                out.write(buf, 0, n);
                if (out.size() > limit) {
                    return null;
                }
            }
        }
        return out.toByteArray();
    }

    /** 严格按原编码编码（不产生替换字符）；存在无法表示的字符时抛 CharacterCodingException。 */
    private static byte[] encodeStrict(String text, Charset charset) throws CharacterCodingException {
        CharsetEncoder encoder = charset.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer bb = encoder.encode(CharBuffer.wrap(text));
        byte[] out = new byte[bb.remaining()];
        bb.get(out);
        return out;
    }

    // ==================== 换行与行解析 ====================

    /** 一行：文本内容 + 它自己的换行符（最后一行可能没有换行，eol=""）。 */
    private static final class Line {
        final String text;
        final String eol;

        Line(String text, String eol) {
            this.text = text;
            this.eol = eol;
        }
    }

    /** 解析成逻辑行；空文本 0 行；每个换行符结束一行，末尾换行不额外产生空行。 */
    private static List<Line> parseLines(String text) {
        List<Line> lines = new ArrayList<Line>();
        int len = text.length();
        int i = 0;
        while (i < len) {
            int j = i;
            while (j < len && text.charAt(j) != '\r' && text.charAt(j) != '\n') {
                j++;
            }
            String eol;
            if (j >= len) {
                eol = "";
            } else if (text.charAt(j) == '\r') {
                eol = (j + 1 < len && text.charAt(j + 1) == '\n') ? "\r\n" : "\r";
            } else {
                eol = "\n";
            }
            lines.add(new Line(text.substring(i, j), eol));
            i = j + eol.length();
        }
        return lines;
    }

    /** 按与 parseLines 相同的规则统计行数，不分配 Line 对象。 */
    private static int countLines(String text) {
        int len = text.length();
        if (len == 0) {
            return 0;
        }
        int count = 0;
        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            if (c == '\r') {
                i += (i + 1 < len && text.charAt(i + 1) == '\n') ? 2 : 1;
                count++;
            } else if (c == '\n') {
                i++;
                count++;
            } else {
                i++;
                if (i == len) {
                    count++; // 末尾没有换行的最后一行
                }
            }
        }
        return count;
    }

    /** 主导换行：数量最多者；数量并列时 CRLF 优先于 LF，LF 优先于 CR；完全没有换行时用 "\n"。 */
    private static String detectNewline(List<Line> lines) {
        int crlf = 0;
        int lf = 0;
        int cr = 0;
        for (Line line : lines) {
            if ("\r\n".equals(line.eol)) {
                crlf++;
            } else if ("\n".equals(line.eol)) {
                lf++;
            } else if ("\r".equals(line.eol)) {
                cr++;
            }
        }
        if (crlf == 0 && lf == 0 && cr == 0) {
            return DEFAULT_NEWLINE;
        }
        if (crlf >= lf && crlf >= cr) {
            return "\r\n";
        }
        if (lf >= cr) {
            return "\n";
        }
        return "\r";
    }

    /** 把任意文本里的 \r\n、\r、\n 统一成指定换行符（用于新写入的内容）。 */
    private static String normalizeNewlines(String s, String newline) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        if (s.indexOf('\r') < 0 && s.indexOf('\n') < 0) {
            return s;
        }
        int len = s.length();
        StringBuilder sb = new StringBuilder(len + 16);
        int i = 0;
        while (i < len) {
            char c = s.charAt(i);
            if (c == '\r') {
                sb.append(newline);
                i += (i + 1 < len && s.charAt(i + 1) == '\n') ? 2 : 1;
            } else if (c == '\n') {
                sb.append(newline);
                i++;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static boolean endsWithLineBreak(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        char last = s.charAt(s.length() - 1);
        return last == '\n' || last == '\r';
    }

    /** 解码后的文本兜底二进制判定：NUL 直接算二进制；控制字符占比超过 10% 也算（与 TextFile.looksBinary 同规则）。 */
    private static boolean looksBinaryText(String text) {
        int limit = Math.min(text.length(), 4096);
        if (limit == 0) {
            return false;
        }
        int control = 0;
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c == '\u0000') {
                return true;
            }
            if (c < 0x09 || (c > 0x0D && c < 0x20)) {
                control++;
            }
        }
        return control * 10 > limit;
    }

    // ==================== 小工具 ====================

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        int idx;
        while ((idx = text.indexOf(needle, from)) >= 0) {
            count++;
            from = idx + needle.length();
        }
        return count;
    }

    private static Result failure(String message) {
        return new Result(false, message, false, 0, 0, 0L, 0L, "");
    }

    private static Result failureAfterLoad(Loaded loaded, String message, String backupPath) {
        return new Result(false, message, false, 0, loaded.lineCount, loaded.bytes.length, loaded.bytes.length,
                backupPath);
    }

    private static Result unexpected(RuntimeException e) {
        return failure("编辑失败（内部错误：" + describe(e) + "）；原文件可能未被修改，请重新读取文件内容确认"
                + "（如启用了备份，可检查同目录的 .whale.bak）");
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String msg = t.getMessage();
        if (msg != null && !msg.isEmpty()) {
            return msg;
        }
        return t.getClass().getSimpleName();
    }

    private static String safePath(File file) {
        if (file == null) {
            return "";
        }
        try {
            return file.getAbsolutePath();
        } catch (SecurityException e) {
            return "";
        }
    }

    /** 读取完成后的文件快照（不可变）。 */
    private static final class Loaded {
        final File target;
        final byte[] bytes;
        final String text;
        final Charset charset;
        final byte[] bom;
        final List<Line> lines;
        final int[] starts;
        final int lineCount;
        final String newline;

        Loaded(File target, byte[] bytes, String text, Charset charset, byte[] bom,
               List<Line> lines, int[] starts, String newline) {
            this.target = target;
            this.bytes = bytes;
            this.text = text;
            this.charset = charset;
            this.bom = bom;
            this.lines = lines;
            this.starts = starts;
            this.lineCount = lines.size();
            this.newline = newline;
        }
    }

    /** 内部校验/读取失败；message 是给用户看的中文说明。 */
    private static final class EditException extends Exception {
        private static final long serialVersionUID = 1L;

        EditException(String message) {
            super(message);
        }
    }
}
