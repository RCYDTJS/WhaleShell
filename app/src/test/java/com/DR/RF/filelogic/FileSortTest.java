package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** 文件列表排序与隐藏文件过滤的纯 JVM 测试。 */
public class FileSortTest {

    private File root;
    private File dirAlpha;
    private File dirBeta;
    private File dirHidden;
    private File aTxt;
    private File bTxt;
    private File cZip;
    private File noExt;
    private File hiddenFile;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-file-sort-").toFile();
        dirAlpha = mkdir("Alpha");
        dirBeta = mkdir("beta");
        dirHidden = mkdir(".hiddenDir");
        aTxt = file("a.txt", 10, 1000);
        bTxt = file("B.TXT", 5, 2000);
        cZip = file("c.zip", 20, 3000);
        noExt = file("noext", 15, 500);
        hiddenFile = file(".secret", 1, 4000);
    }

    private File mkdir(String name) {
        File f = new File(root, name);
        assertTrue(f.mkdirs());
        return f;
    }

    private File file(String name, int size, long mtime) throws IOException {
        File f = new File(root, name);
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) 7);
        Files.write(f.toPath(), data);
        assertTrue(f.setLastModified(mtime));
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

    private List<String> names(List<File> files) {
        List<String> out = new ArrayList<String>();
        for (File f : files) {
            out.add(f.getName());
        }
        return out;
    }

    @Test
    public void filtersHiddenEntriesUnlessRequested() {
        List<File> all = new ArrayList<File>(Arrays.asList(dirAlpha, dirBeta, dirHidden, aTxt, bTxt, cZip, noExt, hiddenFile));
        assertEquals(Arrays.asList("Alpha", "beta", "a.txt", "B.TXT", "c.zip", "noext"),
                names(FileSort.filterHidden(all, false)));
        assertEquals(8, FileSort.filterHidden(all, true).size());
        assertTrue(FileSort.isHiddenName(".nomedia"));
        assertFalse(FileSort.isHiddenName("nomedia"));
        assertFalse(FileSort.isHiddenName(null));
    }

    @Test
    public void directoriesAlwaysComeFirstAndNameIsCaseInsensitive() {
        List<File> all = new ArrayList<File>(Arrays.asList(cZip, dirBeta, aTxt, dirAlpha, bTxt, noExt, dirHidden));
        List<String> asc = names(FileSort.sorted(FileSort.filterHidden(all, false), FileSort.BY_NAME, true));
        assertEquals(Arrays.asList("Alpha", "beta", "a.txt", "B.TXT", "c.zip", "noext"), asc);

        List<String> desc = names(FileSort.sorted(FileSort.filterHidden(all, false), FileSort.BY_NAME, false));
        // 文件夹仍在最前（组内按名称倒序），文件按名称倒序
        assertEquals(Arrays.asList("beta", "Alpha", "noext", "c.zip", "B.TXT", "a.txt"), desc);
    }

    @Test
    public void sortsFilesBySizeTimeAndType() {
        List<File> files = new ArrayList<File>(Arrays.asList(cZip, aTxt, bTxt, noExt, dirBeta, dirAlpha));
        List<String> bySize = names(FileSort.sorted(files, FileSort.BY_SIZE, true));
        assertEquals(Arrays.asList("Alpha", "beta", "B.TXT", "a.txt", "noext", "c.zip"), bySize);

        List<String> bySizeDesc = names(FileSort.sorted(files, FileSort.BY_SIZE, false));
        assertEquals(Arrays.asList("beta", "Alpha", "c.zip", "noext", "a.txt", "B.TXT"), bySizeDesc);

        List<String> byTime = names(FileSort.sorted(files, FileSort.BY_TIME, true));
        assertEquals(Arrays.asList("Alpha", "beta", "noext", "a.txt", "B.TXT", "c.zip"), byTime);

        // 类型：txt 在前（a.txt、B.TXT），zip 次之，无扩展名最后
        List<String> byType = names(FileSort.sorted(files, FileSort.BY_TYPE, true));
        assertEquals(Arrays.asList("Alpha", "beta", "a.txt", "B.TXT", "c.zip", "noext"), byType);
    }

    @Test
    public void unknownSortKeyFallsBackToName() {
        assertTrue(FileSort.isValidKey(FileSort.BY_TYPE));
        assertFalse(FileSort.isValidKey("bogus"));
        assertEquals(FileSort.BY_NAME, FileSort.normalizeKey("bogus"));
        List<File> files = new ArrayList<File>(Arrays.asList(bTxt, aTxt));
        assertEquals(Arrays.asList("a.txt", "B.TXT"), names(FileSort.sorted(files, "bogus", true)));
    }

    @Test
    public void extensionHandling() {
        assertEquals("txt", FileSort.extension("a.TXT"));
        assertEquals("gz", FileSort.extension("archive.tar.gz"));
        assertEquals("", FileSort.extension("noext"));
        assertEquals("", FileSort.extension(".hidden"));
        assertEquals("", FileSort.extension(null));
    }

    @Test
    public void sortedDoesNotModifyInputList() {
        List<File> input = new ArrayList<File>(Arrays.asList(cZip, aTxt, bTxt));
        List<File> copy = new ArrayList<File>(input);
        FileSort.sorted(input, FileSort.BY_SIZE, true);
        assertEquals(copy, input);
    }
}
