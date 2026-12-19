package com.DR.RF.download;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文件下载用到的纯逻辑（不依赖 Android）：链接提取、文件名识别/清洗、重名处理、
 * Content-Range 解析、大小/速度/剩余时间格式化、HTTP 错误友好文案。
 * 这些逻辑全部在 JVM 单元测试里覆盖。
 */
public final class DownloadUtils {

    public static final int DEFAULT_THREADS = 4;
    public static final int MAX_THREADS = 8;

    /** 文件名最多保留的 UTF-8 字节数（留出余量，避免超过文件系统 255 字节上限） */
    private static final int MAX_FILENAME_BYTES = 180;

    private static final Pattern URL_PATTERN = Pattern.compile("(?i)https?://[^\\s<>\"'\u3000\u3001\u3002\uff0c\uff1b\uff01\uff1f\uff09\u3011\uff3d]+");
    private static final Pattern CD_STAR = Pattern.compile("(?i)(?:^|;)\\s*filename\\*\\s*=\\s*([^;]+)");
    private static final Pattern CD_PLAIN = Pattern.compile("(?i)(?:^|;)\\s*filename\\s*=\\s*(?:\"((?:\\\\.|[^\"\\\\])*)\"|([^;]+))");

    private DownloadUtils() {
    }

    // ==================== 链接 ====================

    /** 是否是可下载的 http/https 地址 */
    public static boolean isHttpUrl(String value) {
        if (value == null) {
            return false;
        }
        String v = value.trim();
        return v.regionMatches(true, 0, "http://", 0, 7) || v.regionMatches(true, 0, "https://", 0, 8);
    }

    /**
     * 从用户输入 / 剪贴板文本里提取下载链接：
     * 纯链接直接使用；「文件名 https://… 提取码: abcd」这类分享文本取第一个 http(s) 地址。
     * 末尾误带的句号、逗号、中文标点等会被去掉。找不到返回 null。
     */
    public static String extractUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        while (s.length() >= 2) {
            char a = s.charAt(0);
            char b = s.charAt(s.length() - 1);
            boolean quoted = (a == '"' && b == '"') || (a == '\'' && b == '\'')
                    || (a == '\u201C' && b == '\u201D');
            if (!quoted) {
                break;
            }
            s = s.substring(1, s.length() - 1).trim();
        }
        if (isHttpUrl(s) && s.indexOf(' ') < 0 && s.indexOf('\n') < 0 && s.indexOf('\r') < 0 && s.indexOf('\t') < 0) {
            return trimUrlTail(s);
        }
        Matcher m = URL_PATTERN.matcher(s);
        if (m.find()) {
            return trimUrlTail(m.group());
        }
        return null;
    }

    private static String trimUrlTail(String url) {
        String v = url;
        String tailPunctuation = ".,;:!?\u3002\uff0c\uff1b\uff1a\uff01\uff1f\u3001";
        boolean changed = true;
        while (changed && v.length() > 0) {
            changed = false;
            char last = v.charAt(v.length() - 1);
            if (tailPunctuation.indexOf(last) >= 0) {
                v = v.substring(0, v.length() - 1);
                changed = true;
            } else if (last == ')' || last == ']' || last == '}') {
                char open = last == ')' ? '(' : (last == ']' ? '[' : '{');
                int closeCount = 0;
                int openCount = 0;
                for (int i = 0; i < v.length(); i++) {
                    if (v.charAt(i) == last) closeCount++;
                    if (v.charAt(i) == open) openCount++;
                }
                if (closeCount > openCount) {
                    v = v.substring(0, v.length() - 1);
                    changed = true;
                }
            }
        }
        return v.trim();
    }

    /** 把界面上的线程选择约束到 1–8；非法值用默认 4。 */
    public static int normalizeThreads(int requested) {
        if (requested <= 0) {
            return DEFAULT_THREADS;
        }
        return Math.min(requested, MAX_THREADS);
    }

    // ==================== Content-Range / Content-Length ====================

    /** "bytes 0-0/17200014" -> 17200014；"bytes 0-0/*" / null / 非法 -> -1 */
    public static long parseContentRangeTotal(String contentRange) {
        if (contentRange == null) {
            return -1;
        }
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= contentRange.length()) {
            return -1;
        }
        String value = contentRange.substring(slash + 1).trim();
        if ("*".equals(value)) {
            return -1;
        }
        try {
            long total = Long.parseLong(value);
            return total >= 0 ? total : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "bytes 1024-2047/4096" -> 1024；"bytes *\/4096" / null / 非法 -> -1 */
    public static long parseContentRangeStart(String contentRange) {
        if (contentRange == null) {
            return -1;
        }
        int space = contentRange.indexOf(' ');
        int dash = contentRange.indexOf('-', space + 1);
        if (space < 0 || dash <= space) {
            return -1;
        }
        try {
            return Long.parseLong(contentRange.substring(space + 1, dash).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static long parseContentLength(String header) {
        if (header == null) {
            return -1;
        }
        try {
            long v = Long.parseLong(header.trim());
            return v >= 0 ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ==================== 文件名 ====================

    /**
     * 解析 Content-Disposition 里的文件名。优先 RFC 5987 的 filename*（UTF-8 中文文件名），
     * 其次 filename="..." / filename=token。解析不出返回 null。
     */
    public static String parseContentDispositionFilename(String header) {
        if (header == null || header.trim().isEmpty()) {
            return null;
        }
        Matcher star = CD_STAR.matcher(header);
        if (star.find()) {
            String value = stripQuotes(star.group(1).trim());
            int q1 = value.indexOf('\'');
            int q2 = q1 >= 0 ? value.indexOf('\'', q1 + 1) : -1;
            String charsetName = q1 > 0 ? value.substring(0, q1).trim() : "UTF-8";
            String encoded = q2 >= 0 ? value.substring(q2 + 1) : value;
            String decoded = percentDecodeRfc5987(encoded, charsetName);
            if (decoded != null && !decoded.trim().isEmpty()) {
                return decoded.trim();
            }
        }
        Matcher plain = CD_PLAIN.matcher(header);
        if (plain.find()) {
            String name = plain.group(1) != null ? unescapeQuoted(plain.group(1)) : plain.group(2).trim();
            name = stripQuotes(name.trim());
            if (name.isEmpty()) {
                return null;
            }
            // 不少网站会对普通 filename 做 URL 编码（如 %E4%B8%AD%E6%96%87.zip）
            if (name.indexOf('%') >= 0) {
                try {
                    String decoded = URLDecoder.decode(name, "UTF-8");
                    if (decoded != null && !decoded.trim().isEmpty() && decoded.indexOf('\uFFFD') < 0) {
                        return decoded.trim();
                    }
                } catch (Exception ignored) {
                    // 不是合法的百分号编码，按原样返回
                }
            }
            return name.trim();
        }
        return null;
    }

    /** 从 URL 路径最后一段取文件名（解码 %XX，去掉查询串/锚点）；取不到返回 null。 */
    public static String filenameFromUrl(String url) {
        if (url == null) {
            return null;
        }
        String u = url.trim();
        int hash = u.indexOf('#');
        if (hash >= 0) {
            u = u.substring(0, hash);
        }
        int query = u.indexOf('?');
        if (query >= 0) {
            u = u.substring(0, query);
        }
        int scheme = u.indexOf("://");
        int pathStart = scheme >= 0 ? u.indexOf('/', scheme + 3) : -1;
        if (pathStart < 0) {
            return null;
        }
        String path = u.substring(pathStart);
        if (path.endsWith("/")) {
            return null;
        }
        int slash = path.lastIndexOf('/');
        String segment = path.substring(slash + 1);
        if (segment.isEmpty()) {
            return null;
        }
        String decoded = percentDecodeRfc5987(segment, "UTF-8");
        if (decoded == null) {
            decoded = segment;
        }
        decoded = decoded.trim();
        return decoded.isEmpty() ? null : decoded;
    }

    /**
     * 清洗一个文件名：只保留最后一段（防止 ../ 越界）、去掉控制字符、把 : * ? " < > | 换成 _、
     * 去掉结尾的点和空格、限制 UTF-8 长度（保留扩展名）。不可用时返回 null。
     */
    public static String sanitizeFileName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.trim().replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.trim();
        if (name.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); ) {
            int cp = name.codePointAt(i);
            i += Character.charCount(cp);
            if (cp < 0x20 || cp == 0x7F) {
                continue;
            }
            if (":*?\"<>|".indexOf(cp) >= 0) {
                sb.append('_');
            } else {
                sb.appendCodePoint(cp);
            }
        }
        name = sb.toString().trim();
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return null;
        }
        byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FILENAME_BYTES) {
            String ext = "";
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 20) {
                ext = name.substring(dot);
            }
            String base = ext.isEmpty() ? name : name.substring(0, dot);
            int budget = Math.max(1, MAX_FILENAME_BYTES - ext.getBytes(StandardCharsets.UTF_8).length);
            StringBuilder cut = new StringBuilder();
            int used = 0;
            for (int i = 0; i < base.length(); ) {
                int cp = base.codePointAt(i);
                i += Character.charCount(cp);
                int len = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
                if (used + len > budget) {
                    break;
                }
                cut.appendCodePoint(cp);
                used += len;
            }
            String cutBase = cut.toString().trim();
            while (cutBase.endsWith(".")) {
                cutBase = cutBase.substring(0, cutBase.length() - 1);
            }
            if (cutBase.isEmpty()) {
                cutBase = "download";
            }
            name = cutBase + ext;
        }
        return name;
    }

    /** 界面「文件名（可选）」的校验：返回 null 表示可用，否则返回给用户看的错误。 */
    public static String validateUserFileName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String name = raw.trim();
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            return "文件名不能包含 / 或 \\，文件夹请填在「保存到」里";
        }
        if (".".equals(name) || "..".equals(name)) {
            return "文件名不能是 . 或 ..";
        }
        String clean = sanitizeFileName(name);
        if (clean == null) {
            return "文件名无效，请换一个名字";
        }
        if (!clean.equals(name)) {
            return "文件名包含不允许的字符（: * ? \" < > | 或结尾的点/空格），请修改";
        }
        if (name.getBytes(StandardCharsets.UTF_8).length > MAX_FILENAME_BYTES) {
            return "文件名太长，请控制在 " + MAX_FILENAME_BYTES + " 字节以内";
        }
        return null;
    }

    /**
     * 决定最终保存的文件名：
     * 1. 用户手填的文件名（原样使用，不再追加扩展名）；
     * 2. Content-Disposition（优先 filename*）；
     * 3. 最终 URL 的最后一段；
     * 4. 兜底 download + 按 MIME 推断的扩展名。
     * 没有扩展名时按 Content-Type（其次 URL）补全。
     */
    public static String resolveFileName(String userFileName, String contentDisposition,
                                        String finalUrl, String contentType) {
        if (userFileName != null && !userFileName.trim().isEmpty()) {
            return sanitizeFileName(userFileName.trim());
        }
        String cd = sanitizeFileName(parseContentDispositionFilename(contentDisposition));
        String fromUrl = sanitizeFileName(filenameFromUrl(finalUrl));
        String chosen = cd != null ? cd : fromUrl;
        if (chosen == null) {
            chosen = "download";
        }
        if (!hasExtension(chosen)) {
            String ext = extensionForMime(contentType);
            // application/octet-stream 太笼统：URL 里能看到具体扩展名时优先用 URL 的
            if ((ext == null || "bin".equals(ext)) && fromUrl != null) {
                String urlExt = extensionOf(fromUrl);
                if (urlExt != null) {
                    ext = urlExt;
                }
            }
            if (ext != null) {
                chosen = chosen + "." + ext;
            } else if ("download".equals(chosen)) {
                chosen = "download.bin";
            }
        }
        return sanitizeFileName(chosen);
    }

    private static boolean hasExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.matches("[a-z0-9]{1,10}")) {
                return ext;
            }
        }
        return null;
    }

    /** Content-Type -> 文件扩展名（不含点）；未知返回 null。 */
    public static String extensionForMime(String contentType) {
        if (contentType == null) {
            return null;
        }
        String mime = contentType;
        int semi = mime.indexOf(';');
        if (semi >= 0) {
            mime = mime.substring(0, semi);
        }
        mime = mime.trim().toLowerCase(Locale.ROOT);
        switch (mime) {
            case "application/pdf": return "pdf";
            case "application/zip":
            case "application/x-zip-compressed": return "zip";
            case "application/x-rar-compressed":
            case "application/vnd.rar": return "rar";
            case "application/x-7z-compressed": return "7z";
            case "application/x-tar": return "tar";
            case "application/gzip":
            case "application/x-gzip": return "gz";
            case "application/vnd.android.package-archive": return "apk";
            case "application/octet-stream": return "bin";
            case "application/json": return "json";
            case "application/xml":
            case "text/xml": return "xml";
            case "application/msword": return "doc";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document": return "docx";
            case "application/vnd.ms-excel": return "xls";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": return "xlsx";
            case "application/vnd.ms-powerpoint": return "ppt";
            case "application/vnd.openxmlformats-officedocument.presentationml.presentation": return "pptx";
            case "application/epub+zip": return "epub";
            case "text/plain": return "txt";
            case "text/csv": return "csv";
            case "image/jpeg": return "jpg";
            case "image/png": return "png";
            case "image/gif": return "gif";
            case "image/webp": return "webp";
            case "image/svg+xml": return "svg";
            case "image/bmp": return "bmp";
            case "audio/mpeg": return "mp3";
            case "audio/mp4":
            case "audio/x-m4a": return "m4a";
            case "audio/wav":
            case "audio/x-wav": return "wav";
            case "audio/flac": return "flac";
            case "audio/ogg": return "ogg";
            case "video/mp4": return "mp4";
            case "video/webm": return "webm";
            case "video/x-matroska": return "mkv";
            case "video/quicktime": return "mov";
            default: return null;
        }
    }

    /** true 表示这是网页（HTML）而不是文件直链；下载页据此给出友好提示。 */
    public static boolean isHtmlContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String mime = contentType;
        int semi = mime.indexOf(';');
        if (semi >= 0) {
            mime = mime.substring(0, semi);
        }
        mime = mime.trim().toLowerCase(Locale.ROOT);
        return "text/html".equals(mime) || "application/xhtml+xml".equals(mime);
    }

    /** 在 dir 里为 fileName 找一个不冲突的最终文件：存在则 name (1).ext、name (2).ext…（不覆盖已有文件）。 */
    public static File uniqueFile(File dir, String fileName) {
        String safe = sanitizeFileName(fileName);
        if (safe == null) {
            safe = "download.bin";
        }
        File first = new File(dir, safe);
        if (!first.exists()) {
            return first;
        }
        String base = safe;
        String ext = "";
        int dot = safe.lastIndexOf('.');
        if (dot > 0 && dot < safe.length() - 1) {
            base = safe.substring(0, dot);
            ext = safe.substring(dot);
        }
        for (int i = 1; i < 10000; i++) {
            File candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) {
                return candidate;
            }
        }
        return new File(dir, base + " (" + System.currentTimeMillis() + ")" + ext);
    }

    // ==================== 大小 / 速度 / 时间 ====================

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "\u2014";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }

    public static String formatSpeed(long bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            return "\u2014";
        }
        return formatBytes(bytesPerSecond) + "/s";
    }

    /** 剩余时间："剩余 00:12" / "剩余 1:02:03"；速度或总大小未知、已完成时返回空串。 */
    public static String formatRemaining(long done, long total, long bytesPerSecond) {
        if (bytesPerSecond <= 0 || total <= 0 || done >= total) {
            return "";
        }
        long remainBytes = total - Math.max(0, done);
        long seconds = (remainBytes + bytesPerSecond - 1) / bytesPerSecond;
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (h > 0) {
            return String.format(Locale.ROOT, "剩余 %d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.ROOT, "剩余 %02d:%02d", m, s);
    }

    // ==================== HTTP 错误文案 ====================

    public static String friendlyHttpMessage(int code) {
        switch (code) {
            case 400:
                return "下载链接无效或服务器无法处理（HTTP 400）";
            case 401:
                return "这个文件需要登录才能下载（HTTP 401）。请用浏览器打开后复制可直接下载的链接。";
            case 403:
                return "服务器拒绝访问（HTTP 403）：链接可能已过期，或网站要求登录 / 来源校验。\n可在浏览器中打开页面获取最新下载直链；部分网站可在「高级选项」填写 Referer、Cookie 或 User-Agent 后重试。";
            case 404:
                return "文件不存在或链接已失效（HTTP 404）。请检查链接是否完整，或重新复制下载地址。";
            case 405:
                return "服务器不允许这种下载方式（HTTP 405），请稍后再试或改用浏览器下载。";
            case 408:
                return "服务器响应超时（HTTP 408），请稍后重试。";
            case 416:
                return "服务器无法提供该文件的分段数据（HTTP 416），请稍后重试。";
            case 429:
                return "服务器限流（HTTP 429），请稍等一会儿再试。";
            default:
                if (code >= 500 && code <= 599) {
                    return "服务器暂时出错（HTTP " + code + "），请稍后重试。";
                }
                return "下载失败：服务器返回 HTTP " + code;
        }
    }

    // ==================== 内部工具 ====================

    private static String stripQuotes(String v) {
        String s = v.trim();
        if (s.length() >= 2) {
            char a = s.charAt(0);
            char b = s.charAt(s.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) {
                return s.substring(1, s.length() - 1).trim();
            }
        }
        return s;
    }

    private static String unescapeQuoted(String v) {
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\' && i + 1 < v.length()) {
                sb.append(v.charAt(i + 1));
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** RFC 5987 百分号解码：'+' 按字面加号处理；失败返回 null。 */
    private static String percentDecodeRfc5987(String encoded, String charsetName) {
        if (encoded == null) {
            return null;
        }
        Charset charset;
        try {
            charset = Charset.forName(charsetName == null || charsetName.trim().isEmpty() ? "UTF-8" : charsetName.trim());
        } catch (Exception e) {
            charset = StandardCharsets.UTF_8;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < encoded.length(); ) {
                char c = encoded.charAt(i);
                if (c == '%' && i + 2 < encoded.length()) {
                    int hi = Character.digit(encoded.charAt(i + 1), 16);
                    int lo = Character.digit(encoded.charAt(i + 2), 16);
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi << 4) | lo);
                        i += 3;
                        continue;
                    }
                }
                // 未转义的字符按 charset 编码写入（支持直接写中文的 filename*）
                byte[] raw = String.valueOf(c).getBytes(charset);
                out.write(raw, 0, raw.length);
                i++;
            }
            return new String(out.toByteArray(), charset);
        } catch (Exception e) {
            return null;
        }
    }
}
