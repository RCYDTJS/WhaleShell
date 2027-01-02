package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.filelogic.DirAccess;
import com.DR.RF.filelogic.DuplicateFinder;
import com.DR.RF.filelogic.FileInspector;
import com.DR.RF.filelogic.PathInput;
import com.DR.RF.filelogic.ScanListener;
import com.DR.RF.filelogic.TrashManager;
import com.DR.RF.filelogic.TrashRoots;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 0.1.17.0 重复文件查找：按文件大小分组后计算 SHA-256，内容完全相同的文件成组展示。
 * 默认每组保留第一个，其余副本已勾选；可自行调整后一次性「移到回收站」（可恢复）。
 * 只读扫描，可随时停止；清理动作在后台线程执行，完成后自动重新扫描。
 */
public class DuplicateFilesActivity extends AppCompatActivity {

    public static final String EXTRA_DIR = "dup_dir";
    /** 一次最多展示多少组（其余只计入总分；避免结果过多卡顿） */
    private static final int MAX_GROUPS = 100;
    /** 每组最多渲染多少个副本行；超过的视为「超大重复组」，默认不勾选，防止误删几千个文件 */
    private static final int MAX_FILES_PER_GROUP = 30;

    private EditText etPath;
    private Button btnScan;
    private Button btnTrash;
    private TextView tvStatus;
    private TextView tvSummary;
    private TextView tvEmpty;
    private ProgressBar progress;
    private LinearLayout llGroups;
    private ScrollView scrollView;

    private File homeDir;
    private File baseDir;
    private File scanDir;
    private File trashRoot;

    private final List<DuplicateFinder.Group> groups = new ArrayList<DuplicateFinder.Group>();
    private final Set<String> selected = new LinkedHashSet<String>();

    private volatile boolean scanning;
    private volatile boolean cancelRequested;
    private boolean moving;
    private boolean hasScanned;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_duplicate_files);
        homeDir = Environment.getExternalStorageDirectory();
        trashRoot = TrashRoots.get(this);

        View back = findViewById(R.id.btn_dup_back);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        scrollView = findViewById(R.id.dup_scroll);
        etPath = findViewById(R.id.et_dup_path);
        btnScan = findViewById(R.id.btn_dup_scan);
        btnTrash = findViewById(R.id.btn_dup_trash);
        tvStatus = findViewById(R.id.tv_dup_status);
        tvSummary = findViewById(R.id.tv_dup_summary);
        tvEmpty = findViewById(R.id.tv_dup_empty);
        progress = findViewById(R.id.pb_dup);
        llGroups = findViewById(R.id.ll_dup_groups);

        String extra = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_DIR);
        File initial = homeDir;
        if (extra != null && !extra.trim().isEmpty()) {
            File f = new File(extra.trim());
            if (f.isDirectory()) {
                initial = f;
            }
        }
        baseDir = initial;
        etPath.setText(DirAccess.logicalPath(initial));
        etPath.setSelection(etPath.getText().length());

        btnScan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scanning) {
                    cancelRequested = true;
                    btnScan.setEnabled(false);
                    btnScan.setText("正在停止…");
                    tvStatus.setText("正在停止扫描…");
                } else {
                    beginScan();
                }
            }
        });
        etPath.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if ((actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) && !scanning) {
                    beginScan();
                    return true;
                }
                return false;
            }
        });
        btnTrash.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmMoveSelected();
            }
        });
        updateTrashButton();
    }

    @Override
    protected void onDestroy() {
        cancelRequested = true;
        super.onDestroy();
    }

    private void beginScan() {
        if (scanning || moving) {
            return;
        }
        String raw = etPath.getText() == null ? "" : etPath.getText().toString().trim();
        if (raw.isEmpty()) {
            etPath.setError("请输入要扫描的目录");
            etPath.requestFocus();
            return;
        }
        PathInput.Resolution res = PathInput.resolve(raw, baseDir, homeDir);
        if (!res.isOk() || res.file == null) {
            etPath.setError(res.message == null ? "路径无效" : res.message);
            tvStatus.setText("路径无效：" + (res.message == null ? raw : res.message));
            return;
        }
        boolean zeroWidth = getSharedPreferences("settings", MODE_PRIVATE)
                .getBoolean("zero_width_enabled", false);
        File dir = DirAccess.resolveReadableDirectory(res.file, zeroWidth);
        if (dir == null) {
            tvStatus.setText("无法读取该目录（可能不存在或受系统权限限制）：\n" + DirAccess.logicalPath(res.file));
            Toast.makeText(this, "无法读取该目录", Toast.LENGTH_SHORT).show();
            return;
        }
        etPath.setText(DirAccess.logicalPath(dir));
        etPath.setSelection(etPath.getText().length());
        baseDir = dir;
        startScan(dir);
    }

    private void startScan(final File dir) {
        scanning = true;
        cancelRequested = false;
        scanDir = dir;
        hasScanned = false;
        groups.clear();
        selected.clear();
        llGroups.removeAllViews();
        tvSummary.setVisibility(View.GONE);
        tvEmpty.setVisibility(View.GONE);
        btnScan.setEnabled(true);
        btnScan.setText("停止扫描");
        progress.setVisibility(View.VISIBLE);
        tvStatus.setText("正在扫描 " + DirAccess.logicalPath(dir) + " …");
        updateTrashButton();
        final File exclude = trashRoot;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final DuplicateFinder.Result[] holder = new DuplicateFinder.Result[1];
                try {
                    holder[0] = DuplicateFinder.find(dir, 0L, MAX_GROUPS, exclude, new ScanListener() {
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
                final DuplicateFinder.Result result = holder[0];
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        scanning = false;
                        btnScan.setEnabled(true);
                        btnScan.setText("重新扫描");
                        progress.setVisibility(View.GONE);
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        hasScanned = true;
                        renderResult(result);
                    }
                });
            }
        }, "ws-duplicate-scan").start();
    }

    private void renderResult(DuplicateFinder.Result result) {
        groups.clear();
        selected.clear();
        llGroups.removeAllViews();
        if (result == null) {
            tvStatus.setText("扫描失败：目录不可读或发生错误，请换一个目录重试。");
            tvEmpty.setText("扫描失败，请换一个目录重试");
            tvEmpty.setVisibility(View.VISIBLE);
            updateTrashButton();
            return;
        }
        groups.addAll(result.groups);
        StringBuilder head = new StringBuilder();
        if (result.cancelled) {
            tvStatus.setText("已停止扫描（以下为已找到的部分结果）。");
        } else if (result.truncated) {
            tvStatus.setText("文件很多，扫描达到上限 / 时间上限，结果可能不完整。");
        } else {
            tvStatus.setText("扫描完成：已检查 " + result.scannedFiles + " 个文件，校验 "
                    + result.hashedFiles + " 个候选。");
        }
        if (result.totalGroups == 0) {
            tvSummary.setVisibility(View.GONE);
            tvEmpty.setVisibility(View.VISIBLE);
            tvEmpty.setText(result.cancelled
                    ? "已停止扫描，目前没有发现重复文件。"
                    : "没有发现重复文件 🎉\n同一目录里没有内容完全相同的文件");
            updateTrashButton();
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        head.append("共找到 ").append(result.totalGroups).append(" 组重复文件，可释放 ")
                .append(FileInspector.humanSize(result.duplicateBytes));
        if (result.truncated) {
            head.append("\n（文件很多，达到扫描上限 / 时间上限，结果可能不完整）");
        }
        if (result.cancelled) {
            head.append("\n（已停止扫描，以下为已找到的部分结果）");
        }
        if (result.groups.size() < result.totalGroups) {
            head.append("\n仅显示前 ").append(result.groups.size()).append(" 组（按可释放空间从大到小）");
        }
        tvSummary.setText(head.toString());
        tvSummary.setVisibility(View.VISIBLE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (int gi = 0; gi < result.groups.size(); gi++) {
            final DuplicateFinder.Group group = result.groups.get(gi);
            View card = inflater.inflate(R.layout.item_dup_group, llGroups, false);
            TextView title = card.findViewById(R.id.tv_group_title);
            TextView wasted = card.findViewById(R.id.tv_group_wasted);
            TextView hint = card.findViewById(R.id.tv_group_hint);
            LinearLayout filesBox = card.findViewById(R.id.ll_group_files);
            int totalInGroup = group.files.size();
            int shown = Math.min(totalInGroup, MAX_FILES_PER_GROUP);
            boolean huge = totalInGroup > MAX_FILES_PER_GROUP;
            title.setText("重复组 " + (gi + 1) + " · 每个 " + FileInspector.humanSize(group.size)
                    + " · " + totalInGroup + " 个副本");
            wasted.setText("可释放 " + FileInspector.humanSize(group.wastedBytes()));
            if (huge) {
                hint.setText("共 " + totalInGroup + " 个副本，仅显示前 " + shown
                        + " 个；为安全起见默认不勾选，请逐个勾选要移入回收站的副本：");
            } else {
                hint.setText("默认每组保留第一个；勾选要移入回收站的副本：");
            }
            for (int fi = 0; fi < shown; fi++) {
                final File file = group.files.get(fi);
                final String path = file.getAbsolutePath();
                View row = inflater.inflate(R.layout.item_dup_file, filesBox, false);
                CheckBox cb = row.findViewById(R.id.cb_dup_file);
                TextView name = row.findViewById(R.id.tv_dup_file_name);
                TextView dir = row.findViewById(R.id.tv_dup_file_path);
                name.setText(file.getName());
                dir.setText(DirAccess.logicalPath(file.getParentFile() == null ? file : file.getParentFile()));
                // 默认每组保留第一个；其余副本勾选（将移入回收站）。
                // 超大重复组（> MAX_FILES_PER_GROUP 个）默认全部不勾选，避免一键误移几千个文件。
                boolean checkedByDefault = !huge && fi > 0;
                cb.setChecked(checkedByDefault);
                if (checkedByDefault) {
                    selected.add(path);
                }
                cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        if (isChecked) {
                            selected.add(path);
                        } else {
                            selected.remove(path);
                        }
                        updateTrashButton();
                    }
                });
                filesBox.addView(row);
            }
            if (huge) {
                TextView more = new TextView(this);
                more.setText("…还有 " + (totalInGroup - shown) + " 个副本未显示。本页每组最多列出 "
                        + MAX_FILES_PER_GROUP
                        + " 个；可先用 AI 的 find_duplicate_files 查看，或到文件页手动处理。");
                more.setTextSize(10.5f);
                more.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
                more.setLineSpacing(0f, 1.15f);
                more.setPadding(0, dp(6), 0, dp(4));
                filesBox.addView(more);
            }
            llGroups.addView(card);
        }
        updateTrashButton();
    }

    private void updateTrashButton() {
        if (btnTrash == null) {
            return;
        }
        int n = selected.size();
        btnTrash.setText("移到回收站（选中 " + n + " 项）");
        boolean enabled = n > 0 && !moving && !scanning;
        btnTrash.setEnabled(enabled);
        btnTrash.setAlpha(enabled ? 1f : 0.55f);
    }

    private void confirmMoveSelected() {
        if (selected.isEmpty() || moving || scanning) {
            return;
        }
        final List<String> paths = new ArrayList<String>(selected);
        new LocalizedAlertDialogBuilder(this)
                .setTitle("移到回收站")
                .setMessage("将选中的 " + paths.size() + " 个文件移入回收站？\n\n"
                        + "· 默认每组保留的第一个文件不会被选中（除非你手动勾选）；\n"
                        + "· 可在侧边栏「回收站」中恢复或彻底删除；\n"
                        + "· 回收站位于 App 专属目录，卸载应用或清除数据会一起删除。")
                .setPositiveButton("移入回收站", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        moveToTrash(paths);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void moveToTrash(final List<String> paths) {
        if (moving) {
            return;
        }
        moving = true;
        updateTrashButton();
        tvStatus.setText("正在移入回收站（" + paths.size() + " 项）…");
        final File root = trashRoot;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int[] counts = new int[2];
                final String[] firstError = new String[1];
                for (String path : paths) {
                    File f = new File(path);
                    if (!f.exists()) {
                        counts[1]++;
                        continue;
                    }
                    try {
                        TrashManager.moveToTrash(f, root);
                        counts[0]++;
                    } catch (Exception e) {
                        counts[1]++;
                        if (firstError[0] == null) {
                            firstError[0] = e.getMessage();
                        }
                    }
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        moving = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        selected.clear();
                        String msg = "已移到回收站：" + counts[0] + " 项";
                        if (counts[1] > 0) {
                            msg += "；失败 " + counts[1] + " 项"
                                    + (firstError[0] == null ? "" : "（" + firstError[0] + "）");
                        }
                        Toast.makeText(DuplicateFilesActivity.this, msg, Toast.LENGTH_LONG).show();
                        // 自动重新扫描，显示剩余重复文件
                        startScan(scanDir == null ? baseDir : scanDir);
                    }
                });
            }
        }, "ws-duplicate-trash").start();
    }
}
