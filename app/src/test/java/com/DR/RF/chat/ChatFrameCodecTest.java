package com.DR.RF.chat;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 蓝牙聊天消息帧编解码的纯 JVM 单元测试：
 * 单行清洗、超长截断（不拆代理对）、UTF-8 多字节拆包、一次读入多帧、CRLF / 空行、
 * 超长行丢弃与恢复、offset/length 切片、reset 等。
 */
public class ChatFrameCodecTest {

    @Test
    public void sanitize_replacesLineBreaksWithSpacesAndTrims() {
        String raw = "  你好\r\n世界\n第三行\r结束\u2028下一行\u0085末行\t带制表符  ";
        assertEquals("你好 世界 第三行 结束 下一行 末行 带制表符",
                ChatFrameCodec.sanitize(raw));
    }

    @Test
    public void sanitize_nullBlankAndControlChars() {
        assertEquals("", ChatFrameCodec.sanitize(null));
        assertEquals("", ChatFrameCodec.sanitize(""));
        assertEquals("", ChatFrameCodec.sanitize(" \r\n\t \u2028 "));
        assertEquals("abcd", ChatFrameCodec.sanitize("a\u0000b\u0007c\u007Fd"));
    }

    @Test
    public void sanitize_collapsesWhitespaceRuns() {
        assertEquals("a b", ChatFrameCodec.sanitize("  a   b  "));
        assertEquals("a b", ChatFrameCodec.sanitize("a\n\n\nb"));
        assertEquals("a b", ChatFrameCodec.sanitize("a\r\n\r\nb"));
        assertEquals("a b c", ChatFrameCodec.sanitize("a\t b\tc"));
    }

    @Test
    public void sanitize_keepsCjkEmojiAndPunctuation() {
        String raw = "鲸鱼 Shell 🚀：你好，世界！(test) 123";
        assertEquals(raw, ChatFrameCodec.sanitize(raw));
    }

    @Test
    public void sanitize_dropsUnpairedSurrogatesButKeepsEmoji() {
        String raw = "x" + (char) 0xD83D + "y" + (char) 0xDE00 + "z😀w";
        assertEquals("xyz😀w", ChatFrameCodec.sanitize(raw));
    }

    @Test
    public void sanitize_truncatesToMaxMessageChars() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2500; i++) sb.append('a');
        String clean = ChatFrameCodec.sanitize(sb.toString());
        assertEquals(ChatFrameCodec.MAX_MESSAGE_CHARS, clean.length());
        assertTrue(clean.chars().allMatch(c -> c == 'a'));

        // 1999 个字符 + 一个代理对（2 个 UTF-16 单元）：放不下完整 emoji 时整体丢掉，不留下孤立代理项。
        StringBuilder near = new StringBuilder();
        for (int i = 0; i < 1999; i++) near.append('a');
        String cutEmoji = ChatFrameCodec.sanitize(near + "😀z");
        assertEquals(1999, cutEmoji.length());
        assertEquals('a', cutEmoji.charAt(cutEmoji.length() - 1));
        for (int i = 0; i < cutEmoji.length(); i++) {
            assertFalse("结果里不应出现孤立代理项", Character.isSurrogate(cutEmoji.charAt(i))
                    && (i + 1 >= cutEmoji.length() || !Character.isSurrogatePair(cutEmoji.charAt(i),
                    cutEmoji.charAt(i + 1))));
        }

        // 1998 个字符 + emoji 正好 2000 个 UTF-16 单元：可以完整保留 emoji。
        StringBuilder fit = new StringBuilder();
        for (int i = 0; i < 1998; i++) fit.append('a');
        String keptEmoji = ChatFrameCodec.sanitize(fit + "😀z");
        assertEquals(2000, keptEmoji.length());
        assertTrue(keptEmoji.endsWith("😀"));

        // 截断点恰好落在分隔空格前：不产生尾随空格。
        StringBuilder withSpace = new StringBuilder();
        for (int i = 0; i < 1999; i++) withSpace.append('a');
        String noTrailing = ChatFrameCodec.sanitize(withSpace + " tail");
        assertEquals(1999, noTrailing.length());
        assertEquals('a', noTrailing.charAt(noTrailing.length() - 1));
    }

    @Test
    public void encode_appendsLfAndUsesUtf8() {
        byte[] expected = "你好, Whale\n".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(expected, ChatFrameCodec.encode("你好, Whale"));
        assertArrayEquals("a b\n".getBytes(StandardCharsets.UTF_8), ChatFrameCodec.encode("a\r\nb"));
        assertArrayEquals("a b\n".getBytes(StandardCharsets.UTF_8), ChatFrameCodec.encode("a\nb"));
    }

    @Test
    public void encode_blankReturnsEmptyFrame() {
        assertEquals(0, ChatFrameCodec.encode(null).length);
        assertEquals(0, ChatFrameCodec.encode("").length);
        assertEquals(0, ChatFrameCodec.encode(" \r\n\t ").length);
    }

    @Test
    public void encode_maxMessageFitsWithinFrameLimitAndRoundTrips() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ChatFrameCodec.MAX_MESSAGE_CHARS; i++) sb.append('汉');
        String message = sb.toString();
        byte[] frame = ChatFrameCodec.encode(message);
        assertEquals(ChatFrameCodec.MAX_MESSAGE_CHARS * 3 + 1, frame.length); // 每个汉字 3 字节 + LF
        assertTrue(frame.length <= ChatFrameCodec.MAX_FRAME_BYTES + 1);

        List<String> decoded = ChatFrameCodec.newDecoder().feed(frame);
        assertEquals(Collections.singletonList(message), decoded);
    }

    @Test
    public void decode_multipleFramesInOneChunk() {
        byte[] data = "第一条\n第二条\n第三条\n".getBytes(StandardCharsets.UTF_8);
        List<String> out = ChatFrameCodec.newDecoder().feed(data);
        assertEquals(Arrays.asList("第一条", "第二条", "第三条"), out);
    }

    @Test
    public void decode_singleByteAtATimeWithMultiByteUtf8() {
        String message = "你好，世界！😀";
        byte[] frame = ChatFrameCodec.encode(message);
        ChatFrameCodec.LineDecoder decoder = ChatFrameCodec.newDecoder();
        List<String> received = new ArrayList<>();
        for (byte b : frame) {
            received.addAll(decoder.feed(new byte[]{b}));
        }
        assertEquals(Collections.singletonList(message), received);
        assertEquals(0, decoder.pendingBytes());
        assertFalse(decoder.isDroppingOverlongLine());
    }

    @Test
    public void decode_everyPossibleSplitBoundary() {
        String message = "A你B😀C—结束";
        byte[] frame = ChatFrameCodec.encode(message);
        for (int split = 1; split < frame.length; split++) {
            ChatFrameCodec.LineDecoder decoder = ChatFrameCodec.newDecoder();
            List<String> out = new ArrayList<>();
            out.addAll(decoder.feed(frame, 0, split));
            out.addAll(decoder.feed(frame, split, frame.length - split));
            assertEquals("split=" + split, Collections.singletonList(message), out);
        }
    }

    @Test
    public void decode_stripsCrLfAndSkipsBlankLines() {
        byte[] data = "\r\n\nhello\r\n\r\nworld\r\n\n".getBytes(StandardCharsets.UTF_8);
        List<String> out = ChatFrameCodec.newDecoder().feed(data);
        assertEquals(Arrays.asList("hello", "world"), out);
        assertTrue(ChatFrameCodec.newDecoder().feed("\r\n\r\n\n".getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    public void decode_overlongLineIsDroppedAndNextLineRecovers() {
        byte[] overlong = new byte[ChatFrameCodec.MAX_FRAME_BYTES + 100];
        Arrays.fill(overlong, (byte) 'x');
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(overlong, 0, overlong.length);
        all.write('\n');
        byte[] next = "恢复的消息\n".getBytes(StandardCharsets.UTF_8);
        all.write(next, 0, next.length);

        List<String> out = ChatFrameCodec.newDecoder().feed(all.toByteArray());
        assertEquals(Collections.singletonList("恢复的消息"), out);
    }

    @Test
    public void decode_overlongLineDroppedAcrossChunksThenRecovers() {
        ChatFrameCodec.LineDecoder decoder = ChatFrameCodec.newDecoder();
        byte[] first = new byte[ChatFrameCodec.MAX_FRAME_BYTES + 50];
        Arrays.fill(first, (byte) 'x');
        assertTrue(decoder.feed(first).isEmpty());
        assertTrue(decoder.isDroppingOverlongLine());
        assertEquals(0, decoder.pendingBytes());

        byte[] tail = ("more-overlong-bytes\n恢复\n").getBytes(StandardCharsets.UTF_8);
        assertEquals(Collections.singletonList("恢复"), decoder.feed(tail));
        assertFalse(decoder.isDroppingOverlongLine());
    }

    @Test
    public void decode_acceptsLineAtExactByteLimit() {
        byte[] exact = new byte[ChatFrameCodec.MAX_FRAME_BYTES];
        Arrays.fill(exact, (byte) 'a');
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(exact, 0, exact.length);
        all.write('\n');
        List<String> out = ChatFrameCodec.newDecoder().feed(all.toByteArray());
        assertEquals(1, out.size());
        assertEquals(ChatFrameCodec.MAX_FRAME_BYTES, out.get(0).length());

        byte[] tooLong = new byte[ChatFrameCodec.MAX_FRAME_BYTES + 1];
        Arrays.fill(tooLong, (byte) 'b');
        ByteArrayOutputStream all2 = new ByteArrayOutputStream();
        all2.write(tooLong, 0, tooLong.length);
        all2.write('\n');
        byte[] after = "ok\n".getBytes(StandardCharsets.UTF_8);
        all2.write(after, 0, after.length);
        assertEquals(Collections.singletonList("ok"), ChatFrameCodec.newDecoder().feed(all2.toByteArray()));
    }

    @Test
    public void decode_respectsOffsetAndLength() {
        byte[] frame = ChatFrameCodec.encode("切出来的消息");
        byte[] prefix = "ignore-prefix".getBytes(StandardCharsets.UTF_8);
        byte[] suffix = "ignore-suffix\n".getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[prefix.length + frame.length + suffix.length];
        System.arraycopy(prefix, 0, all, 0, prefix.length);
        System.arraycopy(frame, 0, all, prefix.length, frame.length);
        System.arraycopy(suffix, 0, all, prefix.length + frame.length, suffix.length);

        List<String> out = ChatFrameCodec.newDecoder().feed(all, prefix.length, frame.length);
        assertEquals(Collections.singletonList("切出来的消息"), out);
    }

    @Test
    public void decode_resetDiscardsPartialLineAndDecodersAreIndependent() {
        ChatFrameCodec.LineDecoder a = ChatFrameCodec.newDecoder();
        ChatFrameCodec.LineDecoder b = ChatFrameCodec.newDecoder();
        byte[] half = "半行".getBytes(StandardCharsets.UTF_8);
        assertTrue(a.feed(half).isEmpty());
        assertEquals(half.length, a.pendingBytes());
        a.reset();
        assertEquals(0, a.pendingBytes());
        assertEquals(Collections.singletonList("新消息"), a.feed(ChatFrameCodec.encode("新消息")));

        // b 没有 reset：之前的半行「半行」会与后续字节拼成同一条消息，说明两个解码器互不影响。
        assertTrue(b.feed(half).isEmpty());
        assertEquals(Collections.singletonList("半行第二条"), b.feed(ChatFrameCodec.encode("第二条")));
        // 再喂一次是一条独立的新消息，不残留上一次的半行。
        assertEquals(Collections.singletonList("第二条"), b.feed(ChatFrameCodec.encode("第二条")));
    }

    @Test
    public void decode_invalidUtf8DoesNotThrow() {
        byte[] data = new byte[]{(byte) 0xFF, (byte) 0xFE, '\n'};
        List<String> out = ChatFrameCodec.newDecoder().feed(data);
        assertEquals(1, out.size());
        assertTrue(out.get(0).indexOf('\uFFFD') >= 0);
    }

    @Test(expected = IndexOutOfBoundsException.class)
    public void decode_rejectsInvalidRange() {
        ChatFrameCodec.newDecoder().feed(new byte[4], 2, 3);
    }

    @Test
    public void roundTrip_sanitizeEncodeDecodeSanitize() {
        String raw = "  第一行\n第二行\t😀  \r\n 第三行  ";
        String clean = ChatFrameCodec.sanitize(raw);
        assertEquals("第一行 第二行 😀 第三行", clean);
        byte[] frame = ChatFrameCodec.encode(raw);
        List<String> out = ChatFrameCodec.newDecoder().feed(frame);
        assertEquals(1, out.size());
        assertEquals(clean, ChatFrameCodec.sanitize(out.get(0)));
    }
}
