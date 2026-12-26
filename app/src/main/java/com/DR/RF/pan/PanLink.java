package com.DR.RF.pan;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从分享链接或整段分享文案里识别网盘类型、分享 id 与提取码。 */
public final class PanLink {
    public static final String QUARK = "quark";
    public static final String UC = "uc";

    private static final Pattern URL_RE = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST_RE = Pattern.compile("^https?://([^/:?#]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID_RE = Pattern.compile("(?i)/s/([0-9a-z_-]+)");
    private static final Pattern ID_ONLY_RE = Pattern.compile("^[0-9a-z_-]{8,40}$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PWD_QUERY_RE = Pattern.compile("(?i)[?&](?:pwd|passcode|password)=([^&#\\s]+)");
    private static final Pattern PWD_TEXT_RE = Pattern.compile(
            "(?i)(?:提取码|提取密码|密码|访问码|pwd|passcode)\\s*[:：=]?\\s*([a-z0-9]{4,8})");

    public final String provider;
    public final String pwdId;
    public final String passcode;
    public final String url;

    private PanLink(String provider, String pwdId, String passcode, String url) {
        this.provider = provider;
        this.pwdId = pwdId;
        this.passcode = passcode;
        this.url = url;
    }

    public boolean isQuark() {
        return QUARK.equals(provider);
    }

    public String providerLabel() {
        return isQuark() ? "夸克网盘" : "UC 网盘";
    }

    /** 是否像夸克 / UC 的分享链接（不抛异常，供 UI 快速启用按钮）。 */
    public static boolean looksSupported(String text) {
        if (text == null) return false;
        String low = text.toLowerCase(Locale.ROOT);
        return low.contains("quark.cn") || low.contains("uc.cn");
    }

    public static PanLink parse(String text) throws PanException {
        if (text == null || text.trim().isEmpty()) {
            throw new PanException("请粘贴夸克或 UC 的分享链接（可以连同整段分享文案一起粘贴）");
        }
        String raw = text.trim();
        String url = null;
        Matcher um = URL_RE.matcher(raw);
        if (um.find()) {
            url = trimTrailing(um.group());
        }
        if (url == null) {
            if (ID_ONLY_RE.matcher(raw).matches()) {
                throw new PanException("只识别到分享 id，请粘贴完整链接（https://pan.quark.cn/s/... 或 https://drive.uc.cn/s/...）");
            }
            throw new PanException("没有找到 http/https 链接。请粘贴夸克或 UC 的分享链接");
        }
        String host;
        Matcher hm = HOST_RE.matcher(url);
        if (!hm.find()) throw new PanException("链接格式不正确：" + url);
        host = hm.group(1).toLowerCase(Locale.ROOT);
        String provider;
        if (host.equals("pan.quark.cn") || host.endsWith(".quark.cn")) {
            provider = QUARK;
        } else if (host.equals("drive.uc.cn") || host.equals("fast.uc.cn") || host.equals("pan.uc.cn")
                || host.endsWith(".uc.cn")) {
            provider = UC;
        } else {
            throw new PanException("只支持夸克网盘（pan.quark.cn）和 UC 网盘（drive.uc.cn / fast.uc.cn）的分享链接，当前域名：" + host);
        }
        Matcher im = ID_RE.matcher(url);
        if (!im.find()) {
            throw new PanException("链接里没有找到分享 id（应为 .../s/xxxx）。请使用分享按钮生成的完整链接");
        }
        String id = im.group(1);
        String passcode = "";
        Matcher qm = PWD_QUERY_RE.matcher(url);
        if (qm.find()) {
            passcode = decode(qm.group(1));
        }
        if (passcode.isEmpty()) {
            // 文本里的「提取码：abcd」：跳过链接本身，避免把 URL 里的无关内容当提取码
            String textNoUrl = raw.replace(url, " ");
            Matcher tm = PWD_TEXT_RE.matcher(textNoUrl);
            if (tm.find()) passcode = tm.group(1);
        }
        return new PanLink(provider, id, passcode, url);
    }

    public static PanLink withPasscode(PanLink link, String override) throws PanException {
        if (override != null && !override.trim().isEmpty()) {
            return new PanLink(link.provider, link.pwdId, override.trim(), link.url);
        }
        return link;
    }

    private static String trimTrailing(String url) {
        int end = url.length();
        while (end > 0) {
            char c = url.charAt(end - 1);
            if (c == ')' || c == ']' || c == '>' || c == '}' || c == '，' || c == '。'
                    || c == '；' || c == '、' || c == '"' || c == '\'') {
                end--;
            } else {
                break;
            }
        }
        return url.substring(0, end);
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }
}
