package com.DR.RF.page;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.DR.RF.R;

public class SettingsActivity extends AppCompatActivity {

    private Switch switchZeroWidth;
    private SharedPreferences prefs;
    private TextView tvBgStatus;

    private static final int REQUEST_CODE_PICK_BG = 1003;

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

        // 1️⃣ 零宽字符开关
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

        // 2️⃣ 选择背景图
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