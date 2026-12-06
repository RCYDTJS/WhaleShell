package com.DR.RF.main;

import android.app.ActivityManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.Manifest;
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
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.FileProvider;
import androidx.core.view.GravityCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.drawerlayout.widget.DrawerLayout;

import com.DR.RF.R;
import com.DR.RF.filelogic.ChangeEntry;
import com.DR.RF.filelogic.DirectoryMonitorService;
import com.DR.RF.filelogic.FileInfo;
import com.DR.RF.filelogic.FileScanner;
import com.DR.RF.filelogic.TextFile;
import com.DR.RF.page.AboutActivity;
import com.DR.RF.page.FileEditorActivity;
import com.DR.RF.page.InstalledAppsActivity;
import com.DR.RF.page.SafBrowserActivity;
import com.DR.RF.page.SettingsActivity;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.navigation.NavigationView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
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

    // 文件浏览器
    private ListView fileListView;
    private ArrayAdapter<String> fileAdapter;
    private ArrayList<String> fileList = new ArrayList<>();
    private File currentDir;
    /** 从编辑器返回后需要刷新目录 */
    private boolean pendingReload = false;

    // 变化检测
    private ListView changeListView;
    private ArrayAdapter<String> changeAdapter;
    private ArrayList<String> changeList = new ArrayList<>();
    private FileScanner scanner;
    private Map<String, FileInfo> previousState;
    private ProgressBar scanProgressBar;
    private BottomNavigationView bottomNav;
    /** 等待用户开启「安装未知应用」权限后要安装的 APK */
    private File pendingApk;

    // SAF 授权
    private static final int REQUEST_CODE_SAF_TREE = 1000;
        private Uri savedTreeUri;
        private static final int REQUEST_CODE_MANAGE_STORAGE = 2001;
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
        BottomNavHelper.setup(this, bottomNav, R.id.file_scan);
    }

    private void initAfterAgreement() {
    // 加载背景图
    loadBackgroundImage();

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

    // 扫描进度条（activity_main.xml 中的 progress_bar）
    scanProgressBar = findViewById(R.id.progress_bar);
    if (scanProgressBar != null) {
        scanProgressBar.setVisibility(View.GONE);
    }



    // 初始化文件浏览器
fileListView = findViewById(R.id.file_list);
if (fileListView != null) {
    fileAdapter = new FileAdapter(this, fileList, currentDir);
    fileListView.setAdapter(fileAdapter);

    fileListView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
        @Override
        public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
            String fileName = fileList.get(position);
            File selected = new File(currentDir, fileName);
            if (selected.isDirectory()) {
                if (!canReadDir(selected)) {
                    Toast.makeText(MainActivity.this, "无法访问该目录（系统权限限制）", Toast.LENGTH_SHORT).show();
                    return;
                }
                currentDir = selected;
                loadDirectory(currentDir);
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
    Button btnParent = findViewById(R.id.btn_parent);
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
                // /storage/emulated/0 这类系统受限目录，再往上（/storage/emulated、/storage）
                // 普通应用读不到，listFiles() 返回 null。此时保持当前列表，不要跳到一个空目录。
                if (!canReadDir(parent)) {
                    Toast.makeText(MainActivity.this, "已是可访问的最上层目录（更上层受系统权限限制）", Toast.LENGTH_SHORT).show();
                    return;
                }
                currentDir = parent;
                loadDirectory(currentDir);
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

    // 初始化扫描器并自动扫描
    scanner = new FileScanner(getFilesDir());
    performScan();
    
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

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeAsUpIndicator(R.drawable.ic_menu);
        }
        // setSupportActionBar 之后会重置标题，这里再按当前目录刷新一次
        updateToolbarTitle();

        navView.setNavigationItemSelectedListener(new NavigationView.OnNavigationItemSelectedListener() {
            @Override
            public boolean onNavigationItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.nav_scan) {
                    performScan();
                } else if (id == R.id.nav_authorize) {
                    requestSafPermission();
                } else if (id == R.id.nav_update) {
                    checkForUpdates(true);
                } else if (id == R.id.nav_process) {
                    // 打开进程管理（待实现）
                    Toast.makeText(MainActivity.this, "进程管理开发中", Toast.LENGTH_SHORT).show();
                } else if (id == R.id.nav_apps) {
                    startActivity(new Intent(MainActivity.this, InstalledAppsActivity.class));
                } else if (id == R.id.nav_tutorial) {
                     showTutorialDialog();
                }else if (id == R.id.nav_settings) {
                
                     startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                }else if (id == R.id.nav_about) {
                    Toast.makeText(MainActivity.this, "关于", Toast.LENGTH_SHORT).show();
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
        if (id == R.id.menu_new_file) {
            showCreateDialog(true);
            return true;
        }
        if (id == R.id.menu_new_folder) {
            showCreateDialog(false);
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

    // ===================== 文件浏览器方法 =====================

    /** 目录是否可读（listFiles 返回 null 说明被系统权限限制） */
    private boolean canReadDir(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return false;
        }
        return dir.listFiles() != null;
    }

private void loadDirectory(File dir) {

    boolean zeroWidthEnabled = getSharedPreferences("settings", MODE_PRIVATE)
            .getBoolean("zero_width_enabled", false);

    if (dir != null) {
        String path = dir.getAbsolutePath();
        if (zeroWidthEnabled && path.contains("Android/data")) {
            path = path.replace("Android/data", "Android/\u200Bdata");
        } else if (zeroWidthEnabled && path.contains("Android/obb")) {
            path = path.replace("Android/obb", "Android/\u200Bobb");
        }
        dir = new File(path);
    }

    if (dir == null || !dir.exists() || !dir.isDirectory()) {
        Toast.makeText(this, "无法访问该目录", Toast.LENGTH_SHORT).show();
        return;
    }

    File[] files = dir.listFiles();
    if (files == null) {
        // 权限受限目录（例如 /storage/emulated、/storage）：不要清空当前列表
        Toast.makeText(this, "无法读取该目录（系统权限限制）", Toast.LENGTH_SHORT).show();
        return;
    }

    fileList.clear();
    for (File file : files) {
        fileList.add(file.getName());
    }

    if (fileAdapter != null) {
        if (fileAdapter instanceof FileAdapter) { // 如果你以后用别的 Adapter，这里可能需要泛型
            ((FileAdapter) fileAdapter).updateCurrentDir(dir);
        }
        fileAdapter.notifyDataSetChanged();
    }

    updateToolbarTitle();
}

    /** 标题栏显示当前目录，并支持左右滑动查看完整路径（路径很长时可拖动） */
    private void updateToolbarTitle() {
        Toolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar == null || currentDir == null) {
            return;
        }
        toolbar.setTitle(currentDir.getAbsolutePath());
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            View child = toolbar.getChildAt(i);
            if (child instanceof TextView) {
                TextView title = (TextView) child;
                title.setSingleLine(true);
                title.setHorizontallyScrolling(true);
                title.setEllipsize(null);
                title.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
                title.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
                break;
            }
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
}else if (id == R.id.menu_edit) {
    openEditor(file);
    return true;
} else if (id == R.id.menu_rename) {
    showRenameDialog(file);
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
                menu.findItem(R.id.menu_edit).setVisible(file.isFile()
                        && file.length() <= TextFile.EDITOR_LIMIT
                        && TextFile.isProbablyText(file));
                menu.findItem(R.id.menu_rename).setVisible(true);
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

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        return true;
    }

    /** 点击文件：文本文件直接进编辑器，其它文件显示状态 */
    private void openFile(File selected) {
        if (!selected.exists()) {
            Toast.makeText(this, "文件被删除或无法访问", Toast.LENGTH_SHORT).show();
            loadDirectory(currentDir);
            return;
        }
        if (selected.isFile() && selected.length() <= TextFile.EDITOR_LIMIT
                && TextFile.isProbablyText(selected)) {
            openEditor(selected);
        } else {
            checkFileStatus(selected);
        }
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
                .setMessage("位置：" + currentDir.getAbsolutePath())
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
        String message = "确定要删除「" + file.getName() + "」吗？";
        if (file.isDirectory()) {
            message += "\n该文件夹里的所有内容都会被一并删除。";
        }
        if (isProtected) {
            message += "\n\n注意：该文件受保护，删除后监控服务可能会尝试恢复它。";
        }
        new AlertDialog.Builder(this)
                .setTitle("删除")
                .setMessage(message)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (deleteRecursively(file)) {
                            clearFileStatus(file.getAbsolutePath());
                            Toast.makeText(MainActivity.this, "已删除：" + file.getName(), Toast.LENGTH_SHORT).show();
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

    private void performScan() {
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
        new ScanTask().execute();
    }

    private class ScanTask extends AsyncTask<Void, Integer, List<ChangeEntry>> {
        @Override
        protected void onPreExecute() {
            changeList.clear();
            changeList.add("正在扫描...");
            changeAdapter.notifyDataSetChanged();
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
            } else {
                scanProgressBar.setIndeterminate(true);
                // 首次扫描无法预知总数，用列表第一行显示已扫描数量
                if (!changeList.isEmpty()) {
                    changeList.set(0, "正在扫描... 已扫描 " + scanned + " 个文件");
                    changeAdapter.notifyDataSetChanged();
                }
            }
        }

        @Override
        protected void onPostExecute(List<ChangeEntry> changes) {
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

    /** 打开 Android/data（β：通过 SAF 零宽字符授权访问） */
    private void openAndroidData() {
        String uri = getSharedPreferences("settings", MODE_PRIVATE)
                .getString(SafBrowserActivity.PREF_TREE_URI, null);
        if (uri == null || uri.isEmpty()) {
            Toast.makeText(this, "请先在「设置」里授权 Android/data（零宽字符 β）", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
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
    if (requestCode == 300) {
        // 从「安装未知应用」设置返回，继续安装
        if (pendingApk != null && pendingApk.exists()) {
            installApk(pendingApk);
        }
        return;
    }
    if (requestCode == REQUEST_CODE_MANAGE_STORAGE) {
        // 用户从设置页面返回，重新检查权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                // 已授权，加载目录
                currentDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                loadDirectory(currentDir);
            } else {
                Toast.makeText(this, "未授予权限，部分功能可能无法使用", Toast.LENGTH_LONG).show();
            }
        }
        return;
    }
    // 其他原有处理...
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

    static int compareVersions(String v1, String v2) {
        String[] parts1 = normalizeVersion(v1).split("\\.");
        String[] parts2 = normalizeVersion(v2).split("\\.");
        int len = Math.max(parts1.length, parts2.length);
        for (int i = 0; i < len; i++) {
            int num1 = i < parts1.length ? parseIntSafe(parts1[i]) : 0;
            int num2 = i < parts2.length ? parseIntSafe(parts2[i]) : 0;
            if (num1 != num2) {
                return num1 < num2 ? -1 : 1;
            }
        }
        return 0;
    }

    /** 去掉开头的 v/V、空白和非版本字符，版本号比较不再因大小写崩溃 */
    static String normalizeVersion(String version) {
        if (version == null) {
            return "0";
        }
        String value = version.trim();
        while (value.startsWith("v") || value.startsWith("V")) {
            value = value.substring(1).trim();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.') {
                sb.append(c);
            }
        }
        return sb.length() == 0 ? "0" : sb.toString();
    }

    private static int parseIntSafe(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return 0;
        }
    }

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
        new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... voids) {
                try {
                    java.net.URL url = new java.net.URL("https://api.gitcode.com/api/v5/repos/Fantasm_s/WhaleShell/releases/latest");
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);

                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(conn.getInputStream()));
                    StringBuilder result = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        result.append(line);
                    }
                    reader.close();
                    conn.disconnect();
                    return result.toString();
                } catch (Exception e) {
                    e.printStackTrace();
                    return null;
                }
            }

            @Override
            protected void onPostExecute(String result) {
                if (result == null) {
                    if (showLatestToast) {
                        Toast.makeText(MainActivity.this, "检查更新失败，请检查网络", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                try {
                    JSONObject json = new JSONObject(result);
                    String latestVersion = json.getString("tag_name");
                    String releaseNotes = json.optString("body", "");

                    JSONArray assets = json.optJSONArray("assets");
                    String downloadUrl = null;
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject asset = assets.getJSONObject(i);
                            String name = asset.optString("name", "");
                            if (name.toLowerCase().endsWith(".apk")) {
                                downloadUrl = asset.optString("browser_download_url", null);
                                break;
                            }
                        }
                    }

                    String currentVersion = getCurrentVersion();
                    int compare = compareVersions(latestVersion, currentVersion);
                    if (compare > 0) {
                        if (downloadUrl != null) {
                            showUpdateDialog(latestVersion, downloadUrl, releaseNotes);
                        } else {
                            showNoApkDialog(latestVersion, releaseNotes);
                        }
                    } else if (showLatestToast) {
                        Toast.makeText(MainActivity.this,
                                "已是最新版本（当前 " + currentVersion + "）", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    if (showLatestToast) {
                        Toast.makeText(MainActivity.this, "检查更新失败：数据格式异常", Toast.LENGTH_SHORT).show();
                    }
                }
            }
        }.execute();
    }

    /** 有新版本但 Release 没有上传 APK 时，引导到网页下载 */
    private void showNoApkDialog(String version, String releaseNotes) {
        String message = (releaseNotes == null || releaseNotes.trim().isEmpty() ? "" : releaseNotes + "\n\n")
                + "该版本没有上传 APK 附件，请到 Release 页面手动下载。";
        new AlertDialog.Builder(this)
                .setTitle("发现新版本 " + version)
                .setMessage(message)
                .setPositiveButton("打开页面", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_VIEW,
                                    Uri.parse("https://gitcode.com/Fantasm_s/WhaleShell/releases"));
                            startActivity(intent);
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this,
                                    "没有可用的浏览器", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("稍后", null)
                .show();
    }

    private void showUpdateDialog(String version, final String downloadUrl, String releaseNotes) {
        new AlertDialog.Builder(this)
                .setTitle("发现新版本 " + version)
                .setMessage(releaseNotes)
                .setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        downloadAndInstall(downloadUrl);
                    }
                })
                .setNegativeButton("稍后", null)
                .show();
    }

    private void downloadAndInstall(final String downloadUrl) {
        Toast.makeText(MainActivity.this, "开始下载更新…", Toast.LENGTH_SHORT).show();
        new AsyncTask<String, Integer, File>() {
            @Override
            protected File doInBackground(String... urls) {
                java.io.InputStream input = null;
                java.io.FileOutputStream output = null;
                java.net.HttpURLConnection conn = null;
                try {
                    File downloadDir = new File(getCacheDir(), "updates");
                    if (!downloadDir.exists() && !downloadDir.mkdirs()) {
                        return null;
                    }
                    File apkFile = new File(downloadDir, "WhaleShell_update.apk");
                    if (apkFile.exists() && !apkFile.delete()) {
                        // 旧文件删不掉也继续覆盖
                    }

                    java.net.URL url = new java.net.URL(urls[0]);
                    conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setInstanceFollowRedirects(true);
                    int code = conn.getResponseCode();
                    if (code < 200 || code >= 300) {
                        return null;
                    }
                    int fileSize = conn.getContentLength();

                    input = conn.getInputStream();
                    output = new java.io.FileOutputStream(apkFile);
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    long totalRead = 0;
                    while ((bytesRead = input.read(buffer)) != -1) {
                        output.write(buffer, 0, bytesRead);
                        totalRead += bytesRead;
                        if (fileSize > 0) {
                            publishProgress((int) (totalRead * 100 / fileSize));
                        }
                    }
                    output.flush();
                    return apkFile;
                } catch (Exception e) {
                    e.printStackTrace();
                    return null;
                } finally {
                    try {
                        if (output != null) output.close();
                    } catch (Exception ignored) {
                    }
                    try {
                        if (input != null) input.close();
                    } catch (Exception ignored) {
                    }
                    if (conn != null) conn.disconnect();
                }
            }

            @Override
            protected void onProgressUpdate(Integer... values) {
                if (values[0] % 10 == 0) {
                    Toast.makeText(MainActivity.this, "下载中: " + values[0] + "%", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            protected void onPostExecute(File apkFile) {
                if (apkFile == null || !apkFile.exists()) {
                    Toast.makeText(MainActivity.this, "下载失败，请稍后重试", Toast.LENGTH_LONG).show();
                    return;
                }
                Toast.makeText(MainActivity.this, "下载完成，正在准备安装…", Toast.LENGTH_SHORT).show();
                installApk(apkFile);
            }
        }.execute(downloadUrl);
    }

    private void installApk(final File apkFile) {
        if (apkFile == null || !apkFile.exists()) {
            Toast.makeText(this, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            pendingApk = apkFile;
            new AlertDialog.Builder(this)
                    .setTitle("需要安装权限")
                    .setMessage("请允许「WhaleShell Managet」安装未知应用，然后返回这里继续安装。")
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            try {
                                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                                intent.setData(Uri.parse("package:" + getPackageName()));
                                startActivityForResult(intent, 300);
                            } catch (Exception e) {
                                Toast.makeText(MainActivity.this,
                                        "无法打开安装权限设置", Toast.LENGTH_SHORT).show();
                            }
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        try {
            Uri apkUri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "安装失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
      // ===================== 其他 =====================

    private void loadLogsFromFile() {
        // 可以根据需要实现
    }

  private void showTutorialDialog() {
    AlertDialog.Builder builder = new AlertDialog.Builder(this);
    builder.setTitle("📖 使用教程");

    // 教程内容
    String tutorial =
        "【长按文件】\n" +
        "弹出菜单，可选择：标记/保护等\n\n" +
        
        "【点击文件】\n"+
        "可以查看文件状态\n\n"+
        
        "【标记】\n" +
        "被标记的文件变化时会收到通知提醒\n\n" +

        "【保护】\n" +
        "被保护的文件被删除或修改时会自动恢复\n" +
        "并收到通知提醒\n\n" +

        "【清除状态】\n" +
        "清除该文件的标记和保护状态\n\n" +

        "【扫描变化】\n" +
        "对比这次与上次扫描的结果列出有哪些新增文件\n"+
        "扫描目录变化，首次约170秒\n" +
        "首次扫描会把所有文件都算为新增文件\n"+
        "之后约111秒\n\n" +

        "【实验性功能】\n" +
        "零宽字符漏洞绕过∝ 利用其他方法访问 Android/data/ 目录\n" +
        "[暂不开放]零宽字符漏洞绕过β 利用其他方法访问 Android/data/ 目录\n\n"+
        
        " 因为学业原因，作者更新频率会很慢，为您带来不便请见谅";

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
    // 从其它底部导航页面切回来时，恢复本页的选中状态
    if (bottomNav != null) {
        bottomNav.setSelectedItemId(R.id.file_scan);
    }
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

        public FileAdapter(Context context, List<String> fileNames, final File currentDir) {
            super(context, android.R.layout.simple_list_item_1, fileNames);
            this.context = context;
            this.fileNames = fileNames;
            this.currentDir = currentDir;
            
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
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(context).inflate(R.layout.list_item_file, parent, false);
            }

            String fileName = fileNames.get(position);
            File file = new File(currentDir, fileName);

            TextView textView = convertView.findViewById(R.id.file_name);
            ImageView iconView = convertView.findViewById(R.id.icon);

            textView.setText(fileName);

            if (file.isDirectory()) {
                iconView.setImageResource(R.drawable.ic_folder);
            } else {
                iconView.setImageResource(R.drawable.ic_file);
            }

// 检查是否受保护
SharedPreferences prefs = context.getSharedPreferences("file_status", MODE_PRIVATE);
Set<String> protectedSet = prefs.getStringSet("protected_files", new HashSet<>());
String fullPath = file.getAbsolutePath();
boolean isProtected = protectedSet.contains(fullPath);

textView.setText(fileName + (isProtected ? " 🔒" : ""));
            return convertView;
        }
    }
    
    
}
