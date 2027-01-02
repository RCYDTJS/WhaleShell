package com.DR.RF.ui;

import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.ListView;

/**
 * 0.1.26.0 轻量过渡动画：只做「淡入 + 小幅上浮」，不改变布局和交互语义。
 * 列表只给首屏可见的前几行做错峰入场，避免长列表一次动画过多导致掉帧。
 */
public final class Motion {

    /** 最多给前几行做错峰入场（超出的行直接显示）。 */
    public static final int MAX_STAGGER_ROWS = 10;
    /** 相邻两行的入场间隔。 */
    public static final long STAGGER_STEP_MS = 26L;
    /** 单行入场时长。 */
    public static final long ENTER_DURATION_MS = 240L;

    private Motion() {
    }

    /** 返回本次需要做错峰入场的可见行数（0..MAX_STAGGER_ROWS）。 */
    public static int visibleRowsToAnimate(int childCount) {
        if (childCount <= 0) {
            return 0;
        }
        return Math.min(childCount, MAX_STAGGER_ROWS);
    }

    /** 第 rowIndex 行的入场开始延迟（毫秒）；非法下标按 0 处理。 */
    public static long startDelayMs(int rowIndex) {
        if (rowIndex <= 0) {
            return 0L;
        }
        return rowIndex * STAGGER_STEP_MS;
    }

    /**
     * 列表错峰入场：等下一帧布局完成后再抓当前可见行，逐行淡入并上浮 16dp。
     * 只作用于当前屏幕上的前 {@link #MAX_STAGGER_ROWS} 行，滚动复用的行不受影响。
     */
    public static void staggerList(final ListView listView) {
        if (listView == null || listView.getVisibility() != View.VISIBLE) {
            return;
        }
        final float lift = 16f * listView.getResources().getDisplayMetrics().density;
        listView.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                listView.getViewTreeObserver().removeOnPreDrawListener(this);
                if (listView.getVisibility() != View.VISIBLE) {
                    return true;
                }
                int rows = visibleRowsToAnimate(listView.getChildCount());
                for (int i = 0; i < rows; i++) {
                    final View row = listView.getChildAt(i);
                    if (row == null) {
                        continue;
                    }
                    row.animate().cancel();
                    row.setAlpha(0f);
                    row.setTranslationY(lift);
                    row.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setStartDelay(startDelayMs(i))
                            .setDuration(ENTER_DURATION_MS)
                            .setInterpolator(new DecelerateInterpolator(1.8f))
                            .start();
                }
                return true;
            }
        });
    }
}
