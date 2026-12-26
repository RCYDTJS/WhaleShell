package com.DR.RF.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 0.1.19.0 Alpine 一键工具目录（git/curl/python3/vim/unzip/p7zip/tmux）纯逻辑测试。 */
public class AlpineToolboxTest {

    @Test
    public void catalogHasSevenExpectedTools() {
        AlpineToolbox.Tool[] tools = AlpineToolbox.tools();
        assertEquals(7, tools.length);
        assertArrayEquals(new String[]{"git", "curl", "python3", "vim", "unzip", "p7zip", "tmux"},
                AlpineToolbox.ids());
        for (AlpineToolbox.Tool t : tools) {
            assertNotNull(t.id);
            assertFalse(t.id.isEmpty());
            assertFalse(t.name.isEmpty());
            assertFalse(t.packages.isEmpty());
            assertFalse(t.summary.isEmpty());
        }
    }

    @Test
    public void idsAndPackagesAreUnique() {
        Set<String> ids = new HashSet<>();
        Set<String> packages = new HashSet<>();
        for (AlpineToolbox.Tool t : AlpineToolbox.tools()) {
            assertTrue("duplicate id " + t.id, ids.add(t.id));
            for (String p : t.packages.split(" ")) {
                assertFalse(p.isEmpty());
                assertTrue("duplicate package " + p, packages.add(p));
            }
        }
    }

    @Test
    public void byIdFindsToolOrNull() {
        AlpineToolbox.Tool git = AlpineToolbox.byId("git");
        assertNotNull(git);
        assertEquals("git", git.packages);
        assertNotNull(AlpineToolbox.byId("p7zip"));
        assertEquals("p7zip", AlpineToolbox.byId("p7zip").packages);
        assertNull(AlpineToolbox.byId("nope"));
        assertNull(AlpineToolbox.byId(null));
    }

    @Test
    public void packagesForUsesCatalogOrderAndDeduplicates() {
        assertEquals("python3 py3-pip", AlpineToolbox.packagesFor(Arrays.asList("python3")));
        assertEquals("git curl python3 py3-pip",
                AlpineToolbox.packagesFor(Arrays.asList("python3", "curl", "git", "curl")));
        assertEquals("", AlpineToolbox.packagesFor(new ArrayList<String>()));
        assertEquals("", AlpineToolbox.packagesFor(Arrays.asList("unknown")));
        assertEquals("", AlpineToolbox.packagesFor(null));
    }

    @Test
    public void installCommandBuildsApkAddLine() {
        assertEquals("apk add --no-cache git curl",
                AlpineToolbox.installCommand(Arrays.asList("git", "curl")));
        assertEquals("apk add --no-cache p7zip", AlpineToolbox.installCommand(Arrays.asList("p7zip")));
        assertEquals("", AlpineToolbox.installCommand(Arrays.asList("bogus")));
        assertEquals("", AlpineToolbox.installCommand(null));
    }

    @Test
    public void installAllCoversEveryPackage() {
        String cmd = AlpineToolbox.allInstallCommand();
        assertEquals("apk add --no-cache git curl python3 py3-pip vim unzip p7zip tmux", cmd);
        for (AlpineToolbox.Tool t : AlpineToolbox.tools()) {
            for (String p : t.packages.split(" ")) {
                assertTrue(cmd.contains(" " + p));
            }
        }
        assertEquals("apk update", AlpineToolbox.updateCommand());
    }

    @Test
    public void checkCommandDetectsInstalledBinaries() {
        assertEquals("command -v git >/dev/null",
                AlpineToolbox.checkCommand(Arrays.asList("git")));
        String py = AlpineToolbox.checkCommand(Arrays.asList("python3"));
        assertTrue(py.contains("python3"));
        assertFalse(py.contains("7z"));
        String seven = AlpineToolbox.checkCommand(Arrays.asList("p7zip"));
        assertTrue(seven.contains("7z"));
        String multiple = AlpineToolbox.checkCommand(Arrays.asList("vim", "curl"));
        assertEquals("command -v curl >/dev/null && command -v vim >/dev/null",
                multiple);
        assertEquals("", AlpineToolbox.checkCommand(new ArrayList<String>()));
    }
}
