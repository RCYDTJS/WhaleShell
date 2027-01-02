package com.DR.RF.filelogic;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

/** 0.1.26.4 提取 APK 的纯 JVM 测试（真实文件读写，不依赖 Android）。 */
public class ApkExtractorTest {

    private File root;
    private File outDir;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-apk-extractor-").toFile();
        outDir = new File(root, "WhaleShell/apks");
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

    private File write(String rel, byte[] data) throws IOException {
        File f = new File(root, rel);
        if (!f.getParentFile().exists() && !f.getParentFile().mkdirs()) {
            throw new IOException("mkdirs failed: " + f.getParentFile());
        }
        Files.write(f.toPath(), data);
        return f;
    }

    @Test
    public void safeBaseName_normalizesSpacesAndInvalidChars() {
        assertEquals("WhaleShell_Managet_0.1.26.4",
                ApkExtractor.safeBaseName("WhaleShell Managet", "0.1.26.4", "com.DR.RF"));
        assertEquals("A_B_C_1.0", ApkExtractor.safeBaseName(" A/B:C ", "1.0", "pkg"));
        assertEquals("my.pkg", ApkExtractor.safeBaseName("   ", "", "my.pkg"));
        assertEquals("app", ApkExtractor.safeBaseName(null, null, null));
        assertEquals("app", ApkExtractor.safeBaseName("...", "", "p"));
        assertTrue(ApkExtractor.safeBaseName("x", "1", "p").length() <= 80);
    }

    @Test
    public void outputDir_isUnderExternalRoot() {
        File ext = new File(root, "storage");
        assertEquals(new File(ext, "WhaleShell/apks").getAbsolutePath(),
                ApkExtractor.outputDir(ext).getAbsolutePath());
    }

    @Test
    public void extract_copiesExactBytesAndCreatesDirectory() throws IOException {
        byte[] data = "PK\u0003\u0004fake-apk-content".getBytes(StandardCharsets.UTF_8);
        File src = write("data/app/base.apk", data);
        ApkExtractor.Result r = ApkExtractor.extract(src, null, outDir,
                "Demo App", "1.2.3", "com.example.demo");
        assertTrue(r.error, r.ok);
        assertTrue(outDir.isDirectory());
        File dest = new File(r.directory, "Demo_App_1.2.3.apk");
        assertEquals(dest.getAbsolutePath(), r.path);
        assertEquals(data.length, r.bytes);
        assertArrayEquals(data, Files.readAllBytes(dest.toPath()));
        assertEquals(0, r.splitCount);
        assertEquals(0, r.splitFailures);
        // 不留下 .part 临时文件
        assertEquals(1, outDir.listFiles().length);
    }

    @Test
    public void extract_sameNameTwice_doesNotOverwriteAndAddsSuffix() throws IOException {
        File src1 = write("a.apk", "FIRST".getBytes(StandardCharsets.UTF_8));
        File src2 = write("b.apk", "SECOND".getBytes(StandardCharsets.UTF_8));
        ApkExtractor.Result r1 = ApkExtractor.extract(src1, null, outDir, "Demo", "1.0", "p");
        ApkExtractor.Result r2 = ApkExtractor.extract(src2, null, outDir, "Demo", "1.0", "p");
        assertTrue(r1.ok);
        assertTrue(r2.ok);
        assertEquals("Demo_1.0.apk", new File(r1.path).getName());
        assertEquals("Demo_1.0 (2).apk", new File(r2.path).getName());
        assertEquals("FIRST", new String(Files.readAllBytes(new File(r1.path).toPath()), StandardCharsets.UTF_8));
        assertEquals("SECOND", new String(Files.readAllBytes(new File(r2.path).toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void extract_copiesSplitsBesideBase() throws IOException {
        File base = write("base.apk", "BASE".getBytes(StandardCharsets.UTF_8));
        File split = write("split_config.arm64_v8a.apk", "SPLIT".getBytes(StandardCharsets.UTF_8));
        ApkExtractor.Result r = ApkExtractor.extract(base, new File[]{split}, outDir,
                "Demo", "2.0", "p");
        assertTrue(r.error, r.ok);
        assertEquals(1, r.splitCount);
        assertEquals(0, r.splitFailures);
        File splitOut = new File(outDir, "Demo_2.0.split.1.apk");
        assertTrue(splitOut.isFile());
        assertEquals("SPLIT", new String(Files.readAllBytes(splitOut.toPath()), StandardCharsets.UTF_8));
        assertTrue(new File(r.path).isFile());
    }

    @Test
    public void extract_missingOrDirectorySourceFailsWithoutFiles() throws IOException {
        ApkExtractor.Result missing = ApkExtractor.extract(new File(root, "nope.apk"), null, outDir,
                "Demo", "1.0", "p");
        assertFalse(missing.ok);
        assertTrue(missing.error.length() > 0);
        File dirAsApk = new File(root, "dir.apk");
        assertTrue(dirAsApk.mkdirs());
        ApkExtractor.Result notFile = ApkExtractor.extract(dirAsApk, null, outDir, "Demo", "1.0", "p");
        assertFalse(notFile.ok);
        assertFalse(outDir.exists() && outDir.listFiles() != null && outDir.listFiles().length > 0);
    }

    @Test
    public void extract_outputPathIsAFileFails() throws IOException {
        File src = write("base.apk", "BASE".getBytes(StandardCharsets.UTF_8));
        File notDir = write("blocked", "x".getBytes(StandardCharsets.UTF_8));
        ApkExtractor.Result r = ApkExtractor.extract(src, null, notDir, "Demo", "1.0", "p");
        assertFalse(r.ok);
        assertTrue(r.error.contains("APK 输出路径不是文件夹"));
    }
}
