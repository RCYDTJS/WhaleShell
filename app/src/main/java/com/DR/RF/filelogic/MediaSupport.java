package com.DR.RF.filelogic;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 媒体工具（{@link MediaTools}）的纯 Java 辅助函数：格式/扩展名/MIME/文件头识别、目标尺寸与
 * 采样率计算、时长/码率/采样率/体积/帧率格式化、媒体摘要拼接、输出文件名避让。
 *
 * <p>本类<b>不引用任何 android.* 类型</b>，所有方法都能在普通 JVM 单测里直接验证；
 * MediaTools 中依赖 Android 位图 / 媒体框架的部分由设备端验证。</p>
 */
public final class MediaSupport {

    private MediaSupport() {
    }

    /** 规范化后的输出格式名（jpeg / png / webp），不是 "jpg"。 */
    public static final String FORMAT_JPEG = "jpeg";
    public static final String FORMAT_PNG = "png";
    public static final String FORMAT_WEBP = "webp";

    /** 媒体大类。 */
    public static final String KIND_IMAGE = "image";
    public static final String KIND_AUDIO = "audio";
    public static final String KIND_VIDEO = "video";
    public static final String KIND_UNKNOWN = "unknown";

    /** JPEG / WebP 的默认质量与最大质量（1–100）。 */
    public static final int DEFAULT_QUALITY = 85;
    public static final int MAX_QUALITY = 100;

    // 文件头嗅探只需要前 16 字节；ftyp 品牌在 8..11 字节。
    private static final int HEADER_BYTES = 16;

    // ------------------------------------------------------------------
    // 格式归一化 / 输出名
    // ------------------------------------------------------------------

    /**
     * 取文件扩展名：小写、不带点；无扩展名或隐藏文件（如 ".nomedia"）返回 ""。
     * 目录中的点不参与判断（"/a.b/c" → ""）。
     */
    public static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        int dot = name.lastIndexOf('.');
        if (dot <= slash + 1 || dot == name.length() - 1) {
            // dot == slash + 1：文件以 "." 开头（隐藏文件）不算扩展名
            return "";
        }
        return name.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    /** 取不含目录、不含扩展名的文件名主干；隐藏文件 ".hidden" 保留整个名字。 */
    private static String baseNameOf(String name) {
        if (name == null) {
            return "";
        }
        String file = fileNameOf(name);
        String ext = extensionOf(file);
        if (ext.isEmpty()) {
            return file;
        }
        int dot = file.lastIndexOf('.');
        return dot > 0 ? file.substring(0, dot) : file;
    }

    /** 取路径最后一段（同时兼容 / 和 \）。 */
    private static String fileNameOf(String name) {
        if (name == null) {
            return "";
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return (slash >= 0 ? name.substring(slash + 1) : name).trim();
    }

    /**
     * 输出格式归一化（纯函数）。
     *
     * <p>显式 format 支持 jpg / jpeg / jpe / png / webp（忽略大小写、首尾空白和前导点），
     * 返回 "jpeg" / "png" / "webp"；显式给了不支持的格式时返回 null（不会偷偷改用目标扩展名）。
     * format 为 null / 空串 / 纯空白时，才按 targetName 的扩展名推断；推断不了也返回 null。</p>
     */
    public static String normalizeFormat(String format, String targetName) {
        String token = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        while (token.startsWith(".")) {
            token = token.substring(1);
        }
        if (!token.isEmpty()) {
            return formatFromToken(token);
        }
        return formatFromToken(extensionOf(targetName));
    }

    /** 只按文件名扩展名推断输出格式；推断不了返回 null。 */
    public static String inferFormatFromName(String name) {
        return formatFromToken(extensionOf(name));
    }

    private static String formatFromToken(String token) {
        if ("jpeg".equals(token) || "jpg".equals(token) || "jpe".equals(token)) {
            return FORMAT_JPEG;
        }
        if ("png".equals(token)) {
            return FORMAT_PNG;
        }
        if ("webp".equals(token)) {
            return FORMAT_WEBP;
        }
        return null;
    }

    /** 规范化格式对应的扩展名（jpeg → "jpg"）；未知 / 空返回 null。 */
    public static String extensionForFormat(String format) {
        String token = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        while (token.startsWith(".")) {
            token = token.substring(1);
        }
        String normalized = formatFromToken(token);
        if (FORMAT_JPEG.equals(normalized)) {
            return "jpg";
        }
        if (FORMAT_PNG.equals(normalized)) {
            return "png";
        }
        if (FORMAT_WEBP.equals(normalized)) {
            return "webp";
        }
        return null;
    }

    /**
     * 质量参数归一化（纯函数）：
     * <ul>
     *   <li>PNG：无损，忽略 quality，恒返回 100；</li>
     *   <li>JPEG / WebP：quality &lt;= 0 用默认 85，&gt; 100 截到 100，其余原样（1–100）。</li>
     * </ul>
     */
    public static int effectiveQuality(String normalizedFormat, int quality) {
        if (FORMAT_PNG.equals(normalizedFormat)) {
            return MAX_QUALITY;
        }
        if (quality <= 0) {
            return DEFAULT_QUALITY;
        }
        return Math.min(quality, MAX_QUALITY);
    }

    /**
     * 在同目录下为压缩 / 转换结果建议一个不冲突的文件名（纯函数，只读文件系统判断是否存在）。
     *
     * <p>规则：&lt;主干&gt;_compressed.&lt;扩展名&gt;；若已存在则依次尝试
     * &lt;主干&gt;_compressed-1.&lt;扩展名&gt;、-2 ……（最多到 -9999）。
     * format 为空时按 sourceName 的扩展名推断格式；format 或源扩展名都不支持时返回 null。
     * directory 为 null 时只生成第一个候选名、不检查存在性，便于调用方自行决定目录。</p>
     *
     * @param directory  输出目录（通常为 source 的父目录），可为 null
     * @param sourceName 源文件名或路径（只取最后一段）
     * @param format     期望输出格式，可空（按源文件名扩展名推断）
     * @return 候选文件名（不含目录）；无法确定格式时返回 null
     */
    public static String suggestOutputName(File directory, String sourceName, String format) {
        String sourceFile = fileNameOf(sourceName);
        // format 为空时按源文件扩展名推断（例如源是 .png 且未指定格式 → 仍输出 PNG）
        String normalized = normalizeFormat(format, sourceFile);
        if (normalized == null) {
            return null;
        }
        String ext = extensionForFormat(normalized);
        if (ext == null) {
            return null;
        }
        String base = baseNameOf(sourceName);
        while (base.endsWith(".")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.isEmpty()) {
            base = "image";
        }
        String first = base + "_compressed." + ext;
        if (!outputNameExists(directory, first) && !first.equalsIgnoreCase(sourceFile)) {
            return first;
        }
        for (int i = 1; i <= 9999; i++) {
            String candidate = base + "_compressed-" + i + "." + ext;
            if (!outputNameExists(directory, candidate) && !candidate.equalsIgnoreCase(sourceFile)) {
                return candidate;
            }
        }
        // 极端情况：同目录下 1 万个候选名都被占用，带上时间戳，保证不再冲突。
        return base + "_compressed-" + System.currentTimeMillis() + "." + ext;
    }

    private static boolean outputNameExists(File directory, String fileName) {
        if (directory == null || fileName == null) {
            return false;
        }
        try {
            return new File(directory, fileName).exists();
        } catch (SecurityException e) {
            return true; // 无法确认时按“已存在”处理，宁可多试一个名字
        }
    }

    // ------------------------------------------------------------------
    // 体积 / 时长 / 码率 / 采样率 / 声道 / 帧率格式化
    // ------------------------------------------------------------------

    /** 1024 进制，风格与 FileInspector.humanSize 一致：512 B / 1.5 KB / 2.0 MB / 1.00 GB。 */
    public static String humanSize(long bytes) {
        if (bytes < 0) {
            return "0 B";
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
        double gb = mb / 1024.0;
        if (gb < 1024) {
            return String.format(Locale.ROOT, "%.2f GB", gb);
        }
        return String.format(Locale.ROOT, "%.2f TB", gb / 1024.0);
    }

    /**
     * 生成「处理前 → 处理后（变化百分比）」文本，例如
     * "2.3 MB → 210.0 KB（减少 91%）"、"1.0 KB → 1.0 KB（大小不变）"。
     * 百分比以处理前为基准四舍五入；不足 1% 时写「不到 1%」；before &lt;= 0 时不计算百分比。
     */
    public static String formatSizeChange(long beforeBytes, long afterBytes) {
        long before = Math.max(0L, beforeBytes);
        long after = Math.max(0L, afterBytes);
        StringBuilder sb = new StringBuilder();
        sb.append(humanSize(before)).append(" → ").append(humanSize(after));
        if (before <= 0) {
            return sb.toString();
        }
        if (after == before) {
            sb.append("（大小不变）");
            return sb.toString();
        }
        if (after < before) {
            long pct = Math.round((before - (double) after) * 100.0 / before);
            sb.append(pct <= 0 ? "（减少不到 1%）" : "（减少 " + pct + "%）");
        } else {
            long pct = Math.round((after - (double) before) * 100.0 / before);
            sb.append(pct <= 0 ? "（增加不到 1%）" : "（增加 " + pct + "%）");
        }
        return sb.toString();
    }

    /**
     * 时长格式化：不足 1 小时为 "mm:ss"（如 "03:45"），1 小时及以上为 "HH:mm:ss"（如 "01:02:03"）。
     * 负数（未知）返回 "--:--"；毫秒向下取整到秒。
     */
    public static String formatDuration(long durationMs) {
        if (durationMs < 0) {
            return "--:--";
        }
        long totalSeconds = durationMs / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    /**
     * 码率格式化（十进制单位，1 kbps = 1000 bps，1 Mbps = 1000000 bps）：
     * 128000 → "128 kbps"；8000000 → "8.0 Mbps"；未知（&lt;= 0）返回 ""。
     */
    public static String formatBitrate(long bps) {
        if (bps <= 0) {
            return "";
        }
        if (bps >= 1000000L) {
            return String.format(Locale.ROOT, "%.1f Mbps", bps / 1000000.0);
        }
        if (bps >= 1000L) {
            return Math.round(bps / 1000.0) + " kbps";
        }
        return bps + " bps";
    }

    /** 采样率格式化：44100 → "44.1 kHz"；48000 → "48 kHz"；22050 → "22.05 kHz"；&lt;= 0 返回 ""。 */
    public static String formatSampleRate(int hz) {
        if (hz <= 0) {
            return "";
        }
        if (hz < 1000) {
            return hz + " Hz";
        }
        if (hz % 1000 == 0) {
            return (hz / 1000) + " kHz";
        }
        String s = String.format(Locale.ROOT, "%.2f", hz / 1000.0);
        while (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s + " kHz";
    }

    /** 声道数格式化：1 → "单声道"；2 → "立体声"；>2 → "6 声道"；&lt;= 0 返回 ""。 */
    public static String formatChannels(int channels) {
        if (channels <= 0) {
            return "";
        }
        if (channels == 1) {
            return "单声道";
        }
        if (channels == 2) {
            return "立体声";
        }
        return channels + " 声道";
    }

    /** 帧率格式化：30 → "30 fps"；29.97 → "29.97 fps"；23.976 → "23.98 fps"；无效值返回 ""。 */
    public static String formatFrameRate(float fps) {
        if (Float.isNaN(fps) || Float.isInfinite(fps) || fps <= 0f) {
            return "";
        }
        double nearest = Math.rint(fps);
        if (Math.abs(fps - nearest) < 0.005) {
            return ((long) nearest) + " fps";
        }
        String s = String.format(Locale.ROOT, "%.2f", (double) fps);
        while (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s + " fps";
    }

    // ------------------------------------------------------------------
    // 格式标签 / 编解码器标签 / 摘要
    // ------------------------------------------------------------------

    /** 去掉 MIME 参数并转小写；null → ""。 */
    private static String normalizeMime(String mime) {
        if (mime == null) {
            return "";
        }
        String m = mime.trim().toLowerCase(Locale.ROOT);
        int semi = m.indexOf(';');
        if (semi >= 0) {
            m = m.substring(0, semi).trim();
        }
        return m;
    }

    /**
     * 展示用格式名：优先按 MIME 精确映射（JPEG / PNG / MP3 / MP4 / MKV …），
     * 未知 MIME 再按扩展名映射，最后才把 MIME 子类型转大写；都没有返回 ""。
     */
    public static String formatLabel(String mime, String name) {
        String m = normalizeMime(mime);
        String byMime = labelForMime(m);
        if (byMime != null) {
            return byMime;
        }
        String ext = extensionOf(name);
        String byExt = labelForExtension(ext);
        if (byExt != null) {
            return byExt;
        }
        if (!m.isEmpty()) {
            int slash = m.indexOf('/');
            String sub = slash >= 0 ? m.substring(slash + 1) : m;
            if (sub.startsWith("x-")) {
                sub = sub.substring(2);
            }
            sub = sub.trim();
            // 常见的通用 MIME 不拿来当格式名
            if (!sub.isEmpty() && !"octet-stream".equals(sub) && !"plain".equals(sub)) {
                return sub.toUpperCase(Locale.ROOT);
            }
        }
        return ext.isEmpty() ? "" : ext.toUpperCase(Locale.ROOT);
    }

    private static String labelForMime(String m) {
        if (m.isEmpty()) {
            return null;
        }
        switch (m) {
            // 图片
            case "image/jpeg":
            case "image/jpg":
            case "image/pjpeg":
                return "JPEG";
            case "image/png":
                return "PNG";
            case "image/webp":
                return "WEBP";
            case "image/gif":
                return "GIF";
            case "image/bmp":
            case "image/x-ms-bmp":
            case "image/x-bmp":
                return "BMP";
            case "image/heic":
            case "image/heic-sequence":
                return "HEIC";
            case "image/heif":
            case "image/heif-sequence":
                return "HEIF";
            case "image/avif":
                return "AVIF";
            // 音频
            case "audio/mpeg":
            case "audio/mp3":
            case "audio/x-mpeg":
                return "MP3";
            case "audio/flac":
            case "audio/x-flac":
                return "FLAC";
            case "audio/wav":
            case "audio/x-wav":
            case "audio/wave":
            case "audio/vnd.wave":
                return "WAV";
            case "audio/mp4":
            case "audio/x-m4a":
            case "audio/m4a":
                return "M4A";
            case "audio/aac":
            case "audio/aacp":
            case "audio/x-aac":
                return "AAC";
            case "audio/ogg":
            case "application/ogg":
            case "audio/vorbis":
                return "OGG";
            case "audio/opus":
                return "OPUS";
            case "audio/amr":
            case "audio/amr-wb":
                return "AMR";
            case "audio/midi":
            case "audio/x-midi":
            case "audio/sp-midi":
                return "MIDI";
            case "audio/x-ms-wma":
            case "audio/wma":
                return "WMA";
            // 视频
            case "video/mp4":
                return "MP4";
            case "video/x-matroska":
            case "video/mkv":
                return "MKV";
            case "video/quicktime":
                return "MOV";
            case "video/x-msvideo":
            case "video/avi":
            case "video/msvideo":
                return "AVI";
            case "video/3gpp":
                return "3GP";
            case "video/3gpp2":
                return "3G2";
            case "video/webm":
                return "WEBM";
            case "video/mp2t":
            case "video/mpegts":
                return "TS";
            case "video/x-flv":
            case "video/flv":
                return "FLV";
            case "video/x-m4v":
            case "video/m4v":
                return "M4V";
            case "video/mpeg":
                return "MPEG";
            case "video/x-ms-wmv":
                return "WMV";
            // 编解码器 MIME（通常只用于轨道 / 兜底）
            case "video/avc":
            case "video/h264":
                return "H.264";
            case "video/hevc":
            case "video/h265":
                return "H.265";
            case "video/x-vnd.on2.vp8":
                return "VP8";
            case "video/x-vnd.on2.vp9":
                return "VP9";
            case "video/av01":
                return "AV1";
            case "video/mp4v-es":
                return "MPEG-4";
            case "audio/mp4a-latm":
                return "AAC";
            default:
                return null;
        }
    }

    private static String labelForExtension(String ext) {
        if (ext == null || ext.isEmpty()) {
            return null;
        }
        switch (ext) {
            case "jpg":
            case "jpeg":
                return "JPEG";
            case "png":
                return "PNG";
            case "webp":
                return "WEBP";
            case "gif":
                return "GIF";
            case "bmp":
                return "BMP";
            case "heic":
                return "HEIC";
            case "heif":
                return "HEIF";
            case "avif":
                return "AVIF";
            case "mp3":
                return "MP3";
            case "flac":
                return "FLAC";
            case "wav":
                return "WAV";
            case "m4a":
                return "M4A";
            case "aac":
                return "AAC";
            case "ogg":
                return "OGG";
            case "opus":
                return "OPUS";
            case "amr":
                return "AMR";
            case "mid":
            case "midi":
                return "MIDI";
            case "wma":
                return "WMA";
            case "mp4":
                return "MP4";
            case "mkv":
                return "MKV";
            case "mov":
                return "MOV";
            case "avi":
                return "AVI";
            case "3gp":
                return "3GP";
            case "webm":
                return "WEBM";
            case "ts":
                return "TS";
            case "flv":
                return "FLV";
            case "m4v":
                return "M4V";
            default:
                return null;
        }
    }

    /** 轨道编解码器短名（H.264 / H.265 / AAC / Opus / MP3 …）；不认识返回 ""。 */
    public static String codecLabel(String mime) {
        String m = normalizeMime(mime);
        switch (m) {
            case "video/avc":
            case "video/h264":
                return "H.264";
            case "video/hevc":
            case "video/h265":
                return "H.265";
            case "video/x-vnd.on2.vp8":
                return "VP8";
            case "video/x-vnd.on2.vp9":
                return "VP9";
            case "video/av01":
                return "AV1";
            case "video/mp4v-es":
                return "MPEG-4";
            case "video/mpeg2":
                return "MPEG-2";
            case "audio/mp4a-latm":
                return "AAC";
            case "audio/mpeg":
            case "audio/mp3":
                return "MP3";
            case "audio/opus":
                return "Opus";
            case "audio/vorbis":
            case "audio/x-vorbis":
                return "Vorbis";
            case "audio/flac":
            case "audio/x-flac":
                return "FLAC";
            case "audio/raw":
                return "PCM";
            case "audio/3gpp":
                return "AMR-NB";
            case "audio/amr-wb":
                return "AMR-WB";
            case "audio/ac3":
                return "AC-3";
            case "audio/eac3":
                return "E-AC-3";
            default:
                return "";
        }
    }

    /**
     * 轨道展示文本：认识编解码器时为 "H.264（video/avc）"，否则退回原始 MIME；
     * MIME 为空返回 ""。
     */
    public static String codecDisplay(String mime) {
        String m = normalizeMime(mime);
        if (m.isEmpty()) {
            return "";
        }
        String codec = codecLabel(m);
        if (codec.isEmpty() || codec.equalsIgnoreCase(m)) {
            return m;
        }
        return codec + "（" + m + "）";
    }

    /**
     * 拼装可直接展示给用户 / AI 的媒体摘要（纯函数，JVM 可测）。
     *
     * <p>图片单行，如 "图片 · JPEG · 1920×1080 · 2.3 MB"；
     * 音频单行含时长、码率、采样率、声道，如
     * "音频 · MP3 · 03:45 · 320 kbps · 44.1 kHz · 立体声 · 2.3 MB"；
     * 视频单行含时长、分辨率、帧率、码率，如
     * "视频 · MP4 · 01:23 · 1920×1080 · 30 fps · 8.0 Mbps · 2.3 MB"。
     * 有轨道信息时追加一行「轨道：…」；有标题 / 歌手 / 专辑时各追加一行。未知字段自动省略，
     * 不会留下多余的分隔符。</p>
     */
    public static String buildMediaSummary(String kind, String formatLabel, long durationMs,
                                           int width, int height, float frameRate, long bitrate,
                                           int sampleRate, int channels, long sizeBytes,
                                           String trackDetails, String title, String artist, String album) {
        boolean isImage = KIND_IMAGE.equals(kind);
        boolean isAudio = KIND_AUDIO.equals(kind);
        boolean isVideo = KIND_VIDEO.equals(kind);

        List<String> parts = new ArrayList<String>();
        if (isImage) {
            parts.add("图片");
        } else if (isVideo) {
            parts.add("视频");
        } else if (isAudio) {
            parts.add("音频");
        } else {
            parts.add("媒体");
        }
        if (formatLabel != null && !formatLabel.trim().isEmpty()) {
            parts.add(formatLabel.trim());
        }
        if (isImage) {
            if (width > 0 && height > 0) {
                parts.add(width + "×" + height);
            }
        } else {
            if (durationMs >= 0) {
                parts.add(formatDuration(durationMs));
            }
            if (isVideo) {
                if (width > 0 && height > 0) {
                    parts.add(width + "×" + height);
                }
                if (frameRate > 0f) {
                    String fps = formatFrameRate(frameRate);
                    if (!fps.isEmpty()) {
                        parts.add(fps);
                    }
                }
            }
            if (bitrate > 0) {
                String br = formatBitrate(bitrate);
                if (!br.isEmpty()) {
                    parts.add(br);
                }
            }
            if (isAudio) {
                if (sampleRate > 0) {
                    String sr = formatSampleRate(sampleRate);
                    if (!sr.isEmpty()) {
                        parts.add(sr);
                    }
                }
                if (channels > 0) {
                    String ch = formatChannels(channels);
                    if (!ch.isEmpty()) {
                        parts.add(ch);
                    }
                }
            }
        }
        parts.add(humanSize(sizeBytes));

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(" · ");
            }
            sb.append(parts.get(i));
        }
        if (trackDetails != null && !trackDetails.trim().isEmpty()) {
            sb.append('\n').append("轨道：").append(trackDetails.trim());
        }
        appendTag(sb, "标题", title);
        appendTag(sb, "歌手", artist);
        appendTag(sb, "专辑", album);
        return sb.toString();
    }

    private static void appendTag(StringBuilder sb, String label, String value) {
        if (value == null) {
            return;
        }
        String v = value.trim();
        if (v.isEmpty()) {
            return;
        }
        sb.append('\n').append(label).append('：').append(v);
    }

    // ------------------------------------------------------------------
    // 类型 / MIME / 文件头识别
    // ------------------------------------------------------------------

    /** 按扩展名判断媒体大类（小写、忽略大小写）；不认识返回 "unknown"。 */
    public static String kindFromName(String name) {
        switch (extensionOf(name)) {
            // 图片
            case "jpg":
            case "jpeg":
            case "png":
            case "webp":
            case "gif":
            case "bmp":
            case "heic":
            case "heif":
            case "avif":
                return KIND_IMAGE;
            // 音频
            case "mp3":
            case "flac":
            case "wav":
            case "m4a":
            case "aac":
            case "ogg":
            case "opus":
            case "amr":
            case "mid":
            case "midi":
            case "wma":
                return KIND_AUDIO;
            // 视频
            case "mp4":
            case "mkv":
            case "mov":
            case "avi":
            case "3gp":
            case "webm":
            case "ts":
            case "flv":
            case "m4v":
                return KIND_VIDEO;
            default:
                return KIND_UNKNOWN;
        }
    }

    /** 按扩展名猜测 MIME；不认识返回 ""。仅作兜底，实际图片 MIME 以解码器报告为准。 */
    public static String mimeFromName(String name) {
        switch (extensionOf(name)) {
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            case "webp":
                return "image/webp";
            case "gif":
                return "image/gif";
            case "bmp":
                return "image/bmp";
            case "heic":
                return "image/heic";
            case "heif":
                return "image/heif";
            case "avif":
                return "image/avif";
            case "mp3":
                return "audio/mpeg";
            case "flac":
                return "audio/flac";
            case "wav":
                return "audio/wav";
            case "m4a":
                return "audio/mp4";
            case "aac":
                return "audio/aac";
            case "ogg":
                return "audio/ogg";
            case "opus":
                return "audio/opus";
            case "amr":
                return "audio/amr";
            case "mid":
            case "midi":
                return "audio/midi";
            case "wma":
                return "audio/x-ms-wma";
            case "mp4":
                return "video/mp4";
            case "mkv":
                return "video/x-matroska";
            case "mov":
                return "video/quicktime";
            case "avi":
                return "video/x-msvideo";
            case "3gp":
                return "video/3gpp";
            case "webm":
                return "video/webm";
            case "ts":
                return "video/mp2t";
            case "flv":
                return "video/x-flv";
            case "m4v":
                return "video/mp4";
            default:
                return "";
        }
    }

    /**
     * 仅凭文件头（前 16 字节左右）启发式判断媒体大类；认不出返回 null。
     * 支持 JPEG/PNG/GIF/BMP/WebP、HEIC/HEIF/AVIF（ftyp 品牌）、MP4/MOV/M4A/3GP、
     * MP3（ID3 或帧同步）/AAC、FLAC、WAV、OGG、AMR、MIDI、Matroska/WebM、FLV、MPEG-TS。
     * 注意：这只是兜底识别，最终是否可解码由 BitmapFactory / MediaMetadataRetriever 决定。
     */
    public static String kindFromHeader(byte[] header) {
        if (header == null || header.length < 2) {
            return null;
        }
        // ---- 图片 ----
        // JPEG: FF D8 FF
        if (header.length >= 3 && (header[0] & 0xFF) == 0xFF && (header[1] & 0xFF) == 0xD8
                && (header[2] & 0xFF) == 0xFF) {
            return KIND_IMAGE;
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (header.length >= 8 && (header[0] & 0xFF) == 0x89 && header[1] == 'P' && header[2] == 'N'
                && header[3] == 'G' && header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A
                && header[7] == 0x0A) {
            return KIND_IMAGE;
        }
        // GIF87a / GIF89a
        if (startsWithAscii(header, 0, "GIF87a") || startsWithAscii(header, 0, "GIF89a")) {
            return KIND_IMAGE;
        }
        // BMP: "BM"
        if (header[0] == 'B' && header[1] == 'M') {
            return KIND_IMAGE;
        }
        // RIFF 容器：WEBP（图）/ AVI（视频）/ WAVE（音频）
        if (header.length >= 12 && startsWithAscii(header, 0, "RIFF")) {
            if (startsWithAscii(header, 8, "WEBP")) {
                return KIND_IMAGE;
            }
            if (startsWithAscii(header, 8, "AVI ")) {
                return KIND_VIDEO;
            }
            if (startsWithAscii(header, 8, "WAVE")) {
                return KIND_AUDIO;
            }
        }
        // ISO BMFF（ftyp 在偏移 4）：HEIC/HEIF/AVIF 图片、M4A 音频、MP4/MOV/3GP 视频
        if (header.length >= 12 && startsWithAscii(header, 4, "ftyp")) {
            String brand = asciiAt(header, 8, 4).trim().toLowerCase(Locale.ROOT);
            if ("m4a".equals(brand) || "m4b".equals(brand) || "m4p".equals(brand)) {
                return KIND_AUDIO;
            }
            if ("heic".equals(brand) || "heix".equals(brand) || "hevc".equals(brand)
                    || "hevx".equals(brand) || "hevm".equals(brand) || "hevs".equals(brand)
                    || "mif1".equals(brand) || "msf1".equals(brand) || "avif".equals(brand)
                    || "avis".equals(brand)) {
                return KIND_IMAGE;
            }
            // isom / iso2 / mp41 / mp42 / avc1 / qt / 3gp* / 3g2* / M4V 等一律按视频
            return KIND_VIDEO;
        }
        // ---- 音频 ----
        // OGG（OggS；默认按音频，Ogg 视频极少见）
        if (startsWithAscii(header, 0, "OggS")) {
            return KIND_AUDIO;
        }
        // FLAC
        if (startsWithAscii(header, 0, "fLaC")) {
            return KIND_AUDIO;
        }
        // MIDI: "MThd"
        if (startsWithAscii(header, 0, "MThd")) {
            return KIND_AUDIO;
        }
        // AMR: "#!AMR"
        if (startsWithAscii(header, 0, "#!AMR")) {
            return KIND_AUDIO;
        }
        // ID3 标签（MP3）
        if (startsWithAscii(header, 0, "ID3")) {
            return KIND_AUDIO;
        }
        // MPEG 音频帧同步（MP3 / ADTS AAC）：FF Ex / FF Fx
        if ((header[0] & 0xFF) == 0xFF && (header[1] & 0xE0) == 0xE0) {
            return KIND_AUDIO;
        }
        // ---- 视频 ----
        // FLV: "FLV" 01
        if (header.length >= 4 && startsWithAscii(header, 0, "FLV") && header[3] == 0x01) {
            return KIND_VIDEO;
        }
        // Matroska / WebM: EBML 头 1A 45 DF A3
        if (header.length >= 4 && header[0] == 0x1A && header[1] == 0x45 && header[2] == (byte) 0xDF
                && header[3] == (byte) 0xA3) {
            return KIND_VIDEO;
        }
        // MPEG-TS：每包以 0x47 开头；只看首字节，是弱启发式
        if ((header[0] & 0xFF) == 0x47) {
            return KIND_VIDEO;
        }
        return null;
    }

    /**
     * 判断媒体大类：扩展名优先（已知媒体扩展名直接采用），扩展名不认识时再看文件头（前 16 字节）。
     * 例如无扩展名的 PNG 文件会被识别为 image；".txt" 仍归 unknown（不会把任意文件送进解码器）。
     */
    public static String detectKind(String name, byte[] header) {
        String byExt = kindFromName(name);
        if (!KIND_UNKNOWN.equals(byExt)) {
            return byExt;
        }
        String byHeader = kindFromHeader(header);
        return byHeader == null ? KIND_UNKNOWN : byHeader;
    }

    /**
     * 读取真实文件判断媒体大类（扩展名已知时不读文件；否则读取前 16 字节嗅探）。
     * 读不了文件时返回 "unknown"，不抛异常；空文件返回 "unknown"（没有可嗅探的内容）。
     */
    public static String detectKind(File file) {
        if (file == null) {
            return KIND_UNKNOWN;
        }
        String byExt = kindFromName(file.getName());
        if (!KIND_UNKNOWN.equals(byExt)) {
            return byExt;
        }
        byte[] header = readHeader(file, HEADER_BYTES);
        String byHeader = kindFromHeader(header);
        return byHeader == null ? KIND_UNKNOWN : byHeader;
    }

    private static byte[] readHeader(File file, int maxBytes) {
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] buffer = new byte[maxBytes];
            int offset = 0;
            while (offset < maxBytes) {
                int n = in.read(buffer, offset, maxBytes - offset);
                if (n < 0) {
                    break;
                }
                offset += n;
            }
            if (offset == maxBytes) {
                return buffer;
            }
            byte[] copy = new byte[offset];
            System.arraycopy(buffer, 0, copy, 0, offset);
            return copy;
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static boolean startsWithAscii(byte[] data, int offset, String ascii) {
        if (data == null || ascii == null || offset < 0 || offset + ascii.length() > data.length) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if (data[offset + i] != (byte) ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static String asciiAt(byte[] data, int offset, int length) {
        if (data == null || offset < 0 || length <= 0 || offset + length > data.length) {
            return "";
        }
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            int c = data[offset + i] & 0xFF;
            if (c >= 0x20 && c < 0x7F) {
                sb.append((char) c);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 图片尺寸 / 采样 / EXIF 方向
    // ------------------------------------------------------------------

    /**
     * 计算保持纵横比的目标尺寸（纯函数，不放大）。
     *
     * <p>maxWidth / maxHeight 是上限，&lt;= 0 表示该方向不限；两者都 &lt;= 0 时原样返回。
     * 原图在两个方向上都不超过限制时返回原尺寸（绝不放大）；否则按较小缩放比等比缩小，
     * 四舍五入到整数像素并至少保留 1 像素。非法原图尺寸返回 {0, 0}。</p>
     *
     * @return 长度为 2 的数组 {宽, 高}，调用方不要修改共享状态（每次都是新数组）
     */
    public static int[] computeTargetSize(int originalWidth, int originalHeight, int maxWidth, int maxHeight) {
        if (originalWidth <= 0 || originalHeight <= 0) {
            return new int[]{0, 0};
        }
        boolean limitWidth = maxWidth > 0;
        boolean limitHeight = maxHeight > 0;
        if (!limitWidth && !limitHeight) {
            return new int[]{originalWidth, originalHeight};
        }
        double scale = 1.0;
        if (limitWidth) {
            scale = Math.min(scale, maxWidth / (double) originalWidth);
        }
        if (limitHeight) {
            scale = Math.min(scale, maxHeight / (double) originalHeight);
        }
        if (scale >= 1.0) {
            return new int[]{originalWidth, originalHeight};
        }
        int width = (int) Math.round(originalWidth * scale);
        int height = (int) Math.round(originalHeight * scale);
        if (width < 1) {
            width = 1;
        }
        if (height < 1) {
            height = 1;
        }
        // 防止浮点误差 / 极端取整越过上限，也保证绝不大于原尺寸
        if (limitWidth && width > maxWidth) {
            width = maxWidth;
        }
        if (limitHeight && height > maxHeight) {
            height = maxHeight;
        }
        if (width > originalWidth) {
            width = originalWidth;
        }
        if (height > originalHeight) {
            height = originalHeight;
        }
        return new int[]{width, height};
    }

    /**
     * 选择 BitmapFactory.inSampleSize（2 的幂，纯函数）：在解码后的两个方向都不小于目标尺寸的前提下
     * 尽量取大，从而先用 2 的幂降采样防 OOM，再交给 Canvas 精确缩放到目标尺寸；绝不因降采样而需要放大。
     * 参数非法时返回 1。
     */
    public static int chooseInSampleSize(int originalWidth, int originalHeight,
                                         int targetWidth, int targetHeight) {
        if (originalWidth <= 0 || originalHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return 1;
        }
        int sample = 1;
        // sample 上限 2^20，避免极端情况下 sample * 2 溢出；实际图片不可能需要这么大。
        while (sample < (1 << 20)
                && originalWidth / (sample * 2) >= targetWidth
                && originalHeight / (sample * 2) >= targetHeight) {
            sample *= 2;
        }
        return sample;
    }

    /**
     * 判断 EXIF 方向是否交换宽高（5/6/7/8：旋转 90°/270° 或转置/横向转置）。
     * 其它值（1/2/3/4/0/未知）不交换。
     */
    public static boolean orientationSwapsAxes(int orientation) {
        return orientation >= 5 && orientation <= 8;
    }

    /**
     * 按 EXIF 方向把「存储像素尺寸」换算成「摆正后的逻辑尺寸」（纯函数）：
     * 方向 5–8 时宽高互换，其余原样返回。非法尺寸返回 {0, 0}。
     */
    public static int[] orientedSize(int rawWidth, int rawHeight, int orientation) {
        if (rawWidth <= 0 || rawHeight <= 0) {
            return new int[]{0, 0};
        }
        if (orientationSwapsAxes(orientation)) {
            return new int[]{rawHeight, rawWidth};
        }
        return new int[]{rawWidth, rawHeight};
    }
}
