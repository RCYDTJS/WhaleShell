package com.DR.RF.page;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 检查 GitCode / GitHub 上最新 Release 的纯逻辑（网络 + JSON），供更新界面和启动时静默检查共用。
 *
 * <p>0.1.20.0 起提供两个更新源：用户可在「检查更新」页选择 GitCode（默认）或 GitHub。
 * 首选源不可用（限流、超时、404 等）时自动切换另一个源；每个源内部还各自带备用通道：</p>
 * <ul>
 *   <li>GitCode：Release API → git 标签 + Release 清单附件；</li>
 *   <li>GitHub：Releases API → main 分支原始 update.json 清单。</li>
 * </ul>
 *
 * <p>0.1.15.1 起支持 429 兜底：GitCode 的公开 API 对匿名请求限流（HTTP 429）时，
 * 自动走「Git 标签 + Release 清单资产」备用通道：</p>
 * <ol>
 *   <li>读取 {@code gitcode.com/.../*.git/info/refs?service=git-upload-pack}（git smart HTTP，
 *       不走 api.gitcode.com），找到移动标签 {@code latest} 指向的提交；</li>
 *   <li>在 refs/tags 中找与这个提交相同的版本标签（如 V0.1.15.1），即最新发布版本号；</li>
 *   <li>读取该 Release 的 {@code update.json} 附件拿完整更新说明 / APK 地址；
 *       若该附件不存在或读不到，就按约定拼出 APK 地址与 Release 页，仍能完成更新；
 *       启动静默检查、手动检查、新版本弹窗都共用这套双通道逻辑。</li>
 * </ol>
 *
 * <p>发版提醒：每次发布新版本后，请（1）把仓库根目录 {@code update.json} 同步成新版本，
 * 并作为 Release 附件上传（与 APK 一起）；（2）把轻量标签 {@code latest} 指到该版本提交并推送。
 * 否则 API 限流期间，备用通道会拿不到最新版本或完整说明。</p>
 */
public final class UpdateChecker {

    public static final String RELEASES_API =
            "https://api.gitcode.com/api/v5/repos/Fantasm_s/WhaleShell/releases/latest";
    public static final String RELEASES_PAGE =
            "https://gitcode.com/Fantasm_s/WhaleShell/releases";
    /** Git smart HTTP 的 refs 广告：不经过 api.gitcode.com，不受匿名 API 限流影响 */
    public static final String GIT_REFS_URL =
            "https://gitcode.com/Fantasm_s/WhaleShell.git/info/refs?service=git-upload-pack";
    /** 指向最新发布提交的轻量标签（每次发版同步移动） */
    public static final String LATEST_TAG = "latest";
    /** Release 附件里的清单文件名（与仓库根目录 update.json 同一份内容） */
    public static final String MANIFEST_ASSET_NAME = "update.json";

    public static final String SOURCE_GITCODE = "gitcode";
    public static final String SOURCE_GITHUB = "github";
    public static final String GITHUB_REPO = "RCYDTJS/WhaleShell";
    public static final String GITHUB_RELEASES_API =
            "https://api.github.com/repos/RCYDTJS/WhaleShell/releases/latest";
    public static final String GITHUB_RELEASES_PAGE =
            "https://github.com/RCYDTJS/WhaleShell/releases";
    /** GitHub 没有可用的 Release API 时，用 main 分支的原始 update.json 当备用清单 */
    public static final String GITHUB_MANIFEST_URL =
            "https://raw.githubusercontent.com/RCYDTJS/WhaleShell/main/update.json";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 8000;

    public static final class Info {
        public final String tag;
        public final String notes;
        public final String apkUrl;
        public final String pageUrl;
        /** true 表示本次结果来自备用通道（主 API 失败 / 被限流） */
        public final boolean fallback;
        /** 实际提供本次结果的更新源：{@link #SOURCE_GITCODE} 或 {@link #SOURCE_GITHUB} */
        public final String source;

        Info(String tag, String notes, String apkUrl, String pageUrl) {
            this(tag, notes, apkUrl, pageUrl, false);
        }

        Info(String tag, String notes, String apkUrl, String pageUrl, boolean fallback) {
            this(tag, notes, apkUrl, pageUrl, fallback, SOURCE_GITCODE);
        }

        Info(String tag, String notes, String apkUrl, String pageUrl, boolean fallback,
             String source) {
            this.tag = tag;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.pageUrl = pageUrl;
            this.fallback = fallback;
            this.source = normalizeSource(source);
        }
    }

    private UpdateChecker() {
    }

    /** 默认按 GitCode 优先查询（失败会尝试 GitHub）。 */
    public static Info fetchLatest() throws IOException {
        return fetchLatest(SOURCE_GITCODE);
    }

    /** 把任意输入归一成两个受支持的更新源之一；未知值回落到 GitCode。 */
    public static String normalizeSource(String source) {
        if (source != null && SOURCE_GITHUB.equalsIgnoreCase(source.trim())) {
            return SOURCE_GITHUB;
        }
        return SOURCE_GITCODE;
    }

    public static String otherSource(String source) {
        return SOURCE_GITHUB.equals(normalizeSource(source)) ? SOURCE_GITCODE : SOURCE_GITHUB;
    }

    public static String sourceLabel(String source) {
        return SOURCE_GITHUB.equals(normalizeSource(source)) ? "GitHub" : "GitCode";
    }

    /** 没有拿到具体 Release 信息时的默认发布页（跟随首选源）。 */
    public static String releasesPageFor(String source) {
        return SOURCE_GITHUB.equals(normalizeSource(source))
                ? GITHUB_RELEASES_PAGE : RELEASES_PAGE;
    }

    /**
     * 按首选源查询最新版本：首选源内部先走 API、失败走备用通道；仍失败就自动切到另一个源。
     * 两个源都不可用才抛 IOException，消息里同时带上两边的失败原因。
     */
    public static Info fetchLatest(String preferredSource) throws IOException {
        String first = normalizeSource(preferredSource);
        String second = otherSource(first);
        String firstError;
        try {
            return fetchFromSource(first, false);
        } catch (Exception e) {
            firstError = describe(e);
        }
        try {
            return fetchFromSource(second, true);
        } catch (Exception secondError) {
            throw new IOException(describeDualFailure(first, firstError, second,
                    describe(secondError)));
        }
    }

    private static Info fetchFromSource(String source, boolean fromOtherSource) throws Exception {
        if (SOURCE_GITHUB.equals(source)) {
            return fetchGitHub(source, fromOtherSource);
        }
        return fetchGitCode(source, fromOtherSource);
    }

    /** GitCode：Release API → git 标签 + 清单附件。 */
    private static Info fetchGitCode(String source, boolean fromOtherSource) throws IOException {
        String primaryError;
        try {
            Info info = fetchFromApi();
            return fromOtherSource
                    ? new Info(info.tag, info.notes, info.apkUrl, info.pageUrl, true, source)
                    : info;
        } catch (Exception e) {
            primaryError = describe(e);
        }
        try {
            Info mirrored = fetchFromGitRefs();
            if (mirrored != null) {
                return mirrored;
            }
            throw new IOException("备用通道无法确定最新版本");
        } catch (Exception fallbackError) {
            throw new IOException(describeFailure(primaryError, describe(fallbackError)));
        }
    }

    /** GitHub：Releases API → main 分支原始 update.json 清单。 */
    private static Info fetchGitHub(String source, boolean fromOtherSource) throws IOException {
        String apiError;
        try {
            Info info = fetchFromGitHubApi();
            return fromOtherSource
                    ? new Info(info.tag, info.notes, info.apkUrl, info.pageUrl, true, source)
                    : info;
        } catch (Exception e) {
            apiError = describe(e);
        }
        try {
            Info manifest = fetchFromGitHubManifest();
            return new Info(manifest.tag, manifest.notes, manifest.apkUrl, manifest.pageUrl,
                    true, source);
        } catch (Exception manifestError) {
            throw new IOException(describeFailure("GitHub API：" + apiError,
                    "GitHub 清单：" + describe(manifestError)));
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
        // 0.1.21.0：Release API 的 body 是面向 Release 页面的 Markdown（含标题、表格、
        // 长链接），在手机卡片里很难读。优先用同版本 update.json 里给人看的纯文本说明；
        // 拉不到清单时再退回 body，不影响更新功能。
        String readable = manifestNotes(tag,
                RELEASES_PAGE + "/download/" + tag + "/" + MANIFEST_ASSET_NAME);
        if (readable != null) {
            notes = readable;
        }
        return new Info(tag, notes, apkUrl, pageUrl, false);
    }

    /** 读取 update.json 的 notes；版本不匹配、网络失败或没有 notes 时返回 null。 */
    private static String manifestNotes(String tag, String manifestUrl) {
        try {
            JSONObject manifest = new JSONObject(downloadText(manifestUrl));
            String manifestTag = firstNonEmpty(
                    manifest.optString("tag", null),
                    manifest.optString("tag_name", null),
                    manifest.optString("version", null));
            if (manifestTag == null || compareVersions(manifestTag, tag) == 0) {
                String notes = firstNonEmpty(
                        manifest.optString("notes", null),
                        manifest.optString("body", null),
                        manifest.optString("releaseNotes", null));
                if (notes != null && !notes.trim().isEmpty()) {
                    return notes;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ===================== 通道二：Git 标签 + Release 清单资产 =====================

    private static Info fetchFromGitRefs() throws Exception {
        String refsText = downloadText(GIT_REFS_URL);
        String latestTag = findLatestReleaseTag(refsText);
        if (latestTag == null) {
            throw new IOException("版本标签读取失败");
        }
        String pageUrl = pageUrlForTag(latestTag);
        String apkUrl = apkUrlForTag(latestTag);
        String notes = null;

        // 尝试读取该 Release 的 update.json 附件（和 APK 同一个 CDN，不受 API 限流影响），拿完整说明
        try {
            // 注意：GitCode 的 Release 附件下载地址不能带 ?t= 之类的查询参数（会 404），直接用裸地址
            String manifestUrl = RELEASES_PAGE + "/download/" + latestTag + "/"
                    + MANIFEST_ASSET_NAME;
            JSONObject manifest = new JSONObject(downloadText(manifestUrl));
            String manifestTag = firstNonEmpty(
                    manifest.optString("tag", null),
                    manifest.optString("tag_name", null),
                    manifest.optString("version", null));
            // 清单必须是同一版本，防止缓存 / 旧附件错配
            if (manifestTag == null || compareVersions(manifestTag, latestTag) == 0) {
                notes = firstNonEmpty(
                        manifest.optString("notes", null),
                        manifest.optString("body", null),
                        manifest.optString("releaseNotes", null));
                String manifestApk = firstNonEmpty(
                        manifest.optString("apkUrl", null),
                        manifest.optString("apk_url", null),
                        manifest.optString("downloadUrl", null));
                if (manifestApk != null) {
                    apkUrl = manifestApk;
                }
                String manifestPage = firstNonEmpty(
                        manifest.optString("pageUrl", null),
                        manifest.optString("page_url", null));
                if (manifestPage != null) {
                    pageUrl = manifestPage;
                }
            }
        } catch (Exception ignored) {
            // 清单资产缺失 / 解析失败：不影响更新，使用下面的通用说明与约定地址
        }

        if (notes == null || notes.trim().isEmpty()) {
            notes = "已通过备用通道获取最新版本 " + latestTag
                    + "（GitCode 接口限流时自动启用）。点击「立即更新」下载安装；详细更新说明请查看 Release 页面："
                    + pageUrl;
        }
        return new Info(latestTag, notes, apkUrl, pageUrl, true);
    }

    // ===================== GitHub：通道一 Release API =====================

    private static Info fetchFromGitHubApi() throws Exception {
        JSONObject json = new JSONObject(downloadText(GITHUB_RELEASES_API));
        String tag = trimToNull(json.optString("tag_name", null));
        if (tag == null) {
            throw new IOException("GitHub Release 数据缺少版本号");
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
                if (isApkName(asset.optString("name", ""))) {
                    String url = trimToNull(asset.optString("browser_download_url", null));
                    if (url != null) {
                        apkUrl = url;
                        break;
                    }
                }
            }
        }
        String pageUrl = trimToNull(json.optString("html_url", null));
        if (pageUrl == null) {
            pageUrl = githubPageUrlForTag(tag);
        }
        // 0.1.21.0：同 GitCode，优先展示 update.json 的纯文本更新说明。
        String readable = manifestNotes(tag, GITHUB_MANIFEST_URL);
        if (readable != null) {
            notes = readable;
        }
        return new Info(tag, notes, apkUrl, pageUrl, false, SOURCE_GITHUB);
    }

    // ===================== GitHub：通道二 main 分支 update.json =====================

    private static Info fetchFromGitHubManifest() throws Exception {
        JSONObject manifest = new JSONObject(downloadText(GITHUB_MANIFEST_URL));
        String tag = firstNonEmpty(
                manifest.optString("tag", null),
                manifest.optString("tag_name", null),
                manifest.optString("version", null));
        if (tag == null) {
            throw new IOException("GitHub 清单缺少版本号");
        }
        String notes = firstNonEmpty(
                manifest.optString("notes", null),
                manifest.optString("body", null),
                manifest.optString("releaseNotes", null));
        JSONObject sources = manifest.optJSONObject("sources");
        JSONObject gh = sources == null ? null : sources.optJSONObject(SOURCE_GITHUB);
        String apkUrl = gh == null ? null : firstNonEmpty(
                gh.optString("apkUrl", null),
                gh.optString("apk_url", null));
        if (apkUrl == null) {
            apkUrl = firstNonEmpty(manifest.optString("githubApkUrl", null),
                    manifest.optString("github_apk_url", null));
        }
        if (apkUrl == null) {
            apkUrl = githubApkUrlForTag(tag);
        }
        String pageUrl = gh == null ? null : firstNonEmpty(
                gh.optString("pageUrl", null),
                gh.optString("page_url", null));
        if (pageUrl == null) {
            pageUrl = firstNonEmpty(manifest.optString("githubPageUrl", null),
                    manifest.optString("github_page_url", null));
        }
        if (pageUrl == null) {
            pageUrl = githubPageUrlForTag(tag);
        }
        if (notes == null || notes.trim().isEmpty()) {
            notes = "已从 GitHub 清单获取最新版本 " + tag + "。点击「立即更新」下载安装；详情见："
                    + pageUrl;
        }
        return new Info(tag, notes, apkUrl, pageUrl, true, SOURCE_GITHUB);
    }

    private static String githubPageUrlForTag(String tag) {
        return GITHUB_RELEASES_PAGE + "/tag/" + tag;
    }

    private static String githubApkUrlForTag(String tag) {
        String version = tag;
        while (version.startsWith("v") || version.startsWith("V")) {
            version = version.substring(1);
        }
        return GITHUB_RELEASES_PAGE + "/download/" + tag + "/WhaleShell_Managet_" + version + ".apk";
    }

    /**
     * 首选源和另一个源都失败时的用户提示：说明首选源与备用源各自的失败原因；
     * 首选源被限流时点明「接口限流」。
     */
    static String describeDualFailure(String primarySource, String primaryError,
                                      String secondarySource, String secondaryError) {
        String firstLabel = sourceLabel(primarySource);
        String secondLabel = sourceLabel(secondarySource);
        String primary = primaryError == null || primaryError.trim().isEmpty()
                ? "未知错误" : primaryError.trim();
        String secondary = secondaryError == null || secondaryError.trim().isEmpty()
                ? "未知错误" : secondaryError.trim();
        String lower = primary.toLowerCase(Locale.ROOT);
        if (primary.contains("429") || lower.contains("too many") || lower.contains("rate limit")) {
            return firstLabel + " 接口限流，备用源 " + secondLabel + " 也不可用（" + secondary
                    + "）。请稍后重试，或点下方用浏览器打开发布页";
        }
        return "更新检查失败（" + firstLabel + "：" + primary + "；备用源 " + secondLabel + "："
                + secondary + "）。请稍后重试，或点下方用浏览器打开发布页";
    }

    /**
     * 从 git-upload-pack 的 refs 广告里确定最新发布版本标签。纯字符串解析，便于单元测试。
     *
     * <p>规则：{@code refs/tags/latest}（轻量或附注标签均可）指向的提交，对应哪个版本标签，
     * 哪个就是最新版本；若没有 latest 标签，则退回「V0.x 中版本号最大」的启发式，
     * 避免被仓库里历史遗留的 V1.x / V2.x 旧标签误导。</p>
     */
    static String findLatestReleaseTag(String refsText) {
        if (refsText == null || refsText.isEmpty()) {
            return null;
        }
        Map<String, String> direct = new HashMap<>();
        Map<String, String> peeled = new HashMap<>();
        Pattern linePattern = Pattern.compile("([0-9a-fA-F]{40})\\s+refs/tags/(\\S+)");
        String latestSha = null;

        for (String line : refsText.split("\\r?\\n")) {
            Matcher m = linePattern.matcher(line);
            if (!m.find()) {
                continue;
            }
            String sha = m.group(1).toLowerCase(Locale.ROOT);
            String name = m.group(2);
            if (name.endsWith("^{}")) {
                String base = name.substring(0, name.length() - 3);
                peeled.put(base, sha);
                if (LATEST_TAG.equals(base)) {
                    latestSha = sha;
                }
            } else {
                direct.put(name, sha);
            }
        }
        if (latestSha == null) {
            latestSha = peeled.get(LATEST_TAG);
        }
        if (latestSha == null) {
            latestSha = direct.get(LATEST_TAG);
        }

        // 所有版本标签（排除 latest 自身与旧式非版本标签）
        Pattern versionPattern = Pattern.compile("^[Vv]?\\d+(\\.\\d+)+$");
        List<String> candidates = new ArrayList<>();
        for (String name : direct.keySet()) {
            if (!LATEST_TAG.equals(name) && versionPattern.matcher(name).matches()) {
                candidates.add(name);
            }
        }
        for (String name : peeled.keySet()) {
            if (!LATEST_TAG.equals(name) && versionPattern.matcher(name).matches()
                    && !candidates.contains(name)) {
                candidates.add(name);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }

        String best = null;
        if (latestSha != null) {
            // 版本标签对应提交：附注标签取 ^{} 指向的提交，轻量标签取直接 SHA
            for (String name : candidates) {
                String commit = peeled.containsKey(name) ? peeled.get(name) : direct.get(name);
                if (latestSha.equals(commit)) {
                    if (best == null || compareVersions(name, best) > 0) {
                        best = name;
                    }
                }
            }
        }
        // 兜底启发式：只从 V0.x 里选版本号最大的（当前 0.x 版本线；旧 V1/V2 标签忽略）。
        // 即使 latest 标签存在但忘了移动（还指向旧版），也能给出 V0.x 中最大的版本。
        String highestV0 = null;
        for (String name : candidates) {
            String normalized = normalizeVersion(name);
            if (!normalized.startsWith("0.")) {
                continue;
            }
            if (highestV0 == null || compareVersions(name, highestV0) > 0) {
                highestV0 = name;
            }
        }
        if (best == null) {
            return highestV0;
        }
        if (highestV0 != null && compareVersions(highestV0, best) > 0) {
            return highestV0;
        }
        return best;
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
                    result.append(line).append('\n');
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

    /** 按固定发版约定拼 APK 地址：V0.1.15.1 → .../download/V0.1.15.1/WhaleShell_Managet_0.1.15.1.apk */
    private static String apkUrlForTag(String tag) {
        String version = tag;
        while (version.startsWith("v") || version.startsWith("V")) {
            version = version.substring(1);
        }
        return RELEASES_PAGE + "/download/" + tag + "/WhaleShell_Managet_" + version + ".apk";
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
