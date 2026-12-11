package com.DR.RF.page;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.main.AppState;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 进程管理：顶部切换「本应用 / 系统应用」。
 *
 * 本应用：WhaleShell 自己的进程信息（PID、内存、线程、运行时长）和正在运行的任务；
 * 系统应用：设备内存、已安装应用数，以及最近使用过的其他应用。
 *
 * 说明：Android 不允许普通 App 直接枚举其他应用的进程，只能通过「使用情况访问」
 * 读取最近使用记录，因此这里展示的是“最近使用”，并给出授权入口。
 */
public class ProcessActivity extends AppCompatActivity {

    private static final int TAB_APP = 0;
    private static final int TAB_SYSTEM = 1;

    private LinearLayout taskContainer;
    private ListView otherAppsList;
    private LinearLayout permissionLayout;
    private TextView usageNote;

    private View tabApp;
    private View tabSystem;
    private TextView textTabApp;
    private TextView textTabSystem;
    private View indApp;
    private View indSystem;
    private View pageApp;
    private View pageSystem;

    private TextView statPid;
    private TextView statMemory;
    private TextView statThreads;
    private TextView statUptime;
    private TextView statInstalled;
    private TextView statRam;

    private int currentTab = TAB_APP;

    private final List<OtherApp> otherApps = new ArrayList<>();
    private OtherAppAdapter otherAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_process);

        taskContainer = findViewById(R.id.task_container);
        otherAppsList = findViewById(R.id.lv_other_apps);
        permissionLayout = findViewById(R.id.layout_usage_permission);
        usageNote = findViewById(R.id.tv_usage_note);

        tabApp = findViewById(R.id.tab_app);
        tabSystem = findViewById(R.id.tab_system);
        textTabApp = findViewById(R.id.tv_tab_app);
        textTabSystem = findViewById(R.id.tv_tab_system);
        indApp = findViewById(R.id.ind_app);
        indSystem = findViewById(R.id.ind_system);
        pageApp = findViewById(R.id.page_app);
        pageSystem = findViewById(R.id.page_system);

        statPid = findViewById(R.id.tv_stat_pid);
        statMemory = findViewById(R.id.tv_stat_memory);
        statThreads = findViewById(R.id.tv_stat_threads);
        statUptime = findViewById(R.id.tv_stat_uptime);
        statInstalled = findViewById(R.id.tv_stat_installed);
        statRam = findViewById(R.id.tv_stat_ram);

        findViewById(R.id.btn_process_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.btn_process_refresh).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshAll();
            }
        });
        findViewById(R.id.btn_usage_permission).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                } catch (Exception ignored) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
            }
        });

        tabApp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(TAB_APP);
            }
        });
        tabSystem.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(TAB_SYSTEM);
            }
        });

        otherAdapter = new OtherAppAdapter();
        otherAppsList.setAdapter(otherAdapter);
        otherAppsList.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                OtherApp app = otherApps.get(position);
                try {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.parse("package:" + app.packageName));
                    startActivity(intent);
                } catch (Exception ignored) {
                }
            }
        });

        selectTab(TAB_APP);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
    }

    /** 切换顶部标签：本应用 / 系统应用 */
    private void selectTab(int tab) {
        currentTab = tab;
        boolean app = tab == TAB_APP;
        pageApp.setVisibility(app ? View.VISIBLE : View.GONE);
        pageSystem.setVisibility(app ? View.GONE : View.VISIBLE);

        textTabApp.setTextColor(getResources().getColor(
                app ? R.color.app_accent : R.color.app_text_secondary));
        textTabSystem.setTextColor(getResources().getColor(
                app ? R.color.app_text_secondary : R.color.app_accent));
        textTabApp.setTypeface(null, app ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        textTabSystem.setTypeface(null, app ? android.graphics.Typeface.NORMAL : android.graphics.Typeface.BOLD);
        indApp.setVisibility(app ? View.VISIBLE : View.INVISIBLE);
        indSystem.setVisibility(app ? View.INVISIBLE : View.VISIBLE);
    }

    private void refreshAll() {
        refreshOwnStats();
        refreshTasks();
        refreshSystemStats();
        refreshOtherApps();
    }

    /** 本应用进程信息：PID / PSS 内存 / 线程数 / 运行时长 */
    private void refreshOwnStats() {
        if (statPid != null) {
            statPid.setText(String.valueOf(Process.myPid()));
        }
        if (statMemory != null) {
            statMemory.setText(readOwnMemory());
        }
        if (statThreads != null) {
            statThreads.setText(String.valueOf(Thread.getAllStackTraces().size()));
        }
        if (statUptime != null) {
            long uptime = AppState.appStartedElapsed > 0
                    ? SystemClock.elapsedRealtime() - AppState.appStartedElapsed : 0;
            statUptime.setText(formatDuration(uptime));
        }
    }

    private String readOwnMemory() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return "—";
            }
            Debug.MemoryInfo[] infos = am.getProcessMemoryInfo(new int[]{Process.myPid()});
            if (infos == null || infos.length == 0) {
                return "—";
            }
            int pssKb = infos[0].getTotalPss();
            if (pssKb <= 0) {
                return "—";
            }
            return String.format(Locale.ROOT, "%.1f MB", pssKb / 1024.0);
        } catch (Exception e) {
            return "—";
        }
    }

    /** 系统信息：已安装应用数、可用内存 */
    private void refreshSystemStats() {
        if (statInstalled != null) {
            int count = 0;
            try {
                count = getPackageManager().getInstalledPackages(0).size();
            } catch (Exception ignored) {
            }
            statInstalled.setText(String.valueOf(count));
        }
        if (statRam != null) {
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                if (am != null) {
                    am.getMemoryInfo(info);
                    statRam.setText(String.format(Locale.ROOT, "%.1f / %.1f GB",
                            info.availMem / 1073741824.0, info.totalMem / 1073741824.0));
                }
            } catch (Exception e) {
                statRam.setText("—");
            }
        }
    }

    private void refreshTasks() {
        taskContainer.removeAllViews();
        addTask("文件扫描",
                AppState.scanning
                        ? (AppState.scanDetail.isEmpty() ? "正在扫描文件…" : AppState.scanDetail)
                        : (AppState.lastScanFinishedAt > 0
                        ? "上次扫描：" + formatTime(AppState.lastScanFinishedAt) : "未运行"),
                AppState.scanning);
        addTask("Whale AI 回复",
                AppState.aiBusy
                        ? (AppState.aiDetail.isEmpty() ? "正在回复…" : AppState.aiDetail)
                        : "空闲",
                AppState.aiBusy);
        addTask("终端会话",
                AppState.terminalRunning
                        ? (AppState.terminalDetail.isEmpty() ? "终端运行中" : AppState.terminalDetail)
                        : "未运行",
                AppState.terminalRunning);
        addTask("文件监控服务",
                AppState.monitorRunning ? "后台监控中" : "未运行",
                AppState.monitorRunning);
        addTask("更新下载",
                AppState.updating
                        ? (AppState.updateDetail.isEmpty() ? "正在下载更新…" : AppState.updateDetail)
                        : "空闲",
                AppState.updating);
    }

    private void addTask(String title, String detail, boolean running) {
        View row = LayoutInflater.from(this).inflate(R.layout.list_item_task, taskContainer, false);
        TextView titleView = row.findViewById(R.id.tv_task_title);
        TextView detailView = row.findViewById(R.id.tv_task_detail);
        TextView statusView = row.findViewById(R.id.tv_task_status);
        titleView.setText(title);
        detailView.setText(detail);
        statusView.setText(running ? "运行中" : "空闲");
        statusView.setTextColor(getResources().getColor(
                running ? R.color.app_accent : R.color.app_text_secondary));
        taskContainer.addView(row);
    }

    private void refreshOtherApps() {
        if (!hasUsageAccess()) {
            permissionLayout.setVisibility(View.VISIBLE);
            otherAppsList.setVisibility(View.GONE);
            usageNote.setText("授权后可以查看最近 30 分钟内使用过的其他应用");
            otherApps.clear();
            otherAdapter.notifyDataSetChanged();
            return;
        }
        permissionLayout.setVisibility(View.GONE);
        otherAppsList.setVisibility(View.VISIBLE);
        usageNote.setText("系统限制：只能读取最近使用记录，无法直接列出后台进程");

        otherApps.clear();
        UsageStatsManager manager = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        if (manager != null) {
            long end = System.currentTimeMillis();
            long begin = end - 30L * 60 * 1000;
            UsageEvents events = manager.queryEvents(begin, end);
            Map<String, Long> lastUsed = new HashMap<>();
            if (events != null) {
                UsageEvents.Event event = new UsageEvents.Event();
                while (events.hasNextEvent()) {
                    events.getNextEvent(event);
                    if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                        lastUsed.put(event.getPackageName(), event.getTimeStamp());
                    }
                }
            }
            PackageManager pm = getPackageManager();
            for (Map.Entry<String, Long> entry : lastUsed.entrySet()) {
                String packageName = entry.getKey();
                if (packageName == null || packageName.equals(getPackageName())) {
                    continue;
                }
                try {
                    ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
                    OtherApp app = new OtherApp();
                    app.packageName = packageName;
                    app.label = pm.getApplicationLabel(info).toString();
                    app.icon = info.loadIcon(pm);
                    app.lastUsed = entry.getValue();
                    otherApps.add(app);
                } catch (Exception ignored) {
                }
            }
        }
        Collections.sort(otherApps, new Comparator<OtherApp>() {
            @Override
            public int compare(OtherApp a, OtherApp b) {
                return Long.compare(b.lastUsed, a.lastUsed);
            }
        });
        if (otherApps.size() > 30) {
            otherApps.subList(30, otherApps.size()).clear();
        }
        otherAdapter.notifyDataSetChanged();
    }

    private boolean hasUsageAccess() {
        try {
            AppOpsManager appOps = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
            if (appOps == null) {
                return false;
            }
            int mode;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName());
            } else {
                mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private static String formatTime(long time) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(time));
    }

    private static String formatDuration(long millis) {
        if (millis <= 0) {
            return "—";
        }
        long seconds = millis / 1000;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        if (hours > 0) {
            return hours + " 小时 " + minutes + " 分";
        }
        if (minutes > 0) {
            return minutes + " 分 " + (seconds % 60) + " 秒";
        }
        return seconds + " 秒";
    }

    private static final class OtherApp {
        String label;
        String packageName;
        long lastUsed;
        Drawable icon;
    }

    private final class OtherAppAdapter extends BaseAdapter {
        private LayoutInflater inflater;

        @Override
        public int getCount() {
            return otherApps.size();
        }

        @Override
        public Object getItem(int position) {
            return otherApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                if (inflater == null) {
                    inflater = LayoutInflater.from(ProcessActivity.this);
                }
                convertView = inflater.inflate(R.layout.list_item_app, parent, false);
            }
            OtherApp app = otherApps.get(position);
            ImageView iconView = convertView.findViewById(R.id.iv_app_icon);
            TextView nameView = convertView.findViewById(R.id.tv_app_name);
            TextView packageView = convertView.findViewById(R.id.tv_app_package);
            TextView badgeView = convertView.findViewById(R.id.tv_app_badge);
            if (app.icon != null) {
                iconView.setImageDrawable(app.icon);
            } else {
                iconView.setImageResource(R.drawable.ic_file);
            }
            nameView.setText(app.label);
            packageView.setText(app.packageName + " · 最近使用 " + formatTime(app.lastUsed));
            badgeView.setVisibility(View.GONE);
            return convertView;
        }
    }
}
