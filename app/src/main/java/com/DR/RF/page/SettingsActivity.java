package com.DR.RF.page;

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

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.documentfile.provider.DocumentFile;

import com.DR.RF.R;

public class SettingsActivity extends AppCompatActivity {

    private Switch switchZeroWidth;
    private Switch switchZeroWidthBeta;
    private TextView tvBetaStatus;
    private SharedPreferences prefs;
    private TextView tvBgStatus;

    private boolean suppressBetaListener = false;

    private static final int REQUEST_CODE_PICK_BG = 1003;
    private static final int REQUEST_CODE_BETA_TREE = 1004;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        // 设置工具栏
        Toolbar toolbar = findViewById(R.id.toolbar_settings);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("设置");
        }

        prefs = getSharedPreferences("settings", MODE_PRIVATE);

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
