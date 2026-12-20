package com.DR.RF.filelogic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@link SystemStatusTools} 的纯 Java 辅助类：单位/时长/电池/网络/存储状态映射、section 解析、
 * /proc/meminfo 解析与文本清洗。
 *
 * <p>本类不引用任何 android.* 类型，也不使用 Android 高版本才有的 Java 库 API
 * （如 String.join / List.of），可直接在 JVM JUnit 中测试；数值常量与 android.os.BatteryManager、
 * android.net.NetworkCapabilities、android.net.ConnectivityManager 中的常量保持一致。</p>
 */
public final class SystemStatusSupport {

    private SystemStatusSupport() {
    }

    public static final String SECTION_ALL = "all";
    public static final String SECTION_BATTERY = "battery";
    public static final String SECTION_MEMORY = "memory";
    public static final String SECTION_STORAGE = "storage";
    public static final String SECTION_NETWORK = "network";
    public static final String SECTION_DEVICE = "device";

    /** 固定输出顺序（与用户传入的先后顺序无关，保证 summary 稳定）。 */
    public static final String[] SECTION_ORDER = {
            SECTION_BATTERY, SECTION_MEMORY, SECTION_STORAGE, SECTION_NETWORK, SECTION_DEVICE
    };

    // ---- 与 android.os.BatteryManager 一致的常量值（纯 Java 副本，避免依赖 Android） ----
    public static final int BATTERY_STATUS_UNKNOWN = 1;
    public static final int BATTERY_STATUS_CHARGING = 2;
    public static final int BATTERY_STATUS_DISCHARGING = 3;
    public static final int BATTERY_STATUS_NOT_CHARGING = 4;
    public static final int BATTERY_STATUS_FULL = 5;

    public static final int BATTERY_HEALTH_UNKNOWN = 1;
    public static final int BATTERY_HEALTH_GOOD = 2;
    public static final int BATTERY_HEALTH_OVERHEAT = 3;
    public static final int BATTERY_HEALTH_DEAD = 4;
    public static final int BATTERY_HEALTH_OVER_VOLTAGE = 5;
    public static final int BATTERY_HEALTH_UNSPECIFIED_FAILURE = 6;
    public static final int BATTERY_HEALTH_COLD = 7;

    public static final int BATTERY_PLUGGED_AC = 1;
    public static final int BATTERY_PLUGGED_USB = 2;
    public static final int BATTERY_PLUGGED_WIRELESS = 4;
    public static final int BATTERY_PLUGGED_DOCK = 8;

    // ---- 与 android.net.NetworkCapabilities.TRANSPORT_* 一致的常量值 ----
    public static final int TRANSPORT_CELLULAR = 0;
    public static final int TRANSPORT_WIFI = 1;
    public static final int TRANSPORT_BLUETOOTH = 2;
    public static final int TRANSPORT_ETHERNET = 3;
    public static final int TRANSPORT_VPN = 4;
    public static final int TRANSPORT_WIFI_AWARE = 5;
    public static final int TRANSPORT_LOWPAN = 6;
    public static final int TRANSPORT_USB = 8;
    public static final int TRANSPORT_THREAD = 9;
    public static final int TRANSPORT_SATELLITE = 10;

    // ---- 与 android.net.ConnectivityManager.TYPE_* 一致的旧版网络类型常量值 ----
    public static final int LEGACY_TYPE_MOBILE = 0;
    public static final int LEGACY_TYPE_WIFI = 1;
    public static final int LEGACY_TYPE_WIMAX = 6;
    public static final int LEGACY_TYPE_BLUETOOTH = 7;
    public static final int LEGACY_TYPE_ETHERNET = 9;
    public static final int LEGACY_TYPE_VPN = 17;

    /** 超过该绝对值（µA）的 BATTERY_PROPERTY_CURRENT_NOW 读数视为明显异常，不展示（20 A）。 */
    public static final long MAX_REASONABLE_CURRENT_UA = 20000000L;
    /** 超过该值（µAh）的 BATTERY_PROPERTY_CHARGE_COUNTER 读数视为明显异常，不展示（100000 mAh）。 */
    public static final long MAX_REASONABLE_CHARGE_UAH = 100000000L;

    // ------------------------------------------------------------------
    // 大小 / 占比 / 时长
    // ------------------------------------------------------------------

    /**
     * 1024 进制的人类可读大小，例如 "0 B" / "512 B" / "1.5 KB" / "511.6 MB" / "1.77 GB" / "1.00 TB"。
     * 负数按 0 处理。
     */
    public static String humanSize(long bytes) {
        if (bytes < 0) {
            bytes = 0;
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        double gb = mb / 1024.0;
        if (gb < 1024.0) {
            return String.format(Locale.ROOT, "%.2f GB", gb);
        }
        return String.format(Locale.ROOT, "%.2f TB", gb / 1024.0);
    }

    /** 把字节数折算为 MB（1024 进制）的纯数字文本，保留 1 位小数；用于同时给出原始 MB 值。负数按 0 处理。 */
    public static String mbText(long bytes) {
        if (bytes < 0) {
            bytes = 0;
        }
        return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0);
    }

    /** part 占 total 的百分比，限制在 [0, 100]；total <= 0 返回 0。 */
    public static double ratioPercent(long part, long total) {
        if (total <= 0) {
            return 0.0;
        }
        double percent = part * 100.0 / total;
        if (percent < 0.0) {
            return 0.0;
        }
        if (percent > 100.0) {
            return 100.0;
        }
        return percent;
    }

    /** 例如 "58.5%"；total <= 0 返回 "未知"。 */
    public static String usagePercentText(long used, long total) {
        if (total <= 0) {
            return "未知";
        }
        return String.format(Locale.ROOT, "%.1f%%", ratioPercent(used, total));
    }

    /**
     * 把毫秒时长格式化为「x 天 x 小时 x 分钟」；不足 1 分钟返回「不足 1 分钟」。
     * 例：3,600,000 -> "1 小时 0 分钟"；90,060,000 -> "1 天 1 小时 1 分钟"。
     */
    public static String formatDuration(long millis) {
        if (millis < 0) {
            millis = 0;
        }
        long totalMinutes = millis / 60000L;
        if (totalMinutes <= 0) {
            return "不足 1 分钟";
        }
        long days = totalMinutes / 1440L;
        long hours = (totalMinutes % 1440L) / 60L;
        long minutes = totalMinutes % 60L;
        StringBuilder sb = new StringBuilder();
        if (days > 0) {
            sb.append(days).append(" 天 ").append(hours).append(" 小时 ").append(minutes).append(" 分钟");
        } else if (hours > 0) {
            sb.append(hours).append(" 小时 ").append(minutes).append(" 分钟");
        } else {
            sb.append(minutes).append(" 分钟");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 电池映射/格式化
    // ------------------------------------------------------------------

    /** 电池状态：充电中 / 放电中 / 未充电 / 已充满 / 未知。 */
    public static String batteryStatusText(int status) {
        switch (status) {
            case BATTERY_STATUS_CHARGING:
                return "充电中";
            case BATTERY_STATUS_DISCHARGING:
                return "放电中";
            case BATTERY_STATUS_NOT_CHARGING:
                return "未充电";
            case BATTERY_STATUS_FULL:
                return "已充满";
            case BATTERY_STATUS_UNKNOWN:
                return "未知";
            default:
                return "未知（status=" + status + "）";
        }
    }

    /** 电池健康状态：良好 / 过热 / 损坏（已失效） / 电压过高 / 未知故障 / 过冷 / 未知。 */
    public static String batteryHealthText(int health) {
        switch (health) {
            case BATTERY_HEALTH_GOOD:
                return "良好";
            case BATTERY_HEALTH_OVERHEAT:
                return "过热";
            case BATTERY_HEALTH_DEAD:
                return "损坏（已失效）";
            case BATTERY_HEALTH_OVER_VOLTAGE:
                return "电压过高";
            case BATTERY_HEALTH_UNSPECIFIED_FAILURE:
                return "未知故障";
            case BATTERY_HEALTH_COLD:
                return "过冷";
            case BATTERY_HEALTH_UNKNOWN:
                return "未知";
            default:
                return "未知（health=" + health + "）";
        }
    }

    /**
     * 供电方式映射（BatteryManager.EXTRA_PLUGGED）。0 表示未接电源（靠电池供电）；
     * 支持 AC / USB / 无线 / 底座及其位组合。未知返回含「未知」的说明。
     */
    public static String batteryPluggedText(int plugged) {
        if (plugged == 0) {
            return "电池（未接电源）";
        }
        if (plugged < 0) {
            return "未知";
        }
        StringBuilder sb = new StringBuilder();
        if ((plugged & BATTERY_PLUGGED_AC) != 0) {
            appendToken(sb, "AC 充电器");
        }
        if ((plugged & BATTERY_PLUGGED_USB) != 0) {
            appendToken(sb, "USB");
        }
        if ((plugged & BATTERY_PLUGGED_WIRELESS) != 0) {
            appendToken(sb, "无线充电");
        }
        if ((plugged & BATTERY_PLUGGED_DOCK) != 0) {
            appendToken(sb, "底座");
        }
        if (sb.length() == 0) {
            return "未知（plugged=" + plugged + "）";
        }
        return sb.toString();
    }

    private static void appendToken(StringBuilder sb, String token) {
        if (sb.length() > 0) {
            sb.append(" + ");
        }
        sb.append(token);
    }

    /** EXTRA_TEMPERATURE 的单位是 0.1°C；例如 305 -> "30.5°C"；Integer.MIN_VALUE -> "未知"。 */
    public static String formatTemperature(int tenthsCelsius) {
        if (tenthsCelsius == Integer.MIN_VALUE) {
            return "未知";
        }
        return String.format(Locale.ROOT, "%.1f°C", tenthsCelsius / 10.0);
    }

    /** EXTRA_VOLTAGE 的单位是 mV；<= 0 或 Integer.MIN_VALUE 视为未知。 */
    public static String formatMillivolts(int millivolts) {
        if (millivolts <= 0 || millivolts == Integer.MIN_VALUE) {
            return "未知";
        }
        return millivolts + " mV";
    }

    /**
     * BATTERY_PROPERTY_CURRENT_NOW 的读数（µA）格式化为带方向、标注「约」的文本。
     *
     * <p>按 Android 文档，正值为流入电池方向、负值为流出电池方向；不少设备存在符号反转或精度问题，
     * 所以只展示绝对值与方向，并建议调用方追加「符号/精度不可靠」的说明。
     * 读数为 0、Integer.MIN_VALUE（不支持）或绝对值超过 20 A 时返回 ""（不展示）。</p>
     */
    public static String formatCurrent(int microamps) {
        if (microamps == 0 || microamps == Integer.MIN_VALUE) {
            return "";
        }
        long absUa = Math.abs((long) microamps);
        if (absUa > MAX_REASONABLE_CURRENT_UA) {
            return "";
        }
        String direction = microamps > 0 ? "流入电池方向" : "流出电池方向";
        return String.format(Locale.ROOT, "约 %.0f mA（%s）", absUa / 1000.0, direction);
    }

    /**
     * 由电压（mV）与电流（µA）估算功率，返回如 "约 2.00 W"；数据不可用/异常时返回 ""。
     * 使用电流绝对值，正负方向由 {@link #formatCurrent(int)} 说明；只作参考。
     */
    public static String formatPower(int millivolts, int microamps) {
        if (millivolts <= 0 || microamps == 0 || microamps == Integer.MIN_VALUE) {
            return "";
        }
        long absUa = Math.abs((long) microamps);
        if (absUa > MAX_REASONABLE_CURRENT_UA) {
            return "";
        }
        double watts = (millivolts / 1000.0) * (absUa / 1000000.0);
        return String.format(Locale.ROOT, "约 %.2f W", watts);
    }

    /**
     * BATTERY_PROPERTY_CHARGE_COUNTER 的读数（µAh）换算成 mAh，返回
     * "约 4500 mAh（原始读数 4500000 µAh）"；<= 0、Integer.MIN_VALUE 或超过 100000 mAh 视为不可用，返回 ""。
     */
    public static String formatChargeCounter(int microAmpHours) {
        if (microAmpHours <= 0 || microAmpHours == Integer.MIN_VALUE) {
            return "";
        }
        long uah = (long) microAmpHours;
        if (uah > MAX_REASONABLE_CHARGE_UAH) {
            return "";
        }
        return String.format(Locale.ROOT, "约 %.0f mAh（原始读数 %d µAh）", uah / 1000.0, microAmpHours);
    }

    /** 布尔开关的中文文本。 */
    public static String onOffText(boolean on) {
        return on ? "开启" : "关闭";
    }

    // ------------------------------------------------------------------
    // 网络映射
    // ------------------------------------------------------------------

    /** NetworkCapabilities.TRANSPORT_* 数值 -> 中文名称（未识别返回「其他（transport=N）」）。 */
    public static String transportLabel(int transport) {
        switch (transport) {
            case TRANSPORT_CELLULAR:
                return "移动数据";
            case TRANSPORT_WIFI:
                return "Wi-Fi";
            case TRANSPORT_BLUETOOTH:
                return "蓝牙网络";
            case TRANSPORT_ETHERNET:
                return "以太网";
            case TRANSPORT_VPN:
                return "VPN";
            case TRANSPORT_WIFI_AWARE:
                return "Wi-Fi Aware";
            case TRANSPORT_LOWPAN:
                return "LoWPAN";
            case TRANSPORT_USB:
                return "USB";
            case TRANSPORT_THREAD:
                return "Thread";
            case TRANSPORT_SATELLITE:
                return "卫星网络";
            default:
                return "其他（transport=" + transport + "）";
        }
    }

    /**
     * 根据 NetworkCapabilities 的 transport 判断结果给出网络类型文本。
     * 优先级：Wi-Fi > 以太网 > 移动数据 > 蓝牙网络 > VPN > 其他网络 > 未知网络；
     * 当基础类型不是 VPN 且同时存在 VPN transport 时追加「（VPN）」。
     */
    public static String networkKindText(boolean wifi, boolean cellular, boolean ethernet,
                                         boolean bluetooth, boolean vpn, boolean other) {
        String base;
        if (wifi) {
            base = transportLabel(TRANSPORT_WIFI);
        } else if (ethernet) {
            base = transportLabel(TRANSPORT_ETHERNET);
        } else if (cellular) {
            base = transportLabel(TRANSPORT_CELLULAR);
        } else if (bluetooth) {
            base = transportLabel(TRANSPORT_BLUETOOTH);
        } else if (vpn) {
            base = transportLabel(TRANSPORT_VPN);
        } else if (other) {
            base = "其他网络";
        } else {
            base = "未知网络";
        }
        String vpnLabel = transportLabel(TRANSPORT_VPN);
        if (vpn && !base.equals(vpnLabel)) {
            base = base + "（" + vpnLabel + "）";
        }
        return base;
    }

    /**
     * API 23 以下 NetworkInfo.getType() 的旧版网络类型映射。
     * 移动数据（含 MMS/SUPL/DUN/HIPRI 等子类型）、Wi-Fi、WiMAX、蓝牙、以太网、VPN；其余返回「其他网络（type=N）」。
     */
    public static String legacyNetworkTypeText(int type) {
        switch (type) {
            case LEGACY_TYPE_MOBILE:
            case 2: // TYPE_MOBILE_MMS
            case 3: // TYPE_MOBILE_SUPL
            case 4: // TYPE_MOBILE_DUN
            case 5: // TYPE_MOBILE_HIPRI
                return "移动数据";
            case LEGACY_TYPE_WIFI:
                return "Wi-Fi";
            case LEGACY_TYPE_WIMAX:
                return "WiMAX";
            case LEGACY_TYPE_BLUETOOTH:
                return "蓝牙";
            case LEGACY_TYPE_ETHERNET:
                return "以太网";
            case LEGACY_TYPE_VPN:
                return "VPN";
            default:
                return "其他网络（type=" + type + "）";
        }
    }

    // ------------------------------------------------------------------
    // 存储状态映射
    // ------------------------------------------------------------------

    /** Environment / StorageVolume 的状态字符串 -> 中文（保留英文原值便于排查）。 */
    public static String storageStateText(String state) {
        if (state == null) {
            return "未知";
        }
        String s = state.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "未知";
        }
        if ("mounted".equals(s)) {
            return "已挂载（mounted）";
        }
        if ("unmounted".equals(s)) {
            return "已卸载（unmounted）";
        }
        if ("removed".equals(s)) {
            return "已移除（removed）";
        }
        if ("bad_removal".equals(s)) {
            return "异常移除（bad_removal）";
        }
        if ("checking".equals(s)) {
            return "检查中（checking）";
        }
        if ("ejecting".equals(s)) {
            return "正在弹出（ejecting）";
        }
        if ("unmountable".equals(s)) {
            return "无法挂载（unmountable）";
        }
        if ("unknown".equals(s)) {
            return "未知（unknown）";
        }
        return safeText(state, 32, "未知");
    }

    // ------------------------------------------------------------------
    // section 解析
    // ------------------------------------------------------------------

    /** planSections() 的结果：包含哪些分组（固定顺序）以及无法识别的 token。 */
    public static final class SectionPlan {
        /** 是否显式/隐式要求全部（"all"、空、null）。 */
        public final boolean all;
        /** 已启用的分组，按 SECTION_ORDER 顺序，去重。 */
        public final List<String> included;
        /** 未识别的 token（已小写、去重、限长），供 summary 说明。 */
        public final List<String> unknown;

        SectionPlan(boolean all, List<String> included, List<String> unknown) {
            this.all = all;
            this.included = Collections.unmodifiableList(new ArrayList<String>(included));
            this.unknown = Collections.unmodifiableList(new ArrayList<String>(unknown));
        }

        public boolean includes(String section) {
            return section != null && included.contains(section);
        }

        public boolean isEmpty() {
            return included.isEmpty();
        }
    }

    /**
     * 解析 section 参数：null / 空 / "all" / "*" -> 全部五段；
     * 支持大小写不敏感的单段名或逗号/空白/中文逗号/分号/顿号分隔的多段名，自动去重并按固定顺序输出；
     * 未知名称不抛异常，收集到 {@link SectionPlan#unknown} 中，由调用方在 summary 里说明并忽略。
     */
    public static SectionPlan planSections(String raw) {
        boolean all = false;
        Set<String> requested = new LinkedHashSet<String>();
        Set<String> unknown = new LinkedHashSet<String>();
        if (raw == null || raw.trim().isEmpty()) {
            all = true;
        } else {
            String normalized = raw.replace('，', ',')
                    .replace('；', ',')
                    .replace(';', ',')
                    .replace('、', ',')
                    .replace('|', ',')
                    .replace('/', ',');
            String[] tokens = normalized.split("[\\s,]+");
            for (int i = 0; i < tokens.length; i++) {
                String token = tokens[i] == null ? "" : tokens[i].trim().toLowerCase(Locale.ROOT);
                if (token.isEmpty()) {
                    continue;
                }
                if (SECTION_ALL.equals(token) || "*".equals(token)) {
                    all = true;
                } else if (isKnownSection(token)) {
                    requested.add(token);
                } else {
                    unknown.add(safeText(token, 24, "?"));
                }
            }
            if (!all && requested.isEmpty() && unknown.isEmpty()) {
                all = true;
            }
        }
        List<String> included = new ArrayList<String>();
        if (all) {
            for (int i = 0; i < SECTION_ORDER.length; i++) {
                included.add(SECTION_ORDER[i]);
            }
        } else {
            for (int i = 0; i < SECTION_ORDER.length; i++) {
                if (requested.contains(SECTION_ORDER[i])) {
                    included.add(SECTION_ORDER[i]);
                }
            }
        }
        return new SectionPlan(all, included, new ArrayList<String>(unknown));
    }

    private static boolean isKnownSection(String token) {
        for (int i = 0; i < SECTION_ORDER.length; i++) {
            if (SECTION_ORDER[i].equals(token)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // /proc/meminfo
    // ------------------------------------------------------------------

    /** /proc/meminfo 中关心的字段（单位 kB，缺失为 -1）。 */
    public static final class MemInfo {
        public long memTotalKb = -1L;
        public long memAvailableKb = -1L;
        public long memFreeKb = -1L;
        public long swapTotalKb = -1L;
        public long swapFreeKb = -1L;
        public long buffersKb = -1L;
        public long cachedKb = -1L;

        public boolean hasData() {
            return memTotalKb >= 0 || memAvailableKb >= 0 || memFreeKb >= 0
                    || swapTotalKb >= 0 || swapFreeKb >= 0;
        }

        /**
         * 可用内存（kB）：优先 MemAvailable；老内核没有该字段时退化为
         * MemFree + Buffers + Cached 的近似估算；都没有则返回 -1。
         */
        public long effectiveAvailableKb() {
            if (memAvailableKb >= 0) {
                return memAvailableKb;
            }
            if (memFreeKb >= 0) {
                long approx = memFreeKb;
                if (buffersKb > 0) {
                    approx += buffersKb;
                }
                if (cachedKb > 0) {
                    approx += cachedKb;
                }
                return approx;
            }
            return -1L;
        }
    }

    /**
     * 解析 /proc/meminfo 文本（尽量容错）：只读取 MemTotal / MemAvailable / MemFree /
     * SwapTotal / SwapFree / Buffers / Cached，单位 kB；无法解析的字段保持 -1，不抛异常。
     */
    public static MemInfo parseMeminfo(String text) {
        MemInfo info = new MemInfo();
        if (text == null || text.isEmpty()) {
            return info;
        }
        String[] lines = text.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            long value = firstUnsignedLong(line.substring(colon + 1));
            if (value < 0) {
                continue;
            }
            if ("MemTotal".equals(key)) {
                info.memTotalKb = value;
            } else if ("MemAvailable".equals(key)) {
                info.memAvailableKb = value;
            } else if ("MemFree".equals(key)) {
                info.memFreeKb = value;
            } else if ("SwapTotal".equals(key)) {
                info.swapTotalKb = value;
            } else if ("SwapFree".equals(key)) {
                info.swapFreeKb = value;
            } else if ("Buffers".equals(key)) {
                info.buffersKb = value;
            } else if ("Cached".equals(key)) {
                info.cachedKb = value;
            }
        }
        return info;
    }

    /** 取字符串里第一段连续数字解析为 long；没有数字或溢出返回 -1。 */
    private static long firstUnsignedLong(String s) {
        if (s == null) {
            return -1L;
        }
        int n = s.length();
        int i = 0;
        while (i < n && !Character.isDigit(s.charAt(i))) {
            i++;
        }
        if (i >= n) {
            return -1L;
        }
        int start = i;
        while (i < n && Character.isDigit(s.charAt(i))) {
            i++;
        }
        try {
            return Long.parseLong(s.substring(start, i));
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    // ------------------------------------------------------------------
    // 屏幕 / 文本工具
    // ------------------------------------------------------------------

    /** 屏幕信息文本，例如 "1080 × 2400 像素（420 dpi，2.625x）"；宽高非法返回 "未知"。 */
    public static String formatScreen(int widthPx, int heightPx, int densityDpi, float density) {
        if (widthPx <= 0 || heightPx <= 0) {
            return "未知";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(widthPx).append(" × ").append(heightPx).append(" 像素");
        boolean hasDpi = densityDpi > 0;
        boolean hasDensity = density > 0f && !Float.isNaN(density) && !Float.isInfinite(density);
        if (hasDpi || hasDensity) {
            sb.append("（");
            if (hasDpi) {
                sb.append(densityDpi).append(" dpi");
            }
            if (hasDensity) {
                if (hasDpi) {
                    sb.append("，");
                }
                sb.append(String.format(Locale.ROOT, "%.3f", density)).append("x");
            }
            sb.append("）");
        }
        return sb.toString();
    }

    /**
     * 清理单行文本：把换行/制表符折叠为空格、去掉控制字符、合并连续空白并 trim；
     * 空结果返回 fallback；超过 maxLength（> 0 时生效）则截断并以「…」结尾（不会拆开代理对）。
     */
    public static String safeText(String raw, int maxLength, String fallback) {
        String fb = fallback == null ? "" : fallback;
        if (raw == null) {
            return fb;
        }
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), 256));
        boolean lastSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                // 控制字符（含换行、制表符、NUL）一律当作空白分隔
                c = ' ';
            } else if (c == '\u2028' || c == '\u2029') {
                c = ' ';
            }
            if (Character.isWhitespace(c) || c == ' ') {
                if (sb.length() > 0 && !lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        String s = sb.toString().trim();
        if (s.isEmpty()) {
            return fb;
        }
        return limitLength(s, maxLength);
    }

    /**
     * 按字符数上限截断并追加「…」（maxLength <= 0 或未超限时原样返回）；保留换行，适合 summary；
     * 截断时不会把代理对拆成半个字符。返回长度不超过 maxLength。
     */
    public static String limitLength(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        if (maxLength <= 0 || text.length() <= maxLength) {
            return text;
        }
        int cut = maxLength - 1;
        if (cut > 0 && Character.isHighSurrogate(text.charAt(cut - 1))) {
            cut--;
        }
        if (cut < 0) {
            cut = 0;
        }
        return text.substring(0, cut).trim() + "…";
    }

    /** 把异常转成适合放进中文报告的短说明（取 message，空则类名，限 160 字符）。 */
    public static String errorText(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String msg = null;
        try {
            msg = t.getMessage();
        } catch (Throwable ignored) {
        }
        if (msg == null || msg.trim().isEmpty()) {
            String simple = t.getClass().getSimpleName();
            if (simple == null || simple.isEmpty()) {
                simple = "Throwable";
            }
            return safeText(simple, 160, "未知错误");
        }
        return safeText(msg, 160, "未知错误");
    }

    /** 用 delimiter 连接字符串列表；null/空列表返回 ""，null 元素跳过。 */
    public static String join(List<String> items, String delimiter) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        String sep = delimiter == null ? "" : delimiter;
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (int i = 0; i < items.size(); i++) {
            String item = items.get(i);
            if (item == null) {
                continue;
            }
            if (!first) {
                sb.append(sep);
            }
            sb.append(item);
            first = false;
        }
        return sb.toString();
    }
}
