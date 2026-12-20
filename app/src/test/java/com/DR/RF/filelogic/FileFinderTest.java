package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * FileFinder 的纯 JVM 单元测试（JUnit4 + TemporaryFolder）：在临时目录里造真实文件树，
 * 覆盖名称/内容/大小/时间条件、AND 组合、编码、片段、限制与统计、遍历顺序、隐藏项、目录、回收站与符号链接。
 */
public class FileFinderTest {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    // ===================== 测试辅助 =====================

    private File dir(String rel) {
        File d = new File(tmp.getRoot(), rel);
        assertTrue("创建目录失败：" + d, d.isDirectory() || d.mkdirs());
        return d;
    }

    private File file(String rel, String utf8Content) throws IOException {
        return fileBytes(rel, utf8Content.getBytes(StandardCharsets.UTF_8));
    }

    private File fileBytes(String rel, byte[] data) throws IOException {
        File f = new File(tmp.getRoot(), rel);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            assertTrue("创建父目录失败：" + parent, parent.mkdirs());
        }
        Files.write(f.toPath(), data);
        return f;
    }

    /** 生成指定字节数的文件：开头写入 prefix，其余用 pad 填满 */
    private File paddedFile(String rel, String prefix, int totalBytes, char pad) throws IOException {
        byte[] data = new byte[totalBytes];
        Arrays.fill(data, (byte) pad);
        byte[] p = prefix.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(p, 0, data, 0, Math.min(p.length, totalBytes));
        return fileBytes(rel, data);
    }

    private static FileFinder.Query query(File... roots) {
        FileFinder.Query q = new FileFinder.Query();
        for (File root : roots) {
            q.roots.add(root);
        }
        return q;
    }

    private static List<String> rels(FileFinder.Outcome o) {
        List<String> out = new ArrayList<String>();
        for (FileFinder.Match m : o.matches) {
            out.add(m.relativePath);
        }
        return out;
    }

    private static List<String> sortedRels(FileFinder.Outcome o) {
        List<String> out = rels(o);
        Collections.sort(out);
        return out;
    }

    private static void assertNoMatchAndNoScan(FileFinder.Outcome o) {
        assertNotNull(o);
        assertNotNull(o.matches);
        assertTrue("不应有命中：" + rels(o), o.matches.isEmpty());
        assertEquals(0, o.scannedFiles);
        assertEquals(0, o.scannedDirs);
        assertEquals(0, o.unreadableDirs);
        assertFalse(o.truncated);
        assertFalse(o.timedOut);
        assertFalse(o.scanLimitReached);
        assertFalse(o.contentBytesLimitReached);
        assertEquals(0L, o.contentBytesRead);
    }

    // ===================== 1. 默认值与空条件 =====================

    @Test
    public void defaultsAndEmptyConditionsReturnEmptyOutcome() throws Exception {
        FileFinder.Query d = new FileFinder.Query();
        assertNotNull(d.roots);
        assertTrue(d.roots.isEmpty());
        assertEquals("", d.nameQuery);
        assertEquals("", d.contentQuery);
        assertEquals(0L, d.minSize);
        assertEquals(0L, d.maxSize);
        assertEquals(0L, d.modifiedAfter);
        assertEquals(0L, d.modifiedBefore);
        assertFalse(d.includeDirs);
        assertTrue(d.includeHidden);
        assertFalse(d.caseSensitive);
        assertEquals(50, d.maxResults);
        assertEquals(32, d.maxDepth);
        assertEquals(30000, d.maxScannedFiles);
        assertEquals(20000L, d.timeLimitMs);
        assertEquals(64L * 1024L * 1024L, d.contentBytesLimit);
        assertEquals(FileFinder.DEFAULT_CONTENT_BYTES_LIMIT, d.contentBytesLimit);
        assertEquals(50, FileFinder.DEFAULT_MAX_RESULTS);
        assertEquals(500, FileFinder.MAX_RESULTS_LIMIT);
        assertEquals(1024L * 1024L, FileFinder.MAX_CONTENT_FILE_BYTES);

        file("a.txt", "alpha\n");
        dir("sub");

        // 只有空白：name/content 都视为未设置，size/time 也没设 → 不扫描
        FileFinder.Query blank = query(tmp.getRoot());
        blank.nameQuery = "   ";
        blank.contentQuery = "\t\n ";
        blank.includeDirs = true;
        assertNoMatchAndNoScan(FileFinder.search(blank));

        // null Query / roots 为 null / roots 为空
        assertNoMatchAndNoScan(FileFinder.search(null));
        FileFinder.Query nullRoots = new FileFinder.Query();
        nullRoots.nameQuery = "a";
        nullRoots.roots = null;
        assertNoMatchAndNoScan(FileFinder.search(nullRoots));
        FileFinder.Query noRoots = new FileFinder.Query();
        noRoots.contentQuery = "alpha";
        assertNoMatchAndNoScan(FileFinder.search(noRoots));
    }

    // ===================== 2. 无效 / 重复 root 不崩 =====================

    @Test
    public void invalidAndDuplicateRootsAreSkippedSafely() throws Exception {
        File root = dir("root");
        file("root/keep.txt", "keep\n");
        file("root/sub/inner.txt", "inner\n");

        File missing = new File(root, "does-not-exist");
        File notADir = new File(root, "keep.txt");

        FileFinder.Query onlyBad = new FileFinder.Query();
        onlyBad.roots.add(missing);
        onlyBad.roots.add(notADir);
        onlyBad.nameQuery = "keep";
        assertNoMatchAndNoScan(FileFinder.search(onlyBad));

        FileFinder.Query mixed = new FileFinder.Query();
        mixed.roots.add(null);
        mixed.roots.add(missing);
        mixed.roots.add(notADir);
        mixed.roots.add(root);
        mixed.roots.add(root);                       // 重复 root
        mixed.roots.add(new File(root, "sub/.."));   // 同一目录的另一种写法
        mixed.nameQuery = "*.txt";
        FileFinder.Outcome o = FileFinder.search(mixed);
        assertEquals(Arrays.asList("keep.txt", "sub/inner.txt"), rels(o));
        assertEquals(2, o.scannedFiles);
        assertEquals(2, o.scannedDirs); // root 与 sub 各列出一次；无效/重复 root 不计入
        assertEquals(0, o.unreadableDirs);
        assertFalse(o.truncated);

        // root 自身不参与匹配（即使它的名字命中且 includeDirs=true）
        File named = dir("named-root");
        file("named-root/other.txt", "x");
        FileFinder.Query self = query(named);
        self.nameQuery = "named-root";
        self.includeDirs = true;
        assertTrue(FileFinder.search(self).matches.isEmpty());
    }

    // ===================== 3. 名称包含：忽略大小写、BFS 顺序、中文 =====================

    @Test
    public void nameContainsIsCaseInsensitiveAndStableBfsOrder() throws Exception {
        File root = dir("root");
        file("root/Report.TXT", "1");
        file("root/docs/final-report.md", "2");
        file("root/docs/Notes/REPORT_draft.txt", "3");
        file("root/docs/年度报告.txt", "4");
        file("root/other/readme.md", "5");
        dir("root/Reports");

        FileFinder.Query q = query(root);
        q.nameQuery = "report";
        FileFinder.Outcome o = FileFinder.search(q);
        assertEquals(Arrays.asList("Report.TXT", "docs/final-report.md", "docs/Notes/REPORT_draft.txt"), rels(o));
        assertEquals(3, o.matches.size());
        assertFalse(o.truncated);
        assertFalse(o.timedOut);
        assertFalse(o.scanLimitReached);
        assertEquals(5, o.scannedFiles);
        assertEquals(5, o.scannedDirs); // root, docs, other, Reports, docs/Notes
        for (FileFinder.Match m : o.matches) {
            assertFalse(m.directory);
            assertEquals(0, m.lineNumber);
            assertEquals("", m.snippet);
            assertTrue(m.size > 0);
            assertTrue(m.modifiedTime > 0);
        }
        assertEquals(new File(root, "Report.TXT").getAbsolutePath(), o.matches.get(0).file.getAbsolutePath());

        // 前后空白 trim 后等价
        FileFinder.Query spaced = query(root);
        spaced.nameQuery = "  RePoRt  ";
        assertEquals(rels(o), rels(FileFinder.search(spaced)));

        // 中文名称
        FileFinder.Query zh = query(root);
        zh.nameQuery = "年度报告";
        assertEquals(Collections.singletonList("docs/年度报告.txt"), rels(FileFinder.search(zh)));
    }

    // ===================== 4. 大小写敏感 =====================

    @Test
    public void caseSensitiveNameMatching() throws Exception {
        // 注意：Windows 文件系统不区分大小写，不能在同一目录放仅大小写不同的同名文件；
        // 这里用主名相同但扩展名不同的文件来验证大小写匹配规则。
        File root = dir("root");
        file("root/REPORT.log", "a");
        file("root/Report.md", "b");
        file("root/report.txt", "c");
        file("root/docs/report.csv", "d");
        file("root/docs/Other.md", "e");

        FileFinder.Query ci = query(root);
        ci.nameQuery = "report";
        FileFinder.Outcome all = FileFinder.search(ci);
        assertEquals(4, all.matches.size());
        // 同层按名称忽略大小写排序：REPORT.log < Report.md < report.txt，下一层 docs/report.csv 在后
        assertEquals(Arrays.asList("REPORT.log", "Report.md", "report.txt", "docs/report.csv"), rels(all));

        // 区分大小写：只命中全小写的 "report.*"
        FileFinder.Query cs = query(root);
        cs.nameQuery = "report";
        cs.caseSensitive = true;
        assertEquals(Arrays.asList("report.txt", "docs/report.csv"), rels(FileFinder.search(cs)));

        FileFinder.Query csUpper = query(root);
        csUpper.nameQuery = "REPORT";
        csUpper.caseSensitive = true;
        assertEquals(Collections.singletonList("REPORT.log"), rels(FileFinder.search(csUpper)));

        FileFinder.Query csTitle = query(root);
        csTitle.nameQuery = "Report";
        csTitle.caseSensitive = true;
        assertEquals(Collections.singletonList("Report.md"), rels(FileFinder.search(csTitle)));
    }

    // ===================== 5. glob：* 与 ? =====================

    @Test
    public void globMatchesWholeFileNameWithStarAndQuestionMark() throws Exception {
        File root = dir("root");
        file("root/a1.txt", "1");
        file("root/a2.txt", "2");
        file("root/a10.txt", "3");
        file("root/a.txt", "4");
        file("root/a1.log", "5");
        file("root/A4.TXT", "6");
        file("root/b1.txt", "7");

        // ? 恰好匹配一个字符（不能是 0 个或 2 个），且按整个文件名匹配
        FileFinder.Query q = query(root);
        q.nameQuery = "a?.txt";
        assertEquals(Arrays.asList("a1.txt", "a2.txt", "A4.TXT"), rels(FileFinder.search(q)));

        FileFinder.Query cs = query(root);
        cs.nameQuery = "a?.txt";
        cs.caseSensitive = true;
        assertEquals(Arrays.asList("a1.txt", "a2.txt"), rels(FileFinder.search(cs)));

        // * 可匹配 0 个或多个字符
        FileFinder.Query star = query(root);
        star.nameQuery = "a*.txt";
        assertEquals(Arrays.asList("a.txt", "a1.txt", "a10.txt", "a2.txt", "A4.TXT"), rels(FileFinder.search(star)));

        FileFinder.Query log = query(root);
        log.nameQuery = "*.log";
        assertEquals(Collections.singletonList("a1.log"), rels(FileFinder.search(log)));

        FileFinder.Query upper = query(root);
        upper.nameQuery = "*.TXT";
        upper.caseSensitive = true;
        assertEquals(Collections.singletonList("A4.TXT"), rels(FileFinder.search(upper)));

        FileFinder.Query all = query(root);
        all.nameQuery = "*";
        assertEquals(7, FileFinder.search(all).matches.size());
    }

    // ===================== 6. 名称里的正则元字符按字面处理 =====================

    @Test
    public void regexMetacharactersInNameAreTreatedLiterally() throws Exception {
        File root = dir("root");
        file("root/a+b.txt", "1");
        file("root/aab.txt", "2");
        file("root/(x).txt", "3");
        file("root/x.txt", "4");
        file("root/price$.txt", "5");
        file("root/a[1].txt", "6");
        file("root/a1.txt", "7");

        FileFinder.Query plus = query(root);
        plus.nameQuery = "a+b";
        assertEquals(Collections.singletonList("a+b.txt"), rels(FileFinder.search(plus)));

        FileFinder.Query paren = query(root);
        paren.nameQuery = "(x)";
        assertEquals(Collections.singletonList("(x).txt"), rels(FileFinder.search(paren)));

        FileFinder.Query dollar = query(root);
        dollar.nameQuery = "price$";
        assertEquals(Collections.singletonList("price$.txt"), rels(FileFinder.search(dollar)));

        FileFinder.Query bracket = query(root);
        bracket.nameQuery = "a[1]";
        assertEquals(Collections.singletonList("a[1].txt"), rels(FileFinder.search(bracket)));

        // 含 '[' 与 ']' 的名称条件走 glob：[] 不是正则字符类，只按字面匹配
        FileFinder.Query globLiteral = query(root);
        globLiteral.nameQuery = "a[1].txt";
        assertEquals(Collections.singletonList("a[1].txt"), rels(FileFinder.search(globLiteral)));

        // glob 里的 ? 可以匹配方括号内的单个字符
        FileFinder.Query globQ = query(root);
        globQ.nameQuery = "a[?].txt";
        assertEquals(Collections.singletonList("a[1].txt"), rels(FileFinder.search(globQ)));
    }

    // ===================== 7. 大小边界（含边界） =====================

    @Test
    public void sizeBoundsAreInclusive() throws Exception {
        File root = dir("root");
        fileBytes("root/size_00.bin", new byte[0]);
        paddedFile("root/size_05.bin", "", 5, 'a');
        paddedFile("root/size_10.bin", "", 10, 'a');
        paddedFile("root/size_11.bin", "", 11, 'a');
        paddedFile("root/size_20.bin", "", 20, 'a');

        FileFinder.Query range = query(root);
        range.minSize = 10;
        range.maxSize = 20;
        FileFinder.Outcome o = FileFinder.search(range);
        assertEquals(Arrays.asList("size_10.bin", "size_11.bin", "size_20.bin"), rels(o));
        assertEquals(10L, o.matches.get(0).size);
        assertEquals(20L, o.matches.get(2).size);

        FileFinder.Query exact = query(root);
        exact.minSize = 10;
        exact.maxSize = 10;
        assertEquals(Collections.singletonList("size_10.bin"), rels(FileFinder.search(exact)));

        FileFinder.Query minOnly = query(root);
        minOnly.minSize = 11;
        assertEquals(Arrays.asList("size_11.bin", "size_20.bin"), rels(FileFinder.search(minOnly)));

        FileFinder.Query maxOnly = query(root);
        maxOnly.maxSize = 10;
        assertEquals(Arrays.asList("size_00.bin", "size_05.bin", "size_10.bin"), rels(FileFinder.search(maxOnly)));

        // 只有大小条件也能搜索（names 不限）
        FileFinder.Query minZeroBytes = query(root);
        minZeroBytes.minSize = 1;
        minZeroBytes.maxSize = 5;
        assertEquals(Arrays.asList("size_05.bin"), rels(FileFinder.search(minZeroBytes)));

        // 矛盾区间：直接空结果，不扫描
        FileFinder.Query bad = query(root);
        bad.minSize = 100;
        bad.maxSize = 10;
        assertNoMatchAndNoScan(FileFinder.search(bad));
    }

    // ===================== 8. 修改时间边界（含边界） =====================

    @Test
    public void modifiedTimeBoundsAreInclusive() throws Exception {
        File root = dir("root");
        File oldFile = file("root/old.txt", "old\n");
        File midFile = file("root/mid.txt", "mid\n");
        File newFile = file("root/new.txt", "new\n");

        // 用整秒时间，避免 FAT 等文件系统把毫秒截断；边界用回读到的真实时间
        long base = (System.currentTimeMillis() / 1000L) * 1000L - 3600_000L;
        assertTrue(oldFile.setLastModified(base));
        assertTrue(midFile.setLastModified(base + 100_000L));
        assertTrue(newFile.setLastModified(base + 200_000L));
        long tOld = oldFile.lastModified();
        long tMid = midFile.lastModified();
        long tNew = newFile.lastModified();
        Assume.assumeTrue("当前文件系统无法保留测试所需的时间戳精度，跳过修改时间边界测试",
                tOld > 0 && tOld < tMid && tMid < tNew);

        // 起止都含边界：mid 与 new 都在 [tMid, tNew] 内
        FileFinder.Query range = query(root);
        range.modifiedAfter = tMid;
        range.modifiedBefore = tNew;
        FileFinder.Outcome o = FileFinder.search(range);
        assertEquals(Arrays.asList("mid.txt", "new.txt"), rels(o));
        assertEquals(tMid, o.matches.get(0).modifiedTime);

        // 只设上界：old 与 mid
        FileFinder.Query beforeOnly = query(root);
        beforeOnly.modifiedBefore = tMid;
        assertEquals(Arrays.asList("mid.txt", "old.txt"), rels(FileFinder.search(beforeOnly)));

        // 只设下界：只有 new
        FileFinder.Query afterOnly = query(root);
        afterOnly.modifiedAfter = tNew;
        assertEquals(Collections.singletonList("new.txt"), rels(FileFinder.search(afterOnly)));

        // 上下界相等且恰好等于某文件时间：只命中该文件
        FileFinder.Query equal = query(root);
        equal.modifiedAfter = tOld;
        equal.modifiedBefore = tOld;
        assertEquals(Collections.singletonList("old.txt"), rels(FileFinder.search(equal)));

        // 矛盾区间：直接空结果
        FileFinder.Query bad = query(root);
        bad.modifiedAfter = tNew;
        bad.modifiedBefore = tOld;
        assertNoMatchAndNoScan(FileFinder.search(bad));
    }

    // ===================== 9. 内容搜索：UTF-8 / GB18030 / UTF-16LE BOM、行号与片段 =====================

    @Test
    public void contentSearchSupportsUtf8Gb18030AndUtf16WithLineNumbersAndSnippets() throws Exception {
        File root = dir("root");
        // UTF-8 + CRLF：命中在第 2 行，行首行尾有空白需要 trim
        file("root/utf8.txt", "第一行\r\n  这里有关键字：鲸鱼助手  \r\n第三行\r\n");
        // GB18030（GBK 超集），没有 BOM：命中在第 2 行
        fileBytes("root/gbk.txt", "GBK 第一行\n第二行含关键词\n第三行关键词\n".getBytes(GB18030));
        // UTF-16LE + BOM：关键字大小写混排，按忽略大小写命中第 2 行
        String utf16Text = "alpha\r\n  第二行 Keyword here  \r\nomega";
        byte[] utf16Body = utf16Text.getBytes(StandardCharsets.UTF_16LE);
        byte[] utf16Bytes = new byte[2 + utf16Body.length];
        utf16Bytes[0] = (byte) 0xFF;
        utf16Bytes[1] = (byte) 0xFE;
        System.arraycopy(utf16Body, 0, utf16Bytes, 2, utf16Body.length);
        fileBytes("root/utf16.txt", utf16Bytes);

        // 确认测试数据本身被现有 TextFile 识别为预期编码（防止测试造错数据）
        assertEquals(GB18030, TextFile.detectCharset(Files.readAllBytes(new File(root, "gbk.txt").toPath())));
        assertEquals(StandardCharsets.UTF_16LE,
                TextFile.detectCharset(Files.readAllBytes(new File(root, "utf16.txt").toPath())));

        FileFinder.Query zh = query(root);
        zh.contentQuery = "鲸鱼助手";
        FileFinder.Outcome oz = FileFinder.search(zh);
        assertEquals(Collections.singletonList("utf8.txt"), rels(oz));
        FileFinder.Match mz = oz.matches.get(0);
        assertFalse(mz.directory);
        assertEquals(2, mz.lineNumber);
        assertEquals("这里有关键字：鲸鱼助手", mz.snippet);
        assertFalse(oz.truncated);
        assertEquals(3, oz.scannedFiles);

        FileFinder.Query gbk = query(root);
        gbk.contentQuery = "关键词";
        FileFinder.Outcome og = FileFinder.search(gbk);
        assertEquals(Collections.singletonList("gbk.txt"), rels(og));
        assertEquals(2, og.matches.get(0).lineNumber);
        assertEquals("第二行含关键词", og.matches.get(0).snippet);

        FileFinder.Query en = query(root);
        en.contentQuery = "keyword";
        FileFinder.Outcome oe = FileFinder.search(en);
        assertEquals(Collections.singletonList("utf16.txt"), rels(oe));
        assertEquals(2, oe.matches.get(0).lineNumber);
        assertEquals("第二行 Keyword here", oe.matches.get(0).snippet);
        assertEquals(0, oe.matches.get(0).size % 2); // UTF-16 字节数为偶数
        assertTrue("内容读取字节数应累计", oe.contentBytesRead > 0);
        assertEquals(0, oe.skippedBinaryFiles);
        assertEquals(0, oe.skippedLargeFiles);

        // 同一文件里多次出现也只返回一条（每文件一条），取第一次出现
        assertEquals(1, og.matches.size());
    }

    // ===================== 10. 内容大小写与 trim =====================

    @Test
    public void contentSearchRespectsCaseSensitivityAndTrimsQuery() throws Exception {
        File root = dir("root");
        file("root/case.txt", "Hello World\nhello world\nHELLO WORLD\n");

        FileFinder.Query ci = query(root);
        ci.contentQuery = "hello world";
        FileFinder.Outcome o = FileFinder.search(ci);
        assertEquals(1, o.matches.size());
        assertEquals(1, o.matches.get(0).lineNumber);
        assertEquals("Hello World", o.matches.get(0).snippet);

        // 查询词前后空白 trim 后等价
        FileFinder.Query spaced = query(root);
        spaced.contentQuery = "  hello world  ";
        FileFinder.Outcome os = FileFinder.search(spaced);
        assertEquals(1, os.matches.size());
        assertEquals(1, os.matches.get(0).lineNumber);
        assertEquals("Hello World", os.matches.get(0).snippet);

        FileFinder.Query csLower = query(root);
        csLower.contentQuery = "hello world";
        csLower.caseSensitive = true;
        FileFinder.Outcome ol = FileFinder.search(csLower);
        assertEquals(1, ol.matches.size());
        assertEquals(2, ol.matches.get(0).lineNumber);
        assertEquals("hello world", ol.matches.get(0).snippet);

        FileFinder.Query csUpper = query(root);
        csUpper.contentQuery = "HELLO WORLD";
        csUpper.caseSensitive = true;
        FileFinder.Outcome ou = FileFinder.search(csUpper);
        assertEquals(1, ou.matches.size());
        assertEquals(3, ou.matches.get(0).lineNumber);
        assertEquals("HELLO WORLD", ou.matches.get(0).snippet);

        // 混合大小写的查询词 + 不区分大小写：命中第 1 行的 "Hello World"
        FileFinder.Query mixedCase = query(root);
        mixedCase.contentQuery = "HeLLo";
        FileFinder.Outcome om = FileFinder.search(mixedCase);
        assertEquals(1, om.matches.size());
        assertEquals(1, om.matches.get(0).lineNumber);
        assertEquals("Hello World", om.matches.get(0).snippet);

        // 区分大小写时必须逐字符一致："Hello" 只命中第 1 行
        FileFinder.Query csHello = query(root);
        csHello.contentQuery = "Hello";
        csHello.caseSensitive = true;
        FileFinder.Outcome oh = FileFinder.search(csHello);
        assertEquals(1, oh.matches.size());
        assertEquals(1, oh.matches.get(0).lineNumber);
        assertEquals("Hello World", oh.matches.get(0).snippet);
    }

    // ===================== 11. 内容按字面匹配：正则元字符、可跨行 =====================

    @Test
    public void contentSearchIsLiteralAndSupportsMultilineQuery() throws Exception {
        File root = dir("root");
        file("root/regex.txt", "a+b aab\n.* not regex\nprice $1 \\d\n");
        file("root/other.txt", "nothing here\n");

        FileFinder.Query plus = query(root);
        plus.contentQuery = "a+b";
        FileFinder.Outcome op = FileFinder.search(plus);
        assertEquals(Collections.singletonList("regex.txt"), rels(op));
        assertEquals(1, op.matches.get(0).lineNumber);
        assertEquals("a+b aab", op.matches.get(0).snippet);

        // ".*" 只按字面匹配，不当作任意字符
        FileFinder.Query dotStar = query(root);
        dotStar.contentQuery = ".*";
        FileFinder.Outcome od = FileFinder.search(dotStar);
        assertEquals(Collections.singletonList("regex.txt"), rels(od));
        assertEquals(2, od.matches.get(0).lineNumber);
        assertEquals(".* not regex", od.matches.get(0).snippet);

        // "." 不匹配任意字符："a.b" 不应命中 "a+b" 或 "aab"
        FileFinder.Query dot = query(root);
        dot.contentQuery = "a.b";
        assertTrue(FileFinder.search(dot).matches.isEmpty());

        // "$1 \\d" 按字面命中
        FileFinder.Query dollar = query(root);
        dollar.contentQuery = "$1 \\d";
        FileFinder.Outcome odollar = FileFinder.search(dollar);
        assertEquals(Collections.singletonList("regex.txt"), rels(odollar));
        assertEquals(3, odollar.matches.get(0).lineNumber);
        assertEquals("price $1 \\d", odollar.matches.get(0).snippet);

        // 查询词可以包含换行：按字面跨行匹配，行号取命中起点所在行，片段取起点所在行
        FileFinder.Query multiLine = query(root);
        multiLine.contentQuery = "aab\n.*";
        FileFinder.Outcome om = FileFinder.search(multiLine);
        assertEquals(Collections.singletonList("regex.txt"), rels(om));
        assertEquals(1, om.matches.get(0).lineNumber);
        assertEquals("a+b aab", om.matches.get(0).snippet);

        // CRLF 文件里用 "\n" 当查询词不会匹配 "\r\n"（字面匹配）
        file("root/crlf.txt", "line one\r\nline two\r\n");
        FileFinder.Query lfInCrlf = query(root);
        lfInCrlf.contentQuery = "one\nline";
        assertTrue(FileFinder.search(lfInCrlf).matches.isEmpty());
        FileFinder.Query crlfInCrlf = query(root);
        crlfInCrlf.contentQuery = "one\r\nline";
        FileFinder.Outcome oc = FileFinder.search(crlfInCrlf);
        assertEquals(Collections.singletonList("crlf.txt"), rels(oc));
        assertEquals(1, oc.matches.get(0).lineNumber);
    }

    // ===================== 12. 片段：trim、最长 160、围绕关键字截断 =====================

    @Test
    public void contentSnippetIsTrimmedAndCenteredAroundKeywordWithin160Chars() throws Exception {
        File root = dir("root");
        StringBuilder longLine = new StringBuilder();
        longLine.append("first\nsecond\n    ");
        for (int i = 0; i < 100; i++) {
            longLine.append('x');
        }
        longLine.append("NEEDLE");
        for (int i = 0; i < 200; i++) {
            longLine.append('y');
        }
        longLine.append("    \nlast\n");
        file("root/long.txt", longLine.toString());

        StringBuilder exactLine = new StringBuilder();
        for (int i = 0; i < 156; i++) {
            exactLine.append('z');
        }
        exactLine.append("MARK");
        assertEquals(160, exactLine.length());
        file("root/exact.txt", exactLine + "\n");

        file("root/short.txt", "  short hit  \n");

        FileFinder.Query findLong = query(root);
        findLong.contentQuery = "NEEDLE";
        FileFinder.Outcome ol = FileFinder.search(findLong);
        assertEquals(Collections.singletonList("long.txt"), rels(ol));
        FileFinder.Match ml = ol.matches.get(0);
        assertEquals(3, ml.lineNumber);
        assertTrue("片段不应超过 160 字符，实际 " + ml.snippet.length(), ml.snippet.length() <= 160);
        assertTrue("过长行的片段应包含关键字，实际：" + ml.snippet, ml.snippet.contains("NEEDLE"));
        assertEquals("片段不应有首尾空白", ml.snippet.trim(), ml.snippet);
        assertTrue("关键字在中间时应截断并加省略号", ml.snippet.startsWith("…") && ml.snippet.endsWith("…"));

        // 恰好 160 字符的整行不截断、不加省略号
        FileFinder.Query findExact = query(root);
        findExact.contentQuery = "MARK";
        FileFinder.Outcome oe = FileFinder.search(findExact);
        assertEquals(Collections.singletonList("exact.txt"), rels(oe));
        assertEquals(1, oe.matches.get(0).lineNumber);
        assertEquals(160, oe.matches.get(0).snippet.length());
        assertEquals(exactLine.toString(), oe.matches.get(0).snippet);

        // 短行去首尾空白
        FileFinder.Query findShort = query(root);
        findShort.contentQuery = "hit";
        FileFinder.Outcome os = FileFinder.search(findShort);
        assertEquals(Collections.singletonList("short.txt"), rels(os));
        assertEquals("short hit", os.matches.get(0).snippet);
        assertEquals(1, os.matches.get(0).lineNumber);
    }

    // ===================== 13. name + content + size 的 AND 组合 =====================

    @Test
    public void nameContentAndSizeConditionsCombineWithAnd() throws Exception {
        File root = dir("root");
        file("root/report-good.txt", "needle needle\nneedle\n");
        file("root/report-bad.txt", "nothing to see\n");
        file("root/other.txt", "needle\n");
        file("root/report-good2.txt", "no match here\n");

        FileFinder.Query q = query(root);
        q.nameQuery = "report";
        q.contentQuery = "needle";
        FileFinder.Outcome o = FileFinder.search(q);
        assertEquals("每个文件只返回一条", 1, o.matches.size());
        assertEquals("report-good.txt", o.matches.get(0).relativePath);
        assertEquals(1, o.matches.get(0).lineNumber);
        assertEquals("needle needle", o.matches.get(0).snippet);
        assertEquals(4, o.scannedFiles); // 四个文件都检查过；只有 report-good.txt 同时满足名称与内容

        // 加上大小下界仍命中
        FileFinder.Query withSize = query(root);
        withSize.nameQuery = "report";
        withSize.contentQuery = "needle";
        withSize.minSize = 1;
        withSize.maxSize = 30;
        assertEquals(Collections.singletonList("report-good.txt"), rels(FileFinder.search(withSize)));

        // 大小上限把唯一候选排除 → 空结果
        FileFinder.Query tooSmall = query(root);
        tooSmall.nameQuery = "report";
        tooSmall.contentQuery = "needle";
        tooSmall.maxSize = 5;
        assertTrue(FileFinder.search(tooSmall).matches.isEmpty());

        // 只有内容条件：不要求名称
        FileFinder.Query contentOnly = query(root);
        contentOnly.contentQuery = "needle";
        FileFinder.Outcome co = FileFinder.search(contentOnly);
        assertEquals(Arrays.asList("other.txt", "report-good.txt"), rels(co));

        // 只有名称条件：不读内容
        FileFinder.Query nameOnly = query(root);
        nameOnly.nameQuery = "report";
        assertEquals(Arrays.asList("report-bad.txt", "report-good.txt", "report-good2.txt"), rels(FileFinder.search(nameOnly)));
    }

    // ===================== 14. 二进制 / 0 字节文件 =====================

    @Test
    public void contentSearchSkipsBinaryFilesAndHandlesEmptyFiles() throws Exception {
        File root = dir("root");
        byte[] binary = new byte[] {'n', 'e', 'e', 'd', 'l', 'e', 0, 1, 2, 3, 4, 5};
        fileBytes("root/binary.dat", binary);
        fileBytes("root/nulls.bin", new byte[] {0, 0, 0, 'n', 'e', 'e', 'd', 'l', 'e', 0});
        fileBytes("root/empty.txt", new byte[0]);
        file("root/text.txt", "needle\n");

        FileFinder.Query content = query(root);
        content.contentQuery = "needle";
        FileFinder.Outcome o = FileFinder.search(content);
        assertEquals(Collections.singletonList("text.txt"), rels(o));
        assertEquals(4, o.scannedFiles);
        assertEquals(2, o.skippedBinaryFiles);
        assertEquals(0, o.skippedLargeFiles);
        assertEquals(0, o.unreadableDirs);
        assertFalse(o.truncated);

        // 不搜内容时，二进制与空文件仍可按名称/大小命中，不算 skipped
        FileFinder.Query nameOnly = query(root);
        nameOnly.nameQuery = "*";
        FileFinder.Outcome n = FileFinder.search(nameOnly);
        assertEquals(4, n.matches.size());
        assertEquals(0, n.skippedBinaryFiles);
        assertEquals(0, n.skippedLargeFiles);
        assertEquals(0L, n.contentBytesRead);

        // 只按大小找 0 字节文件
        FileFinder.Query empty = query(root);
        empty.maxSize = 1;
        assertEquals(Collections.singletonList("empty.txt"), rels(FileFinder.search(empty)));
    }

    // ===================== 15. 内容搜索：> 1MB 跳过，恰好 1MB 可搜 =====================

    @Test(timeout = 30000)
    public void contentSearchSkipsFilesLargerThanOneMegabyteButSearchesExactlyOneMegabyte() throws Exception {
        File root = dir("root");
        final int oneMb = 1024 * 1024;
        paddedFile("root/big.txt", "needle\n", oneMb + 1, 'b');
        paddedFile("root/edge.txt", "needle\n", oneMb, 'e');
        paddedFile("root/small.txt", "needle\n", 16, 's');
        assertEquals(oneMb + 1L, new File(root, "big.txt").length());
        assertEquals(oneMb, new File(root, "edge.txt").length());

        FileFinder.Query q = query(root);
        q.contentQuery = "needle";
        FileFinder.Outcome o = FileFinder.search(q);
        assertEquals(Arrays.asList("edge.txt", "small.txt"), rels(o));
        assertEquals(3, o.scannedFiles);
        assertEquals(1, o.skippedLargeFiles);
        assertEquals(0, o.skippedBinaryFiles);
        assertEquals("两个文件被完整读取（1MB + 16 字节，前 7 字节是 needle\\n）",
                oneMb + 16L, o.contentBytesRead);
        assertFalse(o.contentBytesLimitReached);

        // 名称条件也通过、但文件过大：计入 skippedLargeFiles，且不命中
        FileFinder.Query bigNamed = query(root);
        bigNamed.nameQuery = "big";
        bigNamed.contentQuery = "needle";
        FileFinder.Outcome ob = FileFinder.search(bigNamed);
        assertTrue(ob.matches.isEmpty());
        assertEquals(1, ob.skippedLargeFiles);
        assertEquals(3, ob.scannedFiles); // 三个文件都检查过；只有 big.txt 同时满足名称/大小/时间条件

        // 只有名称条件时大文件正常命中，不计 skippedLargeFiles
        FileFinder.Query nameOnly = query(root);
        nameOnly.nameQuery = "big";
        FileFinder.Outcome on = FileFinder.search(nameOnly);
        assertEquals(Collections.singletonList("big.txt"), rels(on));
        assertEquals(0, on.skippedLargeFiles);
        assertEquals(oneMb + 1L, on.matches.get(0).size);
    }

    // ===================== 16. 内容总读取字节上限 =====================

    @Test
    public void contentBytesLimitStopsReadingAndIsReported() throws Exception {
        File root = dir("root");
        for (String name : new String[] {"a.txt", "b.txt", "c.txt", "d.txt"}) {
            paddedFile("root/" + name, "needle\n", 1000, 'p');
        }

        // 1000 + 1000 = 2000；读 c 会超出 2500 → 停止，c/d 不读
        FileFinder.Query q = query(root);
        q.contentQuery = "needle";
        q.contentBytesLimit = 2500L;
        FileFinder.Outcome o = FileFinder.search(q);
        assertEquals(Arrays.asList("a.txt", "b.txt"), rels(o));
        assertTrue(o.contentBytesLimitReached);
        assertFalse(o.timedOut);
        assertFalse(o.truncated);
        assertFalse(o.scanLimitReached);
        assertEquals(3, o.scannedFiles); // c.txt 被检查（计入 scannedFiles）后因读取会超限而停止
        assertEquals(2000L, o.contentBytesRead);

        // 恰好用满 2000：读完 b 后到上限，遇到 c 时停止
        FileFinder.Query exact = query(root);
        exact.contentQuery = "needle";
        exact.contentBytesLimit = 2000L;
        FileFinder.Outcome oe = FileFinder.search(exact);
        assertEquals(Arrays.asList("a.txt", "b.txt"), rels(oe));
        assertTrue(oe.contentBytesLimitReached);
        assertEquals(2000L, oe.contentBytesRead);
        assertEquals(3, oe.scannedFiles);

        // 单文件就超过上限：一个字节都不读
        FileFinder.Query tiny = query(root);
        tiny.contentQuery = "needle";
        tiny.contentBytesLimit = 500L;
        FileFinder.Outcome ot = FileFinder.search(tiny);
        assertTrue(ot.matches.isEmpty());
        assertTrue(ot.contentBytesLimitReached);
        assertEquals(0L, ot.contentBytesRead);
        assertEquals(1, ot.scannedFiles);

        // 上限足够大：全部读完
        FileFinder.Query enough = query(root);
        enough.contentQuery = "needle";
        enough.contentBytesLimit = 5000L;
        FileFinder.Outcome oa = FileFinder.search(enough);
        assertEquals(4, oa.matches.size());
        assertFalse(oa.contentBytesLimitReached);
        assertEquals(4000L, oa.contentBytesRead);
        assertEquals(4, oa.scannedFiles);

        // 名称条件先过滤：只读通过名称/大小/时间过滤的文件，读取字节数只算实际读到的
        FileFinder.Query named = query(root);
        named.nameQuery = "d";
        named.contentQuery = "needle";
        named.contentBytesLimit = 1500L;
        FileFinder.Outcome on = FileFinder.search(named);
        assertEquals(Collections.singletonList("d.txt"), rels(on));
        assertFalse(on.contentBytesLimitReached);
        assertEquals(1000L, on.contentBytesRead);
        assertEquals(4, on.scannedFiles);
    }

    // ===================== 17. maxResults：默认 50、硬上限 500 =====================

    @Test(timeout = 30000)
    public void maxResultsDefaultsTo50AndIsHardCappedAt500() throws Exception {
        dir("many");
        for (int i = 1; i <= 60; i++) {
            file(String.format(Locale.ROOT, "many/n%03d.txt", i), "x");
        }
        File many = new File(tmp.getRoot(), "many");

        FileFinder.Query def = query(many);
        def.nameQuery = "n";
        def.maxResults = 0; // <=0 用默认 50
        FileFinder.Outcome d = FileFinder.search(def);
        assertEquals(50, d.matches.size());
        assertTrue(d.truncated);
        assertEquals("n050.txt", d.matches.get(49).relativePath);
        assertEquals(50, d.scannedFiles);
        assertFalse(d.scanLimitReached);
        assertFalse(d.timedOut);

        FileFinder.Query negative = query(many);
        negative.nameQuery = "n";
        negative.maxResults = -7;
        assertEquals(50, FileFinder.search(negative).matches.size());

        FileFinder.Query all = query(many);
        all.nameQuery = "n";
        all.maxResults = 100;
        FileFinder.Outcome a = FileFinder.search(all);
        assertEquals(60, a.matches.size());
        assertFalse(a.truncated);
        assertEquals(60, a.scannedFiles);

        // 硬上限 500：maxResults 再大也只返回 500 条并标记 truncated
        dir("cap");
        for (int i = 1; i <= 505; i++) {
            file(String.format(Locale.ROOT, "cap/c%03d.txt", i), "x");
        }
        File cap = new File(tmp.getRoot(), "cap");

        FileFinder.Query huge = query(cap);
        huge.nameQuery = "c";
        huge.maxResults = 9999;
        FileFinder.Outcome h = FileFinder.search(huge);
        assertEquals(500, h.matches.size());
        assertTrue(h.truncated);
        assertEquals("c500.txt", h.matches.get(499).relativePath);
        assertEquals(500, h.scannedFiles);
        assertFalse(h.scanLimitReached);

        FileFinder.Query twoHundred = query(cap);
        twoHundred.nameQuery = "c";
        twoHundred.maxResults = 200;
        FileFinder.Outcome t = FileFinder.search(twoHundred);
        assertEquals(200, t.matches.size());
        assertTrue(t.truncated);
        assertEquals("c200.txt", t.matches.get(199).relativePath);
        assertEquals(200, t.scannedFiles);
    }

    // ===================== 18. maxDepth：root=0，直接子项=1；边界层目录可命中但不展开 =====================

    @Test
    public void maxDepthLimitsLevelsAndDirectoriesAtBoundaryStillMatch() throws Exception {
        File root = dir("root");
        file("root/r.txt", "r");
        file("root/a/leaf.txt", "a");
        file("root/a/b/inner.txt", "b");
        file("root/a/b/c/deep.txt", "c");

        FileFinder.Query d1 = query(root);
        d1.nameQuery = "*.txt";
        d1.maxDepth = 1;
        FileFinder.Outcome o1 = FileFinder.search(d1);
        assertEquals(Collections.singletonList("r.txt"), rels(o1));
        assertEquals(1, o1.scannedFiles);
        assertEquals(1, o1.scannedDirs);

        FileFinder.Query d2 = query(root);
        d2.nameQuery = "*.txt";
        d2.maxDepth = 2;
        FileFinder.Outcome o2 = FileFinder.search(d2);
        assertEquals(Arrays.asList("r.txt", "a/leaf.txt"), rels(o2));
        assertEquals(2, o2.scannedFiles);
        assertEquals(2, o2.scannedDirs);

        FileFinder.Query d3 = query(root);
        d3.nameQuery = "*.txt";
        d3.maxDepth = 3;
        FileFinder.Outcome o3 = FileFinder.search(d3);
        assertEquals(Arrays.asList("r.txt", "a/leaf.txt", "a/b/inner.txt"), rels(o3));
        assertEquals(3, o3.scannedFiles);
        assertEquals(3, o3.scannedDirs);

        FileFinder.Query dDefault = query(root);
        dDefault.nameQuery = "*.txt";
        assertEquals(Arrays.asList("r.txt", "a/leaf.txt", "a/b/inner.txt", "a/b/c/deep.txt"),
                rels(FileFinder.search(dDefault)));

        // 深度正好等于 maxDepth 的目录：本身可命中，但不会列出其子项
        FileFinder.Query dirAtBoundary = query(root);
        dirAtBoundary.nameQuery = "b";
        dirAtBoundary.includeDirs = true;
        dirAtBoundary.maxDepth = 2;
        FileFinder.Outcome ob = FileFinder.search(dirAtBoundary);
        assertEquals(Collections.singletonList("a/b"), rels(ob));
        assertTrue(ob.matches.get(0).directory);
        assertEquals(2, ob.scannedDirs); // root 与 a；a/b 不展开
        assertEquals(2, ob.scannedFiles); // 检查了 r.txt 与 a/leaf.txt；a/b 不再展开

        FileFinder.Query dirDepth3 = query(root);
        dirDepth3.nameQuery = "b";
        dirDepth3.includeDirs = true;
        dirDepth3.maxDepth = 3;
        FileFinder.Outcome ob3 = FileFinder.search(dirDepth3);
        assertEquals(Collections.singletonList("a/b"), rels(ob3));
        assertEquals(3, ob3.scannedDirs); // root, a, a/b；a/b/c 不展开
        assertEquals(3, ob3.scannedFiles); // r.txt, a/leaf.txt, a/b/inner.txt
    }

    // ===================== 19. maxScannedFiles：达到上限停止并标记 =====================

    @Test
    public void maxScannedFilesStopsAndFlagsScanLimitReached() throws Exception {
        File root = dir("root");
        for (int i = 1; i <= 5; i++) {
            file(String.format(Locale.ROOT, "root/f%02d.txt", i), "x");
        }

        FileFinder.Query q2 = query(root);
        q2.nameQuery = "f";
        q2.maxScannedFiles = 2;
        FileFinder.Outcome o2 = FileFinder.search(q2);
        assertEquals(Arrays.asList("f01.txt", "f02.txt"), rels(o2));
        assertEquals(2, o2.scannedFiles);
        assertTrue(o2.scanLimitReached);
        assertFalse(o2.truncated);
        assertFalse(o2.timedOut);

        // 文件总数恰好等于上限：没有文件被遗漏，不应标记截断
        FileFinder.Query q5 = query(root);
        q5.nameQuery = "f";
        q5.maxScannedFiles = 5;
        FileFinder.Outcome o5 = FileFinder.search(q5);
        assertEquals(5, o5.matches.size());
        assertEquals(5, o5.scannedFiles);
        assertFalse("文件总数恰好等于上限时没有遗漏，不应标记 scanLimitReached", o5.scanLimitReached);

        FileFinder.Query q4 = query(root);
        q4.nameQuery = "f";
        q4.maxScannedFiles = 4;
        FileFinder.Outcome o4 = FileFinder.search(q4);
        assertEquals(4, o4.matches.size());
        assertEquals(4, o4.scannedFiles);
        assertTrue(o4.scanLimitReached);

        // 名称都不匹配时也会因文件数达到上限而停止
        FileFinder.Query none = query(root);
        none.nameQuery = "zzz";
        none.maxScannedFiles = 3;
        FileFinder.Outcome on = FileFinder.search(none);
        assertTrue(on.matches.isEmpty());
        assertEquals(3, on.scannedFiles);
        assertTrue(on.scanLimitReached);

        // <=0 回退默认 30000
        FileFinder.Query q0 = query(root);
        q0.nameQuery = "f";
        q0.maxScannedFiles = 0;
        FileFinder.Outcome o0 = FileFinder.search(q0);
        assertEquals(5, o0.matches.size());
        assertFalse(o0.scanLimitReached);
    }

    // ===================== 20. timeLimitMs：超时停止并标记 =====================

    @Test(timeout = 40000)
    public void timeLimitStopsSearchAndSetsTimedOut() throws Exception {
        File root = dir("root");
        byte[] head = "line one".getBytes(StandardCharsets.UTF_8);
        byte[] padding = new byte[64 * 1024];
        Arrays.fill(padding, (byte) 'p');
        for (int i = 0; i < 120; i++) {
            byte[] data = new byte[head.length + padding.length];
            System.arraycopy(head, 0, data, 0, head.length);
            System.arraycopy(padding, 0, data, head.length, padding.length);
            fileBytes(String.format(Locale.ROOT, "root/file%03d.txt", i), data);
        }

        FileFinder.Query q = query(root);
        q.contentQuery = "a-needle-that-never-appears";
        q.timeLimitMs = 1L;
        FileFinder.Outcome o = FileFinder.search(q);
        assertTrue("1ms 上限下应超时：scannedFiles=" + o.scannedFiles + ", scannedDirs=" + o.scannedDirs,
                o.timedOut);
        assertTrue(o.matches.isEmpty());
        assertTrue("应在读完 120 个文件之前超时，实际 " + o.scannedFiles, o.scannedFiles < 120);
        assertFalse(o.truncated);
        assertFalse(o.scanLimitReached);
        assertFalse(o.contentBytesLimitReached);
        assertTrue(o.elapsedMs >= 0L);
        assertTrue(o.contentBytesRead < 120L * 64L * 1024L);

        // 同样的树用正常时间上限不会超时（只验证不误报；数据量不大）
        FileFinder.Query normal = query(root);
        normal.contentQuery = "a-needle-that-never-appears";
        normal.timeLimitMs = 60000L;
        FileFinder.Outcome on = FileFinder.search(normal);
        assertFalse("正常时间上限下不应超时", on.timedOut);
        assertEquals(120, on.scannedFiles);
        assertEquals(120L * (64L * 1024L + 8L), on.contentBytesRead);
    }

    // ===================== 21. includeHidden =====================

    @Test
    public void hiddenEntriesAreSkippedOnlyWhenIncludeHiddenIsFalse() throws Exception {
        File root = dir("root");
        file("root/.secret.txt", "s1");
        file("root/visible.txt", "v1");
        file("root/.hiddendir/inside.txt", "h1");
        file("root/normaldir/.hidden2.txt", "h2");
        file("root/normaldir/shown.txt", "v2");

        FileFinder.Query all = query(root);
        all.nameQuery = "*.txt";
        FileFinder.Outcome oa = FileFinder.search(all);
        assertEquals(Arrays.asList(".secret.txt", "visible.txt", ".hiddendir/inside.txt",
                "normaldir/.hidden2.txt", "normaldir/shown.txt"), rels(oa));
        assertEquals(5, oa.scannedFiles);
        assertEquals(3, oa.scannedDirs); // root, .hiddendir, normaldir

        FileFinder.Query noHidden = query(root);
        noHidden.nameQuery = "*.txt";
        noHidden.includeHidden = false;
        FileFinder.Outcome on = FileFinder.search(noHidden);
        assertEquals(Arrays.asList("visible.txt", "normaldir/shown.txt"), rels(on));
        assertEquals(2, on.scannedFiles);
        assertEquals(2, on.scannedDirs); // root 与 normaldir；.hiddendir 完全不进入
        assertFalse(on.truncated);

        // 隐藏文件即使名称命中也不返回
        FileFinder.Query secret = query(root);
        secret.nameQuery = "secret";
        secret.includeHidden = false;
        assertTrue(FileFinder.search(secret).matches.isEmpty());

        // 调用方显式把隐藏目录当作 root：仍然搜索它的内容（只过滤它下面的隐藏子项）
        file("root/.explicitroot/inside.txt", "inside");
        file("root/.explicitroot/.nested-secret.txt", "nested");
        FileFinder.Query explicitRoot = query(new File(root, ".explicitroot"));
        explicitRoot.nameQuery = "*.txt";
        explicitRoot.includeHidden = false;
        FileFinder.Outcome oe = FileFinder.search(explicitRoot);
        assertEquals(Collections.singletonList("inside.txt"), rels(oe));
        assertEquals(1, oe.scannedFiles);
        assertEquals(1, oe.scannedDirs);
    }

    // ===================== 22. includeDirs =====================

    @Test
    public void includeDirsControlsWhetherMatchingDirectoriesAreReturned() throws Exception {
        File root = dir("root");
        dir("root/alpha-dir/alpha-sub");
        dir("root/beta");
        file("root/alpha-file.txt", "alpha file\n");
        file("root/alpha-dir/alpha-note.txt", "alpha note\n");

        // 默认只返回文件
        FileFinder.Query filesOnly = query(root);
        filesOnly.nameQuery = "alpha";
        FileFinder.Outcome fo = FileFinder.search(filesOnly);
        assertEquals(Arrays.asList("alpha-file.txt", "alpha-dir/alpha-note.txt"), rels(fo));
        assertEquals(2, fo.scannedFiles); // alpha-file.txt 与 alpha-dir/alpha-note.txt
        assertEquals(4, fo.scannedDirs); // root, alpha-dir, beta, alpha-dir/alpha-sub
        for (FileFinder.Match m : fo.matches) {
            assertFalse(m.directory);
            assertEquals("", m.snippet);
            assertEquals(0, m.lineNumber);
        }

        // includeDirs=true：满足名称条件的目录也成为结果，同时继续遍历它
        FileFinder.Query withDirs = query(root);
        withDirs.nameQuery = "alpha";
        withDirs.includeDirs = true;
        FileFinder.Outcome wd = FileFinder.search(withDirs);
        assertEquals(Arrays.asList("alpha-dir", "alpha-file.txt", "alpha-dir/alpha-note.txt", "alpha-dir/alpha-sub"),
                rels(wd));
        assertTrue(wd.matches.get(0).directory);
        assertTrue(wd.matches.get(3).directory);
        assertFalse(wd.matches.get(1).directory);
        assertEquals("", wd.matches.get(0).snippet);
        assertEquals(0, wd.matches.get(0).lineNumber);

        // 带内容条件时目录永不匹配（即使 includeDirs=true）
        FileFinder.Query content = query(root);
        content.contentQuery = "alpha";
        content.includeDirs = true;
        FileFinder.Outcome co = FileFinder.search(content);
        assertEquals(Arrays.asList("alpha-file.txt", "alpha-dir/alpha-note.txt"), rels(co));
        for (FileFinder.Match m : co.matches) {
            assertFalse(m.directory);
            assertEquals(1, m.lineNumber);
            assertTrue(m.snippet.contains("alpha"));
        }
        assertEquals(0, co.skippedBinaryFiles);

        // root 自身即使在 includeDirs=true 时也不是结果
        File namedRoot = dir("alpha-root");
        file("alpha-root/probe.txt", "x");
        FileFinder.Query self = query(namedRoot);
        self.nameQuery = "alpha-root";
        self.includeDirs = true;
        assertTrue(FileFinder.search(self).matches.isEmpty());
    }

    // ===================== 23. 稳定排序与重复 / 嵌套 root 去重 =====================

    @Test
    public void orderingIsStableAcrossLevelsAndOverlappingRootsAreDeduped() throws Exception {
        File root = dir("root");
        // 文件名在忽略大小写后互不相同（Windows 上仅大小写不同的同名文件会互相覆盖，不能用来做测试）
        file("root/b.md", "b");
        file("root/A.md", "A");
        file("root/a.txt", "a");
        file("root/B.txt", "B");
        file("root/adir/y.txt", "y");
        file("root/cDir/z.txt", "z");

        FileFinder.Query q = query(root);
        q.nameQuery = "*";
        FileFinder.Outcome o = FileFinder.search(q);
        // BFS：root 直接子项（按名称忽略大小写排序：A.md, a.txt, adir, b.md, B.txt, cDir）先于下一层
        assertEquals(Arrays.asList("A.md", "a.txt", "b.md", "B.txt", "adir/y.txt", "cDir/z.txt"), rels(o));
        assertEquals(6, o.scannedFiles);
        assertEquals(3, o.scannedDirs);

        // 重复 root、同一目录不同写法：只扫描一次，不重复返回
        FileFinder.Query dup = new FileFinder.Query();
        dup.roots.add(root);
        dup.roots.add(root);
        dup.roots.add(new File(root, "adir/.."));
        dup.nameQuery = "*";
        FileFinder.Outcome od = FileFinder.search(dup);
        assertEquals(rels(o), rels(od));
        assertEquals(6, od.scannedFiles);
        assertEquals(3, od.scannedDirs);

        // 嵌套 root：root 与 adir 同时给出时不重复扫描；每个文件只返回一次
        FileFinder.Query nested = new FileFinder.Query();
        nested.roots.add(root);
        nested.roots.add(new File(root, "adir"));
        nested.nameQuery = "*";
        FileFinder.Outcome on = FileFinder.search(nested);
        assertEquals(6, on.matches.size());
        assertEquals(6, on.scannedFiles);
        assertEquals(3, on.scannedDirs); // root, adir(作为独立 root 列出), cDir
        assertEquals(Arrays.asList("A.md", "a.txt", "b.md", "B.txt"), rels(on).subList(0, 4));
        assertTrue(rels(on).contains("y.txt"));
        assertTrue(rels(on).contains("cDir/z.txt"));
    }

    // ===================== 24. 自动跳过本应用回收站；root 在回收站内时不跳过 =====================

    @Test
    public void ownTrashIsSkippedUnlessRootIsInsideIt() throws Exception {
        File root = dir("root");
        file("root/keep.txt", "needle\n");
        File trash = dir("root/Android/data/com.DR.RF/files/trash");
        file("root/Android/data/com.DR.RF/files/trash/old.txt", "needle\n");
        file("root/Android/data/com.DR.RF/files/trash2/kept.txt", "needle\n");
        file("root/other/trash/normal.txt", "needle\n");

        FileFinder.Query q = query(root);
        q.contentQuery = "needle";
        FileFinder.Outcome o = FileFinder.search(q);
        assertEquals(Arrays.asList("Android/data/com.DR.RF/files/trash2/kept.txt", "keep.txt",
                "other/trash/normal.txt"), sortedRels(o));
        assertEquals(3, o.scannedFiles);
        // 被列出的目录：root, Android, other, Android/data, other/trash, Android/data/com.DR.RF,
        // Android/data/com.DR.RF/files, Android/data/com.DR.RF/files/trash2；回收站本身不进入
        assertEquals(8, o.scannedDirs);

        // root 正好是回收站目录：正常搜索（不跳过整个 root）
        FileFinder.Query inTrash = query(trash);
        inTrash.contentQuery = "needle";
        FileFinder.Outcome ot = FileFinder.search(inTrash);
        assertEquals(Collections.singletonList("old.txt"), rels(ot));
        assertEquals(1, ot.scannedFiles);
        assertEquals(1, ot.scannedDirs);

        // root 是回收站的父目录：回收站子树仍被跳过，兄弟 trash2 正常搜索
        FileFinder.Query parent = query(new File(root, "Android/data/com.DR.RF/files"));
        parent.contentQuery = "needle";
        FileFinder.Outcome op = FileFinder.search(parent);
        assertEquals(Collections.singletonList("trash2/kept.txt"), rels(op));
        assertEquals(1, op.scannedFiles);
        assertEquals(2, op.scannedDirs); // files 与 files/trash2

        // 其他位置的 trash 目录不是本应用回收站，不应跳过
        FileFinder.Query otherTrash = query(new File(root, "other"));
        otherTrash.contentQuery = "needle";
        assertEquals(Collections.singletonList("trash/normal.txt"), rels(FileFinder.search(otherTrash)));
    }

    // ===================== 25. 符号链接 / 目录环：不跟随、不死循环 =====================

    @Test(timeout = 20000)
    public void symlinksAreNotFollowedAndDirectoryCyclesTerminate() throws Exception {
        File root = dir("root");
        File real = dir("root/real");
        file("root/real/a.txt", "a");
        file("root/real/inner/b.txt", "b");
        File linkDir = new File(root, "linkdir");
        File linkFile = new File(root, "filelink.txt");
        File loop = new File(real, "loop");
        boolean linked = true;
        try {
            Files.createSymbolicLink(linkDir.toPath(), real.toPath());
            Files.createSymbolicLink(linkFile.toPath(), new File(real, "a.txt").toPath());
            Files.createSymbolicLink(loop.toPath(), root.toPath());
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            linked = false;
        }
        try {
            Assume.assumeTrue("当前环境无法创建符号链接，跳过符号链接跟随测试", linked);

            FileFinder.Query q = query(root);
            q.nameQuery = "*.txt";
            FileFinder.Outcome o = FileFinder.search(q);
            // 只返回真实位置上的文件：不通过 linkdir 重复进入，不返回 filelink.txt，也不因 loop 死循环
            assertEquals(Arrays.asList("real/a.txt", "real/inner/b.txt"), rels(o));
            assertEquals(2, o.scannedFiles);
            assertEquals(3, o.scannedDirs); // root, real, real/inner
            assertFalse(o.timedOut);
            assertFalse(o.truncated);
            assertEquals(0, o.unreadableDirs);
        } finally {
            // 先删链接本身（Files.deleteIfExists 只删链接，不跟进去删目标），避免成环链接干扰 TemporaryFolder 清理
            try {
                Files.deleteIfExists(linkFile.toPath());
            } catch (IOException | RuntimeException ignored) {
                // 清理尽力而为
            }
            try {
                Files.deleteIfExists(linkDir.toPath());
            } catch (IOException | RuntimeException ignored) {
                // 清理尽力而为
            }
            try {
                Files.deleteIfExists(loop.toPath());
            } catch (IOException | RuntimeException ignored) {
                // 清理尽力而为
            }
        }
    }

    // ===================== 25b. Windows 目录 junction（无需管理员权限的目录链接）：不跟随、成环不死循环 =====================

    @Test(timeout = 30000)
    public void directoryJunctionIsNotFollowedOnWindows() throws Exception {
        Assume.assumeTrue("仅在 Windows 上测试目录 junction", File.separatorChar == '\\');
        File root = dir("root");
        File real = dir("root/real");
        file("root/real/a.txt", "a");
        file("root/real/inner/b.txt", "b");
        File junction = new File(root, "junc");
        File loop = new File(real, "loop");
        try {
            int code = runCmd("mklink", "/J", junction.getAbsolutePath(), real.getAbsolutePath());
            Assume.assumeTrue("当前环境无法创建目录 junction，跳过", code == 0 && junction.isDirectory());
            int loopCode = runCmd("mklink", "/J", loop.getAbsolutePath(), root.getAbsolutePath());
            Assume.assumeTrue("当前环境无法创建成环的目录 junction，跳过", loopCode == 0 && loop.isDirectory());

            FileFinder.Query q = query(root);
            q.nameQuery = "*.txt";
            FileFinder.Outcome o = FileFinder.search(q);
            // junction 的 canonical 路径指向真实目录：不进入、不重复、不成环
            assertEquals(Arrays.asList("real/a.txt", "real/inner/b.txt"), rels(o));
            assertEquals(2, o.scannedFiles);
            assertEquals(3, o.scannedDirs); // root, real, real/inner；两个 junction 都不进入
            assertFalse(o.timedOut);
            assertFalse(o.truncated);
            assertEquals(0, o.unreadableDirs);
        } finally {
            removeJunction(junction);
            removeJunction(loop);
        }
    }

    /** 运行 cmd 内建命令（mklink / rmdir 等），丢弃输出并返回退出码。 */
    private static int runCmd(String... args) throws Exception {
        List<String> command = new ArrayList<String>();
        command.add("cmd");
        command.add("/c");
        command.addAll(Arrays.asList(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        byte[] buf = new byte[1024];
        while (p.getInputStream().read(buf) != -1) {
            // 丢弃输出，避免管道写满阻塞
        }
        return p.waitFor();
    }

    /** 用 rmdir 只删除 junction 本身（不会删目标目录）；其他平台为空操作。 */
    private static void removeJunction(File junction) {
        if (junction == null) {
            return;
        }
        try {
            if (File.separatorChar == '\\' && junction.exists()) {
                runCmd("rmdir", junction.getAbsolutePath());
            }
        } catch (Exception ignored) {
            // 清理尽力而为
        }
    }

    // ===================== 26. 中文、空格文件名与 glob 组合 =====================

    @Test
    public void chineseNamesWithSpacesWorkWithContainsAndGlob() throws Exception {
        File root = dir("root");
        file("root/2026 年度报告.txt", "1");
        file("root/2026 年度计划.txt", "2");
        file("root/报告-最终版.txt", "3");

        FileFinder.Query contains = query(root);
        contains.nameQuery = "年度报告";
        assertEquals(Collections.singletonList("2026 年度报告.txt"), rels(FileFinder.search(contains)));

        FileFinder.Query glob = query(root);
        glob.nameQuery = "*报告*.txt";
        assertEquals(Arrays.asList("2026 年度报告.txt", "报告-最终版.txt"), rels(FileFinder.search(glob)));
    }

    // ===================== 27. 非法 / 超大限制值回退默认或按硬上限处理 =====================

    @Test
    public void nonPositiveLimitsFallBackToDefaultsAndOversizedLimitsDoNotThrow() throws Exception {
        File root = dir("root");
        file("root/one.txt", "one\n");
        file("root/two.txt", "two\n");
        file("root/sub/three.txt", "three\n");

        FileFinder.Query q = query(root);
        q.nameQuery = "*.txt";
        q.maxResults = -5;
        q.maxDepth = -3;
        q.maxScannedFiles = -1;
        q.timeLimitMs = -100L;
        q.contentBytesLimit = -1L;
        FileFinder.Outcome o = FileFinder.search(q);
        assertEquals(3, o.matches.size());
        assertFalse(o.truncated);
        assertFalse(o.timedOut);
        assertFalse(o.scanLimitReached);
        assertFalse(o.contentBytesLimitReached);

        // 超过硬上限的值不抛异常，按上限/默认语义处理
        FileFinder.Query huge = query(root);
        huge.nameQuery = "*.txt";
        huge.maxResults = 1000000;
        huge.maxDepth = 1000;
        huge.maxScannedFiles = 1000000;
        huge.timeLimitMs = 1000000L;
        huge.contentBytesLimit = Long.MAX_VALUE;
        FileFinder.Outcome oh = FileFinder.search(huge);
        assertEquals(3, oh.matches.size());
        assertFalse(oh.truncated);
        assertFalse(oh.timedOut);
        assertFalse(oh.scanLimitReached);
        assertFalse(oh.contentBytesLimitReached);
    }
}
