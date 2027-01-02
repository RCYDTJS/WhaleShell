package com.DR.RF.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;

import com.DR.RF.R;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0.1.26.4：界面语言跟随手机系统。
 *
 * <p>系统为中文（zh）时保持原来的中文界面；系统为其它语言（目前提供英文）时，
 * 布局/菜单通过 res/layout-en、res/menu-en、res/values-en 自动切换；
 * 代码里动态生成、弹窗、Toast 中的中文通过本类在运行时翻译为英文。</p>
 *
 * <p>只翻译界面文案：词典由构建时整理（raw/ui_en.tsv），未收录的内容保持原样，
 * 因此文件名、终端输出、AI 回复、代码片段等内容不会被误翻译。</p>
 */
public final class Localizer {

    private static final Map<String, String> DICT = new HashMap<String, String>();
    private static boolean loaded = false;
    private static final WeakHashMap<View, Boolean> ATTACHED = new WeakHashMap<View, Boolean>();
    private static WeakReference<Application> APP = new WeakReference<Application>(null);

    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern RE_FOLDER_ITEMS = Pattern.compile("^文件夹 · (\\d+) 项$");
    private static final Pattern RE_ITEMS = Pattern.compile("^(\\d+) 项$");
    private static final Pattern RE_APPS = Pattern.compile("^(\\d+) 个$");
    private static final Pattern RE_SELECTED = Pattern.compile("^已选 (\\d+) 项$");

    private Localizer() {
    }

    /** 在 Application.onCreate 中调用一次：登记 Activity 生命周期，让每个页面自动本地化。 */
    public static void install(Application application) {
        APP = new WeakReference<Application>(application);
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(Activity activity) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
                localizeWindow(activity.getWindow());
            }

            @Override
            public void onActivityPaused(Activity activity) {
            }

            @Override
            public void onActivityStopped(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
            }
        });
    }

    /** 是否启用英文运行时翻译：系统语言不是中文时启用。 */
    public static boolean isEnabled(Context context) {
        if (context == null) {
            return false;
        }
        Locale locale;
        try {
            Configuration cfg = context.getResources().getConfiguration();
            if (Build.VERSION.SDK_INT >= 24) {
                locale = cfg.getLocales().isEmpty() ? Locale.getDefault() : cfg.getLocales().get(0);
            } else {
                locale = cfg.locale == null ? Locale.getDefault() : cfg.locale;
            }
        } catch (Throwable e) {
            locale = Locale.getDefault();
        }
        if (locale == null) {
            locale = Locale.getDefault();
        }
        String lang = locale.getLanguage();
        return lang != null && !lang.toLowerCase(Locale.ROOT).startsWith("zh");
    }

    private static void ensureLoaded(Context context) {
        if (loaded) {
            return;
        }
        synchronized (Localizer.class) {
            if (loaded) {
                return;
            }
            Context app = context == null ? null : context.getApplicationContext();
            if (app == null) {
                app = context;
            }
            if (app != null) {
                BufferedReader reader = null;
                try {
                    reader = new BufferedReader(new InputStreamReader(
                            app.getResources().openRawResource(R.raw.ui_en), StandardCharsets.UTF_8));
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty() || line.charAt(0) == '#') {
                            continue;
                        }
                        int tab = line.indexOf('\t');
                        if (tab <= 0) {
                            continue;
                        }
                        String key = unescape(line.substring(0, tab));
                        String value = unescape(line.substring(tab + 1));
                        if (!key.isEmpty() && !value.isEmpty()) {
                            DICT.put(key, value);
                        }
                    }
                    loaded = true;
                } catch (Throwable ignored) {
                    // 词典资源异常时退回原始文案，不影响功能
                } finally {
                    if (reader != null) {
                        try {
                            reader.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 'n') {
                    sb.append('\n');
                } else if (n == 't') {
                    sb.append('\t');
                } else if (n == 'r') {
                    sb.append('\r');
                } else if (n == '\\') {
                    sb.append('\\');
                } else {
                    sb.append('\\').append(n);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 翻译一个完整字符串（词典精确匹配 + 常见动态格式）。找不到时返回 null。 */
    public static String translate(Context context, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (!isEnabled(context)) {
            return null;
        }
        return translateEnabled(context, text);
    }

    private static String translateEnabled(Context context, String text) {
        if (text == null || text.isEmpty() || !CJK.matcher(text).find()) {
            return null;
        }
        ensureLoaded(context);
        String hit = DICT.get(text);
        if (hit != null) {
            return hit;
        }
        // 保留首尾空白再查一次（有些代码拼了换行或空格）
        String trimmed = text.trim();
        if (!trimmed.isEmpty() && !trimmed.equals(text)) {
            String t = DICT.get(trimmed);
            if (t != null) {
                int start = text.indexOf(trimmed);
                return text.substring(0, start) + t + text.substring(start + trimmed.length());
            }
        }
        String regex = translatePattern(trimmed);
        if (regex != null) {
            int start = text.indexOf(trimmed);
            return text.substring(0, start) + regex + text.substring(start + trimmed.length());
        }
        return null;
    }

    private static String translatePattern(String s) {
        Matcher m = RE_FOLDER_ITEMS.matcher(s);
        if (m.matches()) {
            int n = safeInt(m.group(1));
            return "Folder · " + n + (n == 1 ? " item" : " items");
        }
        if ("文件夹".equals(s)) {
            return "Folder";
        }
        m = RE_ITEMS.matcher(s);
        if (m.matches()) {
            int n = safeInt(m.group(1));
            return n + (n == 1 ? " item" : " items");
        }
        m = RE_APPS.matcher(s);
        if (m.matches()) {
            return m.group(1) + " apps";
        }
        m = RE_SELECTED.matcher(s);
        if (m.matches()) {
            return "Selected " + m.group(1) + " items";
        }
        return null;
    }

    private static int safeInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable e) {
            return 0;
        }
    }

    /** 把 View 里显示的文案替换为英文；只处理 TextView/Button/CheckBox 等可见文字和 hint。 */
    public static void localizeTree(View root) {
        if (root == null) {
            return;
        }
        Context context = root.getContext();
        if (!isEnabled(context)) {
            return;
        }
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            // EditText 的正文可能是用户在编辑的内容，不能改；只翻译 hint。
            if (!(tv instanceof EditText)) {
                CharSequence cur = tv.getText();
                if (cur != null && cur.length() > 0) {
                    String hit = translateEnabled(context, cur.toString());
                    if (hit != null && !TextUtils.equals(cur.toString(), hit)) {
                        tv.setText(hit);
                    }
                }
            }
            CharSequence hint = tv.getHint();
            if (hint != null && hint.length() > 0) {
                String hit = translateEnabled(context, hint.toString());
                if (hit != null && !TextUtils.equals(hint.toString(), hit)) {
                    tv.setHint(hit);
                }
            }
        }
        CharSequence cd = root.getContentDescription();
        if (cd != null && cd.length() > 0 && !(root instanceof TextView)) {
            String hit = translateEnabled(context, cd.toString());
            if (hit != null && !TextUtils.equals(cd.toString(), hit)) {
                root.setContentDescription(hit);
            }
        } else if (cd != null && cd.length() > 0 && root instanceof TextView) {
            String hit = translateEnabled(context, cd.toString());
            if (hit != null && !TextUtils.equals(cd.toString(), hit)) {
                root.setContentDescription(hit);
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                localizeTree(group.getChildAt(i));
            }
        }
    }

    private static void attachTree(final View decor) {
        if (decor == null) {
            return;
        }
        boolean first;
        synchronized (ATTACHED) {
            first = !ATTACHED.containsKey(decor);
            if (first) {
                ATTACHED.put(decor, Boolean.TRUE);
            }
        }
        if (first) {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            localizeTree(decor);
                        }
                    });
            decor.post(new Runnable() {
                @Override
                public void run() {
                    localizeTree(decor);
                }
            });
        }
        localizeTree(decor);
    }

    /** 在 Activity 的 Window 上登记监听，页面后续布局/数据刷新时自动翻译。 */
    public static void localizeWindow(Window window) {
        if (window == null) {
            return;
        }
        try {
            attachTree(window.getDecorView());
        } catch (Throwable ignored) {
        }
    }

    /** 对弹窗调用：显示后立即翻译，并在弹窗内容更新/重建时继续翻译。 */
    public static void localizeDialog(Dialog dialog) {
        if (dialog == null) {
            return;
        }
        try {
            Window window = dialog.getWindow();
            if (window != null) {
                attachTree(window.getDecorView());
            }
        } catch (Throwable ignored) {
        }
    }
}
