package com.DR.RF.filelogic;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Debug;
import android.os.Environment;
import android.os.PowerManager;
import android.os.Process;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.DisplayMetrics;

import java.io.File;
import java.io.FileInputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Whale AI「系统状态」采集类（0.1.17.0 新增）：电池、内存、存储、网络、设备基础信息。
 *
 * <p>只读采集、不弹窗、不申请权限、不写文件；无需任何运行时权限（ACCESS_NETWORK_STATE 已由
 * Manifest 声明，若被移除则网络段会显示「无法读取网络状态：…」，其他段不受影响）。
 * 所有输出为带数值的中文文本；容量统一按 1024 进制（1 GB = 1024 MB），并在报告开头注明。
 * 采集失败的段会返回带「读取…失败/无法读取…」说明的文本，不会抛出异常。</p>
 *
 * <p>用法：{@code SystemStatusTools.Status s = SystemStatusTools.collect(context, "all");}
 * 或 {@code SystemStatusTools.collectText(context, "battery")}。section 支持
 * null/空/"all"、单个分组（battery/memory/storage/network/device）或逗号分隔的多个分组；
 * 未识别的分组会被忽略并在 summary 末尾说明。</p>
 *
 * <p>兼容性：minSdk 21 / compileSdk 36。所有 API 23+、24+、26+、30+ 的方法都有 SDK_INT 判断；
 * StorageVolume（API 24+）相关代码隔离在 {@code Api24Storage} 内部类中，避免低版本加载该类；
 * 不使用隐藏 API，不读取 SSID/BSSID/MAC/IMEI/运营商等需要额外权限或敏感的信息。</p>
 */
public final class SystemStatusTools {

    /** summary 最大长度（字符数），保证 < 5000。 */
    public static final int MAX_SUMMARY_CHARS = 4800;

    private static final String REPORT_HEADER =
            "WhaleShell 系统状态报告（容量按 1024 进制：1 GB = 1024 MB）";

    private SystemStatusTools() {
    }

    /** 采集结果。所有字段永不为 null；未采集/失败的段为 ""，失败说明写在对应段的文本里。 */
    public static final class Status {
        /** 是否完成采集（参数/Context 合法且没有发生未预期的段级异常）。部分段不可用不影响 true。 */
        public final boolean success;
        /** 失败说明；成功为 ""。 */
        public final String error;
        /** 电池段（含「【电池】」标题）；未采集为 ""。 */
        public final String battery;
        /** 内存段（含「【内存】」标题）；未采集为 ""。 */
        public final String memory;
        /** 存储段（含「【存储】」标题）；未采集为 ""。 */
        public final String storage;
        /** 网络段（含「【网络】」标题）；未采集为 ""。 */
        public final String network;
        /** 设备段（含「【设备】」标题）；未采集为 ""。 */
        public final String device;
        /** 完整中文报告（仅包含被请求的段）；未采集到任何段且无错误时为说明文字。 */
        public final String summary;

        public Status(boolean success, String error, String battery, String memory,
                      String storage, String network, String device, String summary) {
            this.success = success;
            this.error = nonNull(error);
            this.battery = nonNull(battery);
            this.memory = nonNull(memory);
            this.storage = nonNull(storage);
            this.network = nonNull(network);
            this.device = nonNull(device);
            this.summary = nonNull(summary);
        }

        private static String nonNull(String s) {
            return s == null ? "" : s;
        }
    }

    /** 采集全部五段（等价于 collect(context, "all")）。 */
    public static Status collect(Context context) {
        return collect(context, SystemStatusSupport.SECTION_ALL);
    }

    /**
     * 采集系统状态。
     *
     * @param context 建议使用 Application Context；为 null 时返回 success=false 的说明。
     * @param section "all"（默认）/ "battery" / "memory" / "storage" / "network" / "device"，
     *                支持逗号或空白分隔的多个分组；未知分组忽略并在 summary 中说明。
     * @return 永不为 null；字段永不为 null。
     */
    public static Status collect(Context context, String section) {
        // 最外层兜底：任何未预期的异常都转换为 success=false + error，而不是抛给调用方。
        try {
            return collectInternal(context, section);
        } catch (Throwable t) {
            String msg = "读取系统状态失败：" + SystemStatusSupport.errorText(t);
            return new Status(false, msg, "", "", "", "", "", msg);
        }
    }

    private static Status collectInternal(Context context, String section) {
        SystemStatusSupport.SectionPlan plan;
        try {
            plan = SystemStatusSupport.planSections(section);
        } catch (Throwable t) {
            plan = SystemStatusSupport.planSections(null);
        }

        String battery = "";
        String memory = "";
        String storage = "";
        String network = "";
        String device = "";
        String error = "";
        boolean success = true;
        List<String> errors = new ArrayList<String>();

        if (context == null) {
            success = false;
            error = "Context 为空，无法读取系统状态";
        } else {
            if (plan.includes(SystemStatusSupport.SECTION_BATTERY)) {
                try {
                    battery = collectBattery(context);
                } catch (Throwable t) {
                    battery = sectionFailure("电池", t);
                    errors.add("电池：" + SystemStatusSupport.errorText(t));
                }
            }
            if (plan.includes(SystemStatusSupport.SECTION_MEMORY)) {
                try {
                    memory = collectMemory(context);
                } catch (Throwable t) {
                    memory = sectionFailure("内存", t);
                    errors.add("内存：" + SystemStatusSupport.errorText(t));
                }
            }
            if (plan.includes(SystemStatusSupport.SECTION_STORAGE)) {
                try {
                    storage = collectStorage(context);
                } catch (Throwable t) {
                    storage = sectionFailure("存储", t);
                    errors.add("存储：" + SystemStatusSupport.errorText(t));
                }
            }
            if (plan.includes(SystemStatusSupport.SECTION_NETWORK)) {
                try {
                    network = collectNetwork(context);
                } catch (Throwable t) {
                    network = sectionFailure("网络", t);
                    errors.add("网络：" + SystemStatusSupport.errorText(t));
                }
            }
            if (plan.includes(SystemStatusSupport.SECTION_DEVICE)) {
                try {
                    device = collectDevice(context);
                } catch (Throwable t) {
                    device = sectionFailure("设备", t);
                    errors.add("设备：" + SystemStatusSupport.errorText(t));
                }
            }
            if (!errors.isEmpty()) {
                success = false;
                error = SystemStatusSupport.join(errors, "；");
            }
        }

        StringBuilder body = new StringBuilder();
        appendPart(body, battery);
        appendPart(body, memory);
        appendPart(body, storage);
        appendPart(body, network);
        appendPart(body, device);
        if (plan.unknown != null && !plan.unknown.isEmpty()) {
            body.append("未识别的分组：").append(SystemStatusSupport.join(plan.unknown, "、"))
                    .append("（已忽略；可用分组：all、battery、memory、storage、network、device）\n");
        }

        String summary;
        if (body.length() == 0) {
            summary = error.isEmpty() ? "未采集任何系统状态分组。" : "读取系统状态失败：" + error;
        } else {
            StringBuilder sb = new StringBuilder();
            if (!error.isEmpty()) {
                sb.append("读取系统状态时出现错误：").append(error).append('\n');
            }
            sb.append(REPORT_HEADER).append("\n\n").append(body);
            summary = SystemStatusSupport.limitLength(sb.toString().trim(), MAX_SUMMARY_CHARS);
        }
        return new Status(success, error, battery, memory, storage, network, device, summary);
    }

    /** 仅返回完整中文报告（等价于 collect(context, section).summary）。 */
    public static String collectText(Context context, String section) {
        return collect(context, section).summary;
    }

    private static void appendPart(StringBuilder body, String part) {
        if (part == null) {
            return;
        }
        String p = part.trim();
        if (p.isEmpty()) {
            return;
        }
        if (body.length() > 0) {
            body.append('\n');
        }
        body.append(p).append("\n\n");
    }

    private static String sectionFailure(String name, Throwable t) {
        return "【" + name + "】\n读取" + name + "状态失败：" + SystemStatusSupport.errorText(t) + "\n";
    }

    // ==================================================================
    // 电池
    // ==================================================================

    /**
     * 读取电池 sticky 广播。API 33+ 先尝试带 RECEIVER_NOT_EXPORTED 的注册（系统广播不受
     * not-exported 限制）；若返回 null 或抛异常（含个别 ROM 的限制），回退旧的两参数调用
     * （targetSdk 28，不受 API 33+ 新注册要求约束）。都失败返回 null，由调用方回退 BatteryManager。
     */
    private static Intent readBatteryIntent(Context context) {
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Intent sticky = context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED);
                if (sticky != null) {
                    return sticky;
                }
            } catch (Throwable ignored) {
                // 回退旧调用
            }
        }
        try {
            return context.registerReceiver(null, filter);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int intExtra(Intent intent, String name, int fallback) {
        if (intent == null) {
            return fallback;
        }
        try {
            if (!intent.hasExtra(name)) {
                return fallback;
            }
            return intent.getIntExtra(name, fallback);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static String collectBattery(Context context) {
        StringBuilder sb = new StringBuilder("【电池】\n");
        Intent intent = null;
        try {
            intent = readBatteryIntent(context);
        } catch (Throwable ignored) {
        }
        BatteryManager bm = null;
        try {
            Object svc = context.getSystemService(Context.BATTERY_SERVICE);
            if (svc instanceof BatteryManager) {
                bm = (BatteryManager) svc;
            }
        } catch (Throwable ignored) {
        }
        if (intent == null && bm == null) {
            return "【电池】\n无法读取电池信息：系统未提供电池广播或 BatteryManager。\n";
        }

        // 电量百分比：优先 sticky 的 EXTRA_LEVEL/EXTRA_SCALE；缺失/异常时回退 BatteryManager。
        int level = intExtra(intent, BatteryManager.EXTRA_LEVEL, -1);
        int scale = intExtra(intent, BatteryManager.EXTRA_SCALE, -1);
        int percent = -1;
        if (level >= 0 && scale > 0) {
            percent = (int) Math.round(level * 100.0 / scale);
        } else if (level >= 0 && level <= 100) {
            // 个别 ROM 不带 EXTRA_SCALE，此时 LEVEL 已是百分比
            percent = level;
        }
        if ((percent < 0 || percent > 100) && bm != null) {
            try {
                int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (cap >= 0 && cap <= 100) {
                    percent = cap;
                }
            } catch (Throwable ignored) {
            }
        }
        if (percent > 100) {
            percent = 100;
        }
        if (percent < 0) {
            percent = -1;
        }

        // 状态：sticky；缺失且 API 26+ 时尝试 BATTERY_PROPERTY_STATUS。
        int status = intExtra(intent, BatteryManager.EXTRA_STATUS, -1);
        if (status <= 0 && bm != null) {
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    int s = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
                    if (s > 0) {
                        status = s;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        String statusText = status > 0 ? SystemStatusSupport.batteryStatusText(status) : "未知";

        int plugged = intExtra(intent, BatteryManager.EXTRA_PLUGGED, -1);
        String pluggedText = plugged >= 0 ? SystemStatusSupport.batteryPluggedText(plugged) : "未知";

        int temp = intExtra(intent, BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        String tempText = temp != Integer.MIN_VALUE
                ? SystemStatusSupport.formatTemperature(temp) : "未知";

        int voltage = intExtra(intent, BatteryManager.EXTRA_VOLTAGE, -1);
        String voltageText = voltage > 0 ? SystemStatusSupport.formatMillivolts(voltage) : "未知";

        int health = intExtra(intent, BatteryManager.EXTRA_HEALTH, -1);
        String healthText = health > 0 ? SystemStatusSupport.batteryHealthText(health) : "未知";

        String technology = null;
        if (intent != null) {
            try {
                if (intent.hasExtra(BatteryManager.EXTRA_TECHNOLOGY)) {
                    technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);
                }
            } catch (Throwable ignored) {
            }
        }
        technology = SystemStatusSupport.safeText(technology, 40, "未知");

        String powerSaveText = "未知";
        try {
            Object pmObj = context.getSystemService(Context.POWER_SERVICE);
            if (pmObj instanceof PowerManager) {
                powerSaveText = SystemStatusSupport.onOffText(((PowerManager) pmObj).isPowerSaveMode());
            }
        } catch (Throwable ignored) {
        }

        int currentUa = Integer.MIN_VALUE;
        int chargeUah = Integer.MIN_VALUE;
        if (bm != null) {
            try {
                currentUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            } catch (Throwable ignored) {
            }
            try {
                chargeUah = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            } catch (Throwable ignored) {
            }
        }
        String currentText = SystemStatusSupport.formatCurrent(currentUa);
        String powerText = voltage > 0 ? SystemStatusSupport.formatPower(voltage, currentUa) : "";
        String chargeText = SystemStatusSupport.formatChargeCounter(chargeUah);

        sb.append("电量：").append(percent >= 0 ? percent + "%" : "未知").append('\n');
        sb.append("状态：").append(statusText).append('\n');
        sb.append("供电方式：").append(pluggedText).append('\n');
        sb.append("温度：").append(tempText).append('\n');
        sb.append("电压：").append(voltageText).append('\n');
        sb.append("健康状态：").append(healthText).append('\n');
        sb.append("电池技术：").append(technology).append('\n');
        sb.append("省电模式：").append(powerSaveText).append('\n');
        if (!currentText.isEmpty()) {
            // 未充电时也可能是放电电流（符号因设备而异），所以统一叫「电池电流」并在后面注明局限。
            sb.append("电池电流：").append(currentText)
                    .append("；来自 BATTERY_PROPERTY_CURRENT_NOW，部分设备符号/精度不可靠\n");
        }
        if (!powerText.isEmpty()) {
            sb.append("功率估算：").append(powerText).append("（按当前电压 × 电流绝对值估算，仅供参考）\n");
        }
        if (!chargeText.isEmpty()) {
            sb.append("电量计读数：").append(chargeText)
                    .append("；来自 BATTERY_PROPERTY_CHARGE_COUNTER，可作剩余电量估计，部分设备不可用\n");
        }
        if (intent == null) {
            sb.append("注：未能读取电池 sticky 广播，状态/温度/电压/健康等可能不可用；电量来自 BatteryManager。\n");
        }
        if (percent < 0) {
            sb.append("注：电量百分比不可用。\n");
        }
        return sb.toString();
    }

    // ==================================================================
    // 内存
    // ==================================================================

    private static String collectMemory(Context context) {
        StringBuilder sb = new StringBuilder("【内存】\n");
        ActivityManager am = null;
        try {
            Object svc = context.getSystemService(Context.ACTIVITY_SERVICE);
            if (svc instanceof ActivityManager) {
                am = (ActivityManager) svc;
            }
        } catch (Throwable ignored) {
        }

        long total = -1L;
        long avail = -1L;
        long threshold = -1L;
        boolean low = false;
        boolean haveLow = false;
        if (am != null) {
            try {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(info);
                total = info.totalMem;
                avail = info.availMem;
                threshold = info.threshold;
                low = info.lowMemory;
                haveLow = true;
            } catch (Throwable ignored) {
            }
        }

        // /proc/meminfo：可能被 SELinux 限制或字段不全，失败/缺失不影响上面 ActivityManager 的结果。
        SystemStatusSupport.MemInfo kernel = null;
        try {
            String text = readSmallText(new File("/proc/meminfo"), 32768);
            if (text != null) {
                kernel = SystemStatusSupport.parseMeminfo(text);
            }
        } catch (Throwable ignored) {
        }

        // ActivityManager 的 total/avail 拿不到时用 meminfo 兜底。
        if (total <= 0 && kernel != null && kernel.memTotalKb > 0) {
            total = kernel.memTotalKb * 1024L;
        }
        if (avail <= 0 && kernel != null) {
            long kb = kernel.effectiveAvailableKb();
            if (kb >= 0) {
                avail = kb * 1024L;
            }
        }

        if (total > 0) {
            if (avail < 0) {
                avail = 0;
            }
            if (avail > total) {
                avail = total;
            }
            long used = total - avail;
            sb.append("系统总内存：").append(SystemStatusSupport.humanSize(total))
                    .append("（").append(SystemStatusSupport.mbText(total)).append(" MB）\n");
            sb.append("可用内存：").append(SystemStatusSupport.humanSize(avail))
                    .append("（").append(SystemStatusSupport.mbText(avail)).append(" MB）\n");
            sb.append("已用内存：").append(SystemStatusSupport.humanSize(used))
                    .append("（").append(SystemStatusSupport.mbText(used)).append(" MB），使用率 ")
                    .append(SystemStatusSupport.usagePercentText(used, total)).append('\n');
        } else {
            sb.append("系统总内存：未知\n");
            sb.append("可用内存：未知\n");
            sb.append("已用内存：未知\n");
        }
        if (threshold >= 0) {
            sb.append("低内存阈值：").append(SystemStatusSupport.humanSize(threshold))
                    .append("（").append(SystemStatusSupport.mbText(threshold)).append(" MB）\n");
        } else {
            sb.append("低内存阈值：未知\n");
        }
        sb.append("系统低内存标记：")
                .append(haveLow ? (low ? "是（当前处于低内存状态）" : "否") : "未知").append('\n');

        // 本应用占用：PSS（KB）为主，Java 堆作为补充。
        String pssLine = null;
        if (am != null) {
            try {
                Debug.MemoryInfo[] infos = am.getProcessMemoryInfo(new int[]{Process.myPid()});
                if (infos != null && infos.length > 0 && infos[0] != null) {
                    int pssKb = infos[0].getTotalPss();
                    if (pssKb > 0) {
                        long pssBytes = pssKb * 1024L;
                        pssLine = "本应用内存占用（PSS）：约 " + SystemStatusSupport.mbText(pssBytes)
                                + " MB（" + SystemStatusSupport.humanSize(pssBytes) + "）\n";
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        String heapLine = null;
        try {
            Runtime rt = Runtime.getRuntime();
            long usedHeap = rt.totalMemory() - rt.freeMemory();
            long maxHeap = rt.maxMemory();
            heapLine = "本应用 Java 堆：已用 " + SystemStatusSupport.mbText(Math.max(0L, usedHeap))
                    + " MB / 上限 " + (maxHeap > 0 ? SystemStatusSupport.mbText(maxHeap) + " MB" : "未知") + "\n";
        } catch (Throwable ignored) {
        }
        if (pssLine != null) {
            sb.append(pssLine);
        }
        if (heapLine != null) {
            sb.append(heapLine);
        }
        if (pssLine == null && heapLine == null) {
            sb.append("本应用内存占用：未知\n");
        }

        if (kernel != null && kernel.hasData()) {
            List<String> parts = new ArrayList<String>();
            if (kernel.memTotalKb >= 0) {
                parts.add("MemTotal " + SystemStatusSupport.mbText(kernel.memTotalKb * 1024L) + " MB");
            }
            if (kernel.memAvailableKb >= 0) {
                parts.add("MemAvailable " + SystemStatusSupport.mbText(kernel.memAvailableKb * 1024L) + " MB");
            }
            if (kernel.memFreeKb >= 0) {
                parts.add("MemFree " + SystemStatusSupport.mbText(kernel.memFreeKb * 1024L) + " MB");
            }
            if (kernel.swapTotalKb >= 0) {
                parts.add("SwapTotal " + SystemStatusSupport.mbText(kernel.swapTotalKb * 1024L) + " MB");
            }
            if (kernel.swapFreeKb >= 0) {
                parts.add("SwapFree " + SystemStatusSupport.mbText(kernel.swapFreeKb * 1024L) + " MB");
            }
            if (!parts.isEmpty()) {
                sb.append("内核 /proc/meminfo：").append(SystemStatusSupport.join(parts, "；")).append('\n');
                sb.append("注：/proc/meminfo 为内核口径，与 ActivityManager 的数值可能略有差异。\n");
            }
        }
        return sb.toString();
    }

    // ==================================================================
    // 存储
    // ==================================================================

    @SuppressWarnings("deprecation")
    private static String collectStorage(Context context) {
        StringBuilder sb = new StringBuilder("【存储】\n");
        File dataDir = null;
        try {
            dataDir = Environment.getDataDirectory();
        } catch (Throwable ignored) {
        }
        if (dataDir == null) {
            dataDir = new File("/data");
        }
        File extDir = null;
        try {
            // targetSdk 28：/storage/emulated/0 可用；Android 10+ 上该调用仍返回主外部存储目录。
            extDir = Environment.getExternalStorageDirectory();
        } catch (Throwable ignored) {
        }
        if (extDir == null) {
            extDir = new File("/storage/emulated/0");
        }

        long[] data = readSpace(dataDir);
        long[] ext = readSpace(extDir);

        appendSpaceLine(sb, "内部存储（" + dataDir.getAbsolutePath() + "）", data, null);
        if (ext != null) {
            appendSpaceLine(sb, "主外部存储（" + extDir.getAbsolutePath() + "）", ext, null);
        } else {
            String state = "未知";
            try {
                state = Environment.getExternalStorageState();
            } catch (Throwable ignored) {
            }
            sb.append("主外部存储（").append(extDir.getAbsolutePath()).append("）：无法读取容量");
            if (state != null && !state.trim().isEmpty() && !"unknown".equalsIgnoreCase(state.trim())) {
                sb.append("（外部存储状态：").append(SystemStatusSupport.storageStateText(state)).append("）");
            }
            sb.append('\n');
        }

        if (data != null && ext != null && data[0] == ext[0]) {
            sb.append("手机存储总量参考：约 ").append(SystemStatusSupport.humanSize(data[0]))
                    .append("（").append(SystemStatusSupport.mbText(data[0])).append(" MB）；");
            if (data[1] == ext[1]) {
                sb.append("内部存储与主外部存储共享同一数据分区，总容量与可用空间相同，不应相加。\n");
            } else {
                sb.append("内部存储与主外部存储总容量相同（可能共享同一分区），请以各自可用空间为准，不应相加。\n");
            }
        } else if (data != null && ext != null) {
            sb.append("说明：内部存储与主外部存储容量不同（可能为独立存储/外置卡），请分别参考，勿混为同一分区。\n");
        }

        // 所有卷：StorageVolume / getStorageVolumes 均为 API 24+，隔离在 Api24Storage 中。
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                Api24Storage.appendVolumes(context, sb);
            } catch (Throwable t) {
                sb.append("所有卷：无法读取（").append(SystemStatusSupport.errorText(t)).append("）\n");
            }
        } else {
            sb.append("所有卷：Android 6.0 及以下不提供 StorageManager.getStorageVolumes()，仅列出上述分区。\n");
        }
        return sb.toString();
    }

    /**
     * 读取目录所在分区的总字节数与可用字节数；优先 getTotalBytes/getAvailableBytes（API 18+），
     * 失败/返回非正数时回退 blockCount × blockSize。任何异常返回 null。
     */
    private static long[] readSpace(File dir) {
        if (dir == null) {
            return null;
        }
        try {
            if (!dir.exists()) {
                return null;
            }
            StatFs stat = new StatFs(dir.getAbsolutePath());
            long total = 0L;
            long available = 0L;
            try {
                total = stat.getTotalBytes();
                available = stat.getAvailableBytes();
            } catch (Throwable ignored) {
            }
            if (total <= 0) {
                total = stat.getBlockCountLong() * stat.getBlockSizeLong();
                available = stat.getAvailableBlocksLong() * stat.getBlockSizeLong();
            }
            if (total <= 0) {
                return null;
            }
            if (available < 0) {
                available = 0;
            }
            if (available > total) {
                available = total;
            }
            return new long[]{total, available};
        } catch (Throwable t) {
            return null;
        }
    }

    private static void appendSpaceLine(StringBuilder sb, String label, long[] space, String extra) {
        sb.append(label).append("：");
        if (space == null || space[0] <= 0) {
            sb.append("无法读取容量");
            if (extra != null && !extra.isEmpty()) {
                sb.append("（").append(extra).append("）");
            }
            sb.append('\n');
            return;
        }
        long total = space[0];
        long available = Math.max(0L, Math.min(space[1], total));
        long used = total - available;
        sb.append("总 ").append(SystemStatusSupport.humanSize(total))
                .append("（").append(SystemStatusSupport.mbText(total)).append(" MB）");
        sb.append("，可用 ").append(SystemStatusSupport.humanSize(available))
                .append("（").append(SystemStatusSupport.mbText(available)).append(" MB）");
        sb.append("，已用 ").append(SystemStatusSupport.humanSize(used))
                .append("（").append(SystemStatusSupport.mbText(used)).append(" MB）");
        sb.append("，使用率 ").append(SystemStatusSupport.usagePercentText(used, total)).append('\n');
    }

    /**
     * API 24+ 的 StorageVolume 代码隔离在此内部类中（低版本不会加载 android.os.storage.StorageVolume）；
     * 仅在 Build.VERSION.SDK_INT >= 24 时由 collectStorage 调用。
     * getDirectory() 是 API 30 才有的方法，API 24–29 只列元数据、不读容量。
     */
    private static final class Api24Storage {
        private Api24Storage() {
        }

        static void appendVolumes(Context context, StringBuilder sb) {
            if (Build.VERSION.SDK_INT < 24) {
                // 防御性本地判断（调用方 collectStorage 已用 SDK_INT >= 24 守卫），同时便于静态检查识别。
                sb.append("所有卷：当前系统版本不支持 StorageManager.getStorageVolumes()。\n");
                return;
            }
            android.os.storage.StorageManager sm = null;
            try {
                Object svc = context.getSystemService(Context.STORAGE_SERVICE);
                if (svc instanceof android.os.storage.StorageManager) {
                    sm = (android.os.storage.StorageManager) svc;
                }
            } catch (Throwable ignored) {
            }
            if (sm == null) {
                sb.append("所有卷：系统未提供 StorageManager，无法列出。\n");
                return;
            }
            List<android.os.storage.StorageVolume> volumes;
            try {
                volumes = sm.getStorageVolumes();
            } catch (Throwable t) {
                sb.append("所有卷：无法读取（").append(SystemStatusSupport.errorText(t)).append("）\n");
                return;
            }
            if (volumes == null || volumes.isEmpty()) {
                sb.append("所有卷：未发现可列出的存储卷。\n");
                return;
            }
            sb.append("所有卷（StorageManager 列出，仅供参考，请勿与上面的分区容量相加）：\n");
            Set<String> seen = new HashSet<String>();
            int shown = 0;
            for (int i = 0; i < volumes.size() && shown < 8; i++) {
                android.os.storage.StorageVolume volume = volumes.get(i);
                if (volume == null) {
                    continue;
                }
                try {
                    String description = null;
                    try {
                        description = volume.getDescription(context);
                    } catch (Throwable ignored) {
                    }
                    String name = SystemStatusSupport.safeText(description, 48, "未命名卷");

                    boolean primary = false;
                    boolean removable = false;
                    String state = null;
                    String uuid = null;
                    try {
                        primary = volume.isPrimary();
                    } catch (Throwable ignored) {
                    }
                    try {
                        removable = volume.isRemovable();
                    } catch (Throwable ignored) {
                    }
                    try {
                        state = volume.getState();
                    } catch (Throwable ignored) {
                    }
                    try {
                        uuid = volume.getUuid();
                    } catch (Throwable ignored) {
                    }

                    // getDirectory() 是 API 30 才有的方法；低版本不能调用（否则 NoSuchMethodError）。
                    File dir = null;
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            dir = volume.getDirectory();
                        } catch (Throwable ignored) {
                        }
                    }

                    // 去重：优先规范化目录；无目录时用 UUID；再退化为 名称+主卷+可移除+状态。
                    String key;
                    String dirPath = null;
                    String canonical = null;
                    if (dir != null) {
                        try {
                            canonical = dir.getCanonicalPath();
                        } catch (Throwable ignored) {
                        }
                        dirPath = dir.getAbsolutePath();
                        key = "dir:" + (canonical != null ? canonical : dirPath);
                    } else if (uuid != null && !uuid.trim().isEmpty()) {
                        key = "uuid:" + uuid.trim();
                    } else {
                        key = "meta:" + name + "|" + primary + "|" + removable + "|" + state;
                    }
                    if (!seen.add(key)) {
                        continue;
                    }
                    shown++;

                    sb.append("  - ").append(name);
                    List<String> tags = new ArrayList<String>();
                    tags.add(primary ? "主卷" : "非主卷");
                    tags.add(removable ? "可移除" : "不可移除");
                    tags.add("状态 " + SystemStatusSupport.storageStateText(state));
                    sb.append("（").append(SystemStatusSupport.join(tags, "，")).append("）");

                    if (Build.VERSION.SDK_INT < 30) {
                        sb.append("：容量未知（Android 10 以下无法取得卷目录）");
                    } else if (dir == null) {
                        sb.append("：目录不可用（卷可能未挂载或已移除），无法读取容量");
                    } else {
                        long[] space = readSpace(dir);
                        sb.append("：目录 ").append(canonical != null ? canonical : dirPath);
                        if (space == null) {
                            sb.append("，容量无法读取");
                        } else {
                            long total = space[0];
                            long available = Math.max(0L, Math.min(space[1], total));
                            long used = total - available;
                            sb.append("，总 ").append(SystemStatusSupport.humanSize(total));
                            sb.append("，可用 ").append(SystemStatusSupport.humanSize(available));
                            sb.append("，已用 ").append(SystemStatusSupport.humanSize(used));
                            sb.append("（").append(SystemStatusSupport.usagePercentText(used, total)).append("）");
                        }
                    }
                    sb.append('\n');
                } catch (Throwable ignored) {
                }
            }
            if (volumes.size() > shown) {
                sb.append("  - 注：其余卷未列出（最多显示 8 个，或为重复项）。\n");
            }
        }
    }

    // ==================================================================
    // 网络
    // ==================================================================

    private static String collectNetwork(Context context) {
        ConnectivityManager cm;
        try {
            Object svc = context.getSystemService(Context.CONNECTIVITY_SERVICE);
            cm = svc instanceof ConnectivityManager ? (ConnectivityManager) svc : null;
        } catch (Throwable t) {
            return "【网络】\n无法读取网络状态：" + SystemStatusSupport.errorText(t) + "\n";
        }
        if (cm == null) {
            return "【网络】\n无法读取网络状态：系统未提供 ConnectivityManager。\n";
        }
        StringBuilder sb = new StringBuilder();
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                collectNetworkModern(cm, sb);
            } else {
                collectNetworkLegacy(cm, sb);
            }
        } catch (SecurityException se) {
            return "【网络】\n无法读取网络状态：" + SystemStatusSupport.errorText(se)
                    + "（可能缺少 ACCESS_NETWORK_STATE 权限）。\n";
        } catch (Throwable t) {
            return "【网络】\n无法读取网络状态：" + SystemStatusSupport.errorText(t) + "。\n";
        }
        return "【网络】\n" + sb.toString();
    }

    /** API 23+：getActiveNetwork + NetworkCapabilities + LinkProperties。 */
    private static void collectNetworkModern(ConnectivityManager cm, StringBuilder sb) {
        if (Build.VERSION.SDK_INT < 23) {
            // 防御性本地判断（调用方 collectNetwork 已用 SDK_INT >= 23 守卫），同时便于静态检查识别。
            sb.append("网络：无法读取（当前系统版本不支持 getActiveNetwork）\n");
            return;
        }
        boolean metered = false;
        boolean meteredKnown = false;
        try {
            metered = cm.isActiveNetworkMetered();
            meteredKnown = true;
        } catch (SecurityException se) {
            throw se;
        } catch (Throwable ignored) {
        }

        Network active = cm.getActiveNetwork();
        if (active == null) {
            sb.append("网络：未连接\n");
            appendInterfaceList(sb);
            return;
        }

        NetworkCapabilities caps = null;
        try {
            caps = cm.getNetworkCapabilities(active);
        } catch (SecurityException se) {
            throw se;
        } catch (Throwable ignored) {
        }
        LinkProperties lp = null;
        try {
            lp = cm.getLinkProperties(active);
        } catch (SecurityException se) {
            throw se;
        } catch (Throwable ignored) {
        }

        String meterPart = meteredKnown ? (metered ? "；计费" : "；非计费") : "；计费状态未知";
        StringBuilder head = new StringBuilder();
        if (caps != null) {
            boolean wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            boolean cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
            boolean ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            boolean bluetooth = caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH);
            boolean vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            boolean other = !(wifi || cellular || ethernet || bluetooth || vpn);
            String typeText = SystemStatusSupport.networkKindText(
                    wifi, cellular, ethernet, bluetooth, vpn, other);
            boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            boolean validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            head.append(typeText).append("（已连接");
            head.append(hasInternet ? "；已连接互联网" : "；未声明互联网能力");
            if (validated) {
                head.append("；已验证可上网");
            } else if (hasInternet) {
                head.append("；尚未验证可上网");
            }
            head.append(meterPart).append("）");
        } else {
            head.append("已连接（无法读取网络能力与类型").append(meterPart).append("）");
        }
        sb.append("网络：").append(head).append('\n');

        if (lp != null) {
            String iface = "";
            try {
                iface = SystemStatusSupport.safeText(lp.getInterfaceName(), 32, "");
            } catch (Throwable ignored) {
            }
            if (!iface.isEmpty()) {
                sb.append("接口：").append(iface).append('\n');
            }

            List<String> v4 = new ArrayList<String>();
            List<String> v6 = new ArrayList<String>();
            try {
                List<LinkAddress> addresses = lp.getLinkAddresses();
                if (addresses != null) {
                    for (int i = 0; i < addresses.size(); i++) {
                        LinkAddress la = addresses.get(i);
                        if (la == null) {
                            continue;
                        }
                        InetAddress addr = null;
                        try {
                            addr = la.getAddress();
                        } catch (Throwable ignored) {
                        }
                        if (!isUsefulAddress(addr)) {
                            continue;
                        }
                        String text = formatAddress(addr, la.getPrefixLength());
                        if (text == null) {
                            continue;
                        }
                        if (addr instanceof Inet4Address) {
                            addLimited(v4, text, 4);
                        } else if (addr instanceof Inet6Address) {
                            addLimited(v6, text, 3);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            if (!v4.isEmpty()) {
                sb.append("IPv4 地址：").append(SystemStatusSupport.join(v4, "、")).append('\n');
            }
            if (!v6.isEmpty()) {
                sb.append("IPv6 地址：").append(SystemStatusSupport.join(v6, "、")).append('\n');
            }
            if (v4.isEmpty() && v6.isEmpty()) {
                sb.append("IP 地址：链路层未提供可用的 IPv4/全局 IPv6 地址\n");
            }

            List<String> dns = new ArrayList<String>();
            try {
                List<InetAddress> servers = lp.getDnsServers();
                if (servers != null) {
                    for (int i = 0; i < servers.size() && dns.size() < 6; i++) {
                        InetAddress server = servers.get(i);
                        if (server == null) {
                            continue;
                        }
                        String text = formatAddress(server, -1);
                        if (text != null && !dns.contains(text)) {
                            dns.add(text);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            sb.append("DNS：").append(dns.isEmpty() ? "未提供" : SystemStatusSupport.join(dns, "、")).append('\n');

            String domains = "";
            try {
                domains = SystemStatusSupport.safeText(lp.getDomains(), 120, "");
            } catch (Throwable ignored) {
            }
            if (!domains.isEmpty()) {
                sb.append("搜索域：").append(domains).append('\n');
            }
        }

        appendInterfaceList(sb);
    }

    /** API 21–22：只有 getActiveNetworkInfo()/NetworkInfo 可用（旧 API，需要抑制 deprecation 警告）。 */
    @SuppressWarnings("deprecation")
    private static void collectNetworkLegacy(ConnectivityManager cm, StringBuilder sb) {
        boolean metered = false;
        boolean meteredKnown = false;
        try {
            metered = cm.isActiveNetworkMetered();
            meteredKnown = true;
        } catch (SecurityException se) {
            throw se;
        } catch (Throwable ignored) {
        }

        NetworkInfo info = cm.getActiveNetworkInfo();
        boolean connected = info != null && info.isConnected();
        if (!connected) {
            sb.append("网络：未连接\n");
            appendInterfaceList(sb);
            return;
        }

        String typeText = SystemStatusSupport.legacyNetworkTypeText(info.getType());
        String rawType = "";
        try {
            rawType = SystemStatusSupport.safeText(info.getTypeName(), 32, "");
        } catch (Throwable ignored) {
        }
        StringBuilder head = new StringBuilder(typeText).append("（");
        if (!rawType.isEmpty()) {
            head.append("系统类型 ").append(rawType).append("；");
        }
        head.append("已连接");
        head.append(meteredKnown ? (metered ? "；计费" : "；非计费") : "；计费状态未知");
        try {
            head.append(info.isRoaming() ? "；漫游中" : "；非漫游");
        } catch (Throwable ignored) {
        }
        head.append("）");
        sb.append("网络：").append(head).append('\n');
        sb.append("互联网能力：未知（Android 6.0 以下无法校验是否可上网，仅能判断已连接）\n");
        appendInterfaceList(sb);
    }

    /**
     * 枚举非 loopback、isUp 的活动网络接口及其地址（IPv4 / 全局 IPv6，过滤 link-local、回环、组播等）。
     * 不读取硬件地址（MAC）；每个接口最多 4 个 IPv4 + 3 个 IPv6，最多列 8 个接口。任何异常静默跳过。
     */
    private static void appendInterfaceList(StringBuilder sb) {
        List<String> lines = new ArrayList<String>();
        boolean truncated = false;
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en != null) {
                while (en.hasMoreElements()) {
                    NetworkInterface ni;
                    try {
                        ni = en.nextElement();
                    } catch (Throwable t) {
                        continue;
                    }
                    if (ni == null) {
                        continue;
                    }
                    try {
                        if (ni.isLoopback() || !ni.isUp()) {
                            continue;
                        }
                        List<String> v4 = new ArrayList<String>();
                        List<String> v6 = new ArrayList<String>();
                        List<InterfaceAddress> addrs = ni.getInterfaceAddresses();
                        if (addrs != null) {
                            for (int i = 0; i < addrs.size(); i++) {
                                InterfaceAddress ia = addrs.get(i);
                                if (ia == null) {
                                    continue;
                                }
                                InetAddress addr = ia.getAddress();
                                if (!isUsefulAddress(addr)) {
                                    continue;
                                }
                                String text = formatAddress(addr, ia.getNetworkPrefixLength());
                                if (text == null) {
                                    continue;
                                }
                                if (addr instanceof Inet4Address) {
                                    addLimited(v4, text, 4);
                                } else if (addr instanceof Inet6Address) {
                                    addLimited(v6, text, 3);
                                }
                            }
                        }
                        if (v4.isEmpty() && v6.isEmpty()) {
                            continue;
                        }
                        if (lines.size() >= 8) {
                            truncated = true;
                            continue;
                        }
                        String name = SystemStatusSupport.safeText(ni.getName(), 24, "接口");
                        StringBuilder line = new StringBuilder(name).append("：");
                        boolean first = true;
                        if (!v4.isEmpty()) {
                            line.append("IPv4 ").append(SystemStatusSupport.join(v4, "、"));
                            first = false;
                        }
                        if (!v6.isEmpty()) {
                            if (!first) {
                                line.append("；");
                            }
                            line.append("IPv6 ").append(SystemStatusSupport.join(v6, "、"));
                        }
                        lines.add(line.toString());
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (lines.isEmpty()) {
            sb.append("活动网络接口：未发现非回环且已启用的接口\n");
        } else {
            sb.append("活动网络接口：\n");
            for (int i = 0; i < lines.size(); i++) {
                sb.append("  - ").append(lines.get(i)).append('\n');
            }
            if (truncated) {
                sb.append("  - …（接口较多，仅列出前 8 个）\n");
            }
        }
    }

    /** 可作为展示地址：非 null、非回环/任意本地/组播/link-local（含 fe80::），且为 IPv4 或 IPv6。 */
    private static boolean isUsefulAddress(InetAddress addr) {
        if (addr == null) {
            return false;
        }
        try {
            if (addr.isLoopbackAddress() || addr.isAnyLocalAddress()
                    || addr.isMulticastAddress() || addr.isLinkLocalAddress()) {
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
        return addr instanceof Inet4Address || addr instanceof Inet6Address;
    }

    /** 地址 + 可选前缀长度；IPv6 去掉 %scope 后缀；失败返回 null。 */
    private static String formatAddress(InetAddress addr, int prefixLength) {
        if (addr == null) {
            return null;
        }
        String host;
        try {
            host = addr.getHostAddress();
        } catch (Throwable t) {
            return null;
        }
        if (host == null) {
            return null;
        }
        if (addr instanceof Inet6Address) {
            int scope = host.indexOf('%');
            if (scope > 0) {
                host = host.substring(0, scope);
            }
        }
        host = SystemStatusSupport.safeText(host, 64, "");
        if (host.isEmpty()) {
            return null;
        }
        return prefixLength >= 0 ? host + "/" + prefixLength : host;
    }

    private static void addLimited(List<String> bucket, String text, int limit) {
        if (text == null || bucket.size() >= limit || bucket.contains(text)) {
            return;
        }
        bucket.add(text);
    }

    // ==================================================================
    // 设备
    // ==================================================================

    private static String collectDevice(Context context) {
        StringBuilder sb = new StringBuilder("【设备】\n");
        String release = SystemStatusSupport.safeText(Build.VERSION.RELEASE, 32, "未知");
        sb.append("Android 版本：").append(release).append("（API ").append(Build.VERSION.SDK_INT).append("）\n");
        sb.append("品牌：").append(SystemStatusSupport.safeText(Build.BRAND, 40, "未知")).append('\n');
        sb.append("制造商：").append(SystemStatusSupport.safeText(Build.MANUFACTURER, 40, "未知")).append('\n');
        sb.append("型号：").append(SystemStatusSupport.safeText(Build.MODEL, 64, "未知")).append('\n');
        sb.append("设备代号：").append(SystemStatusSupport.safeText(Build.DEVICE, 40, "未知")).append('\n');

        String patch = "未知";
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                patch = SystemStatusSupport.safeText(Build.VERSION.SECURITY_PATCH, 32, "未知");
            } catch (Throwable ignored) {
            }
        } else {
            patch = "未知（Android 6.0 以下不提供）";
        }
        sb.append("安全补丁级别：").append(patch).append('\n');

        List<String> abis = new ArrayList<String>();
        try {
            String[] supported = Build.SUPPORTED_ABIS;
            if (supported != null) {
                for (int i = 0; i < supported.length && abis.size() < 6; i++) {
                    String abi = SystemStatusSupport.safeText(supported[i], 24, "");
                    if (!abi.isEmpty() && !abis.contains(abi)) {
                        abis.add(abi);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        sb.append("支持的 ABI：").append(abis.isEmpty() ? "未知" : SystemStatusSupport.join(abis, "、")).append('\n');

        int cores = 0;
        try {
            cores = Runtime.getRuntime().availableProcessors();
        } catch (Throwable ignored) {
        }
        sb.append("CPU 核心数：").append(cores > 0 ? String.valueOf(cores) : "未知").append('\n');

        long uptime = -1L;
        try {
            uptime = SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {
        }
        sb.append("系统运行时间（自开机起，含深度休眠）：")
                .append(uptime >= 0 ? SystemStatusSupport.formatDuration(uptime) : "未知").append('\n');

        String language = "未知";
        try {
            Locale locale = Locale.getDefault();
            if (locale != null) {
                String tag = null;
                try {
                    tag = locale.toLanguageTag();
                } catch (Throwable ignored) {
                }
                if (tag == null || tag.trim().isEmpty() || "und".equals(tag)) {
                    tag = locale.toString();
                }
                language = SystemStatusSupport.safeText(tag, 40, "未知");
            }
        } catch (Throwable ignored) {
        }
        String zone = "未知";
        try {
            TimeZone tz = TimeZone.getDefault();
            if (tz != null) {
                zone = SystemStatusSupport.safeText(tz.getID(), 48, "未知");
            }
        } catch (Throwable ignored) {
        }
        sb.append("语言：").append(language).append("；时区：").append(zone).append('\n');

        try {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            if (dm != null) {
                sb.append("屏幕分辨率：").append(SystemStatusSupport.formatScreen(
                        dm.widthPixels, dm.heightPixels, dm.densityDpi, dm.density)).append('\n');
            }
        } catch (Throwable ignored) {
        }

        String kernel = "";
        try {
            kernel = SystemStatusSupport.safeText(System.getProperty("os.version"), 120, "");
        } catch (Throwable ignored) {
        }
        if (kernel.isEmpty()) {
            try {
                kernel = SystemStatusSupport.safeText(readSmallText(new File("/proc/version"), 1024), 120, "");
            } catch (Throwable ignored) {
            }
        }
        sb.append("内核版本：").append(kernel.isEmpty() ? "未知" : kernel).append('\n');
        return sb.toString();
    }

    // ==================================================================
    // 通用小工具
    // ==================================================================

    /**
     * 读取小文本文件（/proc/meminfo、/proc/version），最多 maxBytes 字节，UTF-8 解码；
     * 文件不存在/不可读/为目录/读取异常返回 null，不抛异常。
     */
    private static String readSmallText(File file, int maxBytes) {
        if (file == null || !file.exists() || !file.isFile()) {
            return null;
        }
        int limit = Math.max(1, Math.min(maxBytes, 65536));
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] buffer = new byte[limit];
            int offset = 0;
            while (offset < buffer.length) {
                int n = in.read(buffer, offset, buffer.length - offset);
                if (n < 0) {
                    break;
                }
                offset += n;
            }
            if (offset <= 0) {
                return null;
            }
            return new String(buffer, 0, offset, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
