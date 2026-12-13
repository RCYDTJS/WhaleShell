package com.DR.RF.whale;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.main.MainActivity;
import com.DR.RF.main.ShortcutHelper;
import com.DR.RF.terminal.TerminalActivity;

/**
 * 跨应用关联：其它 App 里「用 WhaleShell 打开」「分享到 WhaleShell」时进来。
 *
 * 收到文件后给出三个动作：
 *  - 发送给 Whale AI（不需要 AI 再切换目录找文件）；
 *  - 用终端打开文件所在目录（默认系统 Shell，Alpine 里看不到 /storage）；
 *  - 在文件管理器中定位。
 */
public class ReceiveActivity extends AppCompatActivity {

    private static final String[] ACTIONS = {
            "发送给 Whale AI",
            "用终端打开所在目录",
            "在文件管理器中定位"
    };

    /** 接收失败后，改用系统文件选择器重选文件 */
    private static final int REQUEST_PICK_FILE = 4101;

    private AlertDialog actionDialog;

    @Override
    protected void onDestroy() {
        // 复制文件时按 Home 键可能直接销毁页面，先把对话框收掉，避免 WindowLeaked
        if (actionDialog != null && actionDialog.isShowing()) {
            actionDialog.dismiss();
        }
        super.onDestroy();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        if (intent == null) {
            finish();
            return;
        }
        String action = intent.getAction() == null ? "" : intent.getAction();
        if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            handleMultiple(intent);
            return;
        }
        Uri uri = extractUri(intent);
        if (uri != null) {
            importAndAsk(uri);
            return;
        }
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null && text.length() > 0) {
            askForText(text.toString());
            return;
        }
        Toast.makeText(this, "没有收到文件或文字", Toast.LENGTH_SHORT).show();
        finish();
    }

    @SuppressWarnings("deprecation")
    private Uri extractUri(Intent intent) {
        Uri data = intent.getData();
        if (data != null) {
            return data;
        }
        Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        return stream instanceof Uri ? (Uri) stream : null;
    }

    @SuppressWarnings("deprecation")
    private void handleMultiple(Intent intent) {
        java.util.ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        if (uris == null || uris.isEmpty()) {
            Toast.makeText(this, "没有收到文件", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (uris.size() > 1) {
            Toast.makeText(this, "一次只能处理一个文件，已选择第一个", Toast.LENGTH_LONG).show();
        }
        importAndAsk(uris.get(0));
    }

    private void importAndAsk(final Uri uri) {
        Toast.makeText(this, "正在接收文件…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Attachment attachment = Attachment.importFromUri(ReceiveActivity.this, uri);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                showActionDialog(attachment);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                showImportError(uri, e);
                            }
                        }
                    });
                }
            }
        }, "whale-receive").start();
    }

    /** 接收失败：说明原因、给出可照做的建议，并允许改用文件选择器重选 */
    private void showImportError(final Uri uri, final Exception error) {
        final String detail = error.getMessage() == null ? error.toString() : error.getMessage();
        String hint = Attachment.importErrorHint(error);
        StringBuilder message = new StringBuilder();
        if (!hint.isEmpty()) {
            message.append(hint).append("\n\n");
        }
        message.append("文件：").append(uri).append('\n');
        message.append("错误：").append(detail);
        final String fullText = message.toString();

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("打不开这个文件")
                .setMessage(fullText)
                .setPositiveButton("重新选择", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        pickFile();
                    }
                })
                .setNeutralButton("复制详情", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        copyToClipboard(fullText);
                    }
                })
                .setNegativeButton("关闭", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface d) {
                        finish();
                    }
                })
                .create();
        dialog.show();
        actionDialog = dialog;
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("WhaleShell 接收文件失败", text));
                Toast.makeText(this, "已复制，可以发给开发者排查", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {
        }
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_FILE) {
            return;
        }
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            importAndAsk(data.getData());
        } else {
            finish();
        }
    }

    private void showActionDialog(final Attachment attachment) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, dp(4), pad, dp(4));

        TextView info = new TextView(this);
        info.setText(attachment.file.getName() + "\n" + attachment.file.getAbsolutePath());
        info.setTextSize(13);
        info.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
        info.setPadding(0, 0, 0, dp(6));
        content.addView(info);

        if (attachment.file.getAbsolutePath().contains("/whale_files/")) {
            content.addView(noteText("文件是从其它 App 分享进来的，已复制到应用目录（原位置无法直接访问）。"));
        }
        if (attachment.kind == Attachment.Kind.TEXT) {
            content.addView(noteText("文本内容会直接读给 AI，不需要它再翻目录。"));
        }

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("用 WhaleShell 打开")
                .setView(content)
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface d) {
                        finish();
                    }
                })
                .create();

        for (int i = 0; i < ACTIONS.length; i++) {
            final int index = i;
            TextView row = new TextView(this);
            row.setText(ACTIONS[i]);
            row.setTextSize(16);
            row.setTextColor(ContextCompat.getColor(this, R.color.app_text_primary));
            row.setPadding(dp(4), dp(14), dp(4), dp(14));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (index == 0) {
                        sendToAi(attachment);
                    } else if (index == 1) {
                        openTerminal(attachment);
                    } else {
                        locate(attachment);
                    }
                }
            });
            content.addView(row);
        }
        actionDialog = dialog;
        dialog.show();
    }

    private TextView noteText(String text) {
        TextView note = new TextView(this);
        note.setText(text);
        note.setTextSize(12);
        note.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
        note.setPadding(0, 0, 0, dp(6));
        return note;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void askForText(final String text) {
        String preview = text.length() > 300 ? text.substring(0, 300) + "…" : text;
        new AlertDialog.Builder(this)
                .setTitle("发送给 Whale AI")
                .setMessage(preview)
                .setPositiveButton("发送", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Intent intent = new Intent(ReceiveActivity.this, WhaleActivity.class);
                        intent.putExtra(WhaleActivity.EXTRA_PROMPT, text);
                        startActivity(intent);
                        finish();
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        finish();
                    }
                })
                .show();
    }

    private void sendToAi(Attachment attachment) {
        Intent intent = new Intent(this, WhaleActivity.class);
        intent.putExtra(WhaleActivity.EXTRA_FILE_PATH, attachment.file.getAbsolutePath());
        intent.putExtra(WhaleActivity.EXTRA_PROMPT, attachment.isImage()
                ? "看看这张图片" : "帮我看看这个文件");
        startActivity(intent);
        finish();
    }

    private void openTerminal(Attachment attachment) {
        Intent intent = new Intent(this, TerminalActivity.class);
        intent.putExtra(TerminalActivity.EXTRA_PATH, attachment.file.getAbsolutePath());
        intent.putExtra(TerminalActivity.EXTRA_FORCE_SYSTEM, true);
        startActivity(intent);
        finish();
    }

    private void locate(Attachment attachment) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(ShortcutHelper.EXTRA_START_PATH, attachment.file.getAbsolutePath());
        startActivity(intent);
        finish();
    }
}
