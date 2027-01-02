package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.DialogInterface;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;

import com.DR.RF.R;
import com.DR.RF.filelogic.TextFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 文本文件编辑器：打开 → 修改 → 保存。
 *
 * 支持两种来源：
 *  - 普通文件路径（EXTRA_PATH）；
 *  - SAF / DocumentsUI 授权的 content:// URI（EXTRA_URI），用于 Android/data 等
 *    普通 File API 访问不了的目录。
 *
 * 编码自动识别（UTF-8 / GB18030 / UTF-16 BOM），保存时沿用原编码；
 * 新建文件默认 UTF-8。二进制文件、超过 2MB 的文件会拒绝编辑。
 */
public class FileEditorActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "extra_path";
    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_IS_NEW = "extra_is_new";
    /**
     * 只读模式：旧 SAF 授权没有写权限时由 SafBrowserActivity 传入。
     * 只读时隐藏保存按钮、禁止编辑（仍可长按选择/复制文本），保留未传该 extra 时的原有可编辑行为。
     */
    public static final String EXTRA_READ_ONLY = "extra_read_only";

    private EditText editor;
    private TextView titleView;
    private TextView pathView;
    private TextView encodingView;
    private TextView statusView;

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private File file;
    private Uri documentUri;
    private DocumentFile document;
    private Charset charset = StandardCharsets.UTF_8;
    private boolean dirty = false;
    private boolean loading = true;
    private boolean isNew = false;
    private boolean readOnly = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_editor);
        readOnly = getIntent().getBooleanExtra(EXTRA_READ_ONLY, false);
        // 只读模式不需要也不应弹出软键盘；普通编辑保持原有「进入即弹键盘」行为。
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (readOnly ? WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                : WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE));

        editor = findViewById(R.id.editor_text);
        titleView = findViewById(R.id.editor_title);
        pathView = findViewById(R.id.editor_path);
        encodingView = findViewById(R.id.editor_encoding);
        statusView = findViewById(R.id.editor_status);

        String uriString = getIntent().getStringExtra(EXTRA_URI);
        String path = getIntent().getStringExtra(EXTRA_PATH);
        isNew = getIntent().getBooleanExtra(EXTRA_IS_NEW, false);

        if (uriString != null && !uriString.trim().isEmpty()) {
            documentUri = Uri.parse(uriString);
            document = DocumentFile.fromSingleUri(this, documentUri);
            String docTitle = document != null && document.getName() != null
                    ? document.getName() : "编辑文件";
            titleView.setText(readOnly ? docTitle + "（只读）" : docTitle);
            pathView.setText(documentUri.toString());
            isNew = false;
        } else if (path != null && !path.trim().isEmpty()) {
            file = new File(path);
            titleView.setText(isNew && !file.exists() ? "新建文件" : file.getName());
            pathView.setText(file.getAbsolutePath());
        } else {
            Toast.makeText(this, "文件路径为空", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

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

        if (readOnly) {
            // 只读旧授权：隐藏保存按钮、去掉输入能力，但保留文本可选择/复制。
            findViewById(R.id.btn_editor_save).setVisibility(View.GONE);
            TextView readOnlyNotice = findViewById(R.id.editor_readonly_notice);
            if (readOnlyNotice != null) {
                readOnlyNotice.setVisibility(View.VISIBLE);
            }
            // 先去掉 KeyListener 禁止编辑，再开启「文本可选择」：
            // setTextIsSelectable(true) 会重新打开 focusable/clickable/longClickable 并设置选择用
            // MovementMethod，但不会重新装上 KeyListener，因此仍不可编辑、可长按选择复制。
            editor.setKeyListener(null);
            editor.setTextIsSelectable(true);
            editor.setCursorVisible(false);
            editor.setShowSoftInputOnFocus(false);
        } else {
            TextView readOnlyNotice = findViewById(R.id.editor_readonly_notice);
            if (readOnlyNotice != null) {
                readOnlyNotice.setVisibility(View.GONE);
            }
        }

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
                if (loading || readOnly) {
                    return;
                }
                dirty = true;
                updateStatus();
            }
        });

        if (documentUri != null) {
            loadUri();
        } else if (!isNew && file.isFile()) {
            loadFile();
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

    // ==================== 读取 ====================

    private void loadFile() {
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
                applyLoaded(content, error);
            }
        });
    }

    private void loadUri() {
        statusView.setText("正在读取…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                TextFile.Content content = null;
                try {
                    long size = document != null ? document.length() : -1;
                    if (size > TextFile.EDITOR_LIMIT) {
                        error = "文件太大（" + formatSize(size)
                                + "），编辑器最多打开 2MB 的文本文件。";
                    } else {
                        InputStream in = getContentResolver().openInputStream(documentUri);
                        if (in == null) {
                            error = "无法打开文件（授权可能已失效，请重新选择目录）。";
                        } else {
                            try {
                                byte[] data = TextFile.readBytes(in, TextFile.EDITOR_LIMIT);
                                content = TextFile.fromBytes(data, size, false);
                            } finally {
                                in.close();
                            }
                            if (content.binary) {
                                error = "这是二进制文件，不能用文本编辑器修改。";
                            }
                        }
                    }
                } catch (Exception e) {
                    error = "读取失败：" + e.getMessage();
                }
                applyLoaded(content, error);
            }
        });
    }

    private void applyLoaded(final TextFile.Content content, final String error) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) {
                    return;
                }
                if (error != null) {
                    loading = false;
                    new LocalizedAlertDialogBuilder(FileEditorActivity.this)
                            .setTitle("无法编辑")
                            .setMessage(error)
                            .setPositiveButton("关闭", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    finish();
                                }
                            })
                            .show();
                    return;
                }
                charset = content.charset;
                encodingView.setText(charset.name());
                editor.setText(content.text);
                if (!readOnly) {
                    editor.setSelection(0);
                }
                loading = false;
                dirty = false;
                updateStatus();
                if (content.truncated) {
                    Toast.makeText(FileEditorActivity.this,
                            "文件较大，仅载入了前 2MB", Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void updateStatus() {
        String text = "编码 " + charset.name() + " · " + editor.getText().length() + " 字符";
        if (readOnly) {
            text += " · 只读（当前授权没有写权限，不能保存）";
        } else {
            text += dirty ? " · 未保存" : " · 已保存";
        }
        statusView.setText(text);
    }

    // ==================== 保存 ====================

    private void save() {
        if (readOnly) {
            Toast.makeText(this, "当前为只读授权，不能保存修改", Toast.LENGTH_SHORT).show();
            return;
        }
        if (loading) {
            return;
        }
        if (documentUri == null && isNew && file.exists() && file.length() > 0) {
            new LocalizedAlertDialogBuilder(this)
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
        if (readOnly) {
            return;
        }
        final String text = editor.getText().toString();
        statusView.setText("正在保存…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                long bytes = 0;
                try {
                    bytes = writeText(text);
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
                        if (documentUri == null) {
                            titleView.setText(file.getName());
                        }
                        dirty = false;
                        updateStatus();
                        Toast.makeText(FileEditorActivity.this,
                                "已保存（" + formatSize(finalBytes) + "）", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private long writeText(String text) throws IOException {
        // 双保险：只读模式下即使有其它入口调用到这里也绝不写入。
        if (readOnly) {
            throw new IOException("当前授权为只读，不能保存修改");
        }
        Charset target = charset == null ? StandardCharsets.UTF_8 : charset;
        byte[] bytes = text.getBytes(target);
        if (documentUri != null) {
            OutputStream out = getContentResolver().openOutputStream(documentUri, "wt");
            if (out == null) {
                throw new IOException("无法写入该文件（授权可能已失效）");
            }
            try {
                out.write(bytes);
                out.flush();
            } finally {
                out.close();
            }
            return bytes.length;
        }
        return TextFile.save(file, text, target);
    }

    private void handleBack() {
        if (readOnly || !dirty) {
            finish();
            return;
        }
        new LocalizedAlertDialogBuilder(this)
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
        if (readOnly) {
            dirty = false;
            finish();
            return;
        }
        final String text = editor.getText().toString();
        statusView.setText("正在保存…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    writeText(text);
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
