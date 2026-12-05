package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * TextFile 单元测试：编码识别、二进制判断、读写与截断。
 */
public class TextFileTest {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Test
    public void detectsUtf8AndGb18030() {
        assertEquals(StandardCharsets.UTF_8,
                TextFile.detectCharset("hello".getBytes(StandardCharsets.UTF_8)));
        String chinese = "中文测试，编码识别";
        assertEquals(StandardCharsets.UTF_8,
                TextFile.detectCharset(chinese.getBytes(StandardCharsets.UTF_8)));
        assertEquals(GB18030, TextFile.detectCharset(chinese.getBytes(GB18030)));
    }

    @Test
    public void detectsBomEncodings() {
        byte[] utf16 = {(byte) 0xFF, (byte) 0xFE, 'h', 0, 'i', 0};
        assertEquals(StandardCharsets.UTF_16LE, TextFile.detectCharset(utf16));
        assertFalse(TextFile.looksBinary(utf16));

        byte[] utf8Bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'h', 'i'};
        assertEquals(StandardCharsets.UTF_8, TextFile.detectCharset(utf8Bom));
    }

    @Test
    public void detectsBinary() {
        byte[] binary = {0x00, 0x01, 0x02, 0x03, 0x00};
        assertTrue(TextFile.looksBinary(binary));
        assertFalse(TextFile.looksBinary("普通文本\n第二行".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void loadAndSaveRoundTrip() throws Exception {
        File dir = new File(System.getProperty("java.io.tmpdir"), "whaleshell-text-test");
        assertTrue(dir.exists() || dir.mkdirs());
        File file = new File(dir, "note.txt");

        String text = "第一行\nsecond line\n";
        long bytes = TextFile.save(file, text, GB18030);
        assertTrue(bytes > 0);

        TextFile.Content content = TextFile.load(file, 1024 * 1024);
        assertFalse(content.binary);
        assertFalse(content.truncated);
        assertEquals(GB18030, content.charset);
        assertEquals(text, content.text);

        assertTrue(TextFile.isProbablyText(file));
        file.delete();
    }

    @Test
    public void loadMarksTruncated() throws Exception {
        File dir = new File(System.getProperty("java.io.tmpdir"), "whaleshell-text-test");
        assertTrue(dir.exists() || dir.mkdirs());
        File file = new File(dir, "big.txt");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write("0123456789".getBytes(StandardCharsets.US_ASCII));
        }
        TextFile.Content content = TextFile.load(file, 4);
        assertTrue(content.truncated);
        assertEquals(4, content.text.length());
        assertEquals(10, content.size);
        file.delete();
    }

    @Test
    public void binaryFileRefused() throws Exception {
        File dir = new File(System.getProperty("java.io.tmpdir"), "whaleshell-text-test");
        assertTrue(dir.exists() || dir.mkdirs());
        File file = new File(dir, "image.bin");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[]{0x7F, 0x45, 0x4C, 0x46, 0x00, 0x01});
        }
        TextFile.Content content = TextFile.load(file, 1024);
        assertTrue(content.binary);
        assertFalse(TextFile.isProbablyText(file));
        file.delete();
    }
}
