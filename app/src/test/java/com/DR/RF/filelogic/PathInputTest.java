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
 * PathInput 的纯 JVM 单元测试：用临时目录模拟手机存储布局。
 * 覆盖：绝对路径、~、相对路径、/sdcard 等别名、file://、引号、反斜杠、
 * 文件定位到所在目录、路径不存在 / 是文件 / 非法输入。
 */
public class PathInputTest {

    private File tempRoot;
    private File home;
    private File current;
    private File study;
    private File sub;
    private File note;
    private File spaced;

    @Before
    public void setUp() throws IOException {
        tempRoot = Files.createTempDirectory("ws-path-input-").toFile();
        home = new File(tempRoot, "home");
        current = new File(home, "Download");
        study = new File(home, "Study");
        sub = new File(current, "sub");
        assertTrue(sub.mkdirs());
        assertTrue(study.mkdirs());
        note = new File(current, "a.txt");
        Files.write(note.toPath(), "hello".getBytes(StandardCharsets.UTF_8));
        spaced = new File(study, "My Notes.txt");
        Files.write(spaced.toPath(), "spaced".getBytes(StandardCharsets.UTF_8));
    }

    @After
    public void tearDown() throws IOException {
        if (tempRoot != null && tempRoot.exists()) {
            try (java.util.stream.Stream<Path> walk = Files.walk(tempRoot.toPath())) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    private static File canon(File f) throws IOException {
        return f.getCanonicalFile();
    }

    @Test
    public void resolvesAbsoluteDirectory() throws Exception {
        PathInput.BrowseResult r = PathInput.resolveDirectory(sub.getAbsolutePath(), current, home);
        assertTrue(r.message, r.isOk());
        assertEquals(canon(sub), r.directory);
        assertSame(PathInput.Error.NONE, r.error);
        assertFalse(r.isFileTarget());
    }

    @Test
    public void supportsTildeHomeAndSubfolders() throws Exception {
        PathInput.BrowseResult homeResult = PathInput.resolveDirectory("~", current, home);
        assertTrue(homeResult.message, homeResult.isOk());
        assertEquals(canon(home), homeResult.directory);

        PathInput.BrowseResult studyResult = PathInput.resolveDirectory("~/Study", current, home);
        assertTrue(studyResult.message, studyResult.isOk());
        assertEquals(canon(study), studyResult.directory);

        // 反斜杠写法（~\\Download）与两端引号也应正确展开
        PathInput.BrowseResult slash = PathInput.resolveDirectory("~\\Study", current, home);
        assertTrue(slash.message, slash.isOk());
        assertEquals(canon(study), slash.directory);

        PathInput.BrowseResult quoted = PathInput.resolveDirectory("  \"~/Study\"  ", current, home);
        assertTrue(quoted.message, quoted.isOk());
        assertEquals(canon(study), quoted.directory);

        PathInput.BrowseResult chineseQuoted = PathInput.resolveDirectory("\u201C~/Study\u201D", current, home);
        assertTrue(chineseQuoted.message, chineseQuoted.isOk());
        assertEquals(canon(study), chineseQuoted.directory);
    }

    @Test
    public void resolvesRelativePathsAgainstCurrentDirectory() throws Exception {
        PathInput.BrowseResult here = PathInput.resolveDirectory("sub", current, home);
        assertTrue(here.message, here.isOk());
        assertEquals(canon(sub), here.directory);

        PathInput.BrowseResult parent = PathInput.resolveDirectory("../Study", current, home);
        assertTrue(parent.message, parent.isOk());
        assertEquals(canon(study), parent.directory);

        PathInput.BrowseResult dotted = PathInput.resolveDirectory("./sub/../sub", current, home);
        assertTrue(dotted.message, dotted.isOk());
        assertEquals(canon(sub), dotted.directory);
    }

    @Test
    public void mapsCommonSdcardAliases() throws Exception {
        PathInput.BrowseResult r1 = PathInput.resolveDirectory("/sdcard/Study", current, home);
        assertTrue(r1.message, r1.isOk());
        assertEquals(canon(study), r1.directory);

        PathInput.BrowseResult r2 = PathInput.resolveDirectory("/mnt/sdcard", current, home);
        assertTrue(r2.message, r2.isOk());
        assertEquals(canon(home), r2.directory);

        PathInput.BrowseResult r3 = PathInput.resolveDirectory("/storage/self/primary/Download/sub", current, home);
        assertTrue(r3.message, r3.isOk());
        assertEquals(canon(sub), r3.directory);

        // 只是前缀相似、并非该别名的目录不应被误映射
        PathInput.Resolution notAlias = PathInput.resolve("/sdcard2/foo", current, home);
        assertTrue(notAlias.isOk());
        assertEquals(new File("/sdcard2/foo").getAbsolutePath(), notAlias.file.getPath());
    }

    @Test
    public void filePathNavigatesToItsParentFolder() throws Exception {
        PathInput.BrowseResult byAbsolute = PathInput.resolveForBrowse(note.getAbsolutePath(), current, home);
        assertTrue(byAbsolute.message, byAbsolute.isOk());
        assertTrue(byAbsolute.isFileTarget());
        assertEquals(canon(note), canon(byAbsolute.target));
        assertEquals(canon(current), byAbsolute.directory);

        // 相对路径同样可以定位文件所在目录
        PathInput.BrowseResult byRelative = PathInput.resolveForBrowse("a.txt", current, home);
        assertTrue(byRelative.message, byRelative.isOk());
        assertTrue(byRelative.isFileTarget());
        assertEquals(canon(current), byRelative.directory);
    }

    @Test
    public void directoryOnlyRejectsFile() throws Exception {
        PathInput.BrowseResult r = PathInput.resolveDirectory(note.getAbsolutePath(), current, home);
        assertFalse(r.isOk());
        assertSame(PathInput.Error.NOT_DIRECTORY, r.error);
        assertTrue(r.message.contains("不是文件夹"));
        assertNull(r.directory);
    }

    @Test
    public void missingPathReportsNotFound() {
        File missing = new File(home, "NoSuchFolder");
        PathInput.BrowseResult r = PathInput.resolveForBrowse(missing.getAbsolutePath(), current, home);
        assertFalse(r.isOk());
        assertSame(PathInput.Error.NOT_FOUND, r.error);
        assertTrue(r.message.contains("找不到"));
        assertTrue(r.message.contains(missing.getAbsolutePath()));

        PathInput.BrowseResult d = PathInput.resolveDirectory(missing.getAbsolutePath(), current, home);
        assertSame(PathInput.Error.NOT_FOUND, d.error);
    }

    @Test
    public void emptyInputIsRejected() {
        for (String raw : new String[]{null, "", "   "}) {
            PathInput.Resolution r = PathInput.resolve(raw, current, home);
            assertSame(PathInput.Error.EMPTY, r.error);
            assertNotNull(r.message);
            assertNull(r.file);
        }
    }

    @Test
    public void rejectsUrlsAndContentUris() {
        for (String raw : new String[]{
                "https://example.com/file.zip",
                "http://example.com/a/b",
                "content://com.android.externalstorage.documents/tree/primary%3ADownload",
                "ftp://example.com/a"}) {
            PathInput.Resolution r = PathInput.resolve(raw, current, home);
            assertSame(raw, PathInput.Error.UNSUPPORTED_SCHEME, r.error);
            assertTrue(r.message.contains("文件夹路径"));
        }
    }

    @Test
    public void rejectsTildeUserSyntaxAndNul() {
        assertSame(PathInput.Error.INVALID, PathInput.resolve("~root/Download", current, home).error);
        assertSame(PathInput.Error.INVALID, PathInput.resolve("/storage/emulated/0/\0bad", current, home).error);
    }

    @Test
    public void acceptsFileUriWithEscapedSpaces() throws Exception {
        String uri = spaced.toURI().toString();
        PathInput.BrowseResult r = PathInput.resolveForBrowse(uri, current, home);
        assertTrue(r.message, r.isOk());
        assertTrue(r.isFileTarget());
        assertEquals(canon(spaced), canon(r.target));
        assertEquals(canon(study), r.directory);
    }

    @Test
    public void resolveDoesNotRequireExistenceAndDoesNotCreate() throws Exception {
        File future = new File(home, "NewFolder/inside");
        PathInput.Resolution r = PathInput.resolve("NewFolder/inside", home, home);
        assertTrue(r.isOk());
        assertEquals(canon(future), r.file.getAbsoluteFile());
        assertFalse("resolve 只解析路径，不应创建目录", future.exists());
        assertFalse(new File(home, "NewFolder").exists());
    }
}
