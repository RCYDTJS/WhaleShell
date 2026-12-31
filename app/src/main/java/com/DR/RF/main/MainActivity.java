package com.DR.RF.main;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.Manifest;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.drawerlayout.widget.DrawerLayout;

import com.DR.RF.R;
import com.DR.RF.filelogic.ArchiveManager;
import com.DR.RF.filelogic.ChangeEntry;
import com.DR.RF.filelogic.DirAccess;
import com.DR.RF.filelogic.DirectoryMonitorService;
import com.DR.RF.filelogic.FileInspector;
import com.DR.RF.filelogic.FileInfo;
import com.DR.RF.filelogic.FileScanner;
import com.DR.RF.filelogic.FileSort;
import com.DR.RF.filelogic.FileTypeCatalog;
import com.DR.RF.filelogic.OpenWithHelper;
import com.DR.RF.filelogic.PathInput;
import com.DR.RF.filelogic.TextFile;
import com.DR.RF.filelogic.TrashManager;
import com.DR.RF.filelogic.TrashRoots;
import com.DR.RF.page.AboutActivity;
import com.DR.RF.page.BluetoothChatActivity;
import com.DR.RF.page.DownloadActivity;
import com.DR.RF.page.DuplicateFilesActivity;
import com.DR.RF.page.PanShareActivity;
import com.DR.RF.page.FileEditorActivity;
import com.DR.RF.page.FileSearchActivity;
import com.DR.RF.page.InstalledAppsActivity;
import com.DR.RF.page.ProcessActivity;
import com.DR.RF.page.SafBrowserActivity;
import com.DR.RF.page.SettingsActivity;
import com.DR.RF.page.StorageAnalysisActivity;
import com.DR.RF.page.TrashActivity;
import com.DR.RF.page.UpdateActivity;
import com.DR.RF.page.UpdateChecker;
import com.DR.RF.terminal.TerminalActivity;
import com.DR.RF.whale.WhaleActivity;
import com.DR.RF.whale.WhaleTools;
import com.google.android.material.navigation.NavigationView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.widget.ScrollView;
import android.widget.PopupMenu;
import android.view.Menu;

import java.util.HashSet;
import java.util.Set;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;

public class MainActivity extends AppCompatActivity {

    /** 从搜索页/其它入口跳转过来时要定位的路径（文件或目录）；与桌面快捷方式共用 pendingStartPath */
    public static final String EXTRA_OPEN_PATH = "open_path";

    // 文件浏览器
    private ListView fileListView;
    private ArrayAdapter<String> fileAdapter;
    private ArrayList<String> fileList = new ArrayList<>();
    private File currentDir;
    /** 从编辑器返回后需要刷新目录 */
    private boolean pendingReload = false;
    /** 桌面快捷方式带来的目标路径，等存储权限就绪后再跳转 */
    private String pendingStartPath;

    // 0.1.17.0 文件列表排序 / 隐藏文件显示（保存在 SharedPreferences: file_view）
    private String fileSortKey = FileSort.BY_NAME;
    private boolean fileSortAscending = true;
    private boolean showHiddenFiles = false;

    // 变化检测
    private ListView changeListView;
    private ArrayAdapter<String> changeAdapter;
    private ArrayList<String> changeList = new ArrayList<>();
    private LinearLayout changePanel;
    private TextView changeTitle;
    private FileScanner scanner;
    private Map<String, FileInfo> previousState;
    private ProgressBar scanProgressBar;
    private View bottomNav;

    // SAF 授权
    private static final int REQUEST_CODE_SAF_TREE = 1000;
        private Uri savedTreeUri;
        private static final int REQUEST_CODE_MANAGE_STORAGE = 2001;

    // 压缩 / 解压后台任务（0.1.14.0）
    /** 当前是否有压缩/解压任务在跑；同一时间只允许一个 */
    private volatile boolean archiveBusy = false;
    /** 用户点了「取消」：后台线程检查它并尽快停止 */
    private volatile boolean archiveCancelRequested = false;
    /** 当前进度对话框（取消 / 完成 / 销毁时关闭） */
    private AlertDialog archiveProgressDialog;
    /** 后台线程引用（仅用于调试/生命周期） */
    private volatile Thread archiveWorker;
        private BroadcastReceiver bgReceiver = new BroadcastReceiver() {
    @Override
    public void onReceive(Context context, Intent intent) {
        if ("ACTION_BG_UPDATED".equals(intent.getAction())) {
            loadBackgroundImage();
        }
    }
};



    @Override
protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_main);
    // 桌面快捷方式 / 搜索页定位：先记下目标路径，等存储权限确认后再跳转
    pendingStartPath = readStartPath(getIntent());

    // 文件页有壁纸：浅色模式用半透明白色状态栏 + 深色图标；深色模式沿用深色状态栏
    boolean nightMode = (getResources().getConfiguration().uiMode
            & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    if (!nightMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        getWindow().setStatusBarColor(0xCCFFFFFF);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    }

    SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
    boolean hasAgreed = prefs.getBoolean("user_agreed", false);

    if (!hasAgreed) {
        showUserAgreementDialog();
    } else {
        initAfterAgreement();
    }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
                }
        }
        
    // 注册广播接收器（无论是否同意协议，都需要监听背景图更新）
    IntentFilter filter = new IntentFilter("ACTION_BG_UPDATED");
    registerReceiver(bgReceiver, filter);

    // 底部导航：文件 / Whale / 终端
    setupBottomNav();
}

    private void setupBottomNav() {
        bottomNav = findViewById(R.id.bottom_nav);
        BottomNavHelper.setup(this, bottomNav, R.id.file_scan, false);
    }

    private void initAfterAgreement() {
    // 加载背景图
    loadBackgroundImage();

    // 读取文件列表的排序 / 隐藏文件设置（0.1.17.0）
    SharedPreferences viewPrefs = getSharedPreferences("file_view", MODE_PRIVATE);
    fileSortKey = FileSort.normalizeKey(viewPrefs.getString("sort_key", FileSort.BY_NAME));
    fileSortAscending = viewPrefs.getBoolean("sort_asc", true);
    showHiddenFiles = viewPrefs.getBoolean("show_hidden", false);

    // 检查更新（自动检查不提示“已是最新”）
    checkForUpdates(false);

    // 初始化抽屉
    initDrawer();

    // 初始化变化检测列表
    changeListView = findViewById(R.id.change_list_view);
    if (changeListView != null) {
        changeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, changeList);
        changeListView.setAdapter(changeAdapter);
    }
    changePanel = findViewById(R.id.change_panel);
    changeTitle = findViewById(R.id.tv_change_title);
    View btnChangeClose = findViewById(R.id.btn_change_close);
    if (btnChangeClose != null) {
        btnChangeClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (changePanel != null) {
                    changePanel.setVisibility(View.GONE);
                }
            }
        });
    }

    // 扫描进度条（activity_main.xml 中的 progress_bar）
    scanProgressBar = findViewById(R.id.progress_bar);
    if (scanProgressBar != null) {
        scanProgressBar.setVisibility(View.GONE);
    }



    // 初始化文件浏览器
fileListView = findViewById(R.id.file_list);
if (fileListView != null) {
    fileAdapter = new FileAdapter(this, fileList, currentDir);
    fileListView.setEmptyView(findViewById(R.id.file_empty));
    fileListView.setAdapter(fileAdapter);
    // 0.1.21.0：长列表里点一下顶栏右侧的「N 项」即可回到顶部，不用一路滑回去。
    View countChip = findViewById(R.id.tv_header_count);
    if (countChip != null) {
        countChip.setContentDescription("项目数，点按回到列表顶部");
        countChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (fileListView != null && fileListView.getCount() > 0) {
                    fileListView.setSelection(0);
                }
            }
        });
    }

    fileListView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
        @Override
        public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
            String fileName = fileList.get(position);
            File selected = new File(currentDir, fileName);
            boolean zeroWidth = getSharedPreferences("settings", MODE_PRIVATE)
                    .getBoolean("zero_width_enabled", false);
            // 0.1.16.1：部分系统只允许用零宽字符写法读 Android/data 子目录。
            // 点文件夹时与输入路径一样同时尝试普通 / 零宽写法，不再出现「输路径能进、点文件夹进不去」。
            File readableDir = DirAccess.resolveReadableDirectory(selected, zeroWidth);
            if (readableDir != null) {
                loadDirectory(readableDir);
            } else if (selected.isDirectory()
                    || (zeroWidth && DirAccess.withZeroWidth(selected).isDirectory())) {
                Toast.makeText(MainActivity.this, "无法访问该目录（系统权限限制）", Toast.LENGTH_SHORT).show();
            } else {
                openFile(selected);
            }
        }
    });
        fileListView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
                        @Override
                        public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                                String fileName = fileList.get(position);
                                File selected = new File(currentDir, fileName);
                                showPopupMenu(view, selected, position);
                                return true;
                        }
                });
    
}

    // 返回上级按钮
    View btnParent = findViewById(R.id.btn_parent);
    if (btnParent != null) {
        btnParent.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentDir == null) {
                    Toast.makeText(MainActivity.this, "未初始化目录", Toast.LENGTH_SHORT).show();
                    return;
                }
                File parent = currentDir.getParentFile();
                if (parent == null) {
                    Toast.makeText(MainActivity.this, "已是根目录", Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean zeroWidth = getSharedPreferences("settings", MODE_PRIVATE)
                        .getBoolean("zero_width_enabled", false);
                // 0.1.16.1：上一级也可能受系统限制（例如从 Android/data/包名 返回时，
                // 中间那层 /Android/data 用普通写法读不到）。一层层往上找最近的「可读」目录，
                // 跳过受限的那几层，而不是把用户困在私目录里（只能靠重新输入路径才能出去）。
                File target = DirAccess.nearestReadableAncestor(parent, zeroWidth,
                        Environment.getExternalStorageDirectory());
                if (target == null) {
                    Toast.makeText(MainActivity.this, "已是可访问的最上层目录（更上层受系统权限限制）", Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean skipped = !DirAccess.samePath(target, parent);
                loadDirectory(target);
                if (skipped && currentDir != null && DirAccess.samePath(currentDir, target)) {
                    Toast.makeText(MainActivity.this,
                            "上一级目录受系统限制，已返回到最近可访问的上级：" + DirAccess.logicalPath(target),
                            Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    //进度条



    // 恢复 SAF 权限
    String savedUri = getSharedPreferences("saf", MODE_PRIVATE).getString("tree_uri", null);
    if (savedUri != null) {
        savedTreeUri = Uri.parse(savedUri);
    }

    // 启动监控服务
    if (!isServiceRunning(DirectoryMonitorService.class)) {
        Intent serviceIntent = new Intent(this, DirectoryMonitorService.class);
        startService(serviceIntent);
    }

    // 处理 MANAGE_EXTERNAL_STORAGE 权限
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (!Environment.isExternalStorageManager()) {
            Toast.makeText(this, "需要开启「所有文件访问权限」才能监控根目录", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            Uri uri = Uri.fromParts("package", getPackageName(), null);
            intent.setData(uri);
            startActivity(intent);
        } else {
            if (!isServiceRunning(DirectoryMonitorService.class)) {
                startService(new Intent(this, DirectoryMonitorService.class));
            }
        }
    } else {
        if (!isServiceRunning(DirectoryMonitorService.class)) {
            startService(new Intent(this, DirectoryMonitorService.class));
        }
    }

    // 加载日志（可选）
    loadLogsFromFile();

    // 初始化扫描器并自动扫描（静默，不展开结果面板）
    scanner = new FileScanner(getFilesDir());
    performScan(false);
    
    handleStoragePermissionAndLoadDirectory();
}
                    
        private void showUserAgreementDialog() {
                AlertDialog.Builder builder = new AlertDialog.Builder(this);
                builder.setTitle("用户协议");

                // 创建可滚动的 TextView 显示协议内容
                TextView textView = new TextView(this);
                textView.setText(getString(R.string.user_agreement_content));
                textView.setPadding(40, 20, 40, 20);
                textView.setTextSize(14);
                textView.setTextIsSelectable(true);

                // 将 TextView 放入 ScrollView
                ScrollView scrollView = new ScrollView(this);
                scrollView.addView(textView);
                scrollView.setPadding(20, 20, 20, 20);

                builder.setView(scrollView);
                builder.setCancelable(false); // 不允许点击外部关闭
                builder.setPositiveButton("同意", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                        getSharedPreferences("settings", MODE_PRIVATE)
                                                .edit()
                                                .putBoolean("user_agreed", true)
                                                .apply();
                                        // 同意后初始化应用
                                        initAfterAgreement();
                                        dialog.dismiss();
                                }
                        });
                builder.setNegativeButton("不同意", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                        // 用户不同意，退出应用
                                        finish();
                                        System.exit(0);
                                }
                        });

                builder.show();
        }
        
        private void handleStoragePermissionAndLoadDirectory() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (!Environment.isExternalStorageManager()) {
            // 权限未授予：显示提示，引导用户授权
            Toast.makeText(this, "需要「所有文件访问权限」才能显示文件列表", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            Uri uri = Uri.fromParts("package", getPackageName(), null);
            intent.setData(uri);
            startActivityForResult(intent, REQUEST_CODE_MANAGE_STORAGE); // 注意这个请求码
            return;
        }
    }
    // 权限已授予，加载目录
    currentDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    loadDirectory(currentDir);
    applyPendingStartPath();
}
        
        private void loadBackgroundImage() {
                try {
                        String savedBgUri = getSharedPreferences("settings", MODE_PRIVATE)
                                .getString("bg_uri", null);
                        if (savedBgUri != null && !savedBgUri.isEmpty()) {
                                Uri uri = Uri.parse(savedBgUri);
                                ImageView bgImage = findViewById(R.id.bg_image);
                                if (bgImage != null) {
                                        bgImage.setImageURI(uri);
                                }
                        }
                } catch (Exception e) {
                        Toast.makeText(this, "加载背景图方法被调用", Toast.LENGTH_SHORT).show();
                        // 如果图片加载失败，忽略即可
                }
        }
        
    /**
     * 初始化侧边抽屉菜单
     */
    private void initDrawer() {
        final DrawerLayout drawerLayout = findViewById(R.id.drawer_layout);
        NavigationView navView = findViewById(R.id.nav_view);

        // 注意：NavigationView 的 header 是懒加载的，要经 getHeaderView(0) 才能拿到里面的控件
        TextView drawerVersion = navView.getHeaderView(0).findViewById(R.id.tv_drawer_version);
        if (drawerVersion != null) {
            try {
                String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                drawerVersion.setText("v" + version);
            } catch (Exception ignored) {
            }
        }
        // 0.1.15 自绘玻璃顶栏：菜单 / 搜索 / 更多按钮
        View btnMenu = findViewById(R.id.btn_menu);
        if (btnMenu != null) {
            btnMenu.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    drawerLayout.openDrawer(GravityCompat.START);
                }
            });
        }
        View btnSearch = findViewById(R.id.btn_search);
        if (btnSearch != null) {
            btnSearch.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openFileSearch();
                }
            });
        }
        View btnMore = findViewById(R.id.btn_more);
        if (btnMore != null) {
            btnMore.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showMainMoreMenu(v);
                }
            });
        }
        // 0.1.16.0：点路径或「✎ 输入路径」打开路径输入弹窗
        View pathView = findViewById(R.id.tv_header_path);
        View pathHint = findViewById(R.id.tv_header_path_hint);
        View.OnClickListener pathClickListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPathInputDialog();
            }
        };
        if (pathView != null) {
            pathView.setOnClickListener(pathClickListener);
        }
        if (pathHint != null) {
            pathHint.setOnClickListener(pathClickListener);
        }
        // 按当前目录刷新两行标题 / 路径 / 项目数
        updateToolbarTitle();

        navView.setNavigationItemSelectedListener(new NavigationView.OnNavigationItemSelectedListener() {
            @Override
            public boolean onNavigationItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.nav_scan) {
                    performScan(true);
                } else if (id == R.id.nav_authorize) {
                    requestSafPermission();
                } else if (id == R.id.nav_download) {
                    openDownloadActivity();
                } else if (id == R.id.nav_pan_share) {
                    startActivity(new Intent(MainActivity.this, PanShareActivity.class));
                } else if (id == R.id.nav_bluetooth) {
                    startActivity(new Intent(MainActivity.this, BluetoothChatActivity.class));
                } else if (id == R.id.nav_trash) {
                    openTrash();
                } else if (id == R.id.nav_duplicates) {
                    openDuplicateFinder();
                } else if (id == R.id.nav_storage) {
                    openStorageAnalysis();
                } else if (id == R.id.nav_update) {
                    startActivity(new Intent(MainActivity.this, UpdateActivity.class));
                } else if (id == R.id.nav_process) {
                    startActivity(new Intent(MainActivity.this, ProcessActivity.class));
                } else if (id == R.id.nav_apps) {
                    startActivity(new Intent(MainActivity.this, InstalledAppsActivity.class));
                } else if (id == R.id.nav_tutorial) {
                     showTutorialDialog();
                }else if (id == R.id.nav_settings) {
                
                     startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                }else if (id == R.id.nav_about) {
                    startActivity(new Intent(MainActivity.this, AboutActivity.class));
                }
                drawerLayout.closeDrawers();
                return true;
            }
        });
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            DrawerLayout drawerLayout = findViewById(R.id.drawer_layout);
            if (drawerLayout != null) {
                drawerLayout.openDrawer(GravityCompat.START);
            }
            return true;
        }
        if (id == R.id.menu_search) {
            openFileSearch();
            return true;
        }
        if (id == R.id.menu_new_file) {
            showCreateDialog(true);
            return true;
        }
        if (id == R.id.menu_new_folder) {
            showCreateDialog(false);
            return true;
        }
        if (id == R.id.menu_view_options) {
            showFileViewDialog();
            return true;
        }
        if (id == R.id.menu_trash) {
            openTrash();
            return true;
        }
        if (id == R.id.menu_android_data) {
            openAndroidData();
            return true;
        }
        if (id == R.id.menu_refresh) {
            if (currentDir != null) {
                loadDirectory(currentDir);
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** 右上角「⋯」菜单：新建文件、新建文件夹、Android/data（β）、刷新 */
    private void showMainMoreMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.inflate(R.menu.main_more);
        popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                return onOptionsItemSelected(item);
            }
        });
        popup.show();
    }

    // ===================== 文件浏览器方法 =====================

private void loadDirectory(File dir) {
    boolean zeroWidthEnabled = getSharedPreferences("settings", MODE_PRIVATE)
            .getBoolean("zero_width_enabled", false);
    // 0.1.16.1：统一解析「实际可读」的写法（普通 → 去零宽 → 零宽 α），并把 currentDir 同步成
    // 这个有效路径。之后点击子项、返回上级、新建 / 重命名 / 删除 / 下载保存目录都基于同一写法，
    // 不会再出现「列表来自零宽目录、点击却用普通路径」的错位。
    File effective = DirAccess.resolveReadableDirectory(dir, zeroWidthEnabled);
    if (effective == null) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            Toast.makeText(this, "无法访问该目录", Toast.LENGTH_SHORT).show();
        } else {
            // 权限受限目录（例如 /storage/emulated、/storage）：不要清空当前列表
            Toast.makeText(this, "无法读取该目录（系统权限限制）", Toast.LENGTH_SHORT).show();
        }
        return;
    }

    File[] files = effective.listFiles();
    if (files == null) {
        Toast.makeText(this, "无法读取该目录（系统权限限制）", Toast.LENGTH_SHORT).show();
        return;
    }
    currentDir = effective;

    // 0.1.17.0：按「排序与显示」设置过滤隐藏文件并排序（文件夹在前）
    List<File> entries = new ArrayList<File>();
    for (File file : files) {
        entries.add(file);
    }
    if (!showHiddenFiles) {
        entries = FileSort.filterHidden(entries, false);
    }
    entries = FileSort.sorted(entries, fileSortKey, fileSortAscending);
    fileList.clear();
    for (File file : entries) {
        fileList.add(file.getName());
    }

    if (fileAdapter != null) {
        if (fileAdapter instanceof FileAdapter) { // 如果你以后用别的 Adapter，这里可能需要泛型
            ((FileAdapter) fileAdapter).updateCurrentDir(effective);
        }
        fileAdapter.notifyDataSetChanged();
    }

    updateToolbarTitle();
}

    /** 顶栏两行标题：大标题=当前目录名（内部存储/文件夹名），小字=完整路径，右侧=项目数 */
    private void updateToolbarTitle() {
        if (currentDir == null) {
            return;
        }
        // 展示 / 复制时去掉零宽字符，用户看到的是普通路径（如 /storage/emulated/0/Android/data）
        String abs = DirAccess.logicalPath(currentDir);
        String name = new File(abs).getName();
        if (name == null || name.trim().isEmpty()) {
            name = "存储根目录";
        } else if ("0".equals(name) && "/storage/emulated/0".equals(abs)) {
            name = "内部存储";
        }
        TextView title = findViewById(R.id.tv_header_title);
        TextView path = findViewById(R.id.tv_header_path);
        TextView count = findViewById(R.id.tv_header_count);
        if (title != null) {
            title.setText(name);
        }
        if (path != null) {
            path.setText(abs);
        }
        if (count != null) {
            count.setText(fileList.size() + " 项");
        }
    }

    private void checkFileStatus(File file) {
        if (!file.exists()) {
            Toast.makeText(this, "文件被删除或无法访问", Toast.LENGTH_SHORT).show();
            loadDirectory(currentDir);
            return;
        }
        String msg = "文件存在\n";
        msg += "大小: " + file.length() + "B\n";
        msg += "修改时间: " + new Date(file.lastModified()).toString();
        new AlertDialog.Builder(this)
                .setTitle("文件状态")
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show();
    }

        private void showPopupMenu(View view, final File file, final int position) {
                // 创建 PopupMenu
                PopupMenu popup = new PopupMenu(this, view);
                popup.inflate(R.menu.file_context_menu);
                popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
                                @Override
                                public boolean onMenuItemClick(MenuItem item) {
                                        String path = file.getAbsolutePath();
                                        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
                                        SharedPreferences.Editor editor = prefs.edit();

                                        int id = item.getItemId();
                                        if (id == R.id.menu_mark) {
                                                // 标记
                                                editor.putStringSet("marked_files", addToSet(prefs.getStringSet("marked_files", new HashSet<>()), path));
                                                editor.apply();
                                                Toast.makeText(MainActivity.this, "已标记: " + file.getName(), Toast.LENGTH_SHORT).show();
                                                return true;
                                             } else if (id == R.id.menu_close_mark) {
                                                // 清除状态：删除标记 + 解除保护
                                            Set<String> markedSet = prefs.getStringSet("marked_files", new HashSet<>());
                                             Set<String> protectedSet = prefs.getStringSet("protected_files", new HashSet<>());
                                                 markedSet.remove(path);
                                                 protectedSet.remove(path);
                                                  editor.putStringSet("marked_files", markedSet);
                                                   editor.putStringSet("protected_files", protectedSet);
                                                editor.apply();
                                                Toast.makeText(MainActivity.this, "已清除文件状态: " + file.getName(), Toast.LENGTH_SHORT).show();
                                                    return true;
                                         } else if (id == R.id.menu_protect) {
    Set<String> protectedSet = prefs.getStringSet("protected_files", new HashSet<>());
    protectedSet = new HashSet<>(protectedSet);
    protectedSet.add(path);
    prefs.edit().putStringSet("protected_files", protectedSet).apply();

    // 创建备份
    createBackup(file);

    // ✅ 发送广播通知服务更新状态
    Intent intent = new Intent("ACTION_ADD_PROTECTED_STATE");
    intent.putExtra("file_path", path);
    sendBroadcast(intent);

    Toast.makeText(MainActivity.this, "已保护: " + file.getName(), Toast.LENGTH_SHORT).show();
    return true;

} else if (id == R.id.menu_unprotect) {
    if (file == null) {
        Toast.makeText(MainActivity.this, "文件对象为空", Toast.LENGTH_SHORT).show();
        return true;
    }

    // 1. 从 SharedPreferences 移除保护状态
    
    Set<String> protectedSet = prefs.getStringSet("protected_files", new HashSet<>());
    protectedSet = new HashSet<>(protectedSet);
    protectedSet.remove(path);
    prefs.edit().putStringSet("protected_files", protectedSet).apply();

    // 2. 删除备份文件
    File backupDir = new File(getExternalFilesDir(null), "backup");
    File backup = new File(backupDir, file.getName() + ".backup");
    if (backup.exists()) {
        boolean deleted = backup.delete();
        // 使用 Toast 提示，而不是 writeLog
        Toast.makeText(MainActivity.this, "备份文件已" + (deleted ? "删除" : "删除失败"), Toast.LENGTH_SHORT).show();
    }

    // 3. 重启服务以刷新 previousStates
    stopService(new Intent(MainActivity.this, DirectoryMonitorService.class));
    startService(new Intent(MainActivity.this, DirectoryMonitorService.class));

    Toast.makeText(MainActivity.this, "已解除保护: " + file.getName(), Toast.LENGTH_SHORT).show();
    return true;
}else if (id == R.id.menu_open_with) {
    OpenWithHelper.showOpenWithDialog(MainActivity.this, file);
    return true;
} else if (id == R.id.menu_compress) {
    showCompressDialog(file);
    return true;
} else if (id == R.id.menu_extract) {
    showExtractDialog(file);
    return true;
} else if (id == R.id.menu_edit) {
    openEditor(file);
    return true;
} else if (id == R.id.menu_send_ai) {
    openWithAi(file);
    return true;
} else if (id == R.id.menu_open_terminal) {
    openInTerminal(file);
    return true;
} else if (id == R.id.menu_create_shortcut) {
    createShortcut(file);
    return true;
} else if (id == R.id.menu_rename) {
    showRenameDialog(file);
    return true;
} else if (id == R.id.menu_info) {
    showFileInfoDialog(file);
    return true;
} else if (id == R.id.menu_trash) {
    confirmMoveToTrash(file);
    return true;
} else if (id == R.id.menu_delete) {
    confirmDelete(file);
    return true;
} else if (id == R.id.menu_delete_mark) {
                                                // 删除标记
                                                editor.putStringSet("marked_files", removeFromSet(prefs.getStringSet("marked_files", new HashSet<>()), path));
                                                editor.apply();
                                                Toast.makeText(MainActivity.this, "已删除标记: " + file.getName(), Toast.LENGTH_SHORT).show();
                                                return true;
                                        }
                                        return false;
                                }

                                
                                private void writeErrorLog(String tag, Exception e) {
                                        try {
                                                File logFile = new File(getExternalFilesDir(null), "error_log.txt");
                                                FileOutputStream fos = new FileOutputStream(logFile, true);
                                                OutputStreamWriter writer = new OutputStreamWriter(fos);
                                                writer.write("=== " + tag + " ===\n");
                                                writer.write("时间: " + new Date().toString() + "\n");
                                                writer.write("异常: " + e.toString() + "\n");
                                                for (StackTraceElement elem : e.getStackTrace()) {
                                                        writer.write("  at " + elem.toString() + "\n");
                                                }
                                                writer.write("\n");
                                                writer.close();
                                                fos.close();
                                        } catch (Exception ex) {
                                                ex.printStackTrace();
                                        }
                                }
                                private File getBackupFile(File file) {
                                        return null;
                                }

                                private void createBackup(File file) {
                                }
                        });

                // 动态控制菜单项可见性
                Menu menu = popup.getMenu();
                String path = file.getAbsolutePath();
                Set<String> markedSet = getSharedPreferences("file_status", MODE_PRIVATE)
                        .getStringSet("marked_files", new HashSet<>());
                Set<String> protectedSet = getSharedPreferences("file_status", MODE_PRIVATE)
                        .getStringSet("protected_files", new HashSet<>());

                boolean isMarked = markedSet.contains(path);
                boolean isProtected = protectedSet.contains(path);

                menu.findItem(R.id.menu_close_mark).setVisible(isMarked || isProtected);
                menu.findItem(R.id.menu_unprotect).setVisible(isProtected);
                menu.findItem(R.id.menu_delete_mark).setVisible(isMarked);
                menu.findItem(R.id.menu_open_with).setVisible(file.isFile());
                menu.findItem(R.id.menu_compress).setVisible(file.exists());
                menu.findItem(R.id.menu_extract).setVisible(file.isFile()
                        && ArchiveManager.isSupportedArchive(file.getName()));
                menu.findItem(R.id.menu_edit).setVisible(file.isFile()
                        && file.length() <= TextFile.EDITOR_LIMIT
                        && TextFile.isProbablyText(file));
                menu.findItem(R.id.menu_send_ai).setVisible(file.isFile());
                menu.findItem(R.id.menu_open_terminal).setVisible(true);
                menu.findItem(R.id.menu_create_shortcut).setVisible(true);
                menu.findItem(R.id.menu_rename).setVisible(true);
                menu.findItem(R.id.menu_info).setVisible(true);
                menu.findItem(R.id.menu_trash).setVisible(true);
                menu.findItem(R.id.menu_delete).setVisible(true);

                popup.show();
        }
        private Set<String> addToSet(Set<String> set, String value) {
                Set<String> newSet = new HashSet<>(set);
                newSet.add(value);
                return newSet;
        }

        private Set<String> removeFromSet(Set<String> set, String value) {
                Set<String> newSet = new HashSet<>(set);
                newSet.remove(value);
                return newSet;
        }
        
    // ===================== 文件编辑 / 新建 / 重命名 / 删除 =====================

    /**
     * 点击文件：按设置里的「点击文件的打开方式」打开（默认直接打开）。
     * 直接打开 = 文本进内置编辑器、其它文件显示文件信息；另两种见 OpenWithHelper。
     */
    private void openFile(File selected) {
        if (!selected.exists()) {
            Toast.makeText(this, "文件被删除或无法访问", Toast.LENGTH_SHORT).show();
            loadDirectory(currentDir);
            return;
        }
        if (!selected.isFile()) {
            return;
        }
        // 打开后回来（编辑器保存 / 其它 App / Whale）刷新一下当前目录
        pendingReload = true;
        OpenWithHelper.openDefault(this, selected);
    }

    /** 工具栏放大镜：打开文件搜索页，默认搜索当前目录（可切整个存储） */
    private void openFileSearch() {
        Intent intent = new Intent(this, FileSearchActivity.class);
        if (currentDir != null) {
            intent.putExtra(FileSearchActivity.EXTRA_START_DIR, currentDir.getAbsolutePath());
        }
        // 从搜索页回来 / 定位后刷新目录
        pendingReload = true;
        startActivity(intent);
    }

    // ===================== 输入路径访问 / 文件下载（0.1.16.0） =====================

    /** 打开文件下载页，默认保存到当前目录 */
    private void openDownloadActivity() {
        Intent intent = new Intent(this, DownloadActivity.class);
        if (currentDir != null) {
            intent.putExtra(DownloadActivity.EXTRA_DIR, currentDir.getAbsolutePath());
        }
        // 回到文件页时刷新；如果下载到当前目录，返回即可看到新文件
        pendingReload = true;
        startActivity(intent);
    }

    /**
     * 点击顶栏路径 /「✎ 输入路径」→ 输入路径访问文件夹。
     * 支持绝对路径、~、相对当前目录、/sdcard 别名、file://；粘贴文件路径会定位到所在文件夹。
     * 输入有误时保留弹窗并在输入框下方显示原因，不改变当前目录。
     */
    private void showPathInputDialog() {
        if (currentDir == null) {
            Toast.makeText(this, "目录还没准备好，请稍后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        final File base = currentDir;
        final File home = Environment.getExternalStorageDirectory();
        final boolean zeroWidth = getSharedPreferences("settings", MODE_PRIVATE)
                .getBoolean("zero_width_enabled", false);

        View view = LayoutInflater.from(this).inflate(R.layout.dialog_path_input, null);
        final EditText input = view.findViewById(R.id.et_path_input);
        final TextView error = view.findViewById(R.id.tv_path_error);
        TextView quickHome = view.findViewById(R.id.tv_path_quick_home);
        TextView quickDownload = view.findViewById(R.id.tv_path_quick_download);
        TextView quickCurrent = view.findViewById(R.id.tv_path_quick_current);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("输入路径访问文件夹")
                .setView(view)
                .setPositiveButton("前往", null)
                .setNeutralButton("复制当前路径", null)
                .setNegativeButton("取消", null)
                .create();

        final Runnable go = new Runnable() {
            @Override
            public void run() {
                String raw = input.getText() == null ? "" : input.getText().toString();
                PathInput.BrowseResult result = PathInput.resolveForBrowse(raw, base, home);
                // Android/data、Android/obb 在部分系统上需启用零宽字符访问（与文件页既有逻辑一致）
                if (!result.isOk() && zeroWidth && raw.indexOf('\u200B') < 0) {
                    String trick = applyZeroWidthPath(raw);
                    if (!trick.equals(raw)) {
                        PathInput.BrowseResult retry = PathInput.resolveForBrowse(trick, base, home);
                        if (retry.isOk()) {
                            result = retry;
                        }
                    }
                }
                if (!result.isOk()) {
                    error.setText(result.message == null ? "路径不可用，请检查后重试" : result.message);
                    error.setVisibility(View.VISIBLE);
                    input.requestFocus();
                    return;
                }
                dialog.dismiss();
                currentDir = result.directory;
                loadDirectory(currentDir);
                if (result.isFileTarget()) {
                    Toast.makeText(MainActivity.this,
                            "已定位到文件所在文件夹：" + result.target.getName(), Toast.LENGTH_SHORT).show();
                }
            }
        };

        View.OnClickListener chipClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int id = v.getId();
                if (id == R.id.tv_path_quick_home) {
                    input.setText("~");
                } else if (id == R.id.tv_path_quick_download) {
                    input.setText("~/Download");
                } else {
                    input.setText(DirAccess.logicalPath(currentDir));
                }
                input.setSelection(input.getText().length());
                error.setVisibility(View.GONE);
                input.requestFocus();
            }
        };
        if (quickHome != null) {
            quickHome.setOnClickListener(chipClick);
        }
        if (quickDownload != null) {
            quickDownload.setOnClickListener(chipClick);
        }
        if (quickCurrent != null) {
            quickCurrent.setOnClickListener(chipClick);
        }

        input.setText(DirAccess.logicalPath(currentDir));
        input.setSelection(input.getText().length());
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                        && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {
                    go.run();
                    return true;
                }
                return false;
            }
        });

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (positive != null) {
                    positive.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            go.run();
                        }
                    });
                }
                Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                if (neutral != null) {
                    neutral.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            try {
                                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("当前路径", DirAccess.logicalPath(currentDir)));
                                    Toast.makeText(MainActivity.this, "已复制当前路径", Toast.LENGTH_SHORT).show();
                                }
                            } catch (Exception e) {
                                Toast.makeText(MainActivity.this, "复制失败，请手动选择路径复制", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
                input.requestFocus();
                try {
                    if (dialog.getWindow() != null) {
                        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
                    }
                } catch (Exception ignored) {
                }
            }
        });
        dialog.show();
    }

    /** 把路径里的 Android/data、Android/obb 换成带零宽字符的写法（设置开启时用于部分系统限制） */
    private static String applyZeroWidthPath(String raw) {
        String value = raw == null ? "" : raw.trim().replace('\\', '/');
        if (value.contains("Android/data")) {
            return value.replace("Android/data", "Android/\u200Bdata");
        }
        if (value.contains("Android/obb")) {
            return value.replace("Android/obb", "Android/\u200Bobb");
        }
        return value;
    }

    // ===================== 排序与显示 / 详情与 SHA-256 / 回收站 / 存储工具（0.1.17.0） =====================

    /** 排序与显示弹窗：排序字段（名称/大小/时间/类型）、升序/降序、显示隐藏文件；保存后立即刷新。 */
    private void showFileViewDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_file_view, null);
        final RadioGroup rgKey = view.findViewById(R.id.rg_sort_key);
        final RadioGroup rgOrder = view.findViewById(R.id.rg_sort_order);
        final CheckBox cbHidden = view.findViewById(R.id.cb_show_hidden);
        if (FileSort.BY_SIZE.equals(fileSortKey)) {
            rgKey.check(R.id.rb_sort_size);
        } else if (FileSort.BY_TIME.equals(fileSortKey)) {
            rgKey.check(R.id.rb_sort_time);
        } else if (FileSort.BY_TYPE.equals(fileSortKey)) {
            rgKey.check(R.id.rb_sort_type);
        } else {
            rgKey.check(R.id.rb_sort_name);
        }
        rgOrder.check(fileSortAscending ? R.id.rb_sort_asc : R.id.rb_sort_desc);
        cbHidden.setChecked(showHiddenFiles);

        new AlertDialog.Builder(this)
                .setTitle("排序与显示")
                .setView(view)
                .setPositiveButton("应用", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int keyId = rgKey.getCheckedRadioButtonId();
                        if (keyId == R.id.rb_sort_size) {
                            fileSortKey = FileSort.BY_SIZE;
                        } else if (keyId == R.id.rb_sort_time) {
                            fileSortKey = FileSort.BY_TIME;
                        } else if (keyId == R.id.rb_sort_type) {
                            fileSortKey = FileSort.BY_TYPE;
                        } else {
                            fileSortKey = FileSort.BY_NAME;
                        }
                        fileSortAscending = rgOrder.getCheckedRadioButtonId() != R.id.rb_sort_desc;
                        showHiddenFiles = cbHidden.isChecked();
                        getSharedPreferences("file_view", MODE_PRIVATE).edit()
                                .putString("sort_key", fileSortKey)
                                .putBoolean("sort_asc", fileSortAscending)
                                .putBoolean("show_hidden", showHiddenFiles)
                                .apply();
                        if (currentDir != null) {
                            loadDirectory(currentDir);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 长按 →「详情 / SHA-256」：后台计算文件哈希 / 文件夹递归统计，完成后更新弹窗。 */
    private void showFileInfoDialog(final File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "文件不存在或已删除", Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean isFile = file.isFile();
        final String[] hashHolder = new String[1];
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isFile ? "文件详情" : "文件夹详情")
                .setMessage(isFile ? "正在读取详情并计算 SHA-256…" : "正在统计文件夹大小…")
                .setPositiveButton("关闭", null)
                .setNeutralButton("复制 SHA-256", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button copy = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                if (copy != null) {
                    copy.setVisibility(View.GONE);
                    copy.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            String hash = hashHolder[0];
                            if (hash == null || hash.isEmpty()) {
                                return;
                            }
                            try {
                                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("SHA-256", hash));
                                    Toast.makeText(MainActivity.this, "已复制 SHA-256", Toast.LENGTH_SHORT).show();
                                }
                            } catch (Exception e) {
                                Toast.makeText(MainActivity.this, "复制失败，请长按文本手动复制", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
            }
        });
        dialog.show();
        final Context appContext = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final FileInspector.Info info = FileInspector.inspect(file, isFile);
                final String text = FileInspector.describe(info);
                final String hash = info == null ? null : info.sha256;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        hashHolder[0] = hash;
                        if (dialog.isShowing()) {
                            dialog.setMessage(text);
                            Button copy = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                            if (copy != null) {
                                copy.setVisibility(hash == null || hash.isEmpty() ? View.GONE : View.VISIBLE);
                            }
                        }
                    }
                });
            }
        }, "ws-file-info").start();
    }

    /** 长按 →「移入回收站」：后台移动（同文件系统瞬时 rename），可在侧边栏「回收站」恢复。 */
    private void confirmMoveToTrash(final File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "文件不存在或已删除", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean isProtected = getSharedPreferences("file_status", MODE_PRIVATE)
                .getStringSet("protected_files", new HashSet<String>())
                .contains(file.getAbsolutePath());
        StringBuilder message = new StringBuilder();
        message.append("将「").append(file.getName()).append("」移入回收站？");
        if (file.isDirectory()) {
            message.append("\n文件夹里的所有内容会一起移入。");
        }
        message.append("\n移入后可在侧边栏「回收站」恢复或彻底删除。");
        if (isProtected) {
            message.append("\n\n注意：该文件受保护，移入回收站时会同时清除它的保护 / 标记状态，避免监控服务自动恢复它。");
        }
        final boolean protectedFile = isProtected;
        new AlertDialog.Builder(this)
                .setTitle("移入回收站")
                .setMessage(message.toString())
                .setPositiveButton("移入回收站", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (protectedFile) {
                            clearFileStatus(file.getAbsolutePath());
                        }
                        final File trashRoot = TrashRoots.get(MainActivity.this);
                        Toast.makeText(MainActivity.this, "正在移入回收站…", Toast.LENGTH_SHORT).show();
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    TrashManager.Item item = TrashManager.moveToTrash(file, trashRoot);
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (isFinishing() || isDestroyed()) {
                                                return;
                                            }
                                            Toast.makeText(MainActivity.this,
                                                    "已移入回收站：" + item.name + "（可在「回收站」恢复）",
                                                    Toast.LENGTH_LONG).show();
                                            if (currentDir != null) {
                                                loadDirectory(currentDir);
                                            }
                                        }
                                    });
                                } catch (final Exception e) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(MainActivity.this,
                                                    "移入回收站失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                                                    Toast.LENGTH_LONG).show();
                                        }
                                    });
                                }
                            }
                        }, "ws-trash-move").start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 打开回收站；返回时刷新当前目录（可能恢复了文件）。 */
    private void openTrash() {
        pendingReload = true;
        startActivity(new Intent(this, TrashActivity.class));
    }

    /** 打开存储空间分析（默认分析内部存储根目录）。 */
    private void openStorageAnalysis() {
        startActivity(new Intent(this, StorageAnalysisActivity.class));
    }

    /** 打开重复文件查找，默认扫描当前目录。 */
    private void openDuplicateFinder() {
        Intent intent = new Intent(this, DuplicateFilesActivity.class);
        if (currentDir != null) {
            intent.putExtra(DuplicateFilesActivity.EXTRA_DIR, DirAccess.logicalPath(currentDir));
        }
        pendingReload = true;
        startActivity(intent);
    }

    private void openEditor(File target) {
        if (target == null) {
            return;
        }
        Intent intent = new Intent(this, FileEditorActivity.class);
        intent.putExtra(FileEditorActivity.EXTRA_PATH, target.getAbsolutePath());
        intent.putExtra(FileEditorActivity.EXTRA_IS_NEW, !target.exists());
        pendingReload = true;
        startActivity(intent);
    }

    /** 长按文件 → 发送给 AI（图片给视觉模型看，文本直接读给 AI，不用 AI 再翻目录） */
    private void openWithAi(File target) {
        if (target == null || !target.isFile()) {
            return;
        }
        Intent intent = new Intent(this, WhaleActivity.class);
        intent.putExtra(WhaleActivity.EXTRA_FILE_PATH, target.getAbsolutePath());
        intent.putExtra(WhaleActivity.EXTRA_PROMPT,
                WhaleTools.isImageName(target.getName()) ? "看看这张图片" : "帮我看看这个文件");
        startActivity(intent);
    }

    /** 在终端里打开文件所在目录（跨应用/文件页入口都走这里，默认系统 Shell） */
    private void openInTerminal(File target) {
        if (target == null) {
            return;
        }
        Intent intent = new Intent(this, TerminalActivity.class);
        intent.putExtra(TerminalActivity.EXTRA_PATH, target.getAbsolutePath());
        intent.putExtra(TerminalActivity.EXTRA_FORCE_SYSTEM, true);
        startActivity(intent);
    }

    /** 在桌面创建指向这个文件/文件夹的快捷方式 */
    private void createShortcut(File target) {
        if (target == null) {
            return;
        }
        String message = ShortcutHelper.create(this, target);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ===================== 压缩 / 解压（0.1.14.0） =====================

    /**
     * 压缩/解压依赖的 commons-compress 1.27.1 需要 Android 8.0（API 26）才有的 java.nio.file。
     * 低版本在入口处直接给出明确提示，不进入压缩库代码（ArchiveManager 里还有 LinkageError 兜底）。
     */
    private boolean ensureArchiveSupportedOnThisAndroid() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return true;
        }
        new AlertDialog.Builder(this)
                .setTitle("需要 Android 8.0 及以上")
                .setMessage("当前系统版本过低，压缩/解压功能需要 Android 8.0 及以上。\n\n当前系统：Android "
                        + Build.VERSION.RELEASE + "（API " + Build.VERSION.SDK_INT + "）。\n"
                        + "其它功能不受影响。")
                .setPositiveButton("知道了", null)
                .show();
        return false;
    }

    /** 长按「压缩…」：先选格式（ZIP / tar.gz），确认后压缩到源所在目录 */
    private void showCompressDialog(final File source) {
        if (!ensureArchiveSupportedOnThisAndroid()) {
            return;
        }
        if (source == null || !source.exists()) {
            Toast.makeText(this, "文件或文件夹已不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        if (archiveBusy) {
            Toast.makeText(this, "正在处理另一个压缩/解压任务，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] labels = {"ZIP（通用，推荐）", "tar.gz（Linux / 终端常用）"};
        final String[] formats = {ArchiveManager.FORMAT_ZIP, ArchiveManager.FORMAT_TAR_GZ};
        new AlertDialog.Builder(this)
                .setTitle("压缩：" + source.getName())
                .setSingleChoiceItems(labels, 0, null)
                .setPositiveButton("开始压缩", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int checked = 0;
                        if (dialog instanceof AlertDialog) {
                            int pos = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                            if (pos >= 0 && pos < formats.length) {
                                checked = pos;
                            }
                        }
                        startCompress(source, formats[checked]);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startCompress(final File source, final String format) {
        if (archiveBusy) {
            Toast.makeText(this, "正在处理另一个压缩/解压任务，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        final File dest = ArchiveManager.suggestArchiveFile(source, format);
        if (dest == null) {
            Toast.makeText(this, "无法确定压缩包保存位置", Toast.LENGTH_SHORT).show();
            return;
        }
        archiveCancelRequested = false;
        archiveBusy = true;
        final AlertDialog dialog = showArchiveProgressDialog("压缩",
                "正在压缩到：\n" + dest.getAbsolutePath() + "\n\n准备中…", false);
        final TextView msgView = dialog.findViewById(R.id.tv_archive_progress);
        final ProgressBar bar = dialog.findViewById(R.id.archive_progress_bar);
        final long[] lastUi = {0L};
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                ArchiveManager.Result result = null;
                try {
                    result = ArchiveManager.compress(source, dest, format,
                            new ArchiveManager.ProgressListener() {
                                @Override
                                public void onProgress(final String currentName, final int filesDone,
                                                       final long doneBytes, final long totalBytes) {
                                    long now = System.currentTimeMillis();
                                    boolean finished = totalBytes > 0 && doneBytes >= totalBytes;
                                    if (!finished && now - lastUi[0] < 120) {
                                        return;
                                    }
                                    lastUi[0] = now;
                                    final int percent = totalBytes > 0
                                            ? (int) Math.min(100, doneBytes * 100 / totalBytes) : -1;
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (isFinishing() || isDestroyed() || !dialog.isShowing()) {
                                                return;
                                            }
                                            if (msgView != null) {
                                                msgView.setText("正在压缩到：\n" + dest.getAbsolutePath()
                                                        + "\n\n已处理 " + filesDone + " 个文件"
                                                        + (percent >= 0 ? " · " + percent + "%" : "")
                                                        + "\n" + currentName);
                                            }
                                            if (bar != null && percent >= 0) {
                                                bar.setProgress(percent);
                                            }
                                        }
                                    });
                                }
                            },
                            new ArchiveManager.CancelSignal() {
                                @Override
                                public boolean isCancelled() {
                                    return archiveCancelRequested;
                                }
                            });
                } catch (Throwable t) {
                    final String err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            onArchiveError(dialog, "压缩失败：" + err);
                        }
                    });
                    return;
                }
                final ArchiveManager.Result finalResult = result;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        onArchiveFinished(dialog, finalResult, source, dest, true);
                    }
                });
            }
        }, "archive-compress");
        archiveWorker = worker;
        worker.start();
    }

    /**
     * 长按「解压到…」：先弹对话框问解压到哪（默认同名新文件夹，可改路径、可勾选覆盖），再后台解压。
     * 这是需求「解压前询问解压到哪」的入口。
     */
    private void showExtractDialog(final File archive) {
        if (!ensureArchiveSupportedOnThisAndroid()) {
            return;
        }
        if (archive == null || !archive.isFile()) {
            Toast.makeText(this, "压缩包已不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ArchiveManager.isSupportedArchive(archive.getName())) {
            Toast.makeText(this, "暂不支持该压缩格式，支持 zip / tar / tar.gz / tar.bz2 / gz",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (archiveBusy) {
            Toast.makeText(this, "正在处理另一个压缩/解压任务，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_extract, null);
        final EditText input = view.findViewById(R.id.et_extract_path);
        final CheckBox overwriteBox = view.findViewById(R.id.cb_extract_overwrite);
        TextView info = view.findViewById(R.id.tv_extract_info);
        String format = ArchiveManager.archiveFormatLabel(archive.getName());
        if (info != null) {
            info.setText("压缩包：" + archive.getName()
                    + "\n格式：" + (format == null ? "未知" : format)
                    + " · 大小：" + formatSize(archive.length())
                    + "\n默认解压到同名新文件夹，避免覆盖已有文件；可以直接改下面的路径。");
        }
        File defaultDir = ArchiveManager.suggestExtractDir(archive);
        if (defaultDir == null) {
            defaultDir = new File(archive.getParentFile(), ArchiveManager.stripArchiveExt(archive.getName()));
        }
        if (input != null) {
            input.setText(defaultDir.getAbsolutePath());
            input.setSelection(input.getText().length());
        }
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("解压到哪？")
                .setView(view)
                .setPositiveButton("开始解压", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button start = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (start == null) {
                    return;
                }
                start.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String raw = input == null || input.getText() == null
                                ? "" : input.getText().toString().trim();
                        if (raw.isEmpty()) {
                            if (input != null) {
                                input.setError("请输入解压目标目录");
                            }
                            Toast.makeText(MainActivity.this, "请填写解压到哪个文件夹", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        File target = resolveExtractTarget(raw, archive);
                        if (target == null) {
                            if (input != null) {
                                input.setError("路径无效");
                            }
                            return;
                        }
                        if (target.exists() && !target.isDirectory()) {
                            if (input != null) {
                                input.setError("目标路径是一个文件，不是文件夹");
                            }
                            Toast.makeText(MainActivity.this, "目标路径是一个文件，请换一个文件夹",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (target.getAbsolutePath().equals(archive.getAbsolutePath())) {
                            if (input != null) {
                                input.setError("不能解压到压缩包自身");
                            }
                            return;
                        }
                        boolean overwrite = overwriteBox != null && overwriteBox.isChecked();
                        dialog.dismiss();
                        startExtract(archive, target, overwrite);
                    }
                });
            }
        });
        dialog.show();
    }

    /**
     * 解析用户填的解压目标：
     *  - 绝对路径（/storage/...、/sdcard/...）直接使用；
     *  - ~ 或 ~/xxx 表示手机存储根目录（/storage/emulated/0）；
     *  - 相对路径（如 backup/foo）按压缩包所在目录解析；
     *  - 用 canonical 路径去掉 ..，避免误解压到压缩包自身等边界情况。
     */
    private File resolveExtractTarget(String raw, File archive) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        // 统一把反斜杠当路径分隔符：~\\Download、backup\\foo 这类写法也能正确解析
        String value = raw.trim().replace('\\', '/');
        File externalRoot = Environment.getExternalStorageDirectory();
        if (value.equals("~")) {
            value = externalRoot.getAbsolutePath();
        } else if (value.startsWith("~/") || value.startsWith("~\\")) {
            value = externalRoot.getAbsolutePath() + value.substring(1);
        }
        File target;
        if (value.startsWith("/")) {
            target = new File(value);
        } else {
            File parent = archive.getParentFile();
            if (parent == null) {
                parent = externalRoot;
            }
            target = new File(parent, value);
        }
        try {
            return target.getCanonicalFile();
        } catch (IOException e) {
            return target.getAbsoluteFile();
        }
    }

    private void startExtract(final File archive, final File targetDir, final boolean overwrite) {
        if (archiveBusy) {
            Toast.makeText(this, "正在处理另一个压缩/解压任务，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        archiveCancelRequested = false;
        archiveBusy = true;
        final AlertDialog dialog = showArchiveProgressDialog("解压",
                "正在解压到：\n" + targetDir.getAbsolutePath()
                        + "\n\n压缩包：" + archive.getName()
                        + (overwrite ? "\n已勾选：覆盖已存在的文件" : "\n已存在的文件会跳过")
                        + "\n准备中…", true);
        final TextView msgView = dialog.findViewById(R.id.tv_archive_progress);
        final long[] lastUi = {0L};
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                ArchiveManager.Result result = null;
                try {
                    result = ArchiveManager.extract(archive, targetDir, overwrite,
                            new ArchiveManager.ProgressListener() {
                                @Override
                                public void onProgress(final String currentName, final int filesDone,
                                                       final long doneBytes, final long totalBytes) {
                                    long now = System.currentTimeMillis();
                                    if (now - lastUi[0] < 120) {
                                        return;
                                    }
                                    lastUi[0] = now;
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (isFinishing() || isDestroyed() || !dialog.isShowing()) {
                                                return;
                                            }
                                            if (msgView != null) {
                                                msgView.setText("正在解压到：\n" + targetDir.getAbsolutePath()
                                                        + "\n\n已处理 " + filesDone + " 个文件"
                                                        + (currentName == null ? "" : "\n" + currentName));
                                            }
                                        }
                                    });
                                }
                            },
                            new ArchiveManager.CancelSignal() {
                                @Override
                                public boolean isCancelled() {
                                    return archiveCancelRequested;
                                }
                            });
                } catch (Throwable t) {
                    final String err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            onArchiveError(dialog, "解压失败：" + err);
                        }
                    });
                    return;
                }
                final ArchiveManager.Result finalResult = result;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        onArchiveFinished(dialog, finalResult, archive, targetDir, false);
                    }
                });
            }
        }, "archive-extract");
        archiveWorker = worker;
        worker.start();
    }

    /** 压缩/解压进度对话框：标题 + 动态文字 + 进度条 + 取消按钮 */
    private AlertDialog showArchiveProgressDialog(String title, String message, boolean indeterminate) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_archive_progress, null);
        TextView msgView = view.findViewById(R.id.tv_archive_progress);
        ProgressBar bar = view.findViewById(R.id.archive_progress_bar);
        if (msgView != null) {
            msgView.setText(message);
        }
        if (bar != null) {
            bar.setIndeterminate(indeterminate);
            if (!indeterminate) {
                bar.setMax(100);
                bar.setProgress(0);
            }
        }
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(view)
                .setCancelable(false)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
                if (cancel != null) {
                    cancel.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            requestArchiveCancel(dialog);
                        }
                    });
                }
            }
        });
        dialog.show();
        archiveProgressDialog = dialog;
        return dialog;
    }

    /** 点取消：只设置标记，让后台线程在安全位置停下并清理临时/新建内容 */
    private void requestArchiveCancel(AlertDialog dialog) {
        if (!archiveBusy) {
            return;
        }
        archiveCancelRequested = true;
        if (dialog != null) {
            TextView msgView = dialog.findViewById(R.id.tv_archive_progress);
            if (msgView != null) {
                msgView.setText("正在取消，请稍候…\n已完成的临时内容会自动清理");
            }
            Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (cancel != null) {
                cancel.setEnabled(false);
            }
        }
    }

    private void onArchiveFinished(AlertDialog dialog, ArchiveManager.Result result,
                                   File source, File output, boolean compress) {
        archiveBusy = false;
        archiveCancelRequested = false;
        dismissArchiveDialog(dialog);
        if (isFinishing() || isDestroyed()) {
            return;
        }
        // 无论成功、取消还是失败，都刷新当前目录（可能有新压缩包 / 新解压出的文件）
        if (currentDir != null) {
            loadDirectory(currentDir);
        }
        String action = compress ? "压缩" : "解压";
        if (result == null) {
            showArchiveResultDialog(action + "失败", "操作失败，请重试");
            return;
        }
        if (result.cancelled) {
            Toast.makeText(this, "已取消" + action + "，未完成的临时内容已清理", Toast.LENGTH_LONG).show();
            return;
        }
        if (!result.success) {
            StringBuilder sb = new StringBuilder(result.message == null || result.message.isEmpty()
                    ? (action + "失败") : result.message);
            appendArchiveDetails(sb, result);
            showArchiveResultDialog(action + "失败", sb.toString());
            return;
        }
        StringBuilder sb = new StringBuilder(result.message == null || result.message.isEmpty()
                ? (action + "完成") : result.message);
        appendArchiveDetails(sb, result);
        String location = result.outputPath == null || result.outputPath.isEmpty()
                ? output.getAbsolutePath() : result.outputPath;
        sb.append("\n\n位置：\n").append(location);
        final String finalLocation = location;
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(action + "完成")
                .setMessage(sb.toString())
                .setNegativeButton("关闭", null);
        if (compress) {
            builder.setPositiveButton("打开所在目录", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    File parent = new File(finalLocation).getParentFile();
                    if (parent != null) {
                        navigateToPath(parent.getAbsolutePath());
                    }
                }
            });
        } else {
            builder.setPositiveButton("打开文件夹", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    navigateToPath(finalLocation);
                }
            });
        }
        builder.show();
    }

    private void onArchiveError(AlertDialog dialog, String message) {
        archiveBusy = false;
        archiveCancelRequested = false;
        dismissArchiveDialog(dialog);
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (currentDir != null) {
            loadDirectory(currentDir);
        }
        showArchiveResultDialog("操作失败", message == null || message.isEmpty() ? "未知错误" : message);
    }

    /** 在结果文字后补上跳过/失败条目信息，避免把错误吞掉 */
    private void appendArchiveDetails(StringBuilder sb, ArchiveManager.Result result) {
        if (result.skipped > 0 && sb.indexOf("跳过") < 0) {
            sb.append("\n跳过 ").append(result.skipped).append(" 个条目（目标已存在或条目不安全）");
        }
        if (result.errors != null && !result.errors.isEmpty()) {
            // errors 最多保留 10 条，真实失败数看 result.failed；没有 failed 时退回 errors 条数
            int failedCount = result.failed > 0 ? result.failed : result.errors.size();
            boolean messageAlreadyHasCount = sb.indexOf("失败") >= 0;
            sb.append("\n\n");
            if (messageAlreadyHasCount && result.failed > 0 && result.failed <= result.errors.size()) {
                // 部分失败：message 已写「失败 N 项」，这里只列详情，避免重复计数
                sb.append("失败详情：");
            } else {
                sb.append("有 ").append(failedCount).append(" 项未处理");
                if (result.failed > result.errors.size()) {
                    sb.append("（仅列出前 ").append(result.errors.size()).append(" 条）");
                }
                sb.append("：");
            }
            int shown = Math.min(3, result.errors.size());
            for (int i = 0; i < shown; i++) {
                sb.append("\n· ").append(result.errors.get(i));
            }
            if (result.errors.size() > shown) {
                sb.append("\n· …");
            }
        }
    }

    private void showArchiveResultDialog(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void dismissArchiveDialog(AlertDialog dialog) {
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Exception ignored) {
        }
        if (archiveProgressDialog == dialog) {
            archiveProgressDialog = null;
        }
    }

    @Override
    protected void onDestroy() {
        // 旋转 / 分屏已由 manifest 的 configChanges 处理，不会走到这里；
        // 其它配置变更（如系统字体、深浅色）会重建页面：不取消任务，让后台压缩/解压跑完，
        // 避免“对话框消失 + 任务被清理”的静默失败（结果文件仍会正常生成）。
        // 真正退出（返回 / 被系统销毁）时才取消任务并让 ArchiveManager 清理本次新建内容。
        if (!isChangingConfigurations()) {
            archiveCancelRequested = true;
        }
        try {
            if (archiveProgressDialog != null && archiveProgressDialog.isShowing()) {
                archiveProgressDialog.dismiss();
            }
        } catch (Exception ignored) {
        }
        archiveProgressDialog = null;
        super.onDestroy();
    }

    /** 桌面快捷方式 / 其它页面传进来的路径：跳到文件所在目录 */
    private void navigateToPath(String path) {
        if (path == null || path.trim().isEmpty()) {
            return;
        }
        File target = new File(path.trim());
        boolean zeroWidth = getSharedPreferences("settings", MODE_PRIVATE)
                .getBoolean("zero_width_enabled", false);
        // 0.1.16.1：搜索页 / 快捷方式 / 其它页面传来的路径也可能是普通写法，
        // 实际只能通过零宽写法访问；这里同样做一次兼容解析。
        if (zeroWidth) {
            if (!target.exists()) {
                File zw = DirAccess.withZeroWidth(target);
                if (zw.isDirectory() || zw.isFile()) {
                    target = zw;
                }
            } else if (!target.isFile() && !DirAccess.isReadableDirectory(target)) {
                File zw = DirAccess.withZeroWidth(target);
                if (zw.isDirectory() || zw.isFile()) {
                    target = zw;
                }
            }
        }
        if (!target.isDirectory() && !target.isFile()) {
            Toast.makeText(this, "文件或文件夹已不存在：" + path, Toast.LENGTH_SHORT).show();
            return;
        }
        File dir = target.isFile() ? target.getParentFile() : target;
        File readableDir = DirAccess.resolveReadableDirectory(dir, zeroWidth);
        if (readableDir == null) {
            Toast.makeText(this, "无法打开该位置（系统权限限制）", Toast.LENGTH_SHORT).show();
            return;
        }
        loadDirectory(readableDir);
        if (target.isFile()) {
            Toast.makeText(this, "已定位到 " + target.getName(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 有快捷方式待处理路径时立即跳过去（权限就绪后调用） */
    private void applyPendingStartPath() {
        String path = pendingStartPath;
        if (path == null || path.trim().isEmpty()) {
            return;
        }
        pendingStartPath = null;
        navigateToPath(path);
    }

    /** 新建文件 / 新建文件夹（在当前目录） */
    private void showCreateDialog(final boolean isFile) {
        if (currentDir == null) {
            Toast.makeText(this, "未初始化目录", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(isFile ? "例如 note.txt" : "例如 新文件夹");
        new AlertDialog.Builder(this)
                .setTitle(isFile ? "新建文件" : "新建文件夹")
                .setMessage("位置：" + DirAccess.logicalPath(currentDir))
                .setView(input)
                .setPositiveButton("创建", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String name = input.getText().toString().trim();
                        if (!isValidFileName(name)) {
                            Toast.makeText(MainActivity.this,
                                    "名称不能为空、不能包含 /", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        File target = new File(currentDir, name);
                        if (target.exists()) {
                            Toast.makeText(MainActivity.this, "已存在同名文件或文件夹", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (isFile) {
                            // 真正写入发生在编辑器点“保存”时，取消就不会留下空文件
                            openEditor(target);
                        } else if (target.mkdirs()) {
                            Toast.makeText(MainActivity.this, "已创建文件夹：" + name, Toast.LENGTH_SHORT).show();
                            loadDirectory(currentDir);
                        } else {
                            Toast.makeText(MainActivity.this, "创建失败（权限不足）", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        input.requestFocus();
    }

    private void showRenameDialog(final File file) {
        final EditText input = new EditText(this);
        input.setText(file.getName());
        input.setSelection(file.getName().length());
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String name = input.getText().toString().trim();
                        if (!isValidFileName(name)) {
                            Toast.makeText(MainActivity.this,
                                    "名称不能为空、不能包含 /", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (name.equals(file.getName())) {
                            return;
                        }
                        File parent = file.getParentFile();
                        if (parent == null) {
                            return;
                        }
                        File target = new File(parent, name);
                        if (target.exists()) {
                            Toast.makeText(MainActivity.this, "目标已存在", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String oldPath = file.getAbsolutePath();
                        if (file.renameTo(target)) {
                            remapFileStatus(oldPath, target.getAbsolutePath());
                            Toast.makeText(MainActivity.this, "已重命名为 " + name, Toast.LENGTH_SHORT).show();
                            loadDirectory(currentDir);
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "重命名失败（权限不足或目标已存在）", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        input.requestFocus();
    }

    private void confirmDelete(final File file) {
        boolean isProtected = getSharedPreferences("file_status", MODE_PRIVATE)
                .getStringSet("protected_files", new HashSet<String>())
                .contains(file.getAbsolutePath());
        String message = "确定要彻底删除「" + file.getName() + "」吗？\n此操作不可恢复，不会进入回收站。";
        if (file.isDirectory()) {
            message += "\n该文件夹里的所有内容都会被一并永久删除。";
        }
        if (isProtected) {
            message += "\n\n注意：该文件受保护，删除后监控服务可能会尝试恢复它。";
        }
        new AlertDialog.Builder(this)
                .setTitle("彻底删除")
                .setMessage(message)
                .setPositiveButton("彻底删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (deleteRecursively(file)) {
                            clearFileStatus(file.getAbsolutePath());
                            Toast.makeText(MainActivity.this, "已彻底删除：" + file.getName(), Toast.LENGTH_SHORT).show();
                            loadDirectory(currentDir);
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "删除失败（权限不足或文件被占用）", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static boolean deleteRecursively(File file) {
        if (file == null) {
            return false;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return file.delete();
    }

    private static boolean isValidFileName(String name) {
        if (name == null || name.isEmpty() || name.length() > 255) {
            return false;
        }
        if (".".equals(name) || "..".equals(name)) {
            return false;
        }
        return name.indexOf('/') < 0 && name.indexOf('\0') < 0;
    }

    /** 重命名后同步标记/保护的路径记录 */
    private void remapFileStatus(String oldPath, String newPath) {
        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
        Set<String> marked = new HashSet<>(prefs.getStringSet("marked_files", new HashSet<String>()));
        Set<String> protectedSet = new HashSet<>(prefs.getStringSet("protected_files", new HashSet<String>()));
        boolean changed = false;
        if (marked.remove(oldPath)) {
            marked.add(newPath);
            changed = true;
        }
        if (protectedSet.remove(oldPath)) {
            protectedSet.add(newPath);
            changed = true;
        }
        if (changed) {
            prefs.edit()
                    .putStringSet("marked_files", marked)
                    .putStringSet("protected_files", protectedSet)
                    .apply();
        }
    }

    /** 删除文件后清掉标记/保护和备份 */
    private void clearFileStatus(String path) {
        SharedPreferences prefs = getSharedPreferences("file_status", MODE_PRIVATE);
        Set<String> marked = new HashSet<>(prefs.getStringSet("marked_files", new HashSet<String>()));
        Set<String> protectedSet = new HashSet<>(prefs.getStringSet("protected_files", new HashSet<String>()));
        boolean changed = marked.remove(path);
        changed |= protectedSet.remove(path);
        if (changed) {
            prefs.edit()
                    .putStringSet("marked_files", marked)
                    .putStringSet("protected_files", protectedSet)
                    .apply();
        }
        File backup = new File(new File(getExternalFilesDir(null), "backup"),
                new File(path).getName() + ".backup");
        if (backup.exists()) {
            backup.delete();
        }
    }

    // ===================== 变化检测方法 =====================

    /**
     * @param showPanel 是否展开「扫描结果」面板。启动时的自动扫描保持静默（只弹 Toast 提示），
     *                  避免一打开应用就把文件列表挤短。
     */
    private void performScan(boolean showPanel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                Toast.makeText(this, "需要授权「所有文件访问权限」", Toast.LENGTH_LONG).show();
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                Uri uri = Uri.fromParts("package", getPackageName(), null);
                intent.setData(uri);
                startActivity(intent);
                return;
            }
        }
        new ScanTask(showPanel).execute();
    }

    private class ScanTask extends AsyncTask<Void, Integer, List<ChangeEntry>> {

        private final boolean showPanel;

        ScanTask(boolean showPanel) {
            this.showPanel = showPanel;
        }

        @Override
        protected void onPreExecute() {
            AppState.scanning = true;
            AppState.scanDetail = "正在扫描文件…";
            changeList.clear();
            changeList.add("正在扫描...");
            changeAdapter.notifyDataSetChanged();
            if (changePanel != null && showPanel) {
                changePanel.setVisibility(View.VISIBLE);
            }
            if (changeTitle != null) {
                changeTitle.setText("正在扫描…");
            }
            if (scanProgressBar != null) {
                scanProgressBar.setVisibility(View.VISIBLE);
                scanProgressBar.setIndeterminate(true);
                scanProgressBar.setProgress(0);
            }
        }

        @Override
        protected List<ChangeEntry> doInBackground(Void... voids) {
            previousState = scanner.loadState();
            // 用上次扫描的文件数作为进度条最大值；首次扫描没有历史数据，保持不确定模式
            final int expectedTotal = previousState != null ? previousState.size() : 0;
            publishProgress(0, expectedTotal);

            Map<String, FileInfo> currentState = scanner.scan(new FileScanner.ScanProgressListener() {
                private long lastPublishTime = 0;

                @Override
                public void onProgress(int scannedFiles, String currentPath) {
                    long now = System.currentTimeMillis();
                    // 每 100 个文件或每 200ms 上报一次，避免频繁刷 UI
                    if (scannedFiles % 100 == 0 || now - lastPublishTime >= 200) {
                        lastPublishTime = now;
                        publishProgress(scannedFiles, expectedTotal);
                    }
                }

                @Override
                public void onFinished(int totalFiles) {
                    publishProgress(totalFiles, expectedTotal);
                }
            });

            List<ChangeEntry> changes = scanner.compareMaps(previousState, currentState);
            scanner.saveState(currentState);
            return changes;
        }

        @Override
        protected void onProgressUpdate(Integer... values) {
            if (scanProgressBar == null || values.length < 2) return;
            int scanned = values[0];
            int expected = values[1];
            scanProgressBar.setVisibility(View.VISIBLE);
            if (expected > 0) {
                scanProgressBar.setIndeterminate(false);
                // 关键：把进度条最大值设为上次扫描的文件数，否则进度条会一直显示 100% 看不到进度
                int max = Math.max(expected, scanned + 1);
                if (scanProgressBar.getMax() != max) {
                    scanProgressBar.setMax(max);
                }
                scanProgressBar.setProgress(scanned);
                if (changeTitle != null && expected > 0) {
                    int percent = Math.min(100, scanned * 100 / expected);
                    changeTitle.setText("正在扫描… " + percent + "%（" + scanned + "/" + expected + "）");
                }
            } else {
                scanProgressBar.setIndeterminate(true);
                // 首次扫描无法预知总数，用标题和列表第一行显示已扫描数量
                if (changeTitle != null) {
                    changeTitle.setText("正在扫描… 已扫描 " + scanned + " 个文件");
                }
                if (!changeList.isEmpty()) {
                    changeList.set(0, "正在扫描... 已扫描 " + scanned + " 个文件");
                    changeAdapter.notifyDataSetChanged();
                }
            }
        }

        @Override
        protected void onPostExecute(List<ChangeEntry> changes) {
            AppState.scanning = false;
            AppState.scanDetail = "";
            AppState.lastScanFinishedAt = System.currentTimeMillis();
            changeList.clear();
            if (changes == null || changes.isEmpty()) {
                changeList.add("没有发现变化");
            } else {
                for (ChangeEntry entry : changes) {
                    String sizeStr = entry.info != null ? formatSize(entry.info.size) : "未知";
                    String timeStr = entry.info != null ? formatTime(entry.info.lastModified) : "未知";
                    changeList.add(entry.type + " | " + entry.path + " | " + sizeStr + " | " + timeStr);
                }
            }
            changeAdapter.notifyDataSetChanged();
            if (changeTitle != null) {
                changeTitle.setText(changes == null || changes.isEmpty()
                        ? "扫描结果 · 没有发现变化"
                        : "扫描结果 · " + changes.size() + " 项变化");
            }
            if (!showPanel && changes != null && !changes.isEmpty()) {
                Toast.makeText(MainActivity.this,
                        "扫描完成：" + changes.size() + " 项变化，侧边栏「扫描变化」可查看详情",
                        Toast.LENGTH_LONG).show();
            }
            if (scanProgressBar != null) {
                scanProgressBar.setIndeterminate(false);
                scanProgressBar.setProgress(scanProgressBar.getMax());
                scanProgressBar.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        scanProgressBar.setVisibility(View.GONE);
                    }
                }, 600);
            }
        }
    }

    private String formatSize(long size) {
        if (size < 1024) return size + "B";
        if (size < 1024 * 1024) return (size / 1024) + "KB";
        return (size / (1024 * 1024)) + "MB";
    }

    private String formatTime(long time) {
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault());
        return sdf.format(new java.util.Date(time));
    }

    // ===================== SAF 授权方法 =====================

    /**
     * 打开 Android/data（β：通过 SAF 零宽字符授权访问）。
     *
     * <p>不再因为 pref 为空就直接 Toast 返回：统一启动 SafBrowserActivity，由它依次尝试
     * 已保存的 β 授权与系统仍为 WhaleShell 保留的旧 SAF 授权；都没有时会给出
     * 「重新用零宽 β 授权 / 查看旧授权列表」的可操作引导。</p>
     */
    private void openAndroidData() {
        startActivity(new Intent(this, SafBrowserActivity.class));
    }

    private void requestSafPermission() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            Uri initialUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3A");
            intent.putExtra("android.provider.extra.INITIAL_URI", initialUri);
        } catch (Exception e) {
            // 忽略
        }
        startActivityForResult(intent, REQUEST_CODE_SAF_TREE);
    }

    
    
protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == REQUEST_CODE_MANAGE_STORAGE) {
        // 用户从设置页面返回，重新检查权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                // 已授权，加载目录
                currentDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                loadDirectory(currentDir);
                applyPendingStartPath();
            } else {
                Toast.makeText(this, "未授予权限，部分功能可能无法使用", Toast.LENGTH_LONG).show();
            }
        }
        return;
    }
    // 其他原有处理...
}

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        String path = readStartPath(intent);
        if (path != null && !path.trim().isEmpty()) {
            pendingStartPath = path;
            if (currentDir != null) {
                applyPendingStartPath();
            }
        }
    }

    /** 搜索页定位（EXTRA_OPEN_PATH）优先，其次桌面快捷方式（EXTRA_START_PATH） */
    private String readStartPath(Intent intent) {
        if (intent == null) {
            return null;
        }
        String path = intent.getStringExtra(EXTRA_OPEN_PATH);
        if (path == null || path.trim().isEmpty()) {
            path = intent.getStringExtra(ShortcutHelper.EXTRA_START_PATH);
        }
        return path;
    }
    

    private void testSafAccess(Uri treeUri) {
        DocumentFile root = DocumentFile.fromTreeUri(this, treeUri);
        if (root != null && root.exists() && root.isDirectory()) {
            changeList.clear();
            changeList.add("目录访问成功！");
            changeList.add("路径: " + treeUri.toString());
            DocumentFile[] files = root.listFiles();
            int count = 0;
            for (DocumentFile file : files) {
                if (count++ > 20) break;
                changeList.add(file.getName() + (file.isDirectory() ? " [目录]" : ""));
            }
            if (files.length > 20) {
                changeList.add("... 还有 " + (files.length - 20) + " 项");
            }
            changeAdapter.notifyDataSetChanged();
        } else {
            Toast.makeText(this, "无法访问根目录", Toast.LENGTH_SHORT).show();
        }
    }

    // ===================== 检查更新 =====================

    private String getCurrentVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
            return "1.0";
        }
    }

    private void checkForUpdates(final boolean showLatestToast) {
        new AsyncTask<Void, Void, UpdateChecker.Info>() {
            @Override
            protected UpdateChecker.Info doInBackground(Void... voids) {
                try {
                    String source = getSharedPreferences("settings", MODE_PRIVATE)
                            .getString("update_source", UpdateChecker.SOURCE_GITCODE);
                    return UpdateChecker.fetchLatest(source);
                } catch (Exception e) {
                    e.printStackTrace();
                    return null;
                }
            }

            @Override
            protected void onPostExecute(UpdateChecker.Info info) {
                if (info == null) {
                    if (showLatestToast) {
                        Toast.makeText(MainActivity.this, "检查更新失败，请检查网络", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                String current = getCurrentVersion();
                if (UpdateChecker.compareVersions(info.tag, current) > 0) {
                    showUpdateDialog(info.tag, info.notes);
                } else if (showLatestToast) {
                    Toast.makeText(MainActivity.this,
                            "已是最新版本（当前 " + current + "）", Toast.LENGTH_SHORT).show();
                }
            }
        }.execute();
    }

    /** 自动检查发现新版本时，引导到更新界面 */
    private void showUpdateDialog(String version, String releaseNotes) {
        String message = (releaseNotes == null || releaseNotes.trim().isEmpty())
                ? "发现新版本，是否查看更新详情？" : releaseNotes;
        new AlertDialog.Builder(this)
                .setTitle("发现新版本 " + version)
                .setMessage(message)
                .setPositiveButton("查看更新", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startActivity(new Intent(MainActivity.this, UpdateActivity.class));
                    }
                })
                .setNegativeButton("稍后", null)
                .show();
    }
    // ===================== 其他 =====================

    private void loadLogsFromFile() {
        // 可以根据需要实现
    }

  private void showTutorialDialog() {
    AlertDialog.Builder builder = new AlertDialog.Builder(this);
    builder.setTitle("📖 使用教程");

    // 教程内容（0.1.15.0：界面焕新说明 + 0.1.14.0 新功能；完整版见仓库《使用教程.md》）
    String tutorial =
        "【0.1.16.0 新功能：输入路径 & 文件下载】\n" +
        "· 输入路径：点顶栏第二行路径（或右侧「✎ 输入路径」）→ 输入绝对路径、~（内部存储根目录）、~/Download 或相对当前目录的路径 → 前往；也可粘贴文件路径，会定位到它所在的文件夹。~ 代表 /storage/emulated/0，/sdcard、/sdcard/xxx 会自动映射；输错会在弹窗里提示原因，不会离开当前目录。\n" +
        "· 文件下载：文件页右上角 ⋮ →「下载文件…」，或侧边栏 →「文件下载」。粘贴/输入 http(s) 文件直链 → 选保存文件夹（默认当前目录，可点「选择」或直接改路径；不存在会自动创建）→ 选线程数（1/2/4/8，默认 4）→ 开始下载。\n" +
        "· 多线程：文件 ≥ 1MB 且服务器支持 Range 时按所选线程数分段并行；否则自动单线程；分段中断会从已写入位置续传，失败自动重试最多 3 次。支持 302 等跳转、Content-Disposition 文件名、chunked 未知大小；同名不覆盖，自动改成「name (1).ext」。\n" +
        "· 后台：下载在通知栏显示进度、可取消；退出下载页不会中断，完成后通知点开可定位到文件；下载页「打开所在文件夹」也会回到文件页并刷新。\n" +
        "· 仅支持可直接下载的 http/https 文件直链；返回 HTML 的分享页（多数网盘分享页）会提示改用浏览器复制真正直链；个别校验来源的链接可在「高级选项」填 Referer / Cookie / User-Agent（仅本次、保存在内存）。暂不支持需要登录/验证码/提取码的网页、暂停与跨进程续传。\n\n" +

        "【零、界面焕新（0.1.15.0）】\n" +
        "· 全站升级为深海蓝 + 冰蓝玻璃风格：圆角渐变顶栏、大圆角卡片、彩色文件图标、悬浮胶囊底部导航；搜索、命令查询、终端、Whale、设置、关于、更新和设备页面同步换新；弹窗改为圆角并跟随深浅色。\n" +
        "· 只改外观，原有功能位置和用法不变；完整说明见仓库《使用教程.md》。\n\n" +

        "【一、文件页基础】\n" +
        "· 点击文件夹进入；底部「↑ 返回上级」回到上一层。\n" +
        "· 顶栏第一行是文件夹名 +「N 项」胶囊，第二行是完整路径；点路径或右侧「✎ 输入路径」可直接输入路径访问文件夹（见顶部 0.1.16.0 新功能）。\n" +
        "· 点击文件：按「点击文件的打开方式」打开，默认是直接打开。\n" +
        "· 顶栏右侧圆形放大镜：搜索文件；圆形 ⋮：新建文件、新建文件夹、Android/data（β）、刷新目录。\n\n" +

        "【二、打开方式（新）】\n" +
        "长按文件 →「打开方式…」，三选一：\n" +
        "· 直接打开（默认）：文本进内置编辑器（≤2MB）；其它文件显示文件信息，信息框里可再选「用其它应用打开」或「Whale 打开」。\n" +
        "· 用其它应用打开文件：弹出系统选择器，交给手机里能打开它的 App。\n" +
        "· Whale 打开：把文件作为附件发给 Whale AI；图片会用视觉模型看。\n" +
        "改默认：侧边栏 → 设置 → 文件 →「点击文件的打开方式」。\n" +
        "「发送给 AI」是 Whale 打开的快捷入口；文件夹没有打开方式，点击进入即可。\n\n" +

        "【三、搜索文件（新）】\n" +
        "文件页右上角放大镜 → 搜索文件。\n" +
        "· 范围：当前目录（默认，含子目录）/ 整个存储；输入文件名关键字（不区分大小写）后点「开始搜索」或键盘搜索键。\n" +
        "· 在后台搜索，实时显示已扫描数量与找到数量；点「停止」保留已找到的结果；按 Home 切到后台会继续，旋转屏幕不中断；按返回会取消并离开搜索页。\n" +
        "· 点文件：按默认打开方式打开；点文件夹：回到文件页并定位；长按结果：打开所在目录 / 复制路径。\n" +
        "· 最多显示 500 个结果；只按文件名搜索，不搜文件内容；Android/data 等无权限目录会跳过；整个存储可能较慢，可随时停止。\n\n" +

        "【四、压缩与解压（新）】\n" +
        "· 压缩：长按文件/文件夹 →「压缩…」→ 选 ZIP（通用，推荐）或 tar.gz（Linux / 终端常用）→ 开始压缩。压缩包保存在原目录，重名自动加 (1)，显示进度、可取消。\n" +
        "· 解压：长按压缩包 →「解压到…」→ 弹窗里确认或修改目标文件夹：默认是压缩包同目录下的同名新文件夹，不覆盖已有文件；「~」代表手机存储根目录，相对路径按压缩包所在目录解析（也支持 ~\\Download、backup\\foo 这类反斜杠写法）。需要覆盖时勾选「覆盖已存在的文件」→ 开始解压。\n" +
        "· 支持解压：zip、tar、tar.gz / tgz、tar.bz2 / tbz2、单文件 gz；压缩支持 zip、tar.gz。rar / 7z / xz 暂不支持。\n" +
        "· 安全：拦截 ../ 越界条目（Zip Slip），跳过符号链接/硬链接；取消或失败会清理本次新建的内容（已覆盖的旧文件无法还原）；已存在文件默认跳过并在结果里说明。\n" +
        "· 失败与跳过分开统计：加密 zip / 坏条目等计入失败，部分失败显示「失败 N 项」，全部失败显示「解压失败」并清理本次新建内容；旋转屏幕不会中断压缩/解压。\n" +
        "· 完成后可点「打开文件夹」定位；取消会提示「已取消…」。\n\n" +

        "【五、标记、保护与扫描】\n" +
        "· 长按文件 → 标记：文件变化时通知；保护：被删除时尝试从备份恢复并通知，被修改时更新备份并提醒（不会回滚旧内容）；清除状态：一键去掉标记/保护。\n" +
        "· 侧边栏 → 扫描变化：对比上次结果列出新增/删除；首次较慢；自动扫描只在后台静默进行。\n\n" +

        "【六、终端与命令查询（新）】\n" +
        "· 底部导航「终端」；首次启动自动检测 Alpine（proot），不可用时自动切系统 Shell；设置里可手动切换。\n" +
        "· 顶部「命令」→ 命令查询：可搜索命令名、中文说明或示例（如：压缩、find、权限），也可按分类筛选；点命令看说明与示例，点「填入终端」把示例填进输入框（不自动执行，可修改后再回车）；「复制示例」可复制。\n" +
        "· 命令说明会标注 Alpine 与系统 Shell 的差异：apk 只有 Alpine 有；Alpine 里 /home 是终端自己的目录（App 私有目录，不是手机共享存储，看不到 /sdcard），系统 Shell 可直接访问 /sdcard；部分命令需 apk add 安装。\n" +
        "· 快捷按键栏：粘贴 / 复制 / 键盘 / 诊断 / 历史 ↑↓ / 符号；长按「粘贴」= 粘贴并执行。\n" +
        "· 危险命令确认：rm -rf /、rm -rf /*、rm -rf /sdcard、rm -rf ~ 等会先弹确认框说明后果；取消后命令放回输入框；AI 的 run_linux_command 会直接拒绝。系统 Shell 与 App 同权限，删除、覆盖、dd、mkfs 等务必谨慎。\n" +
        "· 更详细的步骤见仓库《使用教程.md》。\n\n" +

        "【七、Whale（AI）与其他】\n" +
        "· 底部导航「Whale」：DeepSeek 对话；输入框左侧可发图片/文件；长按文件「发送给 AI」或「Whale 打开」也能发；顶部可切换 Linux 开关与执行环境。\n" +
        "· 长按文件 → 用终端打开 / 创建桌面快捷方式 / 编辑 / 重命名 / 删除；其它 App 可把文件打开或分享给 WhaleShell。\n" +
        "· 侧边栏：扫描变化、目录授权、检查更新、进程管理、已安装应用、使用教程、设置、关于。\n" +
        "· 设置 → 文件 → 点击文件的打开方式；设置 → 跨应用关联 → 系统默认应用（把 WhaleShell 设为某些文件类型的系统默认应用）。\n\n" +

        "【已知限制】\n" +
        "· 压缩/解压需 Android 8.0 及以上；更低版本会提示「系统版本过低」，其它功能仍可用（Android 6–7 需手动授予存储权限）。\n" +
        "· rar / 7z / xz 压缩包暂不支持；加密 zip 不支持（计入失败，全部失败会显示解压失败）；解压不保留权限位与修改时间，不创建符号链接（tar/zip 链接会跳过）。\n" +
        "· 搜索只按文件名（最多 500 条）；打开方式取决于手机里装了哪些 App；系统 Shell 没有 apk 等 Alpine 工具。\n" +
        "· 鸿蒙 NEXT / 卓易通上 proot 可能不可用，终端会自动回退系统 Shell。\n\n" +

        "因为学业原因，作者更新频率会比较慢，带来不便请见谅。\n" +
        "有问题或建议，欢迎到 GitCode 仓库提 Issue。";

    // 创建可滚动的 TextView
    TextView textView = new TextView(this);
    textView.setText(tutorial);
    textView.setPadding(40, 20, 40, 20);
    textView.setTextSize(14);
    textView.setTextIsSelectable(true);

    ScrollView scrollView = new ScrollView(this);
    scrollView.addView(textView);
    scrollView.setPadding(20, 20, 20, 20);

    builder.setView(scrollView);
    builder.setPositiveButton("知道了", null);
    builder.show();
}

        @Override
protected void onResume() {
    super.onResume();
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (Environment.isExternalStorageManager()) {
            // 权限已授予，如果当前目录为空，重新加载
            if (fileList.isEmpty() && currentDir != null) {
                loadDirectory(currentDir);
            }
        }
    }
    // 从编辑器返回：刷新当前目录，显示新建/修改/重命名的结果
        if (pendingReload && currentDir != null) {
            pendingReload = false;
            loadDirectory(currentDir);
        }
        if (bottomNav != null) {
            BottomNavHelper.setup(this, bottomNav, R.id.file_scan, false);
        }
        // 原有的服务启动逻辑...
}
    

    private boolean isServiceRunning(Class<?> serviceClass) {
        ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (serviceClass.getName().equals(service.service.getClassName())) {
                return true;
            }
        }
        return false;
    }
// ===================== 自定义适配器 =====================

    private class FileAdapter extends ArrayAdapter<String> {
        private Context context;
        private List<String> fileNames;
        private File currentDir;
        /** 0.1.21.0：复用行内视图，避免每次绑定都 findViewById。 */
        private final class FileRowHolder {
            TextView name;
            TextView meta;
            ImageView icon;
        }

        // 0.1.21.0：滚动列表时不再对同一文件夹反复 listFiles()；切目录时清空。
        private final java.util.HashMap<String, Integer> folderCounts =
                new java.util.HashMap<String, Integer>();
        // 0.1.21.0：日期格式器与 SharedPreferences 只创建一次，降低滚动时的分配。
        private final java.text.SimpleDateFormat dateFormat =
                new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault());
        private final SharedPreferences fileStatusPrefs;

        public FileAdapter(Context context, List<String> fileNames, final File currentDir) {
            super(context, android.R.layout.simple_list_item_1, fileNames);
            this.context = context;
            this.fileNames = fileNames;
            this.currentDir = currentDir;
            this.fileStatusPrefs = context.getSharedPreferences("file_status", MODE_PRIVATE);
            
                fileListView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
                                @Override
                                public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                                        String fileName = fileList.get(position);
                                        File selected = new File(currentDir, fileName);
                                        showPopupMenu(view, selected, position);
                                        return true;
                                }

                                
                        });
                        
        }

        public void updateCurrentDir(File newDir) {
            this.currentDir = newDir;
            folderCounts.clear();
        }

        /** 文件副标题：文件夹项数 / 文件大小 + 修改时间 */
        private String describeFile(File file) {
            if (file.isDirectory()) {
                String path = file.getAbsolutePath();
                Integer cached = folderCounts.get(path);
                int count;
                if (cached != null) {
                    count = cached;
                } else {
                    File[] children = file.listFiles();
                    count = children == null ? 0 : children.length;
                    folderCounts.put(path, count);
                }
                return count > 0 ? "文件夹 · " + count + " 项" : "文件夹";
            }
            String size = android.text.format.Formatter.formatFileSize(context, file.length());
            String time = dateFormat.format(new Date(file.lastModified()));
            return size + " · " + time;
        }

        /** 文件类型：0 文件夹 / 1 文档 / 2 图片 / 3 压缩包 / 4 安装包 / 5 音频 / 6 视频 / 7 其它 */
        private int fileKind(File file) {
            return FileTypeCatalog.kindOf(file);
        }

        /** 给文件图标上色：彩色圆角方块底 + 同色系图标 */
        private void applyFileIcon(ImageView iconView, int kind) {
            int bgRes;
            int iconRes;
            int colorRes;
            switch (kind) {
                case 0:
                    bgRes = R.drawable.bg_type_folder;
                    iconRes = R.drawable.ic_type_folder;
                    colorRes = R.color.type_folder_icon;
                    break;
                case 1:
                    bgRes = R.drawable.bg_type_doc;
                    iconRes = R.drawable.ic_type_doc;
                    colorRes = R.color.type_doc_icon;
                    break;
                case 2:
                    bgRes = R.drawable.bg_type_image;
                    iconRes = R.drawable.ic_type_image;
                    colorRes = R.color.type_image_icon;
                    break;
                case 3:
                    bgRes = R.drawable.bg_type_archive;
                    iconRes = R.drawable.ic_type_archive;
                    colorRes = R.color.type_archive_icon;
                    break;
                case 4:
                    bgRes = R.drawable.bg_type_apk;
                    iconRes = R.drawable.ic_type_apk;
                    colorRes = R.color.type_apk_icon;
                    break;
                case 5:
                    bgRes = R.drawable.bg_type_audio;
                    iconRes = R.drawable.ic_type_audio;
                    colorRes = R.color.type_audio_icon;
                    break;
                case 6:
                    bgRes = R.drawable.bg_type_video;
                    iconRes = R.drawable.ic_type_video;
                    colorRes = R.color.type_video_icon;
                    break;
                case 7:
                    bgRes = R.drawable.bg_type_markdown;
                    iconRes = R.drawable.ic_type_markdown;
                    colorRes = R.color.type_markdown_icon;
                    break;
                case 8:
                    bgRes = R.drawable.bg_type_text;
                    iconRes = R.drawable.ic_type_text;
                    colorRes = R.color.type_text_icon;
                    break;
                case 9:
                    bgRes = R.drawable.bg_type_code;
                    iconRes = R.drawable.ic_type_code;
                    colorRes = R.color.type_code_icon;
                    break;
                case 10:
                    bgRes = R.drawable.bg_type_unknown;
                    iconRes = R.drawable.ic_type_unknown;
                    colorRes = R.color.type_unknown_icon;
                    break;
                default:
                    bgRes = R.drawable.bg_type_other;
                    iconRes = R.drawable.ic_type_other;
                    colorRes = R.color.type_other_icon;
                    break;
            }
            iconView.setBackgroundResource(bgRes);
            iconView.setImageResource(iconRes);
            iconView.setColorFilter(ContextCompat.getColor(context, colorRes), PorterDuff.Mode.SRC_IN);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            FileRowHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(context).inflate(R.layout.list_item_file, parent, false);
                holder = new FileRowHolder();
                holder.name = convertView.findViewById(R.id.file_name);
                holder.meta = convertView.findViewById(R.id.file_meta);
                holder.icon = convertView.findViewById(R.id.icon);
                convertView.setTag(holder);
            } else {
                holder = (FileRowHolder) convertView.getTag();
            }

            String fileName = fileNames.get(position);
            File file = new File(currentDir, fileName);

            if (holder.meta != null) {
                holder.meta.setText(describeFile(file));
            }

            applyFileIcon(holder.icon, fileKind(file));

// 检查是否受保护
Set<String> protectedSet = fileStatusPrefs.getStringSet("protected_files", new HashSet<>());
String fullPath = file.getAbsolutePath();
boolean isProtected = protectedSet != null && protectedSet.contains(fullPath);

holder.name.setText(fileName + (isProtected ? " 🔒" : ""));
            return convertView;
        }
    }
    
    
}
