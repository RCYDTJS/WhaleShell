package com.DR.RF.filelogic;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 0.1.14.0 文件打开方式：文案、MIME、类型识别、可编辑文本判断（纯 JVM 可测部分） */
public class OpenWithHelperTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void modeLabelsMatchProductWording() {
        assertEquals("直接打开（默认）", OpenWithHelper.label(OpenWithHelper.MODE_DIRECT));
        assertEquals("用其它应用打开文件", OpenWithHelper.label(OpenWithHelper.MODE_OTHER_APP));
        assertEquals("Whale 打开", OpenWithHelper.label(OpenWithHelper.MODE_WHALE));
        // 默认值 / 顺序：直接打开排第一
        assertEquals(Arrays.asList("direct", "other_app", "whale"),
                Arrays.asList(OpenWithHelper.MODES));
    }

    @Test
    public void unknownModeFallsBackToDirectLabel() {
        assertEquals("直接打开（默认）", OpenWithHelper.label(null));
        assertEquals("直接打开（默认）", OpenWithHelper.label("something_else"));
    }

    @Test
    public void knownModesAreRecognised() {
        assertTrue(OpenWithHelper.isKnownMode(OpenWithHelper.MODE_DIRECT));
        assertTrue(OpenWithHelper.isKnownMode(OpenWithHelper.MODE_OTHER_APP));
        assertTrue(OpenWithHelper.isKnownMode(OpenWithHelper.MODE_WHALE));
        assertFalse(OpenWithHelper.isKnownMode("direct2"));
        assertFalse(OpenWithHelper.isKnownMode(null));
    }

    @Test
    public void mimeTypesCoverCommonFiles() {
        assertEquals("text/plain", OpenWithHelper.mimeTypeFor("readme.txt"));
        assertEquals("text/plain", OpenWithHelper.mimeTypeFor("run.log"));
        assertEquals("text/markdown", OpenWithHelper.mimeTypeFor("notes.md"));
        assertEquals("application/json", OpenWithHelper.mimeTypeFor("data.JSON"));
        assertEquals("image/png", OpenWithHelper.mimeTypeFor("shot.PNG"));
        assertEquals("image/jpeg", OpenWithHelper.mimeTypeFor("photo.jpg"));
        assertEquals("application/pdf", OpenWithHelper.mimeTypeFor("book.pdf"));
        assertEquals("application/zip", OpenWithHelper.mimeTypeFor("backup.zip"));
        assertEquals("application/gzip", OpenWithHelper.mimeTypeFor("backup.tar.gz"));
        assertEquals("application/x-bzip2", OpenWithHelper.mimeTypeFor("backup.tar.bz2"));
        assertEquals("application/vnd.android.package-archive", OpenWithHelper.mimeTypeFor("app.apk"));
        assertEquals("application/x-sh", OpenWithHelper.mimeTypeFor("run.sh"));
        assertEquals("video/mp4", OpenWithHelper.mimeTypeFor("clip.mp4"));
    }

    @Test
    public void unknownOrMissingExtensionFallsBackToWildcard() {
        assertEquals("*/*", OpenWithHelper.mimeTypeFor("unknown.xyz"));
        assertEquals("*/*", OpenWithHelper.mimeTypeFor("no_extension"));
        assertEquals("*/*", OpenWithHelper.mimeTypeFor(null));
        assertEquals("*/*", OpenWithHelper.mimeTypeFor(""));
    }

    @Test
    public void typeLabelsAreHumanReadable() throws Exception {
        assertEquals("文件夹", OpenWithHelper.typeLabel(temp.newFolder("dir")));
        assertEquals("图片", OpenWithHelper.typeLabel(temp.newFile("a.png")));
        assertEquals("压缩包", OpenWithHelper.typeLabel(temp.newFile("a.zip")));
        assertEquals("压缩包", OpenWithHelper.typeLabel(temp.newFile("a.tar.gz")));
        assertEquals("安卓安装包（APK）", OpenWithHelper.typeLabel(temp.newFile("a.apk")));
        assertEquals("文本", OpenWithHelper.typeLabel(temp.newFile("a.txt")));
        assertEquals("PDF 文档", OpenWithHelper.typeLabel(temp.newFile("a.pdf")));
        assertEquals("文件", OpenWithHelper.typeLabel(temp.newFile("a.xyz")));
    }

    @Test
    public void smallTextFileIsEditableDirectly() throws Exception {
        File txt = temp.newFile("note.txt");
        try (FileOutputStream out = new FileOutputStream(txt)) {
            out.write("hello whale".getBytes("UTF-8"));
        }
        assertTrue(OpenWithHelper.isEditableText(txt));
    }

    @Test
    public void nonTextOrOversizedFileIsNotEditableDirectly() throws Exception {
        File bin = temp.newFile("data.bin");
        try (FileOutputStream out = new FileOutputStream(bin)) {
            out.write(new byte[]{0, 1, 2, 3, 0, 5, 6, 7});
        }
        assertFalse(OpenWithHelper.isEditableText(bin));

        // 超过 2MB 的文本：即使内容是文本也不直接进内置编辑器
        File big = temp.newFile("big.txt");
        try (FileOutputStream out = new FileOutputStream(big)) {
            byte[] chunk = new byte[64 * 1024];
            Arrays.fill(chunk, (byte) 'a');
            for (int i = 0; i < 33; i++) { // 约 2.06MB
                out.write(chunk);
            }
        }
        assertTrue(big.length() > TextFile.EDITOR_LIMIT);
        assertFalse(OpenWithHelper.isEditableText(big));

        assertFalse(OpenWithHelper.isEditableText(temp.newFolder("folder")));
        assertFalse(OpenWithHelper.isEditableText(null));
    }
}
