package com.DR.RF.download;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 文件下载的进程内状态中心（单例）：把后台下载线程、下载页 UI、前台服务/通知串起来。
 *
 * <p>同一时间只允许一个下载任务（下载页在任务进行时会隐藏输入表单）。页面退出/旋转不会
 * 取消任务；重新进入下载页时用 {@link #getSnapshot()} 恢复进度。所有 Listener 回调都在主线程。
 * 进程被系统杀掉后任务会中止（下一次进入是空闲状态），这是本版本的已知限制。</p>
 */
public final class DownloadCenter {

    private static final String TAG = "DownloadCenter";

    public enum State {
        IDLE,
        /** 已开始：正在创建目录、连接服务器、探测文件大小与 Range */
        PREPARING,
        /** 已探测成功，正在传输数据 */
        RUNNING,
        SUCCESS,
        FAILED,
        CANCELLED
    }

    /** 某一时刻的只读快照（UI / 通知渲染用）。 */
    public static final class Snapshot {
        public final State state;
        /** 最终文件名；探测完成前为 null */
        public final String fileName;
        public final String dirPath;
        public final int requestedThreads;
        /** 当前实际连接数（0=还在探测，1=单线程，2–8=分段并行） */
        public final int connections;
        /** 当前是否实际以多线程分段方式下载 */
        public final boolean segmented;
        public final long downloaded;
        /** -1 表示总大小未知 */
        public final long total;
        public final long speed;
        public final File resultFile;
        public final String error;
        public final long elapsedMs;
        public final boolean cancelling;

        Snapshot(State state, String fileName, String dirPath, int requestedThreads, int connections,
                 boolean segmented, long downloaded, long total, long speed, File resultFile,
                 String error, long elapsedMs, boolean cancelling) {
            this.state = state;
            this.fileName = fileName;
            this.dirPath = dirPath;
            this.requestedThreads = requestedThreads;
            this.connections = connections;
            this.segmented = segmented;
            this.downloaded = downloaded;
            this.total = total;
            this.speed = speed;
            this.resultFile = resultFile;
            this.error = error;
            this.elapsedMs = elapsedMs;
            this.cancelling = cancelling;
        }
    }

    public interface Listener {
        /** 主线程回调。 */
        void onDownloadChanged(Snapshot snapshot);
    }

    private static volatile DownloadCenter instance;

    public static DownloadCenter get() {
        DownloadCenter local = instance;
        if (local == null) {
            synchronized (DownloadCenter.class) {
                local = instance;
                if (local == null) {
                    local = new DownloadCenter();
                    instance = local;
                }
            }
        }
        return local;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<Listener>();
    private final Object lock = new Object();

    private State state = State.IDLE;
    private String fileName;
    private String dirPath = "";
    private int requestedThreads = DownloadUtils.DEFAULT_THREADS;
    private int connections;
    private boolean segmented;
    private long downloaded;
    private long total = -1;
    private long speed;
    private File resultFile;
    private String error;
    private long startedAt;
    private long elapsedMs;
    private boolean cancelling;
    private MultiThreadDownloader active;
    private Thread worker;

    private DownloadCenter() {
    }

    public void addListener(Listener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    /** 当前是否正在下载（准备中或传输中）。 */
    public boolean isActive() {
        synchronized (lock) {
            return state == State.PREPARING || state == State.RUNNING;
        }
    }

    /** 当前快照；任意线程可调用。 */
    public Snapshot getSnapshot() {
        synchronized (lock) {
            long elapsed = elapsedMs;
            if ((state == State.PREPARING || state == State.RUNNING) && startedAt > 0) {
                elapsed = Math.max(0, System.currentTimeMillis() - startedAt);
            }
            return new Snapshot(state, fileName, dirPath, requestedThreads, connections, segmented,
                    downloaded, total, speed, resultFile, error, elapsed, cancelling);
        }
    }

    /**
     * 开始一个新的下载任务。已有任务在跑时返回 false（由界面提示）。
     * 调用方随后负责启动 {@link DownloadService} 保持前台运行。
     */
    public boolean start(final MultiThreadDownloader.Request request) {
        if (request == null || request.targetDir == null) {
            return false;
        }
        final MultiThreadDownloader engine = new MultiThreadDownloader();
        Thread thread;
        synchronized (lock) {
            if (state == State.PREPARING || state == State.RUNNING) {
                return false;
            }
            state = State.PREPARING;
            fileName = null;
            dirPath = request.targetDir.getAbsolutePath();
            requestedThreads = DownloadUtils.normalizeThreads(request.threads);
            connections = 0;
            segmented = false;
            downloaded = 0;
            total = -1;
            speed = 0;
            resultFile = null;
            error = null;
            startedAt = System.currentTimeMillis();
            elapsedMs = 0;
            cancelling = false;
            active = engine;
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    runDownload(request, engine);
                }
            }, "wsdl-worker");
            worker = thread;
        }
        notifyChanged();
        thread.start();
        return true;
    }

    /** 取消当前任务（断开连接、清理临时文件后状态变为 CANCELLED）。 */
    public void cancel() {
        MultiThreadDownloader engine;
        synchronized (lock) {
            if (state != State.PREPARING && state != State.RUNNING) {
                return;
            }
            cancelling = true;
            engine = active;
        }
        notifyChanged();
        if (engine != null) {
            engine.cancel();
        }
    }

    /** 把状态重置为空闲（成功/失败/取消后「再下载一个」时使用）；进行中不允许重置。 */
    public boolean reset() {
        synchronized (lock) {
            if (state == State.PREPARING || state == State.RUNNING) {
                return false;
            }
            state = State.IDLE;
            fileName = null;
            connections = 0;
            segmented = false;
            downloaded = 0;
            total = -1;
            speed = 0;
            resultFile = null;
            error = null;
            startedAt = 0;
            elapsedMs = 0;
            cancelling = false;
            active = null;
            worker = null;
        }
        notifyChanged();
        return true;
    }

    private void runDownload(MultiThreadDownloader.Request request, final MultiThreadDownloader engine) {
        try {
            MultiThreadDownloader.Result result = engine.execute(request, new MultiThreadDownloader.Listener() {
                @Override
                public void onPrepared(String name, long totalBytes, boolean rangeSupported, int conns) {
                    synchronized (lock) {
                        if (active != engine) {
                            return;
                        }
                        fileName = name;
                        total = totalBytes;
                        connections = conns;
                        segmented = rangeSupported;
                        if (state == State.PREPARING) {
                            state = State.RUNNING;
                        }
                    }
                    notifyChanged();
                }

                @Override
                public void onProgress(long done, long totalBytes, long bytesPerSecond) {
                    synchronized (lock) {
                        if (active != engine) {
                            return;
                        }
                        downloaded = done;
                        total = totalBytes;
                        speed = bytesPerSecond;
                        if (state == State.PREPARING) {
                            state = State.RUNNING;
                        }
                    }
                    notifyChanged();
                }
            });
            synchronized (lock) {
                if (active != engine) {
                    return;
                }
                state = State.SUCCESS;
                fileName = result.file.getName();
                dirPath = result.file.getParent() == null ? dirPath : result.file.getParent();
                total = result.totalBytes;
                downloaded = result.totalBytes;
                speed = 0;
                connections = result.connectionsUsed;
                segmented = result.segmented;
                resultFile = result.file;
                elapsedMs = result.elapsedMs;
                cancelling = false;
                active = null;
                worker = null;
            }
            notifyChanged();
        } catch (MultiThreadDownloader.CancelledException ce) {
            synchronized (lock) {
                if (active != engine) {
                    return;
                }
                state = State.CANCELLED;
                speed = 0;
                cancelling = false;
                active = null;
                worker = null;
            }
            notifyChanged();
        } catch (MultiThreadDownloader.DownloadException de) {
            Log.w(TAG, "download failed: " + de.getMessage(), de);
            synchronized (lock) {
                if (active != engine) {
                    return;
                }
                state = State.FAILED;
                error = de.getMessage() == null ? "下载失败" : de.getMessage();
                speed = 0;
                cancelling = false;
                active = null;
                worker = null;
            }
            notifyChanged();
        } catch (Throwable t) {
            Log.w(TAG, "download failed unexpectedly", t);
            synchronized (lock) {
                if (active != engine) {
                    return;
                }
                state = State.FAILED;
                String msg = t.getMessage();
                error = "下载失败：" + (msg == null || msg.trim().isEmpty()
                        ? t.getClass().getSimpleName() : msg);
                speed = 0;
                cancelling = false;
                active = null;
                worker = null;
            }
            notifyChanged();
        }
    }

    private void notifyChanged() {
        final Snapshot snapshot = getSnapshot();
        if (listeners.isEmpty()) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (Listener listener : listeners) {
                    try {
                        listener.onDownloadChanged(snapshot);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        });
    }
}
