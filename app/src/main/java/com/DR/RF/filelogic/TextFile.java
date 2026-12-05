package com.DR.RF.filelogic;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 文本文件读写工具：自动识别编码（UTF-8 / UTF-16 BOM / GB18030）、识别二进制文件、
 * 限制读取大小。文件编辑器和 AI 的文件工具共用这里的逻辑。
 */
public final class TextFile {

    /** AI 读文件时的默认上限 */
    public static final int TOOL_READ_LIMIT = 256 * 1024;
    /** 编辑器能打开的最大文件 */
    public static final int EDITOR_LIMIT = 2 * 1024 * 1024;
    /** 写文件时允许的最大内容（字符数） */
    public static final int WRITE_LIMIT = 1024 * 1024;

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final int SNIFF_BYTES = 4096;

    private TextFile() {
    }

    /** 一次读取的结果 */
    public static final class Content {
        public final String text;
        public final Charset charset;
        public final long size;
        public final boolean truncated;
        public final boolean binary;

        Content(String text, Charset charset, long size, boolean truncated, boolean binary) {
            this.text = text;
            this.charset = charset;
            this.size = size;
            this.truncated = truncated;
            this.binary = binary;
        }
    }

    /**
     * 读取文本文件。
     *
     * @param maxBytes 最多读取的字节数（超出部分丢弃，结果标记 truncated）
     */
    public static Content load(File file, int maxBytes) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException("文件不存在或不是普通文件：" + (file == null ? "null" : file.getAbsolutePath()));
        }
        long size = file.length();
        int limit = Math.max(1, maxBytes);
        boolean truncated = size > limit;
        byte[] data;
        try (InputStream in = new FileInputStream(file)) {
            data = readUpTo(in, limit);
        }
        if (data.length == 0) {
            return new Content("", StandardCharsets.UTF_8, size, truncated, false);
        }
        Charset charset = detectCharset(data);
        if (looksBinary(data)) {
            return new Content("", charset, size, truncated, true);
        }
        String text = decode(data, charset);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return new Content(text, charset, size, truncated, false);
    }

    /** 供 SAF / ContentResolver 使用：从已经读出的字节构造文本内容 */
    public static Content fromBytes(byte[] data, long size, boolean truncated) {
        if (data == null || data.length == 0) {
            return new Content("", StandardCharsets.UTF_8, size, truncated, false);
        }
        Charset charset = detectCharset(data);
        if (looksBinary(data)) {
            return new Content("", charset, size, truncated, true);
        }
        String text = decode(data, charset);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return new Content(text, charset, size, truncated, false);
    }

    /** 读取最多 limit 字节（SAF 用） */
    public static byte[] readBytes(InputStream in, int limit) throws IOException {
        return readUpTo(in, limit);
    }

    /** 保存文本（按指定编码），返回写入的字节数 */
    public static long save(File file, String text, Charset charset) throws IOException {
        if (file == null) {
            throw new IOException("文件路径为空");
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录：" + parent.getAbsolutePath());
        }
        Charset target = (charset == null) ? StandardCharsets.UTF_8 : charset;
        byte[] bytes = text.getBytes(target);
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(bytes);
            out.flush();
        }
        return bytes.length;
    }

    /** 读取一小段判断是不是文本（给列表点击 / 菜单用，不读整个文件） */
    public static boolean isProbablyText(File file) {
        if (file == null || !file.isFile()) {
            return false;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] head = readUpTo(in, SNIFF_BYTES);
            return !looksBinary(head);
        } catch (IOException e) {
            return false;
        }
    }

    /** 编码识别：BOM 优先，其次严格 UTF-8，再退到 GB18030 */
    public static Charset detectCharset(byte[] data) {
        if (data == null || data.length == 0) {
            return StandardCharsets.UTF_8;
        }
        if (data.length >= 3
                && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return StandardCharsets.UTF_8;
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return StandardCharsets.UTF_16LE;
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return StandardCharsets.UTF_16BE;
        }
        if (isValidUtf8(data)) {
            return StandardCharsets.UTF_8;
        }
        return GB18030;
    }

    public static boolean looksBinary(byte[] data) {
        if (data == null || data.length == 0) {
            return false;
        }
        // UTF-16 的 BOM 表示这是文本，不能因为 NUL 字节判成二进制
        if (data.length >= 2) {
            int b0 = data[0] & 0xFF;
            int b1 = data[1] & 0xFF;
            if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)) {
                return false;
            }
        }
        int control = 0;
        int limit = Math.min(data.length, SNIFF_BYTES);
        for (int i = 0; i < limit; i++) {
            int b = data[i] & 0xFF;
            if (b == 0) {
                return true;
            }
            if (b < 0x09 || (b > 0x0D && b < 0x20)) {
                control++;
            }
        }
        return control * 10 > limit;
    }

    private static boolean isValidUtf8(byte[] data) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            decoder.decode(ByteBuffer.wrap(data));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    private static String decode(byte[] data, Charset charset) {
        try {
            CharsetDecoder decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
            return decoder.decode(ByteBuffer.wrap(data)).toString();
        } catch (Exception e) {
            return new String(data, charset);
        }
    }

    private static byte[] readUpTo(InputStream in, int limit) throws IOException {
        byte[] buffer = new byte[Math.min(limit, 64 * 1024)];
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(Math.min(limit, 8192));
        int remaining = limit;
        while (remaining > 0) {
            int read = in.read(buffer, 0, Math.min(buffer.length, remaining));
            if (read < 0) {
                break;
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
        return out.toByteArray();
    }
}
