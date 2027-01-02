package com.DR.RF.main;

import android.app.Activity;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.terminal.TerminalActivity;
import com.DR.RF.whale.WhaleActivity;

/**
 * 底部导航（文件 / Whale / 终端）的公共逻辑。
 *
 * <p>0.1.21.2 起改为「液态玻璃滑动胶囊」：view_bottom_nav.xml 的根容器是
 * {@link LiquidNavContainer}，负责指示器的缓动、跟手拖动与吸附；本类负责
 * 配色、选中态上色、把滑动结果翻译成启动对应 Activity。
 * 三个页面仍是独立 Activity，用 FLAG_ACTIVITY_REORDER_TO_FRONT 复用已有实例。</p>
 */
public final class BottomNavHelper {

    private static final int DARK_ACCENT = 0xFF49B6FF;
    private static final int DARK_MUTED = 0xFF8FA6BF;
    private static final int[] IDS = {R.id.file_scan, R.id.DeepSeek_AI, R.id.Linux_container};

    /** 上一次高亮的 tab 下标（跨 Activity 记住，返回时胶囊从旧 tab 滑回当前 tab）。 */
    private static int sLastIndex = -1;

    private BottomNavHelper() {
    }

    /**
     * @param nav           包含 file_scan / DeepSeek_AI / Linux_container 三个条目的导航容器
     * @param currentItemId 当前页面对应的条目 id（R.id.file_scan 等）
     * @param dark          终端页等深色底使用深色配色
     */
    public static void setup(final Activity activity, View nav, final int currentItemId, final boolean dark) {
        if (nav == null || activity == null) {
            return;
        }
        final int currentIndex = indexOf(currentItemId);
        if (currentIndex < 0) return;

        nav.setBackgroundResource(dark ? R.drawable.bg_bottom_nav_dark : R.drawable.bg_bottom_nav_glass);
        nav.setElevation(dp(activity, 10));

        final int accent = dark ? DARK_ACCENT : ContextCompat.getColor(activity, R.color.nav_tab_accent);
        final int muted = dark ? DARK_MUTED : ContextCompat.getColor(activity, R.color.nav_tab_muted);
        final int tabBg = dark ? R.drawable.bg_nav_tab_dark : R.drawable.bg_nav_tab;

        final View[] items = new View[IDS.length];
        for (int i = 0; i < IDS.length; i++) {
            View item = nav.findViewById(IDS[i]);
            items[i] = item;
            if (item != null) {
                // 选中胶囊现在由 nav_liquid_indicator 绘制；tab 自身只保留按压水波，不再显示静态选中底。
                item.setSelected(false);
                item.setBackgroundResource(tabBg);
            }
        }

        final LiquidNavContainer.OnHighlightListener highlight =
                new LiquidNavContainer.OnHighlightListener() {
                    @Override
                    public void onHighlight(int index) {
                        for (int i = 0; i < items.length; i++) {
                            if (items[i] == null) continue;
                            boolean selected = i == index;
                            items[i].setSelected(false);
                            applyTabColors(items[i], selected ? accent : muted, selected);
                        }
                    }
                };
        highlight.onHighlight(currentIndex);

        int startIndex = currentIndex;
        if (sLastIndex >= 0 && sLastIndex < IDS.length) startIndex = sLastIndex;
        sLastIndex = currentIndex;

        if (nav instanceof LiquidNavContainer) {
            LiquidNavContainer liquid = (LiquidNavContainer) nav;
            liquid.attach(nav.findViewById(R.id.nav_liquid_indicator), IDS, currentIndex, startIndex,
                    highlight, new LiquidNavContainer.OnTabChosenListener() {
                        @Override
                        public void onTabChosen(int index) {
                            if (index >= 0 && index < IDS.length) open(activity, IDS[index]);
                        }
                    });
        } else {
            // 兼容旧布局的兜底：静态选中 + 点击立即跳转。
            for (int i = 0; i < IDS.length; i++) {
                final int index = i;
                final View item = items[i];
                if (item == null) continue;
                item.setSelected(index == currentIndex);
                applyTabColors(item, index == currentIndex ? accent : muted, index == currentIndex);
                item.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (index == currentIndex) return;
                        open(activity, IDS[index]);
                    }
                });
            }
        }
    }

    private static void open(Activity activity, int targetItemId) {
        int index = indexOf(targetItemId);
        if (index >= 0) sLastIndex = index;
        Class<?> target = null;
        if (targetItemId == R.id.file_scan) {
            target = MainActivity.class;
        } else if (targetItemId == R.id.DeepSeek_AI) {
            target = WhaleActivity.class;
        } else if (targetItemId == R.id.Linux_container) {
            target = TerminalActivity.class;
        }
        if (target != null) {
            Intent intent = new Intent(activity, target);
            intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            activity.startActivity(intent);
            // 0.1.26.0：底部切页不走左右滑动，改为「轻上浮 + 交叉淡化」，和滑动胶囊呼应。
            activity.overridePendingTransition(R.anim.ws_tab_enter, R.anim.ws_tab_exit);
        }
    }

    private static int indexOf(int itemId) {
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i] == itemId) return i;
        }
        return -1;
    }

    private static void applyTabColors(View item, int color, boolean selected) {
        if (item instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) item;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof ImageView) {
                    ((ImageView) child).setColorFilter(color, PorterDuff.Mode.SRC_IN);
                } else if (child instanceof TextView) {
                    TextView label = (TextView) child;
                    label.setTextColor(color);
                    label.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
                }
            }
        }
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
