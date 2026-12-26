package com.DR.RF.download;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 文件下载的进程内状态中心（单例）：把后台下载线程、下载页 UI、前台服务/通知串起来。
 *
 * <p>从 0.1.20 起升级为「可暂停、可断点续传、带队列、进程重启后可恢复」：</p>
 * <ul>
 *   <li>同一时刻仍只有一个引擎在传输；后续任务排队，前一个完成后自动开始下一个；</li>
 *   <li>任务列表（含队列）持久化到应用私有目录，进程被系统杀掉后重新进入下载页会显示为
 *       「已暂停」，可从断点继续；</li>
 *   <li>分段的 .part 临时文件放在目标目录，断点表放在应用 filesDir/download_state/，
 *       取消/失败会清理，暂停则保留。</li>
 * </ul>
 *
 * <p>所有 Listener 回调都在主线程。</p>
 */
public final class DownloadCenter {

    private static final String TAG = "DownloadCenter";
    private static final String TASKS_FILE = "download_tasks.json";

    public enum State {
        IDLE,
        /** 已开始：正在创建目录、连接服务器、探测文件大小与 Range */
        PREPARING,
        /** 已探测成功，正在传输数据 */
        RUNNING,
        /** 用户暂停（或进程被杀后恢复）：保留临时文件与断点，等待继续 */
        PAUSED,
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
        /** 排在当前任务后面、等待自动开始的任务数 */
        public final int queued;

        Snapshot(State state, String fileName, String dirPath, int requestedThreads, int connections,
                 boolean segmented, long downloaded, long total, long speed, File resultFile,
                 String error, long elapsedMs, boolean cancelling, int queued) {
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
            this.queued = queued;
        }
    }

    public interface Listener {
        /** 主线程回调。 */
        void onDownloadChanged(Snapshot snapshot);
    }

    /** 供 AI 工具等只读查看队列用的精简条目。 */
    public static final class TaskInfo {
        public final String id;
        public final String status;
        public final String name;
        public final String dirPath;
        public final long downloaded;
        public final long total;

        TaskInfo(Task task) {
            this.id = task.id;
            this.status = task.status;
            String shown = task.displayName;
            if (shown == null || shown.isEmpty()) shown = task.requestedName;
            if (shown == null || shown.isEmpty()) shown = "（未命名）";
            this.name = shown;
            this.dirPath = task.dirPath;
            this.downloaded = task.downloaded;
            this.total = task.total;
        }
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
    private final List<Task> tasks = new ArrayList<Task>();

    private Context appContext;
    private boolean initialized;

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
    private boolean resumePending;
    private MultiThreadDownloader active;
    private Thread worker;
    private long lastTaskPersistAt;
    private long lastProgressPersistAt;

    private DownloadCenter() {
    }

    /** 必须在任何页面/服务读取快照前调用（幂等）；用于从磁盘恢复上次未完成的任务。 */
    public void init(Context context) {
        if (context == null) {
            return;
        }
        synchronized (lock) {
            if (initialized) {
                return;
            }
            appContext = context.getApplicationContext();
            initialized = true;
            loadTasksLocked();
        }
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

    /** 当前是否正在下载（准备中或传输中）。PAUSED 不算活动。 */
    public boolean isActive() {
        synchronized (lock) {
            return state == State.PREPARING || state == State.RUNNING;
        }
    }

    public boolean isPaused() {
        synchronized (lock) {
            return state == State.PAUSED;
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
                    downloaded, total, speed, resultFile, error, elapsed, cancelling,
                    Math.max(0, tasks.size() - 1));
        }
    }

    /** 当前下载队列快照（按执行顺序）。 */
    public List<TaskInfo> getTaskInfos() {
        synchronized (lock) {
            List<TaskInfo> out = new ArrayList<TaskInfo>(tasks.size());
            for (Task t : tasks) out.add(new TaskInfo(t));
            return out;
        }
    }

    /**
     * 开始一个新的下载任务。已有任务在跑/暂停时返回 false（由界面提示）。
     * 调用方随后负责启动 {@link DownloadService} 保持前台运行。
     */
    public boolean start(final MultiThreadDownloader.Request request) {
        return addRequest(request, false);
    }

    /**
     * 把请求加入下载队列：当前有任务在跑时排在后面自动开始；暂停状态下追加到队列尾部，
     * 等用户点「继续」后按顺序执行。供网盘多选下载使用。
     */
    public boolean enqueue(final MultiThreadDownloader.Request request) {
        return addRequest(request, true);
    }

    private boolean addRequest(MultiThreadDownloader.Request request, boolean allowQueue) {
        if (request == null || request.targetDir == null) {
            return false;
        }
        Task task;
        synchronized (lock) {
            boolean busy = state == State.PREPARING || state == State.RUNNING;
            if (busy) {
                if (!allowQueue) {
                    return false;
                }
                task = taskFromRequest(request);
                if (task == null) {
                    return false;
                }
                tasks.add(task);
                saveTasksLocked();
                notifyChanged();
                return true;
            }
            if (state == State.PAUSED) {
                if (!allowQueue) {
                    return false;
                }
                task = taskFromRequest(request);
                if (task == null) {
                    return false;
                }
                tasks.add(task);
                saveTasksLocked();
                notifyChanged();
                return true;
            }
            // 空闲 / 上次成功、失败、取消：开启一个新批次
            tasks.clear();
            task = taskFromRequest(request);
            if (task == null) {
                return false;
            }
            tasks.add(task);
            startCurrentLocked(task);
            saveTasksLocked();
        }
        notifyChanged();
        return true;
    }

    /** 暂停当前活动任务（保留 .part 与断点表）。 */
    public void pause() {
        MultiThreadDownloader engine = null;
        synchronized (lock) {
            if (state != State.PREPARING && state != State.RUNNING) {
                return;
            }
            state = State.PAUSED;
            cancelling = false;
            speed = 0;
            resumePending = false;
            if (!tasks.isEmpty()) {
                Task t = tasks.get(0);
                t.status = "PAUSED";
                t.downloaded = downloaded;
                t.total = total;
                t.connections = connections;
                t.segmented = segmented;
                t.displayName = fileName;
            }
            saveTasksLocked();
            engine = active;
        }
        notifyChanged();
        if (engine != null) {
            engine.pause();
        }
    }

    /** 继续已暂停的任务；暂停生效瞬间会被标记为待继续，待旧线程退出后自动开始。 */
    public boolean resume() {
        synchronized (lock) {
            if (state != State.PAUSED || tasks.isEmpty()) {
                return false;
            }
            if (worker != null || active != null) {
                // 旧引擎还在收尾：记下意图，等 PausedException 到达后自动重启
                resumePending = true;
                return true;
            }
            Task t = tasks.get(0);
            t.status = "RUNNING";
            startCurrentLocked(t);
            saveTasksLocked();
        }
        notifyChanged();
        return true;
    }

    /** 取消当前任务并丢弃排队任务（断开连接、清理临时文件与断点后状态变为 CANCELLED）。 */
    public void cancel() {
        MultiThreadDownloader engine;
        boolean pausedCancel = false;
        synchronized (lock) {
            if (state == State.PREPARING || state == State.RUNNING) {
                cancelling = true;
                engine = active;
            } else if (state == State.PAUSED) {
                engine = null;
                pausedCancel = true;
                cleanupAllTaskFilesLocked();
                tasks.clear();
                state = State.CANCELLED;
                speed = 0;
                cancelling = false;
                resumePending = false;
                active = null;
                worker = null;
                saveTasksLocked();
            } else {
                return;
            }
        }
        notifyChanged();
        if (engine != null) {
            engine.cancel();
        }
    }

    /** 把状态重置为空闲（成功/失败/取消后「再下载一个」时使用）；进行中或暂停时不允许。 */
    public boolean reset() {
        synchronized (lock) {
            if (state == State.PREPARING || state == State.RUNNING || state == State.PAUSED) {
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
            resumePending = false;
            active = null;
            worker = null;
            tasks.clear();
            saveTasksLocked();
        }
        notifyChanged();
        return true;
    }

    // ==================== 生命周期 ====================

    private void startCurrentLocked(final Task task) {
        final MultiThreadDownloader engine = new MultiThreadDownloader();
        final MultiThreadDownloader.Request request = task.toRequest(appContext);
        state = State.PREPARING;
        fileName = task.displayName;
        dirPath = task.dirPath;
        requestedThreads = DownloadUtils.normalizeThreads(task.threads);
        connections = task.connections;
        segmented = task.segmented;
        downloaded = task.downloaded;
        total = task.total;
        speed = 0;
        resultFile = null;
        error = null;
        startedAt = System.currentTimeMillis();
        elapsedMs = 0;
        cancelling = false;
        resumePending = false;
        active = engine;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                runDownload(task, request, engine);
            }
        }, "wsdl-worker");
        worker = thread;
        thread.start();
    }

    private void runDownload(final Task task, MultiThreadDownloader.Request request,
                             final MultiThreadDownloader engine) {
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
                        task.displayName = name;
                        task.total = totalBytes;
                        task.connections = conns;
                        task.segmented = rangeSupported;
                        task.downloaded = downloaded;
                        if (state == State.PREPARING) {
                            state = State.RUNNING;
                        }
                        saveTasksLocked();
                    }
                    notifyChanged();
                }

                @Override
                public void onProgress(long done, long totalBytes, long bytesPerSecond) {
                    boolean persist = false;
                    synchronized (lock) {
                        if (active != engine) {
                            return;
                        }
                        downloaded = done;
                        total = totalBytes;
                        speed = bytesPerSecond;
                        task.downloaded = done;
                        task.total = totalBytes;
                        if (state == State.PREPARING) {
                            state = State.RUNNING;
                        }
                        long now = System.currentTimeMillis();
                        if (now - lastProgressPersistAt >= 1000L) {
                            lastProgressPersistAt = now;
                            persist = true;
                        }
                    }
                    if (persist) {
                        synchronized (lock) {
                            saveTasksLocked();
                        }
                    }
                    notifyChanged();
                }
            });
            boolean advance = false;
            synchronized (lock) {
                if (active != engine) {
                    return;
                }
                if (!tasks.isEmpty() && tasks.get(0) == task) {
                    tasks.remove(0);
                }
                if (!tasks.isEmpty()) {
                    // 队列里还有任务：直接开始下一个（不经过 SUCCESS，前台服务保持运行）
                    Task next = tasks.get(0);
                    next.status = "RUNNING";
                    startCurrentLocked(next);
                    saveTasksLocked();
                    advance = true;
                } else {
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
                    saveTasksLocked();
                }
            }
            notifyChanged();
        } catch (MultiThreadDownloader.PausedException pe) {
            boolean resumeNow = false;
            synchronized (lock) {
                if (active != engine) {
                    return;
                }
                active = null;
                worker = null;
                speed = 0;
                cancelling = false;
                if (!tasks.isEmpty() && tasks.get(0) == task) {
                    task.status = "PAUSED";
                    task.downloaded = downloaded;
                    task.total = total;
                    task.displayName = fileName;
                }
                if (resumePending) {
                    resumePending = false;
                    if (!tasks.isEmpty()) {
                        Task t = tasks.get(0);
                        t.status = "RUNNING";
                        startCurrentLocked(t);
                        resumeNow = true;
                    }
                }
                if (!resumeNow) {
                    state = State.PAUSED;
                }
                saveTasksLocked();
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
                resumePending = false;
                active = null;
                worker = null;
                tasks.clear();
                saveTasksLocked();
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
                resumePending = false;
                active = null;
                worker = null;
                tasks.clear();
                saveTasksLocked();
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
                resumePending = false;
                active = null;
                worker = null;
                tasks.clear();
                saveTasksLocked();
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

    // ==================== 任务与持久化 ====================

    private static final class Task {
        String id;
        String url;
        String dirPath;
        String requestedName;
        int threads;
        String referer;
        String cookie;
        String userAgent;
        String displayName;
        long downloaded;
        long total = -1;
        int connections;
        boolean segmented;
        String status = "QUEUED";

        MultiThreadDownloader.Request toRequest(Context ctx) {
            File dir = new File(dirPath);
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File stateDir = new File(ctx.getFilesDir(), "download_state");
            if (!stateDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                stateDir.mkdirs();
            }
            File part = new File(dir, ".wsdl-" + id + ".part");
            File ckpt = new File(stateDir, id + ".json");
            return new MultiThreadDownloader.Request(url, dir, requestedName, threads,
                    referer, cookie, userAgent, part, ckpt);
        }
    }

    private Task taskFromRequest(MultiThreadDownloader.Request request) {
        try {
            Task t = new Task();
            t.id = "t" + Long.toString(System.currentTimeMillis(), 36) + "-"
                    + Integer.toHexString((int) (Math.random() * 0x7fffffff));
            String url = DownloadUtils.extractUrl(request.url);
            if (url == null) {
                return null;
            }
            t.url = url;
            t.dirPath = request.targetDir.getAbsolutePath();
            t.requestedName = request.fileName;
            t.threads = DownloadUtils.normalizeThreads(request.threads);
            t.referer = request.referer;
            t.cookie = request.cookie;
            t.userAgent = request.userAgent;
            t.status = "RUNNING";
            return t;
        } catch (Exception e) {
            return null;
        }
    }

    private File tasksFile() {
        return appContext == null ? null : new File(appContext.getFilesDir(), TASKS_FILE);
    }

    private void saveTasksLocked() {
        File file = tasksFile();
        if (file == null) {
            return;
        }
        JSONObject root = new JSONObject();
        JSONArray arr = new JSONArray();
        try {
            for (Task t : tasks) {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("url", t.url);
                o.put("dir", t.dirPath);
                if (t.requestedName != null) o.put("name", t.requestedName);
                o.put("threads", t.threads);
                if (t.referer != null) o.put("referer", t.referer);
                if (t.cookie != null) o.put("cookie", t.cookie);
                if (t.userAgent != null) o.put("ua", t.userAgent);
                if (t.displayName != null) o.put("display", t.displayName);
                o.put("downloaded", t.downloaded);
                o.put("total", t.total);
                o.put("connections", t.connections);
                o.put("segmented", t.segmented);
                o.put("status", t.status);
                arr.put(o);
            }
            root.put("v", 1);
            root.put("tasks", arr);
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp, false);
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();
            if (file.exists() && !file.delete()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                out = new FileOutputStream(file, false);
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.close();
                return;
            }
            if (!tmp.renameTo(file)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception e) {
            Log.w(TAG, "save tasks failed", e);
        }
    }

    private void loadTasksLocked() {
        File file = tasksFile();
        if (file == null || !file.isFile()) {
            return;
        }
        try {
            FileInputStream in = new FileInputStream(file);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            in.close();
            JSONObject root = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            JSONArray arr = root.optJSONArray("tasks");
            if (arr == null || arr.length() == 0) {
                return;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Task t = new Task();
                t.id = o.optString("id", "");
                t.url = o.optString("url", "");
                t.dirPath = o.optString("dir", "");
                t.requestedName = o.has("name") ? o.optString("name", null) : null;
                if (t.requestedName != null && t.requestedName.isEmpty()) t.requestedName = null;
                t.threads = o.optInt("threads", DownloadUtils.DEFAULT_THREADS);
                t.referer = o.has("referer") ? o.optString("referer", null) : null;
                t.cookie = o.has("cookie") ? o.optString("cookie", null) : null;
                t.userAgent = o.has("ua") ? o.optString("ua", null) : null;
                t.displayName = o.has("display") ? o.optString("display", null) : null;
                t.downloaded = o.optLong("downloaded", 0);
                t.total = o.optLong("total", -1);
                t.connections = o.optInt("connections", 0);
                t.segmented = o.optBoolean("segmented", false);
                t.status = o.optString("status", "QUEUED");
                if (t.id.isEmpty() || t.url.isEmpty() || t.dirPath.isEmpty()) continue;
                tasks.add(t);
            }
            if (tasks.isEmpty()) {
                return;
            }
            // 上次进程结束时还没完成的任务统一视为暂停：RUNNING/PREPARING 都转为 PAUSED。
            Task first = tasks.get(0);
            for (Task t : tasks) {
                if (!"PAUSED".equals(t.status)) {
                    t.status = "QUEUED".equals(t.status) && t != first ? "QUEUED" : "PAUSED";
                }
            }
            first.status = "PAUSED";
            state = State.PAUSED;
            fileName = first.displayName;
            dirPath = first.dirPath;
            requestedThreads = DownloadUtils.normalizeThreads(first.threads);
            connections = first.connections;
            segmented = first.segmented;
            downloaded = first.downloaded;
            total = first.total;
            speed = 0;
            resultFile = null;
            error = null;
            elapsedMs = 0;
            cancelling = false;
            saveTasksLocked();
        } catch (Exception e) {
            Log.w(TAG, "load tasks failed", e);
        }
    }

    private void cleanupAllTaskFilesLocked() {
        if (appContext == null) {
            return;
        }
        for (Task t : tasks) {
            try {
                MultiThreadDownloader.Request r = t.toRequest(appContext);
                if (r.partFile != null) {
                    //noinspection ResultOfMethodCallIgnored
                    r.partFile.delete();
                }
                DownloadCheckpoint.delete(r.checkpointFile);
            } catch (Exception ignored) {
            }
        }
    }
}
