package com.DR.RF.page;

import android.os.Handler;
import android.os.Looper;

import com.DR.RF.main.AppState;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 应用内更新下载器（单例）。
 *
 * 优化点：
 * 1. 分段下载：服务器支持 Range 时开 4 条连接同时下载，单条连接被限速时也能跑满带宽；
 * 2. 实时速度：每 500ms 统计一次下载速度，界面能显示 MB/s 和剩余时间；
 * 3. 后台继续：下载线程独立于界面，退出更新页不会中断，回来还能接着看进度。
 *
 * 只有 UpdateActivity 使用，同一时间只允许一个下载任务。
 */
public final class UpdateDownloader {

    public interface Listener {
        void onProgress(long downloaded, long total, long bytesPerSecond);

        void onComplete(File apk);

        void onFailed(String message);
    }

    /** 分段数量：4 条连接在手机网络下通常能明显快于单连接 */
    private static final int SEGMENTS = 4;
    /** 小于 2MB 的文件没必要分段 */
    private static final long MIN_SEGMENTED_SIZE = 2L * 1024 * 1024;
    private static final int BUFFER_SIZE = 64 * 1024;

    private static volatile UpdateDownloader instance;

    public static UpdateDownloader get() {
        UpdateDownloader local = instance;
        if (local == null) {
            synchronized (UpdateDownloader.class) {
                local = instance;
                if (local == null) {
                    local = new UpdateDownloader();
                    instance = local;
                }
            }
        }
        return local;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicLong downloaded = new AtomicLong(0);
    private final List<HttpURLConnection> connections =
            Collections.synchronizedList(new ArrayList<HttpURLConnection>());

    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile long totalSize;
    private volatile long bytesPerSecond;
    private volatile String errorMessage;
    private volatile File resultFile;
    private volatile String completedTag;
    private volatile Listener listener;

    private File target;
    private String versionTag;
    private Thread worker;

    private UpdateDownloader() {
    }

    public boolean isRunning() {
        return running;
    }

    public long getTotal() {
        return totalSize;
    }

    public long getDownloaded() {
        return downloaded.get();
    }

    public long getSpeed() {
        return bytesPerSecond;
    }

    public File getResult() {
        return resultFile;
    }

    /** 下载完成的是哪个版本，用于判断缓存里的安装包是否已经过期 */
    public String getCompletedTag() {
        return completedTag;
    }

    public String getError() {
        return errorMessage;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        if (listener != null && running) {
            final Listener current = listener;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (current == listener) {
                        current.onProgress(downloaded.get(), totalSize, bytesPerSecond);
                    }
                }
            });
        }
    }

    /** 开始下载；如果已有任务在跑，直接忽略 */
    public void start(final String url, final File targetFile) {
        start(url, targetFile, null);
    }

    public void start(final String url, final File targetFile, String tag) {
        synchronized (this) {
            if (running) {
                return;
            }
            running = true;
            cancelled = false;
            totalSize = 0;
            bytesPerSecond = 0;
            errorMessage = null;
            resultFile = null;
            completedTag = null;
            versionTag = tag;
            downloaded.set(0);
            target = targetFile;
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    runDownload(url);
                }
            }, "update-download");
            worker.start();
        }
        startSpeedMeter();
    }

    public void cancel() {
        cancelled = true;
        disconnectAll();
        Thread local = worker;
        if (local != null) {
            local.interrupt();
        }
    }

    // ==================== 下载主流程 ====================

    private void runDownload(String url) {
        File partFile = new File(target.getParentFile(), target.getName() + ".part");
        try {
            Probe probe = probe(url);
            totalSize = probe.total;
            if (probe.total > 0 && probe.rangeSupported && probe.total >= MIN_SEGMENTED_SIZE) {
                try {
                    downloadSegmented(url, partFile, probe.total);
                } catch (Exception segmentedError) {
                    if (cancelled) {
                        throw segmentedError;
                    }
                    // 分段失败就退回单连接，避免整次更新失败
                    downloaded.set(0);
                    bytesPerSecond = 0;
                    if (partFile.exists()) {
                        partFile.delete();
                    }
                    downloadSimple(url, partFile);
                }
            } else {
                downloadSimple(url, partFile);
            }
            if (cancelled) {
                throw new IOException("cancelled");
            }
            if (!partFile.exists() || partFile.length() <= 0) {
                throw new IOException("下载的文件为空");
            }
            if (target.exists()) {
                target.delete();
            }
            if (!partFile.renameTo(target)) {
                throw new IOException("无法保存安装包");
            }
            resultFile = target;
            completedTag = versionTag;
            running = false;
            notifyComplete(target);
        } catch (Exception e) {
            if (!cancelled) {
                errorMessage = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            running = false;
            if (partFile.exists()) {
                partFile.delete();
            }
            if (cancelled) {
                notifyFailed("已取消下载");
            } else {
                notifyFailed(errorMessage);
            }
        } finally {
            disconnectAll();
            AppState.updating = false;
            AppState.updateDetail = "";
        }
    }

    /** 单连接下载（服务器不支持 Range 或文件较小时的兜底方案） */
    private void downloadSimple(String url, File partFile) throws IOException {
        InputStream input = null;
        FileOutputStream output = null;
        HttpURLConnection connection = null;
        try {
            connection = open(url);
            connection.setRequestProperty("Range", "bytes=0-");
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("HTTP " + code);
            }
            long total = parseContentRangeTotal(connection.getHeaderField("Content-Range"));
            if (total <= 0) {
                total = connection.getContentLength();
            }
            if (total > 0) {
                totalSize = total;
            }
            input = connection.getInputStream();
            output = new FileOutputStream(partFile);
            byte[] buffer = new byte[BUFFER_SIZE];
            long readTotal = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (cancelled) {
                    throw new IOException("cancelled");
                }
                output.write(buffer, 0, read);
                readTotal += read;
                downloaded.set(readTotal);
            }
            output.flush();
        } finally {
            closeQuietly(output);
            closeQuietly(input);
            if (connection != null) {
                connection.disconnect();
                connections.remove(connection);
            }
        }
    }

    /** 分段并行下载：每条连接只负责文件的一段 */
    private void downloadSegmented(String url, File partFile, long total) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(partFile, "rw");
        try {
            raf.setLength(total);
        } finally {
            closeQuietly(raf);
        }

        long segmentSize = (total + SEGMENTS - 1) / SEGMENTS;
        List<Thread> threads = new ArrayList<>();
        final List<Exception> errors = Collections.synchronizedList(new ArrayList<Exception>());
        final long fileTotal = total;

        for (int i = 0; i < SEGMENTS; i++) {
            final long start = i * segmentSize;
            final long end = Math.min(start + segmentSize - 1, fileTotal - 1);
            if (start > end) {
                continue;
            }
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        downloadRange(url, partFile, start, end);
                    } catch (Exception e) {
                        errors.add(e);
                    }
                }
            }, "update-segment-" + i);
            threads.add(thread);
            thread.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }
        if (cancelled) {
            throw new IOException("cancelled");
        }
        if (!errors.isEmpty()) {
            throw errors.get(0);
        }
        if (partFile.length() != total) {
            throw new IOException("下载不完整");
        }
        downloaded.set(total);
    }

    /** 下载 [start, end] 区间，最多重试 1 次 */
    private void downloadRange(String url, File partFile, long start, long end) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (cancelled) {
                throw new IOException("cancelled");
            }
            HttpURLConnection connection = null;
            InputStream input = null;
            RandomAccessFile raf = null;
            long position = start;
            try {
                connection = open(url);
                connection.setRequestProperty("Range", "bytes=" + start + "-" + end);
                int code = connection.getResponseCode();
                if (code != HttpURLConnection.HTTP_PARTIAL) {
                    throw new IOException("服务器不支持分段下载（HTTP " + code + "）");
                }
                long rangeStart = parseContentRangeStart(connection.getHeaderField("Content-Range"));
                if (rangeStart >= 0 && rangeStart != start) {
                    throw new IOException("返回的分段位置不正确");
                }
                input = connection.getInputStream();
                raf = new RandomAccessFile(partFile, "rw");
                raf.seek(start);
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while (position <= end && (read = input.read(buffer)) != -1) {
                    if (cancelled) {
                        throw new IOException("cancelled");
                    }
                    int allowed = (int) Math.min(read, end - position + 1);
                    raf.write(buffer, 0, allowed);
                    position += allowed;
                    downloaded.addAndGet(allowed);
                }
                if (position <= end) {
                    throw new IOException("连接提前结束");
                }
                return;
            } catch (Exception e) {
                // 第一次失败时把这一段已写入的统计退回，重试时重新计算
                downloaded.addAndGet(-(position - start));
                if (attempt == 1 || cancelled) {
                    throw e;
                }
                position = start;
            } finally {
                closeQuietly(raf);
                closeQuietly(input);
                if (connection != null) {
                    connection.disconnect();
                    connections.remove(connection);
                }
            }
        }
    }

    // ==================== 探测文件大小 / 是否支持 Range ====================

    private static final class Probe {
        long total;
        boolean rangeSupported;
    }

    private Probe probe(String url) throws IOException {
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = open(url);
            connection.setRequestProperty("Range", "bytes=0-0");
            int code = connection.getResponseCode();
            Probe probe = new Probe();
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                String contentRange = connection.getHeaderField("Content-Range");
                probe.total = parseContentRangeTotal(contentRange);
                probe.rangeSupported = probe.total > 0;
            } else if (code == HttpURLConnection.HTTP_OK) {
                probe.total = connection.getContentLength();
                probe.rangeSupported = false;
            } else {
                throw new IOException("HTTP " + code);
            }
            return probe;
        } finally {
            closeQuietly(input);
            if (connection != null) {
                connection.disconnect();
                connections.remove(connection);
            }
        }
    }

    private HttpURLConnection open(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Cache-Control", "no-cache");
        connections.add(connection);
        return connection;
    }

    // ==================== 速度统计 / 回调 ====================

    private void startSpeedMeter() {
        Thread meter = new Thread(new Runnable() {
            @Override
            public void run() {
                long lastBytes = 0;
                long lastTime = System.currentTimeMillis();
                while (running) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException e) {
                        break;
                    }
                    long now = System.currentTimeMillis();
                    long bytes = downloaded.get();
                    long elapsed = Math.max(1, now - lastTime);
                    bytesPerSecond = Math.max(0, (bytes - lastBytes) * 1000 / elapsed);
                    lastBytes = bytes;
                    lastTime = now;
                    notifyProgress(bytes, totalSize, bytesPerSecond);
                }
                if (running) {
                    return;
                }
                notifyProgress(downloaded.get(), totalSize, 0);
            }
        }, "update-speed");
        meter.setDaemon(true);
        meter.start();
    }

    private void notifyProgress(final long done, final long total, final long speed) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener current = listener;
                if (current != null) {
                    current.onProgress(done, total, speed);
                }
            }
        });
    }

    private void notifyComplete(final File apk) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener current = listener;
                if (current != null) {
                    current.onComplete(apk);
                }
            }
        });
    }

    private void notifyFailed(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener current = listener;
                if (current != null) {
                    current.onFailed(message);
                }
            }
        });
    }

    private void disconnectAll() {
        synchronized (connections) {
            for (HttpURLConnection connection : connections) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
            connections.clear();
        }
    }

    // ==================== 工具方法 ====================

    /** "bytes 0-0/17200014" -> 17200014 */
    static long parseContentRangeTotal(String contentRange) {
        if (contentRange == null) {
            return -1;
        }
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= contentRange.length()) {
            return -1;
        }
        String value = contentRange.substring(slash + 1).trim();
        if ("*".equals(value)) {
            return -1;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "bytes 1024-2047/4096" -> 1024 */
    static long parseContentRangeStart(String contentRange) {
        if (contentRange == null) {
            return -1;
        }
        int space = contentRange.indexOf(' ');
        int dash = contentRange.indexOf('-');
        if (space < 0 || dash <= space) {
            return -1;
        }
        try {
            return Long.parseLong(contentRange.substring(space + 1, dash).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static String formatSpeed(long bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            return "—";
        }
        if (bytesPerSecond < 1024) {
            return bytesPerSecond + " B/s";
        }
        if (bytesPerSecond < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.0f KB/s", bytesPerSecond / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0));
    }

    static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}
