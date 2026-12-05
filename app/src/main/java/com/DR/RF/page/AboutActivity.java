package com.DR.RF.page;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.DR.RF.R;

public class AboutActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        // 设置工具栏
        Toolbar toolbar = findViewById(R.id.toolbar_about);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("关于");
        }

        // 显示版本号
        TextView tvVersion = findViewById(R.id.tv_version);
        try {
            PackageInfo pInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
            String versionName =pInfo.versionName;
            tvVersion.setText("版本 " + versionName);
        } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            tvVersion.setText("版本 未知");
        }

        // 用户协议点击事件
        findViewById(R.id.layout_agreement).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAgreementDialog();
            }
        });

        // 参与人员点击事件
        findViewById(R.id.layout_contributors).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showContributorsDialog();
            }
        });
    }

    // 显示用户协议弹窗
    private void showAgreementDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("用户协议");

        // 创建可滚动的 TextView 显示协议内容
        TextView textView = new TextView(this);
        textView.setText(getString(R.string.user_agreement_content));
        textView.setPadding(40, 20, 40, 20);
        textView.setTextSize(14);
        textView.setTextIsSelectable(true);

        android.widget.ScrollView scrollView = new android.widget.ScrollView(this);
        scrollView.addView(textView);
        scrollView.setPadding(20, 20, 20, 20);

        builder.setView(scrollView);
        builder.setPositiveButton("关闭", null);
        builder.show();
    }

    // 显示参与人员弹窗
    private void showContributorsDialog() {
        String contributors =
            "开发者：Fantasm_RC\n" +
            "维护：DeepSeek Harness AI 编码代理（由 Fantasm_RC 授权并验收）\n\n" +
            "感谢以下朋友的支持与贡献：\n" +
            "• 素材提供：浆果\n" +
            "                     \n"+
            "❇️测试与反馈：群内各位小伙伴\n\n" +
            "本软件为开源项目，代码由 AI 持续维护，欢迎提交 Issue 或建议。\n" +
            "项目地址：https://gitcode.com/Fantasm_s/DR_File_Managent\n" +
            "AI 维护声明见仓库 README。";

        new AlertDialog.Builder(this)
            .setTitle("参与人员")
            .setMessage(contributors)
            .setPositiveButton("关闭", null)
            .show();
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
