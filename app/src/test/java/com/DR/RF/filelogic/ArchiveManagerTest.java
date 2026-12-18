package com.DR.RF.filelogic;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * ArchiveManager 的纯 JVM 单元测试（不依赖 Android 环境与项目外部文件）。
 *
 * <p>覆盖：zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / 单文件 gz 往返；中文名、嵌套目录、空目录；
 * Zip Slip 防护；覆盖 / 跳过；命名辅助；取消压缩 / 解压后的清理；不支持格式 / 目标冲突 / 损坏包失败；
 * tar 符号链接与硬链接跳过；GBK 文件名回退；进度回调约定等。
 */
public class ArchiveManagerTest {

    private File tempRoot;

    @Before
    public void setUp() throws IOException {
        tempRoot = Files.createTempDirectory("whaleshell-archive-test-").toFile();
    }

    @After
    public void tearDown() {
        deleteRecursively(tempRoot);
    }

    // ===================== 1. ZIP 往返 =====================

    @Test
    public void zipRoundTrip_chineseNestedEmptyDir_contentBytesAndProgress() throws IOException {
        File src = new File(tempRoot, "资料");
        long total = createSampleTree(src);

        File dest = ArchiveManager.suggestArchiveFile(src, ArchiveManager.FORMAT_ZIP);
        assertEquals(new File(tempRoot, "资料.zip").getAbsolutePath(), dest.getAbsolutePath());

        final List<String> compressNames = new ArrayList<String>();
        final long[] compressLast = {-1L, -1L, -1L}; // filesDone, doneBytes, totalBytes
        ArchiveManager.Result cr = ArchiveManager.compress(src, dest, ArchiveManager.FORMAT_ZIP,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        assertNotNull(currentName);
                        compressNames.add(currentName);
                        compressLast[0] = filesDone;
                        compressLast[1] = doneBytes;
                        compressLast[2] = totalBytes;
                    }
                }, null);
        assertTrue(cr.message, cr.success);
        assertFalse(cr.cancelled);
        assertEquals(5, cr.files);
        assertEquals(3, cr.dirs); // 中文目录、中文目录/子目录、空文件夹
        assertEquals(0, cr.skipped);
        assertEquals(0, cr.failed);
        assertEquals(total, cr.bytes);
        assertEquals(dest.getAbsolutePath(), cr.outputPath);
        assertNotNull(cr.errors);
        assertTrue(cr.errors.isEmpty());
        assertTrue(cr.message, cr.message.startsWith("已压缩 5 个文件"));
        assertTrue(cr.message, cr.message.contains("3 个文件夹"));
        assertTrue(cr.message, cr.message.contains("（"));
        assertTrue(dest.isFile());
        assertTrue(dest.length() > 0);
        assertNoTempPartFiles(tempRoot);
        assertFalse(compressNames.isEmpty());
        assertEquals(5, compressLast[0]);
        assertEquals(total, compressLast[1]);
        assertEquals(total, compressLast[2]);
        assertTrue(ArchiveManager.isSupportedArchive(dest.getName()));
        assertEquals("ZIP", ArchiveManager.archiveFormatLabel(dest.getName()));

        // 解压往返
        File out = new File(tempRoot, "解压结果-资料");
        final List<String> extractNames = new ArrayList<String>();
        final long[] extractLast = {-1L, -1L};
        final boolean[] extractSawUnknownTotal = {true};
        ArchiveManager.Result er = ArchiveManager.extract(dest, out, false,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        assertNotNull(currentName);
                        extractNames.add(currentName);
                        extractLast[0] = filesDone;
                        extractLast[1] = doneBytes;
                        if (totalBytes != -1L) {
                            extractSawUnknownTotal[0] = false;
                        }
                    }
                }, null);
        assertTrue(er.message, er.success);
        assertFalse(er.cancelled);
        assertEquals(5, er.files);
        assertEquals(3, er.dirs);
        assertEquals(0, er.skipped);
        assertEquals(0, er.failed);
        assertEquals(total, er.bytes);
        assertEquals(out.getAbsolutePath(), er.outputPath);
        assertNotNull(er.errors);
        assertTrue(er.errors.isEmpty());
        assertTrue(er.message, er.message.startsWith("已解压 5 个文件到 " + out.getName()));
        assertTrue("解压时 totalBytes 应始终为 -1", extractSawUnknownTotal[0]);
        assertFalse(extractNames.isEmpty());
        assertEquals(5, extractLast[0]);
        assertEquals(total, extractLast[1]);

        // 逐文件、逐目录比对
        assertTreeEquals(src, out);
        File emptyDir = new File(out, "空文件夹");
        assertTrue(emptyDir.isDirectory());
        assertEquals(0, emptyDir.listFiles().length);
        assertTrue(readText(new File(out, "中文目录/说明.txt")).contains("WhaleShell"));
        assertTrue(new File(out, "中文名 带空格.txt").isFile());
        assertEquals(total, totalBytesOf(out));
    }

    // ===================== 2. TAR.GZ 往返 =====================

    @Test
    public void tarGzRoundTrip_chineseNestedEmptyDir_contentBytesAndProgress() throws IOException {
        File src = new File(tempRoot, "资料");
        long total = createSampleTree(src);

        File dest = ArchiveManager.suggestArchiveFile(src, ArchiveManager.FORMAT_TAR_GZ);
        assertEquals(new File(tempRoot, "资料.tar.gz").getAbsolutePath(), dest.getAbsolutePath());

        final List<String> compressNames = new ArrayList<String>();
        final long[] compressLast = {-1L, -1L, -1L};
        ArchiveManager.Result cr = ArchiveManager.compress(src, dest, ArchiveManager.FORMAT_TAR_GZ,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        assertNotNull(currentName);
                        compressNames.add(currentName);
                        compressLast[0] = filesDone;
                        compressLast[1] = doneBytes;
                        compressLast[2] = totalBytes;
                    }
                }, null);
        assertTrue(cr.message, cr.success);
        assertFalse(cr.cancelled);
        assertEquals(5, cr.files);
        assertEquals(3, cr.dirs);
        assertEquals(0, cr.skipped);
        assertEquals(0, cr.failed);
        assertEquals(total, cr.bytes);
        assertEquals(dest.getAbsolutePath(), cr.outputPath);
        assertNotNull(cr.errors);
        assertTrue(cr.errors.isEmpty());
        assertTrue(cr.message, cr.message.startsWith("已压缩 5 个文件"));
        assertTrue(dest.isFile());
        assertTrue(dest.length() > 0);
        assertNoTempPartFiles(tempRoot);
        assertFalse(compressNames.isEmpty());
        assertEquals(5, compressLast[0]);
        assertEquals(total, compressLast[1]);
        assertEquals(total, compressLast[2]);
        // 确认是 gzip 魔数
        byte[] head = readBytes(dest);
        assertEquals((byte) 0x1f, head[0]);
        assertEquals((byte) 0x8b, head[1]);
        assertEquals("TAR.GZ", ArchiveManager.archiveFormatLabel(dest.getName()));

        File out = new File(tempRoot, "解压结果-targz");
        final boolean[] extractSawUnknownTotal = {true};
        ArchiveManager.Result er = ArchiveManager.extract(dest, out, false,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        assertNotNull(currentName);
                        if (totalBytes != -1L) {
                            extractSawUnknownTotal[0] = false;
                        }
                    }
                }, null);
        assertTrue(er.message, er.success);
        assertFalse(er.cancelled);
        assertEquals(5, er.files);
        assertEquals(3, er.dirs);
        assertEquals(0, er.skipped);
        assertEquals(0, er.failed);
        assertEquals(total, er.bytes);
        assertNotNull(er.errors);
        assertTrue(er.errors.isEmpty());
        assertEquals(out.getAbsolutePath(), er.outputPath);
        assertTrue("解压时 totalBytes 应始终为 -1", extractSawUnknownTotal[0]);
        assertTreeEquals(src, out);
        assertTrue(new File(out, "空文件夹").isDirectory());
        assertEquals(total, totalBytesOf(out));
    }

    @Test
    public void tarGzRoundTrip_longPathOver100Chars() throws IOException {
        // 路径超过 100 字节：tar 需要 PAX/LongLink 扩展头（LONGFILE_POSIX），验证中文长路径往返
        StringBuilder rel = new StringBuilder();
        for (int i = 1; i <= 4; i++) {
            if (i > 1) {
                rel.append('/');
            }
            rel.append("很长的中文目录名称第").append(i).append("层");
        }
        StringBuilder fileName = new StringBuilder("长文件名称-");
        for (int i = 0; i < 40; i++) {
            fileName.append('x');
        }
        fileName.append(".txt");
        String longRel = rel + "/" + fileName;
        assertTrue("测试前提：相对路径应超过 100 字节，实际 " + longRel.getBytes(StandardCharsets.UTF_8).length,
                longRel.getBytes(StandardCharsets.UTF_8).length > 100);

        File src = new File(tempRoot, "long-src");
        byte[] content = "长路径内容：PAX 扩展头应能正确往返。".getBytes(StandardCharsets.UTF_8);
        writeBytes(new File(src, longRel), content);
        long total = totalBytesOf(src);

        File dest = ArchiveManager.suggestArchiveFile(src, ArchiveManager.FORMAT_TAR_GZ);
        ArchiveManager.Result cr = ArchiveManager.compress(src, dest, ArchiveManager.FORMAT_TAR_GZ, null, null);
        assertTrue(cr.message, cr.success);
        assertEquals(1, cr.files);
        assertEquals(4, cr.dirs);
        assertEquals(0, cr.failed);
        assertEquals(total, cr.bytes);

        File out = new File(tempRoot, "long-out");
        ArchiveManager.Result er = ArchiveManager.extract(dest, out, false, null, null);
        assertTrue(er.message, er.success);
        assertEquals(1, er.files);
        assertEquals(4, er.dirs);
        assertEquals(0, er.failed);
        assertEquals(total, er.bytes);
        assertTreeEquals(src, out);
        assertArrayEquals(content, readBytes(new File(out, longRel)));
    }

    // ===================== 3. 单文件 .gz =====================

    @Test
    public void extractSingleGz_restoresName_andHandlesSkipAndOverwrite() throws IOException {
        File gzDir = new File(tempRoot, "gz");
        assertTrue(gzDir.mkdirs());
        byte[] first = "第一版内容：你好，WhaleShell！\n".getBytes(StandardCharsets.UTF_8);
        File gz = new File(gzDir, "笔记.txt.gz");
        writeGzip(gz, first);

        File out = new File(tempRoot, "gz-out");
        ArchiveManager.Result r1 = ArchiveManager.extract(gz, out, false, null, null);
        assertTrue(r1.message, r1.success);
        assertFalse(r1.cancelled);
        assertEquals(1, r1.files);
        assertEquals(0, r1.dirs);
        assertEquals(0, r1.skipped);
        assertEquals(0, r1.failed);
        assertEquals(first.length, r1.bytes);
        assertEquals(out.getAbsolutePath(), r1.outputPath);
        assertNotNull(r1.errors);
        assertTrue(r1.errors.isEmpty());
        assertTrue(r1.message, r1.message.startsWith("已解压 1 个文件到 " + out.getName()));
        File restored = new File(out, "笔记.txt");
        assertTrue(restored.isFile());
        assertArrayEquals(first, readBytes(restored));

        // 已存在且不覆盖：跳过，内容保持旧值，success=true 并说明跳过
        writeText(restored, "旧内容");
        ArchiveManager.Result r2 = ArchiveManager.extract(gz, out, false, null, null);
        assertTrue(r2.message, r2.success);
        assertFalse(r2.cancelled);
        assertEquals(0, r2.files);
        assertEquals(1, r2.skipped);
        assertEquals("跳过已存在不计 failed", 0, r2.failed);
        assertEquals(0, r2.bytes);
        assertTrue(r2.message, r2.message.contains("跳过"));
        assertEquals("旧内容", readText(restored));

        // overwrite=true：覆盖
        byte[] second = "第二版内容".getBytes(StandardCharsets.UTF_8);
        writeGzip(gz, second);
        ArchiveManager.Result r3 = ArchiveManager.extract(gz, out, true, null, null);
        assertTrue(r3.message, r3.success);
        assertEquals(1, r3.files);
        assertEquals(0, r3.skipped);
        assertEquals(0, r3.failed);
        assertEquals(second.length, r3.bytes);
        assertArrayEquals(second, readBytes(restored));
    }

    @Test
    public void extractSingleGz_weirdArchiveName_fallsBackToDefaultOutputName() throws IOException {
        // 名为 ".gz" 的压缩包：strip 后为空 → 输出名回退为 "解压结果"
        File gz = new File(tempRoot, ".gz");
        byte[] data = "无主文件名".getBytes(StandardCharsets.UTF_8);
        writeGzip(gz, data);
        File out = new File(tempRoot, "dotgz-out");
        ArchiveManager.Result r = ArchiveManager.extract(gz, out, false, null, null);
        assertTrue(r.message, r.success);
        assertEquals(1, r.files);
        assertEquals(0, r.failed);
        File restored = new File(out, "解压结果");
        assertTrue("输出文件应回退为 解压结果", restored.isFile());
        assertArrayEquals(data, readBytes(restored));
    }

    // ===================== 4. Zip Slip 防护 =====================

    @Test
    public void extractZipSlip_blocksUnsafeEntries_andKeepsNormalEntries() throws IOException {
        File zip = new File(tempRoot, "slip.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip), StandardCharsets.UTF_8)) {
            putZipEntry(zos, "../evil.txt", "evil");
            putZipEntry(zos, "a/../../evil2.txt", "evil2");
            putZipEntry(zos, "..\\evil3.txt", "evil3");
            putZipEntry(zos, "/abs-evil.txt", "abs-evil");
            putZipEntry(zos, "safe/../still-evil.txt", "still-evil");
            putZipEntry(zos, "ok.txt", "ok");
            putZipEntry(zos, "sub/good.txt", "good");
        }
        File dest = new File(tempRoot, "out");
        final List<String> names = new ArrayList<String>();
        ArchiveManager.Result r = ArchiveManager.extract(zip, dest, false,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        names.add(currentName);
                        assertEquals(-1L, totalBytes);
                    }
                }, null);

        assertTrue(r.message, r.success);
        assertFalse(r.cancelled);
        assertEquals(2, r.files);
        assertEquals(1, r.dirs); // 隐式创建的 sub 目录
        assertEquals(5, r.skipped);
        assertEquals("不安全条目只计 skipped，不计 failed", 0, r.failed);
        assertEquals("errors 应记录全部 5 个不安全条目（上限 10 条内）", 5, r.errors.size());
        assertNotNull(r.errors);
        String allErrors = r.errors.toString();
        assertTrue(allErrors, r.errors.get(0).contains("跳过不安全的条目"));
        assertTrue(allErrors, allErrors.contains("../evil.txt"));
        assertTrue(allErrors, allErrors.contains("a/../../evil2.txt"));
        // 原条目名是 "..\\evil3.txt"：commons-compress 读 zip 时会把反斜杠统一成 '/'，errors 里展示归一化后的名字
        assertTrue(allErrors, allErrors.contains("../evil3.txt"));
        assertTrue(allErrors, allErrors.contains("/abs-evil.txt"));
        assertTrue(allErrors, allErrors.contains("safe/../still-evil.txt"));

        // 正常条目仍然解出
        assertEquals("ok", readText(new File(dest, "ok.txt")));
        assertEquals("good", readText(new File(dest, "sub/good.txt")));
        assertEquals("ok".length() + "good".length(), r.bytes);
        assertEquals(dest.getAbsolutePath(), r.outputPath);
        assertFalse(names.isEmpty());

        // 任何 evil 文件都不能出现在 dest 内或 dest 外（tempRoot 下任何位置）
        assertNoFileNamed(tempRoot, "evil.txt");
        assertNoFileNamed(tempRoot, "evil2.txt");
        assertNoFileNamed(tempRoot, "evil3.txt");
        assertNoFileNamed(tempRoot, "abs-evil.txt");
        assertNoFileNamed(tempRoot, "still-evil.txt");
        assertFalse(new File(dest, "abs-evil.txt").exists());
        assertFalse(new File(dest, "safe").exists());
        assertFalse(new File(tempRoot, "evil2.txt").exists());
        assertFalse(new File(tempRoot.getParentFile(), "evil2.txt").exists());
        // dest 下只应有 ok.txt 与 sub/good.txt
        TreeSet<String> expected = new TreeSet<String>(Arrays.asList("ok.txt", "sub/", "sub/good.txt"));
        assertEquals(expected, listTree(dest));
    }

    @Test
    public void extractZip_manyUnsafeEntries_capsErrorsAtTen() throws IOException {
        File zip = new File(tempRoot, "many.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip), StandardCharsets.UTF_8)) {
            for (int i = 0; i < 15; i++) {
                putZipEntry(zos, "../evil-" + i + ".txt", "e" + i);
            }
            putZipEntry(zos, "good.txt", "good");
        }
        File dest = new File(tempRoot, "many-out");
        ArchiveManager.Result r = ArchiveManager.extract(zip, dest, false, null, null);
        assertTrue(r.message, r.success);
        assertEquals(1, r.files);
        assertEquals(15, r.skipped);
        assertEquals("不安全条目不计 failed", 0, r.failed);
        assertEquals(10, r.errors.size());
        assertEquals("good", readText(new File(dest, "good.txt")));
        assertNoFileNamed(tempRoot, "evil-0.txt");
        assertNoFileNamed(tempRoot, "evil-14.txt");
        for (String e : r.errors) {
            assertTrue(e, e.contains("跳过不安全的条目"));
        }
    }

    @Test
    public void extractTar_blocksSlipEntries_skipsLinksAndRootDotEntry() throws IOException {
        File tar = new File(tempRoot, "mixed.tar");
        try (TarArchiveOutputStream tos = new TarArchiveOutputStream(new FileOutputStream(tar), "UTF-8")) {
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            // "./" 根目录条目：正常 tar 常见，不是越界，不应计入 skipped/errors
            addTarDir(tos, "./");
            // 越界条目
            addTarFile(tos, "../evil.txt", "evil");
            addTarFile(tos, "a/../../evil2.txt", "evil2");
            // 绝对路径条目：TarArchiveEntry 默认会去掉前导 '/'，这里用 preserveAbsolutePath=true 造出真正的恶意条目
            byte[] absData = "abs".getBytes(StandardCharsets.UTF_8);
            TarArchiveEntry absEntry = new TarArchiveEntry("/abs-evil.txt", true);
            absEntry.setMode(0100644);
            absEntry.setSize(absData.length);
            tos.putArchiveEntry(absEntry);
            tos.write(absData);
            tos.closeArchiveEntry();
            // 正常条目
            addTarDir(tos, "dir/");
            addTarFile(tos, "ok.txt", "ok");
            addTarFile(tos, "dir/inner.txt", "inner");
            // 符号链接 / 硬链接：跳过，不创建链接
            TarArchiveEntry sym = new TarArchiveEntry("link.txt", TarConstants.LF_SYMLINK);
            sym.setLinkName("ok.txt");
            sym.setMode(0120777);
            sym.setSize(0);
            tos.putArchiveEntry(sym);
            tos.closeArchiveEntry();
            TarArchiveEntry hard = new TarArchiveEntry("hard.txt", TarConstants.LF_LINK);
            hard.setLinkName("ok.txt");
            hard.setMode(0100644);
            hard.setSize(0);
            tos.putArchiveEntry(hard);
            tos.closeArchiveEntry();
            tos.finish();
        }

        File dest = new File(tempRoot, "tar-out");
        ArchiveManager.Result r = ArchiveManager.extract(tar, dest, false, null, null);
        assertTrue(r.message, r.success);
        assertFalse(r.cancelled);
        assertEquals(2, r.files);
        assertEquals(1, r.dirs);
        assertEquals(5, r.skipped); // 3 个越界 + 符号链接 + 硬链接
        assertEquals("越界/链接条目只计 skipped，不计 failed", 0, r.failed);
        assertEquals(5, r.errors.size());
        String allErrors = r.errors.toString();
        assertTrue(allErrors, allErrors.contains("跳过不安全的条目：../evil.txt"));
        assertTrue(allErrors, allErrors.contains("跳过符号链接：link.txt"));
        assertTrue(allErrors, allErrors.contains("跳过硬链接：hard.txt"));
        assertTrue(allErrors, allErrors.contains("/abs-evil.txt"));

        assertEquals("ok", readText(new File(dest, "ok.txt")));
        assertEquals("inner", readText(new File(dest, "dir/inner.txt")));
        assertFalse("符号链接不应被创建", new File(dest, "link.txt").exists());
        assertFalse("硬链接不应被创建", new File(dest, "hard.txt").exists());
        assertNoFileNamed(tempRoot, "evil.txt");
        assertNoFileNamed(tempRoot, "evil2.txt");
        assertNoFileNamed(tempRoot, "abs-evil.txt");
        assertEquals(new TreeSet<String>(Arrays.asList("dir/", "dir/inner.txt", "ok.txt")), listTree(dest));
    }

    // ===================== 5. 覆盖 / 跳过 =====================

    @Test
    public void extractExistingFiles_skipByDefault_andOverwrite_bothFormats() throws IOException {
        File src = new File(tempRoot, "src-existing");
        writeText(new File(src, "a.txt"), "new-a");
        writeText(new File(src, "b.txt"), "new-b");
        writeText(new File(src, "sub/c.txt"), "new-c");

        String[] formats = {ArchiveManager.FORMAT_ZIP, ArchiveManager.FORMAT_TAR_GZ};
        for (String format : formats) {
            File archive = ArchiveManager.suggestArchiveFile(src, format);
            ArchiveManager.Result cr = ArchiveManager.compress(src, archive, format, null, null);
            assertTrue(format + ": " + cr.message, cr.success);
            assertEquals(3, cr.files);
            assertEquals(1, cr.dirs);

            File out = new File(tempRoot, "out-existing-" + format.replace('.', '_'));
            assertTrue(out.mkdirs());
            assertTrue(new File(out, "sub").mkdirs());
            writeText(new File(out, "a.txt"), "old-a");
            writeText(new File(out, "sub/c.txt"), "old-c");
            // b.txt 不存在

            // 默认：已存在跳过，内容保持旧值；不存在的解出
            ArchiveManager.Result skip = ArchiveManager.extract(archive, out, false, null, null);
            assertTrue(format + ": " + skip.message, skip.success);
            assertFalse(skip.cancelled);
            assertEquals(format, 1, skip.files);
            assertEquals(format, 2, skip.skipped);
            assertEquals("已存在跳过不计 failed", 0, skip.failed);
            assertTrue(format + ": " + skip.message, skip.message.contains("跳过 2 项"));
            assertFalse("没有失败条目时 message 不应出现失败：" + skip.message, skip.message.contains("失败"));
            assertNotNull(skip.errors);
            assertTrue("已存在跳过属于正常行为，不应记入 errors", skip.errors.isEmpty());
            assertEquals("old-a", readText(new File(out, "a.txt")));
            assertEquals("old-c", readText(new File(out, "sub/c.txt")));
            assertEquals("new-b", readText(new File(out, "b.txt")));

            // overwrite=true：全部覆盖
            ArchiveManager.Result over = ArchiveManager.extract(archive, out, true, null, null);
            assertTrue(format + ": " + over.message, over.success);
            assertEquals(format, 3, over.files);
            assertEquals(format, 0, over.skipped);
            assertEquals(format, 0, over.failed);
            assertEquals(format, 0, over.errors.size());
            assertFalse(over.message, over.message.contains("跳过"));
            assertEquals("new-a", readText(new File(out, "a.txt")));
            assertEquals("new-b", readText(new File(out, "b.txt")));
            assertEquals("new-c", readText(new File(out, "sub/c.txt")));
            assertTreeEquals(src, out);
        }
    }

    // ===================== 6. 压缩单文件 / 空目录 =====================

    @Test
    public void compressSingleFile_zipAndTarGz_entryIsFileName() throws IOException {
        File srcDir = new File(tempRoot, "single");
        assertTrue(srcDir.mkdirs());
        File source = new File(srcDir, "单文件 报告.txt");
        String content = "单文件压缩内容\nsecond line";
        writeText(source, content);
        byte[] expected = content.getBytes(StandardCharsets.UTF_8);

        String[] formats = {ArchiveManager.FORMAT_ZIP, ArchiveManager.FORMAT_TAR_GZ};
        for (String format : formats) {
            File dest = ArchiveManager.suggestArchiveFile(source, format);
            assertEquals(new File(srcDir, "单文件 报告.txt." + format).getAbsolutePath(), dest.getAbsolutePath());
            ArchiveManager.Result cr = ArchiveManager.compress(source, dest, format, null, null);
            assertTrue(format + ": " + cr.message, cr.success);
            assertEquals(1, cr.files);
            assertEquals(0, cr.dirs);
            assertEquals(0, cr.failed);
            assertEquals(expected.length, cr.bytes);
            assertTrue(cr.message, cr.message.startsWith("已压缩 1 个文件"));
            assertFalse(cr.message, cr.message.contains("文件夹"));

            File out = new File(tempRoot, "single-out-" + format.replace('.', '_'));
            ArchiveManager.Result er = ArchiveManager.extract(dest, out, false, null, null);
            assertTrue(format + ": " + er.message, er.success);
            assertEquals(1, er.files);
            assertEquals(0, er.dirs);
            assertEquals(0, er.skipped);
            assertEquals(0, er.failed);
            assertEquals(expected.length, er.bytes);
            File restored = new File(out, "单文件 报告.txt");
            assertTrue("单文件压缩后条目应直接在压缩包根（文件名不变）", restored.isFile());
            assertArrayEquals(expected, readBytes(restored));
        }
    }

    @Test
    public void emptyFolder_roundTrip_zipAndTarGz() throws IOException {
        File src = new File(tempRoot, "empty-src");
        assertTrue(src.mkdirs());
        String[] formats = {ArchiveManager.FORMAT_ZIP, ArchiveManager.FORMAT_TAR_GZ};
        for (String format : formats) {
            File dest = ArchiveManager.suggestArchiveFile(src, format);
            ArchiveManager.Result cr = ArchiveManager.compress(src, dest, format, null, null);
            assertTrue(format + ": " + cr.message, cr.success);
            assertFalse(cr.cancelled);
            assertEquals(0, cr.files);
            assertEquals(0, cr.dirs);
            assertEquals(0, cr.skipped);
            assertEquals(0, cr.failed);
            assertEquals(0L, cr.bytes);
            assertNotNull(cr.errors);
            assertTrue(cr.errors.isEmpty());
            assertTrue(cr.message, cr.message.startsWith("已压缩 0 个文件"));
            assertTrue(dest.isFile());
            assertTrue(dest.length() > 0);
            assertNoTempPartFiles(tempRoot);

            File out = new File(tempRoot, "empty-out-" + format.replace('.', '_'));
            ArchiveManager.Result er = ArchiveManager.extract(dest, out, false, null, null);
            assertTrue(format + ": " + er.message, er.success);
            assertEquals(0, er.files);
            assertEquals(0, er.dirs);
            assertEquals(0, er.skipped);
            assertEquals(0, er.failed);
            assertEquals(0L, er.bytes);
            assertNotNull(er.errors);
            assertTrue(er.errors.isEmpty());
            assertTrue(er.message, er.message.startsWith("已解压 0 个文件到 "));
            assertTrue(out.isDirectory());
            assertEquals(0, out.listFiles().length);
        }
    }

    // ===================== 7. 取消压缩 =====================

    @Test
    public void cancelCompress_zip_deletesTempAndDest_keepsUserPartFile() throws IOException {
        File big = new File(tempRoot, "big.bin");
        byte[] eightMb = randomBytes(8 * 1024 * 1024, 7L);
        writeBytes(big, eightMb);
        File dest = new File(tempRoot, "big.zip");
        // 用户自己预存的同名 .part 文件：新实现不得删除/覆盖它（L4）
        File userPart = new File(tempRoot, "big.zip.part");
        writeText(userPart, "user-part-keep");

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final int[] progressCalls = {0};
        final long[] lastDone = {-1L};
        ArchiveManager.Result r = ArchiveManager.compress(big, dest, ArchiveManager.FORMAT_ZIP,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        progressCalls[0]++;
                        lastDone[0] = doneBytes;
                        if (doneBytes > 0) {
                            cancelled.set(true);
                        }
                    }
                },
                new ArchiveManager.CancelSignal() {
                    @Override
                    public boolean isCancelled() {
                        return cancelled.get();
                    }
                });
        assertTrue("应返回 cancelled", r.cancelled);
        assertFalse(r.success);
        assertEquals("已取消压缩", r.message);
        assertFalse("取消后 dest 不应存在", dest.exists());
        assertEquals("用户预存的 big.zip.part 必须保留", "user-part-keep", readText(userPart));
        assertEquals(0, r.failed);
        assertNotNull(r.errors);
        assertTrue("取消前应已写入部分数据（验证是中途取消）", r.bytes > 0);
        assertTrue(lastDone[0] > 0);
        assertTrue(progressCalls[0] > 0);
        assertEquals(dest.getAbsolutePath(), r.outputPath);
        assertTrue(new File(tempRoot, "big.bin").isFile());
        // 本次创建的 ws-big.zip.<随机>.part 应被清理，且不能误删用户预存的 big.zip.part
        assertNoTempPartFiles(tempRoot, "big.zip.part");

        // 取消后再次正常压缩同一目标：应能成功且无残留，用户 .part 仍不受影响
        ArchiveManager.Result ok = ArchiveManager.compress(big, dest, ArchiveManager.FORMAT_ZIP, null, null);
        assertTrue(ok.message, ok.success);
        assertEquals(1, ok.files);
        assertEquals(0, ok.failed);
        assertEquals(eightMb.length, ok.bytes);
        assertTrue(dest.isFile());
        assertEquals("user-part-keep", readText(userPart));
        assertNoTempPartFiles(tempRoot, "big.zip.part");
    }

    @Test
    public void cancelCompress_tarGz_deletesTempAndDest_keepsUserPartFile() throws IOException {
        File big = new File(tempRoot, "big.bin");
        writeBytes(big, randomBytes(8 * 1024 * 1024, 8L));
        File dest = new File(tempRoot, "big.tar.gz");
        File userPart = new File(tempRoot, "big.tar.gz.part");
        writeText(userPart, "user-targz-part");

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        ArchiveManager.Result r = ArchiveManager.compress(big, dest, ArchiveManager.FORMAT_TAR_GZ,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        if (doneBytes > 0) {
                            cancelled.set(true);
                        }
                    }
                },
                new ArchiveManager.CancelSignal() {
                    @Override
                    public boolean isCancelled() {
                        return cancelled.get();
                    }
                });
        assertTrue("应返回 cancelled", r.cancelled);
        assertFalse(r.success);
        assertEquals("已取消压缩", r.message);
        assertFalse("取消后 dest 不应存在", dest.exists());
        assertEquals("用户预存的 big.tar.gz.part 必须保留", "user-targz-part", readText(userPart));
        assertEquals(0, r.failed);
        assertTrue("取消前应已写入部分数据", r.bytes > 0);
        assertEquals(dest.getAbsolutePath(), r.outputPath);
        assertNotNull(r.errors);
        assertNoTempPartFiles(tempRoot, "big.tar.gz.part");
    }

    // ===================== 8. 取消解压 =====================

    @Test
    public void cancelExtract_zipAndTarGz_cleanNewFilesAndCreatedDirs() throws IOException {
        // 0dir/ 排在 a.bin 之前：先建目录并解出第一个文件，再触发取消，验证新建文件与新建目录都被清理
        File src = new File(tempRoot, "cancel-src");
        writeBytes(new File(src, "0dir/inside.bin"), randomBytes(1024 * 1024, 11L));
        writeBytes(new File(src, "a.bin"), randomBytes(1024 * 1024, 12L));
        writeBytes(new File(src, "b.bin"), randomBytes(1024 * 1024, 13L));

        String[] formats = {ArchiveManager.FORMAT_ZIP, ArchiveManager.FORMAT_TAR_GZ};
        for (String format : formats) {
            File archive = ArchiveManager.suggestArchiveFile(src, format);
            ArchiveManager.Result cr = ArchiveManager.compress(src, archive, format, null, null);
            assertTrue(format + ": " + cr.message, cr.success);
            assertEquals(3, cr.files);
            assertEquals(1, cr.dirs);

            File dest = new File(tempRoot, "cancel-out-" + format.replace('.', '_'));
            assertFalse(dest.exists());
            final AtomicBoolean cancelled = new AtomicBoolean(false);
            final int[] sawFilesDone = {-1};
            final boolean[] progressAfter = {false};
            ArchiveManager.Result r = ArchiveManager.extract(archive, dest, false,
                    new ArchiveManager.ProgressListener() {
                        @Override
                        public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                            sawFilesDone[0] = filesDone;
                            if (filesDone >= 1) {
                                cancelled.set(true);
                                progressAfter[0] = true;
                            }
                        }
                    },
                    new ArchiveManager.CancelSignal() {
                        @Override
                        public boolean isCancelled() {
                            return cancelled.get();
                        }
                    });
            assertTrue(format + ": 应返回 cancelled", r.cancelled);
            assertFalse(r.success);
            assertEquals("已取消解压", r.message);
            assertNotNull(r.errors);
            assertTrue(format + ": 取消前应已完成第一个文件", sawFilesDone[0] >= 1);
            assertTrue(progressAfter[0]);
            assertEquals("取消时已完成的文件数应如实上报", 1, r.files);
            assertEquals("取消前没有失败条目", 0, r.failed);
            // 新建的第一个文件、新建的 0dir 与新建的 dest 都应被清理
            assertFalse(format + ": 取消后新建文件不应残留", new File(dest, "0dir/inside.bin").exists());
            assertFalse(format + ": 取消后新建目录不应残留", new File(dest, "0dir").exists());
            assertFalse(format + ": 取消后新建的 dest 空目录应被清理", dest.exists());
            assertFalse(new File(dest, "a.bin").exists());
            assertFalse(new File(dest, "b.bin").exists());
            assertEquals(dest.getAbsolutePath(), r.outputPath);
        }
    }

    @Test
    public void cancelExtract_singleGz_cleansPartialFile() throws IOException {
        File gz = new File(tempRoot, "big.txt.gz");
        byte[] data = randomBytes(4 * 1024 * 1024, 21L);
        writeGzip(gz, data);
        File out = new File(tempRoot, "cancel-gz-out");
        assertFalse(out.exists());

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final long[] lastDone = {-1L};
        ArchiveManager.Result r = ArchiveManager.extract(gz, out, false,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        lastDone[0] = doneBytes;
                        if (doneBytes > 0) {
                            cancelled.set(true);
                        }
                    }
                },
                new ArchiveManager.CancelSignal() {
                    @Override
                    public boolean isCancelled() {
                        return cancelled.get();
                    }
                });
        assertTrue(r.cancelled);
        assertFalse(r.success);
        assertEquals("已取消解压", r.message);
        assertTrue("取消前应已写出部分数据", lastDone[0] > 0);
        assertEquals(0, r.files);
        assertEquals(0, r.failed);
        assertFalse("取消后不应留下半成品输出文件", new File(out, "big.txt").exists());
        assertFalse("取消后新建的空目标目录应被清理", out.exists());
        assertNotNull(r.errors);
    }

    @Test
    public void cancelExtract_existingDest_keepsPreexistingAndOverwrittenFiles() throws IOException {
        File src = new File(tempRoot, "cancel-existing-src");
        byte[] newA = randomBytes(1024 * 1024, 31L);
        writeBytes(new File(src, "a.bin"), newA);
        writeBytes(new File(src, "b.bin"), randomBytes(1024 * 1024, 32L));
        writeBytes(new File(src, "c.bin"), randomBytes(1024 * 1024, 33L));
        File archive = new File(tempRoot, "cancel-existing.zip");
        ArchiveManager.Result cr = ArchiveManager.compress(src, archive, ArchiveManager.FORMAT_ZIP, null, null);
        assertTrue(cr.message, cr.success);

        File dest = new File(tempRoot, "cancel-existing-out");
        assertTrue(dest.mkdirs());
        writeText(new File(dest, "keep.txt"), "keep");
        writeText(new File(dest, "a.bin"), "old-a");

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        ArchiveManager.Result r = ArchiveManager.extract(archive, dest, true,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        if (filesDone >= 1) {
                            cancelled.set(true);
                        }
                    }
                },
                new ArchiveManager.CancelSignal() {
                    @Override
                    public boolean isCancelled() {
                        return cancelled.get();
                    }
                });
        assertTrue(r.cancelled);
        assertFalse(r.success);
        assertEquals("已取消解压", r.message);
        assertEquals(1, r.files);
        assertEquals(0, r.failed);
        // 原本就存在的文件/目录不能删
        assertTrue("原本存在的目标目录应保留", dest.isDirectory());
        assertEquals("keep", readText(new File(dest, "keep.txt")));
        // 已覆盖的旧文件无法还原：保持现状（新内容）
        assertTrue(new File(dest, "a.bin").isFile());
        assertArrayEquals(newA, readBytes(new File(dest, "a.bin")));
        // 尚未处理的文件不应出现
        assertFalse(new File(dest, "b.bin").exists());
        assertFalse(new File(dest, "c.bin").exists());
        assertNotNull(r.errors);
    }

    // ===================== 9. 失败路径 =====================

    @Test
    public void unsupportedFormats_failWithChineseMessage() throws IOException {
        String[] badExts = {"rar", "7z", "xz"};
        for (String ext : badExts) {
            File bad = new File(tempRoot, "unsupported." + ext);
            writeText(bad, "not really an archive");
            File dest = new File(tempRoot, "unsupported-out-" + ext);
            ArchiveManager.Result r = ArchiveManager.extract(bad, dest, false, null, null);
            assertFalse(ext + " 应失败", r.success);
            assertFalse(r.cancelled);
            assertEquals("暂不支持该压缩格式，支持 zip / tar / tar.gz / tar.bz2 / gz", r.message);
            assertNotNull(r.errors);
            assertFalse("不支持的格式不应创建目标目录", dest.exists());
            assertEquals(dest.getAbsolutePath(), r.outputPath);
            assertEquals(0, r.files);
            assertEquals(0, r.skipped);
        }

        // 压缩：不支持的格式
        File source = new File(tempRoot, "data.txt");
        writeText(source, "data");
        String[] badFormats = {"rar", "7z", "tar", null};
        for (String format : badFormats) {
            File dest = new File(tempRoot, "bad-format-" + (format == null ? "null" : format) + ".out");
            ArchiveManager.Result r = ArchiveManager.compress(source, dest, format, null, null);
            assertFalse(String.valueOf(format) + " 应失败", r.success);
            assertFalse(r.cancelled);
            assertTrue(r.message, r.message.contains("不支持的压缩格式"));
            assertTrue(r.message, r.message.contains("zip / tar.gz"));
            assertNotNull(r.errors);
            assertFalse(dest.exists());
            assertFalse(new File(dest.getAbsolutePath() + ".part").exists());
        }
    }

    @Test
    public void extract_destIsExistingFile_fails() throws IOException {
        File source = new File(tempRoot, "hello.txt");
        writeText(source, "hello");
        File zip = new File(tempRoot, "hello.zip");
        ArchiveManager.Result cr = ArchiveManager.compress(source, zip, ArchiveManager.FORMAT_ZIP, null, null);
        assertTrue(cr.message, cr.success);

        File destFile = new File(tempRoot, "iamfile");
        writeText(destFile, "i am a file");
        ArchiveManager.Result r = ArchiveManager.extract(zip, destFile, false, null, null);
        assertFalse(r.success);
        assertFalse(r.cancelled);
        assertTrue(r.message, r.message.contains("不是文件夹"));
        assertTrue(r.message, r.message.contains("同名文件"));
        assertNotNull(r.errors);
        assertEquals("目标文件内容不应被改动", "i am a file", readText(destFile));
        assertEquals(0, r.files);
        assertEquals(destFile.getAbsolutePath(), r.outputPath);
    }

    @Test
    public void compress_destConflict_insideSource_missingSource_fail() throws IOException {
        File src = new File(tempRoot, "docs");
        writeText(new File(src, "a.txt"), "a");
        writeText(new File(src, "sub/b.txt"), "b");

        // 目标已存在
        File existing = new File(tempRoot, "exists.zip");
        writeText(existing, "occupied");
        ArchiveManager.Result r1 = ArchiveManager.compress(src, existing, ArchiveManager.FORMAT_ZIP, null, null);
        assertFalse(r1.success);
        assertFalse(r1.cancelled);
        assertTrue(r1.message, r1.message.contains("目标文件已存在"));
        assertEquals("occupied", readText(existing));
        assertNotNull(r1.errors);

        // 压缩包放在要压缩的文件夹里面（直接子级 + 不存在的嵌套子目录）
        String[] formats = {ArchiveManager.FORMAT_ZIP, ArchiveManager.FORMAT_TAR_GZ};
        for (String format : formats) {
            File inside = new File(src, "inside." + format);
            ArchiveManager.Result r2 = ArchiveManager.compress(src, inside, format, null, null);
            assertFalse(r2.success);
            assertFalse(r2.cancelled);
            assertEquals("压缩包不能放在要压缩的文件夹里面", r2.message);
            assertFalse(inside.exists());

            File nested = new File(new File(src, "nested"), "inside." + format);
            ArchiveManager.Result r3 = ArchiveManager.compress(src, nested, format, null, null);
            assertFalse(r3.success);
            assertEquals("压缩包不能放在要压缩的文件夹里面", r3.message);
            assertFalse("不应创建任何目录/临时文件", new File(src, "nested").exists());
            assertFalse(nested.exists());
        }
        // 源目录内不应留下任何 .part / 压缩包
        for (File f : src.listFiles()) {
            assertFalse("源目录内不应残留临时文件：" + f.getName(), f.getName().endsWith(".part"));
            assertFalse("源目录内不应残留压缩包：" + f.getName(), f.getName().endsWith(".zip"));
            assertFalse("源目录内不应残留压缩包：" + f.getName(), f.getName().endsWith(".tar.gz"));
        }

        // 源不存在
        File missing = new File(tempRoot, "no-such-source");
        File dest = new File(tempRoot, "missing.zip");
        ArchiveManager.Result r4 = ArchiveManager.compress(missing, dest, ArchiveManager.FORMAT_ZIP, null, null);
        assertFalse(r4.success);
        assertFalse(r4.cancelled);
        assertTrue(r4.message, r4.message.contains("源文件或文件夹不存在"));
        assertFalse(dest.exists());
        assertNotNull(r4.errors);

        // 压缩单个文件且 dest 与源同名同路径 → 目标已存在
        File file = new File(tempRoot, "same.txt");
        writeText(file, "same");
        ArchiveManager.Result r5 = ArchiveManager.compress(file, file, ArchiveManager.FORMAT_ZIP, null, null);
        assertFalse(r5.success);
        assertTrue(r5.message, r5.message.contains("目标文件已存在"));
        assertEquals("same", readText(file));
    }

    @Test
    public void corruptArchives_failAndCleanUp() throws IOException {
        // 损坏的 zip
        File badZip = new File(tempRoot, "bad.zip");
        writeText(badZip, "this is definitely not a zip archive");
        File zipOut = new File(tempRoot, "bad-zip-out");
        ArchiveManager.Result rZip = ArchiveManager.extract(badZip, zipOut, false, null, null);
        assertFalse(rZip.success);
        assertFalse(rZip.cancelled);
        assertTrue(rZip.message, rZip.message.contains("损坏") || rZip.message.contains("ZIP"));
        assertNotNull(rZip.errors);
        assertFalse("打开失败后不应留下新建的目标目录", zipOut.exists());

        // 损坏的 tar.gz
        File badTgz = new File(tempRoot, "bad.tar.gz");
        writeText(badTgz, "not gzip data at all");
        File tgzOut = new File(tempRoot, "bad-tgz-out");
        ArchiveManager.Result rTgz = ArchiveManager.extract(badTgz, tgzOut, false, null, null);
        assertFalse(rTgz.success);
        assertFalse(rTgz.cancelled);
        assertTrue(rTgz.message, rTgz.message.contains("损坏"));
        assertNotNull(rTgz.errors);
        assertFalse(tgzOut.exists());

        // 损坏的 tar
        File badTar = new File(tempRoot, "bad.tar");
        byte[] garbage = new byte[2048];
        Arrays.fill(garbage, (byte) 'x');
        writeBytes(badTar, garbage);
        File tarOut = new File(tempRoot, "bad-tar-out");
        ArchiveManager.Result rTar = ArchiveManager.extract(badTar, tarOut, false, null, null);
        assertFalse(rTar.success);
        assertFalse(rTar.cancelled);
        assertTrue(rTar.message, rTar.message.contains("损坏"));
        assertNotNull(rTar.errors);
        assertFalse(tarOut.exists());

        // 损坏的单文件 .gz
        File badGz = new File(tempRoot, "bad.txt.gz");
        writeText(badGz, "not gzip data at all");
        File gzOut = new File(tempRoot, "bad-gz-out");
        ArchiveManager.Result rGz = ArchiveManager.extract(badGz, gzOut, false, null, null);
        assertFalse(rGz.success);
        assertFalse(rGz.cancelled);
        assertTrue(rGz.message, rGz.message.contains("损坏"));
        assertNotNull(rGz.errors);
        assertFalse("失败后不应留下半成品输出文件", new File(gzOut, "bad.txt").exists());
        assertFalse("失败后新建的目标目录应被清理", gzOut.exists());
    }

    // ===================== 10. tar.bz2 / 其它格式 / 扩展名 =====================

    @Test
    public void extractTarBz2_andTbz2Extension() throws IOException {
        File bz2 = new File(tempRoot, "data.tar.bz2");
        try (BZip2CompressorOutputStream bz = new BZip2CompressorOutputStream(new FileOutputStream(bz2));
             TarArchiveOutputStream tos = new TarArchiveOutputStream(bz, "UTF-8")) {
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            addTarDir(tos, "中文/");
            addTarFile(tos, "中文/说明.txt", "bz2 中文内容");
            addTarDir(tos, "空目录/");
            addTarFile(tos, "b.txt", "b");
            tos.finish();
        }
        assertEquals("TAR.BZ2", ArchiveManager.archiveFormatLabel(bz2.getName()));
        assertTrue(ArchiveManager.isSupportedArchive(bz2.getName()));

        File out = new File(tempRoot, "bz2-out");
        ArchiveManager.Result r = ArchiveManager.extract(bz2, out, false, null, null);
        assertTrue(r.message, r.success);
        assertFalse(r.cancelled);
        assertEquals(2, r.files);
        assertEquals(2, r.dirs); // 中文、空目录
        assertEquals(0, r.skipped);
        assertTrue(r.errors.isEmpty());
        assertEquals("bz2 中文内容", readText(new File(out, "中文/说明.txt")));
        assertEquals("b", readText(new File(out, "b.txt")));
        assertTrue(new File(out, "空目录").isDirectory());
        assertTrue(r.message, r.message.startsWith("已解压 2 个文件到 " + out.getName()));

        // .tbz2 后缀同样识别
        File tbz2 = new File(tempRoot, "copy.tbz2");
        Files.copy(bz2.toPath(), tbz2.toPath());
        File out2 = new File(tempRoot, "tbz2-out");
        ArchiveManager.Result r2 = ArchiveManager.extract(tbz2, out2, false, null, null);
        assertTrue(r2.message, r2.success);
        assertEquals(2, r2.files);
        assertEquals("bz2 中文内容", readText(new File(out2, "中文/说明.txt")));
    }

    @Test
    public void extractPlainTar_andTgz_andUppercaseExtensions() throws IOException {
        // 纯 .tar
        File tar = new File(tempRoot, "plain.tar");
        try (TarArchiveOutputStream tos = new TarArchiveOutputStream(new FileOutputStream(tar), "UTF-8")) {
            addTarDir(tos, "目录/");
            addTarFile(tos, "目录/文件.txt", "tar 中文内容");
            addTarFile(tos, "根.txt", "root");
            tos.finish();
        }
        assertEquals("TAR", ArchiveManager.archiveFormatLabel(tar.getName()));
        File out = new File(tempRoot, "tar-out");
        ArchiveManager.Result r = ArchiveManager.extract(tar, out, false, null, null);
        assertTrue(r.message, r.success);
        assertEquals(2, r.files);
        assertEquals(1, r.dirs);
        assertEquals("tar 中文内容", readText(new File(out, "目录/文件.txt")));
        assertEquals("root", readText(new File(out, "根.txt")));

        // 用 .tgz、.TAR.GZ、大写 .ZIP 扩展名也能正确识别并解压
        File src = new File(tempRoot, "ext-src");
        writeText(new File(src, "a.txt"), "alpha");
        writeText(new File(src, "子目录/b.txt"), "beta");
        File tgzArchive = new File(tempRoot, "ext.tar.gz");
        File zipArchive = new File(tempRoot, "ext.zip");
        assertTrue(ArchiveManager.compress(src, tgzArchive, ArchiveManager.FORMAT_TAR_GZ, null, null).success);
        assertTrue(ArchiveManager.compress(src, zipArchive, ArchiveManager.FORMAT_ZIP, null, null).success);

        String[][] copies = {
                {"ext.tgz", tgzArchive.getAbsolutePath()},
                {"EXT.TAR.GZ", tgzArchive.getAbsolutePath()},
                {"EXT.ZIP", zipArchive.getAbsolutePath()},
        };
        int i = 0;
        for (String[] c : copies) {
            File copy = new File(tempRoot, c[0]);
            Files.copy(new File(c[1]).toPath(), copy.toPath());
            assertTrue("应识别：" + c[0], ArchiveManager.isSupportedArchive(copy.getName()));
            File dest = new File(tempRoot, "ext-out-" + (i++));
            ArchiveManager.Result er = ArchiveManager.extract(copy, dest, false, null, null);
            assertTrue(c[0] + ": " + er.message, er.success);
            assertEquals(2, er.files);
            assertEquals(1, er.dirs);
            assertEquals("alpha", readText(new File(dest, "a.txt")));
            assertEquals("beta", readText(new File(dest, "子目录/b.txt")));
        }
    }

    // ===================== 11. ZIP 中文名编码（UTF-8 / GBK / 无 EFS） =====================

    @Test
    public void extractZip_gbkEncodedNames_fallsBackToGbk() throws IOException {
        // 用 GBK 编码造一个没有 UTF-8 标记（EFS）的 zip：ASCII 读取会乱码，应自动回退 GBK
        File zip = new File(tempRoot, "gbk.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip), Charset.forName("GBK"))) {
            ZipEntry e1 = new ZipEntry("中文目录/测试文件.txt");
            zos.putNextEntry(e1);
            zos.write("gbk 内容".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            ZipEntry e2 = new ZipEntry("report.txt");
            zos.putNextEntry(e2);
            zos.write("ascii".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        File out = new File(tempRoot, "gbk-out");
        ArchiveManager.Result r = ArchiveManager.extract(zip, out, false, null, null);
        assertTrue(r.message, r.success);
        assertFalse(r.cancelled);
        assertEquals(2, r.files);
        assertEquals(1, r.dirs);
        assertEquals(0, r.skipped);
        assertTrue(r.errors.toString(), r.errors.isEmpty());
        File restored = new File(out, "中文目录/测试文件.txt");
        assertTrue("应回退 GBK 正确还原中文名", restored.isFile());
        assertEquals("gbk 内容", readText(restored));
        assertEquals("ascii", readText(new File(out, "report.txt")));
    }

    @Test
    public void extractZip_utf8NamesWithoutEfsFlag_notMisfiredAsGbk() throws IOException {
        // 没有 EFS 标记但确实是 UTF-8 的文件名：不能误判成 GBK 乱码而回退
        File zip = new File(tempRoot, "utf8-noefs.zip");
        try (ZipArchiveOutputStream zos = new ZipArchiveOutputStream(new FileOutputStream(zip))) {
            zos.setEncoding("UTF-8");
            zos.setUseLanguageEncodingFlag(false);
            ZipArchiveEntry e1 = new ZipArchiveEntry("中文文件.txt");
            zos.putArchiveEntry(e1);
            zos.write("utf8 中文内容".getBytes(StandardCharsets.UTF_8));
            zos.closeArchiveEntry();
            ZipArchiveEntry e2 = new ZipArchiveEntry("café.txt");
            zos.putArchiveEntry(e2);
            zos.write("coffee".getBytes(StandardCharsets.UTF_8));
            zos.closeArchiveEntry();
            zos.finish();
        }
        // 确认测试前提：这两个条目确实没有 EFS（UTF-8）标记，否则测不到“无 EFS 的 UTF-8”场景
        try (ZipFile zf = ZipFile.builder().setFile(zip).setCharset(StandardCharsets.UTF_8).get()) {
            Enumeration<ZipArchiveEntry> en = zf.getEntries();
            int count = 0;
            while (en.hasMoreElements()) {
                ZipArchiveEntry e = en.nextElement();
                assertEquals("前提：条目不应带 EFS(UTF-8) 标记", 0, e.getRawFlag() & 0x800);
                count++;
            }
            assertEquals(2, count);
        }

        File out = new File(tempRoot, "utf8-noefs-out");
        ArchiveManager.Result r = ArchiveManager.extract(zip, out, false, null, null);
        assertTrue(r.message, r.success);
        assertEquals(2, r.files);
        assertEquals(0, r.skipped);
        assertTrue(r.errors.toString(), r.errors.isEmpty());
        assertTrue("无 EFS 的 UTF-8 中文名不应被误判为 GBK", new File(out, "中文文件.txt").isFile());
        assertEquals("utf8 中文内容", readText(new File(out, "中文文件.txt")));
        assertTrue("café.txt 不应被误判成乱码", new File(out, "café.txt").isFile());
        assertEquals("coffee", readText(new File(out, "café.txt")));
    }

    // ===================== 12. 命名辅助 =====================

    @Test
    public void nameHelpers_stripAndSupportedAndLabel() {
        // stripArchiveExt
        assertEquals("a", ArchiveManager.stripArchiveExt("a.tar.gz"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.TAR.GZ"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.tgz"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.TGZ"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.tar.bz2"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.TAR.BZ2"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.tbz2"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.zip"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.ZIP"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.tar"));
        assertEquals("a", ArchiveManager.stripArchiveExt("a.gz"));
        assertEquals("note.txt", ArchiveManager.stripArchiveExt("note.txt.gz"));
        assertEquals("archive.tar.gz", ArchiveManager.stripArchiveExt("archive.tar.gz.zip"));
        assertEquals("", ArchiveManager.stripArchiveExt(".zip"));
        assertEquals("", ArchiveManager.stripArchiveExt(".gz"));
        assertEquals("a.rar", ArchiveManager.stripArchiveExt("a.rar"));
        assertEquals("a.7z", ArchiveManager.stripArchiveExt("a.7z"));
        assertEquals("a.xz", ArchiveManager.stripArchiveExt("a.xz"));
        assertEquals("a.txt", ArchiveManager.stripArchiveExt("a.txt"));
        assertEquals("noext", ArchiveManager.stripArchiveExt("noext"));
        assertEquals("a.tar.gz.bak", ArchiveManager.stripArchiveExt("a.tar.gz.bak"));
        assertNull(ArchiveManager.stripArchiveExt(null));

        // isSupportedArchive
        String[] supported = {
                "a.zip", "a.ZIP", "a.tar", "a.TAR", "a.tar.gz", "a.TAR.GZ", "a.tgz", "a.TGZ",
                "a.tar.bz2", "a.TAR.BZ2", "a.tbz2", "a.TBZ2", "a.gz", "note.txt.gz", "a.tar.gz.zip"
        };
        for (String name : supported) {
            assertTrue("应支持：" + name, ArchiveManager.isSupportedArchive(name));
        }
        String[] unsupported = {"a.rar", "a.7z", "a.xz", "a.bz2", "a", "zip", "a.zip.txt", "a.gz.txt", "a.tar.gz.tmp"};
        for (String name : unsupported) {
            assertFalse("不应支持：" + name, ArchiveManager.isSupportedArchive(name));
        }
        assertFalse(ArchiveManager.isSupportedArchive(null));

        // archiveFormatLabel
        assertEquals("ZIP", ArchiveManager.archiveFormatLabel("a.zip"));
        assertEquals("ZIP", ArchiveManager.archiveFormatLabel("a.ZIP"));
        assertEquals("TAR", ArchiveManager.archiveFormatLabel("a.tar"));
        assertEquals("TAR.GZ", ArchiveManager.archiveFormatLabel("a.tar.gz"));
        assertEquals("TAR.GZ", ArchiveManager.archiveFormatLabel("a.TAR.GZ"));
        assertEquals("TAR.GZ", ArchiveManager.archiveFormatLabel("a.tgz"));
        assertEquals("TAR.GZ", ArchiveManager.archiveFormatLabel("a.TGZ"));
        assertEquals("TAR.BZ2", ArchiveManager.archiveFormatLabel("a.tar.bz2"));
        assertEquals("TAR.BZ2", ArchiveManager.archiveFormatLabel("a.tbz2"));
        assertEquals("GZ", ArchiveManager.archiveFormatLabel("note.txt.gz"));
        assertEquals("GZ", ArchiveManager.archiveFormatLabel("a.GZ"));
        assertNull(ArchiveManager.archiveFormatLabel("a.rar"));
        assertNull(ArchiveManager.archiveFormatLabel("a.7z"));
        assertNull(ArchiveManager.archiveFormatLabel("a.xz"));
        assertNull(ArchiveManager.archiveFormatLabel("plain"));
        assertNull(ArchiveManager.archiveFormatLabel(null));
    }

    @Test
    public void suggestExtractDir_avoidsExistingAndIncrements() throws IOException {
        File dir = new File(tempRoot, "suggest");
        assertTrue(dir.mkdirs());
        File archive = new File(dir, "demo.zip");
        writeText(archive, "x");

        // 不存在 → 直接用 <base>
        File first = ArchiveManager.suggestExtractDir(archive);
        assertEquals(new File(dir, "demo").getAbsolutePath(), first.getAbsolutePath());

        // 空目录 → 仍可用
        assertTrue(new File(dir, "demo").mkdirs());
        assertEquals(new File(dir, "demo").getAbsolutePath(), ArchiveManager.suggestExtractDir(archive).getAbsolutePath());

        // 非空目录 → demo (1)
        writeText(new File(dir, "demo/keep.txt"), "keep");
        File second = ArchiveManager.suggestExtractDir(archive);
        assertEquals(new File(dir, "demo (1)").getAbsolutePath(), second.getAbsolutePath());

        // demo (1) 非空 → demo (2)
        assertTrue(new File(dir, "demo (1)").mkdirs());
        writeText(new File(dir, "demo (1)/x.txt"), "x");
        File third = ArchiveManager.suggestExtractDir(archive);
        assertEquals(new File(dir, "demo (2)").getAbsolutePath(), third.getAbsolutePath());

        // demo (2) 是普通文件 → 跳过，demo (3)
        writeText(new File(dir, "demo (2)"), "file");
        File fourth = ArchiveManager.suggestExtractDir(archive);
        assertEquals(new File(dir, "demo (3)").getAbsolutePath(), fourth.getAbsolutePath());

        // .tar.gz / .tgz 去掉后缀
        File tgz = new File(dir, "资料.tar.gz");
        writeText(tgz, "x");
        assertEquals(new File(dir, "资料").getAbsolutePath(), ArchiveManager.suggestExtractDir(tgz).getAbsolutePath());
        assertTrue(new File(dir, "资料").mkdirs());
        writeText(new File(dir, "资料/a.txt"), "a");
        assertEquals(new File(dir, "资料 (1)").getAbsolutePath(), ArchiveManager.suggestExtractDir(tgz).getAbsolutePath());

        File tgzShort = new File(dir, "pack.tgz");
        assertEquals(new File(dir, "pack").getAbsolutePath(), ArchiveManager.suggestExtractDir(tgzShort).getAbsolutePath());

        File noExt = new File(dir, "plain");
        assertEquals(new File(dir, "plain").getAbsolutePath(), ArchiveManager.suggestExtractDir(noExt).getAbsolutePath());

        // 名为 ".zip" → strip 为空 → 回退“解压结果”
        File dotZip = new File(dir, ".zip");
        assertEquals(new File(dir, "解压结果").getAbsolutePath(), ArchiveManager.suggestExtractDir(dotZip).getAbsolutePath());

        // 父目录为 null（相对路径）时用当前目录
        File relative = new File("whaleshell-archive-no-such-dir-xyz.zip");
        File relSuggested = ArchiveManager.suggestExtractDir(relative);
        assertNotNull(relSuggested);
        assertEquals("whaleshell-archive-no-such-dir-xyz", relSuggested.getName());
        assertNotNull(relSuggested.getParentFile());

        assertNull(ArchiveManager.suggestExtractDir(null));
    }

    @Test
    public void suggestArchiveFile_incrementsAndHandlesEmptyName() throws IOException {
        File dir = new File(tempRoot, "suggest-archive");
        File source = new File(dir, "docs");
        assertTrue(source.mkdirs());

        // zip：docs.zip → docs (1).zip → docs (2).zip
        File z0 = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_ZIP);
        assertEquals(new File(dir, "docs.zip").getAbsolutePath(), z0.getAbsolutePath());
        writeText(z0, "occupied");
        File z1 = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_ZIP);
        assertEquals(new File(dir, "docs (1).zip").getAbsolutePath(), z1.getAbsolutePath());
        writeText(z1, "occupied");
        File z2 = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_ZIP);
        assertEquals(new File(dir, "docs (2).zip").getAbsolutePath(), z2.getAbsolutePath());

        // tar.gz：docs.tar.gz → docs (1).tar.gz
        File t0 = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_TAR_GZ);
        assertEquals(new File(dir, "docs.tar.gz").getAbsolutePath(), t0.getAbsolutePath());
        writeText(t0, "occupied");
        File t1 = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_TAR_GZ);
        assertEquals(new File(dir, "docs (1).tar.gz").getAbsolutePath(), t1.getAbsolutePath());

        // 单文件：名字保留完整（含扩展名），追加压缩包后缀
        File file = new File(dir, "报告.txt");
        writeText(file, "x");
        assertEquals(new File(dir, "报告.txt.zip").getAbsolutePath(),
                ArchiveManager.suggestArchiveFile(file, ArchiveManager.FORMAT_ZIP).getAbsolutePath());
        assertEquals(new File(dir, "报告.txt.tar.gz").getAbsolutePath(),
                ArchiveManager.suggestArchiveFile(file, ArchiveManager.FORMAT_TAR_GZ).getAbsolutePath());

        // 未指定 / 未知格式按 zip；tgz 按 tar.gz
        File unknownFmt = ArchiveManager.suggestArchiveFile(file, null);
        assertTrue(unknownFmt.getName().endsWith(".zip"));
        File tgzFmt = ArchiveManager.suggestArchiveFile(file, "tgz");
        assertTrue(tgzFmt.getName().endsWith(".tar.gz"));

        // 名字为空 → "archive"
        File emptyName = new File("");
        assertEquals("", emptyName.getName());
        File emptyZip = ArchiveManager.suggestArchiveFile(emptyName, ArchiveManager.FORMAT_ZIP);
        assertNotNull(emptyZip);
        assertTrue(emptyZip.getName(), emptyZip.getName().startsWith("archive"));
        assertTrue(emptyZip.getName(), emptyZip.getName().endsWith(".zip"));
        File emptyTgz = ArchiveManager.suggestArchiveFile(emptyName, ArchiveManager.FORMAT_TAR_GZ);
        assertTrue(emptyTgz.getName(), emptyTgz.getName().startsWith("archive"));
        assertTrue(emptyTgz.getName(), emptyTgz.getName().endsWith(".tar.gz"));

        // 父目录为 null 的相对源
        File relative = new File("whaleshell-suggest-source-xyz.txt");
        File relResult = ArchiveManager.suggestArchiveFile(relative, ArchiveManager.FORMAT_ZIP);
        assertNotNull(relResult);
        assertTrue(relResult.getName(), relResult.getName().startsWith("whaleshell-suggest-source-xyz.txt"));
        assertTrue(relResult.getName(), relResult.getName().endsWith(".zip"));
        assertNotNull(relResult.getParentFile());

        assertNull(ArchiveManager.suggestArchiveFile(null, ArchiveManager.FORMAT_ZIP));
    }

    // ===================== 13. failed 计数 / 单条目失败暴露（M2）与唯一临时文件（L4） =====================

    @Test
    public void resultConstructors_backwardCompatibleAndFailedField() {
        // 旧 9 参构造器：failed 默认 0，errors 为 null 时归一为空列表
        ArchiveManager.Result old = new ArchiveManager.Result(true, false, 2, 1, 3, 4L,
                "/tmp/out", "旧构造器", null);
        assertTrue(old.success);
        assertFalse(old.cancelled);
        assertEquals(2, old.files);
        assertEquals(1, old.dirs);
        assertEquals(3, old.skipped);
        assertEquals(0, old.failed);
        assertEquals(4L, old.bytes);
        assertEquals("/tmp/out", old.outputPath);
        assertEquals("旧构造器", old.message);
        assertNotNull(old.errors);
        assertTrue(old.errors.isEmpty());

        // 新 10 参构造器：(success, cancelled, files, dirs, skipped, failed, bytes, outputPath, message, errors)
        ArchiveManager.Result full = new ArchiveManager.Result(false, false, 0, 0, 2, 12, 0L,
                "/tmp/out", "解压失败：12 项未能解压", Arrays.asList("e1", "e2"));
        assertFalse(full.success);
        assertFalse(full.cancelled);
        assertEquals(2, full.skipped);
        assertEquals(12, full.failed);
        assertEquals(0L, full.bytes);
        assertEquals(2, full.errors.size());
        assertEquals("e1", full.errors.get(0));
    }

    @Test
    public void extractZip_allBadEntries_failsWithFailedCountAndCappedErrors() throws IOException {
        // 用「未知压缩方法 99」模拟坏条目 / 加密条目：commons-compress 读取时抛 UnsupportedZipFeatureException
        //（IOException 子类；与真正加密条目走同一条单条目失败路径），不会真正解密/解压。
        File zip = new File(tempRoot, "all-bad.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip), StandardCharsets.UTF_8)) {
            for (int i = 0; i < 12; i++) {
                putZipEntry(zos, "bad-" + (i < 10 ? "0" : "") + i + ".txt", "bad content " + i);
            }
            // 再加一个目录条目：验证「建出空目录 dirs>0 但没有任何文件成功」也按全失败处理
            putZipEntry(zos, "emptydir/", "");
        }
        patchZipMethodForFirstEntries(zip, 12, 99);

        File dest = new File(tempRoot, "all-bad-out");
        ArchiveManager.Result r = ArchiveManager.extract(zip, dest, false, null, null);
        assertFalse("全部文件失败必须 success=false", r.success);
        assertFalse(r.cancelled);
        assertEquals(0, r.files);
        assertEquals("全部失败后新建的空目录应被清理，dirs 上报 0", 0, r.dirs);
        assertEquals(0, r.skipped);
        assertEquals("12 个坏条目都应计入 failed", 12, r.failed);
        assertEquals("errors 仍最多 10 条", 10, r.errors.size());
        assertEquals(0L, r.bytes);
        assertEquals(dest.getAbsolutePath(), r.outputPath);
        assertTrue("message 应说明失败，实际：" + r.message, r.message.contains("解压失败"));
        assertTrue("message 应带失败数量，实际：" + r.message, r.message.contains("12 项未能解压"));
        assertTrue("message 应带首条原因/条目名，实际：" + r.message, r.message.contains("bad-00.txt"));
        assertTrue("errors 首条应包含条目与原因：" + r.errors.get(0),
                r.errors.get(0).contains("bad-00.txt")
                        && r.errors.get(0).contains("Unsupported compression method"));
        assertFalse("全失败后新建的 dest（含空目录）应被清理", dest.exists());
    }

    @Test
    public void extractZip_partialFailure_reportsFailedAndStillSucceeds() throws IOException {
        File zip = new File(tempRoot, "partial-bad.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip), StandardCharsets.UTF_8)) {
            putZipEntry(zos, "bad-1.txt", "b1");
            putZipEntry(zos, "bad-2.txt", "b2");
            putZipEntry(zos, "bad-3.txt", "b3");
            putZipEntry(zos, "good-1.txt", "good-one");
            putZipEntry(zos, "good-2.txt", "good-two");
        }
        patchZipMethodForFirstEntries(zip, 3, 99);

        File dest = new File(tempRoot, "partial-bad-out");
        ArchiveManager.Result r = ArchiveManager.extract(zip, dest, false, null, null);
        assertTrue("部分成功应 success=true，实际 message：" + r.message, r.success);
        assertFalse(r.cancelled);
        assertEquals(2, r.files);
        assertEquals(0, r.dirs);
        assertEquals(0, r.skipped);
        assertEquals(3, r.failed);
        assertEquals(3, r.errors.size());
        assertTrue("部分成功 message 应含「失败 3 项」，实际：" + r.message, r.message.contains("失败 3 项"));
        assertTrue(r.message, r.message.contains("已解压 2 个文件到 " + dest.getName()));
        assertEquals("good-one", readText(new File(dest, "good-1.txt")));
        assertEquals("good-two", readText(new File(dest, "good-2.txt")));
        assertFalse(new File(dest, "bad-1.txt").exists());
        assertFalse(new File(dest, "bad-2.txt").exists());
        assertFalse(new File(dest, "bad-3.txt").exists());
        assertEquals(new TreeSet<String>(Arrays.asList("good-1.txt", "good-2.txt")), listTree(dest));
        assertEquals("good-one".length() + "good-two".length(), r.bytes);
        assertTrue("部分成功时输出保留，dest 不应被清理", dest.isDirectory());
    }

    @Test
    public void extractZip_failedAndSkipped_areCountedSeparately() throws IOException {
        File zip = new File(tempRoot, "mixed-bad.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip), StandardCharsets.UTF_8)) {
            putZipEntry(zos, "bad-1.txt", "b1");
            putZipEntry(zos, "bad-2.txt", "b2");
            putZipEntry(zos, "good-1.txt", "new-good-1");
            putZipEntry(zos, "good-2.txt", "new-good-2");
        }
        patchZipMethodForFirstEntries(zip, 2, 99);

        File dest = new File(tempRoot, "mixed-bad-out");
        assertTrue(dest.mkdirs());
        writeText(new File(dest, "good-1.txt"), "old-good-1");

        // 1) good-1 已存在跳过（skipped，不计 failed）；good-2 解出；2 个坏条目失败
        ArchiveManager.Result r1 = ArchiveManager.extract(zip, dest, false, null, null);
        assertTrue("部分成功应 success=true：" + r1.message, r1.success);
        assertEquals(1, r1.files);
        assertEquals(1, r1.skipped);
        assertEquals("跳过已存在不计 failed", 2, r1.failed);
        assertEquals("errors 只记失败条目，不记正常跳过", 2, r1.errors.size());
        assertTrue(r1.message, r1.message.contains("跳过 1 项"));
        assertTrue(r1.message, r1.message.contains("失败 2 项"));
        assertEquals("4 个条目 = files 1 + skipped 1 + failed 2", 4, r1.files + r1.skipped + r1.failed);
        assertEquals("old-good-1", readText(new File(dest, "good-1.txt")));
        assertEquals("new-good-2", readText(new File(dest, "good-2.txt")));

        // 2) 两个 good 都已存在（全部跳过），坏条目仍失败：files==0 && failed>0 → 整体失败；skipped 计数保留
        ArchiveManager.Result r2 = ArchiveManager.extract(zip, dest, false, null, null);
        assertFalse("没有任何文件成功且存在失败条目 → success=false", r2.success);
        assertFalse(r2.cancelled);
        assertEquals(0, r2.files);
        assertEquals(2, r2.skipped);
        assertEquals(2, r2.failed);
        assertEquals(2, r2.errors.size());
        assertTrue(r2.message, r2.message.contains("解压失败"));
        assertTrue(r2.message, r2.message.contains("2 项未能解压"));
        assertTrue(r2.message, r2.message.contains("bad-1.txt"));
        // 原本就存在的 dest 与文件不受影响
        assertTrue(dest.isDirectory());
        assertEquals("old-good-1", readText(new File(dest, "good-1.txt")));
        assertEquals("new-good-2", readText(new File(dest, "good-2.txt")));

        // 3) overwrite=true：两个 good 都成功（覆盖），坏条目仍失败 → success=true，不再有 skipped
        ArchiveManager.Result r3 = ArchiveManager.extract(zip, dest, true, null, null);
        assertTrue("部分成功应 success=true：" + r3.message, r3.success);
        assertEquals(2, r3.files);
        assertEquals(0, r3.skipped);
        assertEquals(2, r3.failed);
        assertTrue(r3.message, r3.message.contains("失败 2 项"));
        assertFalse(r3.message, r3.message.contains("跳过"));
        assertEquals("new-good-1", readText(new File(dest, "good-1.txt")));
        assertEquals("new-good-2", readText(new File(dest, "good-2.txt")));
    }

    @Test
    public void compressTempFile_uniqueName_keepsExistingUserPartFile() throws IOException {
        File srcDir = new File(tempRoot, "tmp-src");
        assertTrue(srcDir.mkdirs());
        File source = new File(srcDir, "data.txt");
        writeText(source, "temp-name-test");
        // 用户预存的同名 .part（zip 与 tar.gz 各一个）：新实现不得删除/覆盖
        File userZipPart = new File(srcDir, "data.txt.zip.part");
        File userTgzPart = new File(srcDir, "data.txt.tar.gz.part");
        writeText(userZipPart, "user-zip-part");
        writeText(userTgzPart, "user-tgz-part");

        File zip = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_ZIP);
        ArchiveManager.Result zr = ArchiveManager.compress(source, zip, ArchiveManager.FORMAT_ZIP, null, null);
        assertTrue(zr.message, zr.success);
        assertEquals(0, zr.failed);
        assertEquals("user-zip-part", readText(userZipPart));
        assertNoTempPartFiles(srcDir, "data.txt.zip.part", "data.txt.tar.gz.part");
        assertTrue(zip.isFile());

        File tgz = ArchiveManager.suggestArchiveFile(source, ArchiveManager.FORMAT_TAR_GZ);
        ArchiveManager.Result tr = ArchiveManager.compress(source, tgz, ArchiveManager.FORMAT_TAR_GZ, null, null);
        assertTrue(tr.message, tr.success);
        assertEquals(0, tr.failed);
        assertEquals("user-tgz-part", readText(userTgzPart));
        assertEquals("user-zip-part", readText(userZipPart));
        assertNoTempPartFiles(srcDir, "data.txt.zip.part", "data.txt.tar.gz.part");
        assertTrue(tgz.isFile());

        // 压缩包本身可用
        File out = new File(tempRoot, "tmp-src-out");
        ArchiveManager.Result er = ArchiveManager.extract(zip, out, false, null, null);
        assertTrue(er.message, er.success);
        assertEquals("temp-name-test", readText(new File(out, "data.txt")));
    }

    @Test
    public void compress_readFailure_allFailed_failsAndMapsFailed() throws IOException {
        // 说明：Windows 上独占文件锁会让读取强制抛 IOException；Linux 的 fcntl 锁是建议锁、不阻止读取，
        // 故该用例仅在 Windows 运行（Assume 跳过其它平台）。
        Assume.assumeTrue("依赖 Windows 强制文件锁制造读取失败", File.separatorChar == '\\');
        File locked = new File(tempRoot, "locked.bin");
        writeBytes(locked, randomBytes(256 * 1024, 41L));
        File dest = new File(tempRoot, "locked.zip");

        try (RandomAccessFile raf = new RandomAccessFile(locked, "rw")) {
            FileLock lock = raf.getChannel().lock();
            try {
                ArchiveManager.Result r = ArchiveManager.compress(locked, dest, ArchiveManager.FORMAT_ZIP, null, null);
                assertFalse("单文件读取失败 → 不能报成功", r.success);
                assertFalse(r.cancelled);
                assertEquals("读取失败的条目应计入 failed", 1, r.failed);
                assertEquals(0, r.files);
                assertEquals(0, r.skipped);
                assertEquals(0, r.dirs);
                assertFalse("失败时不应留下 dest", dest.exists());
                assertNotNull(r.errors);
                assertTrue("应记录失败原因：" + r.errors, r.errors.size() >= 1);
                assertTrue("message 应说明压缩失败，实际：" + r.message, r.message.contains("压缩失败"));
                assertNoTempPartFiles(tempRoot);
            } finally {
                lock.release();
            }
        }
        // 解锁后同一目标可正常压缩（证明没有残留临时文件/半成品）
        ArchiveManager.Result ok = ArchiveManager.compress(locked, dest, ArchiveManager.FORMAT_ZIP, null, null);
        assertTrue(ok.message, ok.success);
        assertEquals(1, ok.files);
        assertEquals(0, ok.failed);
        assertTrue(dest.isFile());
        assertNoTempPartFiles(tempRoot);
    }

    @Test
    public void compress_openFailure_partialSuccess_reportsFailedAndKeepsArchive() throws IOException {
        // 用 progress 回调在第一个文件处理时删掉第二个文件：压缩计划已扫描完，第二个文件打开时抛 FileNotFoundException，
        // 走「源文件打不开 → failed++ 并继续」分支（跨平台确定性，不依赖文件锁/权限）。
        final File srcDir = new File(tempRoot, "openfail-partial-src");
        assertTrue(srcDir.mkdirs());
        final File a = new File(srcDir, "a.txt");
        final File b = new File(srcDir, "b.txt");
        writeText(a, "alpha");
        writeText(b, "beta");
        final File dest = new File(tempRoot, "openfail-partial.zip");
        final boolean[] deleted = {false};

        ArchiveManager.Result r = ArchiveManager.compress(srcDir, dest, ArchiveManager.FORMAT_ZIP,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        if (!deleted[0]) {
                            deleted[0] = true;
                            // 第一个文件 a.txt 已打开；删掉尚未打开的 b.txt
                            assertTrue("应能删除尚未打开的 b.txt", b.delete());
                        }
                    }
                }, null);
        assertTrue("部分成功应 success=true，实际 message：" + r.message, r.success);
        assertFalse(r.cancelled);
        assertEquals(1, r.files);
        assertEquals("打不开的源文件应计入 failed", 1, r.failed);
        assertEquals(0, r.skipped);
        assertEquals(1, r.errors.size());
        assertTrue("部分成功 message 应含「失败 1 项」，实际：" + r.message, r.message.contains("失败 1 项"));
        assertFalse(r.message, r.message.contains("跳过"));
        assertTrue(dest.isFile());
        assertNoTempPartFiles(tempRoot);

        // 压缩包中只有成功的 a.txt；b.txt 不应有半成品条目
        File out = new File(tempRoot, "openfail-partial-out");
        ArchiveManager.Result er = ArchiveManager.extract(dest, out, false, null, null);
        assertTrue(er.message, er.success);
        assertEquals(1, er.files);
        assertTrue(new File(out, "a.txt").isFile());
        assertFalse(new File(out, "b.txt").exists());
    }

    @Test
    public void compress_openFailure_allFailed_failsEvenWhenDirEntriesWritten() throws IOException {
        // 目录 0dir/ 排在文件前：先写入目录条目（dirsDone>0），再让两个文件都打不开 → 没有任何文件成功 → 整体失败并清理
        final File srcDir = new File(tempRoot, "openfail-all-src");
        assertTrue(new File(srcDir, "0dir").mkdirs());
        final File a = new File(srcDir, "a.txt");
        final File b = new File(srcDir, "b.txt");
        writeText(a, "alpha");
        writeText(b, "beta");
        final File dest = new File(tempRoot, "openfail-all.zip");
        final boolean[] deleted = {false};

        ArchiveManager.Result r = ArchiveManager.compress(srcDir, dest, ArchiveManager.FORMAT_ZIP,
                new ArchiveManager.ProgressListener() {
                    @Override
                    public void onProgress(String currentName, int filesDone, long doneBytes, long totalBytes) {
                        if (!deleted[0]) {
                            deleted[0] = true;
                            assertTrue("应能删除尚未打开的文件", a.delete() && b.delete());
                        }
                    }
                }, null);
        assertFalse("没有任何文件压缩成功且存在失败条目 → success=false", r.success);
        assertFalse(r.cancelled);
        assertEquals(0, r.files);
        assertEquals(2, r.failed);
        assertEquals(0, r.skipped);
        assertEquals(2, r.errors.size());
        assertTrue("message 应说明失败数量，实际：" + r.message, r.message.contains("2 项未能压缩"));
        assertTrue("message 应带首条原因，实际：" + r.message, r.message.contains("a.txt"));
        assertFalse("全部失败后不应留下 dest", dest.exists());
        assertNoTempPartFiles(tempRoot);
    }

    // ===================== 工具方法 =====================

    /**
     * 把 zip 中前 badCount 个条目的压缩方法字段改成 method（两处：本地文件头 + 中央目录头）。
     * 用于模拟坏条目 / 加密条目：method=99 时 commons-compress 读取抛 UnsupportedZipFeatureException
     *（IOException 子类），与加密条目走同一条单条目失败路径。只用于测试自己生成的简单 zip。
     */
    private static void patchZipMethodForFirstEntries(File zip, int badCount, int method) throws IOException {
        byte[] data = readBytes(zip);
        List<Integer> localOffsets = new ArrayList<Integer>();
        List<Integer> centralOffsets = new ArrayList<Integer>();
        for (int i = 0; i + 4 <= data.length; i++) {
            if (data[i] == 0x50 && data[i + 1] == 0x4B && data[i + 2] == 0x03 && data[i + 3] == 0x04) {
                localOffsets.add(i);
            } else if (data[i] == 0x50 && data[i + 1] == 0x4B && data[i + 2] == 0x01 && data[i + 3] == 0x02) {
                centralOffsets.add(i);
            }
        }
        assertEquals("本地头与中央目录头数量应一致", localOffsets.size(), centralOffsets.size());
        assertTrue("zip 条目数应不少于 badCount", localOffsets.size() >= badCount);
        for (int k = 0; k < badCount; k++) {
            int lo = localOffsets.get(k);
            data[lo + 8] = (byte) (method & 0xFF);
            data[lo + 9] = (byte) ((method >> 8) & 0xFF);
            int co = centralOffsets.get(k);
            data[co + 10] = (byte) (method & 0xFF);
            data[co + 11] = (byte) ((method >> 8) & 0xFF);
        }
        writeBytes(zip, data);
    }

    /** 断言 dir 下没有遗留的压缩临时文件（*.part）；allowed 为允许存在的用户预存 .part 文件名。 */
    private static void assertNoTempPartFiles(File dir, String... allowed) {
        Set<String> allow = new HashSet<String>(Arrays.asList(allowed));
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.getName().endsWith(".part") && !allow.contains(f.getName())) {
                fail("压缩临时文件未清理：" + f.getAbsolutePath());
            }
        }
    }

    private static long createSampleTree(File root) throws IOException {
        writeText(new File(root, "根目录.txt"), "根目录文件\n");
        writeText(new File(root, "中文目录/说明.txt"), "你好，WhaleShell！\n第二行：压缩与解压。\n");
        writeBytes(new File(root, "中文目录/子目录/data.bin"), randomBytes(5000, 1001L));
        writeBytes(new File(root, "中文目录/子目录/big.bin"), randomBytes(300000, 1002L));
        assertTrue(new File(root, "空文件夹").mkdirs());
        writeText(new File(root, "中文名 带空格.txt"), "带空格的文件名");
        return totalBytesOf(root);
    }

    private static void putZipEntry(ZipOutputStream zos, String name, String content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        zos.putNextEntry(entry);
        if (!name.endsWith("/")) {
            zos.write(content.getBytes(StandardCharsets.UTF_8));
        }
        zos.closeEntry();
    }

    private static void addTarFile(TarArchiveOutputStream tos, String name, String content) throws IOException {
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        TarArchiveEntry entry = new TarArchiveEntry(name);
        entry.setMode(0100644);
        entry.setSize(data.length);
        tos.putArchiveEntry(entry);
        tos.write(data);
        tos.closeArchiveEntry();
    }

    private static void addTarDir(TarArchiveOutputStream tos, String name) throws IOException {
        TarArchiveEntry entry = new TarArchiveEntry(name.endsWith("/") ? name : name + "/");
        entry.setMode(040755);
        entry.setSize(0);
        tos.putArchiveEntry(entry);
        tos.closeArchiveEntry();
    }

    private static void writeGzip(File dest, byte[] data) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }
        try (OutputStream out = new GZIPOutputStream(new FileOutputStream(dest))) {
            out.write(data);
        }
    }

    private static void writeText(File file, String text) throws IOException {
        writeBytes(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeBytes(File file, byte[] data) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        }
    }

    private static byte[] readBytes(File file) throws IOException {
        return Files.readAllBytes(file.toPath());
    }

    private static String readText(File file) throws IOException {
        return new String(readBytes(file), StandardCharsets.UTF_8);
    }

    private static byte[] randomBytes(int size, long seed) {
        byte[] data = new byte[size];
        new Random(seed).nextBytes(data);
        return data;
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    /** 递归列出 root 下所有相对路径（'/' 分隔；目录以 '/' 结尾），便于与源目录树逐一比对。 */
    private static TreeSet<String> listTree(File root) {
        TreeSet<String> result = new TreeSet<String>();
        collectTree(root, "", result);
        return result;
    }

    private static void collectTree(File dir, String prefix, TreeSet<String> out) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String rel = prefix.isEmpty() ? child.getName() : prefix + "/" + child.getName();
            if (child.isDirectory()) {
                out.add(rel + "/");
                collectTree(child, rel, out);
            } else {
                out.add(rel);
            }
        }
    }

    private static long totalBytesOf(File root) {
        if (root.isFile()) {
            return root.length();
        }
        long sum = 0L;
        File[] children = root.listFiles();
        if (children != null) {
            for (File child : children) {
                sum += totalBytesOf(child);
            }
        }
        return sum;
    }

    private static void assertTreeEquals(File expectedRoot, File actualRoot) throws IOException {
        TreeSet<String> expected = listTree(expectedRoot);
        TreeSet<String> actual = listTree(actualRoot);
        assertEquals("目录树应完全一致", expected, actual);
        for (String rel : expected) {
            if (rel.endsWith("/")) {
                continue;
            }
            File expectedFile = new File(expectedRoot, rel.replace('/', File.separatorChar));
            File actualFile = new File(actualRoot, rel.replace('/', File.separatorChar));
            assertTrue("缺少文件：" + rel, actualFile.isFile());
            assertArrayEquals("文件内容不一致：" + rel, readBytes(expectedFile), readBytes(actualFile));
        }
    }

    private static void assertNoFileNamed(File root, String name) {
        if (root == null || !root.exists()) {
            return;
        }
        if (root.isFile()) {
            if (root.getName().equals(name)) {
                fail("不应创建越界文件：" + root.getAbsolutePath());
            }
            return;
        }
        File[] children = root.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            assertNoFileNamed(child, name);
        }
        // 目录本身的名字也检查（极端情况下越界条目被当成目录创建）
        if (root.getName().equals(name)) {
            fail("不应创建越界目录：" + root.getAbsolutePath());
        }
    }
}
