package com.DR.RF.main;

import android.app.Activity;
import android.content.Intent;
import android.graphics.PorterDuff;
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
 * 0.1.15 起改为自绘悬浮胶囊导航（view_bottom_nav.xml），三个页面仍是独立 Activity，
 * 用 FLAG_ACTIVITY_REORDER_TO_FRONT 复用已存在的实例，避免重复创建。
 */
public final class BottomNavHelper {

    private static final int DARK_ACCENT = 0xFF49B6FF;
    private static final int DARK_MUTED = 0xFF8FA6BF;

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
        nav.setBackgroundResource(dark ? R.drawable.bg_bottom_nav_dark : R.drawable.bg_bottom_nav_glass);
        nav.setElevation(dp(activity, 10));

        final int[] ids = {R.id.file_scan, R.id.DeepSeek_AI, R.id.Linux_container};
        final int accent = dark ? DARK_ACCENT : ContextCompat.getColor(activity, R.color.nav_tab_accent);
        final int muted = dark ? DARK_MUTED : ContextCompat.getColor(activity, R.color.nav_tab_muted);
        final int tabBg = dark ? R.drawable.bg_nav_tab_dark : R.drawable.bg_nav_tab;

        for (final int id : ids) {
            final View item = nav.findViewById(id);
            if (item == null) {
                continue;
            }
            final boolean selected = id == currentItemId;
            item.setSelected(selected);
            item.setBackgroundResource(tabBg);
            applyTabColors(item, selected ? accent : muted, selected);
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (id == currentItemId) {
                        return;
                    }
                    Class<?> target = null;
                    if (id == R.id.file_scan) {
                        target = MainActivity.class;
                    } else if (id == R.id.DeepSeek_AI) {
                        target = WhaleActivity.class;
                    } else if (id == R.id.Linux_container) {
                        target = TerminalActivity.class;
                    }
                    if (target != null) {
                        Intent intent = new Intent(activity, target);
                        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        activity.startActivity(intent);
                    }
                }
            });
        }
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
                    label.setTypeface(null, selected ? android.graphics.Typeface.BOLD
                            : android.graphics.Typeface.NORMAL);
                }
            }
        }
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
