package com.DR.RF.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 版本号比较的纯逻辑测试：大小写 v、不同段数、非数字后缀。
 */
public class VersionCompareTest {

    @Test
    public void comparesVersions() {
        assertTrue(UpdateChecker.compareVersions("V0.1.4.1", "0.1.4.1") == 0);
        assertTrue(UpdateChecker.compareVersions("v0.1.4.2", "0.1.4.1") > 0);
        assertTrue(UpdateChecker.compareVersions("0.1.4.0", "V0.1.4.1") < 0);
        assertTrue(UpdateChecker.compareVersions("0.1.10", "0.1.9") > 0);
        assertTrue(UpdateChecker.compareVersions("1.0", "1.0.0") == 0);
    }

    @Test
    public void normalizesOddVersions() {
        assertEquals("0.1.4.1", UpdateChecker.normalizeVersion(" V0.1.4.1 "));
        assertEquals("0.1.4.1", UpdateChecker.normalizeVersion("vv0.1.4.1"));
        assertEquals("0", UpdateChecker.normalizeVersion("abc"));
        assertEquals("1.2", UpdateChecker.normalizeVersion("1.2-beta"));
    }
}
