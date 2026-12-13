package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

    @Test
    public void permissionDeniedErrorExplainsPrivateDirectory() {
        String hint = Attachment.importErrorHint(
                new java.io.IOException("read failed: EACCES (Permission denied)"));
        assertTrue(hint.contains("私有目录"));
        assertTrue(hint.contains("保存到手机"));
    }

    @Test
    public void securityExceptionSuggestsResharing() {
        String hint = Attachment.importErrorHint(
                new SecurityException("Permission Denial: opening provider"));
        assertTrue(hint.contains("临时读取权限"));
    }

    @Test
    public void missingFileErrorIsExplained() {
        String hint = Attachment.importErrorHint(
                new java.io.IOException("open failed: ENOENT (No such file or directory)"));
        assertTrue(hint.contains("移动或删除"));
    }

    @Test
    public void unknownErrorHasNoHint() {
        assertEquals("", Attachment.importErrorHint(new java.io.IOException("something odd")));
        assertEquals("", Attachment.importErrorHint(null));
    }

    @Test
    public void harmonySandboxUriGetsItsOwnSteps() {
        String hint = Attachment.importErrorHint(
                new java.io.IOException("read failed: EACCES (Permission denied)"),
                "content://ohos/com.tencent.wechat/data/storage/el2/base/cache/shared/"
                        + "alita/message/temp_file/%E5%8A%9F%E8%83%BD%E6%80%BB%E7%BB%93.md");
        assertTrue(hint.contains("鸿蒙"));
        assertTrue(hint.contains("保存到手机"));
        assertTrue(hint.contains("文件互传"));
    }

    @Test
    public void normalContentUriKeepsGenericPermissionHint() {
        String hint = Attachment.importErrorHint(
                new java.io.IOException("read failed: EACCES (Permission denied)"),
                "content://media/external/file/123");
        assertTrue(hint.contains("私有目录"));
        assertFalse(hint.contains("鸿蒙"));
    }
}
