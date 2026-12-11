package com.DR.RF.filelogic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;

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
        com.DR.RF.main.AppState.monitorRunning = true;
        startForegroundService();
        startMonitoring();
    IntentFilter filter = new IntentFilter("ACTION_ADD_PROTECTED_STATE");
    registerReceiver(statusReceiver, filter);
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
     * 启动轮询监控
     */
private void startMonitoring() {
    if (isRunning) return;
    isRunning = true;

    // 加载标记和保护文件的状态
    loadMarkedFilesState();

    handler = new Handler();
    monitorTask = new Runnable() {
        @Override
        public void run() {
            checkMarkedFiles();
            checkProtectedFiles();
            handler.postDelayed(this, 3000);
        }
    };
    handler.post(monitorTask);
}

    /**
     * 加载所有标记文件的初始状态
     */
private void loadMarkedFilesState() {
    SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
    Set<String> markedSet = prefs.getStringSet("marked_files", new HashSet<>());
    Set<String> protectedSet = prefs.getStringSet("protected_files", new HashSet<>());

    Set<String> allFiles = new HashSet<>();
    allFiles.addAll(markedSet);
    allFiles.addAll(protectedSet);

    previousStates.clear();

    for (String path : allFiles) {
        File file = new File(path);
        if (file.exists()) {
            previousStates.put(path, new FileState(file.lastModified(), file.length()));
        } else {
            previousStates.put(path, new FileState(-1, -1));
        }
    }

    writeLog("加载状态完成，标记: " + markedSet.size() + "，保护: " + protectedSet.size());
}
    /**
     * 检查标记文件的变化
     */
    private void checkMarkedFiles() {
    writeLog("===== checkProtectedFiles 被调用，保护文件数量: " +
             getSharedPreferences("file_status", MODE_PRIVATE)
                 .getStringSet("protected_files", new HashSet<>()).size() + " =====");
                 
        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
        Set<String> currentMarkedSet = prefs.getStringSet("marked_files", new HashSet<>());

        if (currentMarkedSet.isEmpty()) {
            
            return;
        }

        // 移除已被取消标记的文件
        Set<String> toRemove = new HashSet<>();
        for (String path : previousStates.keySet()) {
            if (!currentMarkedSet.contains(path)) {
                toRemove.add(path);
            }
        }
        for (String path : toRemove) {
            previousStates.remove(path);
        }

        for (String path : currentMarkedSet) {
            File file = new File(path);
            boolean exists = file.exists();
            long currentMod = exists ? file.lastModified() : -1;
            long currentSize = exists ? file.length() : -1;

            FileState previous = previousStates.get(path);

            if (previous == null) {
                if (exists) {
                    previousStates.put(path, new FileState(currentMod, currentSize));
                } else {
                    previousStates.put(path, new FileState(-1, -1));
                }
                continue;
            }

            if (previous.exists && !exists) {
                String msg = "标记文件已被删除";
                sendNotification(msg, path);
                writeLog(msg + ": " + path);
                previousStates.put(path, new FileState(-1, -1));
            } else if (!previous.exists && exists) {
                String msg = "标记文件已恢复";
                sendNotification(msg, path);
                writeLog(msg + ": " + path);
                previousStates.put(path, new FileState(currentMod, currentSize));
            } else if (exists && (previous.modified != currentMod || previous.size != currentSize)) {
                String msg = "标记文件已被修改";
                sendNotification(msg, path);
                writeLog(msg + ": " + path);
                previousStates.put(path, new FileState(currentMod, currentSize));
            }
        }
    }

    /**
     * 检查受保护文件的变化
     */
   private void checkProtectedFiles() {
    writeLog("===== checkProtectedFiles 开始执行 =====");
    SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
    Set<String> protectedSet = prefs.getStringSet("protected_files", new HashSet<>());

    if (protectedSet.isEmpty()) {
        // 如果没有受保护文件，清空状态避免残留
        previousStates.clear();
        return;
    }

    // 遍历所有受保护文件
    for (String filePath : protectedSet) {
        File file = new File(filePath);
        boolean exists = file.exists();

        // 1️⃣ 如果文件不存在，直接尝试恢复（无论 previous 是否存在）
        if (!exists) {
            writeLog("受保护文件不存在，尝试从备份恢复: " + filePath);
            boolean restored = restoreFromBackup(filePath);
            if (restored) {
                sendNotification("受保护文件已恢复", filePath);
                writeLog("受保护文件已恢复成功: " + filePath);
            } else {
                sendNotification("受保护文件恢复失败", filePath);
                writeLog("受保护文件恢复失败: " + filePath);
            }
            // 更新状态
            File restoredFile = new File(filePath);
            if (restoredFile.exists()) {
                previousStates.put(filePath, new FileState(restoredFile.lastModified(), restoredFile.length()));
            } else {
                previousStates.put(filePath, new FileState(-1, -1));
            }
            continue; // 处理下一个文件
        }

        // 2️⃣ 文件存在时，获取 previous 状态
        long currentMod = file.lastModified();
        long currentSize = file.length();
        FileState previous = previousStates.get(filePath);

        if (previous == null) {
            // 首次检测到该受保护文件，创建备份
            createBackup(file);
            previousStates.put(filePath, new FileState(currentMod, currentSize));
            writeLog("初始化受保护文件状态并创建备份: " + filePath);
        } else if (previous.modified != currentMod || previous.size != currentSize) {
            // 文件被修改，更新备份
            createBackup(file);
            sendNotification("受保护文件已更新备份", filePath);
            writeLog("受保护文件已更新备份: " + filePath);
            previousStates.put(filePath, new FileState(currentMod, currentSize));
        }
    }

    // 3️⃣ 清理：移除已不在保护列表中的文件状态（循环外执行）
    Set<String> toRemove = new HashSet<>();
    for (String path : previousStates.keySet()) {
        if (!protectedSet.contains(path)) {
            toRemove.add(path);
        }
    }
    for (String path : toRemove) {
        previousStates.remove(path);
        writeLog("清理保护状态: " + path);
    }
}
    // ===================== 备份与恢复工具 =====================

    private File getBackupFile(File original) {
        File backupDir = new File(getExternalFilesDir(null), "backup");
        if (!backupDir.exists()) {
            backupDir.mkdirs();
        }
        return new File(backupDir, original.getName() + ".backup");
    }

    private void createBackup(File original) {
        try {
            File backup = getBackupFile(original);
            FileInputStream fis = new FileInputStream(original);
            FileOutputStream fos = new FileOutputStream(backup);
            byte[] buffer = new byte[4096];
            int len;
            while ((len = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, len);
            }
            fos.close();
            fis.close();
            writeLog("备份已创建: " + original.getAbsolutePath());
        } catch (Exception e) {
            writeLog("备份失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private boolean restoreFromBackup(String originalPath) {
    writeLog("尝试恢复："+originalPath);
    try {
        File original = new File(originalPath);
        File backup = getBackupFile(original);
        if (!backup.exists()) {
            writeLog("备份不存在，无法恢复: " + originalPath);
            return false;
        }
        // 如果原文件存在，先删除（防止覆盖失败）
        if (original.exists()) {
            original.delete();
        }
        FileInputStream fis = new FileInputStream(backup);
        FileOutputStream fos = new FileOutputStream(original);
        byte[] buffer = new byte[4096];
        int len;
        while ((len = fis.read(buffer)) != -1) {
            fos.write(buffer, 0, len);
        }
        fos.close();
        fis.close();
        writeLog("文件已恢复: " + originalPath);
        return true;
    } catch (Exception e) {
        writeLog("恢复失败: " + e.getMessage());
        e.printStackTrace();
        return false;
    }
}

    // ===================== 通知与日志 =====================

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
        private void writeErrorLog(String tag, Exception e) {
                try {
                        File logFile = new File(getExternalFilesDir(null), "error_log.txt");
                        FileOutputStream fos = new FileOutputStream(logFile, true);
                        OutputStreamWriter writer = new OutputStreamWriter(fos);
                        writer.write("=== " + tag + " ===\n");
                        writer.write("时间: " + new Date().toString() + "\n");
                        writer.write("异常: " + e.toString() + "\n");
                        for (StackTraceElement elem : e.getStackTrace()) {
                                writer.write("  at " + elem.toString() + "\n");
                        }
                        writer.write("\n");
                        writer.close();
                        fos.close();
                } catch (Exception ex) {
                        ex.printStackTrace();
                }
        }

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

    // ===================== 生命周期 =====================

    @Override
    public void onDestroy() {
        com.DR.RF.main.AppState.monitorRunning = false;
        super.onDestroy();
        isRunning = false;
        if (handler != null && monitorTask != null) {
            handler.removeCallbacks(monitorTask);
        }
        try {
        unregisterReceiver(statusReceiver);
    } catch (Exception e) {
    }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ===================== 内部类 =====================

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
    private BroadcastReceiver statusReceiver = new BroadcastReceiver() {
    @Override
    public void onReceive(Context context, Intent intent) {
        if ("ACTION_ADD_PROTECTED_STATE".equals(intent.getAction())) {
            String path = intent.getStringExtra("file_path");
            if (path != null) {
                File file = new File(path);
                if (file.exists()) {
                    previousStates.put(path, new FileState(file.lastModified(), file.length()));
                    writeLog("通过广播添加保护文件状态: " + path);
                } else {
                    previousStates.put(path, new FileState(-1, -1));
                    writeLog("通过广播添加保护文件状态（不存在）: " + path);
                }
            }
        }
    }
};
}
