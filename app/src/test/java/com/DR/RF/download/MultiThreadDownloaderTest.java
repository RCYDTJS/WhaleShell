package com.DR.RF.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 多线程下载引擎的端到端 JVM 测试：起一个本机 HTTP 服务（ServerSocket 手写的最小 HTTP/1.1，
 * 以便精确模拟断线、慢速、chunked、503 等行为），真实走 HttpURLConnection。
 *
 * 覆盖：Range 分段并行、服务器不支持 Range 的兜底、302 跳转 + Cookie + filename*、
 * 503 重试、中途断线从断点续传、取消清理、HTML 网页拒绝、404、同名不覆盖、chunked 未知大小、
 * URL 无扩展名按 MIME 补全、单线程选择。
 */
public class MultiThreadDownloaderTest {

    @Rule
    public Timeout globalTimeout = Timeout.seconds(40);

    private static final int PAYLOAD_SIZE = 2 * 1024 * 1024 + 512 * 1024; // 2.5 MiB
    private static final int RESUME_CUT = 64 * 1024;

    private MiniHttpServer server;
    private String base;
    private File tempDir;
    private byte[] payload;

    private final List<String> rangeLog = Collections.synchronizedList(new ArrayList<String>());
    private final AtomicBoolean flakyFailedOnce = new AtomicBoolean(false);
    private final AtomicInteger flaky503Count = new AtomicInteger(0);
    private final AtomicBoolean resumeDropped = new AtomicBoolean(false);
    private final AtomicInteger fileRequests = new AtomicInteger(0);

    @Before
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("ws-downloader-").toFile();
        payload = new byte[PAYLOAD_SIZE];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ((i * 31 + (i >> 8) * 7 + 11) & 0xFF);
        }
        server = new MiniHttpServer(new MiniHttpServer.Handler() {
            @Override
            public void handle(MiniHttpServer.Exchange exchange) throws Exception {
                handleRequest(exchange);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getPort();
    }

    @After
    public void tearDown() throws Exception {
        if (server != null) {
            server.stop();
        }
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

    // ==================== 测试用 HTTP 服务（最小实现） ====================

    private static Map<String, String> headers(String... kv) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(kv[i], kv[i + 1]);
        }
        return map;
    }

    private static void sendBytes(MiniHttpServer.Exchange ex, int code, String reason,
                                  byte[] data, Map<String, String> extra) throws IOException {
        OutputStream os = ex.startFixed(code, reason, data.length, extra);
        os.write(data);
        os.close();
    }

    private static void sendEmpty(MiniHttpServer.Exchange ex, int code, String reason,
                                  Map<String, String> extra) throws IOException {
        OutputStream os = ex.startFixed(code, reason, 0, extra);
        os.close();
    }

    private void serveRange(MiniHttpServer.Exchange ex, String range, String contentType,
                            String disposition) throws IOException {
        long[] r = parseRange(range, payload.length);
        Map<String, String> h = headers("Content-Type", contentType, "Accept-Ranges", "bytes");
        if (disposition != null) {
            h.put("Content-Disposition", disposition);
        }
        if (r != null) {
            int start = (int) r[0];
            int len = (int) (r[1] - r[0] + 1);
            h.put("Content-Range", "bytes " + start + "-" + r[1] + "/" + payload.length);
            OutputStream os = ex.startFixed(206, "Partial Content", len, h);
            os.write(payload, start, len);
            os.close();
        } else {
            OutputStream os = ex.startFixed(200, "OK", payload.length, h);
            os.write(payload);
            os.close();
        }
    }

    private void serveIgnoringRange(MiniHttpServer.Exchange ex, String contentType, String disposition)
            throws IOException {
        Map<String, String> h = headers("Content-Type", contentType);
        if (disposition != null) {
            h.put("Content-Disposition", disposition);
        }
        OutputStream os = ex.startFixed(200, "OK", payload.length, h);
        os.write(payload);
        os.close();
    }

    private void serveChunked(MiniHttpServer.Exchange ex) throws IOException {
        Map<String, String> h = headers(
                "Content-Type", "application/octet-stream",
                "Content-Disposition", "attachment; filename=\"chunked.txt\"");
        OutputStream os = ex.startChunked(200, "OK", h);
        for (int off = 0; off < payload.length; off += 32768) {
            MiniHttpServer.Exchange.writeChunk(os, payload, off, Math.min(32768, payload.length - off));
        }
        MiniHttpServer.Exchange.endChunked(os);
        os.close();
    }

    private void serveSlow(MiniHttpServer.Exchange ex, String range) throws IOException {
        long[] r = parseRange(range, payload.length);
        if (r == null || (r[1] - r[0] + 1) == 1) {
            serveRange(ex, range, "application/octet-stream", null);
            return;
        }
        int start = (int) r[0];
        int len = (int) (r[1] - r[0] + 1);
        Map<String, String> h = headers(
                "Content-Type", "application/octet-stream",
                "Accept-Ranges", "bytes",
                "Content-Range", "bytes " + start + "-" + r[1] + "/" + payload.length);
        OutputStream os = ex.startFixed(206, "Partial Content", len, h);
        try {
            for (int off = 0; off < len; off += 8192) {
                os.write(payload, start + off, Math.min(8192, len - off));
                os.flush();
                Thread.sleep(35);
            }
            os.close();
        } catch (Exception ignored) {
        }
    }

    private void handleRequest(MiniHttpServer.Exchange ex) throws IOException {
        String path = ex.path;
        String range = ex.headers.get("range");
        if (range != null) {
            rangeLog.add(path + "|" + range);
        }
        if ("/range.bin".equals(path)) {
            serveRange(ex, range, "application/octet-stream", null);
        } else if ("/norange.bin".equals(path)) {
            serveIgnoringRange(ex, "application/octet-stream", "attachment; filename=\"norange.bin\"");
        } else if ("/redirect".equals(path)) {
            sendEmpty(ex, 302, "Found", headers(
                    "Location", "/files/report.bin",
                    "Set-Cookie", "session=abc123; Path=/; HttpOnly"));
        } else if ("/files/report.bin".equals(path)) {
            fileRequests.incrementAndGet();
            String cookie = ex.headers.get("cookie");
            if (cookie == null || !cookie.contains("session=abc123")) {
                sendEmpty(ex, 403, "Forbidden", headers());
                return;
            }
            serveRange(ex, range, "application/octet-stream",
                    "attachment; filename*=UTF-8''%E6%B5%8B%E8%AF%95%E6%96%87%E4%BB%B6.txt");
        } else if ("/flaky.bin".equals(path)) {
            if (isDataRange(range) && flakyFailedOnce.compareAndSet(false, true)) {
                flaky503Count.incrementAndGet();
                sendEmpty(ex, 503, "Service Unavailable", headers());
                return;
            }
            serveRange(ex, range, "application/octet-stream", null);
        } else if ("/resume.bin".equals(path)) {
            if (isDataRange(range) && startOf(range) == 0 && resumeDropped.compareAndSet(false, true)) {
                // 故意只发一段就断开连接，模拟下载中途断线
                long[] r = parseRange(range, payload.length);
                int len = (int) (r[1] - r[0] + 1);
                Map<String, String> h = headers(
                        "Content-Type", "application/octet-stream",
                        "Accept-Ranges", "bytes",
                        "Content-Range", "bytes " + r[0] + "-" + r[1] + "/" + payload.length);
                OutputStream os = ex.startFixed(206, "Partial Content", len, h);
                os.write(payload, (int) r[0], Math.min(RESUME_CUT, len));
                os.flush();
                // 不写满 Content-Length 直接返回：服务器 finally 会关闭 socket，客户端看到提前断线
                return;
            }
            serveRange(ex, range, "application/octet-stream", null);
        } else if ("/slow.bin".equals(path)) {
            serveSlow(ex, range);
        } else if ("/page.html".equals(path)) {
            byte[] html = "<html><body>这是一个网盘分享页面</body></html>".getBytes(StandardCharsets.UTF_8);
            sendBytes(ex, 200, "OK", html, headers("Content-Type", "text/html; charset=utf-8"));
        } else if ("/missing".equals(path)) {
            sendEmpty(ex, 404, "Not Found", headers("Content-Type", "text/plain"));
        } else if ("/same.bin".equals(path)) {
            serveRange(ex, range, "application/octet-stream", null);
        } else if ("/chunked.txt".equals(path)) {
            serveChunked(ex);
        } else if ("/noext".equals(path)) {
            serveRange(ex, range, "application/pdf", null);
        } else {
            sendEmpty(ex, 404, "Not Found", headers());
        }
    }

    // ==================== 辅助 ====================

    private static long[] parseRange(String range, long total) {
        if (range == null || !range.startsWith("bytes=")) {
            return null;
        }
        String spec = range.substring("bytes=".length()).trim();
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            long start = Long.parseLong(spec.substring(0, dash).trim());
            String endStr = spec.substring(dash + 1).trim();
            long end = endStr.isEmpty() ? total - 1 : Long.parseLong(endStr);
            if (start < 0 || start >= total) {
                return null;
            }
            end = Math.min(end, total - 1);
            if (end < start) {
                return null;
            }
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isDataRange(String range) {
        return range != null && startOf(range) >= 0 && endOf(range) > startOf(range);
    }

    private static long startOf(String range) {
        long[] r = parseRange(range, Long.MAX_VALUE / 2);
        return r == null ? -1 : r[0];
    }

    private static long endOf(String range) {
        long[] r = parseRange(range, Long.MAX_VALUE / 2);
        return r == null ? -1 : r[1];
    }

    private static long endOfRangeHeader(String range) {
        if (range == null || !range.startsWith("bytes=")) {
            return -1;
        }
        String spec = range.substring(6);
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return -1;
        }
        try {
            return Long.parseLong(spec.substring(dash + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 指定 path 的所有「数据请求」Range 起点（不含 bytes=0-0 探测）。 */
    private List<Long> dataStarts(String path) {
        List<Long> starts = new ArrayList<Long>();
        synchronized (rangeLog) {
            for (String entry : rangeLog) {
                if (!entry.startsWith(path + "|")) {
                    continue;
                }
                String range = entry.substring(path.length() + 1);
                if (isDataRange(range)) {
                    starts.add(startOf(range));
                }
            }
        }
        return starts;
    }

    private List<Long> dataEnds(String path) {
        List<Long> ends = new ArrayList<Long>();
        synchronized (rangeLog) {
            for (String entry : rangeLog) {
                if (!entry.startsWith(path + "|")) {
                    continue;
                }
                String range = entry.substring(path.length() + 1);
                if (isDataRange(range)) {
                    ends.add(endOfRangeHeader(range));
                }
            }
        }
        return ends;
    }

    private static void assertNoPartFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            assertFalse("临时 .part 文件应已清理：" + f.getName(), f.getName().endsWith(".part"));
        }
    }

    private static final class RecordingListener implements MultiThreadDownloader.Listener {
        final AtomicInteger preparedCount = new AtomicInteger(0);
        volatile String preparedName;
        volatile long preparedTotal;
        volatile boolean preparedRange;
        volatile int preparedConnections;
        final AtomicInteger progressCount = new AtomicInteger(0);
        final AtomicLong maxDone = new AtomicLong(0);
        volatile long lastDone = -1;
        volatile long lastTotal = -1;
        volatile long lastSpeed = -1;

        @Override
        public void onPrepared(String fileName, long totalBytes, boolean rangeSupported, int connections) {
            preparedCount.incrementAndGet();
            preparedName = fileName;
            preparedTotal = totalBytes;
            preparedRange = rangeSupported;
            preparedConnections = connections;
        }

        @Override
        public void onProgress(long downloaded, long totalBytes, long bytesPerSecond) {
            progressCount.incrementAndGet();
            maxDone.accumulateAndGet(downloaded, Math::max);
            lastDone = downloaded;
            lastTotal = totalBytes;
            lastSpeed = bytesPerSecond;
        }
    }

    private File outDir(String name) {
        File dir = new File(tempDir, name);
        assertTrue(dir.mkdirs());
        return dir;
    }

    // ==================== 测试用例 ====================

    @Test
    public void downloadsInParallelWithRangeRequests() throws Exception {
        File dir = outDir("out-range");
        RecordingListener listener = new RecordingListener();
        MultiThreadDownloader downloader = new MultiThreadDownloader();

        MultiThreadDownloader.Result result = downloader.execute(
                new MultiThreadDownloader.Request(base + "/range.bin", dir, null, 4), listener);

        assertTrue(result.segmented);
        assertEquals(4, result.connectionsUsed);
        assertTrue(result.rangeSupported);
        assertEquals(PAYLOAD_SIZE, result.totalBytes);
        assertEquals("range.bin", result.file.getName());
        assertEquals(dir.getCanonicalFile(), result.file.getParentFile().getCanonicalFile());
        assertArrayEquals(payload, Files.readAllBytes(result.file.toPath()));
        assertNoPartFiles(dir);

        List<Long> starts = dataStarts("/range.bin");
        assertEquals("应正好发出 4 条分段数据请求（探测 bytes=0-0 不算）", 4, starts.size());
        long segment = (PAYLOAD_SIZE + 3) / 4;
        Set<Long> expectedStarts = new HashSet<Long>();
        for (int i = 0; i < 4; i++) {
            expectedStarts.add(i * segment);
        }
        assertEquals("4 条连接应从 4 个不同偏移开始", expectedStarts, new HashSet<Long>(starts));
        List<Long> ends = dataEnds("/range.bin");
        for (int i = 0; i < 4; i++) {
            assertTrue(ends.contains(Math.min((i + 1) * segment - 1, PAYLOAD_SIZE - 1)));
        }

        assertEquals(1, listener.preparedCount.get());
        assertEquals("range.bin", listener.preparedName);
        assertEquals(PAYLOAD_SIZE, listener.preparedTotal);
        assertTrue(listener.preparedRange);
        assertEquals(4, listener.preparedConnections);
        assertEquals(PAYLOAD_SIZE, listener.maxDone.get());
        assertEquals(PAYLOAD_SIZE, listener.lastDone);
        assertEquals(PAYLOAD_SIZE, listener.lastTotal);
    }

    @Test
    public void fallsBackToSingleConnectionWhenServerIgnoresRange() throws Exception {
        File dir = outDir("out-norange");
        RecordingListener listener = new RecordingListener();
        MultiThreadDownloader.Result result = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/norange.bin", dir, null, 4), listener);

        assertFalse(result.segmented);
        assertEquals(1, result.connectionsUsed);
        assertFalse("服务器忽略 Range，结果应注明未分段", result.rangeSupported);
        assertEquals(PAYLOAD_SIZE, result.totalBytes);
        assertEquals("norange.bin", result.file.getName());
        assertArrayEquals(payload, Files.readAllBytes(result.file.toPath()));
        assertEquals("不支持 Range 时不应再发数据分段请求", 0, dataStarts("/norange.bin").size());
        assertEquals(1, listener.preparedConnections);
        assertFalse(listener.preparedRange);
        assertNoPartFiles(dir);
    }

    @Test
    public void followsRedirectsStoresCookiesAndUsesContentDispositionFilename() throws Exception {
        File dir = outDir("out-redirect");
        MultiThreadDownloader.Result result = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/redirect", dir, null, 2), null);

        assertEquals("测试文件.txt", result.file.getName());
        assertEquals(base + "/files/report.bin", result.finalUrl);
        assertTrue(result.segmented);
        assertEquals(2, result.connectionsUsed);
        assertArrayEquals(payload, Files.readAllBytes(result.file.toPath()));
        // 探测 + 2 条分段数据，每次都被 302 到最终文件；只有带上 Cookie 才能拿到 200/206
        assertTrue("应经过跳转访问到最终文件", fileRequests.get() >= 3);
        assertEquals(2, dataStarts("/files/report.bin").size());
        assertNoPartFiles(dir);
    }

    @Test
    public void retriesTransient503AndCompletes() throws Exception {
        File dir = outDir("out-flaky");
        MultiThreadDownloader.Result result = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/flaky.bin", dir, null, 4), null);

        assertEquals(1, flaky503Count.get());
        assertTrue(result.segmented);
        assertEquals(4, result.connectionsUsed);
        assertArrayEquals(payload, Files.readAllBytes(result.file.toPath()));
        assertTrue("失败的那一段应重试（4 条正常 + 1 次重试）", dataStarts("/flaky.bin").size() >= 5);
        assertNoPartFiles(dir);
    }

    @Test
    public void resumesInterruptedSegmentFromPosition() throws Exception {
        File dir = outDir("out-resume");
        MultiThreadDownloader.Result result = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/resume.bin", dir, null, 4), null);

        assertTrue("模拟断线分支应被触发", resumeDropped.get());
        assertTrue(result.segmented);
        assertEquals(4, result.connectionsUsed);
        assertArrayEquals("断线续传后文件内容必须与源文件逐字节一致", payload,
                Files.readAllBytes(result.file.toPath()));
        List<Long> starts = dataStarts("/resume.bin");
        assertTrue("首段应从 0 开始", starts.contains(0L));
        assertTrue("断线后应从已写入位置 " + RESUME_CUT + " 续传，实际=" + starts,
                starts.contains((long) RESUME_CUT));
        assertEquals(5, starts.size());
        assertEquals(PAYLOAD_SIZE, result.totalBytes);
        assertNoPartFiles(dir);
    }

    @Test
    public void cancelStopsAllConnectionsAndCleansTemporaryFiles() throws Exception {
        final File dir = outDir("out-cancel");
        final MultiThreadDownloader downloader = new MultiThreadDownloader();
        final CountDownLatch progressSeen = new CountDownLatch(1);
        final AtomicReference<Throwable> error = new AtomicReference<Throwable>();
        MultiThreadDownloader.Listener listener = new MultiThreadDownloader.Listener() {
            @Override
            public void onPrepared(String fileName, long totalBytes, boolean rangeSupported, int connections) {
            }

            @Override
            public void onProgress(long downloaded, long totalBytes, long bytesPerSecond) {
                if (downloaded > 0) {
                    progressSeen.countDown();
                }
            }
        };
        Thread runner = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    downloader.execute(new MultiThreadDownloader.Request(base + "/slow.bin", dir, null, 4), listener);
                    error.set(new AssertionError("取消后不应正常返回"));
                } catch (Throwable t) {
                    error.set(t);
                }
            }
        }, "test-downloader-runner");
        runner.start();
        assertTrue("下载应在 8 秒内开始传输并产生进度", progressSeen.await(8, TimeUnit.SECONDS));
        downloader.cancel();
        runner.join(8000);
        assertFalse("取消后下载线程应及时退出", runner.isAlive());
        assertTrue("应抛出 CancelledException，实际：" + error.get(),
                error.get() instanceof MultiThreadDownloader.CancelledException);
        assertNoPartFiles(dir);
        File[] left = dir.listFiles();
        assertNotNull(left);
        assertEquals("取消后不应残留未完成的文件", 0, left.length);
    }

    @Test
    public void pauseKeepsPartAndCheckpointThenResumeContinuesToCompletion() throws Exception {
        File dir = outDir("out-pause");
        File part = new File(dir, ".wsdl-pause.part");
        File ckpt = new File(dir, "pause.ckpt.json");
        final MultiThreadDownloader first = new MultiThreadDownloader();
        final CountDownLatch progressSeen = new CountDownLatch(1);
        final AtomicReference<Throwable> firstError = new AtomicReference<Throwable>();
        Thread runner = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    first.execute(new MultiThreadDownloader.Request(base + "/slow.bin", dir, "paused.bin", 4,
                            null, null, null, part, ckpt), new MultiThreadDownloader.Listener() {
                        @Override
                        public void onPrepared(String fileName, long totalBytes, boolean rangeSupported, int connections) {
                        }

                        @Override
                        public void onProgress(long downloaded, long totalBytes, long bytesPerSecond) {
                            if (downloaded > 0) {
                                progressSeen.countDown();
                            }
                        }
                    });
                    firstError.set(new AssertionError("暂停后不应正常返回"));
                } catch (Throwable t) {
                    firstError.set(t);
                }
            }
        }, "test-pause-runner");
        runner.start();
        assertTrue("下载应在 8 秒内产生进度", progressSeen.await(8, TimeUnit.SECONDS));
        first.pause();
        runner.join(8000);
        assertFalse("暂停后下载线程应及时退出", runner.isAlive());
        assertTrue("应抛出 PausedException，实际：" + firstError.get(),
                firstError.get() instanceof MultiThreadDownloader.PausedException);
        // 分段下载会先 setLength(total) 预分配 .part，所以长度应等于总大小；是否续传由断点表决定。
        assertTrue(".part 应保留且长度等于总大小（预分配）",
                part.isFile() && part.length() == PAYLOAD_SIZE);
        DownloadCheckpoint ck = DownloadCheckpoint.load(ckpt, base + "/slow.bin", PAYLOAD_SIZE, 4);
        assertNotNull("暂停后应保留可读的断点文件", ck);
        long savedDone = ck.totalDone();
        assertTrue("断点进度应大于 0", savedDone > 0);
        assertTrue("断点进度应小于总大小", savedDone < PAYLOAD_SIZE);
        assertFalse("目标文件不应出现", new File(dir, "paused.bin").exists());

        RecordingListener second = new RecordingListener();
        MultiThreadDownloader.Result result = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/slow.bin", dir, "paused.bin", 4,
                        null, null, null, part, ckpt), second);
        assertEquals(PAYLOAD_SIZE, result.totalBytes);
        assertTrue(result.rangeSupported);
        assertArrayEquals("续传后文件内容应与原始数据完全一致", payload,
                Files.readAllBytes(result.file.toPath()));
        assertNoPartFiles(dir);
        assertFalse("完成后断点文件应被删除", ckpt.exists());
        assertTrue("应报告过进度", second.maxDone.get() >= PAYLOAD_SIZE);
    }

    @Test
    public void rejectsHtmlPageWithHelpfulMessage() throws Exception {
        File dir = outDir("out-html");
        try {
            new MultiThreadDownloader().execute(
                    new MultiThreadDownloader.Request(base + "/page.html", dir, null, 4), null);
            fail("网页链接不应被当成文件保存");
        } catch (MultiThreadDownloader.DownloadException e) {
            assertTrue("应提示这是网页：" + e.getMessage(), e.getMessage().contains("网页"));
            assertTrue("应引导复制下载直链：" + e.getMessage(), e.getMessage().contains("直链"));
        }
        assertNoPartFiles(dir);
        assertEquals(0, dir.listFiles().length);
    }

    @Test
    public void reportsFriendly404() throws Exception {
        File dir = outDir("out-404");
        try {
            new MultiThreadDownloader().execute(
                    new MultiThreadDownloader.Request(base + "/missing", dir, null, 4), null);
            fail("404 应失败");
        } catch (MultiThreadDownloader.DownloadException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("404"));
            assertTrue(e.getMessage(), e.getMessage().contains("不存在"));
        }
        assertEquals(0, dir.listFiles().length);
    }

    @Test
    public void neverOverwritesExistingFile() throws Exception {
        File dir = outDir("out-conflict");
        File existing = new File(dir, "same.bin");
        Files.write(existing.toPath(), "old-content".getBytes(StandardCharsets.UTF_8));
        RecordingListener listener = new RecordingListener();
        MultiThreadDownloader.Result result = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/same.bin", dir, null, 2), listener);

        assertEquals("same (1).bin", result.file.getName());
        assertEquals("进度/通知里也应显示实际保存的重命名结果", "same (1).bin", listener.preparedName);
        assertEquals("old-content", new String(Files.readAllBytes(existing.toPath()), StandardCharsets.UTF_8));
        assertArrayEquals(payload, Files.readAllBytes(result.file.toPath()));
        assertNoPartFiles(dir);
    }

    @Test
    public void handlesChunkedUnknownLengthAndAddsMimeExtension() throws Exception {
        File dir = outDir("out-chunked");
        RecordingListener listener = new RecordingListener();
        MultiThreadDownloader.Result chunked = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/chunked.txt", dir, null, 4), listener);
        assertFalse(chunked.segmented);
        assertEquals(1, chunked.connectionsUsed);
        assertEquals("chunked.txt", chunked.file.getName());
        assertArrayEquals(payload, Files.readAllBytes(chunked.file.toPath()));
        assertEquals(PAYLOAD_SIZE, chunked.totalBytes);

        MultiThreadDownloader.Result noext = new MultiThreadDownloader().execute(
                new MultiThreadDownloader.Request(base + "/noext", dir, null, 1), null);
        assertEquals("noext.pdf", noext.file.getName());
        assertFalse(noext.segmented);
        assertEquals(1, noext.connectionsUsed);
        assertTrue("单线程时即使服务器支持 Range 也不分段", noext.rangeSupported);
        assertArrayEquals(payload, Files.readAllBytes(noext.file.toPath()));
        assertEquals("线程数为 1 时不应发出分段数据请求", 0, dataStarts("/noext").size());
        assertNoPartFiles(dir);
    }

    // ==================== 极简 HTTP/1.1 测试服务器（仅 GET、Connection: close） ====================

    private static final class MiniHttpServer {

        interface Handler {
            void handle(Exchange ex) throws Exception;
        }

        static final class Exchange {
            final String path;
            final Map<String, String> headers;
            final OutputStream out;
            final Socket socket;

            Exchange(String path, Map<String, String> headers, OutputStream out, Socket socket) {
                this.path = path;
                this.headers = headers;
                this.out = out;
                this.socket = socket;
            }

            OutputStream startFixed(int code, String reason, long contentLength,
                                    Map<String, String> extra) throws IOException {
                StringBuilder sb = new StringBuilder();
                sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
                sb.append("Connection: close\r\n");
                sb.append("Content-Length: ").append(contentLength).append("\r\n");
                appendHeaders(sb, extra);
                sb.append("\r\n");
                out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                return out;
            }

            OutputStream startChunked(int code, String reason, Map<String, String> extra) throws IOException {
                StringBuilder sb = new StringBuilder();
                sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
                sb.append("Connection: close\r\n");
                sb.append("Transfer-Encoding: chunked\r\n");
                appendHeaders(sb, extra);
                sb.append("\r\n");
                out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                return out;
            }

            static void writeChunk(OutputStream out, byte[] data, int off, int len) throws IOException {
                out.write((Integer.toHexString(len) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
                out.write(data, off, len);
                out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }

            static void endChunked(OutputStream out) throws IOException {
                out.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }

            private static void appendHeaders(StringBuilder sb, Map<String, String> extra) {
                if (extra == null) {
                    return;
                }
                for (Map.Entry<String, String> e : extra.entrySet()) {
                    sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }

            void close() {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }

        private final Handler handler;
        private ServerSocket serverSocket;
        private ExecutorService pool;
        private Thread acceptThread;
        private volatile boolean running;
        private final List<Socket> liveSockets = Collections.synchronizedList(new ArrayList<Socket>());

        MiniHttpServer(Handler handler) {
            this.handler = handler;
        }

        void start() throws IOException {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 64);
            pool = Executors.newFixedThreadPool(32);
            running = true;
            acceptThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (running) {
                        try {
                            final Socket socket = serverSocket.accept();
                            liveSockets.add(socket);
                            pool.execute(new Runnable() {
                                @Override
                                public void run() {
                                    serve(socket);
                                }
                            });
                        } catch (IOException e) {
                            if (running) {
                                // accept 异常（非 stop）时继续监听
                            }
                        } catch (RuntimeException e) {
                            if (!running) {
                                break;
                            }
                        }
                    }
                }
            }, "mini-http-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        }

        int getPort() {
            return serverSocket.getLocalPort();
        }

        private void serve(Socket socket) {
            InputStream in = null;
            try {
                socket.setSoTimeout(15000);
                socket.setTcpNoDelay(true);
                in = socket.getInputStream();
                byte[] head = readHead(in);
                if (head == null) {
                    return;
                }
                String text = new String(head, StandardCharsets.ISO_8859_1);
                String[] lines = text.split("\r\n");
                if (lines.length == 0) {
                    return;
                }
                String[] parts = lines[0].split(" ");
                if (parts.length < 2) {
                    return;
                }
                String target = parts[1];
                int q = target.indexOf('?');
                if (q >= 0) {
                    target = target.substring(0, q);
                }
                String path;
                try {
                    path = URLDecoder.decode(target, "UTF-8");
                } catch (Exception e) {
                    path = target;
                }
                Map<String, String> headers = new HashMap<String, String>();
                for (int i = 1; i < lines.length; i++) {
                    int colon = lines[i].indexOf(':');
                    if (colon > 0) {
                        headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                                lines[i].substring(colon + 1).trim());
                    }
                }
                Exchange ex = new Exchange(path, headers, socket.getOutputStream(), socket);
                handler.handle(ex);
            } catch (Throwable ignored) {
                // 客户端提前断开 / 取消时会产生各种 IOException，属测试预期
            } finally {
                liveSockets.remove(socket);
                if (in != null) {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                    }
                }
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }

        private static byte[] readHead(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int matched = 0;
            int b;
            while ((b = in.read()) != -1) {
                buf.write(b);
                if (b == '\r') {
                    matched = (matched == 0 || matched == 2) ? matched + 1 : 1;
                } else if (b == '\n') {
                    matched = (matched == 1 || matched == 3) ? matched + 1 : 0;
                } else {
                    matched = 0;
                }
                if (matched == 4 || buf.size() > 32768) {
                    break;
                }
            }
            return buf.size() == 0 ? null : buf.toByteArray();
        }

        void stop() {
            running = false;
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            synchronized (liveSockets) {
                for (Socket s : liveSockets) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
                liveSockets.clear();
            }
            if (pool != null) {
                pool.shutdownNow();
                try {
                    pool.awaitTermination(2, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
