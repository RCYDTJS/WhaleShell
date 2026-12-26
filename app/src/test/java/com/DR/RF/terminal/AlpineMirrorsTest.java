package com.DR.RF.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 0.1.19.0 Alpine 镜像选择与 repositories 生成（纯 JVM，不联网）。 */
public class AlpineMirrorsTest {

    @Test
    public void unknownIdsFallBackToAliyun() {
        assertEquals("aliyun", AlpineMirrors.normalize(null));
        assertEquals("aliyun", AlpineMirrors.normalize(""));
        assertEquals("aliyun", AlpineMirrors.normalize("not-a-mirror"));
        assertEquals("tuna", AlpineMirrors.normalize(" TUNA "));
    }

    @Test
    public void idsAndNamesAreCompleteAndUnique() {
        String[] ids = AlpineMirrors.ids();
        String[] names = AlpineMirrors.names();
        assertTrue(ids.length >= 4);
        assertEquals(ids.length, names.length);
        assertEquals(AlpineMirrors.DEFAULT_ID, ids[0]);
        for (int i = 0; i < ids.length; i++) {
            assertFalse(ids[i].isEmpty());
            assertFalse(names[i].isEmpty());
            assertTrue(AlpineMirrors.baseUrl(ids[i]).startsWith("https://"));
            for (int j = i + 1; j < ids.length; j++) {
                assertFalse(ids[i].equals(ids[j]));
            }
        }
        assertEquals("aliyun", AlpineMirrors.normalize(AlpineMirrors.DEFAULT_ID));
        assertEquals(AlpineMirrors.nameOf("aliyun"), AlpineMirrors.names()[0]);
        assertEquals(AlpineMirrors.nameOf("bogus"), AlpineMirrors.names()[0]);
    }

    @Test
    public void mirrorBasesPointAtExpectedHosts() {
        assertTrue(AlpineMirrors.baseUrl("tuna").contains("mirrors.tuna.tsinghua.edu.cn"));
        assertTrue(AlpineMirrors.baseUrl("aliyun").contains("mirrors.aliyun.com"));
        assertTrue(AlpineMirrors.baseUrl("ustc").contains("mirrors.ustc.edu.cn"));
        assertTrue(AlpineMirrors.baseUrl("official").contains("dl-cdn.alpinelinux.org"));
        assertFalse(AlpineMirrors.baseUrl("aliyun").endsWith("/"));
    }

    @Test
    public void branchParsingHandlesVersionsAndFallbacks() {
        assertEquals("v3.20", AlpineMirrors.branchFromVersion("3.20.3"));
        assertEquals("v3.21", AlpineMirrors.branchFromVersion("3.21"));
        assertEquals("v3.21", AlpineMirrors.branchFromVersion(" 3.21.0_rc1 "));
        assertEquals("v3.20", AlpineMirrors.branchFromVersion(""));
        assertEquals("v3.20", AlpineMirrors.branchFromVersion(null));
        assertEquals("v3.20", AlpineMirrors.branchFromVersion("3"));
    }

    @Test
    public void reposContentHasMainAndCommunityUnderSelectedMirror() {
        String tuna = AlpineMirrors.reposContent("v3.20", "tuna");
        assertEquals("https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/main\n"
                + "https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/community\n", tuna);
        String aliyun = AlpineMirrors.reposContent("v3.21", "aliyun");
        assertTrue(aliyun.contains("https://mirrors.aliyun.com/alpine/v3.21/main"));
        assertTrue(aliyun.contains("https://mirrors.aliyun.com/alpine/v3.21/community"));
        assertFalse(aliyun.contains("tuna"));
    }

    @Test
    public void writeReposUsesReleaseVersionAndOverwritesOnSwitch() throws Exception {
        File root = Files.createTempDirectory("whale-mirror-").toFile();
        try {
            File etc = new File(root, "etc");
            assertTrue(etc.mkdirs());
            FileOutputStream out = new FileOutputStream(new File(etc, "alpine-release"));
            out.write("3.21.2\n".getBytes(StandardCharsets.UTF_8));
            out.close();

            assertTrue(AlpineMirrors.writeRepos(root, "aliyun"));
            File repos = new File(root, "etc/apk/repositories");
            String first = new String(Files.readAllBytes(repos.toPath()), StandardCharsets.UTF_8);
            assertTrue(first.contains("mirrors.aliyun.com/alpine/v3.21/main"));
            assertFalse(first.contains("tuna"));

            assertTrue(AlpineMirrors.writeRepos(root, "ustc"));
            String second = new String(Files.readAllBytes(repos.toPath()), StandardCharsets.UTF_8);
            assertTrue(second.contains("mirrors.ustc.edu.cn/alpine/v3.21/main"));
            assertFalse(second.contains("aliyun"));
        } finally {
            AlpineRuntime.deleteRecursively(root);
        }
    }

    @Test
    public void writeReposFallsBackToV320WhenReleaseMissing() throws Exception {
        File root = Files.createTempDirectory("whale-mirror-").toFile();
        try {
            assertTrue(AlpineMirrors.writeRepos(root, "official"));
            String repos = new String(Files.readAllBytes(new File(root, "etc/apk/repositories").toPath()),
                    StandardCharsets.UTF_8);
            assertTrue(repos.contains("dl-cdn.alpinelinux.org/alpine/v3.20/main"));
        } finally {
            AlpineRuntime.deleteRecursively(root);
        }
    }

    @Test
    public void writeReposWithNullRootIsFalse() {
        assertFalse(AlpineMirrors.writeRepos(null, "tuna"));
    }
}
