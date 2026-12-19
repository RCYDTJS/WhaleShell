package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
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

/**
 * DirAccess 的纯 JVM 单元测试：在临时目录里用真实文件夹（含 U+200B 零宽字符目录名）模拟
 * Android/data 的两种写法，复现并验证 0.1.16.1 修复的「能进去、点不进、出不来」路径解析问题。
 */
public class DirAccessTest {

    private static final char ZW = '\u200B';

    private File root;
    private File mixed;
    private File mixedNormalData;
    private File mixedZwData;
    private File mixedZwChild;
    private File mixedZwSub;
    private File onlyNormal;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-dir-access-").toFile();
        mixed = new File(root, "mixed");
        mixedNormalData = new File(mixed, "Android" + File.separator + "data");
        mixedZwData = new File(mixed, "Android" + File.separator + ZW + "data");
        assertTrue(mixedNormalData.mkdirs());
        mixedZwChild = new File(mixedZwData, "com.own");
        mixedZwSub = new File(mixedZwChild, "files");
        assertTrue(mixedZwSub.mkdirs());
        Files.write(new File(mixedZwSub, "a.txt").toPath(), "a".getBytes(StandardCharsets.UTF_8));

        // 只有普通写法、没有零宽写法的目录
        onlyNormal = new File(root, "normal/Android/data/com.own");
        assertTrue(onlyNormal.mkdirs());

        // 只有零宽写法、没有普通写的目录
        File onlyZw = new File(root, "zw/Android/" + ZW + "data/com.own");
        assertTrue(onlyZw.mkdirs());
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
    public void insertsAndRemovesZeroWidthInAndroidDataAndObb() {
        String normal = "/storage/emulated/0/Android/data/com.own/files";
        String zw = DirAccess.insertZeroWidth(normal);
        assertEquals("/storage/emulated/0/Android/" + ZW + "data/com.own/files", zw);
        // 已经插入过的不重复插
        assertEquals(zw, DirAccess.insertZeroWidth(zw));
        // 去掉零宽字符回到普通写法
        assertEquals(normal, DirAccess.logicalPath(zw));
        assertEquals("/storage/emulated/0/Android/data", DirAccess.logicalPath(
                "/storage/emulated/0/Android/" + ZW + "data"));

        String obb = "/storage/emulated/0/Android/obb/com.game";
        assertEquals("/storage/emulated/0/Android/" + ZW + "obb/com.game", DirAccess.insertZeroWidth(obb));
        // 不带 Android/data、Android/obb 的路径不变
        assertEquals("/storage/emulated/0/Download/a.txt",
                DirAccess.insertZeroWidth("/storage/emulated/0/Download/a.txt"));
        assertNull(DirAccess.insertZeroWidth(null));
    }

    @Test
    public void resolvesNormalDirectoryDirectly() {
        File r = DirAccess.resolveReadableDirectory(onlyNormal, false);
        assertSame(onlyNormal, r);
        assertSame(onlyNormal, DirAccess.resolveReadableDirectory(onlyNormal, true));
        assertTrue(DirAccess.isReadableDirectory(onlyNormal));
    }

    @Test
    public void resolvesZeroWidthDirectoryWhenNormalFormIsUnavailable() {
        // 只有零宽写法存在（普通路径既不存在也读不到）
        File normalCandidate = new File(root, "zw/Android/data/com.own");
        assertFalse(normalCandidate.exists());
        assertNull("未开启零宽字符 α 时不应自动尝试", DirAccess.resolveReadableDirectory(normalCandidate, false));
        File resolved = DirAccess.resolveReadableDirectory(normalCandidate, true);
        assertNotNull("开启后应解析到零宽写法目录", resolved);
        assertEquals("com.own", resolved.getName());
        assertTrue(resolved.getAbsolutePath().contains("Android" + File.separator + ZW + "data"));
        assertTrue(DirAccess.samePath(new File(root, "zw/Android/" + ZW + "data/com.own"), resolved));
        assertTrue(DirAccess.isReadableDirectory(resolved));
    }

    @Test
    public void clickingChildFromNormalDataResolvesZeroWidthChild() {
        // 复现用户场景：currentDir 是普通 /Android/data（可列出），但普通 /data/com.own 读不到，
        // 实际可读的是 /Android/​data/com.own。
        File normalChild = new File(mixedNormalData, "com.own");
        assertFalse("普通写法不存在（由系统限制 / 只有零宽写法）", normalChild.exists());
        File viaTrue = DirAccess.resolveReadableDirectory(normalChild, true);
        assertNotNull(viaTrue);
        assertEquals("com.own", viaTrue.getName());
        assertTrue(viaTrue.getAbsolutePath().contains("Android" + File.separator + ZW + "data"));
        assertNull(DirAccess.resolveReadableDirectory(normalChild, false));
    }

    @Test
    public void fromEffectiveZeroWidthChildCanGoBackToNormalData() {
        // 修复「出不来」：currentDir 是零宽写法 /Android/​data/com.own，上一级零宽 /Android/​data
        // 不一定可读，但普通 /Android/data 可读，应能回到它。
        File partDir = new File(mixedZwChild, "files");
        assertTrue(DirAccess.isReadableDirectory(partDir));

        File parentCandidate = mixedZwChild.getParentFile(); // .../Android/​data（零宽）
        assertEquals(mixedZwData, parentCandidate);
        File parentResolved = DirAccess.nearestReadableAncestor(parentCandidate, true, null);
        assertNotNull(parentResolved);
        assertTrue("应能回到可读的上级（普通或零宽写法均可）", DirAccess.isReadableDirectory(parentResolved));
        assertTrue(DirAccess.samePath(mixedNormalData, parentResolved)
                || DirAccess.samePath(mixedZwData, parentResolved));
    }

    @Test
    public void nearestReadableAncestorSkipsMissingOrRestrictedLevels() {
        // 模拟 /absent/Android/data/ghost/deep：data 及下面都不存在/不可读，应跳到存在的 /absent/Android
        File expected = new File(root, "absent/Android");
        assertTrue(expected.mkdirs());
        File deep = new File(expected, "data/ghost/deep");
        assertTrue(expected.isDirectory());
        File r = DirAccess.nearestReadableAncestor(deep, true, null);
        assertNotNull(r);
        assertTrue(DirAccess.samePath(expected, r));
        assertTrue(DirAccess.isReadableDirectory(r));
    }

    @Test
    public void nearestReadableAncestorStopsAtBoundary() {
        File deep = new File(mixedNormalData, "does-not-exist");
        File stopAt = new File(root, "normal/Android/data"); // 存在且可读
        // 从 mixed 下往上找；stopAt 不在它的祖先链上，所以不应用 stopAt 限制
        File r = DirAccess.nearestReadableAncestor(deep, true, null);
        assertNotNull(r);

        File onlyMissing = new File(root, "empty-missing/a/b");
        File boundary = new File(root, "empty-missing");
        assertNull("到边界仍不可读就返回 null", DirAccess.nearestReadableAncestor(onlyMissing, true, boundary));

        File top = DirAccess.nearestReadableAncestor(onlyMissing, true, null);
        assertNotNull("不设边界时最终能找到临时根目录", top);
        assertTrue(DirAccess.isReadableDirectory(top));
    }

    @Test
    public void filesAndMissingPathsAreNotDirectories() throws IOException {
        File file = new File(mixedZwSub, "a.txt");
        assertTrue(file.isFile());
        assertNull(DirAccess.resolveReadableDirectory(file, true));
        assertFalse(DirAccess.isReadableDirectory(file));
        assertNull(DirAccess.resolveReadableDirectory(new File(root, "no/such/dir"), true));
        assertNull(DirAccess.resolveReadableDirectory(null, true));
    }

    @Test
    public void logicalPathAndSamePathIgnoreZeroWidth() {
        File zw = new File(root, "mixed/Android/" + ZW + "data/com.own");
        String logical = DirAccess.logicalPath(zw);
        assertFalse("给用户显示/复制的路径不应含零宽字符", logical.contains(String.valueOf(ZW)));
        assertTrue(logical.endsWith("mixed" + File.separator + "Android" + File.separator + "data" + File.separator + "com.own"));
        assertTrue(DirAccess.samePath(zw, new File(root, "mixed/Android/data/com.own")));
        assertEquals("", DirAccess.logicalPath((File) null));
    }

    @Test
    public void withoutZeroWidthReturnsNormalFile() {
        File zw = new File(root, "mixed/Android/" + ZW + "data/com.own");
        File normal = DirAccess.withoutZeroWidth(zw);
        assertFalse(normal.getAbsolutePath().contains(String.valueOf(ZW)));
        assertTrue(DirAccess.samePath(zw, normal));
        // 本来就是普通写法：原样返回同一个对象
        assertSame(onlyNormal, DirAccess.withoutZeroWidth(onlyNormal));
    }
}
