package com.DR.RF.main;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 版本号比较的纯逻辑测试：大小写 v、不同段数、非数字后缀。
 */
public class VersionCompareTest {

    @Test
    public void comparesVersions() {
        assertTrue(MainActivity.compareVersions("V0.1.4.1", "0.1.4.1") == 0);
        assertTrue(MainActivity.compareVersions("v0.1.4.2", "0.1.4.1") > 0);
        assertTrue(MainActivity.compareVersions("0.1.4.0", "V0.1.4.1") < 0);
        assertTrue(MainActivity.compareVersions("0.1.10", "0.1.9") > 0);
        assertTrue(MainActivity.compareVersions("1.0", "1.0.0") == 0);
    }

    @Test
    public void normalizesOddVersions() {
        assertEquals("0.1.4.1", MainActivity.normalizeVersion(" V0.1.4.1 "));
        assertEquals("0.1.4.1", MainActivity.normalizeVersion("vv0.1.4.1"));
        assertEquals("0", MainActivity.normalizeVersion("abc"));
        assertEquals("1.2", MainActivity.normalizeVersion("1.2-beta"));
    }
}
