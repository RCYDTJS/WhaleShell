package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * AppTools 的纯 JVM 单测：只覆盖不依赖 Android 运行时行为的纯辅助逻辑与摘要拼装。
 *
 * <p>不调用 getAppInfo / installApk / uninstallApp / openAppSettings（它们依赖 Context、PackageManager、
 * StorageStatsManager 等 Android 类，JVM 单测里只是桩，不能验证真实行为；需在设备端手工验证）。
 */
public class AppToolsTest {

    // ==================================================================================
    // humanSize
    // ==================================================================================

    @Test
    public void humanSize_usesBinaryUnits() {
        assertEquals("未知", AppTools.humanSize(-1L));
        assertEquals("0 B", AppTools.humanSize(0L));
        assertEquals("1 B", AppTools.humanSize(1L));
        assertEquals("1023 B", AppTools.humanSize(1023L));
        assertEquals("1.0 KiB", AppTools.humanSize(1024L));
        assertEquals("1.5 KiB", AppTools.humanSize(1536L));
        assertEquals("1.0 MiB", AppTools.humanSize(1024L * 1024L));
        assertEquals("1.5 MiB", AppTools.humanSize(1024L * 1024L * 3L / 2L));
        assertEquals("1.00 GiB", AppTools.humanSize(1024L * 1024L * 1024L));
        assertEquals("2.00 GiB", AppTools.humanSize(AppTools.MAX_APK_BYTES));
        assertEquals("1.00 TiB", AppTools.humanSize(1024L * 1024L * 1024L * 1024L));
        assertFalse(AppTools.humanSize(1572864L).contains("GiB"));
    }

    // ==================================================================================
    // isValidPackageName
    // ==================================================================================

    @Test
    public void isValidPackageName_enforcesAndroidStyleRules() {
        assertTrue(AppTools.isValidPackageName("com.DR.RF"));
        assertTrue(AppTools.isValidPackageName("com.example.app"));
        assertTrue(AppTools.isValidPackageName("com.example.app_2"));
        assertTrue(AppTools.isValidPackageName("a.b"));
        assertTrue(AppTools.isValidPackageName("  com.example.app  ")); // 先 trim
        assertTrue(AppTools.isValidPackageName("com.example.a1_b2.c3"));
        // 兼容系统框架包等单段名（shell 安全字符集，不会注入元字符）
        assertTrue(AppTools.isValidPackageName("android"));
        assertTrue(AppTools.isValidPackageName("com"));

        assertFalse(AppTools.isValidPackageName(null));
        assertFalse(AppTools.isValidPackageName(""));
        assertFalse(AppTools.isValidPackageName("   "));
        assertFalse(AppTools.isValidPackageName("com..example"));
        assertFalse(AppTools.isValidPackageName(".com.example"));
        assertFalse(AppTools.isValidPackageName("com.example."));
        assertFalse(AppTools.isValidPackageName("com.1example"));
        assertFalse(AppTools.isValidPackageName("1com"));
        assertFalse(AppTools.isValidPackageName("1com.example"));
        assertFalse(AppTools.isValidPackageName("com.exa-mple"));
        assertFalse(AppTools.isValidPackageName("com.example/app"));
        assertFalse(AppTools.isValidPackageName("com.example app"));
        assertFalse(AppTools.isValidPackageName("com.example\napp"));
        assertFalse(AppTools.isValidPackageName("com._example"));
        assertFalse(AppTools.isValidPackageName("com.example;rm -rf /"));
        assertFalse(AppTools.isValidPackageName("com.example$(id)"));

        StringBuilder tooLong = new StringBuilder("com.");
        for (int i = 0; i < 252; i++) {
            tooLong.append('a');
        }
        assertEquals(256, tooLong.length());
        assertFalse(AppTools.isValidPackageName(tooLong.toString()));

        StringBuilder maxOk = new StringBuilder("com.");
        for (int i = 0; i < 251; i++) {
            maxOk.append('a');
        }
        assertEquals(255, maxOk.length());
        assertTrue(AppTools.isValidPackageName(maxOk.toString()));
    }

    // ==================================================================================
    // isApkName / isPlausibleApkSize
    // ==================================================================================

    @Test
    public void isApkName_checksExtensionCaseInsensitively() {
        assertTrue(AppTools.isApkName("app.apk"));
        assertTrue(AppTools.isApkName("APP.APK"));
        assertTrue(AppTools.isApkName("a.ApK"));
        assertTrue(AppTools.isApkName("my app.v2.apk"));

        assertFalse(AppTools.isApkName(null));
        assertFalse(AppTools.isApkName(""));
        assertFalse(AppTools.isApkName("apk"));
        assertFalse(AppTools.isApkName(".apk"));
        assertFalse(AppTools.isApkName("app.apk.zip"));
        assertFalse(AppTools.isApkName("app.apk "));
        assertFalse(AppTools.isApkName("app.txt"));
        assertFalse(AppTools.isApkName("dir/app.apk"));
        assertFalse(AppTools.isApkName("dir\\app.apk"));
    }

    @Test
    public void isPlausibleApkSize_enforcesTwoGibiLimit() {
        assertEquals(2L * 1024L * 1024L * 1024L, AppTools.MAX_APK_BYTES);
        assertTrue(AppTools.isPlausibleApkSize(1L));
        assertTrue(AppTools.isPlausibleApkSize(1024L * 1024L));
        assertTrue(AppTools.isPlausibleApkSize(Integer.MAX_VALUE));
        assertTrue(AppTools.isPlausibleApkSize(AppTools.MAX_APK_BYTES));
        assertFalse(AppTools.isPlausibleApkSize(AppTools.MAX_APK_BYTES + 1L));
        assertFalse(AppTools.isPlausibleApkSize(0L));
        assertFalse(AppTools.isPlausibleApkSize(-1L));
        assertFalse(AppTools.isPlausibleApkSize(Long.MIN_VALUE));
    }

    // ==================================================================================
    // formatTime
    // ==================================================================================

    @Test
    public void formatTime_formatsInLocalZoneAndUnknownForZero() {
        assertEquals("未知", AppTools.formatTime(0L));
        assertEquals("未知", AppTools.formatTime(-1000L));

        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
            Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"), Locale.ROOT);
            calendar.clear();
            calendar.set(2024, Calendar.MARCH, 5, 9, 7, 3);
            assertEquals("2024-03-05 09:07:03", AppTools.formatTime(calendar.getTimeInMillis()));

            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            assertTrue(Pattern.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}",
                    AppTools.formatTime(1700000000000L)));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    // ==================================================================================
    // joinPermissionSummary
    // ==================================================================================

    @Test
    public void joinPermissionSummary_separatesGrantedAndDenied() {
        List<String> requested = Arrays.asList(
                "android.permission.CAMERA",
                "android.permission.INTERNET",
                "android.permission.READ_CONTACTS");
        List<String> granted = Arrays.asList(
                "android.permission.INTERNET",
                "android.permission.CAMERA");
        String text = AppTools.joinPermissionSummary(requested, granted, 40);
        assertEquals("已授予（2 项）：android.permission.CAMERA、android.permission.INTERNET\n"
                + "未授予（1 项）：android.permission.READ_CONTACTS", text);
    }

    @Test
    public void joinPermissionSummary_handlesEmptyNullAndDeduplicates() {
        assertEquals("（未声明任何权限）", AppTools.joinPermissionSummary(null, null, 40));
        assertEquals("（未声明任何权限）", AppTools.joinPermissionSummary(
                Collections.<String>emptyList(), Collections.<String>emptyList(), 40));
        assertEquals("已授予（0 项）：无\n未授予（1 项）：p.a", AppTools.joinPermissionSummary(
                Collections.singletonList(" p.a "), null, 40));

        String text = AppTools.joinPermissionSummary(
                Arrays.asList("p.a", "p.b", "p.a", "", null),
                Arrays.asList("p.b", "p.c"), 40);
        assertEquals("已授予（2 项）：p.b、p.c\n未授予（1 项）：p.a", text);
    }

    @Test
    public void joinPermissionSummary_capsAtMaxAndReportsRemaining() {
        List<String> requested = new ArrayList<>();
        List<String> granted = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String name = String.format(Locale.ROOT, "perm.granted.%02d", i);
            requested.add(name);
            granted.add(name);
        }
        for (int i = 0; i < 20; i++) {
            requested.add(String.format(Locale.ROOT, "perm.denied.%02d", i));
        }
        String text = AppTools.joinPermissionSummary(requested, granted, 10);

        assertTrue(text.contains("已授予（30 项）：perm.granted.00、perm.granted.01、perm.granted.02、"
                + "perm.granted.03、perm.granted.04"));
        assertTrue(text.contains("未授予（20 项）：perm.denied.00、perm.denied.01、perm.denied.02、"
                + "perm.denied.03、perm.denied.04"));
        assertFalse(text.contains("perm.granted.05"));
        assertFalse(text.contains("perm.denied.05"));
        assertTrue(text.contains("仅展示 10/50 项"));
        assertTrue(text.contains("requestedPermissions / grantedPermissions"));
        assertEquals(3, text.split("\n").length);
    }

    @Test
    public void joinPermissionSummary_redistributesUnusedQuota() {
        List<String> requested = new ArrayList<>(Arrays.asList("g.one", "g.two"));
        List<String> granted = new ArrayList<>(Arrays.asList("g.one", "g.two"));
        for (int i = 0; i < 20; i++) {
            requested.add(String.format(Locale.ROOT, "d.%02d", i));
        }
        String text = AppTools.joinPermissionSummary(requested, granted, 8);

        assertTrue(text.contains("已授予（2 项）：g.one、g.two"));
        assertTrue(text.contains("未授予（20 项）：d.00、d.01、d.02、d.03、d.04、d.05"));
        assertFalse(text.contains("d.06"));
        assertTrue(text.contains("仅展示 8/22 项"));
    }

    @Test
    public void joinPermissionSummary_withZeroBudgetShowsNoItems() {
        String text = AppTools.joinPermissionSummary(
                Arrays.asList("p.a", "p.b"), Collections.singletonList("p.a"), 0);
        assertTrue(text.contains("已授予（1 项）：（未展示）"));
        assertTrue(text.contains("未授予（1 项）：（未展示）"));
        assertTrue(text.contains("仅展示 0/2 项"));
        assertFalse(text.contains("p.a"));
        assertFalse(text.contains("p.b"));
    }

    // ==================================================================================
    // 路径 / 暂存名辅助
    // ==================================================================================

    @Test
    public void preferredApkPath_prefersBaseApk() {
        assertEquals("", AppTools.preferredApkPath(null));
        assertEquals("", AppTools.preferredApkPath(Collections.<String>emptyList()));

        List<String> splitsFirst = Arrays.asList(
                "/data/app/~~x==/com.example-y==/split_config.arm64_v8a.apk",
                "/data/app/~~x==/com.example-y==/base.apk");
        assertEquals("/data/app/~~x==/com.example-y==/base.apk",
                AppTools.preferredApkPath(splitsFirst));

        List<String> noBase = Arrays.asList(
                "/data/app/~~x==/com.example-y==/split_config.xxhdpi.apk",
                "/data/app/~~x==/com.example-y==/split_config.arm64_v8a.apk");
        assertEquals("/data/app/~~x==/com.example-y==/split_config.xxhdpi.apk",
                AppTools.preferredApkPath(noBase));

        List<String> onlyOdd = Arrays.asList("/data/app/foo/whatever", "/data/app/foo/second");
        assertEquals("/data/app/foo/whatever", AppTools.preferredApkPath(onlyOdd));
    }

    @Test
    public void inferSystemApp_usesKnownSystemPartitions() {
        assertTrue(AppTools.inferSystemApp("/system/app/Foo/Foo.apk"));
        assertTrue(AppTools.inferSystemApp("/system/priv-app/Bar/Bar.apk"));
        assertTrue(AppTools.inferSystemApp("/system_ext/priv-app/Baz/Baz.apk"));
        assertTrue(AppTools.inferSystemApp("/product/app/Qux/Qux.apk"));
        assertTrue(AppTools.inferSystemApp("/vendor/app/V/V.apk"));
        assertTrue(AppTools.inferSystemApp("/odm/app/O/O.apk"));
        assertTrue(AppTools.inferSystemApp("/apex/com.android.foo/base.apk"));

        assertFalse(AppTools.inferSystemApp("/data/app/~~x==/com.example-y==/base.apk"));
        assertFalse(AppTools.inferSystemApp("/data/user/0/com.example/base.apk"));
        assertFalse(AppTools.inferSystemApp("/systemfoo/base.apk"));
        assertFalse(AppTools.inferSystemApp(""));
        assertFalse(AppTools.inferSystemApp(null));
    }

    @Test
    public void isOwnStagingFileName_onlyMatchesOwnInstallApks() {
        assertTrue(AppTools.isOwnStagingFileName("install-1700000000000.apk"));
        assertTrue(AppTools.isOwnStagingFileName("install-1700000000000-2.apk"));
        assertTrue(AppTools.isOwnStagingFileName("install-1-12.apk"));

        assertFalse(AppTools.isOwnStagingFileName(null));
        assertFalse(AppTools.isOwnStagingFileName("install-.apk"));
        assertFalse(AppTools.isOwnStagingFileName("install-abc.apk"));
        assertFalse(AppTools.isOwnStagingFileName("install-1.apk.bak"));
        assertFalse(AppTools.isOwnStagingFileName("install-1-2-3.apk"));
        assertFalse(AppTools.isOwnStagingFileName("other.apk"));
        assertFalse(AppTools.isOwnStagingFileName("../install-1.apk"));
        assertFalse(AppTools.isOwnStagingFileName("install-1.apk "));
        assertFalse(AppTools.isOwnStagingFileName("install-1.txt"));
    }

    @Test
    public void stagingCleanupOnlyRemovesOldOwnApks() throws Exception {
        File dir = Files.createTempDirectory("ws-apptools-staging-").toFile();
        try {
            long now = System.currentTimeMillis();
            long oldTime = now - 25L * 60L * 60L * 1000L;
            File oldOwn = new File(dir, "install-1000.apk");
            File oldOwnSuffix = new File(dir, "install-1001-2.apk");
            File freshOwn = new File(dir, "install-2000.apk");
            File oldOther = new File(dir, "other.apk");
            File oldLookalike = new File(dir, "install-old.apk");
            File oldNotApk = new File(dir, "install-1002.txt");
            File oldDir = new File(dir, "install-1003.apk");
            assertTrue(oldOwn.createNewFile());
            assertTrue(oldOwnSuffix.createNewFile());
            assertTrue(freshOwn.createNewFile());
            assertTrue(oldOther.createNewFile());
            assertTrue(oldLookalike.createNewFile());
            assertTrue(oldNotApk.createNewFile());
            assertTrue(oldDir.mkdirs());
            assertTrue(oldOwn.setLastModified(oldTime));
            assertTrue(oldOwnSuffix.setLastModified(oldTime));
            assertTrue(oldOther.setLastModified(oldTime));
            assertTrue(oldLookalike.setLastModified(oldTime));
            assertTrue(oldNotApk.setLastModified(oldTime));
            oldDir.setLastModified(oldTime); // 目录不参与删除；个别文件系统不支持改目录时间也不影响断言

            AppTools.cleanOldStagingFiles(dir);

            // 仅删除「超过 24 小时 + 自己的 install-<数字>[-数字].apk 普通文件」
            assertFalse(oldOwn.exists());
            assertFalse(oldOwnSuffix.exists());
            assertTrue(freshOwn.exists());
            assertTrue(oldOther.exists());
            assertTrue(oldLookalike.exists());
            assertTrue(oldNotApk.exists());
            assertTrue(oldDir.exists());

            File next = AppTools.nextStagingFile(dir);
            assertTrue(AppTools.isOwnStagingFileName(next.getName()));
            assertEquals(dir.getCanonicalPath(), next.getParentFile().getCanonicalPath());
            assertFalse(next.exists());
        } finally {
            deleteRecursively(dir);
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    // ==================================================================================
    // summary 拼装（通过同包 Draft 构造展示数据；不触碰 Android 运行时）
    // ==================================================================================

    private static AppTools.Draft sampleDraft() {
        AppTools.Draft d = new AppTools.Draft();
        d.packageName = "com.example.demo";
        d.label = "示例应用";
        d.versionName = "1.2.3";
        d.versionCode = 42L;
        d.uid = 10123;
        d.systemApp = false;
        d.enabled = true;
        d.installerPackage = "com.android.vending";
        d.apkPath = "/data/app/~~x==/com.example.demo-y==/base.apk";
        d.apkSize = 1572864L;
        d.firstInstallTime = 1700000000000L;
        d.lastUpdateTime = 1700003600000L;
        d.targetSdk = 34;
        d.minSdk = 24;
        d.dataDir = "/data/user/0/com.example.demo";
        d.requestedPermissions = new ArrayList<>(Arrays.asList(
                "android.permission.INTERNET",
                "android.permission.CAMERA",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.READ_CONTACTS"));
        d.grantedPermissions = new ArrayList<>(Arrays.asList(
                "android.permission.INTERNET",
                "android.permission.CAMERA"));
        d.appBytes = 1048576L;
        d.dataBytes = 2097152L;
        d.cacheBytes = 524288L;
        d.statsNote = "占用统计：来自系统 StorageStatsManager（应用、数据、缓存占用见 summary）";
        return d;
    }

    @Test
    public void summary_containsAllSectionsAndPermissionStates() {
        AppTools.AppDetails info = sampleDraft().build();
        assertTrue(info.success);
        assertEquals("", info.error);
        assertEquals(4, info.requestedPermissions.size());
        assertEquals(2, info.grantedPermissions.size());
        assertEquals("android.permission.INTERNET", info.requestedPermissions.get(0));

        String s = info.summary;
        assertTrue(s.contains("应用信息：示例应用"));
        assertTrue(s.contains("包名：com.example.demo"));
        assertTrue(s.contains("版本：1.2.3（versionCode 42）"));
        assertTrue(s.contains("UID：10123"));
        assertTrue(s.contains("类型：用户应用"));
        assertTrue(s.contains("启用状态：已启用"));
        assertTrue(s.contains("安装来源：com.android.vending"));
        assertTrue(s.contains("目标 SDK：34，最低 SDK：24"));
        assertTrue(s.contains("首次安装时间：" + AppTools.formatTime(1700000000000L)));
        assertTrue(s.contains("最近更新时间：" + AppTools.formatTime(1700003600000L)));
        assertTrue(s.contains("APK 路径：/data/app/~~x==/com.example.demo-y==/base.apk"));
        assertTrue(s.contains("APK 大小：1.5 MiB（1572864 字节）"));
        assertTrue(s.contains("数据目录：/data/user/0/com.example.demo"));
        assertTrue(s.contains("权限：声明 4 项，已授予 2 项"));
        assertTrue(s.contains("已授予（2 项）：android.permission.INTERNET、android.permission.CAMERA"));
        assertTrue(s.contains("未授予（2 项）：android.permission.ACCESS_FINE_LOCATION、"
                + "android.permission.READ_CONTACTS"));
        assertTrue(s.contains("占用统计：应用 1.0 MiB · 数据 2.0 MiB · 缓存 512.0 KiB · 合计 3.5 MiB"
                + "（来自系统 StorageStatsManager）"));
        assertTrue(s.length() <= 4000);
        assertFalse(s.contains("说明："));
    }

    @Test
    public void summary_marksStatsUnavailableWithoutInventingNumbers() {
        AppTools.Draft d = sampleDraft();
        d.appBytes = -1L;
        d.dataBytes = -1L;
        d.cacheBytes = -1L;
        d.statsNote = "占用统计：系统未授予占用统计权限，仅显示 APK 大小；可到系统设置查看应用存储占用";
        String s = d.build().summary;

        assertTrue(s.contains(d.statsNote));
        assertTrue(s.contains("APK 大小：1.5 MiB（1572864 字节）"));
        assertFalse(s.contains("合计"));
        assertFalse(s.contains("（来自系统 StorageStatsManager）"));
        assertFalse(s.contains("应用 未知"));
    }

    @Test
    public void summary_capsPermissionListingButKeepsFullLists() {
        AppTools.Draft d = sampleDraft();
        d.requestedPermissions = new ArrayList<>();
        d.grantedPermissions = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String name = String.format(Locale.ROOT, "android.permission.TEST_GRANTED_%02d", i);
            d.requestedPermissions.add(name);
            d.grantedPermissions.add(name);
        }
        for (int i = 0; i < 20; i++) {
            d.requestedPermissions.add(String.format(Locale.ROOT, "android.permission.TEST_DENIED_%02d", i));
        }
        AppTools.AppDetails info = d.build();
        assertEquals(50, info.requestedPermissions.size());
        assertEquals(30, info.grantedPermissions.size());

        String s = info.summary;
        assertTrue(s.contains("权限：声明 50 项，已授予 30 项"));
        assertTrue(s.contains("仅展示 40/50 项"));
        assertTrue(s.contains("TEST_GRANTED_19"));
        assertFalse(s.contains("TEST_GRANTED_20"));
        assertTrue(s.contains("TEST_DENIED_19"));
        assertTrue(s.length() <= 4000);
    }

    @Test
    public void summary_isTruncatedToFourThousandChars() {
        AppTools.Draft d = sampleDraft();
        StringBuilder label = new StringBuilder();
        for (int i = 0; i < 800; i++) {
            label.append("超长应用名");
        }
        d.label = label.toString();
        StringBuilder permPrefix = new StringBuilder("android.permission.");
        for (int i = 0; i < 12; i++) {
            permPrefix.append("VERY_LONG_PERMISSION_NAME_");
        }
        d.requestedPermissions = new ArrayList<>();
        d.grantedPermissions = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            d.requestedPermissions.add(permPrefix + String.format(Locale.ROOT, "%02d", i));
        }
        d.grantedPermissions = new ArrayList<>(d.requestedPermissions.subList(0, 10));

        AppTools.AppDetails info = d.build();
        String s = info.summary;
        assertEquals(4000, s.length());
        assertTrue(s.endsWith("…（摘要过长，已截断）"));
        assertTrue(s.startsWith("应用信息：超长应用名"));
        assertTrue(info.label.length() > 1000);
        assertEquals(40, info.requestedPermissions.size());
        assertEquals(10, info.grantedPermissions.size());
    }

    @Test
    public void summary_marksFallbackUnknownsWhenPackageManagerIsRestricted() {
        // 1) pm path 成功但归档解析也失败：只读到了 APK 文件本身
        AppTools.Draft d = new AppTools.Draft();
        d.packageName = "com.example.hidden";
        d.label = "com.example.hidden";
        d.apkPath = "/data/app/~~x==/com.example.hidden-y==/base.apk";
        d.apkSize = 2048L;
        d.fromShellFallback = true;
        d.archiveFound = false;
        d.enabledKnown = false;
        d.permissionsKnown = false;
        d.statsNote = "占用统计：系统未授予占用统计权限，仅显示 APK 大小；可到系统设置查看应用存储占用";
        AppTools.AppDetails info = d.build();

        assertTrue(info.success);
        assertEquals("com.example.hidden", info.label);
        assertTrue(info.requestedPermissions.isEmpty());
        assertTrue(info.grantedPermissions.isEmpty());
        String s = info.summary;
        assertTrue(s.contains("启用状态：未知（系统限制了应用枚举，无法确认）"));
        assertTrue(s.contains("权限：未知（系统限制了应用枚举，无法读取权限列表）"));
        assertTrue(s.contains("UID：未知"));
        assertTrue(s.contains("APK 路径：/data/app/~~x==/com.example.hidden-y==/base.apk"));
        assertTrue(s.contains("APK 大小：2.0 KiB（2048 字节）"));
        assertTrue(s.contains("仅能读取 APK 文件本身"));

        // 2) pm path + getPackageArchiveInfo 成功：版本可读，权限为空按「未声明」展示
        AppTools.Draft archived = new AppTools.Draft();
        archived.packageName = "com.example.hidden2";
        archived.label = "隐藏应用";
        archived.apkPath = "/data/app/base.apk";
        archived.fromShellFallback = true;
        archived.archiveFound = true;
        archived.enabledKnown = false;
        archived.versionName = "2.0";
        archived.versionCode = 7L;
        String s2 = archived.build().summary;
        assertTrue(s2.contains("应用信息：隐藏应用"));
        assertTrue(s2.contains("版本：2.0（versionCode 7）"));
        assertTrue(s2.contains("权限：未声明任何权限"));
        assertTrue(s2.contains("启用状态：未知"));
        assertTrue(s2.contains("来自 pm path 与 APK 解析"));
    }

    @Test
    public void failureDetailsUseErrorAsSummaryAndNeverNullLists() {
        AppTools.Draft d = new AppTools.Draft();
        d.success = false;
        d.error = "读取应用信息失败：未找到该应用";
        d.packageName = "com.example.missing";
        d.label = "com.example.missing";
        AppTools.AppDetails info = d.build();

        assertFalse(info.success);
        assertEquals("读取应用信息失败：未找到该应用", info.error);
        assertEquals(info.error, info.summary);
        assertNotNull(info.requestedPermissions);
        assertNotNull(info.grantedPermissions);
        assertTrue(info.requestedPermissions.isEmpty());
        assertTrue(info.grantedPermissions.isEmpty());
        assertEquals(-1L, info.appBytes);
        assertEquals(-1L, info.dataBytes);
        assertEquals(-1L, info.cacheBytes);
        assertEquals("", info.versionName);
        assertEquals("", info.installerPackage);
        assertEquals("", info.apkPath);
        assertEquals("", info.dataDir);
        assertEquals("", info.statsNote);
    }

    @Test
    public void publicApisReturnFailuresInsteadOfThrowingForNullContext() {
        // 这些分支在检查 context 后立刻返回，不会触碰任何 Android 对象，可在 JVM 上安全验证「不抛异常」。
        AppTools.AppDetails noCtx = AppTools.getAppInfo(null, "com.example.app");
        assertFalse(noCtx.success);
        assertTrue(noCtx.error.contains("应用上下文不可用"));
        assertEquals(noCtx.error, noCtx.summary);
        assertNotNull(noCtx.requestedPermissions);
        assertTrue(noCtx.requestedPermissions.isEmpty());
        assertEquals(-1L, noCtx.appBytes);
        assertEquals(-1L, noCtx.dataBytes);
        assertEquals(-1L, noCtx.cacheBytes);

        AppTools.ActionResult install = AppTools.installApk(null, null);
        assertFalse(install.success);
        assertTrue(install.message.startsWith("安装失败："));
        assertTrue(install.message.contains("应用上下文不可用"));

        AppTools.ActionResult uninstall = AppTools.uninstallApp(null, "com.example.app");
        assertFalse(uninstall.success);
        assertTrue(uninstall.message.startsWith("卸载失败："));
        assertTrue(uninstall.message.contains("应用上下文不可用"));

        AppTools.ActionResult settings = AppTools.openAppSettings(null, "com.example.app");
        assertFalse(settings.success);
        assertTrue(settings.message.startsWith("打开应用设置失败："));
        assertTrue(settings.message.contains("应用上下文不可用"));
    }

    @Test
    public void actionResultNeverExposesNullMessage() {
        AppTools.ActionResult ok = new AppTools.ActionResult(true, "已打开");
        assertTrue(ok.success);
        assertEquals("已打开", ok.message);

        AppTools.ActionResult fail = new AppTools.ActionResult(false, null);
        assertFalse(fail.success);
        assertEquals("", fail.message);
    }
}
