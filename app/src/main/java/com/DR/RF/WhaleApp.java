package com.DR.RF;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

import com.DR.RF.main.AppState;
import com.DR.RF.ui.Localizer;

/**
 * 应用入口：启动时按用户设置应用浅色 / 深色 / 跟随系统主题。
 */
public class WhaleApp extends Application {

    public static final String PREF_THEME_MODE = "theme_mode";
    public static final String THEME_SYSTEM = "system";
    public static final String THEME_LIGHT = "light";
    public static final String THEME_DARK = "dark";

    @Override
    public void onCreate() {
        super.onCreate();
        Localizer.install(this);
        applyTheme(this);
        AppState.appStartedElapsed = android.os.SystemClock.elapsedRealtime();
    }

    public static String getThemeMode(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getString(PREF_THEME_MODE, THEME_SYSTEM);
    }

    public static void setThemeMode(Context context, String mode) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString(PREF_THEME_MODE, mode).apply();
    }

    public static void applyTheme(Context context) {
        String mode = getThemeMode(context);
        int nightMode;
        if (THEME_LIGHT.equals(mode)) {
            nightMode = AppCompatDelegate.MODE_NIGHT_NO;
        } else if (THEME_DARK.equals(mode)) {
            nightMode = AppCompatDelegate.MODE_NIGHT_YES;
        } else {
            nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        AppCompatDelegate.setDefaultNightMode(nightMode);
    }

    public static int modeFor(String mode) {
        if (THEME_LIGHT.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_NO;
        }
        if (THEME_DARK.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_YES;
        }
        return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }
}
