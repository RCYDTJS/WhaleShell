package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FileSearchEngine 的纯 JVM 单元测试：用临时目录造文件树，不依赖 Android。
 */
public class FileSearchEngineTest {

    private File tempRoot;

    @Before
    public void setUp() throws IOException {
        tempRoot = Files.createTempDirectory("ws-file-search-").toFile();
    }

    @After
    public void tearDown() throws IOException {
        if (tempRoot == null || !tempRoot.exists()) {
            return;
        }
        try (java.util.stream.Stream<Path> walk = Files.walk(tempRoot.toPath())) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 尽力清理
                }
            });
        }
    }

    // ===================== 测试辅助 =====================

    private static File newDir(File parent, String name) {
        File dir = new File(parent, name);
        assertTrue("创建目录失败：" + dir, dir.mkdirs());
        return dir;
    }

    private static File newFile(File parent, String name) throws IOException {
        File f = new File(parent, name);
        File p = f.getParentFile();
        if (p != null && !p.exists()) {
            assertTrue("创建父目录失败：" + p, p.mkdirs());
        }
        assertTrue("创建文件失败：" + f, f.createNewFile());
        return f;
    }

    private static FileSearchEngine.Outcome search(File root, String query, int maxResults,
                                                   FileSearchEngine.CancelSignal cancel,
                                                   FileSearchEngine.ProgressListener listener) {
        return FileSearchEngine.search(Collections.singletonList(root), query, maxResults, cancel, listener);
    }

    private static Set<String> absolutePaths(List<File> files) {
        Set<String> set = new HashSet<String>();
        for (File f : files) {
            set.add(f.getAbsolutePath());
        }
        return set;
    }

    // ===================== 1. 递归匹配、大小写不敏感、文件与文件夹 =====================

    @Test
    public void recursiveMatchIsCaseInsensitiveAndReturnsFilesAndFolders() throws IOException {
        File root = newDir(tempRoot, "root");
        newDir(root, "docs");
        newDir(root, "docs/Notes");
        newFile(root, "docs/Notes/REPORT_draft.txt");
        newFile(root, "docs/final-report-2026.md");
        newFile(root, "other/readme.md");
        newFile(root, "Report.TXT");
        newDir(root, "Reports");

        FileSearchEngine.Outcome outcome = search(root, "report", FileSearchEngine.DEFAULT_MAX_RESULTS, null, null);

        assertFalse(outcome.cancelled);
        assertFalse(outcome.truncated);
        assertEquals("应匹配 3 个文件 + 1 个文件夹", 4, outcome.matches.size());
        Set<String> paths = absolutePaths(outcome.matches);
        assertTrue(paths.contains(new File(root, "Report.TXT").getAbsolutePath()));
        assertTrue(paths.contains(new File(root, "docs/final-report-2026.md").getAbsolutePath()));
        assertTrue(paths.contains(new File(root, "docs/Notes/REPORT_draft.txt").getAbsolutePath()));
        assertTrue(paths.contains(new File(root, "Reports").getAbsolutePath()));
        assertFalse(paths.contains(new File(root, "other/readme.md").getAbsolutePath()));
        // 扫描条目：root 下 4 项 + docs 下 2 项 + other 下 1 项 + Notes 下 1 项 = 8（roots 自身不计）
        assertEquals(8, outcome.scanned);

        // 关键字大小写混合 + 前后空白：结果一致
        FileSearchEngine.Outcome mixed = search(root, "  RePoRt  ", FileSearchEngine.DEFAULT_MAX_RESULTS, null, null);
        assertEquals(4, mixed.matches.size());
        assertEquals(paths, absolutePaths(mixed.matches));
    }

    // ===================== 2. 中文名称匹配 =====================

    @Test
    public void matchesChineseNames() throws IOException {
        File root = newDir(tempRoot, "root");
        newDir(root, "项目资料");
        newFile(root, "项目资料/学习笔记.txt");
        newFile(root, "项目资料/报告.docx");
        newFile(root, "other/说明.txt");

        FileSearchEngine.Outcome byCategory = search(root, "项目", 500, null, null);
        assertEquals(1, byCategory.matches.size());
        assertEquals(new File(root, "项目资料").getAbsolutePath(),
                byCategory.matches.get(0).getAbsolutePath());

        FileSearchEngine.Outcome byReport = search(root, "报告", 500, null, null);
        assertEquals(1, byReport.matches.size());
        assertEquals(new File(root, "项目资料/报告.docx").getAbsolutePath(),
                byReport.matches.get(0).getAbsolutePath());

        FileSearchEngine.Outcome byNote = search(root, "学习", 500, null, null);
        assertEquals(1, byNote.matches.size());
        assertEquals(new File(root, "项目资料/学习笔记.txt").getAbsolutePath(),
                byNote.matches.get(0).getAbsolutePath());

        FileSearchEngine.Outcome byOther = search(root, "说明", 500, null, null);
        assertEquals(1, byOther.matches.size());
        assertEquals(new File(root, "other/说明.txt").getAbsolutePath(),
                byOther.matches.get(0).getAbsolutePath());
    }

    // ===================== 3. 空 query / 不存在 / 非目录 root =====================

    @Test
    public void emptyQueryReturnsImmediatelyWithoutScanning() throws IOException {
        File root = newDir(tempRoot, "root");
        newFile(root, "alpha.txt");
        newFile(root, "alphabet.txt");
        final AtomicInteger progressCalls = new AtomicInteger();
        final AtomicInteger cancelChecks = new AtomicInteger();

        FileSearchEngine.ProgressListener listener = new FileSearchEngine.ProgressListener() {
            @Override
            public void onProgress(int scanned, int matched, String currentPath) {
                progressCalls.incrementAndGet();
            }
        };
        FileSearchEngine.CancelSignal cancel = new FileSearchEngine.CancelSignal() {
            @Override
            public boolean isCancelled() {
                cancelChecks.incrementAndGet();
                return false;
            }
        };

        for (String q : new String[]{"", "   ", "\t\n", null}) {
            FileSearchEngine.Outcome outcome = search(root, q, 500, cancel, listener);
            assertNotNull(outcome.matches);
            assertTrue("空关键字不应返回结果", outcome.matches.isEmpty());
            assertEquals(0, outcome.scanned);
            assertFalse(outcome.cancelled);
            assertFalse(outcome.truncated);
        }
        assertEquals("空关键字不应回调进度", 0, progressCalls.get());
        assertEquals("空关键字不应开始扫描（也不检查取消）", 0, cancelChecks.get());
        assertTrue(FileSearchEngine.DEFAULT_MAX_RESULTS == 500);
    }

    @Test
    public void missingOrNonDirectoryRootsDoNotCrash() throws IOException {
        File root = newDir(tempRoot, "root");
        File ok = newFile(root, "ok.txt");
        File missing = new File(tempRoot, "does-not-exist");
        File fileAsRoot = new File(tempRoot, "ok-root.txt");
        assertTrue(fileAsRoot.createNewFile());

        FileSearchEngine.Outcome outcome = FileSearchEngine.search(
                Arrays.asList(null, missing, fileAsRoot, root), "ok", 500, null, null);
        assertFalse(outcome.cancelled);
        assertEquals(1, outcome.matches.size());
        assertEquals(ok.getAbsolutePath(), outcome.matches.get(0).getAbsolutePath());
        // 文件型 root 自身不参与匹配，也不算扫描条目
        assertEquals(1, outcome.scanned);

        // roots 为 null / 空列表：安全返回空结果
        FileSearchEngine.Outcome nullRoots = FileSearchEngine.search(null, "ok", 500, null, null);
        assertTrue(nullRoots.matches.isEmpty());
        assertEquals(0, nullRoots.scanned);
        FileSearchEngine.Outcome emptyRoots = FileSearchEngine.search(
                Collections.<File>emptyList(), "ok", 500, null, null);
        assertTrue(emptyRoots.matches.isEmpty());
        assertEquals(0, emptyRoots.scanned);

        // 只有不存在的 root：空结果，不崩
        FileSearchEngine.Outcome onlyMissing = FileSearchEngine.search(
                Collections.singletonList(missing), "ok", 500, null, null);
        assertTrue(onlyMissing.matches.isEmpty());
        assertEquals(0, onlyMissing.scanned);
        assertFalse(onlyMissing.cancelled);
    }

    // ===================== 4. maxResults 截断 =====================

    @Test
    public void maxResultsTruncatesAndStopsImmediately() throws IOException {
        File root = newDir(tempRoot, "root");
        for (int i = 0; i < 12; i++) {
            newFile(root, String.format("match-%02d.txt", i));
        }
        newFile(root, "other.txt");
        // 共 13 个条目（12 匹配 + 1 不匹配）

        FileSearchEngine.Outcome cut = search(root, "match", 5, null, null);
        assertTrue("达到上限应标记 truncated", cut.truncated);
        assertFalse(cut.cancelled);
        assertEquals(5, cut.matches.size());
        assertEquals("达到上限后应立即停止，不再扫描后续条目", 5, cut.scanned);
        for (File f : cut.matches) {
            assertTrue(f.getName().startsWith("match-"));
        }

        FileSearchEngine.Outcome exact = search(root, "match", 12, null, null);
        assertTrue("恰好达到上限也按规格标记 truncated", exact.truncated);
        assertEquals(12, exact.matches.size());
        assertEquals(12, exact.scanned);

        FileSearchEngine.Outcome all = search(root, "match", 50, null, null);
        assertFalse(all.truncated);
        assertEquals(12, all.matches.size());
        assertEquals(13, all.scanned);

        // maxResults <= 0 时退回默认上限 500：12 条全部返回，不截断
        FileSearchEngine.Outcome fallback = search(root, "match", 0, null, null);
        assertFalse(fallback.truncated);
        assertEquals(12, fallback.matches.size());
        assertEquals(13, fallback.scanned);
    }

    @Test
    public void defaultMaxResultsCapsAtFiveHundred() throws IOException {
        File root = newDir(tempRoot, "root");
        int total = FileSearchEngine.DEFAULT_MAX_RESULTS + 7; // 507 个匹配文件
        for (int i = 0; i < total; i++) {
            newFile(root, String.format("bulk_%03d.txt", i));
        }

        FileSearchEngine.Outcome outcome = search(root, "bulk", FileSearchEngine.DEFAULT_MAX_RESULTS, null, null);

        assertTrue("超过 500 条应标记 truncated", outcome.truncated);
        assertFalse(outcome.cancelled);
        assertEquals(FileSearchEngine.DEFAULT_MAX_RESULTS, outcome.matches.size());
        assertEquals("达到 500 条后应立即停止", FileSearchEngine.DEFAULT_MAX_RESULTS, outcome.scanned);
        for (File f : outcome.matches) {
            assertTrue("结果应都是匹配项：" + f.getName(), f.getName().contains("bulk"));
        }
    }

    // ===================== 5. 取消：收到第一次进度后取消 =====================

    @Test
    public void cancelOnFirstProgressStopsQuicklyAndKeepsPartialResults() throws IOException {
        File root = newDir(tempRoot, "root");
        int fileCount = 0;
        for (int d = 0; d < 10; d++) {
            File dir = newDir(root, String.format("item_dir_%d", d));
            for (int i = 0; i < 50; i++) {
                newFile(dir, String.format("item_%02d.txt", i));
                fileCount++;
            }
        }
        final int totalEntries = fileCount + 10; // 510

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicInteger progressCalls = new AtomicInteger();
        FileSearchEngine.CancelSignal cancel = new FileSearchEngine.CancelSignal() {
            @Override
            public boolean isCancelled() {
                return cancelled.get();
            }
        };
        FileSearchEngine.ProgressListener listener = new FileSearchEngine.ProgressListener() {
            @Override
            public void onProgress(int scanned, int matched, String currentPath) {
                progressCalls.incrementAndGet();
                // 收到第一次进度就要求取消
                cancelled.set(true);
            }
        };

        long begin = System.currentTimeMillis();
        FileSearchEngine.Outcome outcome = search(root, "item", 500, cancel, listener);
        long wallMs = System.currentTimeMillis() - begin;

        assertTrue("收到第一次进度后取消，应标记 cancelled", outcome.cancelled);
        assertTrue("应至少回调过一次进度", progressCalls.get() >= 1);
        assertTrue("应保留已经找到的部分结果", outcome.matches.size() >= 1);
        assertTrue("取消后不应扫描完全部条目，实际 scanned=" + outcome.scanned,
                outcome.scanned < totalEntries);
        assertTrue("取消后匹配数应小于总文件数", outcome.matches.size() < fileCount);
        assertTrue("匹配数不应超过已扫描数", outcome.matches.size() <= outcome.scanned);
        assertTrue("取消应很快结束，实际耗时 " + wallMs + "ms", wallMs < 3000);
        assertTrue("Outcome.elapsedMs 应为非负", outcome.elapsedMs >= 0);
        // 首个被扫描的条目（item_dir_0）匹配，因此取消时至少已找到它
        assertEquals(new File(root, "item_dir_0").getAbsolutePath(),
                outcome.matches.get(0).getAbsolutePath());
    }

    @Test
    public void alreadyCancelledSignalReturnsEmptyCancelledOutcome() throws IOException {
        File root = newDir(tempRoot, "root");
        newFile(root, "alpha.txt");
        final AtomicInteger progressCalls = new AtomicInteger();
        FileSearchEngine.CancelSignal cancel = new FileSearchEngine.CancelSignal() {
            @Override
            public boolean isCancelled() {
                return true;
            }
        };
        FileSearchEngine.ProgressListener listener = new FileSearchEngine.ProgressListener() {
            @Override
            public void onProgress(int scanned, int matched, String currentPath) {
                progressCalls.incrementAndGet();
            }
        };

        FileSearchEngine.Outcome outcome = search(root, "alpha", 500, cancel, listener);
        assertTrue(outcome.cancelled);
        assertTrue(outcome.matches.isEmpty());
        assertEquals(0, outcome.scanned);
        assertEquals(0, progressCalls.get());
    }

    // ===================== 6. 根目录自身不匹配；嵌套同名目录/文件都返回 =====================

    @Test
    public void rootItselfIsNotMatchedButChildrenAre() throws IOException {
        File root = newDir(tempRoot, "match-root");
        newFile(root, "match-file.txt");
        newDir(root, "match-dir");
        newFile(root, "match-dir/match-nested.txt");
        newFile(root, "match-dir/other.txt");

        FileSearchEngine.Outcome outcome = search(root, "match", 500, null, null);
        Set<String> paths = absolutePaths(outcome.matches);
        assertEquals(3, outcome.matches.size());
        assertFalse("根目录自身不应参与匹配", paths.contains(root.getAbsolutePath()));
        assertTrue(paths.contains(new File(root, "match-file.txt").getAbsolutePath()));
        assertTrue(paths.contains(new File(root, "match-dir").getAbsolutePath()));
        assertTrue(paths.contains(new File(root, "match-dir/match-nested.txt").getAbsolutePath()));
        assertFalse(paths.contains(new File(root, "match-dir/other.txt").getAbsolutePath()));
        // root 下 2 项 + match-dir 下 2 项 = 4
        assertEquals(4, outcome.scanned);
    }

    @Test
    public void nestedDirectoriesWithSameNameAreAllReturned() throws IOException {
        File root = newDir(tempRoot, "root");
        newDir(root, "a/match");
        newDir(root, "b/match");
        newFile(root, "a/match/note.txt");
        newFile(root, "b/match/note.txt");

        FileSearchEngine.Outcome dirs = search(root, "match", 500, null, null);
        assertEquals(2, dirs.matches.size());
        Set<String> dirPaths = absolutePaths(dirs.matches);
        assertTrue(dirPaths.contains(new File(root, "a/match").getAbsolutePath()));
        assertTrue(dirPaths.contains(new File(root, "b/match").getAbsolutePath()));

        FileSearchEngine.Outcome files = search(root, "note", 500, null, null);
        assertEquals(2, files.matches.size());
        Set<String> filePaths = absolutePaths(files.matches);
        assertTrue(filePaths.contains(new File(root, "a/match/note.txt").getAbsolutePath()));
        assertTrue(filePaths.contains(new File(root, "b/match/note.txt").getAbsolutePath()));
    }

    // ===================== 7. 多根目录 + 重复根目录 =====================

    @Test
    public void multipleRootsWorkAndDuplicateRootsAreScannedOnce() throws IOException {
        File rootA = newDir(tempRoot, "rootA");
        File rootB = newDir(tempRoot, "rootB");
        File a1 = newFile(rootA, "same-a.txt");
        newFile(rootA, "other.txt");
        File b1 = newFile(rootB, "same-b.txt");

        FileSearchEngine.Outcome outcome = FileSearchEngine.search(
                Arrays.asList(rootA, rootB, rootA), "same", 500, null, null);

        assertEquals(2, outcome.matches.size());
        Set<String> paths = absolutePaths(outcome.matches);
        assertTrue(paths.contains(a1.getAbsolutePath()));
        assertTrue(paths.contains(b1.getAbsolutePath()));
        assertEquals("重复的 root 不应被扫描两次", 3, outcome.scanned);
        assertFalse(outcome.cancelled);
        assertFalse(outcome.truncated);
    }

    // ===================== 8. 进度节流 + 最终进度 =====================

    @Test
    public void progressIsThrottledAndFinalCountsAreReported() throws IOException {
        File root = newDir(tempRoot, "root");
        int total = 130;
        for (int i = 0; i < total; i++) {
            newFile(root, String.format("prog_%03d.txt", i));
        }
        final List<Integer> scannedHistory = new ArrayList<Integer>();
        final List<Integer> matchedHistory = new ArrayList<Integer>();
        final List<String> pathHistory = new ArrayList<String>();
        FileSearchEngine.ProgressListener listener = new FileSearchEngine.ProgressListener() {
            @Override
            public void onProgress(int scanned, int matched, String currentPath) {
                scannedHistory.add(scanned);
                matchedHistory.add(matched);
                pathHistory.add(currentPath);
            }
        };

        FileSearchEngine.Outcome outcome = search(root, "prog", 500, null, listener);

        assertEquals(total, outcome.matches.size());
        assertEquals(total, outcome.scanned);
        assertFalse(outcome.truncated);
        assertFalse(outcome.cancelled);

        int calls = scannedHistory.size();
        // 首项 1 次 + 约每 50 项/100ms 一次；远小于逐项回调的 130 次
        assertTrue("130 项不应逐项回调，实际回调 " + calls + " 次", calls >= 2 && calls <= 40);
        assertEquals("第一次回调应发生在首项扫描后", Integer.valueOf(1), scannedHistory.get(0));
        assertEquals("最后一次回调应报告最终扫描数", Integer.valueOf(total),
                scannedHistory.get(calls - 1));
        assertEquals("最后一次回调应报告最终匹配数", Integer.valueOf(total),
                matchedHistory.get(calls - 1));
        for (int i = 1; i < calls; i++) {
            assertTrue("进度应单调不减", scannedHistory.get(i) >= scannedHistory.get(i - 1));
            assertTrue("匹配数应单调不减", matchedHistory.get(i) >= matchedHistory.get(i - 1));
        }
        for (String path : pathHistory) {
            assertNotNull("currentPath 不应为 null", path);
            assertFalse("currentPath 不应为空", path.isEmpty());
        }
    }

    // ===================== 9. 符号链接环不会死循环（系统不支持创建链接时跳过） =====================

    @Test(timeout = 15000)
    public void symlinkLoopDoesNotHang() throws IOException {
        File root = newDir(tempRoot, "root");
        File sub = newDir(root, "sub");
        newFile(root, "note-root.txt");
        newFile(sub, "note-sub.txt");
        boolean linked = true;
        try {
            Files.createSymbolicLink(new File(sub, "back-to-root").toPath(), root.toPath());
            Files.createSymbolicLink(new File(sub, "loop-to-root").toPath(), root.toPath());
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            linked = false;
        }
        Assume.assumeTrue("当前环境无法创建符号链接，跳过符号链接环测试", linked);

        FileSearchEngine.Outcome outcome = search(root, "note", 500, null, null);
        assertFalse(outcome.cancelled);
        assertFalse(outcome.truncated);
        assertEquals(2, outcome.matches.size());
        Set<String> paths = absolutePaths(outcome.matches);
        assertTrue(paths.contains(new File(root, "note-root.txt").getAbsolutePath()));
        assertTrue(paths.contains(new File(sub, "note-sub.txt").getAbsolutePath()));
        // 正常应只扫描 root 下 2 项 + sub 下 4 项（其中 2 个链接回 root 的目录不展开）；给一点余量
        assertTrue("成环时扫描数应保持有限，实际 " + outcome.scanned, outcome.scanned <= 10);
    }

    // ===================== 10. listener / cancel 为 null 也安全 =====================

    @Test
    public void nullListenerAndCancelAreSafe() throws IOException {
        File root = newDir(tempRoot, "root");
        newFile(root, "hello.txt");
        FileSearchEngine.Outcome outcome = search(root, "hello", 500, null, null);
        assertEquals(1, outcome.matches.size());
        assertEquals(1, outcome.scanned);
        assertFalse(outcome.cancelled);
        assertFalse(outcome.truncated);
    }
}
