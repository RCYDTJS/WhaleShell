package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 附件识别与“直接发给 AI”的纯逻辑测试。
 */
public class AttachmentTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File writeFile(String name, String content) throws Exception {
        File file = folder.newFile(name);
        FileOutputStream out = new FileOutputStream(file);
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.close();
        return file;
    }

    @Test
    public void textFileIsInlinedIntoPrompt() throws Exception {
        File file = writeFile("note.txt", "第一行\nhello whale\n");
        Attachment attachment = Attachment.fromFile(file);
        assertNotNull(attachment);
        assertEquals(Attachment.Kind.TEXT, attachment.kind);
        assertTrue(attachment.text.contains("hello whale"));

        String block = attachment.promptBlock();
        assertTrue(block.startsWith("[附件]"));
        assertTrue(block.contains(file.getAbsolutePath()));
        assertTrue(block.contains("hello whale"));
        assertTrue(attachment.bubbleLabel().startsWith("📎"));
    }

    @Test
    public void imageIsRecognizedByExtension() throws Exception {
        File file = writeFile("photo.png", "not really an image");
        Attachment attachment = Attachment.fromFile(file);
        assertNotNull(attachment);
        assertEquals(Attachment.Kind.IMAGE, attachment.kind);
        assertTrue(attachment.isImage());
        assertTrue(attachment.promptBlock().contains("图片"));
        assertTrue(attachment.bubbleLabel().startsWith("🖼"));
    }

    @Test
    public void binaryFileIsNotInlined() throws Exception {
        File file = folder.newFile("data.bin");
        FileOutputStream out = new FileOutputStream(file);
        out.write(new byte[]{0, 1, 2, 3, 0, 0, 7, 9});
        out.close();

        Attachment attachment = Attachment.fromFile(file);
        assertNotNull(attachment);
        assertEquals(Attachment.Kind.BINARY, attachment.kind);
        assertNull(attachment.text);
        assertTrue(attachment.promptBlock().contains("二进制"));
    }

    @Test
    public void missingFileReturnsNull() {
        assertNull(Attachment.fromFile(new File(folder.getRoot(), "nope.txt")));
        assertNull(Attachment.fromPath(""));
        assertNull(Attachment.fromPath(null));
    }

    @Test
    public void summaryShowsNameAndSize() throws Exception {
        File file = writeFile("a.txt", "x");
        Attachment attachment = Attachment.fromFile(file);
        assertNotNull(attachment);
        String summary = attachment.summary();
        assertTrue(summary.startsWith("a.txt"));
        assertTrue(summary.contains("文本"));
    }
}
