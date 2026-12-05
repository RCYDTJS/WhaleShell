package com.DR.RF.page;

import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.filelogic.TextFile;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 文本文件编辑器：打开 → 修改 → 保存。
 *
 * 编码自动识别（UTF-8 / GB18030 / UTF-16 BOM），保存时沿用原编码；
 * 新建文件默认 UTF-8。二进制文件、超过 2MB 的文件会拒绝编辑。
 */
public class FileEditorActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "extra_path";
    public static final String EXTRA_IS_NEW = "extra_is_new";

    private EditText editor;
    private TextView titleView;
    private TextView pathView;
    private TextView encodingView;
    private TextView statusView;

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private File file;
    private Charset charset = StandardCharsets.UTF_8;
    private boolean dirty = false;
    private boolean loading = true;
    private boolean isNew = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_editor);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);

        editor = findViewById(R.id.editor_text);
        titleView = findViewById(R.id.editor_title);
        pathView = findViewById(R.id.editor_path);
        encodingView = findViewById(R.id.editor_encoding);
        statusView = findViewById(R.id.editor_status);

        String path = getIntent().getStringExtra(EXTRA_PATH);
        isNew = getIntent().getBooleanExtra(EXTRA_IS_NEW, false);
        if (path == null || path.trim().isEmpty()) {
            Toast.makeText(this, "文件路径为空", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        file = new File(path);
        titleView.setText(isNew && !file.exists() ? "新建文件" : file.getName());
        pathView.setText(file.getAbsolutePath());

        findViewById(R.id.btn_editor_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleBack();
            }
        });
        findViewById(R.id.btn_editor_save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
            }
        });

        editor.setTypeface(Typeface.MONOSPACE);
        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (loading) {
                    return;
                }
                dirty = true;
                updateStatus();
            }
        });

        if (!isNew && file.isFile()) {
            load();
        } else {
            loading = false;
            dirty = true;
            encodingView.setText("UTF-8");
            updateStatus();
            editor.requestFocus();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    private void load() {
        statusView.setText("正在读取…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                TextFile.Content content = null;
                try {
                    if (file.length() > TextFile.EDITOR_LIMIT) {
                        error = "文件太大（" + formatSize(file.length())
                                + "），编辑器最多打开 2MB 的文本文件。";
                    } else {
                        content = TextFile.load(file, TextFile.EDITOR_LIMIT);
                        if (content.binary) {
                            error = "这是二进制文件，不能用文本编辑器修改。";
                        }
                    }
                } catch (Exception e) {
                    error = "读取失败：" + e.getMessage();
                }
                final String finalError = error;
                final TextFile.Content finalContent = content;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        if (finalError != null) {
                            loading = false;
                            new AlertDialog.Builder(FileEditorActivity.this)
                                    .setTitle("无法编辑")
                                    .setMessage(finalError)
                                    .setPositiveButton("关闭", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            finish();
                                        }
                                    })
                                    .show();
                            return;
                        }
                        charset = finalContent.charset;
                        encodingView.setText(charset.name());
                        editor.setText(finalContent.text);
                        editor.setSelection(0);
                        loading = false;
                        dirty = false;
                        updateStatus();
                        if (finalContent.truncated) {
                            Toast.makeText(FileEditorActivity.this,
                                    "文件较大，仅载入了前 2MB", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        });
    }

    private void updateStatus() {
        String text = "编码 " + charset.name() + " · " + editor.getText().length() + " 字符"
                + (dirty ? " · 未保存" : " · 已保存");
        statusView.setText(text);
    }

    private void save() {
        if (loading) {
            return;
        }
        if (isNew && file.exists() && file.length() > 0) {
            new AlertDialog.Builder(this)
                    .setTitle("文件已存在")
                    .setMessage("同名文件已经存在，要覆盖它吗？\n" + file.getAbsolutePath())
                    .setPositiveButton("覆盖", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            doSave();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        doSave();
    }

    private void doSave() {
        final String text = editor.getText().toString();
        statusView.setText("正在保存…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                long bytes = 0;
                try {
                    bytes = TextFile.save(file, text, charset);
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String finalError = error;
                final long finalBytes = bytes;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        if (finalError != null) {
                            Toast.makeText(FileEditorActivity.this,
                                    "保存失败：" + finalError, Toast.LENGTH_LONG).show();
                            updateStatus();
                            return;
                        }
                        isNew = false;
                        titleView.setText(file.getName());
                        dirty = false;
                        updateStatus();
                        Toast.makeText(FileEditorActivity.this,
                                "已保存（" + formatSize(finalBytes) + "）", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void handleBack() {
        if (!dirty) {
            finish();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("有未保存的修改")
                .setMessage("要保存后再退出吗？")
                .setPositiveButton("保存并退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        saveAndFinish();
                    }
                })
                .setNegativeButton("不保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dirty = false;
                        finish();
                    }
                })
                .setNeutralButton("取消", null)
                .show();
    }

    private void saveAndFinish() {
        final String text = editor.getText().toString();
        statusView.setText("正在保存…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    TextFile.save(file, text, charset);
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String finalError = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (finalError != null) {
                            Toast.makeText(FileEditorActivity.this,
                                    "保存失败：" + finalError, Toast.LENGTH_LONG).show();
                            return;
                        }
                        dirty = false;
                        finish();
                    }
                });
            }
        });
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
