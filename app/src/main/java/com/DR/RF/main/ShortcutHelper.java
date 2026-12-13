package com.DR.RF.main;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;

import com.DR.RF.R;

import java.io.File;

/**
 * 把文件 / 文件夹固定到桌面：点快捷方式直接打开「文件」页并跳到对应位置。
 *
 * Android 8.0+ 用 ShortcutManager.requestPinShortcut（会弹系统确认框）；
 * 更老的系统退回到 launcher 的 INSTALL_SHORTCUT 广播（部分桌面可能不支持）。
 */
public final class ShortcutHelper {

    /** MainActivity 读取这个 extra，直接跳到目标路径 */
    public static final String EXTRA_START_PATH = "start_path";

    private static final int MAX_LABEL = 10;

    private ShortcutHelper() {
    }

    /**
     * 请求创建快捷方式。
     *
     * @return 给用户看的提示文字
     */
    public static String create(Context context, File target) {
        if (target == null) {
            return "没有选中文件";
        }
        String label = buildLabel(target.getName());
        Intent launch = buildIntent(context, target);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ShortcutManager manager =
                    (ShortcutManager) context.getSystemService(Context.SHORTCUT_SERVICE);
            if (manager != null && manager.isRequestPinShortcutSupported()) {
                try {
                    ShortcutInfo info = new ShortcutInfo.Builder(context, buildId(target))
                            .setShortLabel(label)
                            .setLongLabel(target.getAbsolutePath())
                            .setIcon(Icon.createWithResource(context, R.mipmap.icon_launcher))
                            .setIntent(launch)
                            .build();
                    if (manager.requestPinShortcut(info, null)) {
                        return "已请求创建桌面快捷方式，请在桌面弹出的提示里确认";
                    }
                } catch (Exception ignored) {
                    // 某些系统实现会抛异常，退回旧方式
                }
            }
        }
        return legacyShortcut(context, label, launch);
    }

    private static Intent buildIntent(Context context, File target) {
        Intent launch = new Intent(context, MainActivity.class);
        launch.setAction(Intent.ACTION_VIEW);
        launch.putExtra(EXTRA_START_PATH, target.getAbsolutePath());
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return launch;
    }

    private static String buildId(File target) {
        return "whale_" + Integer.toHexString(target.getAbsolutePath().hashCode());
    }

    private static String buildLabel(String name) {
        String value = name == null || name.trim().isEmpty() ? "WhaleShell" : name.trim();
        return value.length() <= MAX_LABEL ? value : value.substring(0, MAX_LABEL) + "…";
    }

    /** Android 7.x 及更老的桌面：发 INSTALL_SHORTCUT 广播 */
    @SuppressWarnings("deprecation")
    private static String legacyShortcut(Context context, String label, Intent launch) {
        try {
            Intent intent = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
            intent.putExtra(Intent.EXTRA_SHORTCUT_INTENT, launch);
            intent.putExtra(Intent.EXTRA_SHORTCUT_NAME, label);
            intent.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                    Intent.ShortcutIconResource.fromContext(context, R.mipmap.icon_launcher));
            intent.putExtra("duplicate", false);
            context.sendBroadcast(intent);
            return "已发送创建快捷方式请求（若桌面没出现，可长按桌面手动添加）";
        } catch (Exception e) {
            return "创建快捷方式失败：" + e.getMessage();
        }
    }
}
