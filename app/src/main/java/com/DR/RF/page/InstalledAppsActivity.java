package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;
import com.DR.RF.ui.Localizer;

import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.DR.RF.ui.Toast;
import com.DR.RF.ui.Motion;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.filelogic.AppInventory;
import com.DR.RF.filelogic.ApkExtractor;
import com.DR.RF.main.MainActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 已安装应用列表：查看应用名/包名/版本，点击启动，长按查看应用信息或卸载。
 *
 * 鸿蒙 / 卓易通上 PackageManager 枚举可能被限制，此时自动回退到 `pm list packages`。
 */
public class InstalledAppsActivity extends AppCompatActivity {

    private ListView listView;
    private EditText searchInput;
    private TextView countView;
    private TextView emptyView;
    private TextView noteView;
    private ProgressBar progressBar;

    private final List<AppInventory.AppEntry> allApps = new ArrayList<>();
    private final List<AppInventory.AppEntry> shownApps = new ArrayList<>();
    private AppAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_installed_apps);

        listView = findViewById(R.id.lv_apps);
        searchInput = findViewById(R.id.et_app_search);
        countView = findViewById(R.id.tv_app_count);
        emptyView = findViewById(R.id.tv_apps_empty);
        noteView = findViewById(R.id.tv_apps_note);
        progressBar = findViewById(R.id.pb_apps);

        findViewById(R.id.btn_apps_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        adapter = new AppAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                launchApp(shownApps.get(position));
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                showActions(shownApps.get(position));
                return true;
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
                applyFilter(s.toString());
            }
        });

        loadApps();
    }

    private void loadApps() {
        progressBar.setVisibility(View.VISIBLE);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AppInventory.Result result = AppInventory.load(InstalledAppsActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        allApps.clear();
                        allApps.addAll(result.apps);
                        progressBar.setVisibility(View.GONE);
                        countView.setText(allApps.size() + " 个");
                        if (result.shellFallback) {
                            noteView.setVisibility(View.VISIBLE);
                            noteView.setText("系统限制了应用枚举，已通过 pm 命令读取；"
                                    + "部分应用可能取不到名称/图标，但仍可点击启动。");
                        } else {
                            noteView.setVisibility(View.GONE);
                        }
                        applyFilter(searchInput.getText().toString());
                        // 0.1.26.0：应用列表加载完成后错峰入场（输入筛选时不重复动画）。
                        Motion.staggerList(listView);
                    }
                });
            }
        }, "load-installed-apps").start();
    }

    private void applyFilter(String keyword) {
        String query = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        shownApps.clear();
        for (AppInventory.AppEntry entry : allApps) {
            if (query.isEmpty()
                    || entry.label.toLowerCase(Locale.ROOT).contains(query)
                    || entry.packageName.toLowerCase(Locale.ROOT).contains(query)) {
                shownApps.add(entry);
            }
        }
        adapter.notifyDataSetChanged();
        emptyView.setVisibility(shownApps.isEmpty() && progressBar.getVisibility() != View.VISIBLE
                ? View.VISIBLE : View.GONE);
        listView.setVisibility(shownApps.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void launchApp(AppInventory.AppEntry entry) {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(entry.packageName);
            if (intent == null) {
                String component = AppInventory.resolveLauncherComponent(entry.packageName);
                if (component != null) {
                    int slash = component.indexOf('/');
                    if (slash > 0) {
                        String pkg = component.substring(0, slash);
                        String cls = component.substring(slash + 1);
                        if (cls.startsWith(".")) {
                            cls = pkg + cls;
                        }
                        intent = new Intent();
                        intent.setClassName(pkg, cls);
                    }
                }
            }
            if (intent == null) {
                Toast.makeText(this, "该应用没有可启动的界面", Toast.LENGTH_SHORT).show();
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "启动失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showActions(final AppInventory.AppEntry entry) {
        String[] actions = new String[]{"启动应用", "提取 APK", "应用信息", "卸载"};
        new LocalizedAlertDialogBuilder(this)
                .setTitle(entry.label)
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            launchApp(entry);
                        } else if (which == 1) {
                            extractApk(entry);
                        } else if (which == 2) {
                            openAppInfo(entry);
                        } else if (which == 3) {
                            uninstall(entry);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 0.1.26.4：把应用的 APK 复制到 /storage/emulated/0/WhaleShell/apks。 */
    private void extractApk(final AppInventory.AppEntry entry) {
        Toast.makeText(this, "正在提取 " + entry.label + " 的 APK…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ApkExtractor.Result result = ApkExtractor.extractInstalledApp(
                        getApplicationContext(), entry.packageName, entry.label, entry.version);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        showExtractResult(entry, result);
                    }
                });
            }
        }, "extract-apk").start();
    }

    private void showExtractResult(AppInventory.AppEntry entry, final ApkExtractor.Result result) {
        if (!result.ok) {
            new LocalizedAlertDialogBuilder(this)
                    .setTitle("提取失败")
                    .setMessage(entry.label + "\n" + result.error)
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        StringBuilder msg = new StringBuilder();
        msg.append(Localizer.translate(this, "应用：")).append(entry.label).append("\n");
        msg.append(Localizer.translate(this, "已保存：")).append(result.path).append("\n");
        msg.append(Localizer.translate(this, "主 APK 大小：")).append(humanSize(result.bytes));
        if (result.splitCount > 0) {
            msg.append("\n").append(String.format(Locale.ROOT,
                    Localizer.translate(this, "拆分 APK：已一并复制 %d 个"), result.splitCount));
        }
        if (result.splitFailures > 0) {
            msg.append("\n").append(String.format(Locale.ROOT,
                    Localizer.translate(this, "拆分 APK：有 %d 个未能复制"), result.splitFailures));
        }
        msg.append("\n").append(Localizer.translate(this, "输出目录：")).append(result.directory);
        msg.append("\n\n").append(Localizer.translate(this, "同名文件不会被覆盖，重名时自动加 (2)。"));
        final String dir = result.directory;
        new LocalizedAlertDialogBuilder(this)
                .setTitle("已提取 APK")
                .setMessage(msg.toString())
                .setPositiveButton("打开所在文件夹", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        openInMainActivity(dir);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openInMainActivity(String dirPath) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_OPEN_PATH, dirPath);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            finish();
        } catch (RuntimeException e) {
            Toast.makeText(this, "无法打开所在文件夹：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double v = bytes / 1024.0;
        if (v < 1024) {
            return String.format(Locale.ROOT, "%.2f kB", v);
        }
        v /= 1024.0;
        if (v < 1024) {
            return String.format(Locale.ROOT, "%.2f MB", v);
        }
        return String.format(Locale.ROOT, "%.2f GB", v / 1024.0);
    }

    private void openAppInfo(AppInventory.AppEntry entry) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + entry.packageName));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开应用信息：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void uninstall(AppInventory.AppEntry entry) {
        try {
            Intent intent = new Intent(Intent.ACTION_DELETE);
            intent.setData(Uri.parse("package:" + entry.packageName));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法发起卸载：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private final class AppAdapter extends BaseAdapter {
        private LayoutInflater inflater;

        @Override
        public int getCount() {
            return shownApps.size();
        }

        @Override
        public Object getItem(int position) {
            return shownApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                if (inflater == null) {
                    inflater = LayoutInflater.from(InstalledAppsActivity.this);
                }
                convertView = inflater.inflate(R.layout.list_item_app, parent, false);
            }
            // 0.1.26.0：错峰入场后，复用行复原透明度/位移。
            convertView.setAlpha(1f);
            convertView.setTranslationY(0f);
            AppInventory.AppEntry entry = shownApps.get(position);
            ImageView iconView = convertView.findViewById(R.id.iv_app_icon);
            TextView nameView = convertView.findViewById(R.id.tv_app_name);
            TextView packageView = convertView.findViewById(R.id.tv_app_package);
            TextView badgeView = convertView.findViewById(R.id.tv_app_badge);

            if (entry.icon != null) {
                iconView.setImageDrawable(entry.icon);
            } else {
                iconView.setImageResource(R.drawable.ic_file);
            }
            nameView.setText(entry.label);
            packageView.setText(entry.packageName
                    + (entry.version == null || entry.version.isEmpty() ? "" : " · v" + entry.version));
            badgeView.setVisibility(entry.system ? View.VISIBLE : View.GONE);
            badgeView.setText("系统");
            return convertView;
        }
    }
}
