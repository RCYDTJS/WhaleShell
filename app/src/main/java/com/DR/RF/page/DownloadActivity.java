package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.download.DownloadCenter;
import com.DR.RF.download.DownloadService;
import com.DR.RF.download.DownloadUtils;
import com.DR.RF.download.MultiThreadDownloader;
import com.DR.RF.filelogic.PathInput;
import com.DR.RF.main.MainActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 0.1.16.0 文件下载页：
 * <ul>
 *   <li>粘贴/输入 http(s) 文件直链，选保存文件夹（默认当前目录，可输入路径或用文件夹选择器），
 *       选线程数（1/2/4/8，默认 4，≥1MB 且支持 Range 时分段并行）；</li>
 *   <li>实时显示文件名、进度、速度、已下载/总大小、剩余时间，可取消；</li>
 *   <li>下载在 {@link DownloadCenter} 中运行、由 {@link DownloadService} 保活，退出页面不中断，
 *       通知栏可看进度/取消；完成通知点开可直接定位到下载的文件；</li>
 *   <li>高级选项（Referer / Cookie / User-Agent）仅用于个别校验来源的直链，不落盘。</li>
 * </ul>
 */
public class DownloadActivity extends AppCompatActivity implements DownloadCenter.Listener {

    /** 从文件页进入时带上的当前目录（默认保存位置、相对路径基准） */
    public static final String EXTRA_DIR = "download_dir";

    private static final String STATE_URL = "dl_url";
    private static final String STATE_DIR = "dl_dir";
    private static final String STATE_NAME = "dl_name";
    private static final String STATE_REFERER = "dl_referer";
    private static final String STATE_COOKIE = "dl_cookie";
    private static final String STATE_UA = "dl_ua";
    private static final String STATE_ADVANCED = "dl_advanced";

    private DownloadCenter center;
    /** 进入下载页时文件页所在的目录：默认保存位置 & 相对路径的基准 */
    private File baseDir;
    private File homeDir;

    private ScrollView scrollView;
    private View statusCard;
    private View formCard;
    private View advancedBox;
    private View statusActions;
    private EditText etUrl;
    private EditText etDir;
    private EditText etName;
    private EditText etReferer;
    private EditText etCookie;
    private EditText etUserAgent;
    private RadioGroup rgThreads;
    private Button btnStart;
    private Button btnCancel;
    private Button btnPause;
    private Button btnResume;
    private Button btnOpenFolder;
    private Button btnAgain;
    private ProgressBar progressBar;
    private ImageView ivStateIcon;
    private TextView tvStateTitle;
    private TextView tvMode;
    private TextView tvFileName;
    private TextView tvPath;
    private TextView tvPercent;
    private TextView tvSpeed;
    private TextView tvDetail;
    private TextView tvMessage;
    private TextView tvAdvancedToggle;

    private boolean advancedExpanded;
    private boolean listenerRegistered;
    private DownloadCenter.State lastRenderedState = DownloadCenter.State.IDLE;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_download);
        center = DownloadCenter.get();
        center.init(this);
        homeDir = Environment.getExternalStorageDirectory();

        File initial = initialDirectory();
        baseDir = initial;
        bindViews();
        setupListeners();

        etDir.setText(initial.getAbsolutePath());
        rgThreads.check(R.id.rb_threads_4);

        if (savedInstanceState != null) {
            restoreForm(savedInstanceState);
        }
        render(center.getSnapshot());
    }

    private File initialDirectory() {
        String extra = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_DIR);
        if (extra != null && !extra.trim().isEmpty()) {
            try {
                File f = new File(extra.trim());
                if (f.isDirectory() && f.listFiles() != null) {
                    return f;
                }
            } catch (Exception ignored) {
            }
        }
        File dl = new File(homeDir, Environment.DIRECTORY_DOWNLOADS);
        if (dl.isDirectory() && dl.listFiles() != null) {
            return dl;
        }
        if (homeDir != null && homeDir.isDirectory()) {
            return homeDir;
        }
        return new File("/");
    }

    private void bindViews() {
        scrollView = findViewById(R.id.download_scroll);
        statusCard = findViewById(R.id.download_status_card);
        formCard = findViewById(R.id.download_form_card);
        advancedBox = findViewById(R.id.download_advanced_box);
        statusActions = findViewById(R.id.download_status_actions);
        etUrl = findViewById(R.id.et_download_url);
        etDir = findViewById(R.id.et_download_dir);
        etName = findViewById(R.id.et_download_name);
        etReferer = findViewById(R.id.et_download_referer);
        etCookie = findViewById(R.id.et_download_cookie);
        etUserAgent = findViewById(R.id.et_download_user_agent);
        rgThreads = findViewById(R.id.rg_download_threads);
        btnStart = findViewById(R.id.btn_download_start);
        btnCancel = findViewById(R.id.btn_download_cancel);
        btnPause = findViewById(R.id.btn_download_pause);
        btnResume = findViewById(R.id.btn_download_resume);
        btnOpenFolder = findViewById(R.id.btn_download_open_folder);
        btnAgain = findViewById(R.id.btn_download_again);
        progressBar = findViewById(R.id.pb_download);
        ivStateIcon = findViewById(R.id.iv_download_state_icon);
        tvStateTitle = findViewById(R.id.tv_download_state_title);
        tvMode = findViewById(R.id.tv_download_mode);
        tvFileName = findViewById(R.id.tv_download_file_name);
        tvPath = findViewById(R.id.tv_download_path);
        tvPercent = findViewById(R.id.tv_download_percent);
        tvSpeed = findViewById(R.id.tv_download_speed);
        tvDetail = findViewById(R.id.tv_download_detail);
        tvMessage = findViewById(R.id.tv_download_message);
        tvAdvancedToggle = findViewById(R.id.tv_download_advanced_toggle);
    }

    private void setupListeners() {
        View back = findViewById(R.id.btn_download_back);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        View paste = findViewById(R.id.btn_download_paste);
        paste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteFromClipboard();
            }
        });

        View clear = findViewById(R.id.btn_download_clear);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etUrl.setText("");
                etName.setText("");
                etReferer.setText("");
                etCookie.setText("");
                etUserAgent.setText("");
                etUrl.requestFocus();
                Toast.makeText(DownloadActivity.this, "已清空输入内容", Toast.LENGTH_SHORT).show();
            }
        });

        View choose = findViewById(R.id.btn_download_choose_dir);
        choose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFolderPicker();
            }
        });

        tvAdvancedToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setAdvancedExpanded(!advancedExpanded);
            }
        });

        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startDownload();
            }
        });

        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DownloadCenter.Snapshot s = center.getSnapshot();
                if (s.state == DownloadCenter.State.PAUSED) {
                    center.cancel();
                } else if (s.state == DownloadCenter.State.PREPARING || s.state == DownloadCenter.State.RUNNING) {
                    if (!s.cancelling) {
                        center.cancel();
                    }
                }
            }
        });

        btnPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DownloadCenter.Snapshot s = center.getSnapshot();
                if (s.state == DownloadCenter.State.PREPARING || s.state == DownloadCenter.State.RUNNING) {
                    center.pause();
                }
            }
        });

        btnResume.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (center.resume()) {
                    try {
                        DownloadService.start(DownloadActivity.this);
                    } catch (Exception e) {
                        Toast.makeText(DownloadActivity.this, "后台保活启动失败，请保持本页面在前台", Toast.LENGTH_LONG).show();
                    }
                    render(center.getSnapshot());
                }
            }
        });

        btnOpenFolder.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openResultFolder();
            }
        });

        btnAgain.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!center.reset()) {
                    return;
                }
                etUrl.setText("");
                etName.setText("");
                etReferer.setText("");
                etCookie.setText("");
                etUserAgent.setText("");
                render(center.getSnapshot());
                etUrl.requestFocus();
            }
        });

        etUrl.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_NEXT) {
                    etDir.requestFocus();
                    etDir.setSelection(etDir.getText().length());
                    return true;
                }
                return false;
            }
        });
        etDir.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_NEXT) {
                    etName.requestFocus();
                    return true;
                }
                return false;
            }
        });
        etName.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    hideKeyboard();
                    startDownload();
                    return true;
                }
                return false;
            }
        });
    }

    private void setAdvancedExpanded(boolean expanded) {
        advancedExpanded = expanded;
        advancedBox.setVisibility(expanded ? View.VISIBLE : View.GONE);
        tvAdvancedToggle.setText(expanded
                ? "高级选项：Referer / Cookie / User-Agent（可选）  ▴"
                : "高级选项：Referer / Cookie / User-Agent（可选）  ▾");
    }

    private void restoreForm(Bundle b) {
        if (b.containsKey(STATE_URL)) etUrl.setText(b.getString(STATE_URL, ""));
        if (b.containsKey(STATE_DIR)) etDir.setText(b.getString(STATE_DIR, ""));
        if (b.containsKey(STATE_NAME)) etName.setText(b.getString(STATE_NAME, ""));
        if (b.containsKey(STATE_REFERER)) etReferer.setText(b.getString(STATE_REFERER, ""));
        if (b.containsKey(STATE_COOKIE)) etCookie.setText(b.getString(STATE_COOKIE, ""));
        if (b.containsKey(STATE_UA)) etUserAgent.setText(b.getString(STATE_UA, ""));
        setAdvancedExpanded(b.getBoolean(STATE_ADVANCED, false));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_URL, text(etUrl));
        outState.putString(STATE_DIR, text(etDir));
        outState.putString(STATE_NAME, text(etName));
        outState.putString(STATE_REFERER, text(etReferer));
        outState.putString(STATE_COOKIE, text(etCookie));
        outState.putString(STATE_UA, text(etUserAgent));
        outState.putBoolean(STATE_ADVANCED, advancedExpanded);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!listenerRegistered) {
            center.addListener(this);
            listenerRegistered = true;
        }
        render(center.getSnapshot());
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (listenerRegistered) {
            center.removeListener(this);
            listenerRegistered = false;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        render(center.getSnapshot());
    }

    @Override
    public void onBackPressed() {
        if (center != null && center.isActive()) {
            Toast.makeText(this, "下载会在后台继续，可在通知栏查看进度或取消", Toast.LENGTH_LONG).show();
        }
        super.onBackPressed();
    }

    @Override
    public void onDownloadChanged(DownloadCenter.Snapshot snapshot) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        render(snapshot);
    }

    // ==================== 开始下载 ====================

    private void startDownload() {
        if (center.isPaused()) {
            Toast.makeText(this, "有暂停的下载任务，请先在状态卡片里点「继续下载」或「取消下载」", Toast.LENGTH_LONG).show();
            return;
        }
        if (center.isActive()) {
            Toast.makeText(this, "已有下载任务正在进行，请先等待完成或取消", Toast.LENGTH_SHORT).show();
            return;
        }
        String rawUrl = text(etUrl);
        String url = DownloadUtils.extractUrl(rawUrl);
        if (url == null) {
            etUrl.setError("请输入有效的 http/https 下载链接");
            etUrl.requestFocus();
            Toast.makeText(this, "请输入 http:// 或 https:// 开头的下载链接", Toast.LENGTH_SHORT).show();
            return;
        }
        String rawDir = text(etDir);
        if (rawDir.isEmpty()) {
            etDir.setError("请输入保存文件夹路径");
            etDir.requestFocus();
            return;
        }
        PathInput.Resolution dirRes = PathInput.resolve(rawDir, baseDir, homeDir);
        if (!dirRes.isOk()) {
            etDir.setError(dirRes.message);
            etDir.requestFocus();
            Toast.makeText(this, dirRes.message, Toast.LENGTH_LONG).show();
            return;
        }
        File targetDir = dirRes.file;
        if (targetDir.exists() && !targetDir.isDirectory()) {
            etDir.setError("这是一个文件，不是文件夹；请填写文件夹路径");
            etDir.requestFocus();
            return;
        }
        String name = text(etName);
        String nameProblem = DownloadUtils.validateUserFileName(name);
        if (nameProblem != null) {
            etName.setError(nameProblem);
            etName.requestFocus();
            Toast.makeText(this, nameProblem, Toast.LENGTH_LONG).show();
            return;
        }
        String referer = text(etReferer);
        if (!referer.isEmpty() && !DownloadUtils.isHttpUrl(referer)) {
            etReferer.setError("Referer 需是 http/https 地址");
            setAdvancedExpanded(true);
            etReferer.requestFocus();
            return;
        }
        String cookie = text(etCookie);
        String userAgent = text(etUserAgent);

        if (!targetDir.exists()) {
            boolean created;
            try {
                created = targetDir.mkdirs();
            } catch (SecurityException e) {
                created = false;
            }
            if (!created) {
                etDir.setError("无法创建该文件夹，请检查「所有文件访问权限」或换一个位置");
                etDir.requestFocus();
                Toast.makeText(this, "无法创建保存文件夹：" + targetDir.getAbsolutePath(), Toast.LENGTH_LONG).show();
                return;
            }
        }
        if (!targetDir.isDirectory() || !targetDir.canWrite()) {
            etDir.setError("无法写入该文件夹，请检查「所有文件访问权限」或换一个位置");
            etDir.requestFocus();
            Toast.makeText(this, "无法写入该文件夹：" + targetDir.getAbsolutePath(), Toast.LENGTH_LONG).show();
            return;
        }
        // 统一显示为解析后的绝对路径，便于用户确认实际保存位置
        etDir.setText(targetDir.getAbsolutePath());
        // 之后若再填相对路径，就以上一次生效的保存目录为基准（一开始是进入下载页时的当前目录）
        baseDir = targetDir;

        int threads = selectedThreads();
        MultiThreadDownloader.Request request = new MultiThreadDownloader.Request(
                url, targetDir, name.isEmpty() ? null : name, threads,
                referer.isEmpty() ? null : referer,
                cookie.isEmpty() ? null : cookie,
                userAgent.isEmpty() ? null : userAgent);
        if (!center.start(request)) {
            Toast.makeText(this, "已有下载任务正在进行", Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard();
        try {
            DownloadService.start(this);
        } catch (Exception e) {
            // 前台服务启动失败不应让下载直接消失：下载线程仍在 Center 里运行，页面在时照常显示进度
            Toast.makeText(this, "后台保活启动失败，请保持本页面在前台", Toast.LENGTH_LONG).show();
        }
        render(center.getSnapshot());
    }

    private int selectedThreads() {
        int id = rgThreads.getCheckedRadioButtonId();
        if (id == R.id.rb_threads_1) {
            return 1;
        }
        if (id == R.id.rb_threads_2) {
            return 2;
        }
        if (id == R.id.rb_threads_8) {
            return 8;
        }
        return 4;
    }

    private void openResultFolder() {
        DownloadCenter.Snapshot s = center.getSnapshot();
        if (s.resultFile == null) {
            Toast.makeText(this, "还没有下载好的文件", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_PATH, s.resultFile.getAbsolutePath());
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void pasteFromClipboard() {
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null || !clipboard.hasPrimaryClip()) {
                Toast.makeText(this, "剪贴板是空的，请先复制下载链接", Toast.LENGTH_SHORT).show();
                return;
            }
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                Toast.makeText(this, "剪贴板是空的，请先复制下载链接", Toast.LENGTH_SHORT).show();
                return;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            String raw = cs == null ? "" : cs.toString().trim();
            if (raw.isEmpty()) {
                Toast.makeText(this, "剪贴板是空的，请先复制下载链接", Toast.LENGTH_SHORT).show();
                return;
            }
            String url = DownloadUtils.extractUrl(raw);
            if (url == null) {
                Toast.makeText(this, "剪贴板里没有找到 http/https 下载链接", Toast.LENGTH_LONG).show();
                return;
            }
            etUrl.setText(url);
            etUrl.setSelection(etUrl.getText().length());
            etUrl.setError(null);
            Toast.makeText(this, "已粘贴下载链接", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "读取剪贴板失败，请手动粘贴链接", Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== 文件夹选择器 ====================

    private void showFolderPicker() {
        File start = resolvePickerStart();
        final File[] cur = new File[]{start};
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_folder_picker, null);
        final TextView tvPath = view.findViewById(R.id.tv_picker_path);
        final TextView tvUp = view.findViewById(R.id.tv_picker_up);
        final TextView tvEmpty = view.findViewById(R.id.tv_picker_empty);
        final ListView lv = view.findViewById(R.id.lv_picker_folders);
        final List<String> names = new ArrayList<String>();
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                R.layout.list_item_folder_picker, android.R.id.text1, names);
        lv.setAdapter(adapter);

        final AlertDialog dialog = new LocalizedAlertDialogBuilder(this)
                .setTitle("选择保存文件夹")
                .setView(view)
                .setPositiveButton("选择此文件夹", null)
                .setNegativeButton("取消", null)
                .create();

        final Runnable[] refresh = new Runnable[1];
        refresh[0] = new Runnable() {
            @Override
            public void run() {
                File dir = cur[0];
                names.clear();
                File[] children = dir == null ? null : dir.listFiles();
                if (children == null) {
                    adapter.notifyDataSetChanged();
                    tvPath.setText(dir == null ? "—" : dir.getAbsolutePath());
                    tvEmpty.setVisibility(View.VISIBLE);
                    tvEmpty.setText("无法读取这个文件夹（系统权限限制）\n请点「上一级」换一个位置");
                    return;
                }
                List<File> folders = new ArrayList<File>();
                for (File child : children) {
                    if (child.isDirectory()) {
                        folders.add(child);
                    }
                }
                Collections.sort(folders, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                for (File folder : folders) {
                    names.add(folder.getName());
                }
                adapter.notifyDataSetChanged();
                tvPath.setText(dir.getAbsolutePath());
                tvEmpty.setText("这个文件夹里没有子文件夹\n可以直接点「选择此文件夹」保存到这里，或点「上一级」换一个位置");
                tvEmpty.setVisibility(names.isEmpty() ? View.VISIBLE : View.GONE);
                File parent = dir.getParentFile();
                tvUp.setVisibility(parent == null ? View.GONE : View.VISIBLE);
            }
        };

        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view1, int position, long id) {
                String name = names.get(position);
                File next = new File(cur[0], name);
                if (next.isDirectory() && next.listFiles() != null) {
                    cur[0] = next;
                    refresh[0].run();
                    lv.setSelection(0);
                } else {
                    Toast.makeText(DownloadActivity.this, "无法读取这个文件夹（系统权限限制）", Toast.LENGTH_SHORT).show();
                }
            }
        });
        tvUp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File parent = cur[0] == null ? null : cur[0].getParentFile();
                if (parent == null) {
                    Toast.makeText(DownloadActivity.this, "已经是根目录", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (parent.listFiles() == null) {
                    Toast.makeText(DownloadActivity.this, "上一级目录受系统权限限制，无法读取", Toast.LENGTH_SHORT).show();
                    return;
                }
                cur[0] = parent;
                refresh[0].run();
                lv.setSelection(0);
            }
        });

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                refresh[0].run();
                Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (ok != null) {
                    ok.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (cur[0] == null || !cur[0].isDirectory()) {
                                Toast.makeText(DownloadActivity.this, "请先选择一个文件夹", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            etDir.setText(cur[0].getAbsolutePath());
                            etDir.setSelection(etDir.getText().length());
                            etDir.setError(null);
                            baseDir = cur[0];
                            dialog.dismiss();
                        }
                    });
                }
            }
        });
        dialog.show();
    }

    private File resolvePickerStart() {
        PathInput.Resolution res = PathInput.resolve(text(etDir), baseDir, homeDir);
        if (res.isOk() && res.file != null && res.file.isDirectory() && res.file.listFiles() != null) {
            return res.file;
        }
        if (baseDir != null && baseDir.isDirectory() && baseDir.listFiles() != null) {
            return baseDir;
        }
        File dl = new File(homeDir, Environment.DIRECTORY_DOWNLOADS);
        if (dl.isDirectory() && dl.listFiles() != null) {
            return dl;
        }
        return homeDir;
    }

    // ==================== 状态渲染 ====================

    private void render(DownloadCenter.Snapshot s) {
        DownloadCenter.State st = s.state;
        boolean showForm = st == DownloadCenter.State.IDLE
                || st == DownloadCenter.State.FAILED
                || st == DownloadCenter.State.CANCELLED;
        formCard.setVisibility(showForm ? View.VISIBLE : View.GONE);
        statusCard.setVisibility(st == DownloadCenter.State.IDLE ? View.GONE : View.VISIBLE);

        if (showForm) {
            btnStart.setText(st == DownloadCenter.State.FAILED || st == DownloadCenter.State.CANCELLED
                    ? "重新开始下载" : "开始下载");
            btnStart.setEnabled(true);
        }
        if (st == DownloadCenter.State.IDLE) {
            lastRenderedState = st;
            return;
        }

        int accent = ContextCompat.getColor(this, R.color.app_accent);
        int danger = ContextCompat.getColor(this, R.color.app_danger);
        int success = ContextCompat.getColor(this, R.color.app_success);
        int secondary = ContextCompat.getColor(this, R.color.app_text_secondary);
        int primary = ContextCompat.getColor(this, R.color.app_text_primary);

        if (s.fileName == null || s.fileName.isEmpty()) {
            if (st == DownloadCenter.State.FAILED) {
                tvFileName.setText("未识别到文件名");
            } else if (st == DownloadCenter.State.CANCELLED) {
                tvFileName.setText("已取消");
            } else {
                tvFileName.setText("正在识别文件名…");
            }
        } else {
            tvFileName.setText(s.fileName);
        }
        String savePath = (st == DownloadCenter.State.SUCCESS && s.resultFile != null)
                ? s.resultFile.getAbsolutePath() : s.dirPath;
        tvPath.setText("保存到：" + (savePath == null || savePath.isEmpty() ? "—" : savePath));

        tvMessage.setVisibility(View.GONE);
        tvMessage.setTextColor(secondary);
        btnOpenFolder.setVisibility(View.GONE);
        btnAgain.setVisibility(View.GONE);
        btnPause.setVisibility(View.GONE);
        btnResume.setVisibility(View.GONE);
        btnCancel.setVisibility(View.GONE);
        btnCancel.setEnabled(true);
        btnCancel.setText("取消下载");
        statusActions.setVisibility(View.GONE);

        switch (st) {
            case PREPARING: {
                tvStateTitle.setText(s.cancelling ? "正在取消…" : "正在连接…");
                tvMode.setText(s.cancelling ? "取消中" : "连接中");
                tvMode.setTextColor(accent);
                ivStateIcon.setColorFilter(accent, PorterDuff.Mode.SRC_IN);
                tvStateTitle.setTextColor(primary);
                progressBar.setIndeterminate(true);
                progressBar.setProgress(0);
                tvPercent.setText("…");
                tvSpeed.setText("—");
                tvDetail.setText(s.cancelling ? "正在停止连接…" : "正在探测文件大小与是否支持分段…");
                if (s.cancelling) {
                    btnCancel.setVisibility(View.GONE);
                    statusActions.setVisibility(View.GONE);
                } else {
                    btnPause.setVisibility(View.VISIBLE);
                    btnCancel.setVisibility(View.VISIBLE);
                    btnCancel.setEnabled(true);
                    statusActions.setVisibility(View.VISIBLE);
                }
                break;
            }
            case RUNNING: {
                tvStateTitle.setText(s.cancelling ? "正在取消…" : "正在下载…");
                String mode = s.segmented
                        ? (Math.max(1, s.connections) + " 线程分段")
                        : "单线程";
                tvMode.setText(s.cancelling ? "取消中" : mode);
                tvMode.setTextColor(accent);
                ivStateIcon.setColorFilter(accent, PorterDuff.Mode.SRC_IN);
                tvStateTitle.setTextColor(primary);
                if (s.total > 0) {
                    long percent = Math.max(0, Math.min(100, s.downloaded * 100 / s.total));
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress((int) percent);
                    tvPercent.setText(percent + "%");
                    String detail = DownloadUtils.formatBytes(s.downloaded) + " / "
                            + DownloadUtils.formatBytes(s.total);
                    String eta = DownloadUtils.formatRemaining(s.downloaded, s.total, s.speed);
                    if (!eta.isEmpty()) {
                        detail = detail + " · " + eta;
                    }
                    if (s.queued > 0) {
                        detail = detail + " · 队列还有 " + s.queued + " 项";
                    }
                    tvDetail.setText(detail);
                } else {
                    progressBar.setIndeterminate(true);
                    progressBar.setProgress(0);
                    tvPercent.setText("…");
                    tvDetail.setText("已下载 " + DownloadUtils.formatBytes(s.downloaded) + " · 总大小未知");
                }
                tvSpeed.setText(s.cancelling ? "—" : DownloadUtils.formatSpeed(s.speed));
                if (s.cancelling) {
                    btnCancel.setVisibility(View.GONE);
                    statusActions.setVisibility(View.GONE);
                } else {
                    btnPause.setVisibility(View.VISIBLE);
                    btnCancel.setVisibility(View.VISIBLE);
                    btnCancel.setEnabled(true);
                    statusActions.setVisibility(View.VISIBLE);
                }
                break;
            }
            case PAUSED: {
                tvStateTitle.setText("已暂停下载");
                tvMode.setText(s.segmented ? (Math.max(1, s.connections) + " 线程分段 · 已暂停") : "已暂停");
                tvMode.setTextColor(accent);
                ivStateIcon.setColorFilter(accent, PorterDuff.Mode.SRC_IN);
                tvStateTitle.setTextColor(primary);
                if (s.total > 0) {
                    long percent = Math.max(0, Math.min(100, s.downloaded * 100 / s.total));
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress((int) percent);
                    tvPercent.setText(percent + "%");
                    tvDetail.setText(DownloadUtils.formatBytes(s.downloaded) + " / "
                            + DownloadUtils.formatBytes(s.total));
                } else {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(0);
                    tvPercent.setText("—");
                    tvDetail.setText(s.downloaded > 0
                            ? "已下载 " + DownloadUtils.formatBytes(s.downloaded) : "尚未开始传输");
                }
                tvSpeed.setText("已暂停");
                tvMessage.setVisibility(View.VISIBLE);
                StringBuilder pm = new StringBuilder();
                pm.append("已保留已下载的临时文件和断点，点「继续下载」会从断点接着下，不会重新开始。");
                if (s.total >= MultiThreadDownloader.MIN_SEGMENTED_SIZE && s.requestedThreads > 1) {
                    pm.append("\n当前任务按分段记录断点；若服务器不支持 Range 或只有 1 线程，继续时会从头下载。");
                }
                if (s.queued > 0) {
                    pm.append("\n后面还有 ").append(s.queued).append(" 项排队，继续并完成当前任务后会自动依次下载。");
                }
                pm.append("\n取消下载会删除临时文件和断点。若应用被系统回收，下次打开下载页也会显示为已暂停。");
                tvMessage.setText(pm.toString());
                tvMessage.setTextColor(secondary);
                btnResume.setVisibility(View.VISIBLE);
                btnCancel.setVisibility(View.VISIBLE);
                btnCancel.setText("取消并清理");
                statusActions.setVisibility(View.VISIBLE);
                break;
            }
            case SUCCESS: {
                tvStateTitle.setText("下载完成");
                tvMode.setText(s.segmented ? (Math.max(1, s.connections) + " 线程分段") : "单线程");
                tvMode.setTextColor(success);
                ivStateIcon.setColorFilter(success, PorterDuff.Mode.SRC_IN);
                tvStateTitle.setTextColor(success);
                progressBar.setIndeterminate(false);
                progressBar.setProgress(100);
                tvPercent.setText("100%");
                tvSpeed.setText("已完成");
                tvDetail.setText(DownloadUtils.formatBytes(s.total) + " · 用时 " + formatDuration(s.elapsedMs));
                tvMessage.setVisibility(View.VISIBLE);
                StringBuilder msg = new StringBuilder();
                if (s.segmented) {
                    msg.append("已用 ").append(Math.max(1, s.connections)).append(" 线程并行下载完成");
                } else if (s.requestedThreads > 1 && s.total >= MultiThreadDownloader.MIN_SEGMENTED_SIZE) {
                    msg.append("服务器不支持分段或分段不可用，已自动改用单线程完成");
                } else {
                    msg.append("单线程下载完成");
                }
                msg.append("，用时 ").append(formatDuration(s.elapsedMs)).append("。\n文件已保存到指定文件夹，原同名文件未被覆盖。");
                tvMessage.setText(msg.toString());
                tvMessage.setTextColor(success);
                btnOpenFolder.setVisibility(View.VISIBLE);
                btnAgain.setVisibility(View.VISIBLE);
                statusActions.setVisibility(View.VISIBLE);
                break;
            }
            case FAILED: {
                tvStateTitle.setText("下载失败");
                tvMode.setText("未完成");
                tvMode.setTextColor(danger);
                ivStateIcon.setColorFilter(danger, PorterDuff.Mode.SRC_IN);
                tvStateTitle.setTextColor(danger);
                if (s.total > 0) {
                    long percent = Math.max(0, Math.min(100, s.downloaded * 100 / s.total));
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress((int) percent);
                    tvPercent.setText(percent + "%");
                    tvDetail.setText(DownloadUtils.formatBytes(s.downloaded) + " / " + DownloadUtils.formatBytes(s.total));
                } else {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(0);
                    tvPercent.setText("—");
                    tvDetail.setText(s.downloaded > 0 ? "已下载 " + DownloadUtils.formatBytes(s.downloaded) : "未开始传输");
                }
                tvSpeed.setText("—");
                tvMessage.setVisibility(View.VISIBLE);
                tvMessage.setText(s.error == null ? "下载失败，请稍后重试" : s.error);
                tvMessage.setTextColor(danger);
                break;
            }
            case CANCELLED: {
                tvStateTitle.setText("已取消下载");
                tvMode.setText("已取消");
                tvMode.setTextColor(secondary);
                ivStateIcon.setColorFilter(secondary, PorterDuff.Mode.SRC_IN);
                tvStateTitle.setTextColor(primary);
                progressBar.setIndeterminate(false);
                progressBar.setProgress(0);
                tvPercent.setText("—");
                tvSpeed.setText("—");
                tvDetail.setText("未完成的临时文件已清理");
                tvMessage.setVisibility(View.VISIBLE);
                tvMessage.setText("已取消，没有保存不完整的文件。可以修改下面的内容后重新开始。");
                tvMessage.setTextColor(secondary);
                break;
            }
            default:
                break;
        }

        if (st != lastRenderedState) {
            lastRenderedState = st;
            if (scrollView != null) {
                scrollView.post(new Runnable() {
                    @Override
                    public void run() {
                        scrollView.smoothScrollTo(0, 0);
                    }
                });
            }
        }
    }

    private static String formatDuration(long ms) {
        if (ms < 1000) {
            return "不到 1 秒";
        }
        long seconds = ms / 1000;
        if (seconds < 60) {
            return String.format(Locale.ROOT, "%.1f 秒", ms / 1000.0);
        }
        long m = seconds / 60;
        long s = seconds % 60;
        return m + " 分 " + s + " 秒";
    }

    // ==================== 小工具 ====================

    private static String text(EditText editText) {
        if (editText == null || editText.getText() == null) {
            return "";
        }
        return editText.getText().toString().trim();
    }

    private void hideKeyboard() {
        try {
            View focus = getCurrentFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (focus != null && imm != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }
}
