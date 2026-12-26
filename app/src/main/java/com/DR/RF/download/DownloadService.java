package com.DR.RF.download;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;

import com.DR.RF.main.MainActivity;
import com.DR.RF.page.DownloadActivity;

/**
 * 文件下载前台服务：让下载在退出下载页/切到后台后继续运行，并在通知栏显示
 * 进度（可取消）与完成/失败结果（点开定位到下载的文件，或回到下载页看错误）。
 *
 * <p>真正的下载逻辑在 {@link DownloadCenter} + {@link MultiThreadDownloader}；
 * 本服务只负责前台生命周期与通知，页面与服务都观察同一个 Center。下载完成后
 * 服务自动停止。</p>
 */
public class DownloadService extends Service implements DownloadCenter.Listener {

    public static final String ACTION_START = "com.DR.RF.download.action.START";
    public static final String ACTION_CANCEL = "com.DR.RF.download.action.CANCEL";

    private static final String CHANNEL_ID = "whale_file_download";
    private static final int FOREGROUND_ID = 4101;
    private static final int RESULT_ID = 4102;
    /**
     * 通知更新最小间隔。Android 对同一应用有通知入队频率限制（约每秒 5 条），
     * 进度每 250ms 一条会把完成通知挤掉（实测 logcat: "Package enqueue rate ... Shedding"），
     * 所以进度通知按 700ms 节流，且完成通知延后到限额窗口之外再发。
     */
    private static final long PROGRESS_NOTIFY_INTERVAL_MS = 700L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean finishing;
    private long lastProgressNotifyAt;

    /** 由下载页在 {@link DownloadCenter#start} 成功后调用：启动前台服务保活并显示进度通知。 */
    public static void start(Context context) {
        Intent intent = new Intent(context, DownloadService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
        DownloadCenter.get().init(this);
        DownloadCenter.get().addListener(this);
        // startForegroundService 要求在 5 秒内进入前台；这里先用当前快照发一条通知。
        try {
            startForeground(FOREGROUND_ID, buildProgressNotification(DownloadCenter.get().getSnapshot()));
        } catch (Exception ignored) {
            // 极少数系统限制场景下前台启动失败也不应崩溃：下载线程仍在 Center 里跑
        }
        lastProgressNotifyAt = SystemClock.elapsedRealtime();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            DownloadCenter.get().cancel();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            // 上一任务刚结束、服务还没销毁时又点了「再下载一个」：允许继续使用这个实例
            finishing = false;
        }
        DownloadCenter.Snapshot snapshot = DownloadCenter.get().getSnapshot();
        if (snapshot.state == DownloadCenter.State.IDLE) {
            // 没有活动任务（例如被系统重建）：直接结束，不显示空通知
            finishQuietly();
            return START_NOT_STICKY;
        }
        onDownloadChanged(snapshot);
        return START_NOT_STICKY;
    }

    @Override
    public void onDownloadChanged(DownloadCenter.Snapshot snapshot) {
        if (finishing) {
            return;
        }
        switch (snapshot.state) {
            case PREPARING:
            case RUNNING:
                notifyProgress(snapshot);
                break;
            case SUCCESS:
                finishWithResult(snapshot, true);
                break;
            case FAILED:
                finishWithResult(snapshot, false);
                break;
            case PAUSED:
                // 暂停时保留临时文件与断点，退出前台；用户回到下载页点「继续」时会重新启动本服务。
                finishQuietly();
                break;
            case CANCELLED:
            case IDLE:
            default:
                finishQuietly();
                break;
        }
    }

    private void notifyProgress(DownloadCenter.Snapshot snapshot) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastProgressNotifyAt < PROGRESS_NOTIFY_INTERVAL_MS) {
            return;
        }
        lastProgressNotifyAt = now;
        try {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.notify(FOREGROUND_ID, buildProgressNotification(snapshot));
            }
        } catch (Exception ignored) {
        }
    }

    private void finishWithResult(DownloadCenter.Snapshot snapshot, boolean success) {
        finishing = true;
        try {
            // 先移除前台进度通知（stopForeground(true) 会连通知一起删），再发一条可自动消失的结果通知
            stopForeground(true);
        } catch (Exception ignored) {
        }
        final Notification result = success
                ? buildSuccessNotification(snapshot)
                : buildFailureNotification(snapshot);
        long sinceLastNotify = SystemClock.elapsedRealtime() - lastProgressNotifyAt;
        long delay = Math.max(0L, PROGRESS_NOTIFY_INTERVAL_MS - sinceLastNotify + 60L);
        Runnable post = new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    if (manager != null) {
                        manager.notify(RESULT_ID, result);
                    }
                } catch (Exception ignored) {
                }
                stopSelf();
            }
        };
        mainHandler.postDelayed(post, delay);
    }

    private void finishQuietly() {
        finishing = true;
        try {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.cancel(RESULT_ID);
            }
            stopForeground(true);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "文件下载",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("文件下载进度与下载结果");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private int pendingFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return flags;
    }

    private PendingIntent openDownloadPage() {
        Intent intent = new Intent(this, DownloadActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 20, intent, pendingFlags());
    }

    private PendingIntent cancelDownload() {
        Intent intent = new Intent(this, DownloadService.class);
        intent.setAction(ACTION_CANCEL);
        return PendingIntent.getService(this, 21, intent, pendingFlags());
    }

    private Notification buildProgressNotification(DownloadCenter.Snapshot s) {
        boolean preparing = s.state == DownloadCenter.State.PREPARING;
        String title;
        String text;
        int percent = 0;
        boolean indeterminate = true;
        if (preparing) {
            title = s.cancelling ? "正在取消下载…" : "正在连接下载地址…";
            text = s.dirPath == null || s.dirPath.isEmpty() ? "准备下载" : "保存到：" + s.dirPath;
        } else {
            title = s.fileName == null ? "正在下载…" : s.fileName;
            if (s.total > 0) {
                percent = (int) Math.max(0, Math.min(100, s.downloaded * 100 / s.total));
                indeterminate = false;
                text = percent + "% · " + DownloadUtils.formatBytes(s.downloaded) + " / "
                        + DownloadUtils.formatBytes(s.total);
            } else {
                text = "已下载 " + DownloadUtils.formatBytes(s.downloaded);
            }
            if (s.speed > 0) {
                text = text + " · " + DownloadUtils.formatSpeed(s.speed);
            }
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openDownloadPage())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
        if (preparing) {
            builder.setProgress(0, 0, true);
        } else if (indeterminate) {
            builder.setProgress(0, 0, true);
        } else {
            builder.setProgress(100, percent, false);
        }
        if (s.cancelling) {
            builder.setContentTitle("正在取消下载…");
        } else {
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "取消下载", cancelDownload());
        }
        if (!preparing) {
            String sub = s.segmented
                    ? (Math.max(1, s.connections) + " 线程分段下载")
                    : "单线程下载";
            builder.setSubText(sub);
        }
        return builder.build();
    }

    private Notification buildSuccessNotification(DownloadCenter.Snapshot s) {
        String name = s.fileName == null ? "文件" : s.fileName;
        String text = name + " · " + DownloadUtils.formatBytes(s.total);
        PendingIntent open;
        if (s.resultFile != null) {
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra(MainActivity.EXTRA_OPEN_PATH, s.resultFile.getAbsolutePath());
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            open = PendingIntent.getActivity(this, 22, intent, pendingFlags());
        } else {
            open = openDownloadPage();
        }
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("下载完成")
                .setContentText(text)
                .setSubText(s.dirPath)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build();
    }

    private Notification buildFailureNotification(DownloadCenter.Snapshot s) {
        String msg = s.error == null || s.error.trim().isEmpty() ? "下载失败，请点开查看详情并重试" : s.error.trim();
        String oneLine = msg.replace('\n', ' ');
        if (oneLine.length() > 90) {
            oneLine = oneLine.substring(0, 90) + "…";
        }
        String name = s.fileName == null ? "下载任务" : s.fileName;
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("下载失败 · " + name)
                .setContentText(oneLine)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(msg))
                .setContentIntent(openDownloadPage())
                .setAutoCancel(true)
                .setShowWhen(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build();
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        DownloadCenter.get().removeListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
