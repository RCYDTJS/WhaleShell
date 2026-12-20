package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 0.1.18.0：AI 回复「选择部分复制」的选区切片逻辑（JVM 单元测试）。
 */
public class ReplyCopyTest {

    @Test
    public void returnsExactSelection() {
        String text = "第一行\n第二行 abc\n第三行";
        assertEquals("第二行 abc", ReplyCopy.selectedSlice(text, 4, 11));
    }

    @Test
    public void preservesWhitespaceAndNewlinesInSelection() {
        String text = "  a\nb  \nc";
        assertEquals("  a\nb ", ReplyCopy.selectedSlice(text, 0, 6));
    }

    @Test
    public void swapsReversedRange() {
        String text = "abcdef";
        assertEquals("bcd", ReplyCopy.selectedSlice(text, 4, 1));
    }

    @Test
    public void clampsOutOfRangeSelection() {
        assertEquals("abcdef", ReplyCopy.selectedSlice("abcdef", -5, 999));
        assertEquals("ef", ReplyCopy.selectedSlice("abcdef", 4, 999));
        assertEquals("ab", ReplyCopy.selectedSlice("abcdef", -5, 2));
    }

    @Test
    public void emptyOrCollapsedSelectionReturnsNull() {
        assertNull(ReplyCopy.selectedSlice("abcdef", 3, 3));
        assertNull(ReplyCopy.selectedSlice("abcdef", 9, 9));
        assertNull(ReplyCopy.selectedSlice("abcdef", 8, 999));
    }

    @Test
    public void nullOrEmptyTextReturnsNull() {
        assertNull(ReplyCopy.selectedSlice(null, 0, 2));
        assertNull(ReplyCopy.selectedSlice("", 0, 1));
    }

    @Test
    public void fullSelectionEqualsOriginal() {
        String text = "完整回复\n包含 emoji 🐋 和 English";
        assertEquals(text, ReplyCopy.selectedSlice(text, 0, text.length()));
    }

    @Test
    public void clipLabelsDifferForWholeAndPartial() {
        assertEquals("Whale AI 回复", ReplyCopy.clipLabel("x", true));
        assertEquals("Whale AI 回复（节选）", ReplyCopy.clipLabel("x", false));
    }
}
