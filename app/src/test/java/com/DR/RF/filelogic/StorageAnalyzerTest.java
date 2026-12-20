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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * StorageAnalyzer 的纯 JVM 单元测试：在临时目录上构造文件树。
 * 覆盖：总大小 / 文件数 / 子目录数、七类占用及顺序、最大文件排序与 topN 限制、
 * 一级子目录统计、excludeDir 整棵子树跳过、非法 root 返回 null、
 * 立即取消、进度回调（含回调抛异常不影响扫描）、humanSize 格式。
 *
 * <p>约定：dirCount 只统计 root 下的子目录（不含 root 自身）；largestDirectories
 * 只包含 root 的直接子目录（空目录以 0 字节列入）。</p>
 */
public class StorageAnalyzerTest {

    private static final List<String> CATEGORY_ORDER = Arrays.asList(
            "图片", "视频", "音频", "文档", "压缩包", "安装包", "其他");

    private File root;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-storage-analyzer-").toFile();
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

    /** 在 parent 下创建相对路径 relative 的文件，内容为 size 字节（可预测但不重要）。 */
    private static File write(File parent, String relative, int size) throws IOException {
        File file = new File(parent, relative);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory()) {
            assertTrue("无法创建目录: " + dir, dir.mkdirs());
        }
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++) {
            data[i] = (byte) ('a' + (i % 26));
        }
        Files.write(file.toPath(), data);
        return file;
    }

    private static File writeText(File parent, String relative, String content) throws IOException {
        File file = new File(parent, relative);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory()) {
            assertTrue("无法创建目录: " + dir, dir.mkdirs());
        }
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static List<String> names(List<File> files) {
        List<String> out = new ArrayList<String>();
        for (File f : files) {
            out.add(f.getName());
        }
        return out;
    }

    private static void assertCategory(StorageAnalyzer.Result r, String key, long expected) {
        Long actual = r.categoryBytes.get(key);
        assertNotNull("缺少分类: " + key, actual);
        assertEquals("分类 " + key + " 的占用", expected, actual.longValue());
    }

    /** 从进度文案 "正在分析… 已检查 N 项 · 已统计 X" 中解析 N。 */
    private static int checkedCount(String message) {
        String prefix = "已检查 ";
        int start = message.indexOf(prefix);
        int end = message.indexOf(" 项", start + prefix.length());
        assertTrue("进度文案格式不对: " + message, start >= 0 && end > start);
        return Integer.parseInt(message.substring(start + prefix.length(), end));
    }

    // ------------------------------------------------------------------
    // 统计、分类
    // ------------------------------------------------------------------

    @Test
    public void totalsCountsAndCategories() throws Exception {
        write(root, "a.jpg", 100);
        write(root, "clip.mp4", 200);
        write(root, "song.mp3", 50);
        write(root, "notes.txt", 30);
        write(root, "archive.zip", 40);
        write(root, "app.apk", 60);
        write(root, "data.bin", 70);
        write(root, "noext", 10);
        write(root, "empty.bin", 0);
        write(root, "sub/deep/photo.PNG", 80);
        write(root, "sub/doc.pdf", 20);

        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 10, null, null);

        assertNotNull(r);
        assertEquals(root, r.root);
        assertEquals(660L, r.totalBytes);
        assertEquals(11, r.fileCount);
        // root 不计入 dirCount：只有 sub 和 sub/deep
        assertEquals(2, r.dirCount);
        assertFalse(r.truncated);
        assertFalse(r.cancelled);
        assertTrue(r.elapsedMs >= 0L);

        assertEquals(CATEGORY_ORDER, new ArrayList<String>(r.categoryBytes.keySet()));
        assertCategory(r, "图片", 180L);   // a.jpg 100 + sub/deep/photo.PNG 80
        assertCategory(r, "视频", 200L);   // clip.mp4
        assertCategory(r, "音频", 50L);    // song.mp3
        assertCategory(r, "文档", 50L);    // notes.txt 30 + sub/doc.pdf 20
        assertCategory(r, "压缩包", 40L);  // archive.zip
        assertCategory(r, "安装包", 60L);  // app.apk
        assertCategory(r, "其他", 80L);    // data.bin 70 + noext 10 + empty.bin 0

        // 最大文件：按大小降序；0 字节的 empty.bin 不列入
        assertEquals(10, r.largestFiles.size());
        assertEquals("clip.mp4", r.largestFiles.get(0).getName());
        assertEquals(200L, r.largestFiles.get(0).length());
        assertEquals("a.jpg", r.largestFiles.get(1).getName());
        assertEquals("photo.PNG", r.largestFiles.get(2).getName());
        for (int i = 1; i < r.largestFiles.size(); i++) {
            assertTrue("largestFiles 未按大小降序",
                    r.largestFiles.get(i - 1).length() >= r.largestFiles.get(i).length());
        }
        assertFalse("0 字节文件不应进入 largestFiles",
                names(r.largestFiles).contains("empty.bin"));

        // 一级子目录：只有 sub，递归累计 80 + 20 = 100，2 个文件
        assertEquals(1, r.largestDirectories.size());
        StorageAnalyzer.DirSize sub = r.largestDirectories.get(0);
        assertEquals("sub", sub.dir.getName());
        assertEquals(100L, sub.bytes);
        assertEquals(2L, sub.fileCount);
    }

    @Test
    public void categoryMappingMatchesFileInspectorForAllGroups() throws Exception {
        String[][] samples = {
                {"a.jpg", "图片"}, {"b.JPEG", "图片"}, {"c.heic", "图片"}, {"d.svg", "图片"},
                {"e.mp4", "视频"}, {"f.ts", "视频"}, {"g.mkv", "视频"},
                {"h.flac", "音频"}, {"i.opus", "音频"}, {"j.m4a", "音频"},
                {"k.docx", "文档"}, {"l.yaml", "文档"}, {"m.cpp", "文档"}, {"n.htm", "文档"},
                {"o.7z", "压缩包"}, {"p.tbz2", "压缩包"}, {"q.jar", "压缩包"},
                {"r.apks", "安装包"}, {"s.xapk", "安装包"}, {"t.aab", "安装包"},
                {"u.bin", "其他"}, {"noext", "其他"}, {".jpg", "其他"}, {"v.JPG.bak", "其他"}
        };
        long[] expected = new long[CATEGORY_ORDER.size()];
        for (String[] sample : samples) {
            write(root, sample[0], 1);
            expected[CATEGORY_ORDER.indexOf(sample[1])]++;
        }

        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 10, null, null);
        assertNotNull(r);
        assertEquals((long) samples.length, r.totalBytes);
        assertEquals(samples.length, r.fileCount);
        assertEquals(CATEGORY_ORDER, new ArrayList<String>(r.categoryBytes.keySet()));
        for (int i = 0; i < CATEGORY_ORDER.size(); i++) {
            assertCategory(r, CATEGORY_ORDER.get(i), expected[i]);
        }
        // 图片 4、视频 3、音频 3、文档 4、压缩包 3、安装包 3、其他 4
        assertCategory(r, "图片", 4L);
        assertCategory(r, "视频", 3L);
        assertCategory(r, "音频", 3L);
        assertCategory(r, "文档", 4L);
        assertCategory(r, "压缩包", 3L);
        assertCategory(r, "安装包", 3L);
        assertCategory(r, "其他", 4L);
    }

    @Test
    public void emptyRootAndZeroLengthOnlyFiles() throws Exception {
        StorageAnalyzer.Result empty = StorageAnalyzer.analyze(root, 10, null, null);
        assertNotNull(empty);
        assertEquals(0L, empty.totalBytes);
        assertEquals(0, empty.fileCount);
        assertEquals(0, empty.dirCount);
        assertTrue(empty.largestFiles.isEmpty());
        assertTrue(empty.largestDirectories.isEmpty());
        assertFalse(empty.truncated);
        assertFalse(empty.cancelled);
        assertEquals(CATEGORY_ORDER, new ArrayList<String>(empty.categoryBytes.keySet()));
        for (String key : CATEGORY_ORDER) {
            assertCategory(empty, key, 0L);
        }

        write(root, "zero1.bin", 0);
        write(root, "sub/zero2.txt", 0);
        StorageAnalyzer.Result zeros = StorageAnalyzer.analyze(root, 10, null, null);
        assertNotNull(zeros);
        assertEquals(2, zeros.fileCount);
        assertEquals(1, zeros.dirCount);
        assertEquals(0L, zeros.totalBytes);
        assertTrue("0 字节文件不进入 largestFiles", zeros.largestFiles.isEmpty());
        assertCategory(zeros, "其他", 0L);
        assertCategory(zeros, "文档", 0L);
        assertEquals(1, zeros.largestDirectories.size());
        assertEquals("sub", zeros.largestDirectories.get(0).dir.getName());
        assertEquals(0L, zeros.largestDirectories.get(0).bytes);
        // sub 里的 zero2.txt 虽然 0 字节，仍计入该目录的文件数
        assertEquals(1L, zeros.largestDirectories.get(0).fileCount);
    }

    // ------------------------------------------------------------------
    // 最大文件 / topN / 一级子目录
    // ------------------------------------------------------------------

    @Test
    public void largestFilesSortedLimitedAndZeroLengthExcluded() throws Exception {
        write(root, "f10.bin", 10);
        write(root, "f30.bin", 30);
        write(root, "f20.bin", 20);
        write(root, "f50.bin", 50);
        write(root, "f40.bin", 40);
        write(root, "zero.bin", 0);

        StorageAnalyzer.Result top2 = StorageAnalyzer.analyze(root, 2, null, null);
        assertNotNull(top2);
        assertEquals(Arrays.asList("f50.bin", "f40.bin"), names(top2.largestFiles));
        assertEquals(6, top2.fileCount);
        assertEquals(150L, top2.totalBytes);

        StorageAnalyzer.Result all = StorageAnalyzer.analyze(root, 100, null, null);
        assertNotNull(all);
        assertEquals(Arrays.asList("f50.bin", "f40.bin", "f30.bin", "f20.bin", "f10.bin"),
                names(all.largestFiles));
        assertFalse(names(all.largestFiles).contains("zero.bin"));
    }

    @Test
    public void largestFilesTieBrokenByAbsolutePathAscending() throws Exception {
        write(root, "b_tie.bin", 25);
        write(root, "a_tie.bin", 25);
        write(root, "c_big.bin", 50);

        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 3, null, null);
        assertNotNull(r);
        assertEquals(Arrays.asList("c_big.bin", "a_tie.bin", "b_tie.bin"), names(r.largestFiles));
    }

    @Test
    public void topNClampedBetweenOneAndHundred() throws Exception {
        write(root, "d1/f1.bin", 30);
        write(root, "d2/f2.bin", 20);
        write(root, "d3/f3.bin", 10);
        write(root, "a.bin", 5);
        write(root, "b.bin", 15);

        // topN = 0 → 至少 1
        StorageAnalyzer.Result zero = StorageAnalyzer.analyze(root, 0, null, null);
        assertNotNull(zero);
        assertEquals(1, zero.largestFiles.size());
        // 最大文件是 d1/f1.bin（30 字节）
        assertEquals("f1.bin", zero.largestFiles.get(0).getName());
        assertEquals(1, zero.largestDirectories.size());
        assertEquals("d1", zero.largestDirectories.get(0).dir.getName());

        // topN 为负数同样收敛到 1
        StorageAnalyzer.Result negative = StorageAnalyzer.analyze(root, -7, null, null);
        assertNotNull(negative);
        assertEquals(1, negative.largestFiles.size());
        assertEquals("f1.bin", negative.largestFiles.get(0).getName());
        assertEquals(1, negative.largestDirectories.size());
        assertEquals("d1", negative.largestDirectories.get(0).dir.getName());

        // 上限 100：105 个文件时只保留最大的 100 个，即使传入更大的 topN
        File many = new File(root, "many");
        assertTrue(many.mkdirs());
        for (int i = 1; i <= 105; i++) {
            write(many, "m" + i + ".bin", i);
        }
        StorageAnalyzer.Result capped = StorageAnalyzer.analyze(many, 1000, null, null);
        assertNotNull(capped);
        assertEquals(105, capped.fileCount);
        assertEquals(100, capped.largestFiles.size());
        assertEquals("m105.bin", capped.largestFiles.get(0).getName());
        assertEquals("m6.bin", capped.largestFiles.get(99).getName());
    }

    @Test
    public void largestDirectoriesTopLevelOnlySortedAndLimited() throws Exception {
        write(root, "a/one.bin", 100);
        write(root, "a/two.bin", 50);
        write(root, "a/x/three.bin", 100); // a 合计 250，3 个文件（含 a/x 里的）
        write(root, "b/four.bin", 400);
        write(root, "c/five.bin", 400);
        write(root, "top.bin", 1000);      // root 的直接文件，不属于任何一级子目录
        assertTrue(new File(root, "d").mkdirs()); // 空目录

        StorageAnalyzer.Result top2 = StorageAnalyzer.analyze(root, 2, null, null);
        assertNotNull(top2);
        assertEquals(2, top2.largestDirectories.size());
        // b 与 c 都是 400 字节：按绝对路径升序 b 在前
        assertEquals("b", top2.largestDirectories.get(0).dir.getName());
        assertEquals(400L, top2.largestDirectories.get(0).bytes);
        assertEquals(1L, top2.largestDirectories.get(0).fileCount);
        assertEquals("c", top2.largestDirectories.get(1).dir.getName());
        assertEquals(400L, top2.largestDirectories.get(1).bytes);
        assertEquals(1L, top2.largestDirectories.get(1).fileCount);

        assertEquals(1000L + 400L + 400L + 250L, top2.totalBytes);
        assertEquals(6, top2.fileCount);
        // 子目录：a、a/x、b、c、d（不含 root）
        assertEquals(5, top2.dirCount);

        StorageAnalyzer.Result all = StorageAnalyzer.analyze(root, 10, null, null);
        assertNotNull(all);
        assertEquals(4, all.largestDirectories.size());
        assertEquals("b", all.largestDirectories.get(0).dir.getName());
        assertEquals("c", all.largestDirectories.get(1).dir.getName());
        assertEquals("a", all.largestDirectories.get(2).dir.getName());
        assertEquals(250L, all.largestDirectories.get(2).bytes);
        assertEquals(3L, all.largestDirectories.get(2).fileCount);
        // 空目录也作为 root 的直接子目录列入（0 字节）
        assertEquals("d", all.largestDirectories.get(3).dir.getName());
        assertEquals(0L, all.largestDirectories.get(3).bytes);
        assertEquals(0L, all.largestDirectories.get(3).fileCount);
    }

    // ------------------------------------------------------------------
    // excludeDir
    // ------------------------------------------------------------------

    @Test
    public void excludeDirSkipsWholeSubtree() throws Exception {
        write(root, "keep/a.bin", 100);
        write(root, "keep/b.bin", 50);
        write(root, "skip/c.bin", 300);
        write(root, "skip/nested/d.bin", 200);
        write(root, "skip2/e.bin", 70);

        // 故意传入非规范路径（含 ..），验证按规范路径比较；且 skip2 不能被 skip 前缀误伤。
        File trickyExclude = new File(root, "skip/../skip");
        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 10, trickyExclude, null);
        assertNotNull(r);
        assertEquals(220L, r.totalBytes);
        assertEquals(3, r.fileCount);
        assertEquals(2, r.dirCount); // keep、skip2
        assertCategory(r, "其他", 220L);
        assertEquals(Arrays.asList("a.bin", "e.bin", "b.bin"), names(r.largestFiles));
        assertEquals(2, r.largestDirectories.size());
        assertEquals("keep", r.largestDirectories.get(0).dir.getName());
        assertEquals(150L, r.largestDirectories.get(0).bytes);
        assertEquals(2L, r.largestDirectories.get(0).fileCount);
        assertEquals("skip2", r.largestDirectories.get(1).dir.getName());
        assertEquals(70L, r.largestDirectories.get(1).bytes);
        for (File f : r.largestFiles) {
            assertFalse("排除目录内的文件不应出现: " + f, f.getAbsolutePath().contains("skip" + File.separator));
        }

        // 不存在的 excludeDir 不影响扫描
        StorageAnalyzer.Result noExclude = StorageAnalyzer.analyze(
                root, 10, new File(root, "not-there"), null);
        assertNotNull(noExclude);
        assertEquals(720L, noExclude.totalBytes);
        assertEquals(5, noExclude.fileCount);
        assertEquals(4, noExclude.dirCount); // keep、skip、skip/nested、skip2

        // excludeDir 就是 root：整棵树被跳过，返回空结果（仍非 null）
        StorageAnalyzer.Result allExcluded = StorageAnalyzer.analyze(root, 10, root, null);
        assertNotNull(allExcluded);
        assertEquals(0L, allExcluded.totalBytes);
        assertEquals(0, allExcluded.fileCount);
        assertEquals(0, allExcluded.dirCount);
        assertTrue(allExcluded.largestFiles.isEmpty());
        assertTrue(allExcluded.largestDirectories.isEmpty());
        assertEquals(CATEGORY_ORDER, new ArrayList<String>(allExcluded.categoryBytes.keySet()));
    }

    // ------------------------------------------------------------------
    // 非法 root
    // ------------------------------------------------------------------

    @Test
    public void returnsNullForNullMissingOrFileRoot() throws Exception {
        assertNull(StorageAnalyzer.analyze(null, 10, null, null));
        assertNull(StorageAnalyzer.analyze(new File(root, "missing-dir"), 10, null, null));
        File regular = writeText(root, "plain.txt", "hello");
        assertNull(StorageAnalyzer.analyze(regular, 10, null, null));
    }

    // ------------------------------------------------------------------
    // 取消、进度
    // ------------------------------------------------------------------

    @Test
    public void cancelImmediatelyReturnsPartialResult() throws Exception {
        write(root, "a.bin", 100);
        write(root, "sub/b.bin", 200);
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

        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 10, null, cancelNow);
        assertNotNull(r);
        assertTrue(r.cancelled);
        assertFalse(r.truncated);
        assertEquals(0, r.fileCount);
        assertEquals(0, r.dirCount);
        assertEquals(0L, r.totalBytes);
        assertTrue(r.largestFiles.isEmpty());
        assertTrue(r.largestDirectories.isEmpty());
        assertEquals(7, r.categoryBytes.size());
        assertEquals(CATEGORY_ORDER, new ArrayList<String>(r.categoryBytes.keySet()));
        for (String key : CATEGORY_ORDER) {
            assertCategory(r, key, 0L);
        }
        assertTrue(r.elapsedMs >= 0L);
        // 开始时先报了一次进度，随后在第一次可取消检查处停下
        assertFalse(messages.isEmpty());
        assertEquals("正在分析… 已检查 0 项 · 已统计 0 B", messages.get(0));
    }

    @Test
    public void progressCalledWithThrottleAndFinalCounts() throws Exception {
        for (int i = 0; i < 230; i++) {
            write(root, "f" + i + ".bin", 1);
        }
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

        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 10, null, listener);
        assertNotNull(r);
        assertEquals(230, r.fileCount);
        assertEquals(230L, r.totalBytes);
        assertFalse(r.cancelled);

        // 开始 1 次 + 每 200 项节流 1 次 + 结束 1 次
        assertTrue("进度回调次数过少: " + messages, messages.size() >= 3);
        assertEquals("正在分析… 已检查 0 项 · 已统计 0 B", messages.get(0));
        assertEquals("正在分析… 已检查 230 项 · 已统计 230 B",
                messages.get(messages.size() - 1));

        int previous = -1;
        for (String message : messages) {
            assertTrue(message, message.startsWith("正在分析… 已检查 "));
            assertTrue(message, message.contains(" 项 · 已统计 "));
            int n = checkedCount(message);
            assertTrue("已检查项数应单调不减: " + message, n >= previous);
            previous = n;
        }
        assertEquals(230, previous);
        // 节流点：200 项时应有单独一次进度
        boolean saw200 = false;
        for (String message : messages) {
            if (checkedCount(message) == 200) {
                saw200 = true;
            }
        }
        assertTrue("未在 200 项时触发节流进度: " + messages, saw200);
    }

    @Test
    public void progressAndCancelExceptionsDoNotBreakScan() throws Exception {
        write(root, "a.bin", 10);
        write(root, "sub/b.bin", 20);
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

        StorageAnalyzer.Result r = StorageAnalyzer.analyze(root, 10, null, broken);
        assertNotNull(r);
        assertFalse(r.cancelled);
        assertFalse(r.truncated);
        assertEquals(2, r.fileCount);
        assertEquals(1, r.dirCount);
        assertEquals(30L, r.totalBytes);
        assertEquals(Arrays.asList("b.bin", "a.bin"), names(r.largestFiles));
        assertEquals(1, r.largestDirectories.size());
    }

    // ------------------------------------------------------------------
    // humanSize 与公开常量
    // ------------------------------------------------------------------

    @Test
    public void humanSizeFormatting() {
        assertEquals("0 B", StorageAnalyzer.humanSize(0));
        assertEquals("1 B", StorageAnalyzer.humanSize(1));
        assertEquals("512 B", StorageAnalyzer.humanSize(512));
        assertEquals("1023 B", StorageAnalyzer.humanSize(1023));
        assertEquals("1.0 KB", StorageAnalyzer.humanSize(1024));
        assertEquals("1.5 KB", StorageAnalyzer.humanSize(1536));
        assertEquals("2.5 KB", StorageAnalyzer.humanSize(2560));
        assertEquals("2.0 MB", StorageAnalyzer.humanSize(2L * 1024 * 1024));
        assertEquals("10.0 MB", StorageAnalyzer.humanSize(10L * 1024 * 1024));
        assertEquals("1.00 GB", StorageAnalyzer.humanSize(1024L * 1024 * 1024));
        assertEquals("1.50 GB", StorageAnalyzer.humanSize(1536L * 1024 * 1024));
        // 与 FileInspector.humanSize 一致：负值按 0 处理
        assertEquals("0 B", StorageAnalyzer.humanSize(-1));
        assertEquals("0 B", StorageAnalyzer.humanSize(Long.MIN_VALUE));
    }

    @Test
    public void publicConstantsAndDirSizeContract() {
        assertEquals(120000, StorageAnalyzer.MAX_ENTRIES);
        assertEquals(25000L, StorageAnalyzer.MAX_TIME_MS);

        File dir = new File(root, "sample");
        StorageAnalyzer.DirSize ds = new StorageAnalyzer.DirSize(dir, 1234L, 7L);
        assertEquals(dir, ds.dir);
        assertEquals(1234L, ds.bytes);
        assertEquals(7L, ds.fileCount);

        StorageAnalyzer.Result fresh = new StorageAnalyzer.Result();
        assertNotNull(fresh.categoryBytes);
        assertNotNull(fresh.largestFiles);
        assertNotNull(fresh.largestDirectories);
        assertEquals(CATEGORY_ORDER, new ArrayList<String>(fresh.categoryBytes.keySet()));
    }
}
