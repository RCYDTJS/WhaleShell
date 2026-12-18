package com.DR.RF.page;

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
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.documentfile.provider.DocumentFile;

import com.DR.RF.R;
import com.DR.RF.WhaleApp;
import com.DR.RF.filelogic.OpenWithHelper;

public class SettingsActivity extends AppCompatActivity {

    private Switch switchZeroWidth;
    private Switch switchZeroWidthBeta;
    private TextView tvBetaStatus;
    private TextView tvThemeStatus;
    private SharedPreferences prefs;
    private TextView tvBgStatus;
    private TextView tvOpenModeStatus;

    private boolean suppressBetaListener = false;

    private static final int REQUEST_CODE_PICK_BG = 1003;
    private static final int REQUEST_CODE_BETA_TREE = 1004;
    private static final int REQUEST_CODE_TEST_OPEN = 1005;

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
        startActivityForResult(intent, REQUEST_CODE_BETA_TREE);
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
        new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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
