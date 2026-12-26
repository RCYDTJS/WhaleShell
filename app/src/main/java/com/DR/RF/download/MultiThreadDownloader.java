package com.DR.RF.download;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLException;

/**
 * 通用文件下载引擎（纯 Java，不依赖 Android，可在 JVM 上直接单测）。
 *
 * <p>能力：</p>
 * <ol>
 *   <li><b>多线程分段</b>：探测到服务器支持 HTTP Range 且文件 ≥ 1MB 时，按用户选择的线程数
 *       （1–8，默认 4）把文件切成多段，每条连接用 Range 并行下载并写入同一 .part 文件；</li>
 *   <li><b>自动回退</b>：服务器不支持 Range、文件太小、只选 1 线程、大小未知（chunked）时走单连接；
 *       分段过程中不可用/出错也会自动退回单连接重下（从头开始），不会让整次下载直接失败；</li>
 *   <li><b>断点重试</b>：每条分段连接中断后从已写入的位置用 Range 续传（最多 3 次尝试，指数退避）；
 *       单连接失败也会重试（从头开始）；</li>
 *   <li><b>真实浏览器行为</b>：手动跟随 301/302/303/307/308 跳转（最多 8 次）、保存跳转链路中的
 *       Set-Cookie、支持 Content-Disposition（filename* UTF-8）文件名、浏览器 UA、可选 Referer / Cookie；</li>
 *   <li><b>安全不覆盖</b>：先写同目录隐藏 .part 临时文件，完成后原子改名；目标已存在自动用
 *       {@code name (1).ext}，不覆盖用户已有文件；取消/失败会清理临时文件；</li>
 *   <li><b>拒绝网页</b>：链接返回 text/html（网盘分享页、网站页面）时明确报错，引导用浏览器复制直链；</li>
 *   <li><b>可取消</b>：cancel() 会断开所有活动连接，线程安全；取消抛出 {@link CancelledException}。</li>
 * </ol>
 *
 * <p>暂不支持：需要登录/验证码/提取码的分享页、跨进程断点续传、暂停后再继续（同一次任务内的断线续传支持）。</p>
 */
public final class MultiThreadDownloader {

    /** 小于 1MB 不分段（多开连接收益小、反而更慢） */
    public static final int MIN_SEGMENTED_SIZE = 1024 * 1024;
    /** 每段至少约 256KB，避免切出很多很小的分段 */
    public static final int MIN_SEGMENT_SIZE = 256 * 1024;

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 20000;
    private static final int MAX_REDIRECTS = 8;
    private static final int MAX_ATTEMPTS = 3;
    private static final int RETRY_BASE_DELAY_MS = 350;
    private static final int BUFFER_SIZE = 64 * 1024;

    public static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/120.0.0.0 Mobile Safari/537.36";

    // ==================== 公开数据结构 ====================

    /** 一次下载请求。fileName 可为空（自动识别）；referer/cookie/userAgent 可为空（可选高级项）。 */
    public static final class Request {
        public final String url;
        public final File targetDir;
        public final String fileName;
        public final int threads;
        public final String referer;
        public final String cookie;
        public final String userAgent;
        /** 可选：由 DownloadCenter 指定的固定 .part 文件；为空则本次自动生成。 */
        public final File partFile;
        /** 可选：分段断点 JSON 文件；为空则不做跨运行断点续传。 */
        public final File checkpointFile;

        public Request(String url, File targetDir, String fileName, int threads) {
            this(url, targetDir, fileName, threads, null, null, null);
        }

        public Request(String url, File targetDir, String fileName, int threads,
                       String referer, String cookie, String userAgent) {
            this(url, targetDir, fileName, threads, referer, cookie, userAgent, null, null);
        }

        public Request(String url, File targetDir, String fileName, int threads,
                       String referer, String cookie, String userAgent,
                       File partFile, File checkpointFile) {
            this.url = url;
            this.targetDir = targetDir;
            this.fileName = fileName;
            this.threads = threads;
            this.referer = referer;
            this.cookie = cookie;
            this.userAgent = userAgent;
            this.partFile = partFile;
            this.checkpointFile = checkpointFile;
        }
    }

    /** 下载成功的结果。 */
    public static final class Result {
        /** 最终保存到指定文件夹里的文件 */
        public final File file;
        /** 文件字节数 */
        public final long totalBytes;
        /** 实际用于下载数据的连接数（单线程 = 1；分段回退后也为 1） */
        public final int connectionsUsed;
        /** 是否真正以多线程分段方式完成 */
        public final boolean segmented;
        /** 服务器是否支持 Range（探测结果；即使回退了也可能为 true） */
        public final boolean rangeSupported;
        /** 跟随跳转后的最终地址 */
        public final String finalUrl;
        public final long elapsedMs;

        Result(File file, long totalBytes, int connectionsUsed, boolean segmented,
               boolean rangeSupported, String finalUrl, long elapsedMs) {
            this.file = file;
            this.totalBytes = totalBytes;
            this.connectionsUsed = connectionsUsed;
            this.segmented = segmented;
            this.rangeSupported = rangeSupported;
            this.finalUrl = finalUrl;
            this.elapsedMs = elapsedMs;
        }
    }

    /** 进度回调；onPrepared / onProgress 会从后台线程调用（调用方自行切主线程）。 */
    public interface Listener {
        /**
         * 探测完成、准备开始传输。回退到单线程时会再次回调（connections=1、rangeSupported=false）。
         *
         * @param fileName       最终用于保存的文件名
         * @param totalBytes     总字节数；未知为 -1
         * @param rangeSupported 当前实际使用的模式是否支持 Range（回退后为 false）
         * @param connections    当前计划/实际使用的连接数
         */
        void onPrepared(String fileName, long totalBytes, boolean rangeSupported, int connections);

        /** 已下载字节数、总字节数（未知为 -1）、实时速度（字节/秒） */
        void onProgress(long downloaded, long totalBytes, long bytesPerSecond);
    }

    /** 可直接展示给用户的下载失败原因。 */
    public static class DownloadException extends Exception {
        public DownloadException(String message) {
            super(message);
        }

        public DownloadException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 用户取消下载（不是错误，界面上通常显示「已取消」）。 */
    public static final class CancelledException extends DownloadException {
        public CancelledException() {
            super("已取消下载");
        }
    }

    /** 用户暂停：不是错误；保留 .part 与断点表，等待稍后继续。 */
    public static final class PausedException extends DownloadException {
        public PausedException() {
            super("已暂停下载");
        }
    }

    /** 非 2xx 的 HTTP 响应；带状态码，5xx / 408 / 429 可重试。 */
    public static final class HttpStatusException extends DownloadException {
        public final int statusCode;

        HttpStatusException(int statusCode) {
            super(DownloadUtils.friendlyHttpMessage(statusCode));
            this.statusCode = statusCode;
        }

        boolean retryable() {
            return statusCode == 408 || statusCode == 429 || (statusCode >= 500 && statusCode <= 599);
        }
    }

    // ==================== 运行状态 ====================

    private volatile boolean cancelled;
    private volatile boolean paused;
    private volatile boolean checkpointRunning;
    private volatile Thread checkpointThread;
    private volatile DownloadCheckpoint activeCheckpoint;
    private final List<HttpURLConnection> activeConnections =
            Collections.synchronizedList(new ArrayList<HttpURLConnection>());
    /** host -> (cookie 名 -> 值)：保存跳转/响应里的 Set-Cookie，后续请求按 host 回传 */
    private final Map<String, Map<String, String>> cookieJar = new ConcurrentHashMap<String, Map<String, String>>();
    private final AtomicLong downloaded = new AtomicLong(0);

    private volatile long totalBytes = -1;
    private volatile long probeTotal = -1;
    private volatile long bytesPerSecond;
    private volatile boolean meterRunning;
    private volatile Thread meterThread;

    private String userAgent = DEFAULT_USER_AGENT;
    private String referer;
    private String userCookie;

    private int requestedThreads = DownloadUtils.DEFAULT_THREADS;
    private int connectionsUsed = 1;
    private boolean segmented;
    private String resolvedFileName;

    public MultiThreadDownloader() {
    }

    /** 取消下载：设置取消标志并断开所有活动连接（可从任意线程调用）。 */
    public void cancel() {
        cancelled = true;
        disconnectAll();
    }

    /** 暂停下载：保留已下载的临时文件与断点表，可从任意线程调用。 */
    public void pause() {
        paused = true;
        disconnectAll();
    }

    private void disconnectAll() {
        List<HttpURLConnection> snapshot;
        synchronized (activeConnections) {
            snapshot = new ArrayList<HttpURLConnection>(activeConnections);
        }
        for (HttpURLConnection connection : snapshot) {
            try {
                connection.disconnect();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 执行下载（阻塞直到完成/失败/取消）。
     *
     * @throws CancelledException 用户取消
     * @throws DownloadException  失败；message 是给用户看的中文说明
     */
    public Result execute(Request request, Listener listener) throws DownloadException {
        try {
            return run(request, listener);
        } catch (CancelledException e) {
            throw e;
        } catch (PausedException e) {
            throw e;
        } catch (DownloadException e) {
            throw e;
        } catch (IOException e) {
            if (paused) {
                throw new PausedException();
            }
            if (cancelled) {
                throw new CancelledException();
            }
            throw new DownloadException(describeIo(e), e);
        } catch (RuntimeException e) {
            if (paused) {
                throw new PausedException();
            }
            if (cancelled) {
                throw new CancelledException();
            }
            String msg = e.getMessage();
            throw new DownloadException("下载失败：" + (msg == null || msg.trim().isEmpty()
                    ? e.getClass().getSimpleName() : msg), e);
        }
    }

    // ==================== 主流程 ====================

    private Result run(Request request, Listener listener) throws IOException, DownloadException {
        long startedAt = System.currentTimeMillis();
        if (request == null) {
            throw new DownloadException("下载参数为空");
        }
        File dir = request.targetDir;
        if (dir == null) {
            throw new DownloadException("未指定保存文件夹，请选择要保存到的文件夹");
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw new DownloadException("无法创建保存文件夹：\n" + dir.getAbsolutePath()
                    + "\n请检查存储权限，或换一个已存在的文件夹。");
        }
        if (!dir.isDirectory()) {
            throw new DownloadException("保存位置不是文件夹：\n" + dir.getAbsolutePath());
        }
        String url = DownloadUtils.extractUrl(request.url);
        if (url == null) {
            throw new DownloadException("请输入有效的 http/https 下载链接");
        }
        userAgent = trimToNull(request.userAgent) == null ? DEFAULT_USER_AGENT : request.userAgent.trim();
        referer = trimToNull(request.referer);
        userCookie = trimToNull(request.cookie);
        requestedThreads = DownloadUtils.normalizeThreads(request.threads);
        checkCancelled();

        Probe probe = probeWithRetry(url);
        if (probe.total > 0) {
            long usable = dir.getUsableSpace();
            if (usable > 0 && probe.total > usable) {
                throw new DownloadException("存储空间不足：需要 " + DownloadUtils.formatBytes(probe.total)
                        + "，可用 " + DownloadUtils.formatBytes(usable) + "。\n请清理空间或换一个文件夹。");
            }
        }
        String fileName = DownloadUtils.resolveFileName(request.fileName, probe.contentDisposition,
                probe.finalUrl, probe.contentType);
        if (fileName == null) {
            throw new DownloadException("无法识别文件名，请在「文件名（可选）」里手动填写");
        }
        // 先按「不覆盖已有文件」的规则定下最终名字：进度/通知里显示的就是实际会保存的名字
        // （例如已有 多线程测试.bin 时会显示并保存为 多线程测试 (1).bin）。
        File plannedDestination = DownloadUtils.uniqueFile(dir, fileName);
        String displayName = plannedDestination.getName();
        resolvedFileName = displayName;
        probeTotal = probe.total;
        totalBytes = probe.total;

        boolean canSegment = probe.rangeSupported && probe.total >= MIN_SEGMENTED_SIZE && requestedThreads > 1;
        int plannedConnections = canSegment ? computeConnections(probe.total, requestedThreads) : 1;
        segmented = canSegment && plannedConnections > 1;
        connectionsUsed = segmented ? plannedConnections : 1;

        final File partFile = request.partFile != null ? request.partFile : new File(dir, ".wsdl-"
                + Long.toHexString(System.nanoTime()) + "-"
                + Integer.toHexString(System.identityHashCode(this)) + ".part");
        final File checkpointFile = request.checkpointFile;
        DownloadCheckpoint checkpoint = null;
        if (segmented) {
            if (checkpointFile != null) {
                checkpoint = DownloadCheckpoint.load(checkpointFile, url, probe.total, plannedConnections);
                if (checkpoint != null
                        && (partFile == null || !partFile.isFile() || partFile.length() != probe.total)) {
                    checkpoint = null;
                }
            }
            if (checkpoint == null) {
                cleanup(partFile);
                DownloadCheckpoint.delete(checkpointFile);
                checkpoint = new DownloadCheckpoint(url, probe.total, plannedConnections);
            }
            activeCheckpoint = checkpoint;
            downloaded.set(checkpoint.totalDone());
        } else {
            downloaded.set(0);
        }
        boolean success = false;
        boolean keepPartial = false;
        try {
            notifyPrepared(listener, displayName, probe.total, segmented, connectionsUsed);
            startMeter(listener);
            if (segmented) {
                final DownloadCheckpoint cp = checkpoint;
                if (checkpointFile != null) {
                    startCheckpointSaver(checkpointFile, cp);
                }
                try {
                    downloadSegmented(url, partFile, probe.total, plannedConnections, cp);
                } catch (PausedException pe) {
                    throw pe;
                } catch (CancelledException ce) {
                    throw ce;
                } catch (DownloadException de) {
                    if (paused) {
                        throw new PausedException();
                    }
                    if (cancelled) {
                        throw new CancelledException();
                    }
                    // 分段失败：清理后回退单连接从头下载，避免整次下载失败
                    cleanup(partFile);
                    DownloadCheckpoint.delete(checkpointFile);
                    activeCheckpoint = null;
                    downloaded.set(0);
                    bytesPerSecond = 0;
                    totalBytes = probe.total;
                    segmented = false;
                    connectionsUsed = 1;
                    notifyPrepared(listener, displayName, probe.total, false, 1);
                    downloadSimple(url, partFile, listener);
                } catch (IOException ioe) {
                    if (paused) {
                        throw new PausedException();
                    }
                    if (cancelled) {
                        throw new CancelledException();
                    }
                    cleanup(partFile);
                    DownloadCheckpoint.delete(checkpointFile);
                    activeCheckpoint = null;
                    downloaded.set(0);
                    bytesPerSecond = 0;
                    totalBytes = probe.total;
                    segmented = false;
                    connectionsUsed = 1;
                    notifyPrepared(listener, displayName, probe.total, false, 1);
                    downloadSimple(url, partFile, listener);
                } finally {
                    stopCheckpointSaver();
                }
            } else {
                downloadSimple(url, partFile, listener);
            }
            checkCancelled();
            checkPaused();

            long size = partFile.exists() ? partFile.length() : -1;
            if (size < 0) {
                throw new DownloadException("下载失败：没有生成临时文件");
            }
            long expected = totalBytes;
            if (expected > 0 && size != expected) {
                throw new DownloadException("下载不完整（" + DownloadUtils.formatBytes(size) + " / "
                        + DownloadUtils.formatBytes(expected) + "），请重试");
            }
            if (expected <= 0) {
                totalBytes = size;
            }
            // 完成前再确认一次重名（下载期间可能有人新建了同名文件），始终不覆盖已有文件
            File destination = plannedDestination.exists()
                    ? DownloadUtils.uniqueFile(dir, fileName) : plannedDestination;
            boolean moved = partFile.renameTo(destination);
            if (!moved) {
                boolean copied = copyFile(partFile, destination);
                if (!copied) {
                    if (destination.exists()) {
                        destination.delete();
                    }
                    throw new DownloadException("无法保存文件到：\n" + destination.getAbsolutePath()
                            + "\n请检查存储权限或可用空间。");
                }
                cleanup(partFile);
            }
            success = true;
            DownloadCheckpoint.delete(checkpointFile);
            activeCheckpoint = null;
            downloaded.set(size);
            totalBytes = size;
            stopMeter();
            bytesPerSecond = 0;
            notifyProgress(listener, size, size, 0);
            return new Result(destination, size, connectionsUsed, segmented, probe.rangeSupported,
                    probe.finalUrl, Math.max(0, System.currentTimeMillis() - startedAt));
        } finally {
            stopMeter();
            stopCheckpointSaver();
            if (paused) {
                keepPartial = true;
                if (activeCheckpoint != null && checkpointFile != null) {
                    activeCheckpoint.save(checkpointFile);
                }
            }
            if (!success && !keepPartial) {
                cleanup(partFile);
                DownloadCheckpoint.delete(checkpointFile);
            }
            activeCheckpoint = null;
        }
    }

    // ==================== 探测：大小 / 是否支持 Range / 文件名 / 是否网页 ====================

    private static final class Probe {
        String finalUrl;
        long total = -1;
        boolean rangeSupported;
        String contentType;
        String contentDisposition;
    }

    private Probe probeWithRetry(String url) throws IOException, DownloadException {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            checkCancelled();
            try {
                return probeOnce(url);
            } catch (CancelledException ce) {
                throw ce;
            } catch (HttpStatusException hse) {
                if (cancelled) {
                    throw new CancelledException();
                }
                if (!hse.retryable() || attempt >= MAX_ATTEMPTS) {
                    throw hse;
                }
            } catch (DownloadException de) {
                if (cancelled) {
                    throw new CancelledException();
                }
                throw de;
            } catch (IOException ioe) {
                if (cancelled) {
                    throw new CancelledException();
                }
                if (attempt >= MAX_ATTEMPTS) {
                    throw ioe;
                }
            }
            sleepBackoff(attempt);
        }
        throw new DownloadException("无法连接下载地址，请稍后重试");
    }

    private Probe probeOnce(String url) throws IOException, DownloadException {
        Response resp = null;
        try {
            resp = open(url, "bytes=0-0");
            int code = resp.code;
            if (code == 206) {
                String contentRange = resp.conn.getHeaderField("Content-Range");
                long start = DownloadUtils.parseContentRangeStart(contentRange);
                long total = DownloadUtils.parseContentRangeTotal(contentRange);
                if (start > 0 || total <= 0) {
                    release(resp.conn);
                    resp = null;
                    return probePlain(url);
                }
                Probe p = new Probe();
                p.finalUrl = resp.finalUrl;
                p.total = total;
                p.rangeSupported = true;
                p.contentType = resp.conn.getContentType();
                p.contentDisposition = resp.conn.getHeaderField("Content-Disposition");
                ensureNotHtml(p.contentType);
                return p;
            }
            if (code == 200) {
                Probe p = new Probe();
                p.finalUrl = resp.finalUrl;
                p.total = DownloadUtils.parseContentLength(resp.conn.getHeaderField("Content-Length"));
                p.rangeSupported = false;
                p.contentType = resp.conn.getContentType();
                p.contentDisposition = resp.conn.getHeaderField("Content-Disposition");
                ensureNotHtml(p.contentType);
                return p;
            }
            if (code == 416) {
                // 服务端对 Range: bytes=0-0 返回 416（可能是空文件或特殊实现）：改用普通 GET 再探测
                release(resp.conn);
                resp = null;
                return probePlain(url);
            }
            throw httpFailure(code);
        } finally {
            if (resp != null) {
                release(resp.conn);
            }
        }
    }

    /** 不带 Range 的普通 GET 探测（只读响应头，随即断开）。 */
    private Probe probePlain(String url) throws IOException, DownloadException {
        Response resp = null;
        try {
            resp = open(url, null);
            int code = resp.code;
            if (code == 206) {
                long total = DownloadUtils.parseContentRangeTotal(resp.conn.getHeaderField("Content-Range"));
                Probe p = new Probe();
                p.finalUrl = resp.finalUrl;
                p.total = total;
                p.rangeSupported = false;
                p.contentType = resp.conn.getContentType();
                p.contentDisposition = resp.conn.getHeaderField("Content-Disposition");
                ensureNotHtml(p.contentType);
                return p;
            }
            if (code != 200) {
                throw httpFailure(code);
            }
            Probe p = new Probe();
            p.finalUrl = resp.finalUrl;
            p.total = DownloadUtils.parseContentLength(resp.conn.getHeaderField("Content-Length"));
            p.rangeSupported = false;
            p.contentType = resp.conn.getContentType();
            p.contentDisposition = resp.conn.getHeaderField("Content-Disposition");
            ensureNotHtml(p.contentType);
            return p;
        } finally {
            if (resp != null) {
                release(resp.conn);
            }
        }
    }

    private static int computeConnections(long total, int requestedThreads) {
        long bySize = Math.max(1, total / MIN_SEGMENT_SIZE);
        int n = (int) Math.min(requestedThreads, bySize);
        return Math.max(1, n);
    }

    // ==================== 单连接下载（兜底） ====================

    private void downloadSimple(String url, File partFile, Listener listener)
            throws IOException, DownloadException {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            checkCancelled();
            checkPaused();
            Response resp = null;
            InputStream in = null;
            FileOutputStream out = null;
            try {
                totalBytes = probeTotal;
                downloaded.set(0);
                bytesPerSecond = 0;
                resp = open(url, null);
                int code = resp.code;
                long expected;
                if (code == 200) {
                    expected = DownloadUtils.parseContentLength(resp.conn.getHeaderField("Content-Length"));
                } else if (code == 206) {
                    long start = DownloadUtils.parseContentRangeStart(resp.conn.getHeaderField("Content-Range"));
                    long total = DownloadUtils.parseContentRangeTotal(resp.conn.getHeaderField("Content-Range"));
                    if (start > 0) {
                        throw new DownloadException("服务器返回了错误的分段数据，请重试");
                    }
                    expected = total;
                } else {
                    throw httpFailure(code);
                }
                if (expected < 0 && probeTotal >= 0) {
                    expected = probeTotal;
                }
                totalBytes = expected;
                ensureNotHtml(resp.conn.getContentType());
                in = resp.conn.getInputStream();
                out = new FileOutputStream(partFile, false);
                byte[] buffer = new byte[BUFFER_SIZE];
                long written = 0;
                int n;
                while ((n = in.read(buffer)) != -1) {
                    checkCancelled();
                    checkPaused();
                    out.write(buffer, 0, n);
                    written += n;
                    downloaded.set(written);
                }
                out.flush();
                if (expected >= 0 && written != expected) {
                    throw new IOException("下载不完整：已收到 " + written + " / " + expected + " 字节");
                }
                totalBytes = written;
                return;
            } catch (PausedException pe) {
                throw pe;
            } catch (CancelledException ce) {
                throw ce;
            } catch (HttpStatusException hse) {
                if (paused) {
                    throw new PausedException();
                }
                if (cancelled) {
                    throw new CancelledException();
                }
                if (attempt >= MAX_ATTEMPTS || !hse.retryable()) {
                    throw hse;
                }
            } catch (DownloadException de) {
                if (paused) {
                    throw new PausedException();
                }
                if (cancelled) {
                    throw new CancelledException();
                }
                throw de;
            } catch (IOException ioe) {
                if (paused) {
                    throw new PausedException();
                }
                if (cancelled) {
                    throw new CancelledException();
                }
                if (attempt >= MAX_ATTEMPTS) {
                    throw ioe;
                }
            } finally {
                closeQuietly(out);
                closeQuietly(in);
                if (resp != null) {
                    release(resp.conn);
                }
            }
            cleanup(partFile);
            sleepBackoff(attempt);
        }
        throw new DownloadException("下载失败，请稍后重试");
    }

    // ==================== 多线程分段下载 ====================

    private void downloadSegmented(String url, File partFile, long total, int connections,
                                   DownloadCheckpoint checkpoint)
            throws IOException, DownloadException {
        if (checkpoint.isComplete()) {
            downloaded.set(total);
            return;
        }
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(partFile, "rw");
            raf.setLength(total);
        } finally {
            closeQuietly(raf);
        }
        long segmentSize = (total + connections - 1) / connections;
        final List<Thread> threads = new ArrayList<Thread>();
        final List<Throwable> errors = Collections.synchronizedList(new ArrayList<Throwable>());
        final long fileTotal = total;
        for (int i = 0; i < connections; i++) {
            final long start = (long) i * segmentSize;
            if (start >= fileTotal) {
                break;
            }
            final long end = Math.min(start + segmentSize - 1, fileTotal - 1);
            final int index = i;
            final long already = checkpoint.getDone(index);
            if (already >= end - start + 1) {
                continue;
            }
            final String targetUrl = url;
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        downloadRange(targetUrl, partFile, start, end, fileTotal, index, checkpoint);
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                }
            }, "wsdl-seg-" + index);
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }
        boolean interrupted = false;
        for (Thread thread : threads) {
            for (;;) {
                try {
                    thread.join();
                    break;
                } catch (InterruptedException e) {
                    // 被外部中断视为取消：断开连接并继续等线程退出，确保 part 文件不再被写入
                    interrupted = true;
                    cancel();
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            throw new CancelledException();
        }
        checkCancelled();
        checkPaused();
        if (!errors.isEmpty()) {
            Throwable first = errors.get(0);
            for (Throwable t : errors) {
                if (t instanceof PausedException) {
                    throw new PausedException();
                }
                if (t instanceof CancelledException) {
                    throw new CancelledException();
                }
                if (t instanceof DownloadException) {
                    first = t;
                    break;
                }
            }
            if (first instanceof DownloadException) {
                throw (DownloadException) first;
            }
            if (first instanceof IOException) {
                throw (IOException) first;
            }
            String msg = first.getMessage();
            throw new DownloadException("分段下载失败：" + (msg == null ? first.getClass().getSimpleName() : msg));
        }
        if (downloaded.get() != total) {
            throw new DownloadException("下载不完整，请重试");
        }
    }

    /**
     * 下载一个字节区间 [start, end]。连接中断时从已成功写入的位置用 Range 续传；
     * 每次都校验 Content-Range 的起点，防止服务端返回错位数据造成文件损坏。
     */
    private void downloadRange(String url, File partFile, long start, long end, long expectedTotal)
            throws IOException, DownloadException {
        downloadRange(url, partFile, start, end, expectedTotal, 0, null);
    }

    private void downloadRange(String url, File partFile, long start, long end, long expectedTotal,
                               int index, DownloadCheckpoint checkpoint)
            throws IOException, DownloadException {
        long position = start + (checkpoint == null ? 0 : checkpoint.getDone(index));
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            checkCancelled();
            checkPaused();
            Response resp = null;
            InputStream in = null;
            RandomAccessFile raf = null;
            try {
                resp = open(url, "bytes=" + position + "-" + end);
                int code = resp.code;
                if (code != 206) {
                    if (code == 200) {
                        throw new DownloadException("服务器未按分段方式返回数据");
                    }
                    throw httpFailure(code);
                }
                String contentRange = resp.conn.getHeaderField("Content-Range");
                long rangeStart = DownloadUtils.parseContentRangeStart(contentRange);
                long rangeTotal = DownloadUtils.parseContentRangeTotal(contentRange);
                if (rangeStart >= 0 && rangeStart != position) {
                    throw new DownloadException("服务器返回的分段位置不正确，请重试");
                }
                if (rangeTotal > 0 && rangeTotal != expectedTotal) {
                    throw new DownloadException("文件大小在下载过程中发生了变化，请重试");
                }
                in = resp.conn.getInputStream();
                raf = new RandomAccessFile(partFile, "rw");
                raf.seek(position);
                byte[] buffer = new byte[BUFFER_SIZE];
                int n;
                while (position <= end && (n = in.read(buffer)) != -1) {
                    checkCancelled();
                    checkPaused();
                    int allowed = (int) Math.min(n, end - position + 1);
                    raf.write(buffer, 0, allowed);
                    position += allowed;
                    downloaded.addAndGet(allowed);
                    if (checkpoint != null) {
                        checkpoint.setDone(index, position - start);
                    }
                }
                if (position <= end) {
                    throw new IOException("连接提前结束");
                }
                return;
            } catch (PausedException pe) {
                throw pe;
            } catch (CancelledException ce) {
                throw ce;
            } catch (HttpStatusException hse) {
                if (paused) {
                    throw new PausedException();
                }
                if (cancelled) {
                    throw new CancelledException();
                }
                if (attempt >= MAX_ATTEMPTS || !hse.retryable()) {
                    throw hse;
                }
            } catch (DownloadException de) {
                if (paused) {
                    throw new PausedException();
                }
                if (cancelled) {
                    throw new CancelledException();
                }
                throw de;
            } catch (IOException ioe) {
                if (paused) {
                    throw new PausedException();
                }
                if (cancelled) {
                    throw new CancelledException();
                }
                if (attempt >= MAX_ATTEMPTS) {
                    throw ioe;
                }
            } finally {
                closeQuietly(raf);
                closeQuietly(in);
                if (resp != null) {
                    release(resp.conn);
                }
            }
            sleepBackoff(attempt);
        }
        throw new IOException("分段下载失败");
    }

    // ==================== HTTP：手动跳转 / Cookie / 连接管理 ====================

    private static final class Response {
        final HttpURLConnection conn;
        final String finalUrl;
        final int code;

        Response(HttpURLConnection conn, String finalUrl, int code) {
            this.conn = conn;
            this.finalUrl = finalUrl;
            this.code = code;
        }
    }

    private Response open(String initialUrl, String rangeHeader) throws IOException, DownloadException {
        String current = initialUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkCancelled();
            checkPaused();
            HttpURLConnection connection = createConnection(current);
            if (rangeHeader != null) {
                connection.setRequestProperty("Range", rangeHeader);
            }
            int code;
            try {
                code = connection.getResponseCode();
            } catch (IOException e) {
                release(connection);
                throw e;
            }
            storeCookies(current, connection);
            if (isRedirect(code)) {
                String location = connection.getHeaderField("Location");
                release(connection);
                if (location == null || location.trim().isEmpty()) {
                    throw new DownloadException("服务器返回了跳转（HTTP " + code + "）但没有给出新地址");
                }
                String next;
                try {
                    next = new URL(new URL(current), location.trim()).toString();
                } catch (MalformedURLException e) {
                    throw new DownloadException("服务器返回的跳转地址无效，无法下载");
                }
                if (!DownloadUtils.isHttpUrl(next)) {
                    throw new DownloadException("服务器跳转到了不支持的地址（仅支持 http/https）");
                }
                current = next;
                continue;
            }
            return new Response(connection, current, code);
        }
        throw new DownloadException("跳转次数过多（超过 " + MAX_REDIRECTS + " 次），可能存在循环跳转");
    }

    private HttpURLConnection createConnection(String url) throws IOException {
        URL u = new URL(url);
        String protocol = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.ROOT);
        if (!"http".equals(protocol) && !"https".equals(protocol)) {
            throw new IOException("仅支持 http/https 链接");
        }
        HttpURLConnection connection = (HttpURLConnection) u.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "*/*");
        connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Cache-Control", "no-cache");
        connection.setRequestProperty("User-Agent", userAgent == null ? DEFAULT_USER_AGENT : userAgent);
        if (referer != null) {
            connection.setRequestProperty("Referer", referer);
        }
        String cookie = buildCookieHeader(url);
        if (cookie != null && !cookie.isEmpty()) {
            connection.setRequestProperty("Cookie", cookie);
        }
        activeConnections.add(connection);
        return connection;
    }

    private void release(HttpURLConnection connection) {
        if (connection == null) {
            return;
        }
        activeConnections.remove(connection);
        try {
            connection.disconnect();
        } catch (Exception ignored) {
        }
    }

    private static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static String hostOf(String url) {
        try {
            String host = new URL(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private String buildCookieHeader(String url) {
        String host = hostOf(url);
        StringBuilder sb = new StringBuilder();
        if (!host.isEmpty()) {
            Map<String, String> jar = cookieJar.get(host);
            if (jar != null) {
                synchronized (jar) {
                    for (Map.Entry<String, String> e : jar.entrySet()) {
                        if (sb.length() > 0) {
                            sb.append("; ");
                        }
                        sb.append(e.getKey()).append('=').append(e.getValue());
                    }
                }
            }
        }
        if (userCookie != null) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(userCookie);
        }
        return sb.toString();
    }

    private void storeCookies(String url, HttpURLConnection connection) {
        String host = hostOf(url);
        if (host.isEmpty()) {
            return;
        }
        for (int i = 0; i < 200; i++) {
            String key = connection.getHeaderFieldKey(i);
            if (i > 0 && key == null) {
                break;
            }
            if (key == null || !"Set-Cookie".equalsIgnoreCase(key)) {
                continue;
            }
            String value = connection.getHeaderField(i);
            if (value == null) {
                continue;
            }
            int semi = value.indexOf(';');
            String nv = semi >= 0 ? value.substring(0, semi) : value;
            int eq = nv.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = nv.substring(0, eq).trim();
            String val = nv.substring(eq + 1).trim();
            if (name.isEmpty()) {
                continue;
            }
            Map<String, String> jar = cookieJar.get(host);
            if (jar == null) {
                jar = Collections.synchronizedMap(new HashMap<String, String>());
                cookieJar.put(host, jar);
            }
            jar.put(name, val);
        }
    }

    // ==================== 速度统计 / 回调 ====================

    private void startMeter(final Listener listener) {
        stopMeter();
        meterRunning = true;
        final Thread meter = new Thread(new Runnable() {
            @Override
            public void run() {
                long lastBytes = downloaded.get();
                long lastTime = System.currentTimeMillis();
                while (meterRunning) {
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (!meterRunning) {
                        break;
                    }
                    long now = System.currentTimeMillis();
                    long bytes = downloaded.get();
                    long elapsed = Math.max(1, now - lastTime);
                    long speed = Math.max(0, (bytes - lastBytes) * 1000 / elapsed);
                    bytesPerSecond = speed;
                    lastBytes = bytes;
                    lastTime = now;
                    notifyProgress(listener, bytes, totalBytes, speed);
                }
            }
        }, "wsdl-meter");
        meter.setDaemon(true);
        meterThread = meter;
        meter.start();
    }

    private void stopMeter() {
        meterRunning = false;
        Thread meter = meterThread;
        meterThread = null;
        if (meter != null) {
            meter.interrupt();
            try {
                meter.join(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        bytesPerSecond = 0;
    }

    private static void notifyPrepared(Listener listener, String fileName, long total,
                                      boolean rangeSupported, int connections) {
        if (listener == null) {
            return;
        }
        try {
            listener.onPrepared(fileName, total, rangeSupported, connections);
        } catch (RuntimeException ignored) {
        }
    }

    private static void notifyProgress(Listener listener, long done, long total, long speed) {
        if (listener == null) {
            return;
        }
        try {
            listener.onProgress(done, total, speed);
        } catch (RuntimeException ignored) {
        }
    }

    // ==================== 小工具 ====================

    private void checkCancelled() throws CancelledException {
        if (cancelled || Thread.currentThread().isInterrupted()) {
            cancelled = true;
            throw new CancelledException();
        }
    }

    private void checkPaused() throws PausedException {
        if (paused) {
            throw new PausedException();
        }
    }

    private void startCheckpointSaver(final File file, final DownloadCheckpoint cp) {
        checkpointRunning = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (checkpointRunning) {
                    try {
                        Thread.sleep(700L);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (!checkpointRunning) {
                        break;
                    }
                    cp.save(file);
                }
                cp.save(file);
            }
        }, "wsdl-checkpoint");
        t.setDaemon(true);
        checkpointThread = t;
        t.start();
    }

    private void stopCheckpointSaver() {
        checkpointRunning = false;
        Thread t = checkpointThread;
        if (t != null) {
            t.interrupt();
            try {
                t.join(800L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            checkpointThread = null;
        }
    }

    private void sleepBackoff(int attempt) throws CancelledException {
        try {
            Thread.sleep((long) RETRY_BASE_DELAY_MS * Math.max(1, attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancelled = true;
            throw new CancelledException();
        }
        checkCancelled();
    }

    private static HttpStatusException httpFailure(int code) {
        return new HttpStatusException(code);
    }

    /** 链接返回网页时给出易懂说明，而不是把分享页 HTML 当文件存下来。 */
    private static void ensureNotHtml(String contentType) throws DownloadException {
        if (DownloadUtils.isHtmlContentType(contentType)) {
            throw new DownloadException("这个链接返回的是网页，不是文件下载地址。\n"
                    + "请在浏览器里打开它，复制真正的下载直链（通常以 .zip / .apk / .mp4 等结尾）后再试；\n"
                    + "需要登录、验证码或提取码的网盘分享页无法直接下载。");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        return v.isEmpty() ? null : v;
    }

    private static String describeIo(IOException e) {
        if (e instanceof SocketTimeoutException) {
            return "连接超时，请检查网络或稍后重试";
        }
        if (e instanceof UnknownHostException) {
            return "无法解析域名，请检查下载链接和网络连接";
        }
        if (e instanceof ConnectException) {
            return "无法连接服务器，请检查网络或链接";
        }
        if (e instanceof SSLException) {
            return "HTTPS 安全连接失败，请检查网络或证书";
        }
        if (e instanceof FileNotFoundException) {
            return "无法写入保存文件夹，请检查存储权限和文件夹是否存在";
        }
        String msg = e.getMessage();
        String low = msg == null ? "" : msg.toLowerCase(Locale.ROOT);
        if (low.contains("no space") || low.contains("not enough space") || low.contains("enospc")) {
            return "存储空间不足，无法写入文件。请清理空间或换一个文件夹。";
        }
        if (low.contains("permission denied") || low.contains("eacces") || low.contains("read-only")) {
            return "没有写入权限，请检查「所有文件访问权限」或换一个文件夹。";
        }
        if (low.contains("unexpected end of stream") || low.contains("unexpected end")
                || low.contains("connection reset") || low.contains("broken pipe")
                || low.contains("connection closed")) {
            return "连接被服务器提前断开（网络不稳定或服务器限制），请稍后重试。";
        }
        return "下载失败：" + (msg == null || msg.trim().isEmpty() ? e.getClass().getSimpleName() : msg);
    }

    /** 改名失败时的兜底：流式复制到目标文件；失败会清掉不完整的副本。 */
    private static boolean copyFile(File source, File dest) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(source);
            out = new FileOutputStream(dest);
            byte[] buffer = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            out.flush();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            closeQuietly(out);
            closeQuietly(in);
        }
    }

    private static void cleanup(File file) {
        if (file != null) {
            try {
                if (file.exists()) {
                    file.delete();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** 给测试/日志用：当前已下载字节数。 */
    long getDownloadedBytes() {
        return downloaded.get();
    }
}
