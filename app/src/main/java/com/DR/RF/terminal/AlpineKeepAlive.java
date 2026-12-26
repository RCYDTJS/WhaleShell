package com.DR.RF.terminal;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * 后台保活开关：前台服务 + CPU 唤醒锁，让 AI 长任务 / apk 安装 / 终端里的长命令
 * 在用户切到别的 App 或熄屏后尽量不被系统冻结/杀掉。
 *
 * 只是提高存活优先级，不是系统级白名单（鸿蒙/卓易通等仍可能被厂商省电策略限制）。
 */
public final class AlpineKeepAlive {

    public static final String PREF_KEY = "alpine_keepalive";

    private AlpineKeepAlive() {
    }

    public static boolean isEnabled(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        return prefs.getBoolean(PREF_KEY, false);
    }

    public static String label(boolean enabled) {
        return enabled ? "开（前台服务 + CPU 唤醒锁）" : "关";
    }

    /** 仅保存开关偏好（不启动/停止服务）；UI 用它配合 setEnabled 的提示。 */
    public static void setPrefOnly(Context context, boolean enabled) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_KEY, enabled).apply();
    }

    /** 保存开关并立即启动/停止保活服务。 */
    public static void setEnabled(Context context, boolean enabled) {
        setPrefOnly(context, enabled);
        if (enabled) {
            start(context);
        } else {
            stop(context);
        }
    }

    public static void startIfEnabled(Context context) {
        if (isEnabled(context)) {
            start(context);
        }
    }

    /** 启动前台保活服务；不可用时静默失败（开关状态仍保存，用户可再试）。 */
    public static void start(Context context) {
        try {
            Intent intent = new Intent(context, AlpineKeepAliveService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, AlpineKeepAliveService.class));
        } catch (Exception ignored) {
        }
    }
}
