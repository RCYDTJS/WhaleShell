package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/** TrashManager（移入回收站 / 恢复 / 冲突改名 / 彻底删除 / 清空）的纯 JVM 测试。 */
public class TrashManagerTest {

    private File root;
    private File trash;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-trash-").toFile();
        trash = new File(root, "trash");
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

    private File file(String rel, String text) throws IOException {
        File f = new File(root, rel);
        if (!f.getParentFile().exists()) {
            assertTrue(f.getParentFile().mkdirs());
        }
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    private String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void movesFileToTrashAndListsIt() throws Exception {
        File f = file("notes.txt", "hello trash");
        TrashManager.Item item = TrashManager.moveToTrash(f, trash);
        assertFalse("原文件应已被移走", f.exists());
        assertNotNull(item);
        assertEquals("notes.txt", item.name);
        assertEquals(f.getAbsolutePath(), item.originalPath);
        assertFalse(item.directory);
        assertEquals(11, item.size);
        assertTrue(item.payload.exists());
        assertEquals("hello trash", read(item.payload));

        List<TrashManager.Item> items = TrashManager.list(trash);
        assertEquals(1, items.size());
        assertEquals("notes.txt", items.get(0).name);
        assertEquals(11, items.get(0).size);
        assertTrue(items.get(0).deletedAt > 0);
    }

    @Test
    public void movesDirectoryWithContentsAndRestores() throws Exception {
        File dir = new File(root, "album");
        file("album/a.jpg", "12345");
        file("album/sub/b.jpg", "6789");
        assertTrue(dir.isDirectory());
        long before = FileInspector.inspect(dir, false).size;

        TrashManager.Item item = TrashManager.moveToTrash(dir, trash);
        assertTrue(item.directory);
        assertEquals(before, item.size);
        assertFalse(dir.exists());
        assertTrue(new File(item.payload, "sub/b.jpg").exists());

        File restored = TrashManager.restore(item);
        assertEquals(dir.getAbsolutePath(), restored.getAbsolutePath());
        assertTrue(restored.isDirectory());
        assertEquals("12345", read(new File(restored, "a.jpg")));
        assertEquals("6789", read(new File(restored, "sub/b.jpg")));
        assertEquals(0, TrashManager.list(trash).size());
        assertFalse(item.itemDir.exists());
    }

    @Test
    public void restoresFileToOriginalPath() throws Exception {
        File f = file("docs/report.txt", "report-data");
        TrashManager.Item item = TrashManager.moveToTrash(f, trash);
        assertFalse(f.exists());
        File restored = TrashManager.restore(item);
        assertEquals(f.getAbsolutePath(), restored.getAbsolutePath());
        assertEquals("report-data", read(restored));
        assertEquals(0, TrashManager.list(trash).size());
    }

    @Test
    public void restoreDoesNotOverwriteExistingFile() throws Exception {
        File f = file("a.txt", "old");
        TrashManager.Item item = TrashManager.moveToTrash(f, trash);
        // 原位置又出现一个同名文件
        file("a.txt", "new");
        File restored = TrashManager.restore(item);
        assertEquals("a (已恢复).txt", restored.getName());
        assertEquals("old", read(restored));
        assertEquals("new", read(f));
        assertEquals(0, TrashManager.list(trash).size());

        // 再次冲突：已恢复、已恢复 2
        File x = file("b.txt", "trashed");
        TrashManager.Item i2 = TrashManager.moveToTrash(x, trash);
        file("b.txt", "existing");
        File r2 = TrashManager.restore(i2);
        assertEquals("b (已恢复).txt", r2.getName());
        assertEquals("trashed", read(r2));
    }

    @Test
    public void restoreCreatesMissingParentDirectories() throws Exception {
        File f = file("some/deep/dir/x.txt", "x");
        TrashManager.Item item = TrashManager.moveToTrash(f, trash);
        // 把原父目录全部删掉
        assertTrue(TrashManager.deleteRecursively(new File(root, "some")));
        assertFalse(new File(root, "some").exists());
        File restored = TrashManager.restore(item);
        assertTrue(restored.exists());
        assertEquals("x", read(restored));
        assertEquals(f.getAbsolutePath(), restored.getAbsolutePath());
    }

    @Test
    public void deletePermanentlyAndEmptyTrash() throws Exception {
        File a = file("a.txt", "a");
        File b = file("b.txt", "b");
        TrashManager.Item ia = TrashManager.moveToTrash(a, trash);
        TrashManager.Item ib = TrashManager.moveToTrash(b, trash);
        assertEquals(2, TrashManager.list(trash).size());
        assertTrue(TrashManager.deletePermanently(ia));
        assertFalse(ia.itemDir.exists());
        assertEquals(1, TrashManager.list(trash).size());
        assertEquals(ib.id, TrashManager.list(trash).get(0).id);
        assertEquals(1, TrashManager.empty(trash));
        assertEquals(0, TrashManager.list(trash).size());
        assertFalse(ib.itemDir.exists());
    }

    @Test
    public void refusesToTrashReciprocalContainers() throws Exception {
        // 回收站里的内容不能再移入回收站
        File f = file("a.txt", "a");
        TrashManager.Item item = TrashManager.moveToTrash(f, trash);
        try {
            TrashManager.moveToTrash(item.payload, trash);
            fail("回收站内容不应能再次移入回收站");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("回收站"));
        }

        // 不能移动包含回收站的目录
        File container = new File(root, "container");
        File innerTrash = new File(container, "trash");
        File innerFile = file("container/trash/x.txt", "x");
        try {
            TrashManager.moveToTrash(container, innerTrash);
            fail("包含回收站的目录不应能移入回收站");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("回收站"));
        }
        assertTrue(container.exists());
        assertTrue(innerFile.exists());
    }

    @Test
    public void movingMissingSourceFails() {
        try {
            TrashManager.moveToTrash(new File(root, "nope.txt"), trash);
            fail("不存在的文件应失败");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("不存在"));
        }
    }

    @Test
    public void listSkipsIncompleteAndCorruptEntries() throws Exception {
        File a = file("ok.txt", "ok");
        TrashManager.moveToTrash(a, trash);
        File noMeta = new File(trash, "broken-no-meta");
        assertTrue(noMeta.mkdirs());
        Files.write(new File(noMeta, "item").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        File badMeta = new File(trash, "broken-meta");
        assertTrue(badMeta.mkdirs());
        Files.write(new File(badMeta, "item").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(badMeta, "meta.properties").toPath(), "not-a-valid=meta\n".getBytes(StandardCharsets.UTF_8));
        List<TrashManager.Item> items = TrashManager.list(trash);
        assertEquals(1, items.size());
        assertEquals("ok.txt", items.get(0).name);
    }

    @Test
    public void uniqueRestoreTargetNames() throws Exception {
        File t = file("note.txt", "1");
        File missing = new File(root, "missing-name.txt");
        assertTrue(TrashManager.uniqueRestoreTarget(missing).getAbsolutePath().equals(missing.getAbsolutePath()));
        File r1 = TrashManager.uniqueRestoreTarget(t);
        assertEquals("note (已恢复).txt", r1.getName());
        file("note (已恢复).txt", "2");
        File r2 = TrashManager.uniqueRestoreTarget(t);
        assertEquals("note (已恢复 2).txt", r2.getName());
        assertFalse(r1.getAbsolutePath().equals(r2.getAbsolutePath()));
    }
}
