package com.DR.RF.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 0.1.19.0 手机存储挂载模式（rw / ro / off）的纯逻辑测试；不触碰 Android Context。 */
public class AlpineStorageTest {

    @Test
    public void normalizeModeDefaultsToRwAndAcceptsOnlyKnownValues() {
        assertEquals("rw", AlpineStorage.normalizeMode(null));
        assertEquals("rw", AlpineStorage.normalizeMode(""));
        assertEquals("rw", AlpineStorage.normalizeMode("whatever"));
        assertEquals("rw", AlpineStorage.normalizeMode("rw"));
        assertEquals("ro", AlpineStorage.normalizeMode("ro"));
        assertEquals("ro", AlpineStorage.normalizeMode(" RO "));
        assertEquals("off", AlpineStorage.normalizeMode("OFF"));
        assertEquals("rw", AlpineStorage.normalizeMode("readonly"));
        assertEquals("rw", AlpineStorage.normalizeMode("none"));
    }

    @Test
    public void mountedAndReadOnlyFlags() {
        assertTrue(AlpineStorage.isMounted("rw"));
        assertTrue(AlpineStorage.isMounted("ro"));
        assertFalse(AlpineStorage.isMounted("off"));
        assertTrue(AlpineStorage.isMounted(null));
        assertFalse(AlpineStorage.isReadOnly("rw"));
        assertTrue(AlpineStorage.isReadOnly("ro"));
        assertFalse(AlpineStorage.isReadOnly("off"));
        assertFalse(AlpineStorage.isReadOnly(null));
    }

    @Test
    public void shortLabelsForSettingsList() {
        assertEquals("读写", AlpineStorage.shortLabel("rw"));
        assertEquals("只读", AlpineStorage.shortLabel("ro"));
        assertEquals("关闭", AlpineStorage.shortLabel("off"));
        assertEquals("读写", AlpineStorage.shortLabel(null));
        assertEquals("只读", AlpineStorage.shortLabel("RO"));
        assertEquals("关闭", AlpineStorage.shortLabel(" OFF "));
    }

    @Test
    public void describeTextsExplainModes() {
        assertTrue(AlpineStorage.describe("rw").contains("读写"));
        assertTrue(AlpineStorage.describe("ro").contains("只读"));
        assertTrue(AlpineStorage.describe("ro").contains("Landlock"));
        assertTrue(AlpineStorage.describe("off").contains("不挂载"));
        assertTrue(AlpineStorage.describe("off").contains("系统 Shell"));
        assertTrue(AlpineStorage.describe(null).contains("读写"));
    }

    @Test
    public void externalRootIsPrimarySharedStorage() {
        assertEquals(new java.io.File("/storage/emulated/0"), AlpineStorage.getExternalRoot());
        assertEquals("0", AlpineStorage.getExternalRoot().getName());
        assertEquals("emulated", AlpineStorage.getExternalRoot().getParentFile().getName());
    }

    @Test
    public void prefKeyAndModeConstantsAreStable() {
        assertEquals("alpine_sdcard_mode", AlpineStorage.PREF_KEY);
        assertEquals("rw", AlpineStorage.MODE_RW);
        assertEquals("ro", AlpineStorage.MODE_RO);
        assertEquals("off", AlpineStorage.MODE_OFF);
        assertEquals("/mnt/sdcard", AlpinePathRouter.GUEST_ROOT);
    }

    @Test
    public void modeRoundTripsThroughNormalization() {
        for (String m : new String[]{"rw", "ro", "off"}) {
            assertEquals(m, AlpineStorage.normalizeMode(AlpineStorage.normalizeMode(m)));
        }
    }
}
