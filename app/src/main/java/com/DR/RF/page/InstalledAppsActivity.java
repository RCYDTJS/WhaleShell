package com.DR.RF.page;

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
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.filelogic.AppInventory;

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
        String message = "包名：" + entry.packageName
                + (entry.version == null || entry.version.isEmpty() ? "" : "\n版本：" + entry.version)
                + "\n类型：" + (entry.system ? "系统应用" : "用户应用");
        new AlertDialog.Builder(this)
                .setTitle(entry.label)
                .setMessage(message)
                .setPositiveButton("启动", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        launchApp(entry);
                    }
                })
                .setNeutralButton("应用信息", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        openAppInfo(entry);
                    }
                })
                .setNegativeButton("卸载", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        uninstall(entry);
                    }
                })
                .show();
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
