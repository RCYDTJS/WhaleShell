package com.DR.RF.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/**
 * 0.1.25.0：统一 Toast。
 *
 * <p>系统文本 Toast 的外观由厂商主题决定；深色模式下部分系统（如鸿蒙）会把文字也跟随
 * App 的深色主题变成浅色，叠在浅色 Toast 背景上就看不清了。这里改用自定义深色底 + 白字，
 * 明暗两种模式下对比度都稳定，同时保留系统 Toast 的时长、队列与无障碍播报。</p>
 */
public final class Toast {
    public static final int LENGTH_SHORT = android.widget.Toast.LENGTH_SHORT;
    public static final int LENGTH_LONG = android.widget.Toast.LENGTH_LONG;

    private final android.widget.Toast inner;

    private Toast(android.widget.Toast inner) {
        this.inner = inner;
    }

    public static Toast makeText(Context context, CharSequence text, int duration) {
        String message = text == null ? "" : text.toString();
        String localized = Localizer.translate(context, message);
        if (localized != null) {
            message = localized;
        }
        return create(context, message, duration);
    }

    public static Toast makeText(Context context, int resId, int duration) {
        String message = "";
        try {
            message = context.getResources().getString(resId);
        } catch (Throwable ignored) {
        }
        return create(context, message, duration);
    }

    private static Toast create(Context context, String message, int duration) {
        Context app;
        try {
            app = context.getApplicationContext();
            if (app == null) {
                app = context;
            }
        } catch (Throwable e) {
            app = context;
        }
        // 仍然创建一个系统 Toast 负责时长 / 排队 / 无障碍；外观换成固定对比度的自定义视图。
        android.widget.Toast system = android.widget.Toast.makeText(app, message, duration);
        try {
            TextView tv = new TextView(app);
            tv.setText(message);
            tv.setTextColor(0xFFFFFFFF);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tv.setGravity(Gravity.CENTER);
            tv.setLineSpacing(0f, 1.12f);
            int hp = dp(app, 18);
            int vp = dp(app, 11);
            tv.setPadding(hp, vp, hp, vp);
            int maxWidth = app.getResources().getDisplayMetrics().widthPixels - dp(app, 56);
            if (maxWidth > dp(app, 240)) {
                tv.setMaxWidth(maxWidth);
            }
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(0xF21A2638);
            bg.setCornerRadius(dp(app, 22));
            bg.setStroke(dp(app, 1), 0x33FFFFFF);
            tv.setBackground(bg);
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                tv.setElevation(dp(app, 6));
            }
            system.setView(tv);
        } catch (Throwable ignored) {
            // 极少数 ROM 不允许自定义 Toast 视图时退回系统文本 Toast，保证至少能弹出
        }
        return new Toast(system);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public void show() {
        try {
            inner.show();
        } catch (Throwable ignored) {
        }
    }

    public void cancel() {
        try {
            inner.cancel();
        } catch (Throwable ignored) {
        }
    }

    public void setDuration(int duration) {
        inner.setDuration(duration);
    }

    @SuppressWarnings("deprecation")
    public void setGravity(int gravity, int xOffset, int yOffset) {
        inner.setGravity(gravity, xOffset, yOffset);
    }

    public View getView() {
        return inner.getView();
    }
}
