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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * DuplicateFinder 的纯 JVM 单元测试：在临时目录上构造文件树。
 * 覆盖：同大小不同内容不分组、跨嵌套目录的相同内容分组、3 份副本的 wastedBytes、
 * 已知 SHA-256、0 字节忽略、minSize 过滤与边界、excludeDir 整棵子树跳过、
 * maxGroups 裁剪（含 1..200 收敛）时 totalGroups / duplicateBytes 保留总数、
 * 取消（扫描前 / 比对阶段）、非法 root 返回 null、scannedFiles / hashedFiles 统计、
 * 排序（wastedBytes → size → 第一个路径）、进度文案与回调抛异常。
 */
public class DuplicateFinderTest {

    private File root;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-duplicate-finder-").toFile();
    }

    @After
    public void tearDown() throws IOException {
        deleteRecursively(root);
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static void deleteRecursively(File target) throws IOException {
        if (target == null || !target.exists()) {
            return;
        }
        try (Stream<Path> walk = Files.walk(target.toPath())) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    private static File writeBytes(File parent, String relative, byte[] data) throws IOException {
        File file = new File(parent, relative);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory()) {
            assertTrue("无法创建目录: " + dir, dir.mkdirs());
        }
        Files.write(file.toPath(), data);
        return file;
    }

    private static File writeText(File parent, String relative, String content) throws IOException {
        return writeBytes(parent, relative, content.getBytes(StandardCharsets.UTF_8));
    }

    private static File writeFilled(File parent, String relative, int size, char fill) throws IOException {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) fill);
        return writeBytes(parent, relative, data);
    }

    private static List<String> absPaths(List<File> files) {
        List<String> out = new ArrayList<String>();
        for (File f : files) {
            out.add(f.getAbsolutePath());
        }
        return out;
    }

    private static Set<String> nameSet(List<File> files) {
        Set<String> out = new HashSet<String>();
        for (File f : files) {
            out.add(f.getName());
        }
        return out;
    }

    private static List<File> sortedByAbsolutePath(File... files) {
        List<File> out = new ArrayList<File>(Arrays.asList(files));
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getAbsolutePath().compareTo(b.getAbsolutePath());
            }
        });
        return out;
    }

    private static String sha256Hex(String text) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] raw = digest.digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static final String HELLO_SHA256 =
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

    // ------------------------------------------------------------------
    // 分组语义
    // ------------------------------------------------------------------

    @Test
    public void sameSizeDifferentContentNotGrouped() throws Exception {
        writeText(root, "a.txt", "hello world");          // 11 字节
        writeText(root, "b.txt", "HELLO WORLD");          // 11 字节，内容不同
        writeText(root, "unique.bin", "unique-content-xyz"); // 18 字节，无同大小伙伴

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 50, null, null);

        assertNotNull(r);
        assertEquals(3, r.scannedFiles);
        // 同大小的 a/b 被哈希但不相同；unique 不参与哈希
        assertEquals(2, r.hashedFiles);
        assertEquals(0, r.totalGroups);
        assertTrue(r.groups.isEmpty());
        assertEquals(0L, r.duplicateBytes);
        assertFalse(r.truncated);
        assertFalse(r.cancelled);
        assertTrue(r.elapsedMs >= 0L);
    }

    @Test
    public void identicalFilesAcrossNestedDirsGrouped() throws Exception {
        String payload = "duplicate payload 0123456789"; // 28 字节 ASCII
        int size = payload.getBytes(StandardCharsets.UTF_8).length;
        File f1 = writeText(root, "a.bin", payload);
        File f2 = writeText(root, "sub/deep/b.bin", payload);
        File f3 = writeText(root, "other/nested/c.bin", payload);

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 50, null, null);

        assertNotNull(r);
        assertEquals(3, r.scannedFiles);
        assertEquals(3, r.hashedFiles);
        assertEquals(1, r.totalGroups);
        assertEquals(1, r.groups.size());
        assertEquals(2L * size, r.duplicateBytes);
        assertFalse(r.truncated);
        assertFalse(r.cancelled);

        DuplicateFinder.Group g = r.groups.get(0);
        assertEquals((long) size, g.size);
        assertEquals(2L * size, g.wastedBytes());
        assertEquals(3, g.files.size());
        assertEquals(sha256Hex(payload), g.sha256);
        assertTrue("应为 64 位小写十六进制: " + g.sha256, g.sha256.matches("[0-9a-f]{64}"));
        assertEquals("组内文件应按绝对路径升序",
                absPaths(sortedByAbsolutePath(f1, f2, f3)), absPaths(g.files));
        assertEquals(new HashSet<String>(Arrays.asList("a.bin", "b.bin", "c.bin")), nameSet(g.files));
    }

    @Test
    public void threeCopiesWastedBytesAndKnownHash() throws Exception {
        String content = "hello"; // 5 字节
        writeText(root, "copy1.txt", content);
        writeText(root, "copy2.txt", content);
        writeText(root, "sub/copy3.txt", content);

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, null);

        assertNotNull(r);
        assertEquals(3, r.scannedFiles);
        assertEquals(3, r.hashedFiles);
        assertEquals(1, r.totalGroups);
        assertEquals(1, r.groups.size());
        DuplicateFinder.Group g = r.groups.get(0);
        assertEquals(5L, g.size);
        assertEquals(3, g.files.size());
        assertEquals(HELLO_SHA256, g.sha256);
        // 3 份副本：保留 1 份，可回收 2 * size
        assertEquals(10L, g.wastedBytes());
        assertEquals(10L, r.duplicateBytes);
        assertEquals(Arrays.asList("copy1.txt", "copy2.txt", "copy3.txt"),
                Arrays.asList(g.files.get(0).getName(), g.files.get(1).getName(),
                        g.files.get(2).getName()));
    }

    @Test
    public void groupWastedBytesHelper() {
        File f1 = new File(root, "f1");
        File f2 = new File(root, "f2");
        File f3 = new File(root, "f3");

        DuplicateFinder.Group single = new DuplicateFinder.Group(100L, "h", Collections.singletonList(f1));
        assertEquals(0L, single.wastedBytes());
        assertEquals(100L, single.size);
        assertEquals("h", single.sha256);
        assertEquals(1, single.files.size());

        DuplicateFinder.Group none = new DuplicateFinder.Group(100L, "h", new ArrayList<File>());
        assertEquals(0L, none.wastedBytes());

        List<File> source = new ArrayList<File>(Arrays.asList(f1, f2));
        DuplicateFinder.Group pair = new DuplicateFinder.Group(100L, "h", source);
        assertEquals(100L, pair.wastedBytes());
        // 防御性拷贝：修改原列表不影响 Group
        source.add(f3);
        assertEquals(2, pair.files.size());
        assertEquals(100L, pair.wastedBytes());

        DuplicateFinder.Group three = new DuplicateFinder.Group(100L, "h", Arrays.asList(f1, f2, f3));
        assertEquals(200L, three.wastedBytes());
        assertEquals(3, three.files.size());
    }

    // ------------------------------------------------------------------
    // 过滤：0 字节、minSize、excludeDir
    // ------------------------------------------------------------------

    @Test
    public void zeroLengthFilesIgnored() throws Exception {
        writeBytes(root, "empty1.txt", new byte[0]);
        writeBytes(root, "sub/empty2.txt", new byte[0]);
        writeFilled(root, "x.bin", 6, 'X');
        writeFilled(root, "nested/y.bin", 6, 'X');

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, null);
        assertNotNull(r);
        assertEquals(2, r.scannedFiles);
        assertEquals(2, r.hashedFiles);
        assertEquals(1, r.totalGroups);
        assertEquals(1, r.groups.size());
        assertEquals(6L, r.groups.get(0).size);
        assertEquals(2, r.groups.get(0).files.size());
        assertEquals(6L, r.duplicateBytes);
        assertFalse(nameSet(r.groups.get(0).files).contains("empty1.txt"));

        // 只有 0 字节文件的目录：全部忽略，不产生 hash / 分组
        File zerosOnly = new File(root, "zerosOnly");
        assertTrue(zerosOnly.mkdirs());
        writeBytes(zerosOnly, "e1.bin", new byte[0]);
        writeBytes(zerosOnly, "e2.bin", new byte[0]);
        DuplicateFinder.Result z = DuplicateFinder.find(zerosOnly, 0L, 10, null, null);
        assertNotNull(z);
        assertEquals(0, z.scannedFiles);
        assertEquals(0, z.hashedFiles);
        assertEquals(0, z.totalGroups);
        assertTrue(z.groups.isEmpty());
        assertEquals(0L, z.duplicateBytes);
        assertFalse(z.truncated);
        assertFalse(z.cancelled);
    }

    @Test
    public void minSizeFilter() throws Exception {
        writeText(root, "small1.txt", "abc");        // 3 字节
        writeText(root, "small2.txt", "abc");        // 3 字节
        writeText(root, "big1.txt", "0123456789");   // 10 字节
        writeText(root, "big2.txt", "0123456789");   // 10 字节

        // minSize=5：只收集 10 字节的两个
        DuplicateFinder.Result r5 = DuplicateFinder.find(root, 5L, 10, null, null);
        assertNotNull(r5);
        assertEquals(2, r5.scannedFiles);
        assertEquals(2, r5.hashedFiles);
        assertEquals(1, r5.totalGroups);
        assertEquals(1, r5.groups.size());
        assertEquals(10L, r5.groups.get(0).size);
        assertEquals(10L, r5.duplicateBytes);

        // 边界：大小恰好等于 minSize 的文件要包含
        DuplicateFinder.Result r3 = DuplicateFinder.find(root, 3L, 10, null, null);
        assertNotNull(r3);
        assertEquals(4, r3.scannedFiles);
        assertEquals(4, r3.hashedFiles);
        assertEquals(2, r3.totalGroups);
        assertEquals(13L, r3.duplicateBytes); // 3 + 10
        assertEquals(10L, r3.groups.get(0).size); // wasted 10 在前
        assertEquals(3L, r3.groups.get(1).size);

        // 全部被过滤
        DuplicateFinder.Result r11 = DuplicateFinder.find(root, 11L, 10, null, null);
        assertNotNull(r11);
        assertEquals(0, r11.scannedFiles);
        assertEquals(0, r11.hashedFiles);
        assertEquals(0, r11.totalGroups);
        assertTrue(r11.groups.isEmpty());
        assertEquals(0L, r11.duplicateBytes);

        // 负数 minSize 收敛为 0：全部收集
        DuplicateFinder.Result rNeg = DuplicateFinder.find(root, -100L, 10, null, null);
        assertNotNull(rNeg);
        assertEquals(4, rNeg.scannedFiles);
        assertEquals(2, rNeg.totalGroups);
        assertEquals(13L, rNeg.duplicateBytes);
    }

    @Test
    public void excludeDirSkipsWholeSubtree() throws Exception {
        String payload = "same-payload"; // 12 字节
        int size = payload.getBytes(StandardCharsets.UTF_8).length;
        assertEquals(12, size);
        writeText(root, "keep/a.bin", payload);
        writeText(root, "keep/b.bin", payload);
        writeText(root, "skip/c.bin", payload);
        writeText(root, "skip/d.bin", payload);
        writeText(root, "skip2/e.bin", payload);

        // 非规范 excludeDir（含 ..）按规范路径解析；skip2 不能被 skip 前缀误排除
        File trickyExclude = new File(root, "skip/../skip");
        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, trickyExclude, null);
        assertNotNull(r);
        assertEquals(3, r.scannedFiles); // keep/a、keep/b、skip2/e
        assertEquals(3, r.hashedFiles);
        assertEquals(1, r.totalGroups);
        assertEquals(1, r.groups.size());
        DuplicateFinder.Group g = r.groups.get(0);
        assertEquals(3, g.files.size());
        assertEquals(2L * size, g.wastedBytes()); // 24
        assertEquals(2L * size, r.duplicateBytes);
        assertEquals(new HashSet<String>(Arrays.asList("a.bin", "b.bin", "e.bin")), nameSet(g.files));
        for (File f : g.files) {
            assertFalse("排除目录内的文件不应出现: " + f,
                    f.getAbsolutePath().contains(File.separator + "skip" + File.separator));
        }

        // 基线：不排除时 5 份副本，浪费 4 * 12 = 48
        DuplicateFinder.Result all = DuplicateFinder.find(root, 0L, 10, null, null);
        assertNotNull(all);
        assertEquals(5, all.scannedFiles);
        assertEquals(5, all.hashedFiles);
        assertEquals(1, all.totalGroups);
        assertEquals(5, all.groups.get(0).files.size());
        assertEquals(48L, all.duplicateBytes);
        assertEquals(48L, all.groups.get(0).wastedBytes());

        // 不存在的 excludeDir 无影响
        DuplicateFinder.Result noExclude = DuplicateFinder.find(
                root, 0L, 10, new File(root, "not-there"), null);
        assertNotNull(noExclude);
        assertEquals(5, noExclude.scannedFiles);
        assertEquals(48L, noExclude.duplicateBytes);

        // excludeDir 就是 root：整棵树被跳过，返回空结果（仍非 null）
        DuplicateFinder.Result allExcluded = DuplicateFinder.find(root, 0L, 10, root, null);
        assertNotNull(allExcluded);
        assertEquals(0, allExcluded.scannedFiles);
        assertEquals(0, allExcluded.hashedFiles);
        assertEquals(0, allExcluded.totalGroups);
        assertTrue(allExcluded.groups.isEmpty());
        assertEquals(0L, allExcluded.duplicateBytes);
    }

    // ------------------------------------------------------------------
    // maxGroups 裁剪与排序
    // ------------------------------------------------------------------

    @Test
    public void maxGroupsTrimKeepsTotalGroupsAndDuplicateBytes() throws Exception {
        // A：3 份 × 100 字节 → wasted 200
        writeFilled(root, "a/ga_1.bin", 100, 'A');
        writeFilled(root, "a/ga_2.bin", 100, 'A');
        writeFilled(root, "a/ga_3.bin", 100, 'A');
        // D：4 份 × 30 字节 → wasted 90
        writeFilled(root, "d/gd_1.bin", 30, 'D');
        writeFilled(root, "d/gd_2.bin", 30, 'D');
        writeFilled(root, "d/gd_3.bin", 30, 'D');
        writeFilled(root, "d/gd_4.bin", 30, 'D');
        // B：2 份 × 80 字节 → wasted 80
        writeFilled(root, "b/gb_1.bin", 80, 'B');
        writeFilled(root, "b/gb_2.bin", 80, 'B');
        // C：2 份 × 40 字节 → wasted 40
        writeFilled(root, "c/gc_1.bin", 40, 'C');
        writeFilled(root, "c/gc_2.bin", 40, 'C');

        long totalWasted = 200L + 90L + 80L + 40L; // 410
        int totalScanned = 3 + 4 + 2 + 2;          // 11

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 2, null, null);
        assertNotNull(r);
        assertEquals(11, r.scannedFiles);
        assertEquals(11, r.hashedFiles);
        assertEquals("裁剪只影响 groups，不影响 totalGroups", 4, r.totalGroups);
        assertEquals("裁剪只影响 groups，不影响 duplicateBytes", totalWasted, r.duplicateBytes);
        assertEquals(2, r.groups.size());
        // 排序：wasted 降序 → A(200)、D(90)
        assertEquals(100L, r.groups.get(0).size);
        assertEquals(3, r.groups.get(0).files.size());
        assertEquals(200L, r.groups.get(0).wastedBytes());
        assertEquals(30L, r.groups.get(1).size);
        assertEquals(4, r.groups.get(1).files.size());
        assertEquals(90L, r.groups.get(1).wastedBytes());
        assertFalse(r.truncated);

        // maxGroups = 0 / 负数：收敛到 1，仍保留全部组的统计
        DuplicateFinder.Result one = DuplicateFinder.find(root, 0L, 0, null, null);
        assertNotNull(one);
        assertEquals(1, one.groups.size());
        assertEquals(4, one.totalGroups);
        assertEquals(totalWasted, one.duplicateBytes);
        assertEquals(100L, one.groups.get(0).size);

        DuplicateFinder.Result neg = DuplicateFinder.find(root, 0L, -5, null, null);
        assertNotNull(neg);
        assertEquals(1, neg.groups.size());
        assertEquals(4, neg.totalGroups);
        assertEquals(totalWasted, neg.duplicateBytes);
        assertEquals(100L, neg.groups.get(0).size);
    }

    @Test
    public void maxGroupsClampedAtTwoHundred() throws Exception {
        // 201 个重复组：大小 1..201 字节，每组 2 份相同内容（不同组大小不同，互不混淆）
        for (int s = 1; s <= 201; s++) {
            char fill = (char) ('a' + (s % 26));
            writeFilled(root, "many/g" + s + "_a.bin", s, fill);
            writeFilled(root, "many/g" + s + "_b.bin", s, fill);
        }
        long expectedWasted = 0L;
        for (int s = 1; s <= 201; s++) {
            expectedWasted += s;
        }
        assertEquals(20301L, expectedWasted);

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 1000, null, null);
        assertNotNull(r);
        assertEquals(402, r.scannedFiles);
        assertEquals(402, r.hashedFiles);
        assertEquals(201, r.totalGroups);
        assertEquals("maxGroups 上限为 200", 200, r.groups.size());
        assertEquals(expectedWasted, r.duplicateBytes);
        assertEquals(201L, r.groups.get(0).size);
        assertEquals(200L, r.groups.get(1).size);
        assertEquals(2L, r.groups.get(199).size); // 保留 201..2，最小 wasted=1 的组被裁掉
        for (int i = 1; i < r.groups.size(); i++) {
            assertTrue(r.groups.get(i - 1).wastedBytes() >= r.groups.get(i).wastedBytes());
        }
    }

    @Test
    public void groupsSortedByWastedThenSizeThenFirstPath() throws Exception {
        // 两个 50 字节组（wasted 都是 50）：a 组先于 c 组（首个绝对路径升序）
        writeFilled(root, "a1.dat", 50, 'a');
        writeFilled(root, "a2.dat", 50, 'a');
        writeFilled(root, "c1.dat", 50, 'c');
        writeFilled(root, "c2.dat", 50, 'c');
        // 一个 3 × 25 字节组（wasted 50）：wasted 打平后按 size 降序，25 < 50 排最后
        writeFilled(root, "b1.dat", 25, 'b');
        writeFilled(root, "b2.dat", 25, 'b');
        writeFilled(root, "b3.dat", 25, 'b');

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, null);
        assertNotNull(r);
        assertEquals(7, r.scannedFiles);
        assertEquals(7, r.hashedFiles);
        assertEquals(3, r.totalGroups);
        assertEquals(3, r.groups.size());
        assertEquals(150L, r.duplicateBytes); // 50 + 50 + 50

        // 全部 wasted 都是 50：先按 size 降序（50、50、25），50 的两个组按首个路径 a1 < c1
        assertEquals(50L, r.groups.get(0).size);
        assertEquals("a1.dat", r.groups.get(0).files.get(0).getName());
        assertEquals(50L, r.groups.get(1).size);
        assertEquals("c1.dat", r.groups.get(1).files.get(0).getName());
        assertEquals(25L, r.groups.get(2).size);
        assertEquals(Arrays.asList("b1.dat", "b2.dat", "b3.dat"),
                Arrays.asList(r.groups.get(2).files.get(0).getName(),
                        r.groups.get(2).files.get(1).getName(),
                        r.groups.get(2).files.get(2).getName()));
    }

    // ------------------------------------------------------------------
    // 综合统计：scannedFiles / hashedFiles
    // ------------------------------------------------------------------

    @Test
    public void totalScannedAndHashedPlausible() throws Exception {
        String dup = "duplicate-content"; // 17 字节
        assertEquals(17, dup.getBytes(StandardCharsets.UTF_8).length);
        File d1 = writeText(root, "dup1.txt", dup);
        File d2 = writeText(root, "nested/dup2.txt", dup);
        File d3 = writeText(root, "nested/deeper/dup3.txt", dup);
        writeText(root, "sameA.dat", "12345678"); // 8 字节
        writeText(root, "sameB.dat", "87654321"); // 8 字节，同大小不同内容
        writeText(root, "unique.dat", "u");        // 1 字节，无同大小伙伴
        writeText(root, "onlyone/one.bin", "only-one!"); // 9 字节，无同大小伙伴
        writeBytes(root, "empty.dat", new byte[0]); // 0 字节忽略
        writeText(root, "excluded/x.bin", dup);
        writeText(root, "excluded/y.bin", dup);

        DuplicateFinder.Result r = DuplicateFinder.find(
                root, 0L, 10, new File(root, "excluded"), null);
        assertNotNull(r);

        // 收集：dup1/dup2/dup3 + sameA/sameB + unique + one = 7（排除目录与 0 字节不计）
        assertEquals(7, r.scannedFiles);
        // 哈希：3 个 dup + 2 个同大小不同内容 = 5；unique / one 无同大小伙伴不哈希
        assertEquals(5, r.hashedFiles);
        assertEquals(1, r.totalGroups);
        assertEquals(1, r.groups.size());
        DuplicateFinder.Group g = r.groups.get(0);
        assertEquals(17L, g.size);
        assertEquals(3, g.files.size());
        assertEquals(sha256Hex(dup), g.sha256);
        assertEquals(17L * 2, g.wastedBytes());
        assertEquals(17L * 2, r.duplicateBytes);
        assertEquals(new HashSet<String>(Arrays.asList("dup1.txt", "dup2.txt", "dup3.txt")),
                nameSet(g.files));
        assertEquals(absPaths(sortedByAbsolutePath(d1, d2, d3)), absPaths(g.files));
        assertFalse(r.truncated);
        assertFalse(r.cancelled);
        assertTrue(r.elapsedMs >= 0L);
    }

    @Test
    public void emptyDirectoryReturnsEmptyResult() throws Exception {
        File empty = new File(root, "empty");
        assertTrue(empty.mkdirs());

        DuplicateFinder.Result r = DuplicateFinder.find(empty, 0L, 10, null, null);
        assertNotNull(r);
        assertEquals(0, r.scannedFiles);
        assertEquals(0, r.hashedFiles);
        assertEquals(0, r.totalGroups);
        assertTrue(r.groups.isEmpty());
        assertEquals(0L, r.duplicateBytes);
        assertFalse(r.truncated);
        assertFalse(r.cancelled);
        assertTrue(r.elapsedMs >= 0L);
    }

    // ------------------------------------------------------------------
    // 非法 root
    // ------------------------------------------------------------------

    @Test
    public void missingNullOrFileRootReturnsNull() throws Exception {
        assertNull(DuplicateFinder.find(null, 0L, 10, null, null));
        assertNull(DuplicateFinder.find(new File(root, "missing-dir"), 0L, 10, null, null));
        File regular = writeText(root, "plain.txt", "hello");
        assertNull(DuplicateFinder.find(regular, 0L, 10, null, null));

        assertEquals(30000, DuplicateFinder.MAX_FILES);
        assertEquals(25000L, DuplicateFinder.MAX_TIME_MS);
    }

    // ------------------------------------------------------------------
    // 取消
    // ------------------------------------------------------------------

    @Test
    public void cancelImmediatelyReturnsCancelledPartialResult() throws Exception {
        writeText(root, "a.txt", "hello");
        writeText(root, "b.txt", "hello");
        final List<String> messages = new ArrayList<String>();
        ScanListener cancelNow = new ScanListener() {
            @Override
            public void onProgress(String message) {
                messages.add(message);
            }

            @Override
            public boolean isCancelled() {
                return true;
            }
        };

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, cancelNow);
        assertNotNull(r);
        assertTrue(r.cancelled);
        assertFalse(r.truncated);
        assertEquals(0, r.scannedFiles);
        assertEquals(0, r.hashedFiles);
        assertEquals(0, r.totalGroups);
        assertTrue(r.groups.isEmpty());
        assertEquals(0L, r.duplicateBytes);
        assertTrue(r.elapsedMs >= 0L);
        // 开始时先报了一次扫描进度，随后第一次可取消检查处停下，不进入哈希阶段
        assertFalse(messages.isEmpty());
        assertEquals("正在扫描文件… 已检查 0 个文件", messages.get(0));
        for (String m : messages) {
            assertFalse("取消后不应进入内容比对: " + m, m.startsWith("正在比对内容"));
        }
    }

    @Test
    public void cancelDuringHashingStopsAndReturnsPartial() throws Exception {
        writeText(root, "a.txt", "hello");
        writeText(root, "b.txt", "hello");
        final boolean[] cancel = {false};
        final List<String> messages = new ArrayList<String>();
        ScanListener listener = new ScanListener() {
            @Override
            public void onProgress(String message) {
                messages.add(message);
                if (message.startsWith("正在比对内容")) {
                    cancel[0] = true;
                }
            }

            @Override
            public boolean isCancelled() {
                return cancel[0];
            }
        };

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, listener);
        assertNotNull(r);
        assertTrue(r.cancelled);
        assertFalse(r.truncated);
        // 扫描阶段已完成，哈希阶段刚开始就被取消
        assertEquals(2, r.scannedFiles);
        assertEquals(0, r.hashedFiles);
        assertEquals(0, r.totalGroups);
        assertTrue(r.groups.isEmpty());
        assertEquals(0L, r.duplicateBytes);
        assertTrue(messages.toString(),
                messages.contains("正在比对内容… 已校验 0 个候选文件"));
    }

    // ------------------------------------------------------------------
    // 进度回调
    // ------------------------------------------------------------------

    @Test
    public void progressReportsScanAndHashStages() throws Exception {
        writeFilled(root, "a.bin", 16, 'Z');
        writeFilled(root, "sub/b.bin", 16, 'Z');
        final List<String> messages = new ArrayList<String>();
        ScanListener listener = new ScanListener() {
            @Override
            public void onProgress(String message) {
                messages.add(message);
            }

            @Override
            public boolean isCancelled() {
                return false;
            }
        };

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, listener);
        assertNotNull(r);
        assertEquals(1, r.totalGroups);
        assertEquals(16L, r.duplicateBytes);

        int scan0 = messages.indexOf("正在扫描文件… 已检查 0 个文件");
        int scan2 = messages.indexOf("正在扫描文件… 已检查 2 个文件");
        int hash0 = messages.indexOf("正在比对内容… 已校验 0 个候选文件");
        int hash2 = messages.indexOf("正在比对内容… 已校验 2 个候选文件");
        assertTrue(messages.toString(), scan0 >= 0);
        assertTrue(messages.toString(), scan2 >= 0);
        assertTrue(messages.toString(), hash0 >= 0);
        assertTrue(messages.toString(), hash2 >= 0);
        assertTrue("扫描进度应在比对进度之前: " + messages, scan0 < scan2);
        assertTrue("扫描结束后才进入内容比对: " + messages, scan2 < hash0);
        assertTrue("比对应先报 0 再报最终数: " + messages, hash0 < hash2);
        for (String m : messages) {
            assertTrue("未知进度文案: " + m,
                    m.startsWith("正在扫描文件… 已检查 ") || m.startsWith("正在比对内容… 已校验 "));
        }
    }

    @Test
    public void progressAndCancelListenerExceptionsAreIgnored() throws Exception {
        writeFilled(root, "a.bin", 10, 'Q');
        writeFilled(root, "b.bin", 10, 'Q');
        ScanListener broken = new ScanListener() {
            @Override
            public void onProgress(String message) {
                throw new IllegalStateException("progress boom");
            }

            @Override
            public boolean isCancelled() {
                throw new IllegalStateException("cancel boom");
            }
        };

        DuplicateFinder.Result r = DuplicateFinder.find(root, 0L, 10, null, broken);
        assertNotNull(r);
        assertFalse(r.cancelled);
        assertFalse(r.truncated);
        assertEquals(2, r.scannedFiles);
        assertEquals(2, r.hashedFiles);
        assertEquals(1, r.totalGroups);
        assertEquals(10L, r.duplicateBytes);
        assertEquals(1, r.groups.size());
        assertEquals(10L, r.groups.get(0).wastedBytes());
    }
}
