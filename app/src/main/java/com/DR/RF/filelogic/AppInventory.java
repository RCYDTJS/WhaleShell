package com.DR.RF.filelogic;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * 已安装应用枚举。
 *
 * 部分系统（鸿蒙 / 卓易通容器）会限制 PackageManager 的枚举结果，只返回本应用自身；
 * 但 `pm list packages` 仍然可用，所以这里在枚举数量异常少时自动回退到 shell 命令，
 * 再尽量用 PackageManager 补齐名称、图标和版本。
 */
public final class AppInventory {

    public static final class AppEntry {
        public String label;
        public String packageName;
        public String version;
        public boolean system;
        public Drawable icon;
    }

    public static final class Result {
        public final List<AppEntry> apps;
        /** true 表示 PackageManager 被限制，列表来自 pm 命令 */
        public final boolean shellFallback;

        Result(List<AppEntry> apps, boolean shellFallback) {
            this.apps = apps;
            this.shellFallback = shellFallback;
        }
    }

    private AppInventory() {
    }

    public static Result load(Context context) {
        // 排障开关：强制走 shell 枚举（adb 设置 apps_force_shell=true 可复现鸿蒙环境）
        if (context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("apps_force_shell", false)) {
            return loadFromShell(context);
        }
        PackageManager pm = context.getPackageManager();
        List<ApplicationInfo> infos = null;
        try {
            infos = pm.getInstalledApplications(PackageManager.GET_META_DATA);
        } catch (Exception ignored) {
        }
        if (infos != null && infos.size() > 5) {
            return new Result(fromInfos(pm, infos), false);
        }
        return loadFromShell(context);
    }

    /** 强制通过 shell 枚举（自动回退时使用，也方便测试） */
    public static Result loadFromShell(Context context) {
        PackageManager pm = context.getPackageManager();
        Set<String> userPackages = parsePackages(runShell("pm list packages -3"));
        Set<String> systemPackages = parsePackages(runShell("pm list packages -s"));
        Set<String> allPackages = parsePackages(runShell("pm list packages"));
        Set<String> all = new TreeSet<>();
        all.addAll(userPackages);
        all.addAll(systemPackages);
        // pm -3/-s 在部分容器里分类不准，以全量列表兜底，避免漏掉应用
        all.addAll(allPackages);
        if (all.isEmpty()) {
            all.addAll(parsePackages(runShell("pm list packages")));
        }
        List<AppEntry> entries = new ArrayList<>();
        for (String packageName : all) {
            AppEntry entry = new AppEntry();
            entry.packageName = packageName;
            entry.system = systemPackages.contains(packageName)
                    && !userPackages.contains(packageName);
            entry.label = packageName;
            ApplicationInfo info = null;
            try {
                info = pm.getApplicationInfo(packageName, 0);
            } catch (Exception ignored) {
            }
            if (info != null) {
                try {
                    entry.label = pm.getApplicationLabel(info).toString();
                } catch (Exception ignored) {
                }
                try {
                    entry.icon = info.loadIcon(pm);
                } catch (Exception ignored) {
                }
                try {
                    entry.version = pm.getPackageInfo(packageName, 0).versionName;
                } catch (Exception ignored) {
                }
            }
            entries.add(entry);
        }
        sort(entries);
        return new Result(entries, true);
    }

    private static List<AppEntry> fromInfos(PackageManager pm, List<ApplicationInfo> infos) {
        List<AppEntry> entries = new ArrayList<>();
        for (ApplicationInfo info : infos) {
            if (info == null || info.packageName == null) {
                continue;
            }
            AppEntry entry = new AppEntry();
            entry.packageName = info.packageName;
            entry.system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            try {
                entry.label = pm.getApplicationLabel(info).toString();
            } catch (Exception ignored) {
                entry.label = info.packageName;
            }
            try {
                entry.icon = info.loadIcon(pm);
            } catch (Exception ignored) {
            }
            try {
                entry.version = pm.getPackageInfo(info.packageName, 0).versionName;
            } catch (Exception ignored) {
            }
            entries.add(entry);
        }
        sort(entries);
        return entries;
    }

    private static void sort(List<AppEntry> entries) {
        java.util.Collections.sort(entries, new java.util.Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                if (a.system != b.system) {
                    return a.system ? 1 : -1;
                }
                String la = a.label == null ? "" : a.label.toLowerCase(Locale.ROOT);
                String lb = b.label == null ? "" : b.label.toLowerCase(Locale.ROOT);
                return la.compareTo(lb);
            }
        });
    }

    /** 尝试解析启动 Activity，用于 PackageManager.getLaunchIntentForPackage 返回 null 的情况 */
    public static String resolveLauncherComponent(String packageName) {
        List<String> lines = runShell("cmd package resolve-activity --brief " + packageName);
        for (int i = lines.size() - 1; i >= 0; i--) {
            String line = lines.get(i).trim();
            int slash = line.indexOf('/');
            if (slash > 0 && line.indexOf(' ') < 0 && line.length() > slash + 1) {
                return line;
            }
        }
        return null;
    }

    private static Set<String> parsePackages(List<String> lines) {
        Set<String> packages = new HashSet<>();
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String text = line.trim();
            if (text.startsWith("package:")) {
                text = text.substring("package:".length()).trim();
            }
            if (!text.isEmpty() && !text.contains(" ") && !text.startsWith("Error")) {
                packages.add(text);
            }
        }
        return packages;
    }

    private static List<String> runShell(String command) {
        List<String> lines = new ArrayList<>();
        Process process = null;
        Thread watchdog = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", command);
            pb.redirectErrorStream(true);
            pb.environment().put("PATH",
                    "/sbin:/system/sbin:/system/bin:/system/xbin:/vendor/bin");
            process = pb.start();
            final Process running = process;
            watchdog = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(8000);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    if (running.isAlive()) {
                        running.destroy();
                    }
                }
            }, "app-inventory-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
                if (lines.size() > 5000) {
                    break;
                }
            }
            reader.close();
        } catch (Exception ignored) {
        } finally {
            if (watchdog != null) {
                watchdog.interrupt();
            }
            if (process != null) {
                process.destroy();
            }
        }
        return lines;
    }
}
