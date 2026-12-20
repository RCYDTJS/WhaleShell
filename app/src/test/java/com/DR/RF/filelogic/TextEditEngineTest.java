package com.DR.RF.filelogic;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * TextEditEngine 的纯 JVM 单元测试（JUnit4 + TemporaryFolder）：真实文件读写，覆盖
 * 字面替换 / 追加 / 按行插入 / 替换行 / 删除行、编码与 BOM 保留、换行保留、备份、越界与失败不改原文件。
 */
public class TextEditEngineTest {

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte[] UTF16LE_BOM = {(byte) 0xFF, (byte) 0xFE};
    private static final byte[] UTF16BE_BOM = {(byte) 0xFE, (byte) 0xFF};

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    // ===================== 测试辅助 =====================

    private File writeRaw(String name, byte[] data) throws IOException {
        File f = new File(tmp.getRoot(), name);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            assertTrue(parent.mkdirs());
        }
        Files.write(f.toPath(), data);
        return f;
    }

    private File writeUtf8(String name, String text) throws IOException {
        return writeRaw(name, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static byte[] utf8Bom(String text) {
        return concat(UTF8_BOM, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] utf16LeBom(String text) {
        return concat(UTF16LE_BOM, text.getBytes(StandardCharsets.UTF_16LE));
    }

    private static byte[] utf16BeBom(String text) {
        return concat(UTF16BE_BOM, text.getBytes(StandardCharsets.UTF_16BE));
    }

    private static byte[] gb(String text) {
        return text.getBytes(GB18030);
    }

    private static byte[] readAll(File f) throws IOException {
        return Files.readAllBytes(f.toPath());
    }

    private static void expectBytes(File f, byte[] expected) throws IOException {
        assertArrayEquals("文件字节应与预期完全一致（" + f.getName() + "）", expected, readAll(f));
    }

    private static void expectUtf8(File f, String expected) throws IOException {
        expectBytes(f, expected.getBytes(StandardCharsets.UTF_8));
    }

    private static File backupOf(File f) {
        return new File(f.getParentFile(), f.getName() + TextEditEngine.BACKUP_SUFFIX);
    }

    private static void assertNoBackup(File f) {
        assertFalse("不应创建备份文件：" + backupOf(f), backupOf(f).exists());
    }

    /** 成功且发生了修改的通用断言；返回结果方便继续断言。 */
    private static TextEditEngine.Result assertOk(TextEditEngine.Result r, File f) {
        assertNotNull(r);
        assertNotNull(r.message);
        assertNotNull(r.backupPath);
        assertTrue("应成功，实际失败：" + r.message, r.success);
        assertTrue("应发生修改：" + r.message, r.changed);
        assertFalse(r.message.isEmpty());
        return r;
    }

    /** 失败且不应改文件/建备份的通用断言（不检查 lineCount/bytesBefore，由调用方按场景核对）。 */
    private static TextEditEngine.Result assertFail(TextEditEngine.Result r, File f) throws IOException {
        assertNotNull(r);
        assertNotNull(r.message);
        assertNotNull(r.backupPath);
        assertFalse("不应成功：" + r.message, r.success);
        assertFalse("失败时 changed 必须为 false", r.changed);
        assertEquals("失败时 replacements 必须为 0", 0, r.replacements);
        assertFalse("失败时 message 不应为空", r.message.isEmpty());
        assertEquals("失败时 backupPath 应为空字符串", "", r.backupPath);
        return r;
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    // ===================== 1. replace：只替换指定的 occurrence =====================

    @Test
    public void replaceSingleOccurrenceOnly() throws Exception {
        File f = writeUtf8("note.txt", "one two one two one");

        TextEditEngine.Result r = TextEditEngine.replace(f, "one", "1", 2, false, false);
        assertOk(r, f);
        assertEquals(1, r.replacements);
        assertEquals(1, r.lineCount);
        assertEquals(19L, r.bytesBefore);
        assertEquals(17L, r.bytesAfter);
        assertEquals("", r.backupPath);
        assertEquals(r.bytesAfter, f.length());
        expectUtf8(f, "one two 1 two one");
        assertNoBackup(f);

        // 第 1 个
        TextEditEngine.Result r1 = TextEditEngine.replace(f, "one", "ONE", 1, false, false);
        assertOk(r1, f);
        assertEquals(1, r1.replacements);
        expectUtf8(f, "ONE two 1 two one");

        // 第 3 个（此时只剩两个 "one"：ONE 不区分大小写？replace 是区分大小写的，所以只剩位置 1 和末尾）
        // 当前文本 "ONE two 1 two one" 只有 1 个小写 "one"；再替换会越界
        TextEditEngine.Result rTooFar = TextEditEngine.replace(f, "one", "1", 2, false, false);
        assertFail(rTooFar, f);
        assertTrue("应告知实际匹配数：" + rTooFar.message, rTooFar.message.contains("1"));
        expectUtf8(f, "ONE two 1 two one");

        // 第 3 个（重新写入三个匹配的文本）
        File g = writeUtf8("three.txt", "a b a b a");
        TextEditEngine.Result r3 = TextEditEngine.replace(g, "a", "A", 3, false, false);
        assertOk(r3, g);
        expectUtf8(g, "a b a b A");
    }

    // ===================== 2. replaceAll：全部替换 + 不重叠 =====================

    @Test
    public void replaceAllReplacesEveryNonOverlappingMatch() throws Exception {
        File f = writeUtf8("all.txt", "a a a");
        TextEditEngine.Result r = TextEditEngine.replace(f, "a", "b", 0, true, false);
        assertOk(r, f);
        assertEquals(3, r.replacements);
        assertEquals(5L, r.bytesBefore);
        assertEquals(5L, r.bytesAfter);
        assertEquals(1, r.lineCount);
        expectUtf8(f, "b b b");

        // 不重叠：aaaa 里的 aa 只有两个匹配（位置 0 与 2），不是三个
        File g = writeUtf8("overlap.txt", "aaaa");
        TextEditEngine.Result ro = TextEditEngine.replace(g, "aa", "X", 1, true, false);
        assertOk(ro, g);
        assertEquals(2, ro.replacements);
        expectUtf8(g, "XX");

        // replaceAll=true 时忽略 occurrence（包括 0 和负数）
        File h = writeUtf8("ignore.txt", "x-x-x");
        TextEditEngine.Result rh = TextEditEngine.replace(h, "x", "y", -5, true, false);
        assertOk(rh, h);
        assertEquals(3, rh.replacements);
        expectUtf8(h, "y-y-y");
    }

    // ===================== 3. replace：区分大小写、字面处理正则元字符与 $ / 反斜杠 =====================

    @Test
    public void replaceIsCaseSensitiveAndLiteral() throws Exception {
        File f = writeUtf8("case.txt", "Foo foo FOO foo");
        TextEditEngine.Result r = TextEditEngine.replace(f, "foo", "bar", 1, true, false);
        assertOk(r, f);
        assertEquals(2, r.replacements);
        expectUtf8(f, "Foo bar FOO bar");

        // 正则元字符与 $、反斜杠都按字面处理
        File g = writeUtf8("regex.txt", "a+b aab a+b");
        TextEditEngine.Result rg = TextEditEngine.replace(g, "a+b", "$1\\path", 1, true, false);
        assertOk(rg, g);
        assertEquals(2, rg.replacements);
        expectUtf8(g, "$1\\path aab $1\\path");

        File h = writeUtf8("star.txt", ".* .*");
        TextEditEngine.Result rh = TextEditEngine.replace(h, ".*", "STAR", 1, true, false);
        assertOk(rh, h);
        assertEquals(2, rh.replacements);
        expectUtf8(h, "STAR STAR");

        File i = writeUtf8("dot.txt", "a.b axb");
        TextEditEngine.Result ri = TextEditEngine.replace(i, "a.b", "Z", 1, true, false);
        assertOk(ri, i);
        assertEquals(1, ri.replacements);
        expectUtf8(i, "Z axb");
    }

    // ===================== 4. replace：newText 为 null 当作 "" =====================

    @Test
    public void replaceTreatsNullNewTextAsDeletion() throws Exception {
        File f = writeUtf8("del.txt", "abcabc");
        TextEditEngine.Result r = TextEditEngine.replace(f, "b", null, 1, true, false);
        assertOk(r, f);
        assertEquals(2, r.replacements);
        assertEquals(6L, r.bytesBefore);
        assertEquals(4L, r.bytesAfter);
        expectUtf8(f, "acac");

        // 只删第 1 个
        File g = writeUtf8("del1.txt", "abcabc");
        TextEditEngine.Result rg = TextEditEngine.replace(g, "b", null, 1, false, false);
        assertOk(rg, g);
        assertEquals(1, rg.replacements);
        expectUtf8(g, "acabc");
    }

    // ===================== 5. replace：原文与替换内容相同 → 成功但无变化、不写文件、不建备份 =====================

    @Test
    public void replaceWithIdenticalContentIsNoOpWithoutBackup() throws Exception {
        File f = writeUtf8("same.txt", "hello world\n");
        byte[] before = readAll(f);
        TextEditEngine.Result r = TextEditEngine.replace(f, "hello", "hello", 1, false, true);
        assertNotNull(r);
        assertTrue("无变化也算成功：" + r.message, r.success);
        assertFalse(r.changed);
        assertEquals(0, r.replacements);
        assertEquals("", r.backupPath);
        assertEquals(1, r.lineCount);
        assertEquals(before.length, r.bytesBefore);
        assertEquals(before.length, r.bytesAfter);
        assertTrue(r.message.contains("相同") || r.message.contains("无需"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        // oldText 与「按主导换行归一化后的 newText」相同也算无变化：
        // CRLF 文件里 oldText="a\r\nb"，newText 用 LF 写 "a\nb" → 归一化成 "a\r\nb" → 相同
        File c = writeUtf8("same-crlf.txt", "a\r\nb\r\n");
        byte[] cBefore = readAll(c);
        TextEditEngine.Result rc = TextEditEngine.replace(c, "a\r\nb", "a\nb", 1, false, true);
        assertNotNull(rc);
        assertTrue(rc.success);
        assertFalse(rc.changed);
        assertEquals(0, rc.replacements);
        assertEquals("", rc.backupPath);
        assertEquals(2, rc.lineCount);
        assertArrayEquals(cBefore, readAll(c));
        assertNoBackup(c);
    }

    // ===================== 6. replace：未找到 / occurrence 越界 / occurrence<1 → 失败且不改文件 =====================

    @Test
    public void replaceMissingOrOutOfRangeOccurrenceFailsWithoutTouchingFile() throws Exception {
        File f = writeUtf8("fail.txt", "a a a\n");
        byte[] before = readAll(f);

        TextEditEngine.Result r4 = TextEditEngine.replace(f, "a", "b", 4, false, true);
        assertFail(r4, f);
        assertTrue("应告知第 4 个不存在：" + r4.message, r4.message.contains("4"));
        assertTrue("应告知实际匹配 3 次：" + r4.message, r4.message.contains("3"));
        assertEquals(1, r4.lineCount);
        assertEquals(before.length, r4.bytesBefore);
        assertEquals(before.length, r4.bytesAfter);
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f); // 即使 backup=true，参数/匹配失败也不应建备份

        TextEditEngine.Result r0 = TextEditEngine.replace(f, "a", "b", 0, false, true);
        assertFail(r0, f);
        assertTrue("应说明 occurrence 从 1 开始：" + r0.message, r0.message.contains("occurrence"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        TextEditEngine.Result rNeg = TextEditEngine.replace(f, "a", "b", -1, false, true);
        assertFail(rNeg, f);
        assertTrue(rNeg.message.contains("occurrence"));
        assertArrayEquals(before, readAll(f));

        TextEditEngine.Result rMissing = TextEditEngine.replace(f, "zzz", "b", 1, false, true);
        assertFail(rMissing, f);
        assertTrue("应说明未找到：" + rMissing.message, rMissing.message.contains("未找到"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        // replaceAll 也可能一个都找不到 → 失败不改文件
        TextEditEngine.Result rAllMissing = TextEditEngine.replace(f, "zzz", "b", 1, true, true);
        assertFail(rAllMissing, f);
        assertTrue(rAllMissing.message.contains("未找到"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);
    }

    // ===================== 7. replace：oldText 为空 / null → 失败 =====================

    @Test
    public void replaceEmptyOrNullOldTextFails() throws Exception {
        File f = writeUtf8("empty-old.txt", "abc\n");
        byte[] before = readAll(f);

        TextEditEngine.Result rEmpty = TextEditEngine.replace(f, "", "x", 1, false, true);
        assertFail(rEmpty, f);
        assertTrue("应说明 oldText 不能为空：" + rEmpty.message, rEmpty.message.contains("oldText"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        TextEditEngine.Result rNull = TextEditEngine.replace(f, null, "x", 1, false, true);
        assertFail(rNull, f);
        assertTrue(rNull.message.contains("oldText"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        // oldText 前后空白不会被 trim：带空格的原文要完全一致
        TextEditEngine.Result rSpace = TextEditEngine.replace(f, " abc", "x", 1, false, false);
        assertFail(rSpace, f);
    }

    // ===================== 8. replace：UTF-8 BOM 保留 =====================

    @Test
    public void replacePreservesUtf8Bom() throws Exception {
        File f = writeRaw("bom-utf8.txt", utf8Bom("你好，世界\n第二行：旧内容\n"));
        byte[] before = readAll(f);
        assertEquals(3 + "你好，世界\n第二行：旧内容\n".getBytes(StandardCharsets.UTF_8).length, before.length);

        TextEditEngine.Result r = TextEditEngine.replace(f, "旧内容", "新内容", 1, false, false);
        assertOk(r, f);
        assertEquals(1, r.replacements);
        assertEquals(2, r.lineCount);
        assertEquals(before.length, r.bytesBefore);
        byte[] expected = utf8Bom("你好，世界\n第二行：新内容\n");
        assertEquals((long) expected.length, r.bytesAfter);
        assertEquals(r.bytesAfter, f.length());
        expectBytes(f, expected);
        assertEquals(0, r.backupPath.length());
        assertNoBackup(f);

        // 写回后仍是 UTF-8（严格）+ 原来的单个 BOM
        byte[] actual = readAll(f);
        assertEquals(StandardCharsets.UTF_8, TextFile.detectCharset(actual));
        assertTrue(TextFile.isProbablyText(f));
    }

    // ===================== 9. replace：UTF-16LE BOM 保留 + CRLF 保留 + 新内容换行归一化 =====================

    @Test
    public void replacePreservesUtf16LeBomAndCrlf() throws Exception {
        String original = "第一行\r\n第二行 目标\r\n第三行\r\n";
        File f = writeRaw("bom-utf16le.txt", utf16LeBom(original));
        byte[] before = readAll(f);
        assertEquals(2 + original.getBytes(StandardCharsets.UTF_16LE).length, before.length);

        TextEditEngine.Result r = TextEditEngine.replace(f, "目标", "结果", 1, false, false);
        assertOk(r, f);
        assertEquals(1, r.replacements);
        assertEquals(3, r.lineCount);
        assertEquals(before.length, r.bytesBefore);
        byte[] expected = utf16LeBom("第一行\r\n第二行 结果\r\n第三行\r\n");
        assertEquals((long) expected.length, r.bytesAfter);
        assertEquals(r.bytesAfter, f.length());
        expectBytes(f, expected);
        assertEquals(StandardCharsets.UTF_16LE, TextFile.detectCharset(readAll(f)));
        assertNoBackup(f);

        // 新内容里的 \n 按主导换行 CRLF 写入，并继续以 UTF-16LE + BOM 保存
        TextEditEngine.Result r2 = TextEditEngine.replace(f, "第二行 结果", "A\nB", 1, false, false);
        assertOk(r2, f);
        assertEquals(4, r2.lineCount);
        expectBytes(f, utf16LeBom("第一行\r\nA\r\nB\r\n第三行\r\n"));
    }

    // ===================== 10. replace：UTF-16BE BOM 保留 =====================

    @Test
    public void replacePreservesUtf16BeBom() throws Exception {
        File f = writeRaw("bom-utf16be.txt", utf16BeBom("alpha\nbeta\n"));
        byte[] before = readAll(f);
        TextEditEngine.Result r = TextEditEngine.replace(f, "beta", "BETA", 1, false, false);
        assertOk(r, f);
        assertEquals(1, r.replacements);
        assertEquals(2, r.lineCount);
        assertEquals(before.length, r.bytesBefore);
        byte[] expected = utf16BeBom("alpha\nBETA\n");
        assertEquals((long) expected.length, r.bytesAfter);
        expectBytes(f, expected);
        assertEquals(StandardCharsets.UTF_16BE, TextFile.detectCharset(expected));
    }

    // ===================== 11. replace：GB18030 编码保留 =====================

    @Test
    public void replacePreservesGb18030Encoding() throws Exception {
        File f = writeRaw("gbk.txt", gb("中文GBK文件\n第二行：旧内容\n第三行\n"));
        byte[] before = readAll(f);
        assertEquals(gb("中文GBK文件\n第二行：旧内容\n第三行\n").length, before.length);

        TextEditEngine.Result r = TextEditEngine.replace(f, "旧内容", "新内容ABC", 1, false, false);
        assertOk(r, f);
        assertEquals(1, r.replacements);
        assertEquals(3, r.lineCount);
        byte[] expected = gb("中文GBK文件\n第二行：新内容ABC\n第三行\n");
        assertEquals(before.length, r.bytesBefore);
        assertEquals("新内容ABC 比旧内容 UTF-8 多 3 个 ASCII 字节，GB18030 下同样 +3",
                before.length + 3L, r.bytesAfter);
        assertEquals((long) expected.length, r.bytesAfter);
        expectBytes(f, expected);
        // 仍是 GB18030，没有被误写成 UTF-8
        assertEquals(GB18030, TextFile.detectCharset(readAll(f)));
        assertFalse("不应被写成 UTF-8", Arrays.equals(readAll(f), "中文GBK文件\n第二行：新内容ABC\n第三行\n".getBytes(StandardCharsets.UTF_8)));
        assertNoBackup(f);

        // 新内容的多行也按 GB18030 编码、按文件主导换行（LF）写入
        TextEditEngine.Result r2 = TextEditEngine.replace(f, "新内容ABC", "甲\n乙", 1, false, false);
        assertOk(r2, f);
        assertEquals(4, r2.lineCount); // "中文GBK文件" / "第二行：甲" / "乙" / "第三行"
        expectBytes(f, gb("中文GBK文件\n第二行：甲\n乙\n第三行\n"));
        assertEquals(GB18030, TextFile.detectCharset(readAll(f)));
    }

    // ===================== 12. replace：newText 的换行按文件主导换行归一化，其他行原换行不动 =====================

    @Test
    public void replaceNormalizesNewTextNewlinesToDominantStyle() throws Exception {
        // LF 文件
        File lf = writeUtf8("lf.txt", "a\nb\nc\n");
        TextEditEngine.Result rLf = TextEditEngine.replace(lf, "b", "X\r\nY\rZ", 1, false, false);
        assertOk(rLf, lf);
        assertEquals(5, rLf.lineCount);
        expectUtf8(lf, "a\nX\nY\nZ\nc\n");

        // CRLF 文件
        File crlf = writeUtf8("crlf.txt", "a\r\nb\r\nc\r\n");
        TextEditEngine.Result rCrlf = TextEditEngine.replace(crlf, "b", "X\nY\r\nZ", 1, false, false);
        assertOk(rCrlf, crlf);
        assertEquals(5, rCrlf.lineCount);
        expectUtf8(crlf, "a\r\nX\r\nY\r\nZ\r\nc\r\n");

        // 纯 CR 文件：主导换行是 CR，新内容里的 \n 也变成 CR
        File cr = writeUtf8("cr.txt", "a\rb\rc");
        TextEditEngine.Result rCr = TextEditEngine.replace(cr, "b", "X\nY", 1, false, false);
        assertOk(rCr, cr);
        assertEquals(4, rCr.lineCount);
        expectUtf8(cr, "a\rX\rY\rc");

        // 混合换行：主导是 CRLF；被替换位置原本以 "\n" 结尾，这个原换行保持不变
        File mixed = writeUtf8("mixed.txt", "a\r\nb\nc\r\n");
        TextEditEngine.Result rMixed = TextEditEngine.replace(mixed, "b", "X\nY", 1, false, false);
        assertOk(rMixed, mixed);
        assertEquals(4, rMixed.lineCount);
        expectUtf8(mixed, "a\r\nX\r\nY\nc\r\n");
    }

    // ===================== 13. replace：oldText 必须匹配文件真实换行（字面） =====================

    @Test
    public void replaceOldTextMustMatchActualLineEndings() throws Exception {
        File f = writeUtf8("crlf-old.txt", "a\r\nb\r\nc\r\n");
        byte[] before = readAll(f);

        TextEditEngine.Result rFail = TextEditEngine.replace(f, "a\nb", "Z", 1, false, true);
        assertFail(rFail, f);
        assertTrue("应说明未找到：" + rFail.message, rFail.message.contains("未找到"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        TextEditEngine.Result rOk = TextEditEngine.replace(f, "a\r\nb", "Z", 1, false, false);
        assertOk(rOk, f);
        assertEquals(1, rOk.replacements);
        assertEquals(2, rOk.lineCount);
        expectUtf8(f, "Z\r\nc\r\n");
    }

    // ===================== 14. append：ensureNewline 语义 =====================

    @Test
    public void appendAddsSeparatorOnlyWhenNeeded() throws Exception {
        // 没有结尾换行 → 先补主导换行 "\n" 再追加
        File f = writeUtf8("append1.txt", "a\nb");
        TextEditEngine.Result r = TextEditEngine.append(f, "c\nd", true, false);
        assertOk(r, f);
        assertEquals(1, r.replacements);
        assertEquals(4, r.lineCount);
        assertEquals(3L, r.bytesBefore);
        assertEquals(7L, r.bytesAfter);
        assertEquals("", r.backupPath);
        expectUtf8(f, "a\nb\nc\nd");
        assertNoBackup(f);

        // 已有结尾换行 → 不再多加空行
        File g = writeUtf8("append2.txt", "a\nb\n");
        TextEditEngine.Result rg = TextEditEngine.append(g, "c", true, false);
        assertOk(rg, g);
        assertEquals(3, rg.lineCount);
        expectUtf8(g, "a\nb\nc");

        // ensureNewline=false：直接拼接，不吞原内容也不补换行
        File h = writeUtf8("append3.txt", "abc");
        TextEditEngine.Result rh = TextEditEngine.append(h, "def", false, false);
        assertOk(rh, h);
        assertEquals(1, rh.lineCount);
        expectUtf8(h, "abcdef");

        // 单行无换行文件 + ensureNewline=true：默认用 "\n"（与操作系统无关，不产生 \r\n）
        File i = writeUtf8("append4.txt", "abc");
        TextEditEngine.Result ri = TextEditEngine.append(i, "def", true, false);
        assertOk(ri, i);
        assertEquals(2, ri.lineCount);
        expectUtf8(i, "abc\ndef");
        assertFalse("默认换行应为 \\n，不应出现 \\r", new String(readAll(i), StandardCharsets.UTF_8).contains("\r"));

        // CRLF 文件：补的是 CRLF，新内容里的 \n 也变成 CRLF
        File j = writeUtf8("append5.txt", "a\r\nb");
        TextEditEngine.Result rj = TextEditEngine.append(j, "c\nd", true, false);
        assertOk(rj, j);
        assertEquals(4, rj.lineCount);
        expectUtf8(j, "a\r\nb\r\nc\r\nd");

        // 末尾是 \r（CR 文件）：已算有换行，不再补
        File k = writeUtf8("append6.txt", "a\r");
        TextEditEngine.Result rk = TextEditEngine.append(k, "b\nc", true, false);
        assertOk(rk, k);
        assertEquals(3, rk.lineCount);
        expectUtf8(k, "a\rb\rc");

        // 只有 ensureNewline=false 时才会把内容粘到没有换行的最后一行后面
        File l = writeUtf8("append7.txt", "a\n");
        TextEditEngine.Result rl = TextEditEngine.append(l, "b", false, false);
        assertOk(rl, l);
        assertEquals(2, rl.lineCount);
        expectUtf8(l, "a\nb");
    }

    // ===================== 15. append：空文件 / BOM / GB18030 =====================

    @Test
    public void appendToEmptyFileAndPreserveEncoding() throws Exception {
        // 空文件：不补前导换行
        File empty = writeRaw("empty-append.txt", new byte[0]);
        TextEditEngine.Result re = TextEditEngine.append(empty, "第一行\n第二行\n", true, false);
        assertOk(re, empty);
        assertEquals(0L, re.bytesBefore);
        assertEquals(2, re.lineCount);
        expectUtf8(empty, "第一行\n第二行\n");

        File empty2 = writeRaw("empty-append2.txt", new byte[0]);
        TextEditEngine.Result re2 = TextEditEngine.append(empty2, "x", true, false);
        assertOk(re2, empty2);
        assertEquals(1, re2.lineCount);
        expectUtf8(empty2, "x");

        // UTF-8 BOM 文件追加：BOM 保留且不重复
        File bom = writeRaw("bom-append.txt", utf8Bom("旧行\n"));
        byte[] bomBefore = readAll(bom);
        TextEditEngine.Result rb = TextEditEngine.append(bom, "新行\n", true, true);
        assertOk(rb, bom);
        assertEquals(2, rb.lineCount);
        assertEquals(bomBefore.length, rb.bytesBefore);
        assertEquals(bomBefore.length + "新行\n".getBytes(StandardCharsets.UTF_8).length, rb.bytesAfter);
        expectBytes(bom, utf8Bom("旧行\n新行\n"));
        assertEquals(backupOf(bom).getAbsolutePath(), rb.backupPath);
        assertArrayEquals("备份应是追加前的原始字节（含 BOM）", bomBefore, readAll(backupOf(bom)));

        // GB18030 文件追加：仍按 GB18030 写回
        File gbk = writeRaw("gbk-append.txt", gb("旧行"));
        TextEditEngine.Result rg = TextEditEngine.append(gbk, "新行\n尾行", true, false);
        assertOk(rg, gbk);
        assertEquals(3, rg.lineCount);
        expectBytes(gbk, gb("旧行\n新行\n尾行"));
        assertEquals(GB18030, TextFile.detectCharset(readAll(gbk)));

        // 只有 BOM 的 UTF-8 文件：追加后为 BOM + 新内容
        File onlyBom = writeRaw("only-bom.txt", UTF8_BOM.clone());
        TextEditEngine.Result ro = TextEditEngine.append(onlyBom, "x", true, false);
        assertOk(ro, onlyBom);
        assertEquals(1, ro.lineCount);
        expectBytes(onlyBom, utf8Bom("x"));
    }

    // ===================== 16. append：空内容 / null 失败 =====================

    @Test
    public void appendRejectsEmptyOrNullContent() throws Exception {
        File f = writeUtf8("append-empty.txt", "abc\n");
        byte[] before = readAll(f);

        TextEditEngine.Result rNull = TextEditEngine.append(f, null, true, true);
        assertFail(rNull, f);
        assertTrue(rNull.message.contains("content"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        TextEditEngine.Result rEmpty = TextEditEngine.append(f, "", true, true);
        assertFail(rEmpty, f);
        assertTrue(rEmpty.message.contains("content"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        // 纯空白内容算非空，允许追加（这里不触发 ensureNewline 的补换行）
        TextEditEngine.Result rSpace = TextEditEngine.append(f, " ", false, false);
        assertOk(rSpace, f);
        expectUtf8(f, "abc\n ");
    }

    // ===================== 17. insertLines：行首 / 中间 / 末尾 =====================

    @Test
    public void insertLinesAtStartMiddleAndEnd() throws Exception {
        File a = writeUtf8("ins-a.txt", "a\nb\nc\n");
        TextEditEngine.Result ra = TextEditEngine.insertLines(a, 1, "X", false);
        assertOk(ra, a);
        assertEquals(1, ra.replacements);
        assertEquals(4, ra.lineCount);
        assertEquals(6L, ra.bytesBefore);
        assertEquals(8L, ra.bytesAfter);
        expectUtf8(a, "X\na\nb\nc\n");
        assertNoBackup(a);

        File b = writeUtf8("ins-b.txt", "a\nb\nc\n");
        TextEditEngine.Result rb = TextEditEngine.insertLines(b, 2, "X\nY", false);
        assertOk(rb, b);
        assertEquals(5, rb.lineCount);
        expectUtf8(b, "a\nX\nY\nb\nc\n");

        File c = writeUtf8("ins-c.txt", "a\nb\nc\n");
        TextEditEngine.Result rc = TextEditEngine.insertLines(c, 4, "Z", false);
        assertOk(rc, c);
        assertEquals(4, rc.lineCount);
        expectUtf8(c, "a\nb\nc\nZ\n");

        File d = writeUtf8("ins-d.txt", "a\nb\nc\n");
        TextEditEngine.Result rd = TextEditEngine.insertLines(d, 4, "Z\n", false);
        assertOk(rd, d);
        assertEquals(4, rd.lineCount);
        expectUtf8(d, "a\nb\nc\nZ\n");

        // 内容自带两个换行：插入 Z 和一个空行
        File e = writeUtf8("ins-e.txt", "a\nb\nc\n");
        TextEditEngine.Result re = TextEditEngine.insertLines(e, 4, "Z\n\n", false);
        assertOk(re, e);
        assertEquals(5, re.lineCount);
        expectUtf8(e, "a\nb\nc\nZ\n\n");

        // 新内容含多个换行：中间行用主导换行，空行也算一行
        File g = writeUtf8("ins-g.txt", "a\nb\n");
        TextEditEngine.Result rg = TextEditEngine.insertLines(g, 2, "X\n\nY", false);
        assertOk(rg, g);
        assertEquals(5, rg.lineCount);
        expectUtf8(g, "a\nX\n\nY\nb\n");
    }

    // ===================== 18. insertLines：原文件末尾没有换行时保持没有换行 =====================

    @Test
    public void insertLinesPreservesMissingTrailingNewline() throws Exception {
        File a = writeUtf8("ins-notrail-a.txt", "a\nb");
        TextEditEngine.Result ra = TextEditEngine.insertLines(a, 3, "c", false);
        assertOk(ra, a);
        assertEquals(3, ra.lineCount);
        expectUtf8(a, "a\nb\nc");

        File b = writeUtf8("ins-notrail-b.txt", "a\nb");
        TextEditEngine.Result rb = TextEditEngine.insertLines(b, 2, "X", false);
        assertOk(rb, b);
        assertEquals(3, rb.lineCount);
        expectUtf8(b, "a\nX\nb");

        File c = writeUtf8("ins-notrail-c.txt", "a\nb");
        TextEditEngine.Result rc = TextEditEngine.insertLines(c, 1, "X\nY", false);
        assertOk(rc, c);
        assertEquals(4, rc.lineCount);
        expectUtf8(c, "X\nY\na\nb");

        // 内容本身以换行结尾：末尾就有换行（由调用方内容决定）
        File d = writeUtf8("ins-notrail-d.txt", "a\nb");
        TextEditEngine.Result rd = TextEditEngine.insertLines(d, 3, "c\n", false);
        assertOk(rd, d);
        assertEquals(3, rd.lineCount);
        expectUtf8(d, "a\nb\nc\n");

        File e = writeUtf8("ins-notrail-e.txt", "a\nb");
        TextEditEngine.Result re = TextEditEngine.insertLines(e, 3, "c\n\n", false);
        assertOk(re, e);
        assertEquals(4, re.lineCount);
        expectUtf8(e, "a\nb\nc\n\n");
    }

    // ===================== 19. insertLines：空文件 + 越界/参数错误 =====================

    @Test
    public void insertLinesIntoEmptyFileAndRejectsBadPositions() throws Exception {
        File empty = writeRaw("ins-empty.txt", new byte[0]);
        TextEditEngine.Result r = TextEditEngine.insertLines(empty, 1, "first\nsecond", false);
        assertOk(r, empty);
        assertEquals(0L, r.bytesBefore);
        assertEquals(2, r.lineCount);
        expectUtf8(empty, "first\nsecond");
        assertNoBackup(empty);

        // 空文件只允许 beforeLine=1
        File empty2 = writeRaw("ins-empty2.txt", new byte[0]);
        TextEditEngine.Result r2 = TextEditEngine.insertLines(empty2, 2, "x", true);
        assertFail(r2, empty2);
        assertTrue("应说明总行数：" + r2.message, r2.message.contains("共 0 行"));
        assertTrue("应给出允许范围 1..1：" + r2.message, r2.message.contains("1..1"));
        assertEquals(0, r2.lineCount);
        assertEquals(0L, r2.bytesBefore);
        assertEquals(0L, empty2.length());
        assertNoBackup(empty2);

        File empty3 = writeRaw("ins-empty3.txt", new byte[0]);
        assertFail(TextEditEngine.insertLines(empty3, 0, "x", true), empty3);
        assertFail(TextEditEngine.insertLines(empty3, -1, "x", true), empty3);
        assertEquals(0L, empty3.length());
        assertNoBackup(empty3);

        // 两行文件允许 1..3；4 越界
        File f = writeUtf8("ins-range.txt", "a\nb\n");
        byte[] before = readAll(f);
        TextEditEngine.Result r4 = TextEditEngine.insertLines(f, 4, "x", true);
        assertFail(r4, f);
        assertTrue("应说明共 2 行：" + r4.message, r4.message.contains("共 2 行"));
        assertTrue("应给出允许范围 1..3：" + r4.message, r4.message.contains("1..3"));
        assertEquals(2, r4.lineCount);
        assertEquals(before.length, r4.bytesBefore);
        assertEquals(before.length, r4.bytesAfter);
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        assertFail(TextEditEngine.insertLines(f, 0, "x", true), f);
        assertFail(TextEditEngine.insertLines(f, -5, "x", true), f);
        assertArrayEquals(before, readAll(f));

        // content 为 null / 空 → 失败不改文件
        TextEditEngine.Result rNull = TextEditEngine.insertLines(f, 1, null, true);
        assertFail(rNull, f);
        assertTrue(rNull.message.contains("content"));
        assertArrayEquals(before, readAll(f));

        TextEditEngine.Result rEmptyContent = TextEditEngine.insertLines(f, 1, "", true);
        assertFail(rEmptyContent, f);
        assertTrue(rEmptyContent.message.contains("content"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);
    }

    // ===================== 20. insertLines：主导换行 + 混合换行保留 =====================

    @Test
    public void insertLinesUsesDominantNewlineAndKeepsOtherTerminators() throws Exception {
        File crlf = writeUtf8("ins-crlf.txt", "a\r\nb\r\nc\r\n");
        TextEditEngine.Result r1 = TextEditEngine.insertLines(crlf, 2, "X\nY", false);
        assertOk(r1, crlf);
        assertEquals(5, r1.lineCount);
        expectUtf8(crlf, "a\r\nX\r\nY\r\nb\r\nc\r\n");

        // 混合换行：主导 CRLF（2 个 CRLF vs 1 个 LF）；被插入行下方的原有行保留自己的 LF
        File mixed = writeUtf8("ins-mixed.txt", "a\r\nb\nc\r\n");
        TextEditEngine.Result r2 = TextEditEngine.insertLines(mixed, 2, "X", false);
        assertOk(r2, mixed);
        assertEquals(4, r2.lineCount);
        expectUtf8(mixed, "a\r\nX\r\nb\nc\r\n");

        // 混合换行文件末尾插入：原文件以 CRLF 结尾 → 保留末尾换行，新行内部用 CRLF
        File mixed2 = writeUtf8("ins-mixed2.txt", "a\r\nb\nc\r\n");
        TextEditEngine.Result r3 = TextEditEngine.insertLines(mixed2, 4, "Z\nW", false);
        assertOk(r3, mixed2);
        assertEquals(5, r3.lineCount);
        expectUtf8(mixed2, "a\r\nb\nc\r\nZ\r\nW\r\n");

        // 纯 CR 文件
        File cr = writeUtf8("ins-cr.txt", "a\rb\rc");
        TextEditEngine.Result r4 = TextEditEngine.insertLines(cr, 2, "X\nY", false);
        assertOk(r4, cr);
        assertEquals(5, r4.lineCount);
        expectUtf8(cr, "a\rX\rY\rb\rc");
    }

    // ===================== 21. insertLines：末尾插入时保留「文件末尾是否有换行」 =====================

    @Test
    public void insertLinesAtEndPreservesTrailingNewlineState() throws Exception {
        // 原来有结尾换行 → 插到末尾后仍有结尾换行
        File a = writeUtf8("ins-end-a.txt", "a\nb\n");
        TextEditEngine.Result ra = TextEditEngine.insertLines(a, 3, "X", false);
        assertOk(ra, a);
        assertEquals(3, ra.lineCount);
        expectUtf8(a, "a\nb\nX\n");

        // 原来没有结尾换行 → 插到末尾后仍没有结尾换行
        File b = writeUtf8("ins-end-b.txt", "a\nb");
        TextEditEngine.Result rb = TextEditEngine.insertLines(b, 3, "X", false);
        assertOk(rb, b);
        assertEquals(3, rb.lineCount);
        expectUtf8(b, "a\nb\nX");

        // 内容自带换行：不再重复补
        File c = writeUtf8("ins-end-c.txt", "a\nb\n");
        TextEditEngine.Result rc = TextEditEngine.insertLines(c, 3, "X\n", false);
        assertOk(rc, c);
        assertEquals(3, rc.lineCount);
        expectUtf8(c, "a\nb\nX\n");

        // 多行内容插入到有结尾换行的文件末尾
        File d = writeUtf8("ins-end-d.txt", "a\nb\n");
        TextEditEngine.Result rd = TextEditEngine.insertLines(d, 3, "X\nY", false);
        assertOk(rd, d);
        assertEquals(4, rd.lineCount);
        expectUtf8(d, "a\nb\nX\nY\n");

        // 单行无换行文件：插到末尾（第 2 行前）→ 需补分隔换行，末尾仍无换行
        File e = writeUtf8("ins-end-e.txt", "only");
        TextEditEngine.Result re = TextEditEngine.insertLines(e, 2, "tail", false);
        assertOk(re, e);
        assertEquals(2, re.lineCount);
        expectUtf8(e, "only\ntail");
    }

    // ===================== 22. replaceLines：替换连续多行 =====================

    @Test
    public void replaceLinesReplacesContiguousRangeAndKeepsOtherLines() throws Exception {
        File a = writeUtf8("rl-a.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result ra = TextEditEngine.replaceLines(a, 2, 3, "B1\nB2\nB3", false);
        assertOk(ra, a);
        assertEquals(2, ra.replacements); // 替换了 2 个旧行
        assertEquals(5, ra.lineCount);
        assertEquals(8L, ra.bytesBefore);
        assertEquals("a\nB1\nB2\nB3\nd\n".getBytes(StandardCharsets.UTF_8).length, ra.bytesAfter);
        expectUtf8(a, "a\nB1\nB2\nB3\nd\n");
        assertNoBackup(a);

        File b = writeUtf8("rl-b.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result rb = TextEditEngine.replaceLines(b, 1, 1, "A", false);
        assertOk(rb, b);
        assertEquals(1, rb.replacements);
        assertEquals(4, rb.lineCount);
        expectUtf8(b, "A\nb\nc\nd\n");

        File c = writeUtf8("rl-c.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result rc = TextEditEngine.replaceLines(c, 4, 4, "D\nE", false);
        assertOk(rc, c);
        assertEquals(1, rc.replacements);
        assertEquals(5, rc.lineCount);
        expectUtf8(c, "a\nb\nc\nD\nE\n");

        // 整文件替换
        File d = writeUtf8("rl-d.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result rd = TextEditEngine.replaceLines(d, 1, 4, "ONLY", false);
        assertOk(rd, d);
        assertEquals(4, rd.replacements);
        assertEquals(1, rd.lineCount);
        expectUtf8(d, "ONLY\n");

        // 整文件替换，内容末尾自带换行：不产生额外空行
        File e = writeUtf8("rl-e.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result re = TextEditEngine.replaceLines(e, 1, 4, "ONLY\n", false);
        assertOk(re, e);
        assertEquals(4, re.replacements);
        assertEquals(1, re.lineCount);
        expectUtf8(e, "ONLY\n");
    }

    // ===================== 23. replaceLines：保留文件末尾是否有换行 =====================

    @Test
    public void replaceLinesPreservesTrailingNewlineState() throws Exception {
        // 有结尾换行 → 仍有
        File a = writeUtf8("rl-trail-a.txt", "a\nb\n");
        TextEditEngine.Result ra = TextEditEngine.replaceLines(a, 2, 2, "X", false);
        assertOk(ra, a);
        assertEquals(2, ra.lineCount);
        expectUtf8(a, "a\nX\n");

        // 无结尾换行 → 仍无
        File b = writeUtf8("rl-trail-b.txt", "a\nb");
        TextEditEngine.Result rb = TextEditEngine.replaceLines(b, 2, 2, "X", false);
        assertOk(rb, b);
        assertEquals(2, rb.lineCount);
        expectUtf8(b, "a\nX");

        // 内容末尾的换行只作为最后一行的结束符，不额外产生空行
        File c = writeUtf8("rl-trail-c.txt", "a\nb\n");
        TextEditEngine.Result rc = TextEditEngine.replaceLines(c, 2, 2, "X\n", false);
        assertOk(rc, c);
        assertEquals(2, rc.lineCount);
        expectUtf8(c, "a\nX\n");

        File d = writeUtf8("rl-trail-d.txt", "a\nb");
        TextEditEngine.Result rd = TextEditEngine.replaceLines(d, 2, 2, "X\n", false);
        assertOk(rd, d);
        assertEquals(2, rd.lineCount);
        expectUtf8(d, "a\nX");

        // 多行内容末尾带换行：不产生额外空行，最后一行沿用原行尾换行
        File e = writeUtf8("rl-trail-e.txt", "a\nb\nc\n");
        TextEditEngine.Result re = TextEditEngine.replaceLines(e, 2, 2, "X\nY\n", false);
        assertOk(re, e);
        assertEquals(4, re.lineCount);
        expectUtf8(e, "a\nX\nY\nc\n");

        File g = writeUtf8("rl-trail-g.txt", "a\nb\nc\n");
        TextEditEngine.Result rg = TextEditEngine.replaceLines(g, 2, 2, "X\nY", false);
        assertOk(rg, g);
        assertEquals(4, rg.lineCount);
        expectUtf8(g, "a\nX\nY\nc\n");
    }

    // ===================== 24. replaceLines：空内容 = 删除这些行 =====================

    @Test
    public void replaceLinesWithEmptyContentActsAsDelete() throws Exception {
        File a = writeUtf8("rl-empty-a.txt", "a\nb\nc\n");
        TextEditEngine.Result ra = TextEditEngine.replaceLines(a, 2, 2, "", false);
        assertOk(ra, a);
        assertEquals(1, ra.replacements);
        assertEquals(2, ra.lineCount);
        expectUtf8(a, "a\nc\n");

        File b = writeUtf8("rl-empty-b.txt", "a\nb");
        TextEditEngine.Result rb = TextEditEngine.replaceLines(b, 2, 2, "", false);
        assertOk(rb, b);
        assertEquals(1, rb.lineCount);
        expectUtf8(b, "a\n");

        File c = writeUtf8("rl-empty-c.txt", "a\nb\nc");
        TextEditEngine.Result rc = TextEditEngine.replaceLines(c, 2, 3, "", false);
        assertOk(rc, c);
        assertEquals(2, rc.replacements);
        assertEquals(1, rc.lineCount);
        expectUtf8(c, "a\n");

        File d = writeUtf8("rl-empty-d.txt", "a\nb\nc\n");
        TextEditEngine.Result rd = TextEditEngine.replaceLines(d, 1, 3, "", false);
        assertOk(rd, d);
        assertEquals(3, rd.replacements);
        assertEquals(0, rd.lineCount);
        assertEquals(0L, rd.bytesAfter);
        assertEquals(0L, d.length());
    }

    // ===================== 25. replaceLines：空行、CRLF、混合换行 =====================

    @Test
    public void replaceLinesHandlesBlankLinesAndPreservesMixedTerminators() throws Exception {
        // newContent="\n" → 插入一个空行
        File a = writeUtf8("rl-blank-a.txt", "a\nb\nc\n");
        TextEditEngine.Result ra = TextEditEngine.replaceLines(a, 2, 2, "\n", false);
        assertOk(ra, a);
        assertEquals(3, ra.lineCount);
        expectUtf8(a, "a\n\nc\n");

        // CRLF 文件：新内容里的 \n 归一化成 CRLF
        File b = writeUtf8("rl-crlf-b.txt", "a\r\nb\r\nc\r\n");
        TextEditEngine.Result rb = TextEditEngine.replaceLines(b, 2, 2, "X\nY", false);
        assertOk(rb, b);
        assertEquals(4, rb.lineCount);
        expectUtf8(b, "a\r\nX\r\nY\r\nc\r\n");

        // 混合换行：被替换的第 2 行原本以 LF 结尾 → 新内容最后一行沿用 LF；
        // 新内容内部的新行用主导换行 CRLF；前后其他行自己的换行符不动
        File c = writeUtf8("rl-mixed-c.txt", "a\r\nb\nc\r\n");
        TextEditEngine.Result rc = TextEditEngine.replaceLines(c, 2, 2, "X\nY", false);
        assertOk(rc, c);
        assertEquals(4, rc.lineCount);
        expectUtf8(c, "a\r\nX\r\nY\nc\r\n");

        // 无结尾换行的文件：替换中间行时，新内容最后一行沿用被替换行的 "\n"，后续行仍是最后一行
        File d = writeUtf8("rl-notrail-d.txt", "a\nb\nc");
        TextEditEngine.Result rd = TextEditEngine.replaceLines(d, 2, 2, "X\nY\nZ", false);
        assertOk(rd, d);
        assertEquals(5, rd.lineCount);
        expectUtf8(d, "a\nX\nY\nZ\nc");
    }

    // ===================== 26. replaceLines：内容完全相同 → 成功、无变化、不建备份 =====================

    @Test
    public void replaceLinesWithIdenticalContentIsNoOpWithoutBackup() throws Exception {
        File a = writeUtf8("rl-same-a.txt", "a\nb\nc\n");
        byte[] before = readAll(a);
        TextEditEngine.Result ra = TextEditEngine.replaceLines(a, 2, 2, "b", true);
        assertNotNull(ra);
        assertTrue("无变化也算成功：" + ra.message, ra.success);
        assertFalse(ra.changed);
        assertEquals(0, ra.replacements);
        assertEquals("", ra.backupPath);
        assertEquals(3, ra.lineCount);
        assertEquals(before.length, ra.bytesBefore);
        assertEquals(before.length, ra.bytesAfter);
        assertArrayEquals(before, readAll(a));
        assertNoBackup(a);

        // newContent 末尾多一个换行，但语义上还是同一行 → 仍是 no-op
        File b = writeUtf8("rl-same-b.txt", "a\nb\nc\n");
        byte[] bBefore = readAll(b);
        TextEditEngine.Result rb = TextEditEngine.replaceLines(b, 2, 2, "b\n", true);
        assertNotNull(rb);
        assertTrue(rb.success);
        assertFalse(rb.changed);
        assertEquals(0, rb.replacements);
        assertEquals("", rb.backupPath);
        assertArrayEquals(bBefore, readAll(b));
        assertNoBackup(b);

        // 多行替换成相同的多行
        File c = writeUtf8("rl-same-c.txt", "a\nb\nc\n");
        byte[] cBefore = readAll(c);
        TextEditEngine.Result rc = TextEditEngine.replaceLines(c, 1, 2, "a\nb", true);
        assertNotNull(rc);
        assertTrue(rc.success);
        assertFalse(rc.changed);
        assertEquals(0, rc.replacements);
        assertArrayEquals(cBefore, readAll(c));
        assertNoBackup(c);
    }

    // ===================== 27. replaceLines：null / 空文件 / 越界 → 失败且不改文件 =====================

    @Test
    public void replaceLinesRejectsNullEmptyFileAndOutOfRange() throws Exception {
        File f = writeUtf8("rl-fail.txt", "a\nb\nc\n");
        byte[] before = readAll(f);

        TextEditEngine.Result rNull = TextEditEngine.replaceLines(f, 1, 1, null, true);
        assertFail(rNull, f);
        assertTrue(rNull.message.contains("newContent"));
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        assertFail(TextEditEngine.replaceLines(f, 0, 1, "x", true), f);
        assertFail(TextEditEngine.replaceLines(f, 1, 4, "x", true), f);
        assertFail(TextEditEngine.replaceLines(f, 4, 4, "x", true), f);
        assertFail(TextEditEngine.replaceLines(f, -1, 1, "x", true), f);
        TextEditEngine.Result rSwap = TextEditEngine.replaceLines(f, 3, 2, "x", true);
        assertFail(rSwap, f);
        assertTrue("应说明 startLine > endLine：" + rSwap.message, rSwap.message.contains("startLine"));
        assertTrue(rSwap.message.contains("endLine"));

        // 越界错误信息里应带总行数
        TextEditEngine.Result r4 = TextEditEngine.replaceLines(f, 1, 4, "x", true);
        assertTrue("应告知共 3 行：" + r4.message, r4.message.contains("共 3 行"));
        assertEquals(3, r4.lineCount);
        assertEquals(before.length, r4.bytesBefore);
        assertEquals(before.length, r4.bytesAfter);
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        // 空文件不能替换行（总行数 0）
        File empty = writeRaw("rl-emptyfile.txt", new byte[0]);
        TextEditEngine.Result re = TextEditEngine.replaceLines(empty, 1, 1, "x", true);
        assertFail(re, empty);
        assertTrue("应说明共 0 行：" + re.message, re.message.contains("共 0 行"));
        assertEquals(0, re.lineCount);
        assertEquals(0L, empty.length());
        assertNoBackup(empty);
    }

    // ===================== 28. deleteLines：删除连续行 =====================

    @Test
    public void deleteLinesRemovesContiguousRanges() throws Exception {
        File a = writeUtf8("dl-a.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result ra = TextEditEngine.deleteLines(a, 2, 3, false);
        assertOk(ra, a);
        assertEquals(2, ra.replacements);
        assertEquals(2, ra.lineCount);
        assertEquals(8L, ra.bytesBefore);
        assertEquals(4L, ra.bytesAfter);
        assertEquals("", ra.backupPath);
        expectUtf8(a, "a\nd\n");
        assertNoBackup(a);

        File b = writeUtf8("dl-b.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result rb = TextEditEngine.deleteLines(b, 1, 1, false);
        assertOk(rb, b);
        assertEquals(1, rb.replacements);
        assertEquals(3, rb.lineCount);
        expectUtf8(b, "b\nc\nd\n");

        File c = writeUtf8("dl-c.txt", "a\nb\nc\nd\n");
        TextEditEngine.Result rc = TextEditEngine.deleteLines(c, 4, 4, false);
        assertOk(rc, c);
        assertEquals(1, rc.replacements);
        assertEquals(3, rc.lineCount);
        expectUtf8(c, "a\nb\nc\n");

        // 原文件末尾没有换行：删掉最后一行后，新的最后一行保留原来的 "\n"
        File d = writeUtf8("dl-d.txt", "a\nb");
        TextEditEngine.Result rd = TextEditEngine.deleteLines(d, 2, 2, false);
        assertOk(rd, d);
        assertEquals(1, rd.replacements);
        assertEquals(1, rd.lineCount);
        expectUtf8(d, "a\n");

        File e = writeUtf8("dl-e.txt", "a\nb\nc");
        TextEditEngine.Result re = TextEditEngine.deleteLines(e, 1, 2, false);
        assertOk(re, e);
        assertEquals(2, re.replacements);
        assertEquals(1, re.lineCount);
        expectUtf8(e, "c");

        // 混合换行：只删中间行，其他行的原换行不动
        File g = writeUtf8("dl-mixed-g.txt", "a\r\nb\nc\r\n");
        TextEditEngine.Result rg = TextEditEngine.deleteLines(g, 2, 2, false);
        assertOk(rg, g);
        assertEquals(2, rg.lineCount);
        expectUtf8(g, "a\r\nc\r\n");

        // 删掉全部行 → 空文件
        File h = writeUtf8("dl-all-h.txt", "a\nb\n");
        TextEditEngine.Result rh = TextEditEngine.deleteLines(h, 1, 2, false);
        assertOk(rh, h);
        assertEquals(2, rh.replacements);
        assertEquals(0, rh.lineCount);
        assertEquals(0L, rh.bytesAfter);
        assertEquals(0L, h.length());

        // 带备份删除（GB18030 文件）：备份是原始 GB18030 字节
        File gbk = writeRaw("dl-gbk.txt", gb("第一行\n第二行\n第三行\n"));
        byte[] gbkBefore = readAll(gbk);
        TextEditEngine.Result rGbk = TextEditEngine.deleteLines(gbk, 2, 2, true);
        assertOk(rGbk, gbk);
        assertEquals(1, rGbk.replacements);
        assertEquals(2, rGbk.lineCount);
        assertEquals(backupOf(gbk).getAbsolutePath(), rGbk.backupPath);
        expectBytes(gbk, gb("第一行\n第三行\n"));
        assertArrayEquals(gbkBefore, readAll(backupOf(gbk)));
        assertEquals(GB18030, TextFile.detectCharset(readAll(gbk)));
    }

    // ===================== 29. deleteLines：越界 / 空文件 / start>end → 失败 =====================

    @Test
    public void deleteLinesRejectsOutOfRangeAndEmptyFile() throws Exception {
        File f = writeUtf8("dl-fail.txt", "a\nb\nc\n");
        byte[] before = readAll(f);

        TextEditEngine.Result r0 = TextEditEngine.deleteLines(f, 0, 1, true);
        assertFail(r0, f);
        assertTrue("应说明共 3 行：" + r0.message, r0.message.contains("共 3 行"));

        TextEditEngine.Result r4 = TextEditEngine.deleteLines(f, 1, 4, true);
        assertFail(r4, f);
        assertTrue(r4.message.contains("共 3 行"));
        assertEquals(3, r4.lineCount);
        assertEquals(before.length, r4.bytesBefore);
        assertEquals(before.length, r4.bytesAfter);

        TextEditEngine.Result rSwap = TextEditEngine.deleteLines(f, 3, 2, true);
        assertFail(rSwap, f);
        assertTrue(rSwap.message.contains("startLine"));

        assertFail(TextEditEngine.deleteLines(f, -2, -1, true), f);
        assertArrayEquals(before, readAll(f));
        assertNoBackup(f);

        // 空文件
        File empty = writeRaw("dl-empty.txt", new byte[0]);
        TextEditEngine.Result re = TextEditEngine.deleteLines(empty, 1, 1, true);
        assertFail(re, empty);
        assertTrue("应说明共 0 行：" + re.message, re.message.contains("共 0 行"));
        assertEquals(0L, empty.length());
        assertNoBackup(empty);
    }

    // ===================== 30. 二进制文件：所有操作都拒绝且不改文件 =====================

    @Test
    public void binaryFilesAreRejectedByAllOperations() throws Exception {
        byte[] binary = {0x7F, 'E', 'L', 'F', 0x02, 0x01, 0x01, 0x00, 't', 'e', 'x', 't', 0x00, 0x01, 0x02, 0x03};
        File f = writeRaw("program.bin", binary.clone());

        assertRejectedAsBinary(TextEditEngine.replace(f, "text", "TEXT", 1, false, true), f);
        assertRejectedAsBinary(TextEditEngine.append(f, "more", true, true), f);
        assertRejectedAsBinary(TextEditEngine.insertLines(f, 1, "x", true), f);
        assertRejectedAsBinary(TextEditEngine.replaceLines(f, 1, 1, "x", true), f);
        assertRejectedAsBinary(TextEditEngine.deleteLines(f, 1, 1, true), f);

        assertArrayEquals("二进制原文件不应被修改", binary, readAll(f));
        assertNoBackup(f);

        // 带 UTF-16LE BOM 但解码后是 NUL/控制字符的二进制：也要拒绝
        byte[] utf16Binary = {(byte) 0xFF, (byte) 0xFE, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x02, 0x00, 0x00, 0x00};
        File g = writeRaw("fake-utf16.bin", utf16Binary.clone());
        assertRejectedAsBinary(TextEditEngine.append(g, "x", true, true), g);
        assertArrayEquals("伪 UTF-16 二进制不应被修改", utf16Binary, readAll(g));
        assertNoBackup(g);
    }

    private static void assertRejectedAsBinary(TextEditEngine.Result r, File f) throws IOException {
        assertFail(r, f);
        assertTrue("应说明是二进制文件：" + r.message, r.message.contains("二进制"));
        assertNoBackup(f);
    }

    // ===================== 30b. 无法解码的内容（损坏的 UTF-16 / 非法 GB18030 字节）→ 拒绝编辑，绝不带替换字符写回 =====================

    @Test
    public void malformedEncodingIsRejectedWithoutTouchingFile() throws Exception {
        // UTF-16LE BOM + 奇数个内容字节：最后一个字节无法组成码元 → 严格解码失败
        byte[] oddUtf16 = {(byte) 0xFF, (byte) 0xFE, 'a', 0x00, 'b', 0x00, 0x41};
        File f = writeRaw("broken-utf16.txt", oddUtf16.clone());
        TextEditEngine.Result r = TextEditEngine.append(f, "x", true, true);
        assertFail(r, f);
        assertTrue("应指出 UTF-16LE 解码失败：" + r.message, r.message.contains("UTF-16LE"));
        assertTrue("应说明原文件未修改：" + r.message, r.message.contains("原文件未修改"));
        assertArrayEquals("解码失败时文件字节必须原样保留", oddUtf16, readAll(f));
        assertNoBackup(f);

        // 非法 GB18030 字节序列（0x81 0x7F 不是合法双字节字符）→ 严格解码失败，不能悄悄替换成 '?'
        byte[] badGb = {(byte) 0x81, 0x7F, 0x41, 0x42};
        File g = writeRaw("broken-gb.txt", badGb.clone());
        TextEditEngine.Result rg = TextEditEngine.replace(g, "AB", "CD", 1, false, true);
        assertFail(rg, g);
        assertTrue("应指出 GB18030 解码失败：" + rg.message, rg.message.contains("GB18030"));
        assertTrue(rg.message.contains("原文件未修改"));
        assertArrayEquals("解码失败时文件字节必须原样保留", badGb, readAll(g));
        assertNoBackup(g);
    }

    // ===================== 31. 超过 2MB 拒绝；恰好 2MB 允许 =====================

    @Test(timeout = 30000)
    public void oversizedFileIsRejectedAndExactLimitIsAllowed() throws Exception {
        final int max = TextEditEngine.MAX_FILE_BYTES;
        assertEquals(2 * 1024 * 1024, max);

        // 超过上限 1 字节 → 拒绝
        byte[] tooBig = new byte[max + 1];
        Arrays.fill(tooBig, (byte) 'a');
        File f = writeRaw("too-big.txt", tooBig.clone());
        TextEditEngine.Result r = TextEditEngine.replace(f, "a", "b", 1, false, true);
        assertFail(r, f);
        assertTrue("应说明文件太大：" + r.message, r.message.contains("太大"));
        assertTrue("应给出上限：" + r.message, r.message.contains(String.valueOf(max)));
        assertEquals("", r.backupPath);
        assertArrayEquals("超大文件不应被修改", tooBig, readAll(f));
        assertNoBackup(f);

        // 恰好 2MB → 允许（替换不改变字节数）
        byte[] exact = new byte[max];
        Arrays.fill(exact, (byte) 'a');
        File g = writeRaw("exact-limit.txt", exact);
        TextEditEngine.Result rg = TextEditEngine.replace(g, "a", "b", 1, false, false);
        assertOk(rg, g);
        assertEquals(1, rg.replacements);
        assertEquals(1, rg.lineCount);
        assertEquals((long) max, rg.bytesBefore);
        assertEquals((long) max, rg.bytesAfter);
        assertEquals((long) max, g.length());
        byte[] actual = readAll(g);
        assertEquals('b', actual[0]);
        assertEquals('a', actual[1]);
        assertEquals('a', actual[max - 1]);
        assertNoBackup(g);
    }

    // ===================== 32. 编辑后超过 2MB / 新文本过长 → 拒绝且不备份不改文件 =====================

    @Test(timeout = 30000)
    public void resultTooLargeOrNewTextTooLongIsRejectedBeforeWriting() throws Exception {
        final int max = TextEditEngine.MAX_FILE_BYTES;
        final int maxChars = TextEditEngine.MAX_NEW_TEXT_CHARS;

        // 原文件 2097149 字节（比上限少 3）：追加 4 字节 → 2097153 字节，超过上限
        byte[] near = new byte[max - 3];
        Arrays.fill(near, (byte) 'a');
        File f = writeRaw("near-limit.txt", near.clone());
        TextEditEngine.Result rAppend = TextEditEngine.append(f, "1234", false, true);
        assertFail(rAppend, f);
        assertTrue("应说明编辑后超过上限：" + rAppend.message, rAppend.message.contains("超过"));
        assertTrue(rAppend.message.contains(String.valueOf(max)));
        assertEquals(1, rAppend.lineCount);
        assertEquals((long) (max - 3), rAppend.bytesBefore);
        assertEquals((long) (max - 3), rAppend.bytesAfter);
        assertArrayEquals("超限时必须保持原文件不变", near, readAll(f));
        assertNoBackup(f); // 大小校验在备份之前，不应留下备份

        // replace 让文件增长到上限之上：同样拒绝
        TextEditEngine.Result rReplace = TextEditEngine.replace(f, "aaa", "aaaaaaaaaa", 1, false, true);
        assertFail(rReplace, f);
        assertTrue(rReplace.message.contains("超过"));
        assertArrayEquals(near, readAll(f));
        assertNoBackup(f);

        // 插入多行导致超限
        TextEditEngine.Result rInsert = TextEditEngine.insertLines(f, 1, "1234", true);
        assertFail(rInsert, f);
        assertTrue(rInsert.message.contains("超过"));
        assertArrayEquals(near, readAll(f));
        assertNoBackup(f);

        // 新文本字符数超过 MAX_NEW_TEXT_CHARS（约 1M 字符）→ 在读取/编码前就拒绝
        File small = writeUtf8("small.txt", "x\n");
        byte[] smallBefore = readAll(small);
        String tooLong = repeat('a', maxChars + 1);
        assertEquals(maxChars + 1, tooLong.length());

        TextEditEngine.Result rLongReplace = TextEditEngine.replace(small, "x", tooLong, 1, false, true);
        assertFail(rLongReplace, small);
        assertTrue("应说明替换内容过长：" + rLongReplace.message, rLongReplace.message.contains("过长"));
        assertArrayEquals(smallBefore, readAll(small));
        assertNoBackup(small);

        TextEditEngine.Result rLongAppend = TextEditEngine.append(small, tooLong, true, true);
        assertFail(rLongAppend, small);
        assertTrue("应说明追加内容过长：" + rLongAppend.message, rLongAppend.message.contains("过长"));
        assertArrayEquals(smallBefore, readAll(small));
        assertNoBackup(small);

        TextEditEngine.Result rLongInsert = TextEditEngine.insertLines(small, 1, tooLong, true);
        assertFail(rLongInsert, small);
        assertTrue("应说明插入内容过长：" + rLongInsert.message, rLongInsert.message.contains("过长"));
        assertArrayEquals(smallBefore, readAll(small));

        TextEditEngine.Result rLongLines = TextEditEngine.replaceLines(small, 1, 1, tooLong, true);
        assertFail(rLongLines, small);
        assertTrue("应说明替换内容过长：" + rLongLines.message, rLongLines.message.contains("过长"));
        assertArrayEquals(smallBefore, readAll(small));
        assertNoBackup(small);
    }

    // ===================== 33. 备份：创建、覆盖为本次旧内容、backup=false 不动已有备份 =====================

    @Test
    public void backupIsCreatedOverwrittenAndLeftUntouchedWhenDisabled() throws Exception {
        File f = writeRaw("backup-doc.txt", utf8Bom("版本一\n"));
        byte[] v1 = readAll(f);

        // 第一次编辑：备份 = 版本一（原始字节，含 BOM）
        TextEditEngine.Result r1 = TextEditEngine.replace(f, "版本一", "版本二", 1, false, true);
        assertOk(r1, f);
        File bak = backupOf(f);
        assertEquals(bak.getAbsolutePath(), r1.backupPath);
        assertEquals(f.getParentFile(), bak.getParentFile());
        assertEquals("backup-doc.txt.whale.bak", bak.getName());
        assertTrue("应创建备份文件", bak.isFile());
        assertArrayEquals("备份应等于编辑前的原始字节", v1, readAll(bak));
        assertArrayEquals(utf8Bom("版本二\n"), readAll(f));
        assertEquals(v1.length, r1.bytesBefore);
        assertEquals((long) utf8Bom("版本二\n").length, r1.bytesAfter);
        assertTrue("成功消息里应提到备份：" + r1.message, r1.message.contains(bak.getAbsolutePath()));

        // 第二次编辑（append，backup=true）：备份被覆盖为本次旧内容（版本二）
        byte[] v2 = readAll(f);
        TextEditEngine.Result r2 = TextEditEngine.append(f, "追加\n", true, true);
        assertOk(r2, f);
        assertEquals(bak.getAbsolutePath(), r2.backupPath);
        assertEquals(v2.length, r2.bytesBefore);
        assertEquals(2, r2.lineCount);
        assertArrayEquals("备份应被覆盖为本次编辑前的内容", v2, readAll(bak));
        assertArrayEquals(utf8Bom("版本二\n追加\n"), readAll(f));

        // 第三次编辑（backup=false）：不创建也不改动已有备份；backupPath 为空
        TextEditEngine.Result r3 = TextEditEngine.replaceLines(f, 1, 1, "X", false);
        assertOk(r3, f);
        assertEquals("", r3.backupPath);
        assertArrayEquals("backup=false 时已有备份应保持为第二次编辑前的 v2，不被本次内容覆盖", v2, readAll(bak));
        assertArrayEquals(utf8Bom("X\n追加\n"), readAll(f));
        assertEquals(2, r3.lineCount);

        // backup=false 且本来没有备份：不创建
        File g = writeUtf8("no-backup.txt", "abc\n");
        TextEditEngine.Result rg = TextEditEngine.append(g, "def\n", true, false);
        assertOk(rg, g);
        assertEquals("", rg.backupPath);
        assertNoBackup(g);
        expectUtf8(g, "abc\ndef\n");
    }

    // ===================== 34. 备份路径被目录占用 → 备份失败，中止编辑，不改原文件 =====================

    @Test
    public void backupFailureAbortsEditWithoutTouchingOriginal() throws Exception {
        File f = writeUtf8("blocked.txt", "original\n");
        byte[] before = readAll(f);
        File blocker = new File(tmp.getRoot(), "blocked.txt.whale.bak");
        assertTrue("应能创建占位目录", blocker.mkdirs());
        assertTrue(blocker.isDirectory());

        TextEditEngine.Result r = TextEditEngine.replace(f, "original", "changed", 1, false, true);
        assertFail(r, f);
        assertTrue("应说明备份失败：" + r.message, r.message.contains("备份"));
        assertTrue("应说明原文件未修改：" + r.message, r.message.contains("原文件未修改"));
        assertEquals(1, r.lineCount);
        assertEquals(before.length, r.bytesBefore);
        assertEquals(before.length, r.bytesAfter);
        assertArrayEquals("备份失败时绝不能改原文件", before, readAll(f));
        assertTrue("占位目录应保持原样", blocker.isDirectory());

        // 同样适用于行操作
        TextEditEngine.Result r2 = TextEditEngine.deleteLines(f, 1, 1, true);
        assertFail(r2, f);
        assertTrue(r2.message.contains("备份"));
        assertArrayEquals(before, readAll(f));
    }

    // ===================== 35. 文件不存在 / 目标是目录 / file 为 null → 失败且字段安全 =====================

    @Test
    public void missingDirectoryAndNullTargetsFailSafely() throws Exception {
        File missing = new File(tmp.getRoot(), "no-such-file.txt");
        TextEditEngine.Result rMissing = TextEditEngine.replace(missing, "a", "b", 1, false, true);
        assertFail(rMissing, missing);
        assertTrue("应说明文件不存在：" + rMissing.message, rMissing.message.contains("不存在"));
        assertEquals(0, rMissing.lineCount);
        assertEquals(0L, rMissing.bytesBefore);
        assertEquals(0L, rMissing.bytesAfter);
        assertFalse(new File(tmp.getRoot(), "no-such-file.txt.whale.bak").exists());

        File dir = tmp.newFolder("a-directory");
        TextEditEngine.Result rDir = TextEditEngine.append(dir, "x", true, true);
        assertFail(rDir, dir);
        assertTrue("应说明不是普通文件：" + rDir.message, rDir.message.contains("不是普通文件"));
        assertFalse("不应在目录旁建备份", backupOf(dir).exists());

        // file == null：每个公开方法都返回失败而不是抛异常
        TextEditEngine.Result[] nullResults = {
                TextEditEngine.replace(null, "a", "b", 1, false, true),
                TextEditEngine.append(null, "x", true, true),
                TextEditEngine.insertLines(null, 1, "x", true),
                TextEditEngine.replaceLines(null, 1, 1, "x", true),
                TextEditEngine.deleteLines(null, 1, 1, true)
        };
        for (TextEditEngine.Result r : nullResults) {
            assertNotNull(r);
            assertNotNull(r.message);
            assertNotNull(r.backupPath);
            assertFalse("file 为 null 时应失败：" + r.message, r.success);
            assertFalse(r.changed);
            assertEquals(0, r.replacements);
            assertEquals("", r.backupPath);
            assertTrue(r.message.contains("路径为空"));
        }
    }

    // ===================== 36. 纯 CR 文件 + 无换行文件的默认 "\n" =====================

    @Test
    public void crOnlyFilesAndNoNewlineDefaultAreHandled() throws Exception {
        // 纯 CR：行号按 CR 分段；新内容用 CR
        File a = writeUtf8("cr-a.txt", "a\rb\rc");
        TextEditEngine.Result ra = TextEditEngine.replaceLines(a, 2, 2, "B", false);
        assertOk(ra, a);
        assertEquals(3, ra.lineCount);
        expectUtf8(a, "a\rB\rc");
        assertFalse("纯 CR 文件不应出现 \\n", new String(readAll(a), StandardCharsets.UTF_8).contains("\n"));

        File b = writeUtf8("cr-b.txt", "a\rb\rc");
        TextEditEngine.Result rb = TextEditEngine.insertLines(b, 2, "X\nY", false);
        assertOk(rb, b);
        assertEquals(5, rb.lineCount);
        expectUtf8(b, "a\rX\rY\rb\rc");

        File c = writeUtf8("cr-c.txt", "a\rb\rc");
        TextEditEngine.Result rc = TextEditEngine.deleteLines(c, 2, 2, false);
        assertOk(rc, c);
        assertEquals(2, rc.lineCount);
        expectUtf8(c, "a\rc");

        // 只有一个 CR 的文件（1 行，带结尾换行）
        File d = writeUtf8("cr-d.txt", "a\r");
        TextEditEngine.Result rd = TextEditEngine.insertLines(d, 2, "b", false);
        assertOk(rd, d);
        assertEquals(2, rd.lineCount);
        expectUtf8(d, "a\rb\r");

        // 没有任何换行的文件：主导换行默认 "\n"（与系统无关），append 补的就是 "\n"
        File e = writeUtf8("no-newline.txt", "abc");
        TextEditEngine.Result re = TextEditEngine.append(e, "def", true, false);
        assertOk(re, e);
        assertEquals(2, re.lineCount);
        expectBytes(e, "abc\ndef".getBytes(StandardCharsets.UTF_8));
        assertFalse(new String(readAll(e), StandardCharsets.UTF_8).contains("\r"));
    }
}
