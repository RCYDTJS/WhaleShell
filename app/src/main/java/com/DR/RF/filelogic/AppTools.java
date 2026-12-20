package com.DR.RF.filelogic;

import android.annotation.TargetApi;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.storage.StorageManager;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Whale AI 的「包管理」工具逻辑：查看应用详情、安装 APK、卸载应用、打开应用系统设置。
 *
 * <p>设计要点：
 * <ul>
 *   <li>所有公开方法都不抛异常（失败时返回带中文说明的 {@link ActionResult} / {@link AppDetails}），
 *       并且可以在后台线程安全调用（不依赖主线程 Looper）。</li>
 *   <li>不执行静默安装/卸载：安装与卸载只负责校验并打开系统确认页，最终由用户点击确认，
 *       系统确认不可被跳过。</li>
 *   <li>部分系统（鸿蒙 / 卓易通容器）会限制 PackageManager 的应用枚举：{@link #getAppInfo}
 *       会回退到 {@code pm path <pkg>} + {@code PackageManager.getPackageArchiveInfo} 读取 APK；
 *       卸载/打开设置的存在性检查也会用 pm path 兜底。</li>
 *   <li>占用统计来自 {@link StorageStatsManager}（Android 8.0+，通常需要系统级
 *       PACKAGE_USAGE_STATS 授权）；无权限或失败时三个字节字段为 -1，绝不虚构数据，
 *       由 {@code statsNote} 与 {@code summary} 说明仅显示 APK 大小。</li>
 *   <li>不做任何 Manifest / 权限改动；安装使用已声明的 REQUEST_INSTALL_PACKAGES 与已有
 *       FileProvider（authority 为 {@code ${applicationId}.fileprovider}，cache-path 覆盖 cache/）。</li>
 * </ul>
 */
public final class AppTools {

    /** APK 大小上限：2 GiB（与人类可读上限一致，超过直接拒绝，避免复制到缓存时撑爆空间）。 */
    public static final long MAX_APK_BYTES = 2L * 1024L * 1024L * 1024L;

    /** summary 最多展示的权限条数（已授予 + 未授予合计）；完整列表始终保留在字段中。 */
    private static final int MAX_SUMMARY_PERMISSIONS = 40;

    /** summary 的最大字符数（避免占用过多 AI 上下文）。 */
    private static final int MAX_SUMMARY_CHARS = 4000;

    private static final String SUMMARY_TRUNCATED_SUFFIX = "\n…（摘要过长，已截断）";

    private static final String APK_MIME_TYPE = "application/vnd.android.package-archive";

    /** 暂存 APK 文件名：仅清理自己生成的 install-<时间戳>[-序号].apk，绝不碰其它文件。 */
    private static final Pattern STAGING_NAME_PATTERN =
            Pattern.compile("^install-\\d+(?:-\\d+)?\\.apk$");

    /** 旧暂存文件的最长保留时间：安装器可能在确认页停留较久，24 小时内不清理。 */
    private static final long STAGING_MAX_AGE_MS = 24L * 60L * 60L * 1000L;

    /** 收到安装 Intent 的常见系统安装器 / 权限控制器包名；逐个授予读 URI 权限，失败静默忽略。 */
    private static final String[] INSTALLER_PACKAGES = {
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.huawei.packageinstaller",
            "com.hihonor.packageinstaller",
            "com.miui.packageinstaller"
    };

    /**
     * 包名：以字母开头，只含字母/数字/下划线，可用点分段（每段同样以字母开头）。
     * 常规应用至少两段（如 com.example.app）；同时允许单段，以兼容系统框架包 {@code android} 等特例。
     * 该字符集也保证包名拼接进只读 pm 命令时不含任何 shell 元字符。
     */
    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*$");

    private static final int MAX_PACKAGE_NAME_LENGTH = 255;

    private static final String[] SYSTEM_PATH_PREFIXES = {
            "/system/", "/system_ext/", "/product/", "/vendor/", "/odm/", "/apex/",
            "/oem/", "/vendor_dlkm/", "/system_dlkm/"
    };

    private AppTools() {
    }

    // ==================================================================================
    // 数据结构
    // ==================================================================================

    /**
     * 应用详情。成功时 {@code success == true} 且 {@code error == ""}；
     * 失败时 {@code success == false}，{@code error} 与 {@code summary} 都是可直接展示的中文说明。
     *
     * <p>列表字段永不为 null（成功但系统未提供权限时为空列表）；时间戳未知为 0；
     * 占用统计未知/不可用时 appBytes/dataBytes/cacheBytes 为 -1。
     */
    public static final class AppDetails {
        public final boolean success;
        /** 失败时可直接展示的中文原因；成功为 ""。 */
        public final String error;
        public final String packageName;
        public final String label;
        /** 可空，但字段本身永不为 null（未知为 ""）。 */
        public final String versionName;
        /** 未知为 -1（部分归档解析场景可能为 0）。 */
        public final long versionCode;
        /** 未知为 -1。 */
        public final int uid;
        public final boolean systemApp;
        public final boolean enabled;
        /** 安装来源包名；未知为 ""。 */
        public final String installerPackage;
        /** APK（base.apk）路径；未知为 ""。 */
        public final String apkPath;
        /** APK 字节数；未知/不可读为 0。 */
        public final long apkSize;
        public final long firstInstallTime;
        public final long lastUpdateTime;
        /** 未知为 0。 */
        public final int targetSdk;
        /** 未知为 0。 */
        public final int minSdk;
        /** 可空，但字段本身永不为 null（未知为 ""）。 */
        public final String dataDir;
        /** 声明的权限（完整列表，永不为 null）。 */
        public final List<String> requestedPermissions;
        /** 已授予的权限（完整列表，永不为 null；正常是 requestedPermissions 的子集）。 */
        public final List<String> grantedPermissions;
        /** 来自 StorageStatsManager；无权限/失败/低版本为 -1。 */
        public final long appBytes;
        public final long dataBytes;
        public final long cacheBytes;
        /** 占用统计的来源/限制说明，永不为 null。 */
        public final String statsNote;
        /** 可直接展示或交给 AI 的中文多行完整摘要（≤ 4000 字符）；失败时等于 error。 */
        public final String summary;

        // 以下为包内（含纯 JVM 单测、摘要生成）使用的辅助标记，不属于对外字段约定。
        final boolean permissionsKnown;
        final boolean fromShellFallback;
        final boolean archiveFound;
        final boolean enabledKnown;

        private AppDetails(Draft d) {
            this.success = d.success;
            this.error = d.error == null ? "" : d.error;
            String pkg = d.packageName == null ? "" : d.packageName;
            this.packageName = pkg;
            String lbl = d.label == null ? "" : d.label;
            this.label = lbl.isEmpty() ? pkg : lbl;
            this.versionName = d.versionName == null ? "" : d.versionName;
            this.versionCode = d.versionCode;
            this.uid = d.uid;
            this.systemApp = d.systemApp;
            this.enabled = d.enabled;
            this.installerPackage = d.installerPackage == null ? "" : d.installerPackage;
            this.apkPath = d.apkPath == null ? "" : d.apkPath;
            this.apkSize = d.apkSize;
            this.firstInstallTime = d.firstInstallTime;
            this.lastUpdateTime = d.lastUpdateTime;
            this.targetSdk = d.targetSdk;
            this.minSdk = d.minSdk;
            this.dataDir = d.dataDir == null ? "" : d.dataDir;
            List<String> req = d.requestedPermissions == null
                    ? new ArrayList<String>() : d.requestedPermissions;
            List<String> granted = d.grantedPermissions == null
                    ? new ArrayList<String>() : d.grantedPermissions;
            this.requestedPermissions = Collections.unmodifiableList(new ArrayList<>(req));
            this.grantedPermissions = Collections.unmodifiableList(new ArrayList<>(granted));
            this.appBytes = d.appBytes;
            this.dataBytes = d.dataBytes;
            this.cacheBytes = d.cacheBytes;
            this.statsNote = d.statsNote == null ? "" : d.statsNote;
            this.permissionsKnown = d.permissionsKnown;
            this.fromShellFallback = d.fromShellFallback;
            this.archiveFound = d.archiveFound;
            this.enabledKnown = d.enabledKnown;
            if (!this.success) {
                this.summary = this.error;
            } else {
                String text = buildSummary(this);
                if (text.length() > MAX_SUMMARY_CHARS) {
                    text = text.substring(0, MAX_SUMMARY_CHARS - SUMMARY_TRUNCATED_SUFFIX.length())
                            + SUMMARY_TRUNCATED_SUFFIX;
                }
                this.summary = text;
            }
        }
    }

    /** 安装 / 卸载 / 打开设置的结果；message 为可直接展示给用户或交给 AI 的中文说明。 */
    public static final class ActionResult {
        public final boolean success;
        public final String message;

        public ActionResult(boolean success, String message) {
            this.success = success;
            this.message = message == null ? "" : message;
        }
    }

    /** 构造过程中的可变草稿；只在 AppTools 内部（及同包纯 JVM 单测）使用，最终复制为不可变的 AppDetails。 */
    static final class Draft {
        boolean success = true;
        String error = "";
        String packageName = "";
        String label = "";
        String versionName = "";
        long versionCode = -1L;
        int uid = -1;
        boolean systemApp = false;
        boolean enabled = true;
        String installerPackage = "";
        String apkPath = "";
        long apkSize = 0L;
        long firstInstallTime = 0L;
        long lastUpdateTime = 0L;
        int targetSdk = 0;
        int minSdk = 0;
        String dataDir = "";
        List<String> requestedPermissions = new ArrayList<>();
        List<String> grantedPermissions = new ArrayList<>();
        long appBytes = -1L;
        long dataBytes = -1L;
        long cacheBytes = -1L;
        String statsNote = "";
        boolean permissionsKnown = true;
        boolean fromShellFallback = false;
        boolean archiveFound = false;
        boolean enabledKnown = true;

        AppDetails build() {
            return new AppDetails(this);
        }
    }

    private static final class AppLookup {
        boolean exists;
        String label = "";
    }

    // ==================================================================================
    // 公开 API：查看应用详情
    // ==================================================================================

    /**
     * 查询指定包名应用的详情（不修改任何状态）。任何异常都会被捕获并以 success=false 返回。
     *
     * <p>流程：PackageManager.getPackageInfo（含权限）→ 取不到时回退
     * {@code pm path <pkg>} + {@code getPackageArchiveInfo}；随后尝试 StorageStatsManager
     * 读取占用（失败则 -1 并在 statsNote 说明）。
     */
    public static AppDetails getAppInfo(Context context, String packageName) {
        String requested = packageName == null ? "" : packageName.trim();
        try {
            if (context == null) {
                return failed(requested, "读取应用信息失败：应用上下文不可用");
            }
            if (requested.isEmpty()) {
                return failed(requested, "读取应用信息失败：包名不能为空");
            }
            if (!isValidPackageName(requested)) {
                return failed(requested, "读取应用信息失败：包名格式无效「" + brief(requested, 80)
                        + "」，正确格式类似 com.example.app（以字母开头，只含字母、数字、下划线和点，每段以字母开头）");
            }
            PackageManager pm;
            try {
                pm = context.getPackageManager();
            } catch (Throwable t) {
                pm = null;
            }
            if (pm == null) {
                return failed(requested, "读取应用信息失败：无法获取系统 PackageManager");
            }

            Draft d = new Draft();
            d.packageName = requested;

            // 1) 首选 PackageManager 正常查询
            PackageInfo info = null;
            ApplicationInfo ai = null;
            try {
                info = pm.getPackageInfo(requested,
                        PackageManager.GET_PERMISSIONS | PackageManager.GET_META_DATA);
            } catch (Throwable ignored) {
                info = null;
            }
            if (info != null) {
                try {
                    ai = info.applicationInfo;
                } catch (Throwable ignored) {
                    ai = null;
                }
            }
            if (ai == null) {
                try {
                    ai = pm.getApplicationInfo(requested, PackageManager.GET_META_DATA);
                } catch (Throwable ignored) {
                    ai = null;
                }
            }

            if (info != null || ai != null) {
                fillFromPackageManager(d, pm, info, ai);
                // 个别容器下 PackageManager 能给出基本信息但 sourceDir 为空/不可读，用 pm path 补齐
                if (!hasUsableApkPath(d.apkPath)) {
                    String shellPath = preferredApkPath(pmPath(requested));
                    if (!shellPath.isEmpty()) {
                        if (d.apkPath.isEmpty()) {
                            d.apkPath = shellPath;
                        } else if (!hasUsableApkPath(d.apkPath)) {
                            d.apkPath = shellPath;
                        }
                        if (!d.systemApp) {
                            d.systemApp = inferSystemApp(d.apkPath);
                        }
                    }
                }
            } else {
                // 2) PackageManager 被限制（鸿蒙 / 卓易通等）：pm path + APK 归档解析兜底
                List<String> paths = pmPath(requested);
                String apkPath = preferredApkPath(paths);
                if (apkPath.isEmpty()) {
                    return failed(requested, "读取应用信息失败：未找到包名为「" + brief(requested, 100)
                            + "」的应用（PackageManager 与 pm 命令均未查询到，请确认包名是否正确以及应用是否已安装）");
                }
                d.fromShellFallback = true;
                d.apkPath = apkPath;
                d.systemApp = inferSystemApp(apkPath);
                d.label = requested;
                d.enabled = true;
                d.enabledKnown = false;

                PackageInfo archive = null;
                try {
                    archive = pm.getPackageArchiveInfo(apkPath,
                            PackageManager.GET_PERMISSIONS | PackageManager.GET_META_DATA);
                } catch (Throwable ignored) {
                    archive = null;
                }
                if (archive != null) {
                    d.archiveFound = true;
                    fillFromArchive(d, pm, archive, apkPath);
                } else {
                    // 连 archive 都解析不了：仍返回 APK 路径/大小，明确说明只能读到 APK 本身
                    d.archiveFound = false;
                    d.permissionsKnown = false;
                    d.enabledKnown = false;
                    d.label = requested;
                }
                // 归档里的 uid 往往是 0（占位），尝试用 `pm list packages -U` 补真实 UID；失败保持 -1
                if (d.uid <= 0) {
                    int shellUid = shellUid(requested);
                    if (shellUid > 0) {
                        d.uid = shellUid;
                    }
                }
            }

            d.apkSize = apkSizeOf(d.apkPath);
            if (d.label == null || d.label.trim().isEmpty()) {
                d.label = d.packageName;
            }

            // 3) 占用统计（可能无权限/厂商差异，失败全部 -1 且不抛出）
            loadStorageStats(context, requested, d);
            return d.build();
        } catch (Throwable t) {
            return failed(requested, "读取应用信息失败：" + describeError(t));
        }
    }

    /** 读取 PackageManager 正常返回的应用信息。 */
    @SuppressWarnings("deprecation")
    private static void fillFromPackageManager(Draft d, PackageManager pm, PackageInfo info,
                                               ApplicationInfo ai) {
        d.enabledKnown = ai != null;
        if (ai != null) {
            d.label = labelOf(pm, ai, d.packageName);
            d.uid = ai.uid;
            String src = firstNonEmpty(ai.sourceDir, ai.publicSourceDir);
            d.systemApp = ((ai.flags & (ApplicationInfo.FLAG_SYSTEM
                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) || inferSystemApp(src);
            d.enabled = ai.enabled;
            d.apkPath = src;
            String dd = "";
            try {
                dd = ai.dataDir == null ? "" : ai.dataDir.trim();
            } catch (Throwable ignored) {
            }
            d.dataDir = dd;
            try {
                d.targetSdk = ai.targetSdkVersion;
            } catch (Throwable ignored) {
            }
            d.minSdk = minSdkOf(ai);
        }
        if (info != null) {
            d.permissionsKnown = true;
            d.versionName = info.versionName == null ? "" : info.versionName;
            d.versionCode = versionCodeOf(info);
            d.firstInstallTime = Math.max(0L, info.firstInstallTime);
            d.lastUpdateTime = Math.max(0L, info.lastUpdateTime);
            try {
                String installer = pm.getInstallerPackageName(d.packageName);
                if (installer != null) {
                    d.installerPackage = installer.trim();
                }
            } catch (Throwable ignored) {
            }
            fillPermissions(d, info);
        } else {
            // 只拿到 ApplicationInfo：版本、时间、权限等不可知，保持未知默认值
            d.permissionsKnown = false;
        }
    }

    /** 用 getPackageArchiveInfo 的归档结果填充（PackageManager 被限制时的回退）。 */
    private static void fillFromArchive(Draft d, PackageManager pm, PackageInfo archive,
                                        String apkPath) {
        d.permissionsKnown = true;
        d.enabledKnown = false;
        d.enabled = true;
        d.versionName = archive.versionName == null ? "" : archive.versionName;
        d.versionCode = versionCodeOf(archive);
        d.installerPackage = "";
        d.firstInstallTime = 0L;
        d.lastUpdateTime = 0L;

        ApplicationInfo ai = null;
        try {
            ai = archive.applicationInfo;
        } catch (Throwable ignored) {
            ai = null;
        }
        if (ai != null) {
            try {
                ai.sourceDir = apkPath;
            } catch (Throwable ignored) {
            }
            try {
                ai.publicSourceDir = apkPath;
            } catch (Throwable ignored) {
            }
            int archiveUid = -1;
            try {
                archiveUid = ai.uid;
            } catch (Throwable ignored) {
            }
            // 归档解析出的 uid 通常为 0（并非真实 UID），只有 >0 才采信
            d.uid = archiveUid > 0 ? archiveUid : -1;
            boolean systemFlag = false;
            try {
                systemFlag = (ai.flags & (ApplicationInfo.FLAG_SYSTEM
                        | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            } catch (Throwable ignored) {
            }
            d.systemApp = systemFlag || inferSystemApp(apkPath);
            d.label = archiveLabel(pm, ai, apkPath, d.packageName);
            try {
                d.targetSdk = ai.targetSdkVersion;
            } catch (Throwable ignored) {
            }
            d.minSdk = minSdkOf(ai);
            String dd = "";
            try {
                dd = ai.dataDir == null ? "" : ai.dataDir.trim();
            } catch (Throwable ignored) {
            }
            // 归档里的 dataDir 通常为空：不猜测/不伪造，保持 "" 并在 summary 显示未知
            d.dataDir = dd;
        } else {
            d.systemApp = inferSystemApp(apkPath);
            d.label = d.packageName;
        }
        fillPermissions(d, archive);
    }

    /** 整理 requestedPermissions / requestedPermissionsFlags；去重、去空、null 安全。 */
    private static void fillPermissions(Draft d, PackageInfo info) {
        d.requestedPermissions.clear();
        d.grantedPermissions.clear();
        String[] requested = info.requestedPermissions;
        int[] flags = info.requestedPermissionsFlags;
        if (requested == null) {
            return;
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < requested.length; i++) {
            String permission = requested[i];
            if (permission == null) {
                continue;
            }
            permission = permission.trim();
            if (permission.isEmpty() || !seen.add(permission)) {
                continue;
            }
            d.requestedPermissions.add(permission);
            boolean granted = false;
            try {
                if (flags != null && i < flags.length) {
                    granted = (flags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                }
            } catch (Throwable ignored) {
                granted = false;
            }
            if (granted) {
                d.grantedPermissions.add(permission);
            }
        }
    }

    // ==================================================================================
    // 公开 API：安装 APK（只打开系统确认页，绝不静默安装）
    // ==================================================================================

    /**
     * 校验 APK 并打开系统安装确认页。最终必须由用户在系统界面点击「安装」，WhaleShell 不能跳过确认。
     *
     * <p>返回约定：
     * <ul>
     *   <li>校验失败 / 解析失败 / 未授权未知来源 / 无法打开安装器：success=false，message 为中文说明；
     *       未授权未知来源时会先打开系统授权页（若可打开），且不发起安装、不复制文件。</li>
     *   <li>成功把安装 Intent 交给系统安装器：success=true，message 含包名/版本/临时路径与确认提示；
     *       暂存文件保留在 cache/install/ 供安装器读取，下次安装时只清理超过 24 小时的旧暂存文件。</li>
     * </ul>
     */
    public static ActionResult installApk(Context context, File apkFile) {
        File staged = null;
        boolean handedOff = false;
        try {
            if (context == null) {
                return failure("安装失败：应用上下文不可用");
            }
            if (apkFile == null) {
                return failure("安装失败：未指定 APK 文件");
            }
            String fileName = apkFile.getName();
            if (!isApkName(fileName)) {
                return failure("安装失败：仅支持 .apk 安装包（当前文件：" + brief(fileName, 80) + "）");
            }
            if (!apkFile.exists()) {
                return failure("安装失败：APK 文件不存在：" + apkFile.getAbsolutePath());
            }
            if (!apkFile.isFile()) {
                return failure("安装失败：不是普通文件：" + apkFile.getAbsolutePath());
            }
            if (!apkFile.canRead()) {
                return failure("安装失败：没有读取该 APK 文件的权限：" + apkFile.getAbsolutePath());
            }
            long apkLength = apkFile.length();
            if (apkLength <= 0L) {
                return failure("安装失败：APK 文件为空（0 字节）：" + apkFile.getAbsolutePath());
            }
            if (!isPlausibleApkSize(apkLength)) {
                return failure("安装失败：APK 文件过大（" + humanSize(apkLength) + "），上限为 "
                        + humanSize(MAX_APK_BYTES) + "，已拒绝安装");
            }

            final PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return failure("安装失败：无法获取系统 PackageManager");
            }

            // 1) 解析 APK 元数据；解析失败视为无效 APK（可能不完整或只是拆分分包）
            PackageInfo archive = null;
            try {
                archive = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            } catch (Throwable ignored) {
                archive = null;
            }
            if (archive == null) {
                return failure("安装失败：无法将该文件解析为有效的 APK（可能下载不完整、已损坏，或只是拆分 APK 的分包）。请重新获取完整安装包后重试。");
            }
            String pkg = archive.packageName == null ? "" : archive.packageName.trim();
            if (!isValidPackageName(pkg)) {
                return failure("安装失败：APK 内的包名无效或缺失，无法安装");
            }
            String versionName = archive.versionName == null ? "" : archive.versionName.trim();
            long newVersionCode = versionCodeOf(archive);
            String apkLabel = archiveLabel(pm, archive.applicationInfo, apkFile.getAbsolutePath(), pkg);
            String versionText = versionName.isEmpty() ? "未知" : versionName;
            if (newVersionCode > 0L) {
                versionText += "（versionCode " + newVersionCode + "）";
            }

            // 2) 已安装同包名且版本更高：仅提示可能降级，不阻塞
            String downgradeWarning = "";
            try {
                PackageInfo installed = pm.getPackageInfo(pkg, 0);
                long installedCode = versionCodeOf(installed);
                if (installedCode > 0L && newVersionCode > 0L && installedCode > newVersionCode) {
                    downgradeWarning = "\n注意：设备上已安装的版本（versionCode " + installedCode
                            + "）高于待安装版本（versionCode " + newVersionCode
                            + "），可能为降级安装，系统可能拒绝；如被拒绝请先卸载旧版本或改用更高版本。";
                }
            } catch (Throwable ignored) {
                // 未安装或查询失败：不阻塞安装
            }

            // 3) Android 8.0+ 检查「安装未知应用」授权；未授权则先引导到系统授权页（不发起安装）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                boolean canInstall = true;
                try {
                    canInstall = pm.canRequestPackageInstalls();
                } catch (Throwable ignored) {
                    // 无法判断时交给系统安装器最终校验
                    canInstall = true;
                }
                if (!canInstall) {
                    String selfPkg = "";
                    try {
                        selfPkg = context.getPackageName();
                    } catch (Throwable ignored) {
                    }
                    try {
                        Intent grantIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + selfPkg));
                        grantIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(grantIntent);
                    } catch (Throwable t) {
                        return failure("安装失败：尚未允许 WhaleShell 安装未知应用，且无法自动打开授权设置页（"
                                + describeError(t)
                                + "）。请手动到「系统设置 → 应用 → 特殊应用权限 → 安装未知应用」中允许 WhaleShell 后重试。待安装："
                                + apkLabel + "（" + pkg + "）。");
                    }
                    return failure("尚未允许 WhaleShell 安装未知应用：已打开系统授权设置页，请开启「允许来自此来源的应用」后重新调用安装（本次尚未发起安装，也未复制文件）。待安装："
                            + apkLabel + "（" + pkg + "）" + versionText + "。");
                }
            }

            // 4) 复制到 cache/install/ 暂存；文件名完全由我们生成，不含用户输入（无路径穿越）
            File cacheDir = context.getCacheDir();
            if (cacheDir == null) {
                return failure("安装失败：无法获取应用缓存目录");
            }
            File stagingDir = new File(cacheDir, "install");
            if (!stagingDir.isDirectory() && !stagingDir.mkdirs() && !stagingDir.isDirectory()) {
                return failure("安装失败：无法创建临时安装目录：" + stagingDir.getAbsolutePath());
            }
            cleanOldStagingFiles(stagingDir);
            File dest = nextStagingFile(stagingDir);
            File source = apkFile.getAbsoluteFile();
            boolean sameFile = false;
            try {
                sameFile = dest.getCanonicalPath().equals(source.getCanonicalPath());
            } catch (Throwable ignored) {
            }
            if (!sameFile) {
                long usable = 0L;
                try {
                    usable = stagingDir.getUsableSpace();
                } catch (Throwable ignored) {
                }
                if (usable > 0L && usable < apkLength) {
                    return failure("安装失败：缓存目录可用空间不足（需要 " + humanSize(apkLength)
                            + "，可用约 " + humanSize(usable) + "），无法暂存安装包");
                }
                boolean copied;
                try {
                    copied = copyFile(source, dest, apkLength);
                } catch (Throwable t) {
                    deleteQuietly(dest);
                    return failure("安装失败：复制安装包到临时目录失败（" + describeError(t) + "）");
                }
                if (!copied) {
                    deleteQuietly(dest);
                    return failure("安装失败：复制安装包不完整（源文件可能在复制过程中被修改），请重试");
                }
            }
            staged = dest;

            // 5) FileProvider → content:// URI（cache-path path="." 已覆盖 cache/install/）
            Uri uri;
            try {
                uri = FileProvider.getUriForFile(context,
                        context.getPackageName() + ".fileprovider", staged);
            } catch (Throwable t) {
                deleteQuietly(staged);
                staged = null;
                return failure("安装失败：无法为安装包生成 FileProvider 共享地址（" + describeError(t)
                        + "），请检查 FileProvider 配置");
            }

            // 6) 构造 ACTION_VIEW Intent；用 ClipData 携带 URI，兼容更多系统安装器
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, APK_MIME_TYPE);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                intent.setClipData(ClipData.newRawUri("apk", uri));
            } catch (Throwable ignored) {
            }
            // 显式优先选中系统安装器：WhaleShell 自身也能接收 APK 的 VIEW Intent（用于「用 WhaleShell 打开」），
            // 如果保持隐式 Intent，部分系统会先弹「打开方式」选择器，甚至被用户选回 WhaleShell 形成循环。
            // 这里只在确实找到非本应用的安装器时才 setPackage；找不到则保留系统默认选择。
            try {
                String installerTarget = null;
                List<ResolveInfo> handlers = context.getPackageManager()
                        .queryIntentActivities(intent, 0);
                if (handlers != null) {
                    for (ResolveInfo ri : handlers) {
                        String candidate = ri != null && ri.activityInfo != null
                                ? ri.activityInfo.packageName : null;
                        if (candidate == null || candidate.equals(context.getPackageName())) {
                            continue;
                        }
                        for (String known : INSTALLER_PACKAGES) {
                            if (known.equals(candidate)) {
                                installerTarget = candidate;
                                break;
                            }
                        }
                        if (installerTarget != null) {
                            break;
                        }
                    }
                    if (installerTarget == null) {
                        for (ResolveInfo ri : handlers) {
                            String candidate = ri != null && ri.activityInfo != null
                                    ? ri.activityInfo.packageName : null;
                            if (candidate != null && !candidate.equals(context.getPackageName())) {
                                installerTarget = candidate;
                                break;
                            }
                        }
                    }
                }
                if (installerTarget != null) {
                    intent.setPackage(installerTarget);
                }
            } catch (Throwable ignored) {
                // 查询失败时保持隐式 Intent，由系统给出选择器；不阻断安装流程。
            }
            // 额外给常见安装器/权限控制器授予读权限；包不存在时系统会静默忽略/抛异常，均不影响主流程
            for (String installerPkg : INSTALLER_PACKAGES) {
                try {
                    context.grantUriPermission(installerPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable ignored) {
                }
            }

            StringBuilder message = new StringBuilder();
            message.append("已打开系统安装确认页，最终需要用户点击「安装」确认；WhaleShell 不能跳过系统确认。\n");
            message.append("待安装应用：").append(apkLabel).append("（").append(pkg).append("）\n");
            message.append("版本：").append(versionText).append('\n');
            message.append("APK 大小：").append(humanSize(apkLength)).append('\n');
            message.append("临时安装包：").append(staged.getAbsolutePath()).append('\n');
            message.append("说明：安装包已复制到应用缓存目录并通过 FileProvider 共享；安装完成前请勿删除该临时文件，"
                    + "下次安装时会自动清理超过 24 小时的旧暂存文件。");
            if (!downgradeWarning.isEmpty()) {
                message.append(downgradeWarning);
            }

            // 7) 交给系统安装器（后台线程 + FLAG_ACTIVITY_NEW_TASK 可直接调用）
            try {
                context.startActivity(intent);
            } catch (Throwable t) {
                deleteQuietly(staged);
                staged = null;
                if (t instanceof android.content.ActivityNotFoundException) {
                    return failure("安装失败：系统没有可用的 APK 安装器（ActivityNotFoundException），无法打开安装确认页。");
                }
                if (t instanceof SecurityException) {
                    return failure("安装失败：系统拒绝了打开安装确认页的请求（" + describeError(t)
                            + "）。请确认已允许 WhaleShell 安装未知应用后重试。");
                }
                return failure("安装失败：打开系统安装确认页失败（" + describeError(t) + "）");
            }
            handedOff = true;
            return new ActionResult(true, message.toString());
        } catch (Throwable t) {
            if (staged != null && !handedOff) {
                deleteQuietly(staged);
            }
            return failure("安装失败：" + describeError(t));
        }
    }

    // ==================================================================================
    // 公开 API：卸载应用（只打开系统卸载确认页，绝不静默卸载）
    // ==================================================================================

    /**
     * 打开系统卸载确认页。禁止卸载 WhaleShell 自身（会关闭当前会话），任何情况下都不会静默卸载。
     * 系统应用 / 设备管理器应用可能被系统禁止卸载，message 中已提示。
     */
    public static ActionResult uninstallApp(Context context, String packageName) {
        try {
            if (context == null) {
                return failure("卸载失败：应用上下文不可用");
            }
            String pkg = packageName == null ? "" : packageName.trim();
            if (pkg.isEmpty()) {
                return failure("卸载失败：包名不能为空");
            }
            if (!isValidPackageName(pkg)) {
                return failure("卸载失败：包名格式无效「" + brief(pkg, 80)
                        + "」，正确格式类似 com.example.app（以字母开头，只含字母、数字、下划线和点）");
            }
            String self = "";
            try {
                self = context.getPackageName();
            } catch (Throwable ignored) {
            }
            if (self != null && !self.isEmpty() && pkg.equalsIgnoreCase(self)) {
                return failure("卸载失败：不能由 AI 卸载 WhaleShell 自身（" + self
                        + "）。卸载 WhaleShell 会关闭当前会话并清除应用数据；请用户手动到系统设置 → 应用 中卸载。");
            }
            PackageManager pm = null;
            try {
                pm = context.getPackageManager();
            } catch (Throwable ignored) {
            }
            AppLookup lookup = lookupApp(pm, pkg);
            if (!lookup.exists) {
                return failure("卸载失败：未找到该应用（包名：" + brief(pkg, 100)
                        + "；可能未安装或系统限制访问）");
            }
            Intent intent = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(intent);
            } catch (Throwable t) {
                return failure("卸载失败：无法打开系统卸载确认页（" + describeError(t) + "）");
            }
            return new ActionResult(true,
                    "已打开系统卸载确认页，需要用户手动点击「卸载」确认；系统应用/设备管理器应用可能无法卸载。\n目标应用："
                            + lookup.label + "（" + pkg + "）");
        } catch (Throwable t) {
            return failure("卸载失败：" + describeError(t));
        }
    }

    // ==================================================================================
    // 公开 API：打开应用系统设置
    // ==================================================================================

    /**
     * 打开指定应用的系统详情页（设置 → 应用信息），用户可在此手动管理权限、存储、通知等。
     * 会校验包名并确认应用存在（PackageManager 查不到时用 pm path 兜底）。
     */
    public static ActionResult openAppSettings(Context context, String packageName) {
        try {
            if (context == null) {
                return failure("打开应用设置失败：应用上下文不可用");
            }
            String pkg = packageName == null ? "" : packageName.trim();
            if (pkg.isEmpty()) {
                return failure("打开应用设置失败：包名不能为空");
            }
            if (!isValidPackageName(pkg)) {
                return failure("打开应用设置失败：包名格式无效「" + brief(pkg, 80)
                        + "」，正确格式类似 com.example.app（以字母开头，只含字母、数字、下划线和点）");
            }
            PackageManager pm = null;
            try {
                pm = context.getPackageManager();
            } catch (Throwable ignored) {
            }
            AppLookup lookup = lookupApp(pm, pkg);
            if (!lookup.exists) {
                return failure("打开应用设置失败：未找到该应用（包名：" + brief(pkg, 100)
                        + "；可能未安装或系统限制访问）");
            }
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + pkg));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(intent);
            } catch (Throwable t) {
                return failure("打开应用设置失败：无法打开系统应用详情页（" + describeError(t) + "）");
            }
            return new ActionResult(true, "已打开系统应用详情页：" + lookup.label + "（" + pkg
                    + "）。可在其中查看权限与存储占用，或手动管理应用。");
        } catch (Throwable t) {
            return failure("打开应用设置失败：" + describeError(t));
        }
    }

    // ==================================================================================
    // 纯辅助函数（不依赖 Android 运行时，可用纯 JVM 单测覆盖）
    // ==================================================================================

    /**
     * 1024 进制的人类可读大小：B / KiB / MiB / GiB / TiB。
     * 负数（表示未知）返回「未知」；0 返回 "0 B"；1024 返回 "1.0 KiB"；1 GiB 返回 "1.00 GiB"。
     */
    public static String humanSize(long bytes) {
        if (bytes < 0L) {
            return "未知";
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double value = bytes / 1024.0;
        String[] units = {"KiB", "MiB", "GiB", "TiB"};
        int index = 0;
        while (value >= 1024.0 && index < units.length - 1) {
            value /= 1024.0;
            index++;
        }
        if (index <= 1) {
            return String.format(Locale.ROOT, "%.1f %s", value, units[index]);
        }
        return String.format(Locale.ROOT, "%.2f %s", value, units[index]);
    }

    /**
     * 时间戳（毫秒）→ 本地时区 "yyyy-MM-dd HH:mm:ss"；0 或负数（未知）返回「未知」。
     * 无法格式化时退化为毫秒数字符串，不抛异常。
     */
    public static String formatTime(long millis) {
        if (millis <= 0L) {
            return "未知";
        }
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
            format.setTimeZone(TimeZone.getDefault());
            return format.format(new Date(millis));
        } catch (Throwable t) {
            return String.valueOf(millis);
        }
    }

    /**
     * 包名格式校验（会先 trim）：非空、总长 ≤ 255、以 ASCII 字母开头，只允许字母/数字/下划线，
     * 可用点分段且每段以字母开头（常规应用至少两段如 com.example.app；兼容系统框架包 android 这类单段名）。
     * 不做 PackageManager 存在性检查。
     */
    public static boolean isValidPackageName(String packageName) {
        if (packageName == null) {
            return false;
        }
        String text = packageName.trim();
        if (text.isEmpty() || text.length() > MAX_PACKAGE_NAME_LENGTH) {
            return false;
        }
        return PACKAGE_NAME_PATTERN.matcher(text).matches();
    }

    /**
     * 文件名是否以 .apk 结尾（大小写不敏感）。要求基本名非空、不含路径分隔符/空字符；
     * 不做 trim（真实文件名末尾的空格不应被当作 .apk 后缀）。
     */
    public static boolean isApkName(String fileName) {
        if (fileName == null || fileName.length() <= 4) {
            return false;
        }
        if (fileName.indexOf('/') >= 0 || fileName.indexOf('\\') >= 0 || fileName.indexOf('\0') >= 0) {
            return false;
        }
        return fileName.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    /** APK 大小是否在合理范围：大于 0 且不超过 {@link #MAX_APK_BYTES}（2 GiB）。 */
    public static boolean isPlausibleApkSize(long bytes) {
        return bytes > 0L && bytes <= MAX_APK_BYTES;
    }

    /**
     * 把权限整理成「已授予 / 未授予」两组文本（给 summary 用；字段本身保留完整列表）。
     *
     * <p>规则：
     * <ul>
     *   <li>null 安全；去空、去重、保留首次出现顺序；granted 中不在 requested 里的权限也会补进「已授予」。</li>
     *   <li>最多展示 max 条（已授予与未授予各占一半配额，多出的配额让给另一组）；超出时追加一行说明。</li>
     *   <li>没有权限时返回「（未声明任何权限）」；max ≤ 0 时不展示具体条目，仅给出统计与截断说明。</li>
     * </ul>
     */
    public static String joinPermissionSummary(List<String> requested, List<String> granted, int max) {
        LinkedHashSet<String> requestedSet = new LinkedHashSet<>();
        if (requested != null) {
            for (String permission : requested) {
                if (permission == null) {
                    continue;
                }
                String text = permission.trim();
                if (!text.isEmpty()) {
                    requestedSet.add(text);
                }
            }
        }
        LinkedHashSet<String> grantedSet = new LinkedHashSet<>();
        if (granted != null) {
            for (String permission : granted) {
                if (permission == null) {
                    continue;
                }
                String text = permission.trim();
                if (!text.isEmpty()) {
                    grantedSet.add(text);
                }
            }
        }
        LinkedHashSet<String> all = new LinkedHashSet<>(requestedSet);
        all.addAll(grantedSet);
        if (all.isEmpty()) {
            return "（未声明任何权限）";
        }
        List<String> grantedList = new ArrayList<>();
        List<String> deniedList = new ArrayList<>();
        for (String permission : all) {
            if (grantedSet.contains(permission)) {
                grantedList.add(permission);
            } else {
                deniedList.add(permission);
            }
        }

        int budget = Math.max(0, max);
        int deniedQuota = budget / 2;
        int grantedQuota = budget - deniedQuota; // 已授予略优先
        int showGranted = Math.min(grantedList.size(), grantedQuota);
        int showDenied = Math.min(deniedList.size(), budget - showGranted);
        int remaining = budget - showGranted - showDenied;
        if (remaining > 0) {
            int add = Math.min(remaining, grantedList.size() - showGranted);
            showGranted += add;
            remaining -= add;
        }
        if (remaining > 0) {
            int add = Math.min(remaining, deniedList.size() - showDenied);
            showDenied += add;
        }

        int total = grantedList.size() + deniedList.size();
        int shown = showGranted + showDenied;
        StringBuilder sb = new StringBuilder();
        sb.append("已授予（").append(grantedList.size()).append(" 项）：");
        if (showGranted <= 0) {
            sb.append(grantedList.isEmpty() ? "无" : "（未展示）");
        } else {
            appendLimited(sb, grantedList, showGranted);
        }
        sb.append('\n');
        sb.append("未授予（").append(deniedList.size()).append(" 项）：");
        if (showDenied <= 0) {
            sb.append(deniedList.isEmpty() ? "无" : "（未展示）");
        } else {
            appendLimited(sb, deniedList, showDenied);
        }
        if (shown < total) {
            sb.append('\n').append("（权限较多，仅展示 ").append(shown).append('/').append(total)
                    .append(" 项；完整列表见 requestedPermissions / grantedPermissions 字段）");
        }
        return sb.toString();
    }

    private static void appendLimited(StringBuilder sb, List<String> items, int limit) {
        for (int i = 0; i < limit && i < items.size(); i++) {
            if (i > 0) {
                sb.append('、');
            }
            sb.append(items.get(i));
        }
    }

    /** 从 `pm path` 的输出路径中选主 APK：优先 base.apk，其次任意 .apk，最后第一条。 */
    static String preferredApkPath(List<String> paths) {
        if (paths == null || paths.isEmpty()) {
            return "";
        }
        for (String path : paths) {
            if (path != null && path.trim().toLowerCase(Locale.ROOT).endsWith("base.apk")) {
                return path.trim();
            }
        }
        for (String path : paths) {
            if (path != null && path.trim().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                return path.trim();
            }
        }
        for (String path : paths) {
            if (path != null && !path.trim().isEmpty()) {
                return path.trim();
            }
        }
        return "";
    }

    /** 根据 APK 所在分区推断是否系统应用（PackageManager 被限制时的近似判断）。 */
    static boolean inferSystemApp(String apkPath) {
        if (apkPath == null) {
            return false;
        }
        String path = apkPath.trim();
        if (path.isEmpty()) {
            return false;
        }
        for (String prefix : SYSTEM_PATH_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 是否为 AppTools 自己生成的暂存文件名（install-<时间戳>[-序号].apk），用于安全清理。 */
    static boolean isOwnStagingFileName(String fileName) {
        return fileName != null && STAGING_NAME_PATTERN.matcher(fileName).matches();
    }

    // ==================================================================================
    // 摘要生成
    // ==================================================================================

    private static String buildSummary(AppDetails d) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("应用信息：").append(d.label).append('\n');
        sb.append("包名：").append(d.packageName).append('\n');

        StringBuilder version = new StringBuilder();
        version.append(d.versionName.isEmpty() ? "未知" : d.versionName);
        if (d.versionCode > 0L) {
            version.append("（versionCode ").append(d.versionCode).append("）");
        } else if (d.versionCode < 0L) {
            version.append("（versionCode 未知）");
        } else {
            version.append("（versionCode 0）");
        }
        sb.append("版本：").append(version).append('\n');
        sb.append("UID：").append(d.uid >= 0 ? String.valueOf(d.uid) : "未知").append('\n');

        sb.append("类型：").append(d.systemApp ? "系统应用" : "用户应用");
        if (d.fromShellFallback) {
            sb.append("（PackageManager 受限，依据 APK 路径/内容推断）");
        }
        sb.append('\n');

        sb.append("启用状态：");
        if (d.enabledKnown) {
            sb.append(d.enabled ? "已启用" : "已停用");
        } else {
            sb.append("未知（系统限制了应用枚举，无法确认）");
        }
        sb.append('\n');

        sb.append("安装来源：").append(d.installerPackage.isEmpty() ? "未知（系统未提供）" : d.installerPackage)
                .append('\n');
        sb.append("目标 SDK：").append(d.targetSdk > 0 ? String.valueOf(d.targetSdk) : "未知")
                .append("，最低 SDK：").append(d.minSdk > 0 ? String.valueOf(d.minSdk) : "未知").append('\n');
        sb.append("首次安装时间：").append(formatTime(d.firstInstallTime)).append('\n');
        sb.append("最近更新时间：").append(formatTime(d.lastUpdateTime)).append('\n');
        sb.append("APK 路径：").append(d.apkPath.isEmpty() ? "未知" : d.apkPath).append('\n');
        if (d.apkSize > 0L) {
            sb.append("APK 大小：").append(humanSize(d.apkSize)).append("（").append(d.apkSize)
                    .append(" 字节）\n");
        } else {
            sb.append("APK 大小：未知（未能读取到 APK 文件大小，可能无读取权限）\n");
        }
        sb.append("数据目录：").append(d.dataDir.isEmpty() ? "未知（系统未提供）" : d.dataDir).append('\n');

        if (d.requestedPermissions.isEmpty() && d.grantedPermissions.isEmpty()) {
            if (d.permissionsKnown) {
                sb.append("权限：未声明任何权限\n");
            } else {
                sb.append("权限：未知（系统限制了应用枚举，无法读取权限列表）\n");
            }
        } else {
            int declared = Math.max(d.requestedPermissions.size(), d.grantedPermissions.size());
            sb.append("权限：声明 ").append(declared).append(" 项，已授予 ")
                    .append(d.grantedPermissions.size()).append(" 项\n");
            String block = joinPermissionSummary(d.requestedPermissions, d.grantedPermissions,
                    MAX_SUMMARY_PERMISSIONS);
            String[] lines = block.split("\n");
            for (String line : lines) {
                sb.append("  ").append(line).append('\n');
            }
        }

        boolean anyStats = d.appBytes >= 0L || d.dataBytes >= 0L || d.cacheBytes >= 0L;
        if (anyStats) {
            boolean allStats = d.appBytes >= 0L && d.dataBytes >= 0L && d.cacheBytes >= 0L;
            sb.append("占用统计：应用 ").append(sizeOrUnknown(d.appBytes))
                    .append(" · 数据 ").append(sizeOrUnknown(d.dataBytes))
                    .append(" · 缓存 ").append(sizeOrUnknown(d.cacheBytes));
            if (allStats) {
                long totalBytes = saturatingAdd(saturatingAdd(d.appBytes, d.dataBytes), d.cacheBytes);
                sb.append(" · 合计 ").append(humanSize(totalBytes));
            }
            sb.append("（来自系统 StorageStatsManager）\n");
        } else {
            String note = d.statsNote == null ? "" : d.statsNote.trim();
            sb.append(note.isEmpty()
                    ? "占用统计：不可用（未获取到系统统计信息，仅显示 APK 大小）"
                    : note).append('\n');
        }

        if (d.fromShellFallback) {
            if (d.archiveFound) {
                sb.append("说明：PackageManager 被系统限制，以上信息来自 pm path 与 APK 解析；启用状态、安装/更新时间、数据目录、UID 与占用统计可能无法获取或可能不准确。\n");
            } else {
                sb.append("说明：系统限制了应用枚举，仅能读取 APK 文件本身；版本、权限、UID、时间等详细信息无法获取。\n");
            }
        }
        return sb.toString().trim();
    }

    private static String sizeOrUnknown(long bytes) {
        return bytes >= 0L ? humanSize(bytes) : "未知";
    }

    private static long saturatingAdd(long a, long b) {
        if (a < 0L || b < 0L) {
            return -1L;
        }
        if (a > Long.MAX_VALUE - b) {
            return Long.MAX_VALUE;
        }
        return a + b;
    }

    // ==================================================================================
    // 占用统计（StorageStatsManager，API 26+，全部包在独立静态内部类里按需加载）
    // ==================================================================================

    /**
     * 尝试读取系统存储统计；任何失败都把 appBytes/dataBytes/cacheBytes 保持 -1，
     * 并写入准确的中文 statsNote，绝不虚构数据。
     */
    private static void loadStorageStats(Context context, String packageName, Draft d) {
        d.appBytes = -1L;
        d.dataBytes = -1L;
        d.cacheBytes = -1L;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            d.statsNote = "占用统计：Android 8.0 以下系统不支持 StorageStatsManager，仅显示 APK 大小；可到系统设置查看应用存储占用";
            return;
        }
        try {
            StatsApi26.load(context, packageName, d);
            d.statsNote = "占用统计：来自系统 StorageStatsManager（应用 " + humanSize(d.appBytes)
                    + "，数据 " + humanSize(d.dataBytes) + "，缓存 " + humanSize(d.cacheBytes) + "）";
        } catch (SecurityException e) {
            d.appBytes = -1L;
            d.dataBytes = -1L;
            d.cacheBytes = -1L;
            d.statsNote = "占用统计：系统未授予占用统计权限，仅显示 APK 大小；可到系统设置查看应用存储占用";
        } catch (Throwable t) {
            d.appBytes = -1L;
            d.dataBytes = -1L;
            d.cacheBytes = -1L;
            d.statsNote = "占用统计：系统限制或统计失败，仅显示 APK 大小；可到系统设置查看应用存储占用";
        }
    }

    /**
     * API 26+ 的 StorageStatsManager 调用。单独放在静态内部类中，低版本设备不会加载/解析这些类。
     * 已核对 compileSdk 36 签名：
     *   StorageManager.getUuidForPath(File) throws IOException
     *   StorageStatsManager.queryStatsForPackage(UUID, String, UserHandle) throws IOException, NameNotFoundException
     *   StorageStats.getAppBytes()/getDataBytes()/getCacheBytes()
     */
    @TargetApi(Build.VERSION_CODES.O)
    private static final class StatsApi26 {
        private StatsApi26() {
        }

        static void load(Context context, String packageName, Draft d) throws Exception {
            StorageStatsManager statsManager =
                    (StorageStatsManager) context.getSystemService(Context.STORAGE_STATS_SERVICE);
            StorageManager storageManager =
                    (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
            if (statsManager == null || storageManager == null) {
                throw new IllegalStateException("存储统计服务不可用");
            }
            File dataDir = context.getDataDir();
            if (dataDir == null) {
                throw new IllegalStateException("无法获取应用数据目录");
            }
            UUID uuid = storageManager.getUuidForPath(dataDir);
            StorageStats stats = statsManager.queryStatsForPackage(
                    uuid, packageName, android.os.Process.myUserHandle());
            if (stats == null) {
                throw new IllegalStateException("系统返回空的存储统计");
            }
            long app = stats.getAppBytes();
            long data = stats.getDataBytes();
            long cache = stats.getCacheBytes();
            d.appBytes = app < 0L ? -1L : app;
            d.dataBytes = data < 0L ? -1L : data;
            d.cacheBytes = cache < 0L ? -1L : cache;
            if (d.appBytes < 0L && d.dataBytes < 0L && d.cacheBytes < 0L) {
                throw new IllegalStateException("存储统计结果全部无效");
            }
        }
    }

    // ==================================================================================
    // 包名查询 / shell 回退
    // ==================================================================================

    /**
     * 查询应用是否存在并尽量取 label：先 PackageManager.getApplicationInfo，
     * 失败（鸿蒙/卓易通限制）再用 `pm path <pkg>` 兜底。不抛异常。
     */
    private static AppLookup lookupApp(PackageManager pm, String pkg) {
        AppLookup result = new AppLookup();
        if (pm != null) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                if (ai != null) {
                    result.exists = true;
                    result.label = labelOf(pm, ai, pkg);
                }
            } catch (Throwable ignored) {
            }
        }
        if (!result.exists) {
            try {
                if (!pmPath(pkg).isEmpty()) {
                    result.exists = true;
                    result.label = pkg;
                }
            } catch (Throwable ignored) {
            }
        }
        if (result.label == null || result.label.trim().isEmpty()) {
            result.label = pkg;
        }
        return result;
    }

    /** `pm path <pkg>`：返回所有 package: 路径；命令失败或无结果返回空列表，不抛异常。 */
    private static List<String> pmPath(String packageName) {
        List<String> paths = new ArrayList<>();
        if (!isValidPackageName(packageName)) {
            return paths;
        }
        String pkg = packageName.trim();
        List<String> lines = runShell("pm path " + pkg, 5000L);
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String text = line.trim();
            if (!text.startsWith("package:")) {
                continue;
            }
            String path = text.substring("package:".length()).trim();
            if (!path.isEmpty() && !paths.contains(path)) {
                paths.add(path);
            }
        }
        return paths;
    }

    /**
     * 通过 `pm list packages -U <pkg>` 尝试获取真实 UID（输出形如 package:com.foo uid:10123）。
     * 仅作补充：命令不支持/格式不符/失败时返回 -1。
     */
    private static int shellUid(String packageName) {
        if (!isValidPackageName(packageName)) {
            return -1;
        }
        String pkg = packageName.trim();
        try {
            List<String> lines = runShell("pm list packages -U " + pkg, 5000L);
            for (String line : lines) {
                if (line == null) {
                    continue;
                }
                String text = line.trim();
                if (!text.startsWith("package:")) {
                    continue;
                }
                String rest = text.substring("package:".length());
                int uidAt = rest.indexOf(" uid:");
                if (uidAt <= 0) {
                    continue;
                }
                String listedPkg = rest.substring(0, uidAt).trim();
                if (!pkg.equals(listedPkg)) {
                    continue;
                }
                String number = rest.substring(uidAt + " uid:".length()).trim();
                int space = number.indexOf(' ');
                if (space >= 0) {
                    number = number.substring(0, space);
                }
                try {
                    int uid = Integer.parseInt(number);
                    if (uid > 0) {
                        return uid;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * 执行一条只读 pm 命令并读取全部输出（stdout+stderr 合并），带看门狗超时，避免卡死。
     * 命令文本只由内部拼接，且包名已通过 {@link #isValidPackageName} 校验（无 shell 元字符）。
     */
    private static List<String> runShell(String command, long timeoutMs) {
        List<String> lines = new ArrayList<>();
        Process process = null;
        Thread watchdog = null;
        BufferedReader reader = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", command);
            pb.redirectErrorStream(true);
            try {
                pb.environment().put("PATH",
                        "/sbin:/system/sbin:/system/bin:/system/xbin:/vendor/bin");
            } catch (Throwable ignored) {
            }
            process = pb.start();
            final Process running = process;
            final long waitMs = Math.max(200L, timeoutMs);
            watchdog = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(waitMs);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    try {
                        if (running.isAlive()) {
                            running.destroy();
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "app-tools-pm-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();

            reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
                if (lines.size() >= 200) {
                    break;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (watchdog != null) {
                try {
                    watchdog.interrupt();
                } catch (Throwable ignored) {
                }
            }
            closeQuietly(reader);
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
        return lines;
    }

    // ==================================================================================
    // 暂存 / 复制辅助
    // ==================================================================================

    /** 清理 cache/install/ 下超过 24 小时的、由我们生成的 install-*.apk；其它文件一律不碰。同包可见便于纯 JVM 单测。 */
    static void cleanOldStagingFiles(File stagingDir) {
        try {
            File[] files = stagingDir.listFiles();
            if (files == null) {
                return;
            }
            long now = System.currentTimeMillis();
            for (File file : files) {
                try {
                    if (file == null || !file.isFile()) {
                        continue;
                    }
                    if (!isOwnStagingFileName(file.getName())) {
                        continue;
                    }
                    long modified = file.lastModified();
                    if (modified > 0L && now - modified > STAGING_MAX_AGE_MS) {
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 生成不冲突的暂存文件名：install-<毫秒时间戳>[-序号].apk（只含数字，无路径穿越风险）。同包可见便于纯 JVM 单测。 */
    static File nextStagingFile(File stagingDir) {
        long timestamp = System.currentTimeMillis();
        File dest = new File(stagingDir, "install-" + timestamp + ".apk");
        int suffix = 1;
        while (dest.exists() && suffix < 1000) {
            dest = new File(stagingDir, "install-" + timestamp + "-" + suffix + ".apk");
            suffix++;
        }
        if (dest.exists()) {
            long extra = Math.abs(System.nanoTime() % 1000000007L);
            dest = new File(stagingDir, "install-" + timestamp + "-" + extra + ".apk");
        }
        return dest;
    }

    /**
     * 把源 APK 完整复制到暂存文件。返回复制的字节数是否与预期一致；
     * 失败时抛 IOException（由调用方删除半成品并转为中文错误）。
     */
    private static boolean copyFile(File source, File dest, long expectedLength) throws IOException {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(source);
            out = new FileOutputStream(dest);
            byte[] buffer = new byte[64 * 1024];
            long total = 0L;
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                total += read;
            }
            out.flush();
            try {
                out.getFD().sync();
            } catch (Throwable ignored) {
            }
            return total == expectedLength;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null) {
            try {
                if (file.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // ==================================================================================
    // 字段小工具
    // ==================================================================================

    /** 取版本号：API 28+ 用 getLongVersionCode()，低版本退回 versionCode 字段；失败返回 -1。 */
    @SuppressWarnings("deprecation")
    private static long versionCodeOf(PackageInfo info) {
        if (info == null) {
            return -1L;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return info.getLongVersionCode();
            }
            return info.versionCode;
        } catch (Throwable t) {
            return -1L;
        }
    }

    /** minSdkVersion 字段 API 24 才公开；低版本或异常返回 0（未知）。 */
    private static int minSdkOf(ApplicationInfo ai) {
        if (ai == null) {
            return 0;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                return ai.minSdkVersion;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 取应用显示名：getApplicationLabel → loadLabel → 包名兜底；不抛异常。 */
    private static String labelOf(PackageManager pm, ApplicationInfo ai, String fallback) {
        if (ai == null) {
            return fallback;
        }
        String label = "";
        try {
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null) {
                label = cs.toString().trim();
            }
        } catch (Throwable ignored) {
        }
        if (label.isEmpty()) {
            try {
                CharSequence cs = ai.loadLabel(pm);
                if (cs != null) {
                    label = cs.toString().trim();
                }
            } catch (Throwable ignored) {
            }
        }
        return label.isEmpty() ? fallback : label;
    }

    /** 解析 APK 归档里的 label；先补齐 sourceDir/publicSourceDir 以便资源型 label 能加载，失败退回包名。 */
    private static String archiveLabel(PackageManager pm, ApplicationInfo ai, String apkPath,
                                      String fallback) {
        if (ai == null) {
            return fallback;
        }
        try {
            ai.sourceDir = apkPath;
            ai.publicSourceDir = apkPath;
        } catch (Throwable ignored) {
        }
        String label = "";
        try {
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null) {
                label = cs.toString().trim();
            }
        } catch (Throwable ignored) {
        }
        if (label.isEmpty()) {
            try {
                CharSequence cs = ai.loadLabel(pm);
                if (cs != null) {
                    label = cs.toString().trim();
                }
            } catch (Throwable ignored) {
            }
        }
        return label.isEmpty() ? fallback : label;
    }

    private static boolean hasUsableApkPath(String apkPath) {
        if (apkPath == null || apkPath.trim().isEmpty()) {
            return false;
        }
        try {
            File file = new File(apkPath);
            return file.isFile() && file.length() > 0L;
        } catch (Throwable t) {
            return false;
        }
    }

    private static long apkSizeOf(String apkPath) {
        if (apkPath == null || apkPath.trim().isEmpty()) {
            return 0L;
        }
        try {
            File file = new File(apkPath);
            if (!file.isFile()) {
                return 0L;
            }
            long length = file.length();
            return length > 0L ? length : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) {
            return a.trim();
        }
        if (b != null && !b.trim().isEmpty()) {
            return b.trim();
        }
        return "";
    }

    // ==================================================================================
    // 结果 / 错误小工具
    // ==================================================================================

    private static AppDetails failed(String packageName, String error) {
        Draft d = new Draft();
        d.success = false;
        d.error = error == null ? "" : error;
        d.packageName = packageName == null ? "" : packageName;
        d.label = d.packageName;
        d.enabledKnown = false;
        d.permissionsKnown = false;
        return d.build();
    }

    private static ActionResult failure(String message) {
        return new ActionResult(false, message);
    }

    /** 中文错误说明：异常简单类名 + message；没有 message 时只给类名。不包含堆栈。 */
    private static String describeError(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String name = t.getClass().getSimpleName();
        if (name == null || name.isEmpty()) {
            name = "异常";
        }
        String message = "";
        try {
            message = t.getMessage();
        } catch (Throwable ignored) {
        }
        if (message == null || message.trim().isEmpty()) {
            return name;
        }
        return name + "：" + message.trim();
    }

    /** 把用户提供的字符串压缩成适合放进错误提示的一行短文本（替换换行、限制长度）。 */
    private static String brief(String text, int max) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replace('\n', ' ').replace('\r', ' ').trim();
        if (oneLine.length() <= max) {
            return oneLine;
        }
        return oneLine.substring(0, Math.max(0, max)) + "…";
    }
}
