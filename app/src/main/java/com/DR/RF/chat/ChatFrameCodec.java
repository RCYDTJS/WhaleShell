package com.DR.RF.chat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 蓝牙聊天的纯 Java 消息帧编解码（不依赖 Android，可在 JVM 上单测）。
 *
 * <p>线协议：每条消息 = 清洗后的单行文本的 UTF-8 字节 + 一个 {@code '\n'}（0x0A）。
 * 采用字节级分帧，而不是先把网络分片解码成字符串：UTF-8 多字节字符的字节永远不含 0x0A，
 * 所以一个汉字 / emoji 即使被拆到两次 {@code InputStream.read()} 里也能正确还原；一次 read
 * 里包含多条消息时也会逐条切出。</p>
 *
 * <p>清洗规则（{@link #sanitize(String)}）：</p>
 * <ul>
 *     <li>换行（CR / LF / CRLF / U+0085 / U+2028 / U+2029）、制表符、普通空格等连续空白
 *         折叠成一个普通空格，并去掉首尾空白；</li>
 *     <li>其余 C0 / DEL 控制字符直接丢弃；</li>
 *     <li>未成对的 UTF-16 代理项丢弃，避免编码出损坏字符；</li>
 *     <li>最多保留 {@link #MAX_MESSAGE_CHARS} 个 UTF-16 字符（不会从代理对中间截断）。</li>
 * </ul>
 *
 * <p>接收规则（{@link LineDecoder}）：丢弃空行；容忍 {@code "\r\n"} 结尾；单行（不含换行）超过
 * {@link #MAX_FRAME_BYTES} 字节时整行丢弃，直到下一个换行后自动恢复，不会无限占用内存。</p>
 *
 * <p>本类所有方法都不访问 Android API，也不做任何 I/O；{@link LineDecoder} 非线程安全，
 * 每个连接请只在一个读取线程里使用一个实例。</p>
 */
public final class ChatFrameCodec {

    /** 单条消息最多保留的 UTF-16 字符数（与输入框 maxLength 保持一致）。 */
    public static final int MAX_MESSAGE_CHARS = 2000;

    /**
     * 单帧（不含结尾换行）允许的最大字节数。UTF-8 下 2000 个 BMP 字符最多约 6000 字节，
     * 8192 给对端留足余量；超过则整帧丢弃，防止恶意 / 异常对端撑爆内存。
     */
    public static final int MAX_FRAME_BYTES = 8192;

    /** 帧分隔符：换行符 LF。 */
    public static final byte FRAME_DELIMITER = (byte) '\n';

    private ChatFrameCodec() {
    }

    /**
     * 把任意用户输入（可能来自粘贴、软键盘回车等）清洗成可安全放进单行的文本。
     * 不会返回 null；纯空白返回空串。
     */
    public static String sanitize(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        final int n = raw.length();
        final StringBuilder out = new StringBuilder(Math.min(n, MAX_MESSAGE_CHARS + 8));
        boolean pendingSpace = false;
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            if (isCollapsibleWhitespace(c)) {
                // 连续空白（含 \r\n、单个换行、制表符、空格）只记一个待插入空格；
                // 若后面没有内容，这个空格自然不会落到末尾。
                if (out.length() > 0) pendingSpace = true;
                i++;
                continue;
            }
            if (isDroppedControl(c)) {
                i++;
                continue;
            }
            final int units;
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < n && Character.isLowSurrogate(raw.charAt(i + 1))) {
                    units = 2;
                } else {
                    // 孤立的高代理项：丢弃，不进入输出。
                    i++;
                    continue;
                }
            } else if (Character.isLowSurrogate(c)) {
                // 孤立的低代理项：丢弃。
                i++;
                continue;
            } else {
                units = 1;
            }
            int needed = units + (pendingSpace ? 1 : 0);
            if (out.length() + needed > MAX_MESSAGE_CHARS) {
                // 放不下后续内容（或后续内容加分隔空格会超限）：直接结束，保证不超上限、不留尾随空格。
                break;
            }
            if (pendingSpace) {
                out.append(' ');
                pendingSpace = false;
            }
            out.append(raw, i, i + units);
            i += units;
        }
        return out.toString();
    }

    /**
     * 把用户消息清洗并编码成一个发送帧（UTF-8 文本 + 单个 {@code '\n'}）。
     * 空消息 / 纯空白返回长度为 0 的数组（无需发送）。
     */
    public static byte[] encode(String message) {
        String clean = sanitize(message);
        if (clean.isEmpty()) return new byte[0];
        byte[] text = clean.getBytes(StandardCharsets.UTF_8);
        byte[] frame = new byte[text.length + 1];
        System.arraycopy(text, 0, frame, 0, text.length);
        frame[text.length] = FRAME_DELIMITER;
        return frame;
    }

    /** 新建一个增量行解码器；每个连接 / 每条读取线程使用独立实例。 */
    public static LineDecoder newDecoder() {
        return new LineDecoder();
    }

    private static boolean isCollapsibleWhitespace(char c) {
        return c == ' '
                || c == '\t'
                || c == '\n'
                || c == '\r'
                || c == '\f'
                || c == '\u000B'
                || c == '\u0085'
                || c == '\u2028'
                || c == '\u2029';
    }

    private static boolean isDroppedControl(char c) {
        return (c < 0x20 && c != '\t' && c != '\n' && c != '\r' && c != '\f' && c != '\u000B')
                || c == 0x7F;
    }

    /**
     * 增量字节流解码器：喂入任意分片的字节，返回本次凑齐的全部非空消息行。
     * 只有凑齐完整一行（遇到 {@code '\n'}）才解码，因此不会把被拆包的 UTF-8 多字节字符解坏。
     */
    public static final class LineDecoder {
        private final ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        private boolean overflow = false;

        private LineDecoder() {
        }

        /** 等价于 {@code feed(data, 0, data.length)}；data 为 null 时返回空列表。 */
        public List<String> feed(byte[] data) {
            if (data == null) return new ArrayList<>();
            return feed(data, 0, data.length);
        }

        /**
         * 喂入 {@code data[offset, offset + length)} 这一段字节。
         *
         * @return 本段字节中新凑齐的消息行（可能 0 条或多条）；调用方负责再按需 sanitize。
         * @throws IndexOutOfBoundsException offset / length 越界时抛出
         */
        public List<String> feed(byte[] data, int offset, int length) {
            if (data == null || length <= 0) return new ArrayList<>();
            if (offset < 0 || length < 0 || offset > data.length - length) {
                throw new IndexOutOfBoundsException("offset=" + offset + ", length=" + length
                        + ", data.length=" + data.length);
            }
            List<String> messages = new ArrayList<>();
            final int end = offset + length;
            for (int i = offset; i < end; i++) {
                final byte b = data[i];
                if (b == FRAME_DELIMITER) {
                    if (overflow) {
                        // 超长行在换行处整行丢弃，然后恢复正常接收。
                        overflow = false;
                        line.reset();
                        continue;
                    }
                    byte[] raw = line.toByteArray();
                    line.reset();
                    int len = raw.length;
                    if (len > 0 && raw[len - 1] == '\r') len--;
                    if (len == 0) continue; // 空行 / 仅 \r 的行忽略
                    String text = new String(raw, 0, len, StandardCharsets.UTF_8);
                    if (!text.isEmpty()) messages.add(text);
                    continue;
                }
                if (overflow) continue; // 丢弃超长行剩余字节，直到下一个换行
                if (line.size() + 1 > MAX_FRAME_BYTES) {
                    overflow = true;
                    line.reset();
                    continue;
                }
                line.write(b & 0xFF);
            }
            return messages;
        }

        /** 丢弃尚未成帧的半行内容与超长标记，便于复用；不影响已返回的消息。 */
        public void reset() {
            line.reset();
            overflow = false;
        }

        /** 当前是否正处于「丢弃超长行直到下一个换行」的状态。 */
        public boolean isDroppingOverlongLine() {
            return overflow;
        }

        /** 当前缓冲区里尚未遇到换行的字节数。 */
        public int pendingBytes() {
            return line.size();
        }
    }
}
