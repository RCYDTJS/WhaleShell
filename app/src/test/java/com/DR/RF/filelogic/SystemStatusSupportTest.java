package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * SystemStatusSupport 的纯 JVM 单元测试（不依赖 Android / Robolectric）。
 *
 * <p>覆盖：字节/MB 格式化、占比计算、时长格式化、电池状态/健康/供电/温度/电压/电流/电量计映射、
 * 网络 transport 与旧版类型映射、存储状态映射、section 解析、/proc/meminfo 解析、文本清洗截断。
 * 另含 3 个不触碰 Android 服务、仅走纯 Java 路径的 SystemStatusTools 契约测试
 * （null Context 的失败返回、未知分组的 summary 说明、Status 字段永不为 null）。</p>
 */
public class SystemStatusSupportTest {

    // ------------------------------------------------------------------
    // 大小 / 占比 / 时长
    // ------------------------------------------------------------------

    @Test
    public void humanSizeUsesBinaryUnits() {
        assertEquals("0 B", SystemStatusSupport.humanSize(0));
        assertEquals("0 B", SystemStatusSupport.humanSize(-5));
        assertEquals("1023 B", SystemStatusSupport.humanSize(1023));
        assertEquals("1.0 KB", SystemStatusSupport.humanSize(1024));
        assertEquals("1.5 KB", SystemStatusSupport.humanSize(1536));
        assertEquals("1.0 MB", SystemStatusSupport.humanSize(1048576L));
        assertEquals("2.5 MB", SystemStatusSupport.humanSize(2621440L));
        assertEquals("511.6 MB", SystemStatusSupport.humanSize((long) (511.6 * 1048576.0)));
        assertEquals("1.00 GB", SystemStatusSupport.humanSize(1073741824L));
        assertEquals("1.77 GB", SystemStatusSupport.humanSize((long) (1.77 * 1073741824.0)));
        assertEquals("1.00 TB", SystemStatusSupport.humanSize(1099511627776L));
    }

    @Test
    public void mbTextKeepsOneDecimal() {
        assertEquals("0.0", SystemStatusSupport.mbText(0));
        assertEquals("0.0", SystemStatusSupport.mbText(-10));
        assertEquals("1.0", SystemStatusSupport.mbText(1048576L));
        assertEquals("1.5", SystemStatusSupport.mbText(1572864L));
        assertEquals("1536.0", SystemStatusSupport.mbText(1610612736L));
    }

    @Test
    public void ratioPercentComputesAndClamps() {
        assertEquals(25.0, SystemStatusSupport.ratioPercent(1, 4), 1e-9);
        assertEquals(66.666666, SystemStatusSupport.ratioPercent(2, 3), 1e-5);
        assertEquals(0.0, SystemStatusSupport.ratioPercent(0, 10), 1e-9);
        assertEquals(0.0, SystemStatusSupport.ratioPercent(-5, 10), 1e-9);
        assertEquals(100.0, SystemStatusSupport.ratioPercent(11, 10), 1e-9);
        assertEquals(0.0, SystemStatusSupport.ratioPercent(1, 0), 1e-9);
        assertEquals(0.0, SystemStatusSupport.ratioPercent(0, 0), 1e-9);
        assertEquals(0.0, SystemStatusSupport.ratioPercent(5, -5), 1e-9);
    }

    @Test
    public void usagePercentTextFormatsAndHandlesUnknownTotal() {
        assertEquals("25.0%", SystemStatusSupport.usagePercentText(1, 4));
        assertEquals("66.7%", SystemStatusSupport.usagePercentText(2, 3));
        assertEquals("100.0%", SystemStatusSupport.usagePercentText(5, 4));
        assertEquals("0.0%", SystemStatusSupport.usagePercentText(-3, 4));
        assertEquals("未知", SystemStatusSupport.usagePercentText(1, 0));
        assertEquals("未知", SystemStatusSupport.usagePercentText(0, -100));
    }

    @Test
    public void formatDurationHandlesDaysHoursMinutes() {
        assertEquals("不足 1 分钟", SystemStatusSupport.formatDuration(0));
        assertEquals("不足 1 分钟", SystemStatusSupport.formatDuration(59999));
        assertEquals("不足 1 分钟", SystemStatusSupport.formatDuration(-1));
        assertEquals("1 分钟", SystemStatusSupport.formatDuration(60000));
        assertEquals("1 小时 0 分钟", SystemStatusSupport.formatDuration(3600000L));
        assertEquals("1 小时 1 分钟", SystemStatusSupport.formatDuration(3660000L));
        assertEquals("1 天 0 小时 0 分钟", SystemStatusSupport.formatDuration(86400000L));
        assertEquals("1 天 1 小时 1 分钟", SystemStatusSupport.formatDuration(90060000L));
        assertEquals("2 天 0 小时 5 分钟", SystemStatusSupport.formatDuration(173100000L));
    }

    // ------------------------------------------------------------------
    // 电池映射/格式化
    // ------------------------------------------------------------------

    @Test
    public void batteryStatusTextMapsStates() {
        assertEquals("未知", SystemStatusSupport.batteryStatusText(SystemStatusSupport.BATTERY_STATUS_UNKNOWN));
        assertEquals("充电中", SystemStatusSupport.batteryStatusText(SystemStatusSupport.BATTERY_STATUS_CHARGING));
        assertEquals("放电中", SystemStatusSupport.batteryStatusText(SystemStatusSupport.BATTERY_STATUS_DISCHARGING));
        assertEquals("未充电", SystemStatusSupport.batteryStatusText(SystemStatusSupport.BATTERY_STATUS_NOT_CHARGING));
        assertEquals("已充满", SystemStatusSupport.batteryStatusText(SystemStatusSupport.BATTERY_STATUS_FULL));
        assertEquals("未知（status=0）", SystemStatusSupport.batteryStatusText(0));
        assertEquals("未知（status=99）", SystemStatusSupport.batteryStatusText(99));
    }

    @Test
    public void batteryHealthTextMapsHealth() {
        assertEquals("良好", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_GOOD));
        assertEquals("过热", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_OVERHEAT));
        assertEquals("损坏（已失效）", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_DEAD));
        assertEquals("电压过高", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_OVER_VOLTAGE));
        assertEquals("未知故障", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_UNSPECIFIED_FAILURE));
        assertEquals("过冷", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_COLD));
        assertEquals("未知", SystemStatusSupport.batteryHealthText(SystemStatusSupport.BATTERY_HEALTH_UNKNOWN));
        assertEquals("未知（health=0）", SystemStatusSupport.batteryHealthText(0));
    }

    @Test
    public void batteryPluggedTextMapsPowerSourcesAndCombinations() {
        assertEquals("电池（未接电源）", SystemStatusSupport.batteryPluggedText(0));
        assertEquals("AC 充电器", SystemStatusSupport.batteryPluggedText(SystemStatusSupport.BATTERY_PLUGGED_AC));
        assertEquals("USB", SystemStatusSupport.batteryPluggedText(SystemStatusSupport.BATTERY_PLUGGED_USB));
        assertEquals("无线充电", SystemStatusSupport.batteryPluggedText(SystemStatusSupport.BATTERY_PLUGGED_WIRELESS));
        assertEquals("底座", SystemStatusSupport.batteryPluggedText(SystemStatusSupport.BATTERY_PLUGGED_DOCK));
        assertEquals("AC 充电器 + USB", SystemStatusSupport.batteryPluggedText(3));
        assertEquals("USB + 无线充电", SystemStatusSupport.batteryPluggedText(6));
        assertEquals("未知", SystemStatusSupport.batteryPluggedText(-1));
        assertEquals("未知（plugged=16）", SystemStatusSupport.batteryPluggedText(16));
    }

    @Test
    public void formatTemperatureAndVoltage() {
        assertEquals("30.5°C", SystemStatusSupport.formatTemperature(305));
        assertEquals("-5.0°C", SystemStatusSupport.formatTemperature(-50));
        assertEquals("0.0°C", SystemStatusSupport.formatTemperature(0));
        assertEquals("未知", SystemStatusSupport.formatTemperature(Integer.MIN_VALUE));

        assertEquals("3980 mV", SystemStatusSupport.formatMillivolts(3980));
        assertEquals("未知", SystemStatusSupport.formatMillivolts(0));
        assertEquals("未知", SystemStatusSupport.formatMillivolts(-100));
        assertEquals("未知", SystemStatusSupport.formatMillivolts(Integer.MIN_VALUE));
    }

    @Test
    public void formatCurrentMarksApproximationAndRejectsUnreliableReadings() {
        assertEquals("", SystemStatusSupport.formatCurrent(0));
        assertEquals("", SystemStatusSupport.formatCurrent(Integer.MIN_VALUE));
        assertEquals("", SystemStatusSupport.formatCurrent(30000000));

        assertEquals("约 500 mA（流入电池方向）", SystemStatusSupport.formatCurrent(500000));
        assertEquals("约 520 mA（流出电池方向）", SystemStatusSupport.formatCurrent(-520000));
        assertEquals("约 1235 mA（流入电池方向）", SystemStatusSupport.formatCurrent(1234567));
        assertEquals("约 20000 mA（流出电池方向）", SystemStatusSupport.formatCurrent(-20000000));
    }

    @Test
    public void formatPowerComputesFromVoltageAndCurrent() {
        assertEquals("约 2.00 W", SystemStatusSupport.formatPower(4000, -500000));
        assertEquals("约 3.85 W", SystemStatusSupport.formatPower(3850, 1000000));
        assertEquals("", SystemStatusSupport.formatPower(0, 500000));
        assertEquals("", SystemStatusSupport.formatPower(4000, 0));
        assertEquals("", SystemStatusSupport.formatPower(4000, Integer.MIN_VALUE));
        assertEquals("", SystemStatusSupport.formatPower(4000, 30000000));
    }

    @Test
    public void formatChargeCounterConvertsMicroAmpHours() {
        assertEquals("约 4500 mAh（原始读数 4500000 µAh）", SystemStatusSupport.formatChargeCounter(4500000));
        assertEquals("约 100000 mAh（原始读数 100000000 µAh）", SystemStatusSupport.formatChargeCounter(100000000));
        assertEquals("", SystemStatusSupport.formatChargeCounter(0));
        assertEquals("", SystemStatusSupport.formatChargeCounter(-1));
        assertEquals("", SystemStatusSupport.formatChargeCounter(Integer.MIN_VALUE));
        assertEquals("", SystemStatusSupport.formatChargeCounter(200000000));
    }

    @Test
    public void onOffTextMapsBoolean() {
        assertEquals("开启", SystemStatusSupport.onOffText(true));
        assertEquals("关闭", SystemStatusSupport.onOffText(false));
    }

    // ------------------------------------------------------------------
    // 网络映射
    // ------------------------------------------------------------------

    @Test
    public void transportLabelMapsKnownTransports() {
        assertEquals("移动数据", SystemStatusSupport.transportLabel(0));
        assertEquals("Wi-Fi", SystemStatusSupport.transportLabel(1));
        assertEquals("蓝牙网络", SystemStatusSupport.transportLabel(2));
        assertEquals("以太网", SystemStatusSupport.transportLabel(3));
        assertEquals("VPN", SystemStatusSupport.transportLabel(4));
        assertEquals("Wi-Fi Aware", SystemStatusSupport.transportLabel(5));
        assertEquals("LoWPAN", SystemStatusSupport.transportLabel(6));
        assertEquals("USB", SystemStatusSupport.transportLabel(8));
        assertEquals("Thread", SystemStatusSupport.transportLabel(9));
        assertEquals("卫星网络", SystemStatusSupport.transportLabel(10));
        assertEquals("其他（transport=99）", SystemStatusSupport.transportLabel(99));
        assertEquals("其他（transport=-1）", SystemStatusSupport.transportLabel(-1));
    }

    @Test
    public void networkKindTextAppliesPriorityAndVpnSuffix() {
        // 优先级：Wi-Fi > 以太网 > 移动数据 > 蓝牙 > VPN > 其他
        assertEquals("Wi-Fi", SystemStatusSupport.networkKindText(true, true, false, false, false, false));
        assertEquals("以太网", SystemStatusSupport.networkKindText(false, true, true, false, false, false));
        assertEquals("移动数据", SystemStatusSupport.networkKindText(false, true, false, false, false, false));
        assertEquals("蓝牙网络", SystemStatusSupport.networkKindText(false, false, false, true, false, false));
        assertEquals("VPN", SystemStatusSupport.networkKindText(false, false, false, false, true, false));
        assertEquals("VPN", SystemStatusSupport.networkKindText(false, false, false, false, true, true));
        assertEquals("其他网络", SystemStatusSupport.networkKindText(false, false, false, false, false, true));
        assertEquals("未知网络", SystemStatusSupport.networkKindText(false, false, false, false, false, false));
        // 基础类型非 VPN 且同时存在 VPN transport
        assertEquals("Wi-Fi（VPN）", SystemStatusSupport.networkKindText(true, false, false, false, true, false));
        assertEquals("移动数据（VPN）", SystemStatusSupport.networkKindText(false, true, false, false, true, false));
        assertEquals("以太网（VPN）", SystemStatusSupport.networkKindText(false, false, true, false, true, false));
    }

    @Test
    public void legacyNetworkTypeTextMapsOldTypes() {
        assertEquals("移动数据", SystemStatusSupport.legacyNetworkTypeText(0));
        assertEquals("移动数据", SystemStatusSupport.legacyNetworkTypeText(2));
        assertEquals("移动数据", SystemStatusSupport.legacyNetworkTypeText(3));
        assertEquals("移动数据", SystemStatusSupport.legacyNetworkTypeText(4));
        assertEquals("移动数据", SystemStatusSupport.legacyNetworkTypeText(5));
        assertEquals("Wi-Fi", SystemStatusSupport.legacyNetworkTypeText(1));
        assertEquals("WiMAX", SystemStatusSupport.legacyNetworkTypeText(6));
        assertEquals("蓝牙", SystemStatusSupport.legacyNetworkTypeText(7));
        assertEquals("以太网", SystemStatusSupport.legacyNetworkTypeText(9));
        assertEquals("VPN", SystemStatusSupport.legacyNetworkTypeText(17));
        assertEquals("其他网络（type=99）", SystemStatusSupport.legacyNetworkTypeText(99));
    }

    @Test
    public void storageStateTextMapsStates() {
        assertEquals("已挂载（mounted）", SystemStatusSupport.storageStateText("mounted"));
        assertEquals("已挂载（mounted）", SystemStatusSupport.storageStateText(" MOUNTED "));
        assertEquals("已卸载（unmounted）", SystemStatusSupport.storageStateText("unmounted"));
        assertEquals("已移除（removed）", SystemStatusSupport.storageStateText("removed"));
        assertEquals("异常移除（bad_removal）", SystemStatusSupport.storageStateText("bad_removal"));
        assertEquals("检查中（checking）", SystemStatusSupport.storageStateText("checking"));
        assertEquals("正在弹出（ejecting）", SystemStatusSupport.storageStateText("ejecting"));
        assertEquals("无法挂载（unmountable）", SystemStatusSupport.storageStateText("unmountable"));
        assertEquals("未知（unknown）", SystemStatusSupport.storageStateText("unknown"));
        assertEquals("未知", SystemStatusSupport.storageStateText(null));
        assertEquals("未知", SystemStatusSupport.storageStateText("   "));
        assertEquals("vendor_state", SystemStatusSupport.storageStateText("vendor_state"));
    }

    // ------------------------------------------------------------------
    // section 解析
    // ------------------------------------------------------------------

    @Test
    public void planSectionsDefaultsToAllFiveInOrder() {
        List<String> all = Arrays.asList("battery", "memory", "storage", "network", "device");
        String[] defaults = {null, "", "   ", "all", "ALL", " all ", "*,all", ",,,"};
        for (int i = 0; i < defaults.length; i++) {
            SystemStatusSupport.SectionPlan plan = SystemStatusSupport.planSections(defaults[i]);
            assertTrue("应视为 all: " + defaults[i], plan.all);
            assertEquals("默认应包含五段: " + defaults[i], all, plan.included);
            assertTrue(plan.unknown.isEmpty());
            assertTrue(plan.includes("battery"));
            assertTrue(plan.includes("device"));
            assertFalse(plan.includes("bogus"));
            assertFalse(plan.includes(null));
            assertFalse(plan.isEmpty());
        }
    }

    @Test
    public void planSectionsSupportsSingleAndCommaSeparatedSections() {
        SystemStatusSupport.SectionPlan battery = SystemStatusSupport.planSections("battery");
        assertFalse(battery.all);
        assertEquals(Collections.singletonList("battery"), battery.included);
        assertTrue(battery.unknown.isEmpty());

        SystemStatusSupport.SectionPlan two = SystemStatusSupport.planSections(" Memory , NETWORK ");
        assertFalse(two.all);
        assertEquals(Arrays.asList("memory", "network"), two.included);

        SystemStatusSupport.SectionPlan mixed = SystemStatusSupport.planSections("network battery，storage；device");
        assertFalse(mixed.all);
        assertEquals(Arrays.asList("battery", "storage", "network", "device"), mixed.included);
        assertTrue(mixed.unknown.isEmpty());

        SystemStatusSupport.SectionPlan comma = SystemStatusSupport.planSections("battery,memory,storage,network,device");
        assertFalse(comma.all);
        assertEquals(5, comma.included.size());
    }

    @Test
    public void planSectionsIgnoresAndReportsUnknownSections() {
        SystemStatusSupport.SectionPlan onlyUnknown = SystemStatusSupport.planSections("bogus");
        assertFalse(onlyUnknown.all);
        assertTrue(onlyUnknown.isEmpty());
        assertEquals(Collections.singletonList("bogus"), onlyUnknown.unknown);

        SystemStatusSupport.SectionPlan partial = SystemStatusSupport.planSections("battery, foo ,BAR,foo");
        assertFalse(partial.all);
        assertEquals(Collections.singletonList("battery"), partial.included);
        assertEquals(Arrays.asList("foo", "bar"), partial.unknown);

        SystemStatusSupport.SectionPlan allWithUnknown = SystemStatusSupport.planSections("all,zzz");
        assertTrue(allWithUnknown.all);
        assertEquals(5, allWithUnknown.included.size());
        assertEquals(Collections.singletonList("zzz"), allWithUnknown.unknown);
    }

    @Test
    public void planSectionsDeduplicatesAndReturnsImmutableLists() {
        SystemStatusSupport.SectionPlan plan =
                SystemStatusSupport.planSections("device,network,storage,memory,battery,network,BATTERY");
        assertFalse(plan.all);
        assertEquals(Arrays.asList("battery", "memory", "storage", "network", "device"), plan.included);
        assertTrue(plan.unknown.isEmpty());
        try {
            plan.included.add("x");
            fail("included 应为不可修改列表");
        } catch (UnsupportedOperationException expected) {
            // ok
        }
        try {
            plan.unknown.add("x");
            fail("unknown 应为不可修改列表");
        } catch (UnsupportedOperationException expected) {
            // ok
        }
    }

    // ------------------------------------------------------------------
    // 文本工具
    // ------------------------------------------------------------------

    @Test
    public void joinSkipsNullsAndHandlesEmpty() {
        assertEquals("", SystemStatusSupport.join(null, "、"));
        assertEquals("", SystemStatusSupport.join(Collections.<String>emptyList(), "、"));
        assertEquals("battery", SystemStatusSupport.join(Collections.singletonList("battery"), "、"));
        assertEquals("a、b、c", SystemStatusSupport.join(Arrays.asList("a", "b", "c"), "、"));
        assertEquals("a、c", SystemStatusSupport.join(Arrays.asList("a", null, "c"), "、"));
        assertEquals("abc", SystemStatusSupport.join(Arrays.asList("a", "b", "c"), null));
    }

    @Test
    public void safeTextCollapsesWhitespaceAndFallsBack() {
        assertEquals("未知", SystemStatusSupport.safeText(null, 10, "未知"));
        assertEquals("", SystemStatusSupport.safeText(null, 10, null));
        assertEquals("未知", SystemStatusSupport.safeText("   \n\t ", 10, "未知"));
        assertEquals("未知", SystemStatusSupport.safeText("", 10, "未知"));

        assertEquals("Pixel 8", SystemStatusSupport.safeText("  Pixel   8  ", 40, "未知"));
        assertEquals("Hello World Again", SystemStatusSupport.safeText("Hello\n\tWorld\r\n  Again", 80, "未知"));
        assertEquals("A B C", SystemStatusSupport.safeText("A\u0000B\u0007C", 20, "未知"));

        assertEquals("abc…", SystemStatusSupport.safeText("abcdefghij", 4, "x"));
        assertEquals(4, SystemStatusSupport.safeText("abcdefghij", 4, "x").length());
        assertEquals("你好…", SystemStatusSupport.safeText("你好世界和平", 3, "x"));
        assertEquals(3, SystemStatusSupport.safeText("你好世界和平", 3, "x").length());
        assertEquals("abc", SystemStatusSupport.safeText("abc", 10, "fallback"));
    }

    @Test
    public void safeTextTruncationDoesNotSplitSurrogatePairs() {
        String raw = "ab\uD83D\uDE00cd"; // "ab😀cd"
        String out = SystemStatusSupport.safeText(raw, 4, "x");
        assertEquals("ab…", out);
        assertTrue(out.length() <= 4);
        assertEquals("ab\uD83D\uDE00…", SystemStatusSupport.safeText(raw, 5, "x"));
    }

    @Test
    public void limitLengthPreservesNewlinesAndCapsLength() {
        assertEquals("", SystemStatusSupport.limitLength(null, 10));
        assertEquals("hello", SystemStatusSupport.limitLength("hello", 10));
        assertEquals("hello", SystemStatusSupport.limitLength("hello", -1));
        assertEquals("hello", SystemStatusSupport.limitLength("hello", 0));

        String text = "line1\nline2\nline3";
        String limited = SystemStatusSupport.limitLength(text, 12);
        assertEquals("line1\nline2…", limited);
        assertEquals(12, limited.length());

        assertEquals("…", SystemStatusSupport.limitLength("abcdef", 1));
        assertEquals("ab…", SystemStatusSupport.limitLength("ab\uD83D\uDE00cd", 4));
        assertTrue(SystemStatusSupport.limitLength(text, 4800).length() <= 4800);
    }

    @Test
    public void errorTextFallsBackToClassNameAndLimitsLength() {
        assertEquals("未知错误", SystemStatusSupport.errorText(null));
        assertEquals("RuntimeException", SystemStatusSupport.errorText(new RuntimeException()));
        assertEquals("RuntimeException", SystemStatusSupport.errorText(new RuntimeException("   ")));
        assertEquals("boom", SystemStatusSupport.errorText(new IllegalStateException(" boom \n ")));

        StringBuilder longMsg = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            longMsg.append('x');
        }
        String out = SystemStatusSupport.errorText(new RuntimeException(longMsg.toString()));
        assertTrue(out.length() <= 160);
        assertTrue(out.endsWith("…"));
    }

    @Test
    public void formatScreenFormatsResolutionAndDensity() {
        assertEquals("1080 × 2400 像素（420 dpi，2.625x）",
                SystemStatusSupport.formatScreen(1080, 2400, 420, 2.625f));
        assertEquals("1080 × 2400 像素（320 dpi）",
                SystemStatusSupport.formatScreen(1080, 2400, 320, Float.NaN));
        assertEquals("1080 × 2400 像素（2.000x）",
                SystemStatusSupport.formatScreen(1080, 2400, 0, 2.0f));
        assertEquals("1080 × 2400 像素", SystemStatusSupport.formatScreen(1080, 2400, 0, 0f));
        assertEquals("未知", SystemStatusSupport.formatScreen(0, 2400, 420, 2.625f));
        assertEquals("未知", SystemStatusSupport.formatScreen(1080, -1, 420, 2.625f));
    }

    // ------------------------------------------------------------------
    // /proc/meminfo
    // ------------------------------------------------------------------

    @Test
    public void parseMeminfoReadsKernelFields() {
        String sample = "MemTotal:        7712340 kB\n"
                + "MemFree:          512340 kB\n"
                + "MemAvailable:    3195000 kB\n"
                + "Buffers:           45000 kB\n"
                + "Cached:          1200000 kB\n"
                + "SwapTotal:       2097152 kB\n"
                + "SwapFree:        1800000 kB\n"
                + "Shmem:            123456 kB\n"
                + "HugePages_Total:       0\n";
        SystemStatusSupport.MemInfo info = SystemStatusSupport.parseMeminfo(sample);
        assertEquals(7712340L, info.memTotalKb);
        assertEquals(3195000L, info.memAvailableKb);
        assertEquals(512340L, info.memFreeKb);
        assertEquals(2097152L, info.swapTotalKb);
        assertEquals(1800000L, info.swapFreeKb);
        assertEquals(45000L, info.buffersKb);
        assertEquals(1200000L, info.cachedKb);
        assertTrue(info.hasData());
        assertEquals(3195000L, info.effectiveAvailableKb());
    }

    @Test
    public void parseMeminfoToleratesMissingAndMalformedData() {
        SystemStatusSupport.MemInfo empty = SystemStatusSupport.parseMeminfo(null);
        assertFalse(empty.hasData());
        assertEquals(-1L, empty.memTotalKb);
        assertEquals(-1L, empty.memAvailableKb);
        assertEquals(-1L, empty.memFreeKb);
        assertEquals(-1L, empty.swapTotalKb);
        assertEquals(-1L, empty.swapFreeKb);
        assertEquals(-1L, empty.effectiveAvailableKb());
        assertFalse(SystemStatusSupport.parseMeminfo("").hasData());

        String messy = "garbage\n"
                + ": no key\n"
                + "MemTotal: abc kB\n"
                + "MemFree: 123\n"
                + "MemAvailable:\n"
                + "SwapTotal: 0 kB\n"
                + "NoColonHere\n";
        SystemStatusSupport.MemInfo info = SystemStatusSupport.parseMeminfo(messy);
        assertEquals(-1L, info.memTotalKb);
        assertEquals(123L, info.memFreeKb);
        assertEquals(-1L, info.memAvailableKb);
        assertEquals(0L, info.swapTotalKb);
        assertEquals(-1L, info.swapFreeKb);
        assertTrue(info.hasData());
        assertEquals(123L, info.effectiveAvailableKb());
    }

    @Test
    public void memInfoEffectiveAvailableFallsBackToFreeBuffersCached() {
        SystemStatusSupport.MemInfo fallback = SystemStatusSupport.parseMeminfo(
                "MemTotal: 1000 kB\nMemFree: 100 kB\nBuffers: 20 kB\nCached: 300 kB\nSwapTotal: 0 kB\nSwapFree: 0 kB\n");
        assertEquals(420L, fallback.effectiveAvailableKb());

        SystemStatusSupport.MemInfo zeroAvailable = SystemStatusSupport.parseMeminfo(
                "MemTotal: 1000 kB\nMemAvailable: 0 kB\nMemFree: 100 kB\n");
        assertEquals(0L, zeroAvailable.effectiveAvailableKb());

        SystemStatusSupport.MemInfo onlyTotal = SystemStatusSupport.parseMeminfo("MemTotal: 1000 kB\n");
        assertEquals(-1L, onlyTotal.effectiveAvailableKb());

        SystemStatusSupport.MemInfo fresh = new SystemStatusSupport.MemInfo();
        assertFalse(fresh.hasData());
        assertEquals(-1L, fresh.effectiveAvailableKb());
    }

    // ------------------------------------------------------------------
    // SystemStatusTools 中不触碰 Android 服务的路径（null Context / 结果对象契约）
    // ------------------------------------------------------------------

    @Test
    public void collectWithNullContextFailsSafely() {
        SystemStatusTools.Status s = SystemStatusTools.collect(null, null);
        assertFalse(s.success);
        assertTrue(s.error.contains("Context"));
        assertEquals("", s.battery);
        assertEquals("", s.memory);
        assertEquals("", s.storage);
        assertEquals("", s.network);
        assertEquals("", s.device);
        assertTrue(s.summary.contains("Context 为空"));
        assertEquals(s.summary, SystemStatusTools.collectText(null, "all"));
        assertEquals(s.summary, SystemStatusTools.collect(null).summary);
    }

    @Test
    public void collectWithNullContextAndUnknownSectionStillExplainsUnknown() {
        SystemStatusTools.Status s = SystemStatusTools.collect(null, "bogus,foo");
        assertFalse(s.success);
        assertEquals("", s.device);
        assertEquals("", s.network);
        assertTrue(s.summary.contains("未识别的分组：bogus、foo"));
        assertTrue(s.summary.contains("可用分组：all、battery、memory、storage、network、device"));
    }

    @Test
    public void statusFieldsAreNeverNull() {
        SystemStatusTools.Status s =
                new SystemStatusTools.Status(true, null, null, null, null, null, null, null);
        assertTrue(s.success);
        assertEquals("", s.error);
        assertEquals("", s.battery);
        assertEquals("", s.memory);
        assertEquals("", s.storage);
        assertEquals("", s.network);
        assertEquals("", s.device);
        assertEquals("", s.summary);
    }
}
