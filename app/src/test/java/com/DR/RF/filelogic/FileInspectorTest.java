package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/** FileInspector（详情 / SHA-256 / 分类）的纯 JVM 测试。 */
public class FileInspectorTest {

    private File root;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-file-inspector-").toFile();
        write("a.txt", "abc");
        write("photo.PNG", "0123456789abcdefghij");
        write("sub/b.txt", "hello");
        write("sub/deep/c.bin", "data");
        assertTrue(new File(root, "empty").mkdirs());
    }

    private File write(String rel, String text) throws IOException {
        File f = new File(root, rel);
        if (!f.getParentFile().exists()) {
            assertTrue(f.getParentFile().mkdirs());
        }
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    @After
    public void tearDown() throws IOException {
        if (root != null && root.exists()) {
            try (java.util.stream.Stream<Path> walk = Files.walk(root.toPath())) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    @Test
    public void sha256MatchesKnownVector() throws Exception {
        File f = write("abc.txt", "abc");
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                FileInspector.sha256(f));
        // 空文件
        File empty = write("zero.bin", "");
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                FileInspector.sha256(empty));
    }

    @Test
    public void inspectsSingleFileWithAndWithoutHash() throws Exception {
        File f = new File(root, "a.txt");
        FileInspector.Info info = FileInspector.inspect(f, true);
        assertNotNull(info);
        assertFalse(info.directory);
        assertEquals(3, info.size);
        assertEquals(1, info.fileCount);
        assertEquals("文档", info.category);
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", info.sha256);
        String text = FileInspector.describe(info);
        assertTrue(text.contains("a.txt"));
        assertTrue(text.contains("SHA-256"));
        assertTrue(text.contains(info.sha256));

        FileInspector.Info noHash = FileInspector.inspect(f, false);
        assertNull(noHash.sha256);
        assertTrue(FileInspector.describe(noHash).contains("未计算"));
    }

    @Test
    public void inspectsFolderRecursively() throws Exception {
        FileInspector.Info info = FileInspector.inspect(root, true);
        assertNotNull(info);
        assertTrue(info.directory);
        assertEquals("文件夹", info.category);
        assertEquals(4, info.fileCount);
        assertEquals(3, info.dirCount); // sub, sub/deep, empty
        long expected = 3 + 20 + 5 + 4;
        assertEquals(expected, info.size);
        assertFalse(info.truncated);
        assertNull(info.sha256);
        String text = FileInspector.describe(info);
        assertTrue(text.contains("文件夹"));
        assertTrue(text.contains("4 个文件"));
        assertTrue(text.contains("3 个子文件夹"));
        assertTrue(text.contains("递归统计"));
    }

    @Test
    public void missingPathReturnsNull() {
        assertNull(FileInspector.inspect(new File(root, "missing"), true));
        assertNull(FileInspector.inspect(null, true));
        assertTrue(FileInspector.describe(null).contains("不存在"));
    }

    @Test
    public void classifiesByExtension() {
        assertEquals(FileInspector.CAT_IMAGE, FileInspector.categoryOf("a.JPG"));
        assertEquals(FileInspector.CAT_IMAGE, FileInspector.categoryOf("x.webp"));
        assertEquals(FileInspector.CAT_VIDEO, FileInspector.categoryOf("movie.mp4"));
        assertEquals(FileInspector.CAT_AUDIO, FileInspector.categoryOf("song.flac"));
        assertEquals(FileInspector.CAT_DOC, FileInspector.categoryOf("report.pdf"));
        assertEquals(FileInspector.CAT_DOC, FileInspector.categoryOf("Main.java"));
        assertEquals(FileInspector.CAT_ARCHIVE, FileInspector.categoryOf("backup.tar.gz"));
        assertEquals(FileInspector.CAT_APK, FileInspector.categoryOf("app.APK"));
        assertEquals(FileInspector.CAT_OTHER, FileInspector.categoryOf("blob"));
        assertEquals(FileInspector.CAT_OTHER, FileInspector.categoryOf(null));
    }

    @Test
    public void formatsHumanSizes() {
        assertEquals("0 B", FileInspector.humanSize(0));
        assertEquals("512 B", FileInspector.humanSize(512));
        assertEquals("1.5 KB", FileInspector.humanSize(1536));
        assertEquals("2.0 MB", FileInspector.humanSize(2L * 1024 * 1024));
        assertEquals("1.00 GB", FileInspector.humanSize(1024L * 1024 * 1024));
    }
}
