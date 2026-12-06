package com.DR.RF.page;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 检查 GitCode 上最新 Release 的纯逻辑（网络 + JSON），供更新界面和启动时静默检查共用。
 */
public final class UpdateChecker {

    public static final String RELEASES_API =
            "https://api.gitcode.com/api/v5/repos/Fantasm_s/WhaleShell/releases/latest";
    public static final String RELEASES_PAGE =
            "https://gitcode.com/Fantasm_s/WhaleShell/releases";

    public static final class Info {
        public final String tag;
        public final String notes;
        public final String apkUrl;
        public final String pageUrl;

        Info(String tag, String notes, String apkUrl, String pageUrl) {
            this.tag = tag;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.pageUrl = pageUrl;
        }
    }

    private UpdateChecker() {
    }

    public static Info fetchLatest() throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(RELEASES_API);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder result = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                result.append(line);
            }
            reader.close();

            JSONObject json = new JSONObject(result.toString());
            String tag = json.getString("tag_name");
            String notes = json.optString("body", "");

            String apkUrl = null;
            JSONArray assets = json.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.getJSONObject(i);
                    String name = asset.optString("name", "");
                    if (name.toLowerCase().endsWith(".apk")) {
                        apkUrl = asset.optString("browser_download_url", null);
                        break;
                    }
                }
            }
            return new Info(tag, notes, apkUrl, RELEASES_PAGE + "/tag/" + tag);
        } catch (Exception e) {
            throw new IOException(e.getMessage() == null ? e.toString() : e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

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
