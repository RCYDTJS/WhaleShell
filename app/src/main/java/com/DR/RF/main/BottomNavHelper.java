package com.DR.RF.main;

import android.app.Activity;
import android.content.Intent;

import com.DR.RF.R;
import com.DR.RF.terminal.TerminalActivity;
import com.DR.RF.whale.WhaleActivity;
import com.google.android.material.bottomnavigation.BottomNavigationView;

/**
 * 底部导航（文件 / Whale / 终端）的公共逻辑。
 * 三个页面都是独立 Activity，用 FLAG_ACTIVITY_REORDER_TO_FRONT 复用已存在的实例，避免重复创建。
 */
public final class BottomNavHelper {

    private BottomNavHelper() {
    }

    public static void setup(final Activity activity, BottomNavigationView nav, final int currentItemId) {
        if (nav == null) {
            return;
        }
        // 使用图标本身的颜色（whale / 终端图标是彩色的），只对文字用选中颜色
        nav.setItemIconTintList(null);
        // 先选中当前页，再注册监听，避免一进来就触发跳转
        nav.setSelectedItemId(currentItemId);
        nav.setOnItemSelectedListener(new BottomNavigationView.OnItemSelectedListener() {
            @Override
            public boolean onNavigationItemSelected(android.view.MenuItem item) {
                int id = item.getItemId();
                if (id == currentItemId) {
                    return true;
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
                return true;
            }
        });
    }
}
