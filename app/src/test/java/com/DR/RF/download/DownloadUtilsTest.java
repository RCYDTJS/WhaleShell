package com.DR.RF.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * 下载纯逻辑的 JVM 单元测试：链接提取、Content-Disposition / URL 文件名、
 * 文件名清洗、重名、Content-Range、大小/速度/时间格式化、HTTP 错误文案。
 */
public class DownloadUtilsTest {

    private File tempDir;

    @Before
    public void setUp() throws IOException {
        tempDir = Files.createTempDirectory("ws-dl-utils-").toFile();
    }

    @After
    public void tearDown() throws IOException {
        if (tempDir != null && tempDir.exists()) {
            try (java.util.stream.Stream<Path> walk = Files.walk(tempDir.toPath())) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    // ==================== 链接提取 ====================

    @Test
    public void extractsPlainAndEmbeddedUrls() {
        assertEquals("https://example.com/a.zip", DownloadUtils.extractUrl("https://example.com/a.zip"));
        assertEquals("https://example.com/a.zip", DownloadUtils.extractUrl("  \"https://example.com/a.zip\"  "));
        assertEquals("https://example.com/f.zip?x=1&y=2",
                DownloadUtils.extractUrl("分享文件 https://example.com/f.zip?x=1&y=2 提取码: abcd"));
        assertEquals("http://10.0.2.2:8080/big.bin", DownloadUtils.extractUrl("下载：http://10.0.2.2:8080/big.bin"));
        assertEquals("https://example.com/a.zip",
                DownloadUtils.extractUrl("见 https://example.com/a.zip。"));
        assertEquals("https://example.com/a_(1).zip",
                DownloadUtils.extractUrl("(https://example.com/a_(1).zip)"));
        assertEquals("https://example.com/a.zip",
                DownloadUtils.extractUrl("链接：https://example.com/a.zip，谢谢"));
        assertEquals("HTTPS://Example.com/A.ZIP", DownloadUtils.extractUrl("HTTPS://Example.com/A.ZIP"));
    }

    @Test
    public void returnsNullForNonHttpText() {
        assertNull(DownloadUtils.extractUrl(null));
        assertNull(DownloadUtils.extractUrl(""));
        assertNull(DownloadUtils.extractUrl("没有链接，只有文字"));
        assertNull(DownloadUtils.extractUrl("ftp://example.com/a.zip"));
        assertNull(DownloadUtils.extractUrl("content://com.example/a.zip"));
        assertNull(DownloadUtils.extractUrl("file:///sdcard/a.zip"));
    }

    @Test
    public void recognizesHttpUrls() {
        assertTrue(DownloadUtils.isHttpUrl("http://a.com/x"));
        assertTrue(DownloadUtils.isHttpUrl("HTTPS://a.com/x"));
        assertFalse(DownloadUtils.isHttpUrl("ftp://a.com/x"));
        assertFalse(DownloadUtils.isHttpUrl(null));
        assertFalse(DownloadUtils.isHttpUrl(""));
    }

    // ==================== Content-Disposition ====================

    @Test
    public void parsesRfc5987Utf8FilenameFirst() {
        String header = "attachment; filename=\"fallback.zip\"; filename*=UTF-8''%E6%B5%8B%E8%AF%95%20%E6%96%87%E4%BB%B6.zip";
        assertEquals("测试 文件.zip", DownloadUtils.parseContentDispositionFilename(header));
        assertEquals("测试 文件.zip", DownloadUtils.parseContentDispositionFilename(
                "attachment; filename*=utf-8''%E6%B5%8B%E8%AF%95%20%E6%96%87%E4%BB%B6.zip"));
    }

    @Test
    public void parsesQuotedUnquotedAndEscapedFilenames() {
        assertEquals("report final.pdf",
                DownloadUtils.parseContentDispositionFilename("attachment; filename=\"report final.pdf\""));
        assertEquals("report.pdf",
                DownloadUtils.parseContentDispositionFilename("attachment; filename=report.pdf"));
        assertEquals("a\"b.txt",
                DownloadUtils.parseContentDispositionFilename("attachment; filename=\"a\\\"b.txt\""));
        assertEquals("my file.txt",
                DownloadUtils.parseContentDispositionFilename("attachment; filename=\"my file.txt\"; size=10"));
        assertEquals("中文.txt",
                DownloadUtils.parseContentDispositionFilename("attachment; filename=\"%E4%B8%AD%E6%96%87.txt\""));
        assertNull(DownloadUtils.parseContentDispositionFilename("attachment"));
        assertNull(DownloadUtils.parseContentDispositionFilename(null));
        assertNull(DownloadUtils.parseContentDispositionFilename(""));
    }

    @Test
    public void supportsOtherCharsetsInFilenameStar() {
        assertEquals("café.txt", DownloadUtils.parseContentDispositionFilename(
                "attachment; filename*=iso-8859-1''caf%E9.txt"));
    }

    // ==================== URL 文件名 / 文件名清洗 ====================

    @Test
    public void extractsFilenameFromUrl() {
        assertEquals("文件.zip", DownloadUtils.filenameFromUrl(
                "https://example.com/download/%E6%96%87%E4%BB%B6.zip?token=abc#frag"));
        assertEquals("archive.tar.gz", DownloadUtils.filenameFromUrl("https://example.com/a/archive.tar.gz"));
        assertEquals("download", DownloadUtils.filenameFromUrl("https://example.com/download?id=1"));
        assertNull(DownloadUtils.filenameFromUrl("https://example.com/"));
        assertNull(DownloadUtils.filenameFromUrl("https://example.com"));
        assertNull(DownloadUtils.filenameFromUrl(null));
    }

    @Test
    public void sanitizesDangerousAndIllegalNames() {
        assertEquals("passwd", DownloadUtils.sanitizeFileName("../../etc/passwd"));
        assertEquals("evil.zip", DownloadUtils.sanitizeFileName("..\\..\\evil.zip"));
        assertEquals("report.pdf", DownloadUtils.sanitizeFileName("C:\\fakepath\\report.pdf"));
        assertEquals("a_b_c_.txt", DownloadUtils.sanitizeFileName("a:b*c?.txt"));
        assertEquals("a_b_c_.txt", DownloadUtils.sanitizeFileName("a<b>c|.txt"));
        assertEquals(".hidden", DownloadUtils.sanitizeFileName("  .hidden  "));
        assertEquals("trailing", DownloadUtils.sanitizeFileName("trailing... "));
        assertEquals("hello world.txt", DownloadUtils.sanitizeFileName("hello\u0000 world.txt"));
        assertNull(DownloadUtils.sanitizeFileName("..."));
        assertNull(DownloadUtils.sanitizeFileName("/"));
        assertNull(DownloadUtils.sanitizeFileName(" .. "));
        assertNull(DownloadUtils.sanitizeFileName(null));
        assertNull(DownloadUtils.sanitizeFileName("   "));
    }

    @Test
    public void truncatesLongNamesButKeepsExtension() {
        StringBuilder ascii = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            ascii.append('a');
        }
        String r1 = DownloadUtils.sanitizeFileName(ascii + ".zip");
        assertNotNull(r1);
        assertTrue(r1.endsWith(".zip"));
        assertTrue(r1.getBytes(StandardCharsets.UTF_8).length <= 180);

        StringBuilder chinese = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            chinese.append("中");
        }
        String r2 = DownloadUtils.sanitizeFileName(chinese + ".txt");
        assertNotNull(r2);
        assertTrue(r2.endsWith(".txt"));
        assertTrue(r2.getBytes(StandardCharsets.UTF_8).length <= 180);
        assertTrue(r2.startsWith("中"));
    }

    @Test
    public void validatesUserFileNameField() {
        assertNull(DownloadUtils.validateUserFileName(null));
        assertNull(DownloadUtils.validateUserFileName("  "));
        assertNull(DownloadUtils.validateUserFileName("report.pdf"));
        assertNull(DownloadUtils.validateUserFileName("中文 文件 (1).zip"));
        assertNotNull(DownloadUtils.validateUserFileName("dir/report.pdf"));
        assertNotNull(DownloadUtils.validateUserFileName("dir\\report.pdf"));
        assertNotNull(DownloadUtils.validateUserFileName(".."));
        assertNotNull(DownloadUtils.validateUserFileName("a:b.txt"));
        assertNotNull(DownloadUtils.validateUserFileName("trailing."));
        assertNotNull(DownloadUtils.validateUserFileName("a".repeat(200)));
    }

    @Test
    public void resolvesFinalFileNameByPriority() {
        // 1. 手填文件名优先，原样使用
        assertEquals("my.apk", DownloadUtils.resolveFileName("my.apk",
                "attachment; filename=\"server.apk\"", "https://x.com/server.apk", "application/octet-stream"));
        // 2. Content-Disposition 优先于 URL
        assertEquals("报告.pdf", DownloadUtils.resolveFileName("",
                "attachment; filename*=UTF-8''%E6%8A%A5%E5%91%8A", "https://x.com/other.zip",
                "application/pdf"));
        // 3. URL 文件名 + MIME 扩展名
        assertEquals("archive.zip", DownloadUtils.resolveFileName(null, null,
                "https://x.com/files/archive", "application/zip"));
        assertEquals("download.bin", DownloadUtils.resolveFileName(null, null,
                "https://x.com/download?id=1", "application/octet-stream"));
        // 4. 什么都识别不到：兜底 download.bin
        assertEquals("download.bin", DownloadUtils.resolveFileName(null, null, "https://x.com/", null));
        // CD 不带扩展名：MIME 为 octet-stream 时优先 URL 的扩展名
        assertEquals("file.pdf", DownloadUtils.resolveFileName(null,
                "attachment; filename=\"file\"", "https://x.com/report.pdf", "application/octet-stream"));
        // URL 里是奇怪字符，也要清洗成安全文件名
        assertEquals("evil.zip", DownloadUtils.resolveFileName(null,
                "attachment; filename=\"../../evil.zip\"", "https://x.com/x", "application/zip"));
    }

    @Test
    public void supportsCommonMimeExtensionsAndHtmlDetection() {
        assertEquals("pdf", DownloadUtils.extensionForMime("application/pdf"));
        assertEquals("apk", DownloadUtils.extensionForMime("application/vnd.android.package-archive; charset=x"));
        assertEquals("jpg", DownloadUtils.extensionForMime("IMAGE/JPEG"));
        assertEquals("mp4", DownloadUtils.extensionForMime("video/mp4"));
        assertNull(DownloadUtils.extensionForMime("application/x-unknown"));
        assertNull(DownloadUtils.extensionForMime(null));
        assertTrue(DownloadUtils.isHtmlContentType("text/html; charset=utf-8"));
        assertTrue(DownloadUtils.isHtmlContentType("application/xhtml+xml"));
        assertFalse(DownloadUtils.isHtmlContentType("text/plain"));
        assertFalse(DownloadUtils.isHtmlContentType("application/octet-stream"));
        assertFalse(DownloadUtils.isHtmlContentType(null));
    }

    // ==================== 重名不覆盖 ====================

    @Test
    public void uniqueFileNeverOverwritesExistingFiles() throws IOException {
        File existing = new File(tempDir, "a.txt");
        Files.write(existing.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        File next = DownloadUtils.uniqueFile(tempDir, "a.txt");
        assertEquals("a (1).txt", next.getName());
        Files.write(next.toPath(), "one".getBytes(StandardCharsets.UTF_8));
        File third = DownloadUtils.uniqueFile(tempDir, "a.txt");
        assertEquals("a (2).txt", third.getName());

        File noExt = new File(tempDir, "noext");
        Files.write(noExt.toPath(), new byte[]{1});
        assertEquals("noext (1)", DownloadUtils.uniqueFile(tempDir, "noext").getName());

        File fresh = DownloadUtils.uniqueFile(tempDir, "fresh.bin");
        assertEquals("fresh.bin", fresh.getName());
        // 旧文件内容必须保持不变
        assertEquals("old", new String(Files.readAllBytes(existing.toPath()), StandardCharsets.UTF_8));
    }

    // ==================== Content-Range / Content-Length ====================

    @Test
    public void parsesContentRangeValues() {
        assertEquals(17200014L, DownloadUtils.parseContentRangeTotal("bytes 0-0/17200014"));
        assertEquals(1024L, DownloadUtils.parseContentRangeTotal("bytes 0-1023/1024"));
        assertEquals(-1L, DownloadUtils.parseContentRangeTotal("bytes 0-0/*"));
        assertEquals(-1L, DownloadUtils.parseContentRangeTotal(null));
        assertEquals(-1L, DownloadUtils.parseContentRangeTotal("bytes 0-0"));

        assertEquals(0L, DownloadUtils.parseContentRangeStart("bytes 0-1023/4096"));
        assertEquals(1024L, DownloadUtils.parseContentRangeStart("bytes 1024-2047/4096"));
        assertEquals(-1L, DownloadUtils.parseContentRangeStart("bytes */4096"));
        assertEquals(-1L, DownloadUtils.parseContentRangeStart(null));

        assertEquals(4096L, DownloadUtils.parseContentLength("4096"));
        assertEquals(0L, DownloadUtils.parseContentLength("0"));
        assertEquals(-1L, DownloadUtils.parseContentLength("-1"));
        assertEquals(-1L, DownloadUtils.parseContentLength("abc"));
        assertEquals(-1L, DownloadUtils.parseContentLength(null));
    }

    // ==================== 格式化 / 错误文案 ====================

    @Test
    public void formatsBytesAndSpeed() {
        assertEquals("0 B", DownloadUtils.formatBytes(0));
        assertEquals("1023 B", DownloadUtils.formatBytes(1023));
        assertEquals("1.0 KB", DownloadUtils.formatBytes(1024));
        assertEquals("1.5 KB", DownloadUtils.formatBytes(1536));
        assertEquals("1.0 MB", DownloadUtils.formatBytes(1024L * 1024));
        assertEquals("16.8 MB", DownloadUtils.formatBytes(17594496L));
        assertEquals("1.00 GB", DownloadUtils.formatBytes(1024L * 1024 * 1024));
        assertEquals("—", DownloadUtils.formatBytes(-1));

        assertEquals("—", DownloadUtils.formatSpeed(0));
        assertEquals("—", DownloadUtils.formatSpeed(-5));
        assertEquals("512 B/s", DownloadUtils.formatSpeed(512));
        assertEquals("1.5 KB/s", DownloadUtils.formatSpeed(1536));
        assertEquals("2.5 MB/s", DownloadUtils.formatSpeed((long) (2.5 * 1024 * 1024)));
    }

    @Test
    public void formatsRemainingTime() {
        assertEquals("剩余 00:02", DownloadUtils.formatRemaining(50, 100, 25));
        assertEquals("剩余 00:01", DownloadUtils.formatRemaining(999, 1000, 1000));
        assertEquals("剩余 1:00:00", DownloadUtils.formatRemaining(0, 3600000, 1000));
        assertEquals("剩余 1:02:03", DownloadUtils.formatRemaining(0, 3723000, 1000));
        assertEquals("", DownloadUtils.formatRemaining(100, 100, 25));
        assertEquals("", DownloadUtils.formatRemaining(0, 100, 0));
        assertEquals("", DownloadUtils.formatRemaining(0, -1, 25));
    }

    @Test
    public void producesFriendlyHttpMessages() {
        assertTrue(DownloadUtils.friendlyHttpMessage(401).contains("登录"));
        assertTrue(DownloadUtils.friendlyHttpMessage(403).contains("403"));
        assertTrue(DownloadUtils.friendlyHttpMessage(403).contains("过期"));
        assertTrue(DownloadUtils.friendlyHttpMessage(404).contains("404"));
        assertTrue(DownloadUtils.friendlyHttpMessage(404).contains("失效"));
        assertTrue(DownloadUtils.friendlyHttpMessage(429).contains("429"));
        assertTrue(DownloadUtils.friendlyHttpMessage(503).contains("503"));
        assertTrue(DownloadUtils.friendlyHttpMessage(418).contains("418"));
    }

    @Test
    public void normalizesThreads() {
        assertEquals(4, DownloadUtils.normalizeThreads(0));
        assertEquals(4, DownloadUtils.normalizeThreads(-2));
        assertEquals(1, DownloadUtils.normalizeThreads(1));
        assertEquals(4, DownloadUtils.normalizeThreads(4));
        assertEquals(8, DownloadUtils.normalizeThreads(8));
        assertEquals(8, DownloadUtils.normalizeThreads(64));
    }
}
