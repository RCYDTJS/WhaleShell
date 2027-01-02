package com.DR.RF.main;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/**
 * 0.1.21.2 液态玻璃底部导航容器。
 *
 * <p>一个真正的滑动高光胶囊：点击时缓动滑到目标 tab（带轻微拉伸），
 * 也可以按住底栏左右拖动，胶囊跟手移动并在松手后吸附到最近的 tab。
 * 文字/图标高亮通过 {@link OnHighlightListener} 交给 BottomNavHelper 上色，
 * 0.1.26.0 起点击/松手即通过 {@link OnTabChosenListener} 通知打开对应页面，
 * 让胶囊滑动与新页面的转场动画同时进行，不再等胶囊停稳才切页。</p>
 */
public class LiquidNavContainer extends FrameLayout {

    public interface OnTabChosenListener {
        void onTabChosen(int index);
    }

    public interface OnHighlightListener {
        void onHighlight(int index);
    }

    private static final long SWITCH_DURATION_MS = 270L;
    private static final long RETURN_DURATION_MS = 220L;
    private static final float MAX_STRETCH = 0.18f;

    private View indicator;
    private View[] tabs = new View[0];
    private int activeIndex = 0;
    private int highlightedIndex = -1;
    private OnTabChosenListener chosenListener;
    private OnHighlightListener highlightListener;
    private ValueAnimator animator;
    private boolean prepared;
    private boolean dragging;
    private float touchDownX;
    private float touchDownY;
    private float dragStartCenter;
    private float baseWidth;
    private int touchSlop;

    public LiquidNavContainer(Context context) {
        super(context);
        init(context);
    }

    public LiquidNavContainer(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public LiquidNavContainer(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClipChildren(false);
        setClipToPadding(false);
    }

    /**
     * 绑定指示器与 tab。startIndex 用于「从别的 tab 返回本页」时从旧位置滑回来；
     * 首次进入或从导航点击进入时 startIndex == activeIndex，不会播放入场动画。
     */
    public void attach(View indicatorView, int[] ids, int active, int start,
                       OnHighlightListener highlight, OnTabChosenListener chosen) {
        cancelAnimation();
        this.indicator = indicatorView;
        this.chosenListener = chosen;
        this.highlightListener = highlight;
        this.tabs = new View[ids.length];
        for (int i = 0; i < ids.length; i++) {
            final int index = i;
            View tab = findViewById(ids[i]);
            tabs[i] = tab;
            if (tab != null) {
                tab.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        choose(index);
                    }
                });
            }
        }
        this.activeIndex = clampIndex(active);
        this.highlightedIndex = activeIndex;
        if (highlightListener != null) highlightListener.onHighlight(activeIndex);
        prepared = false;
        final int introStart = start;
        post(new Runnable() {
            @Override
            public void run() {
                if (indicator == null || firstTab() == null || firstTab().getWidth() <= 0) return;
                prepareIndicator();
                if (!prepared) return;
                if (introStart >= 0 && introStart < tabs.length && introStart != activeIndex) {
                    placeAtCenter(tabCenter(introStart), 1f);
                    animateTo(activeIndex, RETURN_DURATION_MS, false);
                } else {
                    placeAtCenter(tabCenter(activeIndex), 1f);
                }
            }
        });
    }

    private void choose(int index) {
        if (index < 0 || index >= tabs.length || dragging) return;
        if (animator != null && animator.isRunning()) return;
        if (index == activeIndex) return;
        setHighlight(index);
        animateTo(index, SWITCH_DURATION_MS, true);
    }

    private void animateTo(final int target, final long duration, final boolean invokeChosen) {
        if (target < 0 || target >= tabs.length) return;
        if (indicator == null || !prepared) {
            activeIndex = target;
            setHighlight(target);
            if (invokeChosen && chosenListener != null) chosenListener.onTabChosen(target);
            return;
        }
        cancelAnimation();
        final float fromCenter = currentVisualCenter();
        final float toCenter = tabCenter(target);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(duration);
        a.setInterpolator(new PathInterpolator(0.22f, 0.9f, 0.28f, 1f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                if (animator != anim) return;
                float t = (Float) anim.getAnimatedValue();
                float center = fromCenter + (toCenter - fromCenter) * t;
                float stretch = 1f + 0.14f * (float) Math.sin(Math.PI * t);
                placeAtCenter(center, stretch);
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                activeIndex = target;
                setHighlight(target);
                placeAtCenter(toCenter, 1f);
            }
        });
        animator = a;
        a.start();
        // 0.1.26.0：先启动新页面，让「胶囊滑动」和「页面交叉淡化」并行，切页更跟手。
        if (invokeChosen && chosenListener != null) chosenListener.onTabChosen(target);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (indicator == null || firstTab() == null || firstTab().getWidth() <= 0) return;
        prepareIndicator();
        if (!prepared) return;
        if (!dragging && (animator == null || !animator.isRunning())) {
            placeAtCenter(tabCenter(activeIndex), 1f);
        }
    }

    private void prepareIndicator() {
        View first = firstTab();
        if (indicator == null || first == null || first.getWidth() <= 0) {
            prepared = false;
            return;
        }
        baseWidth = first.getWidth();
        int height = first.getHeight();
        ViewGroup.LayoutParams lp = indicator.getLayoutParams();
        int widthInt = Math.round(baseWidth);
        if (lp.width != widthInt || lp.height != height) {
            lp.width = widthInt;
            lp.height = height;
            indicator.setLayoutParams(lp);
        }
        indicator.setPivotX(baseWidth / 2f);
        indicator.setPivotY(height / 2f);
        indicator.setVisibility(VISIBLE);
        prepared = true;
    }

    private View firstTab() {
        for (View t : tabs) if (t != null) return t;
        return null;
    }

    private View lastTab() {
        for (int i = tabs.length - 1; i >= 0; i--) if (tabs[i] != null) return tabs[i];
        return null;
    }

    private float tabCenter(int index) {
        View t = tabs[index];
        if (t == null) return getPaddingLeft();
        return getPaddingLeft() + t.getLeft() + t.getWidth() / 2f;
    }

    private float currentVisualCenter() {
        if (indicator == null) return getPaddingLeft();
        return indicator.getTranslationX() + getPaddingLeft() + baseWidth / 2f;
    }

    private float clampCenter(float center, float stretch) {
        View first = firstTab();
        View last = lastTab();
        if (first == null || last == null) return center;
        float leftBound = getPaddingLeft() + first.getLeft();
        float rightBound = getPaddingLeft() + last.getRight();
        float visualWidth = baseWidth * stretch;
        float min = leftBound + visualWidth / 2f;
        float max = rightBound - visualWidth / 2f;
        if (max < min) max = min;
        return Math.max(min, Math.min(center, max));
    }

    private void placeAtCenter(float center, float stretch) {
        if (!prepared || indicator == null || baseWidth <= 0f) return;
        float c = clampCenter(center, stretch);
        indicator.setScaleX(stretch);
        indicator.setTranslationX(c - baseWidth / 2f - getPaddingLeft());
        indicator.setTranslationY(firstTab() == null ? 0f : firstTab().getTop());
    }

    private int nearestIndex(float center) {
        int best = 0;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] == null) continue;
            float d = Math.abs(tabCenter(i) - center);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    private void setHighlight(int index) {
        int clamped = clampIndex(index);
        if (clamped == highlightedIndex) return;
        highlightedIndex = clamped;
        if (highlightListener != null) highlightListener.onHighlight(clamped);
    }

    private int clampIndex(int index) {
        if (tabs.length == 0) return 0;
        return Math.max(0, Math.min(index, tabs.length - 1));
    }

    private void cancelAnimation() {
        if (animator != null) {
            ValueAnimator a = animator;
            animator = null;
            a.cancel();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!isEnabled() || tabs.length == 0 || indicator == null) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchDownX = ev.getX();
            touchDownY = ev.getY();
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - touchDownX;
            float dy = ev.getY() - touchDownY;
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                beginDrag();
                return true;
            }
        }
        return false;
    }

    private void beginDrag() {
        if (!prepared) prepareIndicator();
        if (!prepared) return;
        cancelAnimation();
        dragging = true;
        dragStartCenter = currentVisualCenter();
        setHighlight(activeIndex);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled() || tabs.length == 0 || indicator == null) return false;
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = ev.getX();
                touchDownY = ev.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    float dx = ev.getX() - touchDownX;
                    float dy = ev.getY() - touchDownY;
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) beginDrag();
                }
                if (dragging) {
                    float dx = ev.getX() - touchDownX;
                    float stretch = 1f + Math.min(MAX_STRETCH,
                            Math.abs(dx) / Math.max(1f, baseWidth) * 0.16f);
                    placeAtCenter(dragStartCenter + dx, stretch);
                    setHighlight(nearestIndex(currentVisualCenter()));
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    int target = highlightedIndex;
                    animateTo(target, target == activeIndex ? RETURN_DURATION_MS : SWITCH_DURATION_MS,
                            target != activeIndex);
                } else {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    dragging = false;
                    cancelAnimation();
                    setHighlight(activeIndex);
                    placeAtCenter(tabCenter(activeIndex), 1f);
                }
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimation();
        dragging = false;
        super.onDetachedFromWindow();
    }
}
