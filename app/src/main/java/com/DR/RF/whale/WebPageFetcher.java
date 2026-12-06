package com.DR.RF.whale;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 给 AI 用的网页读取器：抓取 http/https 页面，提取标题和正文。
 * 只读取文本，不执行 JS、不登录、不带 Cookie。
 */
public final class WebPageFetcher {

    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int DEFAULT_MAX_CHARS = 6000;
    private static final int HARD_MAX_CHARS = 20000;

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    public static final class Page {
        public final String title;
        public final String url;
        public final String text;

        Page(String title, String url, String text) {
            this.title = title;
            this.url = url;
            this.text = text;
        }
    }

    private WebPageFetcher() {
    }

    public static Page fetch(String rawUrl, int maxChars) throws IOException {
        String url = rawUrl == null ? "" : rawUrl.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IOException("只支持 http/https 网址");
        }
        int limit = maxChars <= 0 ? DEFAULT_MAX_CHARS : Math.min(maxChars, HARD_MAX_CHARS);

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent",
                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
                                + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 WhaleShell")
                .header("Accept", "text/html,application/xhtml+xml,text/plain,*/*")
                .build();

        try (Response response = CLIENT.newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code());
            }
            if (body == null) {
                throw new IOException("响应为空");
            }
            byte[] data = readLimited(body.byteStream(), MAX_BYTES);
            String charset = charsetOf(body.contentType());
            String raw = new String(data, charset);
            String contentType = body.contentType() == null ? "" : body.contentType().toString();
            if (contentType.contains("html") || raw.trim().startsWith("<")) {
                Page page = extractHtml(raw, url);
                return new Page(page.title, url, truncate(page.text, limit));
            }
            return new Page("", url, truncate(raw.trim(), limit));
        }
    }

    /** 纯 HTML 文本提取（无网络，便于单元测试） */
    static Page extractHtml(String html, String url) {
        Document document = Jsoup.parse(html == null ? "" : html, url == null ? "" : url);
        document.select("script,style,noscript,svg,iframe,canvas").remove();
        String title = document.title() == null ? "" : document.title().trim();
        String text = document.body() != null ? document.body().text() : document.text();
        text = text == null ? "" : text.replaceAll("[\\t\\x0B\\f\\r]+", " ")
                .replaceAll(" {2,}", " ").trim();
        return new Page(title, url, text);
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "\n…（网页内容过长，已截断）";
    }

    private static String charsetOf(MediaType mediaType) {
        if (mediaType != null) {
            Charset charset = mediaType.charset(StandardCharsets.UTF_8);
            if (charset != null) {
                return charset.name();
            }
        }
        return "UTF-8";
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        try {
            while ((read = in.read(buffer)) != -1) {
                total += read;
                out.write(buffer, 0, read);
                if (total >= limit) {
                    break;
                }
            }
        } finally {
            in.close();
        }
        return out.toByteArray();
    }
}
