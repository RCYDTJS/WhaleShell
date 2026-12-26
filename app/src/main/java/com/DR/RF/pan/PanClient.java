package com.DR.RF.pan;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 夸克 / UC 分享解析与免登录直链获取（按公开网页接口实现，不依赖网页 Cookie；
 * 夸克非图片文件需用户自己提供已登录 Cookie）。
 */
public final class PanClient {
    /** 与取链接口声明的客户端身份保持一致，避免下载直链与 UA 不匹配。 */
    public static final String UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/3.14.2 "
            + "Chrome/112.0.5615.165 Electron/24.1.3.8 Safari/537.36 Channel/pckk_other_ch";
    private static final String UC_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) uc-cloud-drive/2.5.20 "
            + "Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/ucpan_other_ch";

    private static final String QUARK_API = "https://drive-pc.quark.cn/1/clouddrive";
    private static final String QUARK_PAGE = "https://pan.quark.cn";
    private static final String QUARK_COMMON = "pr=ucpro&fr=pc&sys=win32&ve=3.14.2&uc_param_str=";
    private static final String UC_API = "https://pc-api.uc.cn";
    private static final String UC_PAGE = "https://drive.uc.cn";
    private static final String UC_COMMON = "pr=UCBrowser&fr=pc&sys=win32&ve=1.8.8";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 25_000;
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 30;

    private PanClient() {
    }

    /** 某个目录的一页/全部条目。 */
    public static final class Listing {
        public final String title;
        public final long total;
        public final List<PanEntry> entries;
        /** UC 每次 detail 都会在 token_info 里下发当前有效的 stoken；取链要用最新的。 */
        public final String stoken;

        Listing(String title, long total, List<PanEntry> entries) {
            this(title, total, entries, "");
        }

        Listing(String title, long total, List<PanEntry> entries, String stoken) {
            this.title = title == null ? "" : title;
            this.total = total;
            this.entries = entries;
            this.stoken = stoken == null ? "" : stoken;
        }
    }

    private static final class HttpResponse {
        final int code;
        final String body;
        final List<String> setCookies;

        HttpResponse(int code, String body, List<String> setCookies) {
            this.code = code;
            this.body = body;
            this.setCookies = setCookies;
        }
    }

    /** 解析分享链接：校验链接 → 换取 stoken → 列出根目录。 */
    public static PanShare resolve(String linkText, String passcodeOverride, String cookie)
            throws PanException {
        PanLink link = PanLink.parse(linkText);
        link = PanLink.withPasscode(link, passcodeOverride);
        String stoken = shareToken(link, cookie);
        Listing listing = listAll(link.provider, link.pwdId, stoken, "0", cookie);
        String title = listing.title.isEmpty() ? "分享文件" : listing.title;
        String activeToken = listing.stoken.isEmpty() ? stoken : listing.stoken;
        return new PanShare(link.provider, link.pwdId, link.passcode, activeToken, title,
                listing.total, listing.entries);
    }

    /** 列出分享内某个目录的全部条目（分页，最多 30 页 × 100 条）。 */
    public static Listing listAll(String provider, String pwdId, String stoken, String parentFid,
                                  String cookie) throws PanException {
        boolean quark = PanLink.QUARK.equals(provider);
        if (!quark && !PanLink.UC.equals(provider)) {
            throw new PanException("不支持的网盘：" + provider);
        }
        String pdir = parentFid == null || parentFid.isEmpty() ? "0" : parentFid;
        List<PanEntry> all = new ArrayList<>();
        String title = "";
        long total = -1;
        String activeToken = "";
        for (int page = 1; page <= MAX_PAGES; page++) {
            JSONObject data = detailPage(provider, pwdId, stoken, pdir, page, cookie);
            if (!quark) {
                String fresh = data.optString("_stoken", "");
                if (!fresh.isEmpty()) activeToken = fresh;
            }
            if (title.isEmpty()) {
                JSONObject share = data.optJSONObject("share");
                if (share != null) title = share.optString("title", "");
                if (title.isEmpty()) title = data.optString("title", "");
            }
            long pageTotal = readTotal(data, -1);
            if (pageTotal >= 0) total = pageTotal;
            JSONArray list = data.optJSONArray("list");
            if (list == null) {
                // 个别版本把列表放在 data.list.list 或 data.items
                JSONObject inner = data.optJSONObject("list");
                if (inner != null) list = inner.optJSONArray("list");
                if (list == null) list = data.optJSONArray("items");
            }
            if (list == null) break;
            int got = 0;
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                PanEntry e = PanEntry.from(o);
                if (e == null) continue;
                all.add(e);
                got++;
            }
            if (got == 0) break;
            if (total < 0) {
                // 没有总数时，只有不满一页才确定结束
                if (got < PAGE_SIZE) break;
            } else if (all.size() >= total) {
                break;
            }
            if (got < PAGE_SIZE) break;
        }
        if (total < 0) total = all.size();
        return new Listing(title, total, all, activeToken);
    }

    /** 为一个条目取直链（夸克需登录 Cookie 才能下非图片文件；UC 游客取链后带 __pugs）。 */
    public static PanDownloadTarget resolveDownload(PanShare share, PanEntry entry, String cookie)
            throws PanException {
        if (share == null || entry == null) throw new PanException("缺少分享或文件信息");
        if (entry.dir) throw new PanException("「" + entry.name + "」是文件夹，请展开后选择文件");
        if (PanLink.QUARK.equals(share.provider)) {
            return quarkDownload(share, entry, cookie);
        }
        if (PanLink.UC.equals(share.provider)) {
            return ucDownload(share, entry, cookie);
        }
        throw new PanException("不支持的网盘：" + share.provider);
    }

    private static PanDownloadTarget quarkDownload(PanShare share, PanEntry entry, String cookie)
            throws PanException {
        JSONObject body = new JSONObject();
        try {
            body.put("fids", new JSONArray().put(entry.fid));
            body.put("fids_token", new JSONArray().put(entry.shareFidToken));
            body.put("pwd_id", share.pwdId);
            body.put("stoken", share.stoken);
        } catch (JSONException e) {
            throw new PanException("构建下载请求失败：" + e.getMessage());
        }
        // 2026-12 实测：免转存取链走 /file/download（fids 数组 + fids_token 数组），
        // 游客（无 Cookie）对非图片文件返回 401 / 31001 require login。
        String url = QUARK_API + "/file/download?" + QUARK_COMMON + "&entry=ft";
        HttpResponse r = http("POST", url, body.toString(), cookie, QUARK_PAGE, QUARK_PAGE, UA_DESKTOP);
        JSONObject root = okJson(r, "夸克取直链");
        String direct = firstDownloadUrl(root);
        if (direct.isEmpty()) {
            String msg = root.optString("message", "");
            throw new PanException("夸克没有返回下载直链" + (msg.isEmpty() ? "" : "：" + msg)
                    + "。请确认文件未被删除；若提示需要登录，请填写已登录 pan.quark.cn 的 Cookie 后重试。");
        }
        String cdnCookie = mergeCookies(cookie, r.setCookies);
        return new PanDownloadTarget(direct, cdnCookie, UA_DESKTOP, QUARK_PAGE + "/");
    }

    private static PanDownloadTarget ucDownload(PanShare share, PanEntry entry, String cookie)
            throws PanException {
        String body;
        try {
            JSONObject b = new JSONObject();
            b.put("fids", new JSONArray().put(entry.fid));
            b.put("fids_token", new JSONArray().put(entry.shareFidToken));
            b.put("pwd_id", share.pwdId);
            b.put("stoken", share.stoken);
            body = b.toString();
        } catch (JSONException e) {
            throw new PanException("构建下载请求失败：" + e.getMessage());
        }
        String url = UC_API + "/1/clouddrive/file/download?" + UC_COMMON + "&entry=ft";
        HttpResponse r = http("POST", url, body, cookie, UC_PAGE + "/", UC_PAGE, UC_UA);
        JSONObject root = okJson(r, "UC 取直链");
        String direct = firstDownloadUrl(root);
        if (direct.isEmpty()) {
            String msg = root.optString("message", "");
            throw new PanException("UC 没有返回下载直链" + (msg.isEmpty() ? "" : "：" + msg)
                    + "。请确认文件未被删除或稍后重试。");
        }
        String cdnCookie = mergeCookies(cookie, r.setCookies);
        return new PanDownloadTarget(direct, cdnCookie, UC_UA, UC_PAGE + "/");
    }

    private static String shareToken(PanLink link, String cookie) throws PanException {
        boolean quark = link.isQuark();
        String url = (quark ? QUARK_API + "/share/sharepage/token?" + QUARK_COMMON
                : UC_API + "/1/clouddrive/share/sharepage/token?" + UC_COMMON);
        JSONObject body = new JSONObject();
        try {
            body.put("pwd_id", link.pwdId);
            body.put("passcode", link.passcode == null ? "" : link.passcode);
        } catch (JSONException e) {
            throw new PanException("构建 token 请求失败：" + e.getMessage());
        }
        String page = quark ? QUARK_PAGE : UC_PAGE;
        HttpResponse r = http("POST", url, body.toString(), cookie, page + "/", page, quark ? UA_DESKTOP : UC_UA);
        JSONObject root = okJson(r, link.providerLabel() + "读取分享");
        JSONObject data = root.optJSONObject("data");
        String token = data == null ? "" : data.optString("stoken", "");
        if (token.isEmpty() && data != null) token = data.optString("token", "");
        if (token.isEmpty()) {
            String msg = root.optString("message", "");
            throw new PanException(link.providerLabel() + "没有返回分享 token"
                    + (msg.isEmpty() ? "" : "：" + msg) + "。可能链接失效或提取码错误。");
        }
        return token;
    }

    private static JSONObject detailPage(String provider, String pwdId, String stoken,
                                         String pdirFid, int page, String cookie)
            throws PanException {
        boolean quark = PanLink.QUARK.equals(provider);
        String pageUrl = quark ? QUARK_PAGE : UC_PAGE;
        if (!quark) {
            // UC 的分享列表：POST /share/sharepage/v2/detail（GET 或旧路径都不可用）。
            Map<String, String> q = new LinkedHashMap<>();
            q.put("pr", "UCBrowser");
            q.put("fr", "pc");
            JSONObject body = new JSONObject();
            try {
                body.put("pwd_id", pwdId);
                body.put("stoken", stoken);
                body.put("pdir_fid", pdirFid);
                body.put("force", "0");
                body.put("_page", page);
                body.put("_size", PAGE_SIZE);
                body.put("_fetch_banner", "0");
                body.put("_fetch_share", "0");
                body.put("_fetch_total", "1");
                body.put("_sort", "file_type:asc,updated_at:desc");
                body.put("ver", 2);
                body.put("fetch_share_full_path", "0");
            } catch (JSONException e) {
                throw new PanException("构建目录请求失败：" + e.getMessage());
            }
            HttpResponse r = http("POST", UC_API + "/1/clouddrive/share/sharepage/v2/detail?" + form(q),
                    body.toString(), cookie, pageUrl + "/", pageUrl, UC_UA);
            JSONObject root = okJson(r, "读取分享目录");
            JSONObject data = root.optJSONObject("data");
            if (data == null) throw new PanException("读取分享目录失败：返回里没有 data");
            // UC 把列表放在 data.detail_info.list、标题/总数放在 data.token_info，
            // 总数在根级 metadata.detail_meta._total；整理成与夸克一致的形状供上层复用。
            JSONObject detail = data.optJSONObject("detail_info");
            JSONObject tokenInfo = data.optJSONObject("token_info");
            if (detail == null) detail = data;
            if (tokenInfo != null) {
                try {
                    JSONObject share = new JSONObject();
                    share.put("title", tokenInfo.optString("title", ""));
                    long num = tokenInfo.optLong("file_num", -1);
                    if (num >= 0) share.put("file_num", num);
                    detail.put("share", share);
                    detail.put("_stoken", tokenInfo.optString("stoken", ""));
                } catch (JSONException ignored) {
                }
            }
            JSONObject meta = root.optJSONObject("metadata");
            JSONObject detailMeta = meta == null ? null : meta.optJSONObject("detail_meta");
            if (detailMeta != null) {
                try {
                    detail.put("metadata", new JSONObject().put("_total", detailMeta.optLong("_total", -1)));
                } catch (JSONException ignored) {
                }
            }
            return detail;
        }
        Map<String, String> q = new LinkedHashMap<>();
        q.put("pwd_id", pwdId);
        q.put("stoken", stoken);
        q.put("pdir_fid", pdirFid);
        q.put("force", "0");
        q.put("_page", String.valueOf(page));
        q.put("_size", String.valueOf(PAGE_SIZE));
        q.put("_fetch_banner", "1");
        q.put("_fetch_share", "1");
        q.put("_fetch_total", "1");
        q.put("_sort", "file_type:asc,file_name:asc");
        String base = QUARK_API + "/share/sharepage/detail?" + QUARK_COMMON;
        String url = base + "&" + form(q);
        HttpResponse r = http("GET", url, null, cookie, pageUrl + "/", pageUrl, UA_DESKTOP);
        JSONObject root = okJson(r, "读取分享目录");
        JSONObject data = root.optJSONObject("data");
        if (data == null) throw new PanException("读取分享目录失败：返回里没有 data");
        return data;
    }

    private static long readTotal(JSONObject data, long fallback) {
        JSONObject meta = data.optJSONObject("metadata");
        if (meta != null) {
            long v = meta.optLong("_total", -1);
            if (v >= 0) return v;
        }
        JSONObject share = data.optJSONObject("share");
        if (share != null) {
            long v = share.optLong("file_num", -1);
            if (v >= 0) return v;
        }
        long v = data.optLong("total", -1);
        return v >= 0 ? v : fallback;
    }

    /** 从 {data:{download_url}}、{data:[{download_url}]} 或 {data:{list:[...]}} 里取第一条直链。 */
    static String firstDownloadUrl(JSONObject root) {
        if (root == null) return "";
        Object data = root.opt("data");
        if (data instanceof JSONObject) {
            JSONObject d = (JSONObject) data;
            String u = d.optString("download_url", "");
            if (!u.isEmpty()) return u;
            JSONArray list = d.optJSONArray("list");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject row = list.optJSONObject(i);
                    if (row == null) continue;
                    u = row.optString("download_url", "");
                    if (u.isEmpty()) u = row.optString("url", "");
                    if (!u.isEmpty()) return u;
                }
            }
        } else if (data instanceof JSONArray) {
            JSONArray arr = (JSONArray) data;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject row = arr.optJSONObject(i);
                if (row == null) continue;
                String u = row.optString("download_url", "");
                if (u.isEmpty()) u = row.optString("url", "");
                if (!u.isEmpty()) return u;
            }
        }
        return "";
    }

    private static JSONObject okJson(HttpResponse r, String what) throws PanException {
        String text = r.body == null ? "" : r.body.trim();
        if (text.isEmpty()) {
            throw new PanException(what + "失败：服务器没有返回内容（HTTP " + r.code + "）");
        }
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (JSONException e) {
            if (r.code == 401 || r.code == 403) {
                throw new PanException(what + "被拒绝（HTTP " + r.code + "）。夸克非图片文件的下载需要登录 Cookie。", true);
            }
            throw new PanException(what + "失败：服务器返回的不是 JSON（HTTP " + r.code + "）");
        }
        int status = root.optInt("status", r.code);
        int code = root.optInt("code", 0);
        String msg = root.optString("message", "");
        if (status != 200 || code != 0) {
            boolean login = status == 401 || code == 31001
                    || msg.toLowerCase().contains("login") || msg.contains("登录");
            if (login) {
                throw new PanException("需要登录：" + (msg.isEmpty() ? "该网盘要求登录后才能继续" : msg)
                        + "。夸克非图片文件请填写已登录 pan.quark.cn 的 Cookie 再试。", true);
            }
            throw new PanException(what + "失败：" + (msg.isEmpty() ? "未知错误" : msg)
                    + "（status=" + status + ", code=" + code + "）");
        }
        return root;
    }

    private static HttpResponse http(String method, String urlStr, String body, String cookie,
                                     String referer, String origin, String userAgent)
            throws PanException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("User-Agent", userAgent);
            if (referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
            if (origin != null && !origin.isEmpty()) conn.setRequestProperty("Origin", origin);
            if (cookie != null && !cookie.trim().isEmpty()) conn.setRequestProperty("Cookie", cookie.trim());
            if (body != null && "POST".equals(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = conn.getOutputStream();
                try {
                    out.write(bytes);
                    out.flush();
                } finally {
                    out.close();
                }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = in == null ? "" : readAll(in);
            List<String> setCookies = new ArrayList<>();
            Map<String, List<String>> headers = conn.getHeaderFields();
            if (headers != null) {
                for (Map.Entry<String, List<String>> en : headers.entrySet()) {
                    if (en.getKey() != null && en.getKey().equalsIgnoreCase("Set-Cookie") && en.getValue() != null) {
                        setCookies.addAll(en.getValue());
                    }
                }
            }
            return new HttpResponse(code, text, setCookies);
        } catch (IOException e) {
            String m = e.getMessage();
            throw new PanException("网络请求失败：" + (m == null || m.isEmpty() ? e.getClass().getSimpleName() : m)
                    + "。请检查网络连接后重试。");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    private static String form(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> en : params.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(enc(en.getKey())).append('=').append(enc(en.getValue()));
        }
        return sb.toString();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    /** 合并请求前 cookie 与响应 Set-Cookie（同名以后者为准），供 CDN 直链使用。 */
    static String mergeCookies(String existing, List<String> setCookies) {
        Map<String, String> pairs = new LinkedHashMap<>();
        if (existing != null) {
            for (String part : existing.split(";")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String k = part.substring(0, eq).trim();
                String v = part.substring(eq + 1).trim();
                if (!k.isEmpty()) pairs.put(k, v);
            }
        }
        if (setCookies != null) {
            for (String sc : setCookies) {
                if (sc == null) continue;
                // Set-Cookie: name=value; Path=/; HttpOnly; ...
                String first = sc.split(";", 2)[0].trim();
                int eq = first.indexOf('=');
                if (eq <= 0) continue;
                String k = first.substring(0, eq).trim();
                String v = first.substring(eq + 1).trim();
                if (!k.isEmpty()) pairs.put(k, v);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> en : pairs.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(en.getKey()).append('=').append(en.getValue());
        }
        return sb.toString();
    }
}
