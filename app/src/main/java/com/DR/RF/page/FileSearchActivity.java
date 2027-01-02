package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.DR.RF.ui.Toast;
import com.DR.RF.ui.Motion;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.filelogic.FileSearchEngine;
import com.DR.RF.filelogic.OpenWithHelper;
import com.DR.RF.main.MainActivity;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 文件搜索页：在后台线程按文件名递归搜索，可随时停止，结果实时汇总。
 *
 * <p>交互约定：
 * <ul>
 *   <li>入口：MainActivity 工具栏放大镜 → 本页，extra {@link #EXTRA_START_DIR} 传当前目录；</li>
 *   <li>范围：默认「当前目录」（递归），可切到「整个存储」（外部存储根目录）；</li>
 *   <li>主按钮：搜索中变为红色「停止」；停止后保留已找到的结果，按钮恢复「开始搜索」；</li>
 *   <li>点击结果：文件夹回 MainActivity 定位并 finish；文件交给 {@link OpenWithHelper#openDefault}；</li>
 *   <li>长按结果：打开所在目录 / 复制路径 / 取消；</li>
 *   <li>返回或销毁：置取消标记并移除待处理 UI 回调，工作线程返回后不再碰界面。</li>
 * </ul>
 */
public class FileSearchActivity extends AppCompatActivity {

    /** 入口 extra：当前目录绝对路径（无效时回退到外部存储根目录） */
    public static final String EXTRA_START_DIR = "search_start_dir";

    private static final String STATUS_INITIAL = "输入关键字后开始搜索；搜索在后台进行，可随时停止";
    private static final String EMPTY_INITIAL =
            "输入文件名关键字后点击「开始搜索」\n支持匹配文件和文件夹名称，不区分大小写";
    private static final String EMPTY_SEARCHING = "正在后台搜索，找到的结果会显示在这里…";

    // 视图
    private EditText searchInput;
    private TextView scopeCurrentView;
    private TextView scopeAllView;
    private TextView rootPathView;
    private TextView statusView;
    private TextView emptyView;
    private ProgressBar progressBar;
    private Button actionButton;
    private ListView listView;
    private ImageView clearButton;
    private View searchBox;
    private View emptyStateContainer;

    // 线程 / 状态（主线程读写；工作线程只读 cancelFlag）
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelFlag = new AtomicBoolean(false);
    private final List<File> results = new ArrayList<File>();
    private ResultAdapter adapter;

    /** 是否正在搜索（含「正在停止…」阶段）；只在主线程修改，防止重复开线程 */
    private volatile boolean searching = false;
    /** 页面是否已销毁：工作线程投递的回调据此放弃更新界面 */
    private volatile boolean destroyed = false;

    private File startDir;
    private boolean wholeStorage = false;
    private String activeQuery = "";
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
    private int accentColor;
    private int primaryTextColor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_search);

        searchInput = findViewById(R.id.et_search_query);
        scopeCurrentView = findViewById(R.id.tv_scope_current);
        scopeAllView = findViewById(R.id.tv_scope_all);
        rootPathView = findViewById(R.id.tv_search_root_path);
        statusView = findViewById(R.id.tv_search_status);
        emptyView = findViewById(R.id.tv_search_empty);
        progressBar = findViewById(R.id.pb_search);
        actionButton = findViewById(R.id.btn_search_action);
        listView = findViewById(R.id.lv_search_results);
        clearButton = findViewById(R.id.btn_search_clear);
        searchBox = findViewById(R.id.search_box);
        emptyStateContainer = findViewById(R.id.search_empty_state);

        accentColor = ContextCompat.getColor(this, R.color.app_accent);
        primaryTextColor = ContextCompat.getColor(this, R.color.app_text_primary);

        startDir = resolveStartDir();
        wholeStorage = false;

        adapter = new ResultAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                onResultClick(position);
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= results.size()) {
                    return false;
                }
                showResultActions(results.get(position));
                return true;
            }
        });

        findViewById(R.id.btn_search_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelFlag.set(true);
                finish();
            }
        });

        scopeCurrentView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectScope(false);
            }
        });
        scopeAllView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectScope(true);
            }
        });

        actionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (searching) {
                    stopSearch();
                } else {
                    startSearch();
                }
            }
        });

        // 清空按钮（仅呈现层）：有输入时显示，点击清空输入框，不改变搜索状态
        clearButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchInput.setText("");
                searchInput.requestFocus();
            }
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateClearButton();
            }
        });
        // 聚焦时给玻璃搜索框加冰蓝描边（通过 selected 状态切换 ui_search_field）
        searchInput.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                searchBox.setSelected(hasFocus);
            }
        });
        searchBox.setSelected(searchInput.hasFocus());
        updateClearButton();

        // 输入法搜索键 / 实体回车键：开始搜索
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        handleImeSearch();
                    }
                    return true;
                }
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_GO) {
                    handleImeSearch();
                    return true;
                }
                return false;
            }
        });

        // 初始状态（与布局默认文本一致，这里再显式设置一次，避免资源被复用/恢复时不一致）
        statusView.setText(STATUS_INITIAL);
        emptyView.setText(EMPTY_INITIAL);
        updateScopeUi();
    }

    /** 清空按钮仅在有输入时显示（纯呈现层，不影响搜索状态） */
    private void updateClearButton() {
        if (clearButton == null || searchInput == null) {
            return;
        }
        CharSequence text = searchInput.getText();
        clearButton.setVisibility(text != null && text.length() > 0 ? View.VISIBLE : View.GONE);
    }

    // ===================== 根目录 / 范围 =====================

    /** 解析入口目录：EXTRA_START_DIR 无效（空 / 不存在 / 非目录）时回退到外部存储根目录 */
    private File resolveStartDir() {
        String extra = null;
        try {
            Intent intent = getIntent();
            if (intent != null) {
                extra = intent.getStringExtra(EXTRA_START_DIR);
            }
        } catch (RuntimeException ignored) {
            // 读取 extra 异常时走回退逻辑
        }
        if (extra != null && !extra.trim().isEmpty()) {
            try {
                File dir = new File(extra.trim());
                if (dir.isDirectory()) {
                    return dir.getAbsoluteFile();
                }
            } catch (SecurityException ignored) {
                // 无权限访问：回退到外部存储根目录
            }
        }
        return externalStorageRoot();
    }

    /** 外部存储根目录（通常为 /storage/emulated/0）；极端情况下取不到时用 / */
    private File externalStorageRoot() {
        try {
            File external = Environment.getExternalStorageDirectory();
            if (external != null) {
                return external;
            }
        } catch (RuntimeException ignored) {
            // 忽略，走兜底
        }
        return new File("/");
    }

    private File currentRoot() {
        return wholeStorage ? externalStorageRoot() : startDir;
    }

    private void selectScope(boolean whole) {
        if (destroyed || isFinishing()) {
            return;
        }
        if (searching) {
            Toast.makeText(this, cancelFlag.get()
                    ? "正在停止搜索，请稍候再切换范围" : "搜索进行中，请先停止再切换范围",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (wholeStorage == whole) {
            return;
        }
        wholeStorage = whole;
        updateScopeUi();
    }

    private void updateScopeUi() {
        updateChip(scopeCurrentView, !wholeStorage, "当前目录");
        updateChip(scopeAllView, wholeStorage, "整个存储");
        rootPathView.setText("搜索根目录：" + currentRoot().getAbsolutePath());
    }

    private void updateChip(TextView chip, boolean selected, String label) {
        chip.setText(label);
        if (selected) {
            chip.setBackgroundResource(R.drawable.search_chip_selected);
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        } else {
            chip.setBackgroundResource(R.drawable.search_chip_unselected);
            chip.setTextColor(primaryTextColor);
            chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        }
    }

    // ===================== 搜索控制 =====================

    private void handleImeSearch() {
        if (destroyed || isFinishing()) {
            return;
        }
        if (searching) {
            Toast.makeText(this, cancelFlag.get()
                    ? "正在停止，请稍候…" : "正在搜索中，请先点击「停止」",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        startSearch();
    }

    /** 开始搜索：清空旧结果、复位取消标记，在独立后台线程里调用引擎 */
    private void startSearch() {
        if (destroyed || isFinishing()) {
            return;
        }
        // 搜索中不能重复开线程（主按钮此时是「停止」，这里再兜底一次）
        if (searching) {
            return;
        }
        final String keyword = searchInput.getText() == null
                ? "" : searchInput.getText().toString().trim();
        if (keyword.isEmpty()) {
            Toast.makeText(this, "请输入文件名关键字", Toast.LENGTH_SHORT).show();
            searchInput.requestFocus();
            return;
        }

        hideKeyboard();

        // 清空旧结果与取消标记
        cancelFlag.set(false);
        activeQuery = keyword;
        results.clear();
        adapter.notifyDataSetChanged();
        listView.setVisibility(View.GONE);
        emptyStateContainer.setVisibility(View.VISIBLE);
        emptyView.setVisibility(View.VISIBLE);
        emptyView.setText(EMPTY_SEARCHING);

        // 锁定本次搜索参数：之后切换范围/修改关键字不影响正在跑的这一轮
        final List<File> roots = Collections.singletonList(currentRoot());

        // 进入「搜索中」状态
        searching = true;
        statusView.setText("正在后台搜索… 已扫描 0 项，找到 0 个");
        progressBar.setVisibility(View.VISIBLE);
        actionButton.setText("停止");
        actionButton.setTextColor(Color.WHITE);
        actionButton.setBackgroundResource(R.drawable.search_bg_stop_button);
        actionButton.setAlpha(1f);
        actionButton.setEnabled(true);

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                FileSearchEngine.Outcome outcome = null;
                String error = null;
                try {
                    outcome = FileSearchEngine.search(
                            roots,
                            keyword,
                            FileSearchEngine.DEFAULT_MAX_RESULTS,
                            new FileSearchEngine.CancelSignal() {
                                @Override
                                public boolean isCancelled() {
                                    return cancelFlag.get();
                                }
                            },
                            new FileSearchEngine.ProgressListener() {
                                @Override
                                public void onProgress(final int scanned, final int matched, String currentPath) {
                                    // 后台线程回调 → 切回主线程更新；停止中/已销毁则忽略
                                    uiHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (destroyed || isFinishing() || isDestroyed()) {
                                                return;
                                            }
                                            if (!searching || cancelFlag.get()) {
                                                // 「正在停止…」或已结束：不要用进度覆盖状态
                                                return;
                                            }
                                            statusView.setText("正在后台搜索… 已扫描 " + scanned
                                                    + " 项，找到 " + matched + " 个");
                                        }
                                    });
                                }
                            });
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                }
                final FileSearchEngine.Outcome finalOutcome = outcome;
                final String finalError = error;
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        onSearchFinished(finalOutcome, finalError);
                    }
                });
            }
        }, "file-search");
        worker.start();
    }

    /** 点「停止」：立即置取消标记并切到「正在停止…」，等引擎返回后收尾 */
    private void stopSearch() {
        if (destroyed || isFinishing() || !searching) {
            return;
        }
        cancelFlag.set(true);
        statusView.setText("正在停止…");
        // 红色按钮显示「停止中…」并暂时禁用，避免重复点击；引擎返回后恢复「开始搜索」
        actionButton.setText("停止中…");
        actionButton.setEnabled(false);
        actionButton.setAlpha(0.75f);
        progressBar.setVisibility(View.VISIBLE);
    }

    /** 工作线程结束（返回结果或异常）后的主线程收尾 */
    private void onSearchFinished(FileSearchEngine.Outcome outcome, String error) {
        searching = false;
        cancelFlag.set(false);

        // 页面已销毁 / 正在关闭：不碰任何界面
        if (destroyed || isFinishing() || isDestroyed()) {
            return;
        }

        // 恢复主按钮为「开始搜索」
        progressBar.setVisibility(View.GONE);
        actionButton.setEnabled(true);
        actionButton.setAlpha(1f);
        actionButton.setText("开始搜索");
        actionButton.setTextColor(Color.WHITE);
        actionButton.setBackgroundResource(R.drawable.bg_button_primary);

        if (outcome == null) {
            results.clear();
            adapter.notifyDataSetChanged();
            listView.setVisibility(View.GONE);
            emptyStateContainer.setVisibility(View.VISIBLE);
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setText("搜索出错，请重试" + (error == null || error.isEmpty() ? "" : "\n" + error));
            statusView.setText("搜索出错，请重试" + (error == null || error.isEmpty() ? "" : "：" + error));
            return;
        }

        // 用引擎返回的结果（取消时是已找到的部分结果）替换列表
        results.clear();
        results.addAll(outcome.matches);
        adapter.notifyDataSetChanged();

        int found = outcome.matches.size();
        int scanned = outcome.scanned;
        String elapsed = String.format(Locale.ROOT, "%.1f", outcome.elapsedMs / 1000.0);
        int maxResults = FileSearchEngine.DEFAULT_MAX_RESULTS;

        if (outcome.cancelled) {
            statusView.setText("已停止：已扫描 " + scanned + " 项，找到 " + found + " 个");
            if (found == 0) {
                emptyView.setText("已停止，尚未找到匹配的文件或文件夹\n可以调整关键字或范围后重新搜索");
            }
        } else if (found == 0) {
            statusView.setText("没有找到匹配的文件或文件夹（已扫描 " + scanned + " 项）");
            emptyView.setText("没有找到匹配的文件或文件夹\n可以换个关键字，或把范围切换为「整个存储」再试");
        } else if (outcome.truncated) {
            statusView.setText("搜索完成：找到 " + found + " 个（已扫描 " + scanned + " 项，用时 " + elapsed
                    + " 秒），结果较多，只显示前 " + maxResults + " 个");
            Toast.makeText(this, "结果较多，只显示前 " + maxResults + " 个", Toast.LENGTH_SHORT).show();
        } else {
            statusView.setText("搜索完成：找到 " + found + " 个（已扫描 " + scanned + " 项，用时 " + elapsed + " 秒）");
        }

        if (found > 0) {
            listView.setVisibility(View.VISIBLE);
            emptyStateContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.GONE);
            if (listView.getFirstVisiblePosition() != 0) {
                listView.setSelection(0);
            }
            // 0.1.26.0：搜索结果出来时错峰入场。
            Motion.staggerList(listView);
        } else {
            listView.setVisibility(View.GONE);
            emptyStateContainer.setVisibility(View.VISIBLE);
            emptyView.setVisibility(View.VISIBLE);
        }
    }

    // ===================== 结果点击 / 长按 =====================

    private void onResultClick(int position) {
        if (position < 0 || position >= results.size()) {
            return;
        }
        File file = results.get(position);
        if (file == null) {
            return;
        }
        boolean isDir;
        try {
            isDir = file.isDirectory();
        } catch (SecurityException e) {
            isDir = false;
        }
        if (isDir) {
            // 文件夹：回 MainActivity 定位并 finish
            openInMainActivity(file);
        } else {
            // 文件：按设置里的默认打开方式（文本 → 内置编辑器；其它 → 文件信息/其它应用/Whale）
            OpenWithHelper.openDefault(this, file);
        }
    }

    private void showResultActions(final File file) {
        if (file == null || destroyed || isFinishing()) {
            return;
        }
        final String[] actions = new String[]{"打开所在目录", "复制路径"};
        new LocalizedAlertDialogBuilder(this)
                .setTitle(file.getName())
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            openContainingDirectory(file);
                        } else if (which == 1) {
                            copyPath(file);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 打开所在目录：目录 = 自身；文件 = 父目录 → 回 MainActivity 定位 */
    private void openContainingDirectory(File result) {
        if (result == null) {
            return;
        }
        File dir;
        if (result.isDirectory()) {
            dir = result;
        } else {
            dir = result.getParentFile();
        }
        if (dir == null) {
            Toast.makeText(this, "找不到所在目录", Toast.LENGTH_SHORT).show();
            return;
        }
        openInMainActivity(dir);
    }

    /** 通过 MainActivity.EXTRA_OPEN_PATH 让主页面定位到该目录，然后关闭搜索页 */
    private void openInMainActivity(File dir) {
        if (dir == null) {
            Toast.makeText(this, "找不到所在目录", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (!dir.exists() || !dir.isDirectory()) {
                Toast.makeText(this, "目录已不存在：" + dir.getAbsolutePath(), Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_OPEN_PATH, dir.getAbsolutePath());
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            finish();
        } catch (RuntimeException e) {
            Toast.makeText(this, "无法返回文件列表：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void copyPath(File file) {
        if (file == null) {
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                Toast.makeText(this, "复制失败：剪贴板不可用", Toast.LENGTH_SHORT).show();
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("文件路径", file.getAbsolutePath()));
            Toast.makeText(this, "已复制路径", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            Toast.makeText(this, "复制失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ===================== 生命周期 =====================

    @Override
    public void onBackPressed() {
        // 返回：先请求取消，避免工作线程继续跑；onDestroy 里还会再兜底一次
        cancelFlag.set(true);
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        // 销毁：置取消标记 + 丢弃未执行的 UI 回调；工作线程返回后不会再更新界面
        destroyed = true;
        cancelFlag.set(true);
        searching = false;
        uiHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
            searchInput.clearFocus();
        } catch (RuntimeException ignored) {
            // 收起输入法失败不影响搜索
        }
    }

    // ===================== 格式化 / 高亮 =====================

    /** 把文件名里与关键字匹配的片段标成强调色 + 粗体（忽略大小写，全部出现位置） */
    private CharSequence highlightName(String name, String query) {
        if (name == null) {
            return "";
        }
        String keyword = query == null ? "" : query.trim();
        int klen = keyword.length();
        int nlen = name.length();
        if (klen == 0 || nlen == 0 || klen > nlen) {
            return name;
        }
        SpannableString spannable = new SpannableString(name);
        boolean any = false;
        int i = 0;
        while (i + klen <= nlen) {
            if (name.regionMatches(true, i, keyword, 0, klen)) {
                spannable.setSpan(new ForegroundColorSpan(accentColor), i, i + klen,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spannable.setSpan(new StyleSpan(Typeface.BOLD), i, i + klen,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                any = true;
                i += klen;
            } else {
                i++;
            }
        }
        return any ? spannable : name;
    }

    private static String formatSize(long bytes) {
        if (bytes < 0) {
            return "未知大小";
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        double gb = mb / 1024.0;
        return String.format(Locale.ROOT, "%.2f GB", gb);
    }

    private String formatTime(long millis) {
        if (millis <= 0L) {
            return "未知";
        }
        try {
            return timeFormat.format(new Date(millis));
        } catch (RuntimeException e) {
            return "未知";
        }
    }

    // ===================== 结果适配器 =====================

    private final class ResultAdapter extends BaseAdapter {
        private LayoutInflater inflater;

        @Override
        public int getCount() {
            return results.size();
        }

        @Override
        public Object getItem(int position) {
            return results.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                if (inflater == null) {
                    inflater = LayoutInflater.from(FileSearchActivity.this);
                }
                convertView = inflater.inflate(R.layout.list_item_search_result, parent, false);
            }
            // 0.1.26.0：搜索结果错峰入场后，复用行复原透明度/位移。
            convertView.setAlpha(1f);
            convertView.setTranslationY(0f);
            File file = results.get(position);
            ImageView iconView = convertView.findViewById(R.id.iv_search_icon);
            TextView nameView = convertView.findViewById(R.id.tv_search_name);
            TextView dirView = convertView.findViewById(R.id.tv_search_dir);
            TextView metaView = convertView.findViewById(R.id.tv_search_meta);

            boolean isDir;
            try {
                isDir = file.isDirectory();
            } catch (SecurityException e) {
                isDir = false;
            }

            String name;
            try {
                name = file.getName();
            } catch (SecurityException e) {
                name = null;
            }
            if (name == null || name.isEmpty()) {
                name = file.getAbsolutePath();
            }
            bindResultIcon(iconView, isDir, name);
            nameView.setText(highlightName(name, activeQuery));

            String dirPath;
            try {
                File parentDir = file.getParentFile();
                dirPath = parentDir == null ? "/" : parentDir.getAbsolutePath();
            } catch (SecurityException e) {
                dirPath = "/";
            }
            dirView.setText("所在目录：" + dirPath);

            long modified = 0L;
            try {
                modified = file.lastModified();
            } catch (SecurityException ignored) {
                // 取不到修改时间时显示「未知」
            }
            String timeText = formatTime(modified);
            if (isDir) {
                metaView.setText("文件夹 · 修改时间 " + timeText);
            } else {
                long size = 0L;
                try {
                    size = file.length();
                } catch (SecurityException ignored) {
                    size = -1L;
                }
                metaView.setText(formatSize(size) + " · 修改时间 " + timeText);
            }
            return convertView;
        }

        /** 结果图标：按文件夹 / 扩展名映射到 bg_type_* 彩色圆角方块 + ic_type_* 图标（纯呈现） */
        private void bindResultIcon(ImageView iconView, boolean isDir, String name) {
            int bgRes;
            int iconRes;
            int tintRes;
            if (isDir) {
                bgRes = R.drawable.bg_type_folder;
                iconRes = R.drawable.ic_type_folder;
                tintRes = R.color.type_folder_icon;
            } else {
                String ext = extensionOf(name);
                if (isOneOf(ext, "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "heif",
                        "ico", "tif", "tiff", "raw")) {
                    bgRes = R.drawable.bg_type_image;
                    iconRes = R.drawable.ic_type_image;
                    tintRes = R.color.type_image_icon;
                } else if (isOneOf(ext, "mp3", "wav", "flac", "aac", "ogg", "m4a", "wma", "amr",
                        "mid", "midi", "opus")) {
                    bgRes = R.drawable.bg_type_audio;
                    iconRes = R.drawable.ic_type_audio;
                    tintRes = R.color.type_audio_icon;
                } else if (isOneOf(ext, "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "3gp",
                        "m4v", "mpg", "mpeg", "ts")) {
                    bgRes = R.drawable.bg_type_video;
                    iconRes = R.drawable.ic_type_video;
                    tintRes = R.color.type_video_icon;
                } else if (isOneOf(ext, "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz",
                        "txz", "iso", "jar", "lz4", "zst")) {
                    bgRes = R.drawable.bg_type_archive;
                    iconRes = R.drawable.ic_type_archive;
                    tintRes = R.color.type_archive_icon;
                } else if (isOneOf(ext, "apk", "xapk", "apks", "aab")) {
                    bgRes = R.drawable.bg_type_apk;
                    iconRes = R.drawable.ic_type_apk;
                    tintRes = R.color.type_apk_icon;
                } else if (isOneOf(ext, "txt", "md", "markdown", "pdf", "doc", "docx", "xls",
                        "xlsx", "ppt", "pptx", "csv", "rtf", "json", "xml", "html", "htm", "log",
                        "yaml", "yml", "ini", "conf", "properties", "java", "kt", "js", "ts", "py",
                        "c", "cpp", "h", "hpp", "sh", "css", "sql")) {
                    bgRes = R.drawable.bg_type_doc;
                    iconRes = R.drawable.ic_type_doc;
                    tintRes = R.color.type_doc_icon;
                } else {
                    bgRes = R.drawable.bg_type_other;
                    iconRes = R.drawable.ic_type_other;
                    tintRes = R.color.type_other_icon;
                }
            }
            iconView.setBackgroundResource(bgRes);
            iconView.setImageResource(iconRes);
            iconView.setImageTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(FileSearchActivity.this, tintRes)));
        }

        /** 取小写扩展名；隐藏文件（无扩展名）返回空串 */
        private String extensionOf(String name) {
            if (name == null) {
                return "";
            }
            int dot = name.lastIndexOf('.');
            if (dot <= 0 || dot >= name.length() - 1) {
                return "";
            }
            return name.substring(dot + 1).toLowerCase(Locale.ROOT);
        }

        private boolean isOneOf(String value, String... candidates) {
            for (String candidate : candidates) {
                if (candidate.equals(value)) {
                    return true;
                }
            }
            return false;
        }
    }
}
