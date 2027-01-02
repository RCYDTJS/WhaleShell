package com.DR.RF.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 0.1.26.0 列表错峰入场调度：纯 JVM 测试（不依赖真机 View）。 */
public class MotionTest {

    @Test
    public void emptyOrNegativeChildCountAnimatesNothing() {
        assertEquals(0, Motion.visibleRowsToAnimate(0));
        assertEquals(0, Motion.visibleRowsToAnimate(-1));
        assertEquals(0, Motion.visibleRowsToAnimate(-100));
    }

    @Test
    public void onlyFirstTenVisibleRowsAreStaggered() {
        assertEquals(1, Motion.visibleRowsToAnimate(1));
        assertEquals(5, Motion.visibleRowsToAnimate(5));
        assertEquals(Motion.MAX_STAGGER_ROWS, Motion.visibleRowsToAnimate(10));
        assertEquals(10, Motion.visibleRowsToAnimate(11));
        assertEquals(10, Motion.visibleRowsToAnimate(5000));
    }

    @Test
    public void rowDelaysAreZeroBasedAndMonotonic() {
        assertEquals(0L, Motion.startDelayMs(0));
        assertEquals(0L, Motion.startDelayMs(-3));
        assertEquals(Motion.STAGGER_STEP_MS, Motion.startDelayMs(1));
        assertEquals(2 * Motion.STAGGER_STEP_MS, Motion.startDelayMs(2));
        long previous = -1L;
        for (int i = 0; i < Motion.MAX_STAGGER_ROWS; i++) {
            long delay = Motion.startDelayMs(i);
            assertTrue("delay should increase with row index", delay > previous);
            previous = delay;
        }
    }

    @Test
    public void timingStaysShortAndTotalStaggerUnderHalfSecond() {
        assertTrue(Motion.ENTER_DURATION_MS >= 180L && Motion.ENTER_DURATION_MS <= 350L);
        assertTrue(Motion.STAGGER_STEP_MS >= 15L && Motion.STAGGER_STEP_MS <= 40L);
        long lastRowFinish = Motion.startDelayMs(Motion.MAX_STAGGER_ROWS - 1)
                + Motion.ENTER_DURATION_MS;
        assertTrue("last row should finish well under 0.6s", lastRowFinish < 600L);
    }
}
