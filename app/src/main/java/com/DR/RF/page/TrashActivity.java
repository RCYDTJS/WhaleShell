package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import com.DR.RF.ui.Toast;
import com.DR.RF.ui.Motion;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.DR.RF.R;
import com.DR.RF.filelogic.DirAccess;
import com.DR.RF.filelogic.FileInspector;
import com.DR.RF.filelogic.TrashManager;
import com.DR.RF.filelogic.TrashRoots;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 0.1.17.0 回收站：查看已移入的文件 / 文件夹（点击可恢复或彻底删除），支持一键清空。
 * 移入动作来自文件页长按「移入回收站」以及重复文件查找的清理。
 */
public class TrashActivity extends AppCompatActivity {

    private ListView listView;
    private View emptyView;
    private TextView tvSummary;
    private TextView tvSummarySub;
    private TextView btnEmpty;
    private final List<TrashManager.Item> items = new ArrayList<TrashManager.Item>();
    private TrashAdapter adapter;
    private File trashRoot;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_trash);
        trashRoot = TrashRoots.get(this);

        View back = findViewById(R.id.btn_trash_back);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        listView = findViewById(R.id.lv_trash);
        emptyView = findViewById(R.id.trash_empty);
        tvSummary = findViewById(R.id.tv_trash_summary);
        tvSummarySub = findViewById(R.id.tv_trash_summary_sub);
        btnEmpty = findViewById(R.id.btn_empty_trash);
        adapter = new TrashAdapter();
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        listView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < items.size()) {
                    showItemDialog(items.get(position));
                }
            }
        });
        btnEmpty.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmEmpty();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadTrash();
    }

    private void loadTrash() {
        if (trashRoot == null) {
            trashRoot = TrashRoots.get(this);
        }
        items.clear();
        items.addAll(TrashManager.list(trashRoot));
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        boolean empty = items.isEmpty();
        if (emptyView != null) {
            emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
        if (tvSummary != null) {
            tvSummary.setText(empty ? "回收站是空的" : "共 " + items.size() + " 项");
        }
        if (tvSummarySub != null) {
            if (empty) {
                tvSummarySub.setText("移入回收站的文件会显示在这里");
            } else {
                long total = 0;
                for (TrashManager.Item item : items) {
                    total += item.size;
                }
                tvSummarySub.setText("占用约 " + FileInspector.humanSize(total) + " · 点击条目可恢复或彻底删除");
            }
        }
        if (btnEmpty != null) {
            btnEmpty.setVisibility(empty ? View.GONE : View.VISIBLE);
        }
        // 0.1.26.0：回收站列表错峰入场。
        Motion.staggerList(listView);
    }

    private void showItemDialog(final TrashManager.Item item) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        String message = "原位置：" + DirAccess.logicalPath(item.originalPath)
                + "\n删除时间：" + fmt.format(new Date(item.deletedAt))
                + "\n大小：" + FileInspector.humanSize(item.size)
                + (item.directory ? "（文件夹，含其中全部内容）" : "");
        new LocalizedAlertDialogBuilder(this)
                .setTitle(item.name)
                .setMessage(message)
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        restoreItem(item);
                    }
                })
                .setNeutralButton("彻底删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        confirmDeleteForever(item);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void restoreItem(final TrashManager.Item item) {
        if (busy) {
            return;
        }
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final File restored = TrashManager.restore(item);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            Toast.makeText(TrashActivity.this,
                                    "已恢复到：" + DirAccess.logicalPath(restored),
                                    Toast.LENGTH_LONG).show();
                            loadTrash();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            Toast.makeText(TrashActivity.this,
                                    "恢复失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "ws-trash-restore").start();
    }

    private void confirmDeleteForever(final TrashManager.Item item) {
        new LocalizedAlertDialogBuilder(this)
                .setTitle("彻底删除")
                .setMessage("彻底删除「" + item.name + "」？\n此操作不可恢复。")
                .setPositiveButton("彻底删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        deleteForever(item);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void deleteForever(final TrashManager.Item item) {
        if (busy) {
            return;
        }
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = TrashManager.deletePermanently(item);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        Toast.makeText(TrashActivity.this,
                                ok ? "已彻底删除：" + item.name : "彻底删除失败（权限不足或文件被占用）",
                                Toast.LENGTH_SHORT).show();
                        loadTrash();
                    }
                });
            }
        }, "ws-trash-delete").start();
    }

    private void confirmEmpty() {
        final int count = items.size();
        if (count == 0) {
            return;
        }
        new LocalizedAlertDialogBuilder(this)
                .setTitle("清空回收站")
                .setMessage("将彻底删除回收站里的 " + count + " 项内容，此操作不可恢复。")
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        emptyTrash();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void emptyTrash() {
        if (busy) {
            return;
        }
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int n = TrashManager.empty(trashRoot);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        Toast.makeText(TrashActivity.this, "已清空回收站（" + n + " 项）", Toast.LENGTH_SHORT).show();
                        loadTrash();
                    }
                });
            }
        }, "ws-trash-empty").start();
    }

    private class TrashAdapter extends ArrayAdapter<TrashManager.Item> {
        private final SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

        TrashAdapter() {
            super(TrashActivity.this, R.layout.list_item_trash, items);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(TrashActivity.this)
                        .inflate(R.layout.list_item_trash, parent, false);
            }
            // 0.1.26.0：回收站错峰入场后，复用行复原透明度/位移。
            convertView.setAlpha(1f);
            convertView.setTranslationY(0f);
            TrashManager.Item item = items.get(position);
            TextView name = convertView.findViewById(R.id.tv_trash_name);
            TextView original = convertView.findViewById(R.id.tv_trash_original);
            TextView meta = convertView.findViewById(R.id.tv_trash_meta);
            ImageView icon = convertView.findViewById(R.id.iv_trash_icon);
            name.setText(item.name);
            original.setText("原位置：" + DirAccess.logicalPath(item.originalPath));
            meta.setText("删除于 " + fmt.format(new Date(item.deletedAt))
                    + " · " + FileInspector.humanSize(item.size)
                    + (item.directory ? " · 文件夹" : ""));
            icon.setImageResource(item.directory ? R.drawable.ic_type_folder : R.drawable.ic_type_doc);
            return convertView;
        }
    }
}
