package com.DR.RF.page;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;

import com.DR.RF.R;
import com.DR.RF.filelogic.TextFile;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 通过 SAF（系统文件选择器）授权的目录浏览器。
 *
 * 主要用途：在 Android 11+ 上访问 /sdcard/Android/data —— 普通 File API 被系统禁止，
 * 但用「零宽字符 β」让 DocumentsUI 选择该目录后，App 就能通过 content:// URI 读写。
 */
public class SafBrowserActivity extends AppCompatActivity {

    public static final String EXTRA_TREE_URI = "tree_uri";
    public static final String PREF_TREE_URI = "saf_data_tree_uri";

    private ListView listView;
    private TextView pathView;
    private TextView emptyView;

    private DocumentFile root;
    private DocumentFile current;
    private Uri treeUri;
    private final Deque<DocumentFile> stack = new ArrayDeque<>();
    private final List<DocumentFile> entries = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_saf_browser);

        listView = findViewById(R.id.saf_list);
        pathView = findViewById(R.id.saf_path);
        emptyView = findViewById(R.id.saf_empty);

        String uriString = getIntent().getStringExtra(EXTRA_TREE_URI);
        if (uriString == null || uriString.isEmpty()) {
            SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
            uriString = prefs.getString(PREF_TREE_URI, null);
        }
        if (uriString == null || uriString.isEmpty()) {
            showNoPermission();
            return;
        }
        treeUri = Uri.parse(uriString);
        root = DocumentFile.fromTreeUri(this, treeUri);
        if (root == null || !root.exists() || !root.isDirectory()) {
            new AlertDialog.Builder(this)
                    .setTitle("没有访问权限")
                    .setMessage("授权可能已失效。请到「设置 → Android/data 授权（β）」重新选择目录。")
                    .setPositiveButton("知道", null)
                    .setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                        @Override
                        public void onDismiss(android.content.DialogInterface dialog) {
                            finish();
                        }
                    })
                    .show();
            return;
        }
        current = root;
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= entries.size()) {
                    return;
                }
                DocumentFile selected = entries.get(position);
                if (selected.isDirectory()) {
                    stack.push(current);
                    current = selected;
                    loadCurrent();
                } else {
                    openFile(selected);
                }
            }
        });
        findViewById(R.id.btn_saf_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goUp();
            }
        });
        loadCurrent();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    private void showNoPermission() {
        new AlertDialog.Builder(this)
                .setTitle("尚未授权")
                .setMessage("请先到「设置 → 零宽字符 β：Android/data 授权」"
                        + "通过系统文件选择器选择 Android/data 目录。")
                .setPositiveButton("去设置", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        startActivity(new Intent(SafBrowserActivity.this, SettingsActivity.class));
                        finish();
                    }
                })
                .setNegativeButton("取消", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        finish();
                    }
                })
                .show();
    }

    private void loadCurrent() {
        pathView.setText(buildPath());
        entries.clear();
        List<String> labels = new ArrayList<>();
        DocumentFile[] children = current.listFiles();
        List<DocumentFile> sorted = new ArrayList<>();
        if (children != null) {
            Collections.addAll(sorted, children);
        }
        Collections.sort(sorted, new Comparator<DocumentFile>() {
            @Override
            public int compare(DocumentFile a, DocumentFile b) {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                String na = a.getName() == null ? "" : a.getName();
                String nb = b.getName() == null ? "" : b.getName();
                return na.toLowerCase(Locale.ROOT).compareTo(nb.toLowerCase(Locale.ROOT));
            }
        });
        for (DocumentFile child : sorted) {
            entries.add(child);
            String name = child.getName() == null ? "(未命名)" : child.getName();
            if (child.isDirectory()) {
                labels.add("📁 " + name);
            } else {
                labels.add("📄 " + name + "    " + formatSize(child.length()));
            }
        }
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
        emptyView.setVisibility(labels.isEmpty() ? View.VISIBLE : View.GONE);
        listView.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String buildPath() {
        if (current == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (DocumentFile dir : stack) {
            sb.insert(0, "/" + safeName(dir));
        }
        sb.append('/').append(safeName(current));
        return sb.toString();
    }

    private static String safeName(DocumentFile file) {
        String name = file == null ? null : file.getName();
        return name == null ? "?" : name;
    }

    private void goUp() {
        if (!stack.isEmpty()) {
            current = stack.pop();
            loadCurrent();
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        goUp();
    }

    /** 先探测是否文本，再交给编辑器按 content:// 打开 */
    private void openFile(final DocumentFile file) {
        if (file.length() > TextFile.EDITOR_LIMIT) {
            Toast.makeText(this, "文件超过 2MB，编辑器不支持", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "正在打开…", Toast.LENGTH_SHORT).show();
        io.execute(new Runnable() {
            @Override
            public void run() {
                boolean binary = false;
                String error = null;
                try {
                    InputStream in = getContentResolver().openInputStream(file.getUri());
                    if (in == null) {
                        error = "无法读取文件";
                    } else {
                        try {
                            byte[] head = TextFile.readBytes(in, 4096);
                            binary = TextFile.looksBinary(head);
                        } finally {
                            in.close();
                        }
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final boolean finalBinary = binary;
                final String finalError = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        if (finalError != null) {
                            Toast.makeText(SafBrowserActivity.this, finalError, Toast.LENGTH_SHORT).show();
                        } else if (finalBinary) {
                            Toast.makeText(SafBrowserActivity.this,
                                    "这是二进制文件，暂不支持编辑", Toast.LENGTH_SHORT).show();
                        } else {
                            Intent intent = new Intent(SafBrowserActivity.this, FileEditorActivity.class);
                            intent.putExtra(FileEditorActivity.EXTRA_URI, file.getUri().toString());
                            startActivity(intent);
                        }
                    }
                });
            }
        });
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
