package com.DR.RF.page;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 检查 GitCode 上最新 Release 的纯逻辑（网络 + JSON），供更新界面和启动时静默检查共用。
 *
 * <p>0.1.15.1 起支持 429 兜底：GitCode 的公开 API 对匿名请求限流（HTTP 429）时，
 * 自动改读仓库 main 分支上的静态清单 {@code update.json}（raw.gitcode.com CDN，
 * 不受 API 限流影响）；两条通道都失败时给出友好提示，并可在更新页改用浏览器打开发布页。</p>
 *
 * <p>发版提醒：每次发布新版本后，请同步更新仓库根目录的 {@code update.json}
 * （tag / notes / apkUrl / pageUrl），否则 API 限流期间的备用检查会停留在旧版本。</p>
 */
public final class UpdateChecker {

    public static final String RELEASES_API =
            "https://api.gitcode.com/api/v5/repos/Fantasm_s/WhaleShell/releases/latest";
    public static final String RELEASES_PAGE =
            "https://gitcode.com/Fantasm_s/WhaleShell/releases";
    /** 备用通道：仓库 main 分支根目录的静态更新清单（raw CDN，不走 api.gitcode.com） */
    public static final String FALLBACK_JSON_URL =
            "https://raw.gitcode.com/Fantasm_s/WhaleShell/raw/main/update.json";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 8000;

    public static final class Info {
        public final String tag;
        public final String notes;
        public final String apkUrl;
        public final String pageUrl;
        /** true 表示本次结果来自备用通道 update.json（主 API 失败 / 被限流） */
        public final boolean fallback;

        Info(String tag, String notes, String apkUrl, String pageUrl) {
            this(tag, notes, apkUrl, pageUrl, false);
        }

        Info(String tag, String notes, String apkUrl, String pageUrl, boolean fallback) {
            this.tag = tag;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.pageUrl = pageUrl;
            this.fallback = fallback;
        }
    }

    private UpdateChecker() {
    }

    /**
     * 查询最新版本。先走官方 API；失败（含 HTTP 429 限流）时自动尝试静态备用清单。
     * 两条通道都失败才抛 IOException，消息已整理成用户能看懂的话。
     */
    public static Info fetchLatest() throws IOException {
        String primaryError;
        try {
            return fetchFromApi();
        } catch (Exception e) {
            primaryError = describe(e);
        }
        try {
            Info mirrored = fetchFromMirror();
            if (mirrored != null) {
                return mirrored;
            }
            throw new IOException("备用清单为空");
        } catch (Exception fallbackError) {
            throw new IOException(describeFailure(primaryError, describe(fallbackError)));
        }
    }

    // ===================== 通道一：GitCode Release API =====================

    private static Info fetchFromApi() throws Exception {
        JSONObject json = new JSONObject(downloadText(RELEASES_API));
        String tag = trimToNull(json.optString("tag_name", null));
        if (tag == null) {
            throw new IOException("Release 数据缺少版本号");
        }
        String notes = json.optString("body", "");
        String apkUrl = null;
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String name = asset.optString("name", "");
                if (isApkName(name)) {
                    String url = trimToNull(asset.optString("browser_download_url", null));
                    if (url != null) {
                        apkUrl = url;
                        break;
                    }
                }
            }
        }
        String pageUrl = trimToNull(json.optString("page_url", null));
        if (pageUrl == null) {
            pageUrl = pageUrlForTag(tag);
        }
        return new Info(tag, notes, apkUrl, pageUrl, false);
    }

    // ===================== 通道二：静态备用清单 update.json =====================

    private static Info fetchFromMirror() throws Exception {
        // 带上时间戳，避免 CDN 长时间缓存旧清单；raw CDN 不走 api.gitcode.com，不会 429
        String url = FALLBACK_JSON_URL + "?t=" + System.currentTimeMillis();
        JSONObject json = new JSONObject(downloadText(url));
        String tag = firstNonEmpty(
                json.optString("tag", null),
                json.optString("tag_name", null),
                json.optString("version", null));
        if (tag == null) {
            throw new IOException("备用清单缺少版本号");
        }
        String notes = firstNonEmpty(
                json.optString("notes", null),
                json.optString("body", null),
                json.optString("releaseNotes", null));
        if (notes == null) {
            notes = "";
        }
        String apkUrl = firstNonEmpty(
                json.optString("apkUrl", null),
                json.optString("apk_url", null),
                json.optString("downloadUrl", null));
        String pageUrl = firstNonEmpty(
                json.optString("pageUrl", null),
                json.optString("page_url", null));
        if (pageUrl == null) {
            pageUrl = pageUrlForTag(tag);
        }
        return new Info(tag, notes, apkUrl, pageUrl, true);
    }

    // ===================== 网络 / 解析辅助 =====================

    private static String downloadText(String url) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("User-Agent", "WhaleShell-UpdateChecker");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder result = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    result.append(line);
                }
            }
            return result.toString();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 是否为 APK 附件文件名（忽略大小写 / 前后空白） */
    static boolean isApkName(String name) {
        if (name == null) {
            return false;
        }
        String value = name.trim().toLowerCase(Locale.ROOT);
        return value.endsWith(".apk");
    }

    /**
     * 两条通道都失败时的用户提示。429 单独说明「接口限流」，避免用户以为是手机坏了。
     * 包内可见，便于单元测试。
     */
    static String describeFailure(String primaryError, String mirrorError) {
        String primary = primaryError == null ? "" : primaryError.trim();
        String mirror = mirrorError == null ? "" : mirrorError.trim();
        if (primary.isEmpty()) {
            primary = "未知错误";
        }
        if (mirror.isEmpty()) {
            mirror = "未知错误";
        }
        String lower = primary.toLowerCase(Locale.ROOT);
        if (primary.contains("429") || lower.contains("too many")) {
            return "GitCode 接口限流（HTTP 429），备用通道也不可用（" + mirror
                    + "）。请稍后重试，或点下方用浏览器打开发布页";
        }
        return "更新检查失败（" + primary + "；备用通道：" + mirror
                + "）。请稍后重试，或点下方用浏览器打开发布页";
    }

    private static String describe(Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = error.getClass().getSimpleName();
        }
        return message.trim();
    }

    private static String pageUrlForTag(String tag) {
        return RELEASES_PAGE + "/tag/" + tag;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonEmpty(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            String trimmed = trimToNull(value);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }

    // ===================== 版本比较 =====================

    public static int compareVersions(String v1, String v2) {
        String[] parts1 = normalizeVersion(v1).split("\\.");
        String[] parts2 = normalizeVersion(v2).split("\\.");
        int len = Math.max(parts1.length, parts2.length);
        for (int i = 0; i < len; i++) {
            int num1 = i < parts1.length ? parseIntSafe(parts1[i]) : 0;
            int num2 = i < parts2.length ? parseIntSafe(parts2[i]) : 0;
            if (num1 != num2) {
                return num1 < num2 ? -1 : 1;
            }
        }
        return 0;
    }

    /** 去掉开头的 v/V、空白和非版本字符，版本号比较不再因大小写崩溃 */
    public static String normalizeVersion(String version) {
        if (version == null) {
            return "0";
        }
        String value = version.trim();
        while (value.startsWith("v") || value.startsWith("V")) {
            value = value.substring(1).trim();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.') {
                sb.append(c);
            }
        }
        return sb.length() == 0 ? "0" : sb.toString();
    }

    private static int parseIntSafe(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return 0;
        }
    }
}
