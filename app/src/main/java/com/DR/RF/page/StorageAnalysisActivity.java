package com.DR.RF.page;

import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.filelogic.DirAccess;
import com.DR.RF.filelogic.FileInspector;
import com.DR.RF.filelogic.PathInput;
import com.DR.RF.filelogic.ScanListener;
import com.DR.RF.filelogic.StorageAnalyzer;
import com.DR.RF.filelogic.TrashRoots;
import com.DR.RF.main.MainActivity;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * 0.1.17.0 存储空间分析：只读扫描一个目录，展示总大小 / 文件与文件夹数量、
 * 按类型占用（图片/视频/音频/文档/压缩包/安装包/其他）、最大的文件与一级子文件夹。
 * 点击条目可跳到所在文件夹；扫描可随时停止；不删除任何文件。
 */
public class StorageAnalysisActivity extends AppCompatActivity {

    private EditText etPath;
    private Button btnScan;
    private TextView tvStatus;
    private ProgressBar progress;
    private View summaryCard;
    private View categoriesCard;
    private View filesCard;
    private View dirsCard;
    private TextView tvSummary;
    private LinearLayout llCategories;
    private LinearLayout llFiles;
    private LinearLayout llDirs;
    private TextView tvFilesCount;

    private File homeDir;
    private volatile boolean scanning;
    private volatile boolean cancelRequested;
    private boolean showHidden = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_analysis);
        homeDir = Environment.getExternalStorageDirectory();

        View back = findViewById(R.id.btn_storage_back);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        etPath = findViewById(R.id.et_storage_path);
        btnScan = findViewById(R.id.btn_storage_scan);
        tvStatus = findViewById(R.id.tv_storage_status);
        progress = findViewById(R.id.pb_storage);
        summaryCard = findViewById(R.id.storage_summary_card);
        categoriesCard = findViewById(R.id.storage_categories_card);
        filesCard = findViewById(R.id.storage_files_card);
        dirsCard = findViewById(R.id.storage_dirs_card);
        tvSummary = findViewById(R.id.tv_storage_summary);
        llCategories = findViewById(R.id.ll_storage_categories);
        llFiles = findViewById(R.id.ll_storage_files);
        llDirs = findViewById(R.id.ll_storage_dirs);
        tvFilesCount = findViewById(R.id.tv_storage_files_count);

        String extra = getIntent() == null ? null : getIntent().getStringExtra("storage_dir");
        String initial = extra != null && !extra.trim().isEmpty()
                ? DirAccess.logicalPath(extra.trim())
                : DirAccess.logicalPath(homeDir);
        etPath.setText(initial);
        etPath.setSelection(etPath.getText().length());

        btnScan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scanning) {
                    cancelRequested = true;
                    btnScan.setEnabled(false);
                    btnScan.setText("正在停止…");
                    if (tvStatus != null) {
                        tvStatus.setText("正在停止分析…");
                    }
                } else {
                    beginScan();
                }
            }
        });
        etPath.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    if (!scanning) {
                        beginScan();
                    }
                    return true;
                }
                return false;
            }
        });
    }

    @Override
    protected void onDestroy() {
        cancelRequested = true;
        super.onDestroy();
    }

    private void beginScan() {
        if (scanning) {
            return;
        }
        String raw = etPath.getText() == null ? "" : etPath.getText().toString().trim();
        if (raw.isEmpty()) {
            etPath.setError("请输入要分析的目录");
            etPath.requestFocus();
            return;
        }
        PathInput.Resolution res = PathInput.resolve(raw, homeDir, homeDir);
        if (!res.isOk() || res.file == null) {
            etPath.setError(res.message == null ? "路径无效" : res.message);
            tvStatus.setText("路径无效：" + (res.message == null ? raw : res.message));
            return;
        }
        boolean zeroWidth = getSharedPreferences("settings", MODE_PRIVATE)
                .getBoolean("zero_width_enabled", false);
        File dir = DirAccess.resolveReadableDirectory(res.file, zeroWidth);
        if (dir == null) {
            String msg = "无法读取该目录（可能不存在或受系统权限限制）：\n" + DirAccess.logicalPath(res.file);
            tvStatus.setText(msg);
            Toast.makeText(this, "无法读取该目录", Toast.LENGTH_SHORT).show();
            return;
        }
        etPath.setText(DirAccess.logicalPath(dir));
        etPath.setSelection(etPath.getText().length());
        startAnalyze(dir);
    }

    private void startAnalyze(final File dir) {
        scanning = true;
        cancelRequested = false;
        btnScan.setEnabled(true);
        btnScan.setText("停止分析");
        progress.setVisibility(View.VISIBLE);
        summaryCard.setVisibility(View.GONE);
        categoriesCard.setVisibility(View.GONE);
        filesCard.setVisibility(View.GONE);
        dirsCard.setVisibility(View.GONE);
        tvStatus.setText("正在分析 " + DirAccess.logicalPath(dir) + " …");
        final File exclude = TrashRoots.get(this);
        final long startAt = System.currentTimeMillis();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final StorageAnalyzer.Result[] holder = new StorageAnalyzer.Result[1];
                try {
                    holder[0] = StorageAnalyzer.analyze(dir, 20, exclude, new ScanListener() {
                        private long lastPost = 0;

                        @Override
                        public void onProgress(final String message) {
                            long now = System.currentTimeMillis();
                            if (now - lastPost < 180) {
                                return;
                            }
                            lastPost = now;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isFinishing() && !isDestroyed() && scanning) {
                                        tvStatus.setText(message);
                                    }
                                }
                            });
                        }

                        @Override
                        public boolean isCancelled() {
                            return cancelRequested || isFinishing() || isDestroyed();
                        }
                    });
                } catch (Throwable t) {
                    holder[0] = null;
                }
                final StorageAnalyzer.Result result = holder[0];
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        scanning = false;
                        btnScan.setEnabled(true);
                        btnScan.setText("重新分析");
                        progress.setVisibility(View.GONE);
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (result == null) {
                            tvStatus.setText("分析失败：目录不可读或发生错误，请换一个目录重试。");
                            return;
                        }
                        render(result, System.currentTimeMillis() - startAt);
                    }
                });
            }
        }, "ws-storage-analyze").start();
    }

    private void render(StorageAnalyzer.Result r, long wallMs) {
        String path = DirAccess.logicalPath(r.root);
        if (r.cancelled) {
            tvStatus.setText("已停止分析（以下为已扫描的部分结果）。");
        } else if (r.truncated) {
            tvStatus.setText("目录内容很多，统计达到上限 / 时间上限，以下是部分结果（未统计全部）。");
        } else {
            tvStatus.setText("分析完成，用时 " + String.format(Locale.ROOT, "%.1f", Math.max(0.1, wallMs / 1000.0)) + " 秒。");
        }

        StringBuilder sb = new StringBuilder();
        sb.append("分析目录：").append(path).append('\n');
        sb.append("已统计：").append(FileInspector.humanSize(r.totalBytes)).append("（").append(r.totalBytes).append(" 字节）\n");
        sb.append("文件 ").append(r.fileCount).append(" 个 · 文件夹 ").append(r.dirCount).append(" 个\n");
        try {
            long total = r.root.getTotalSpace();
            long free = r.root.getUsableSpace();
            if (total > 0) {
                sb.append("所在存储：总容量 ").append(FileInspector.humanSize(total))
                        .append(" · 可用 ").append(FileInspector.humanSize(free));
            }
        } catch (Exception ignored) {
        }
        if (r.truncated) {
            sb.append("\n注：达到扫描上限，以上为部分统计。");
        }
        tvSummary.setText(sb.toString().trim());
        summaryCard.setVisibility(View.VISIBLE);

        // 分类占用
        llCategories.removeAllViews();
        boolean anyCategory = false;
        long maxCat = 0;
        for (String cat : FileInspector.CATEGORIES) {
            Long bytes = r.categoryBytes == null ? null : r.categoryBytes.get(cat);
            if (bytes != null && bytes > maxCat) {
                maxCat = bytes;
            }
        }
        if (r.totalBytes > 0 && r.categoryBytes != null) {
            for (final String cat : FileInspector.CATEGORIES) {
                long bytes = r.categoryBytes.get(cat) == null ? 0L : r.categoryBytes.get(cat);
                if (bytes <= 0) {
                    continue;
                }
                anyCategory = true;
                View row = LayoutInflater.from(this).inflate(R.layout.item_storage_category, llCategories, false);
                TextView name = row.findViewById(R.id.tv_cat_name);
                TextView value = row.findViewById(R.id.tv_cat_value);
                ProgressBar pb = row.findViewById(R.id.pb_cat);
                name.setText(cat);
                double pct = r.totalBytes <= 0 ? 0 : bytes * 100.0 / r.totalBytes;
                value.setText(FileInspector.humanSize(bytes) + " · " + String.format(Locale.ROOT, "%.1f%%", pct));
                pb.setProgress((int) Math.max(1, Math.min(100, Math.round(bytes * 100.0 / Math.max(1, maxCat)))));
                llCategories.addView(row);
            }
        }
        categoriesCard.setVisibility(anyCategory ? View.VISIBLE : View.GONE);

        // 最大文件
        llFiles.removeAllViews();
        List<File> files = r.largestFiles;
        if (files != null && !files.isEmpty()) {
            tvFilesCount.setText("Top " + files.size());
            for (int i = 0; i < files.size(); i++) {
                final File f = files.get(i);
                View row = LayoutInflater.from(this).inflate(R.layout.item_storage_entry, llFiles, false);
                bindEntry(row, i + 1, f.getName(), FileInspector.humanSize(f.length()),
                        DirAccess.logicalPath(f.getParentFile() == null ? f : f.getParentFile()));
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openPath(f);
                    }
                });
                llFiles.addView(row);
            }
            filesCard.setVisibility(View.VISIBLE);
        } else {
            filesCard.setVisibility(View.GONE);
        }

        // 最大文件夹
        llDirs.removeAllViews();
        List<StorageAnalyzer.DirSize> dirs = r.largestDirectories;
        if (dirs != null && !dirs.isEmpty()) {
            for (int i = 0; i < dirs.size(); i++) {
                final StorageAnalyzer.DirSize d = dirs.get(i);
                View row = LayoutInflater.from(this).inflate(R.layout.item_storage_entry, llDirs, false);
                bindEntry(row, i + 1, d.dir.getName() + "/", FileInspector.humanSize(d.bytes),
                        DirAccess.logicalPath(d.dir) + " · " + d.fileCount + " 个文件");
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openPath(d.dir);
                    }
                });
                llDirs.addView(row);
            }
            dirsCard.setVisibility(View.VISIBLE);
        } else {
            dirsCard.setVisibility(View.GONE);
        }
    }

    private void bindEntry(View row, int rank, String name, String size, String meta) {
        TextView tvRank = row.findViewById(R.id.tv_entry_rank);
        TextView tvName = row.findViewById(R.id.tv_entry_name);
        TextView tvSize = row.findViewById(R.id.tv_entry_size);
        TextView tvMeta = row.findViewById(R.id.tv_entry_meta);
        tvRank.setText(String.valueOf(rank));
        tvName.setText(name);
        tvSize.setText(size);
        tvMeta.setText(meta);
    }

    private void openPath(File target) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_PATH, DirAccess.logicalPath(target));
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }
}
