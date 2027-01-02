package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.MenuItem;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.documentfile.provider.DocumentFile;

import com.DR.RF.R;
import com.DR.RF.WhaleApp;
import com.DR.RF.filelogic.OpenWithHelper;
import com.DR.RF.filelogic.SafLegacyGrants;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SettingsActivity extends AppCompatActivity {

    private Switch switchZeroWidth;
    private Switch switchZeroWidthBeta;
    private TextView tvBetaStatus;
    private TextView tvThemeStatus;
    private SharedPreferences prefs;
    private TextView tvBgStatus;
    private TextView tvOpenModeStatus;
    private TextView tvLegacySafStatus;

    private boolean suppressBetaListener = false;

    /** 后台扫描 / 探测 WhaleShell 自己的旧 SAF 授权，避免在 UI 线程访问 provider。 */
    private final ExecutorService legacyIo = Executors.newSingleThreadExecutor();
    private boolean legacyScanRunning = false;
    /** 标记「扫描结束后要弹出旧授权列表」：用于 onResume 自动刷新期间用户点击入口的情况。 */
    private boolean openLegacyOnResume = false;

    private static final int REQUEST_CODE_PICK_BG = 1003;
    private static final int REQUEST_CODE_BETA_TREE = 1004;
    private static final int REQUEST_CODE_TEST_OPEN = 1005;

    /** 由 SafBrowserActivity 的引导传入：进入设置后直接拉起零宽 β 的系统目录选择器。 */
    public static final String EXTRA_REQUEST_BETA_ON_START = "request_beta_on_start";
    /** 由 SafBrowserActivity 的引导传入：进入设置后自动扫描并弹出旧授权列表。 */
    public static final String EXTRA_OPEN_LEGACY_GRANTS = "open_legacy_grants";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        findViewById(R.id.btn_settings_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        TextView versionView = findViewById(R.id.tv_settings_version);
        try {
            versionView.setText("WhaleShell Managet "
                    + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) {
        }

        prefs = getSharedPreferences("settings", MODE_PRIVATE);

        // 0️⃣ 深色模式
        tvThemeStatus = findViewById(R.id.tv_theme_status);
        updateThemeStatus();
        findViewById(R.id.layout_theme).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showThemeDialog();
            }
        });

        // 1️⃣ 零宽字符开关（α：直接改路径）
        switchZeroWidth = findViewById(R.id.switch_zero_width);
        boolean isEnabled = prefs.getBoolean("zero_width_enabled", false);
        switchZeroWidth.setChecked(isEnabled);

        switchZeroWidth.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                prefs.edit().putBoolean("zero_width_enabled", isChecked).apply();
                Toast.makeText(SettingsActivity.this,
                        isChecked ? "零宽字符绕过已启用（实验性功能）" : "零宽字符绕过已禁用",
                        Toast.LENGTH_SHORT).show();
            }
        });

        // 2️⃣ 零宽字符 β：用 DocumentsUI 授权 Android/data
        switchZeroWidthBeta = findViewById(R.id.switch_zero_width_beta);
        tvBetaStatus = findViewById(R.id.tv_beta_status);
        suppressBetaListener = true;
        switchZeroWidthBeta.setChecked(hasBetaTree());
        suppressBetaListener = false;
        updateBetaStatus();

        switchZeroWidthBeta.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (suppressBetaListener) {
                    return;
                }
                if (isChecked) {
                    requestBetaPermission();
                } else {
                    clearBetaPermission();
                }
            }
        });
        findViewById(R.id.layout_zero_width_beta).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestBetaPermission();
            }
        });

        // 2.5️⃣ 旧授权：系统仍为 WhaleShell 保留的持久化 SAF 树授权（不借用其他 App 的授权）
        tvLegacySafStatus = findViewById(R.id.tv_legacy_saf_status);
        findViewById(R.id.layout_legacy_saf_grants).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scanLegacyGrants(true);
            }
        });
        if (savedInstanceState == null) {
            if (getIntent().getBooleanExtra(EXTRA_REQUEST_BETA_ON_START, false)) {
                // 等界面与开关监听器就绪后再拉起系统选择器（不改变普通进入设置页的行为）。
                switchZeroWidthBeta.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing() && !isDestroyed()) {
                            requestBetaPermission();
                        }
                    }
                });
            }
            if (getIntent().getBooleanExtra(EXTRA_OPEN_LEGACY_GRANTS, false)) {
                openLegacyOnResume = true;
            }
        }

        // 3️⃣ 选择背景图
        LinearLayout layoutSelectBg = findViewById(R.id.layout_select_bg);
        tvBgStatus = findViewById(R.id.tv_bg_status);

        // 更新状态显示
        updateBgStatus();

        layoutSelectBg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_PICK);
                intent.setType("image/*");
                startActivityForResult(intent, REQUEST_CODE_PICK_BG);
            }
        });

        // 3.5️⃣ 文件：点击文件的打开方式（直接打开 / 用其它应用 / Whale 打开）
        tvOpenModeStatus = findViewById(R.id.tv_open_mode_status);
        updateOpenModeStatus();
        findViewById(R.id.layout_default_open_mode).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDefaultOpenModeDialog();
            }
        });

        // 4️⃣ 跨应用关联
        findViewById(R.id.layout_open_default).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDefaultAppsSettings();
            }
        });
        findViewById(R.id.layout_test_open).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startTestOpen();
            }
        });
    }

    /** 跳到系统「默认打开方式」页面，让用户把某些类型默认交给 WhaleShell */
    private void openDefaultAppsSettings() {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开系统设置：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 选一个文件，走一遍跨应用接收流程，验证「发送给 AI / 用终端打开 / 定位」 */
    private void startTestOpen() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_CODE_TEST_OPEN);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    /** β 方法：让 DocumentsUI 以「零宽字符路径」为初始目录打开，用户选中后获得 SAF 授权 */
    private void requestBetaPermission() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            // 关键：Android/data 中间插入零宽字符 U+200B，绕过 DocumentsUI 的目录限制
            String documentId = "primary:Android/\u200Bdata";
            Uri initial = DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents", documentId);
            intent.putExtra("android.provider.extra.INITIAL_URI", initial);
        } catch (Exception ignored) {
            // 个别系统不支持 INITIAL_URI 时，仍可从默认目录手动选择
        }
        try {
            startActivityForResult(intent, REQUEST_CODE_BETA_TREE);
        } catch (Exception e) {
            // 个别精简 ROM 没有 DocumentsUI：给出提示而不是崩溃（原有流程不变）。
            Toast.makeText(this, "无法打开系统文件选择器："
                    + (e.getMessage() == null ? "未找到文件选择器" : e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean hasBetaTree() {
        String uri = prefs.getString(SafBrowserActivity.PREF_TREE_URI, null);
        return uri != null && !uri.isEmpty();
    }

    private void clearBetaPermission() {
        String uriString = prefs.getString(SafBrowserActivity.PREF_TREE_URI, null);
        if (uriString != null) {
            try {
                getContentResolver().releasePersistableUriPermission(Uri.parse(uriString),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        prefs.edit().remove(SafBrowserActivity.PREF_TREE_URI).apply();
        suppressBetaListener = true;
        switchZeroWidthBeta.setChecked(false);
        suppressBetaListener = false;
        updateBetaStatus();
        Toast.makeText(this, "已清除 Android/data 授权", Toast.LENGTH_SHORT).show();
    }

    private void updateBetaStatus() {
        String uri = prefs.getString(SafBrowserActivity.PREF_TREE_URI, null);
        if (uri == null || uri.isEmpty()) {
            tvBetaStatus.setText("未授权：点击通过系统文件选择器选择 Android/data");
        } else {
            tvBetaStatus.setText("已授权（点击可重新选择目录）");
        }
    }

    private void updateThemeStatus() {
        String mode = WhaleApp.getThemeMode(this);
        if (WhaleApp.THEME_LIGHT.equals(mode)) {
            tvThemeStatus.setText("浅色");
        } else if (WhaleApp.THEME_DARK.equals(mode)) {
            tvThemeStatus.setText("深色");
        } else {
            tvThemeStatus.setText("跟随系统");
        }
    }

    private void showThemeDialog() {
        final String[] values = {WhaleApp.THEME_SYSTEM, WhaleApp.THEME_LIGHT, WhaleApp.THEME_DARK};
        final String[] names = {"跟随系统", "浅色", "深色"};
        String current = WhaleApp.getThemeMode(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                checked = i;
                break;
            }
        }
        new LocalizedAlertDialogBuilder(this)
                .setTitle("深色模式")
                .setSingleChoiceItems(names, checked, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String mode = values[which];
                        WhaleApp.setThemeMode(SettingsActivity.this, mode);
                        AppCompatDelegate.setDefaultNightMode(WhaleApp.modeFor(mode));
                        updateThemeStatus();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ===================== 文件：点击文件的打开方式（0.1.14.0） =====================

    private void updateOpenModeStatus() {
        if (tvOpenModeStatus == null) {
            return;
        }
        tvOpenModeStatus.setText("当前：" + OpenWithHelper.label(OpenWithHelper.getDefaultMode(this)));
    }

    /** 选择点击文件时默认用哪种方式打开：直接打开（默认）/ 用其它应用打开文件 / Whale 打开 */
    private void showDefaultOpenModeDialog() {
        final String[] values = OpenWithHelper.MODES;
        final String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            labels[i] = OpenWithHelper.label(values[i]) + "\n" + OpenWithHelper.description(values[i]);
        }
        String current = OpenWithHelper.getDefaultMode(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                checked = i;
                break;
            }
        }
        new LocalizedAlertDialogBuilder(this)
                .setTitle("点击文件的打开方式")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        OpenWithHelper.setDefaultMode(SettingsActivity.this, values[which]);
                        updateOpenModeStatus();
                        dialog.dismiss();
                        Toast.makeText(SettingsActivity.this,
                                "已设置：" + OpenWithHelper.label(values[which]), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateOpenModeStatus();
        // 刷新旧授权状态（从系统选择器/浏览器返回后计数也会更新）。
        boolean showLegacyDialog = openLegacyOnResume;
        openLegacyOnResume = false;
        scanLegacyGrants(showLegacyDialog);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        legacyIo.shutdownNow();
    }

    // ===================== 旧授权：系统仍为 WhaleShell 保留的持久化 SAF 树授权 =====================

    /** 设置页列表/状态用的一条旧授权（附带当前是否可访问）。 */
    private static final class LegacyGrantEntry {
        final SafLegacyGrants.Grant grant;
        final boolean usable;

        LegacyGrantEntry(SafLegacyGrants.Grant grant, boolean usable) {
            this.grant = grant;
            this.usable = usable;
        }
    }

    /**
     * 扫描并刷新状态；showDialog=true 时在扫描完成后弹出旧授权列表。
     * 只读取 WhaleShell 自己的 getPersistedUriPermissions()，不访问其他 App 的授权。
     */
    private void scanLegacyGrants(final boolean showDialog) {
        if (tvLegacySafStatus == null) {
            return;
        }
        if (legacyScanRunning) {
            if (showDialog) {
                // 本轮扫描结束后再弹列表，避免重复扫描 / 弹两个框。
                openLegacyOnResume = true;
            }
            return;
        }
        legacyScanRunning = true;
        tvLegacySafStatus.setText("正在扫描系统仍为 WhaleShell 保留的旧授权…");
        legacyIo.execute(new Runnable() {
            @Override
            public void run() {
                final List<LegacyGrantEntry> entries = scanLegacyBlocking();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        legacyScanRunning = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        updateLegacyStatus(entries);
                        boolean wantDialog = showDialog || openLegacyOnResume;
                        openLegacyOnResume = false;
                        if (wantDialog) {
                            showLegacyGrantsDialog(entries);
                        }
                    }
                });
            }
        });
    }

    /** 后台线程：收集旧授权并逐条探测当前是否可访问（可能访问 provider）。 */
    private List<LegacyGrantEntry> scanLegacyBlocking() {
        List<LegacyGrantEntry> out = new ArrayList<>();
        List<SafLegacyGrants.Grant> grants = SafBrowserActivity.loadLegacyGrants(this);
        for (SafLegacyGrants.Grant g : grants) {
            if (g == null) {
                continue;
            }
            boolean usable;
            try {
                usable = SafBrowserActivity.isTreeUsable(this, g.uri);
            } catch (Exception e) {
                usable = false;
            }
            out.add(new LegacyGrantEntry(g, usable));
        }
        return out;
    }

    private void updateLegacyStatus(List<LegacyGrantEntry> entries) {
        if (tvLegacySafStatus == null) {
            return;
        }
        int total = entries == null ? 0 : entries.size();
        if (total == 0) {
            tvLegacySafStatus.setText("未发现旧授权：系统没有给 WhaleShell 保留的 SAF 目录。点击查看说明");
            return;
        }
        int usable = 0;
        int usableWritable = 0;
        for (LegacyGrantEntry e : entries) {
            if (e.usable) {
                usable++;
                if (e.grant.read && e.grant.write) {
                    usableWritable++;
                }
            }
        }
        if (usable == 0) {
            tvLegacySafStatus.setText("发现 " + total + " 个旧授权，但当前都不可访问 · 点击查看");
        } else {
            tvLegacySafStatus.setText("发现 " + total + " 个旧授权 · 可用 " + usable
                    + " 个（可读写 " + usableWritable + " 个）· 点击查看");
        }
    }

    /**
     * 旧授权列表：显示可读路径、只读/可读写、提供方、当前是否可访问；
     * 点击可用项时带 EXTRA_TREE_URI 打开 SafBrowserActivity。
     */
    private void showLegacyGrantsDialog(final List<LegacyGrantEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            showNoLegacyGrantsDialog();
            return;
        }
        // 注意：不能同时用 AlertDialog.setMessage + setItems —— 两者同时设置时列表不会显示。
        // 这里改用自定义视图：说明文字 + 可滚动、可点击的授权条目。
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(4));

        TextView intro = new TextView(this);
        intro.setText("以下仅列出系统仍为 WhaleShell 保留的 SAF 目录授权；"
                + "MT 管理器等其他 App 的授权不能借用。卸载、清除应用数据或撤销授权后无法恢复。\n"
                + "点击可用的条目即可打开；灰色条目当前不可访问。");
        intro.setTextSize(13);
        intro.setLineSpacing(dp(2), 1.1f);
        intro.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
        box.addView(intro, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog[] dialogRef = new AlertDialog[1];
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < entries.size(); i++) {
            final LegacyGrantEntry e = entries.get(i);
            SafLegacyGrants.Grant g = e.grant;
            String path = (g.tree != null && !g.tree.displayPath.isEmpty()) ? g.tree.displayPath : g.uri;
            StringBuilder sb = new StringBuilder();
            sb.append(path).append('\n');
            sb.append(g.permissionLabel()).append(" · 提供方：").append(g.providerLabel());
            if (!e.usable) {
                sb.append(" · 当前不可访问（可能已失效）");
            }
            TextView row = new TextView(this);
            row.setText(sb.toString());
            row.setTextSize(14);
            row.setLineSpacing(dp(2), 1.12f);
            row.setPadding(dp(10), dp(11), dp(10), dp(11));
            row.setTextColor(ContextCompat.getColor(this,
                    e.usable ? R.color.app_accent : R.color.app_text_secondary));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!e.usable) {
                        Toast.makeText(SettingsActivity.this,
                                "这个旧授权当前不可访问（可能已被系统撤销），可点「重新授权（β）」再试",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (dialogRef[0] != null) {
                        dialogRef[0].dismiss();
                    }
                    Intent intent = new Intent(SettingsActivity.this, SafBrowserActivity.class);
                    intent.putExtra(SafBrowserActivity.EXTRA_TREE_URI, e.grant.uri);
                    startActivity(intent);
                }
            });
            list.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            if (i < entries.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(ContextCompat.getColor(this, R.color.app_divider));
                list.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        int listHeight = Math.min(dp(360), Math.max(dp(76), entries.size() * dp(86)));
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listHeight);
        listLp.topMargin = dp(6);
        box.addView(scroll, listLp);

        dialogRef[0] = new LocalizedAlertDialogBuilder(this)
                .setTitle("旧授权（仅 WhaleShell 自己保留的）")
                .setView(box)
                .setPositiveButton("重新授权（β）", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        requestBetaPermission();
                    }
                })
                .setNegativeButton("关闭", null)
                .create();
        dialogRef[0].show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 系统里没有任何给 WhaleShell 保留的旧 SAF 授权时的诚实说明（不借用其他 App 的授权）。 */
    private void showNoLegacyGrantsDialog() {
        new LocalizedAlertDialogBuilder(this)
                .setTitle("没有可用的旧授权")
                .setMessage("系统里没有给 WhaleShell 保留的旧 SAF 授权。\n\n"
                        + "旧授权只能是 WhaleShell 以前成功申请、且系统仍为你保留的；"
                        + "MT 管理器等其他 App 的授权不能借用。授权被撤销、清除应用数据或卸载后无法恢复。\n\n"
                        + "可尝试重新用「零宽字符 β」授权 Android/data（部分系统可用）。")
                .setPositiveButton("重新授权（β）", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        requestBetaPermission();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    // 更新背景图状态显示
    private void updateBgStatus() {
        String savedBgUri = prefs.getString("bg_uri", null);
        if (savedBgUri != null && !savedBgUri.isEmpty()) {
            tvBgStatus.setText("已设置");
        } else {
            tvBgStatus.setText("未设置");
        }
    }

    // 处理图片选择结果
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_PICK_BG && resultCode == RESULT_OK) {
            if (data != null && data.getData() != null) {
                Uri imageUri = data.getData();
                prefs.edit().putString("bg_uri", imageUri.toString()).apply();
                updateBgStatus();
                Toast.makeText(this, "背景图已更新", Toast.LENGTH_SHORT).show();

                // 通知 MainActivity 更新背景图
                Intent intent = new Intent("ACTION_BG_UPDATED");
                sendBroadcast(intent);
            }
            return;
        }
        if (requestCode == REQUEST_CODE_TEST_OPEN) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Intent receive = new Intent(this, com.DR.RF.whale.ReceiveActivity.class);
                receive.setAction(Intent.ACTION_VIEW);
                receive.setData(data.getData());
                receive.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(receive);
            }
            return;
        }
        if (requestCode == REQUEST_CODE_BETA_TREE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri treeUri = data.getData();
                int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                try {
                    getContentResolver().takePersistableUriPermission(treeUri, flags);
                } catch (Exception e) {
                    Toast.makeText(this, "持久化授权失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                }
                prefs.edit().putString(SafBrowserActivity.PREF_TREE_URI, treeUri.toString()).apply();
                suppressBetaListener = true;
                switchZeroWidthBeta.setChecked(true);
                suppressBetaListener = false;
                updateBetaStatus();

                DocumentFile dir = DocumentFile.fromTreeUri(this, treeUri);
                String name = dir != null && dir.getName() != null ? dir.getName() : "所选目录";
                Toast.makeText(this, "已授权访问：" + name, Toast.LENGTH_LONG).show();
            } else {
                suppressBetaListener = true;
                switchZeroWidthBeta.setChecked(hasBetaTree());
                suppressBetaListener = false;
                Toast.makeText(this, "未选择目录，Android/data 授权未启用", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
