package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 图片工具里的纯逻辑测试：扩展名识别、大小格式化。
 */
public class WhaleToolsTest {

    @Test
    public void recognizesImageNames() {
        assertTrue(WhaleTools.isImageName("IMG_001.JPG"));
        assertTrue(WhaleTools.isImageName("photo.jpeg"));
        assertTrue(WhaleTools.isImageName("a.png"));
        assertTrue(WhaleTools.isImageName("b.webp"));
        assertTrue(WhaleTools.isImageName("c.HEIC"));
        assertFalse(WhaleTools.isImageName("note.txt"));
        assertFalse(WhaleTools.isImageName("noext"));
        assertFalse(WhaleTools.isImageName("trailing."));
        assertFalse(WhaleTools.isImageName(null));
    }

    @Test
    public void formatsHumanSize() {
        assertEquals("512B", WhaleTools.humanSize(512));
        assertEquals("2.0KB", WhaleTools.humanSize(2048));
        assertEquals("2.5MB", WhaleTools.humanSize((long) (2.5 * 1024 * 1024)));
    }
}
