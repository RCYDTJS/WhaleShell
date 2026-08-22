package com.DR.RF;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class DirectoryMonitorService extends Service {

    private static final String CHANNEL_ID = "monitor_channel";
    private static final int NOTIFICATION_ID = 1001;

    private Handler handler;
    private Runnable monitorTask;
    private Map<String, FileState> previousStates = new HashMap<>();
    private boolean isRunning = false;

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundService();
        startMonitoringMarkedFiles();
    }

    private void startForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "文件监控",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("DR File Monitor")
                .setContentText("正在监控标记的文件...")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .build();

        startForeground(NOTIFICATION_ID, notification);
    }

    /**
     * 启动监控：每3秒检查一次标记文件的状态
     */
    private void startMonitoringMarkedFiles() {
        if (isRunning) return;
        isRunning = true;

        // 首次加载状态
        loadMarkedFilesState();

        handler = new Handler();
        monitorTask = new Runnable() {
            @Override
            public void run() {
                checkMarkedFiles();
                handler.postDelayed(this, 3000); // 3秒间隔
            }
        };
        handler.post(monitorTask);
    }

    /**
     * 加载所有标记文件的当前状态
     */
    private void loadMarkedFilesState() {
        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
        Set<String> markedSet = prefs.getStringSet("marked_files", new HashSet<>());
        previousStates.clear();

        for (String path : markedSet) {
            File file = new File(path);
            if (file.exists()) {
                previousStates.put(path, new FileState(file.lastModified(), file.length()));
            } else {
                // 文件不存在，记录为已删除状态
                previousStates.put(path, new FileState(-1, -1));
            }
        }
    }

    /**
     * 检查所有标记文件的变化
     */
    private void checkMarkedFiles() {
        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
        Set<String> currentMarkedSet = prefs.getStringSet("marked_files", new HashSet<>());

        // 如果没有任何标记文件，停止检查
        if (currentMarkedSet.isEmpty()) {
            previousStates.clear();
            return;
        }

        // 更新标记集合：移除已被取消标记的文件
        Set<String> toRemove = new HashSet<>();
        for (String path : previousStates.keySet()) {
            if (!currentMarkedSet.contains(path)) {
                toRemove.add(path);
            }
        }
        for (String path : toRemove) {
            previousStates.remove(path);
        }

        // 检查每个标记文件
        for (String path : currentMarkedSet) {
            File file = new File(path);
            boolean exists = file.exists();
            long currentMod = exists ? file.lastModified() : -1;
            long currentSize = exists ? file.length() : -1;

            FileState previous = previousStates.get(path);

            if (previous == null) {
                // 新标记的文件，记录初始状态
                if (exists) {
                    previousStates.put(path, new FileState(currentMod, currentSize));
                } else {
                    previousStates.put(path, new FileState(-1, -1));
                }
                continue;
            }

            // 检测变化
            if (previous.exists && !exists) {
                // 文件被删除
                String msg = "标记文件已被删除";
                sendNotification(msg, path);
                writeLog(msg + ": " + path);
                previousStates.put(path, new FileState(-1, -1));
            } else if (!previous.exists && exists) {
                // 文件被恢复或重新创建
                String msg = "标记文件已恢复";
                sendNotification(msg, path);
                writeLog(msg + ": " + path);
                previousStates.put(path, new FileState(currentMod, currentSize));
            } else if (exists && (previous.modified != currentMod || previous.size != currentSize)) {
                // 文件被修改
                String msg = "标记文件已被修改";
                sendNotification(msg, path);
                writeLog(msg + ": " + path);
                previousStates.put(path, new FileState(currentMod, currentSize));
            }
        }
    }

    /**
     * 文件状态记录
     */
    private static class FileState {
        boolean exists;
        long modified;
        long size;

        FileState(long modified, long size) {
            this.exists = (modified != -1 && size != -1);
            this.modified = modified;
            this.size = size;
        }
    }

    /**
     * 检查文件是否被标记（用于兼容旧代码）
     */
    private boolean isFileMarked(String fullPath) {
        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
        Set<String> markedSet = prefs.getStringSet("marked_files", new HashSet<>());
        return markedSet.contains(fullPath);
    }

    /**
     * 发送通知
     */
    private void sendNotification(String title, String content) {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    "file_mark_channel",
                    "标记文件监控",
                    NotificationManager.IMPORTANCE_HIGH
            );
            manager.createNotificationChannel(channel);
        }

        Notification notification = new NotificationCompat.Builder(this, "file_mark_channel")
                .setContentTitle(title)
                .setContentText(content)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setAutoCancel(true)
                .build();

        manager.notify((int) System.currentTimeMillis(), notification);
    }

    /**
     * 写入日志
     */
    private void writeLog(String message) {
        try {
            File logFile = new File(getExternalFilesDir(null), "monitor_log.txt");
            FileOutputStream fos = new FileOutputStream(logFile, true);
            OutputStreamWriter writer = new OutputStreamWriter(fos);
            writer.write(getCurrentTime() + " | " + message + "\n");
            writer.close();
            fos.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private String getCurrentTime() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        return sdf.format(new Date());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        if (handler != null && monitorTask != null) {
            handler.removeCallbacks(monitorTask);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}