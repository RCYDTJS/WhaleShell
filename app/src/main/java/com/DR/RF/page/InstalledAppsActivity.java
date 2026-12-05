package com.DR.RF.page;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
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

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 已安装应用列表：查看应用名/包名/版本，点击启动，长按查看应用信息或卸载。
 */
public class InstalledAppsActivity extends AppCompatActivity {

    private ListView listView;
    private EditText searchInput;
    private TextView countView;
    private TextView emptyView;
    private ProgressBar progressBar;

    private final List<AppEntry> allApps = new ArrayList<>();
    private final List<AppEntry> shownApps = new ArrayList<>();
    private AppAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_installed_apps);

        listView = findViewById(R.id.lv_apps);
        searchInput = findViewById(R.id.et_app_search);
        countView = findViewById(R.id.tv_app_count);
        emptyView = findViewById(R.id.tv_apps_empty);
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
                final PackageManager pm = getPackageManager();
                final List<AppEntry> loaded = new ArrayList<>();
                List<ApplicationInfo> apps;
                try {
                    apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
                } catch (Exception e) {
                    apps = new ArrayList<>();
                }
                for (ApplicationInfo info : apps) {
                    if (info == null || info.packageName == null) {
                        continue;
                    }
                    AppEntry entry = new AppEntry();
                    entry.packageName = info.packageName;
                    try {
                        entry.label = pm.getApplicationLabel(info).toString();
                    } catch (Exception e) {
                        entry.label = info.packageName;
                    }
                    entry.system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    try {
                        entry.icon = info.loadIcon(pm);
                    } catch (Exception ignored) {
                    }
                    try {
                        entry.version = pm.getPackageInfo(info.packageName, 0).versionName;
                    } catch (Exception ignored) {
                    }
                    loaded.add(entry);
                }
                final Collator collator = Collator.getInstance(Locale.CHINA);
                Collections.sort(loaded, new Comparator<AppEntry>() {
                    @Override
                    public int compare(AppEntry a, AppEntry b) {
                        if (a.system != b.system) {
                            return a.system ? 1 : -1;
                        }
                        return collator.compare(a.label, b.label);
                    }
                });
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        allApps.clear();
                        allApps.addAll(loaded);
                        progressBar.setVisibility(View.GONE);
                        countView.setText(allApps.size() + " 个");
                        applyFilter(searchInput.getText().toString());
                    }
                });
            }
        }, "load-installed-apps").start();
    }

    private void applyFilter(String keyword) {
        String query = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        shownApps.clear();
        for (AppEntry entry : allApps) {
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

    private void launchApp(AppEntry entry) {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(entry.packageName);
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

    private void showActions(final AppEntry entry) {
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

    private void openAppInfo(AppEntry entry) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + entry.packageName));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开应用信息：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void uninstall(AppEntry entry) {
        try {
            Intent intent = new Intent(Intent.ACTION_DELETE);
            intent.setData(Uri.parse("package:" + entry.packageName));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法发起卸载：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static final class AppEntry {
        String label;
        String packageName;
        String version;
        boolean system;
        Drawable icon;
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
            AppEntry entry = shownApps.get(position);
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
