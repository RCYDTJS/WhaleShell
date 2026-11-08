package com.DR.RF.whale;

import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.main.BottomNavHelper;
import com.DR.RF.page.DeepSeekClient;
import com.google.android.material.bottomnavigation.BottomNavigationView;

/**
 * Whale：与 DeepSeek AI 聊天的页面。
 */
public class WhaleActivity extends AppCompatActivity {

    private static final String PREF_API_KEY = "deepseek_api_key";

    private LinearLayout chatContainer;
    private ScrollView chatScroll;
    private EditText chatInput;
    private Button btnSend;
    private BottomNavigationView bottomNav;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_whale);

        chatContainer = findViewById(R.id.chat_container);
        chatScroll = findViewById(R.id.chat_scroll);
        chatInput = findViewById(R.id.chat_input);
        btnSend = findViewById(R.id.btn_send);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);

        BottomNavHelper.setup(this, (BottomNavigationView) findViewById(R.id.bottom_nav), R.id.DeepSeek_AI);
        bottomNav = findViewById(R.id.bottom_nav);

        findViewById(R.id.btn_api_key).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showApiKeyDialog();
            }
        });

        btnSend.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendMessage();
            }
        });

        chatInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendMessage();
                    return true;
                }
                return false;
            }
        });

        appendBubble("你好，我是 Whale 🐋（DeepSeek AI）。\n先点右上角「API Key」填入你的 DeepSeek API Key，就可以开始聊天了。", false);
        if (getApiKey().isEmpty()) {
            appendBubble("提示：API Key 可在 platform.deepseek.com 的 API Keys 页面申请，只保存在本机。", false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bottomNav != null) {
            bottomNav.setSelectedItemId(R.id.DeepSeek_AI);
        }
    }

    private String getApiKey() {
        return prefs.getString(PREF_API_KEY, "").trim();
    }

    private void showApiKeyDialog() {
        final EditText editText = new EditText(this);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        editText.setHint("sk-...");
        editText.setText(getApiKey());

        new AlertDialog.Builder(this)
                .setTitle("DeepSeek API Key")
                .setMessage("在 platform.deepseek.com → API Keys 里创建，形如 sk-xxxx")
                .setView(editText)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        prefs.edit().putString(PREF_API_KEY, editText.getText().toString().trim()).apply();
                        Toast.makeText(WhaleActivity.this, "API Key 已保存", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void sendMessage() {
        final String text = chatInput.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        final String apiKey = getApiKey();
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "请先设置 DeepSeek API Key", Toast.LENGTH_SHORT).show();
            showApiKeyDialog();
            return;
        }

        chatInput.setText("");
        appendBubble(text, true);
        btnSend.setEnabled(false);
        final TextView thinking = appendBubble("思考中…", false);

        new DeepSeekClient(apiKey, buildSystemPrompt()).sendMessage(text, new DeepSeekClient.Callback() {
            @Override
            public void onSuccess(final String reply) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        thinking.setText(reply);
                        btnSend.setEnabled(true);
                        scrollToBottom();
                    }
                });
            }

            @Override
            public void onError(final String error) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        thinking.setText("⚠ " + error);
                        btnSend.setEnabled(true);
                        scrollToBottom();
                    }
                });
            }
        });
    }

    /**
     * 告诉 AI 是哪个软件在承载这次对话，以及当前运行环境。
     */
    private String buildSystemPrompt() {
        String version = "";
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "unknown";
        return "本次对话发生在「DR File Managet」App（包名 com.DR.RF"
                + (version.isEmpty() ? "" : "，版本 " + version)
                + "）的 Whale 页面中。它是一款 Android 文件管理工具，内置文件扫描/变化检测、"
                + "以及基于 proot 的 Alpine Linux 终端（本次对话的请求由 App 内的 DeepSeekClient "
                + "通过 OkHttp 调用 DeepSeek 官方 API、模型 deepseek-chat 发送）。"
                + "当前运行环境：Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT
                + ")，设备主 ABI " + abi + "。"
                + "请用中文回答，简洁、准确、可操作；需要命令时给出现成可执行的命令。";
    }

    private TextView appendBubble(String text, boolean user) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTextColor(0xFF222222);
        tv.setPadding(28, 18, 28, 18);
        tv.setBackgroundResource(user ? R.drawable.bubble_user : R.drawable.bubble_ai);
        int maxWidth = (int) (getResources().getDisplayMetrics().widthPixels * 0.78f);
        tv.setMaxWidth(maxWidth);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 10;
        lp.gravity = user ? Gravity.END : Gravity.START;
        chatContainer.addView(tv, lp);
        scrollToBottom();
        return tv;
    }

    private void scrollToBottom() {
        chatScroll.post(new Runnable() {
            @Override
            public void run() {
                chatScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }
}
