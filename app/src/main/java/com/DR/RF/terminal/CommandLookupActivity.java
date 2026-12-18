package com.DR.RF.terminal;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 终端命令查询页：支持中文/英文/示例关键字实时搜索、分类筛选，
 * 点击命令查看详细用法，再选择「填入终端」（返回示例给 TerminalActivity）或「复制示例」。
 *
 * <p>返回给调用方的 extra 为 {@link #EXTRA_COMMAND}，值是可直接执行的命令示例。
 * 本页只返回文本，不自动执行、不写终端历史。</p>
 *
 * <p>界面沿用终端页的深色风格（term_bg / bg_term_header），与文件页的浅色玻璃风格区分开。</p>
 */
public class CommandLookupActivity extends AppCompatActivity {

    /** 点「填入终端」时返回给 TerminalActivity 的命令示例。 */
    public static final String EXTRA_COMMAND = "command_lookup_command";

    private static final String CATEGORY_ALL = "全部";
    private static final String STATE_QUERY = "cmd_lookup_query";
    private static final String STATE_CATEGORY = "cmd_lookup_category";

    private EditText searchEdit;
    private View clearButton;
    private LinearLayout chipContainer;
    private TextView countText;
    private ListView listView;
    private TextView emptyText;
    private View hintText;

    private final List<CommandCatalog.Command> shown = new ArrayList<>();
    private final List<TextView> chipViews = new ArrayList<>();
    private CommandAdapter adapter;
    private String selectedCategory = CATEGORY_ALL;
    private boolean keyboardVisible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 进入页面默认不弹输入法，保证分类和列表可见；点搜索框时再弹出（manifest 已设 adjustResize）
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(R.layout.activity_command_lookup);

        searchEdit = findViewById(R.id.et_cmd_search);
        clearButton = findViewById(R.id.btn_cmd_clear);
        chipContainer = findViewById(R.id.cmd_chips);
        countText = findViewById(R.id.tv_cmd_count);
        listView = findViewById(R.id.lv_commands);
        emptyText = findViewById(R.id.tv_cmd_empty);
        hintText = findViewById(R.id.tv_cmd_hint);

        findViewById(R.id.btn_cmd_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        adapter = new CommandAdapter();
        listView.setAdapter(adapter);

        buildChips();
        setupSearch();
        setupKeyboardWatcher();

        if (savedInstanceState != null) {
            restoreState(savedInstanceState);
        }
        applyFilter();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (searchEdit != null && searchEdit.getText() != null) {
            outState.putString(STATE_QUERY, searchEdit.getText().toString());
        }
        outState.putString(STATE_CATEGORY, selectedCategory);
    }

    private void restoreState(Bundle state) {
        String savedCategory = state.getString(STATE_CATEGORY, CATEGORY_ALL);
        selectedCategory = CATEGORY_ALL;
        if (savedCategory != null && (CATEGORY_ALL.equals(savedCategory)
                || CommandCatalog.categories().contains(savedCategory))) {
            selectedCategory = savedCategory;
        }
        updateChipStyles();
        String savedQuery = state.getString(STATE_QUERY, "");
        if (savedQuery != null && !savedQuery.isEmpty()) {
            searchEdit.setText(savedQuery);
            searchEdit.setSelection(savedQuery.length());
        }
    }

    // ==================== 分类 chips ====================

    private void buildChips() {
        chipContainer.removeAllViews();
        chipViews.clear();
        List<String> labels = chipLabels();
        for (int i = 0; i < labels.size(); i++) {
            final String label = labels.get(i);
            TextView chip = new TextView(this);
            chip.setText(label);
            chip.setTextSize(12f);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(14), 0, dp(14), 0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            params.setMarginEnd(dp(8));
            chip.setLayoutParams(params);
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (label.equals(selectedCategory)) {
                        return;
                    }
                    selectedCategory = label;
                    updateChipStyles();
                    applyFilter();
                    if (listView.getCount() > 0) {
                        listView.setSelection(0);
                    }
                }
            });
            chipContainer.addView(chip);
            chipViews.add(chip);
        }
        updateChipStyles();
    }

    private static List<String> chipLabels() {
        List<String> labels = new ArrayList<>();
        labels.add(CATEGORY_ALL);
        labels.addAll(CommandCatalog.categories());
        return labels;
    }

    private void updateChipStyles() {
        List<String> labels = chipLabels();
        for (int i = 0; i < chipViews.size() && i < labels.size(); i++) {
            TextView chip = chipViews.get(i);
            boolean selected = labels.get(i).equals(selectedCategory);
            chip.setBackgroundResource(selected
                    ? R.drawable.cmd_chip_selected : R.drawable.cmd_chip_unselected);
            chip.setTextColor(selected ? 0xFFE6FBFF : 0xFFAFC2D3);
            chip.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    // ==================== 搜索与过滤 ====================

    private void setupSearch() {
        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                boolean hasText = s != null && s.length() > 0;
                clearButton.setVisibility(hasText ? View.VISIBLE : View.GONE);
                applyFilter();
                if (listView.getCount() > 0) {
                    listView.setSelection(0);
                }
            }
        });
        searchEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_GO
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    applyFilter();
                    hideKeyboard();
                    return true;
                }
                return false;
            }
        });
        clearButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchEdit.setText("");
                searchEdit.requestFocus();
                showKeyboard();
            }
        });
    }

    /** 按「分类 + 搜索词」叠加过滤并刷新列表；搜索词在 CommandCatalog 里按 AND 匹配、按命令名相关度排序。 */
    private void applyFilter() {
        String rawQuery = searchEdit.getText() == null ? "" : searchEdit.getText().toString();
        String query = rawQuery.trim();
        List<CommandCatalog.Command> matched = CommandCatalog.search(query);
        boolean categoryFilter = !CATEGORY_ALL.equals(selectedCategory);

        shown.clear();
        if (categoryFilter) {
            for (CommandCatalog.Command command : matched) {
                if (selectedCategory.equals(command.category)) {
                    shown.add(command);
                }
            }
        } else {
            shown.addAll(matched);
        }

        boolean filtering = !query.isEmpty() || categoryFilter;
        countText.setText((filtering ? "找到 " : "共 ") + shown.size() + " 条");

        boolean empty = shown.isEmpty();
        emptyText.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
    }

    // ==================== 键盘 ====================

    private void setupKeyboardWatcher() {
        final View root = findViewById(R.id.cmd_lookup_root);
        if (root == null) {
            return;
        }
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        if (isFinishing()) {
                            return;
                        }
                        Rect visibleFrame = new Rect();
                        root.getWindowVisibleDisplayFrame(visibleFrame);
                        int screenHeight = root.getRootView().getHeight();
                        int hiddenHeight = screenHeight - visibleFrame.bottom;
                        boolean visible = hiddenHeight > screenHeight * 0.15;
                        if (visible == keyboardVisible) {
                            return;
                        }
                        keyboardVisible = visible;
                        // 小屏上键盘弹出时隐藏底部提示，把空间让给列表
                        if (hintText != null) {
                            hintText.setVisibility(visible ? View.GONE : View.VISIBLE);
                        }
                    }
                });
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && searchEdit != null) {
            imm.hideSoftInputFromWindow(searchEdit.getWindowToken(), 0);
        }
    }

    private void showKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && searchEdit != null) {
            imm.showSoftInput(searchEdit, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    // ==================== 详情对话框 ====================

    private void showDetailDialog(final CommandCatalog.Command command) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(4));

        TextView meta = new TextView(this);
        meta.setText("分类：" + command.category);
        meta.setTextColor(ContextCompat.getColor(this, R.color.app_accent));
        meta.setTextSize(11f);
        content.addView(meta);

        TextView summary = new TextView(this);
        summary.setText(command.summary);
        summary.setTextColor(ContextCompat.getColor(this, R.color.app_text_primary));
        summary.setTextSize(14f);
        summary.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = dp(6);
        content.addView(summary, summaryParams);

        TextView exampleLabel = new TextView(this);
        exampleLabel.setText("示例（可直接填入终端）");
        exampleLabel.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
        exampleLabel.setTextSize(11f);
        exampleLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(14);
        content.addView(exampleLabel, labelParams);

        TextView example = new TextView(this);
        example.setText(command.example);
        example.setTextColor(0xFF8CF5B8);
        example.setTextSize(13f);
        example.setTypeface(Typeface.MONOSPACE);
        example.setBackgroundResource(R.drawable.cmd_example_bg);
        example.setPadding(dp(12), dp(10), dp(12), dp(10));
        example.setTextIsSelectable(true);
        example.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams exampleParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        exampleParams.topMargin = dp(6);
        content.addView(example, exampleParams);

        if (command.note != null && !command.note.trim().isEmpty()) {
            TextView noteLabel = new TextView(this);
            noteLabel.setText("提示（Alpine / 系统 Shell 可用性与注意事项）");
            noteLabel.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
            noteLabel.setTextSize(11f);
            noteLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            LinearLayout.LayoutParams noteLabelParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            noteLabelParams.topMargin = dp(14);
            content.addView(noteLabel, noteLabelParams);

            TextView note = new TextView(this);
            note.setText(command.note);
            note.setTextColor(ContextCompat.getColor(this, R.color.app_note_text));
            note.setTextSize(12f);
            note.setLineSpacing(dp(2), 1f);
            note.setBackgroundResource(R.drawable.cmd_note_bg);
            note.setPadding(dp(12), dp(10), dp(12), dp(10));
            note.setTextIsSelectable(true);
            LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            noteParams.topMargin = dp(6);
            content.addView(note, noteParams);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(content);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(command.name)
                .setView(scroll)
                .setPositiveButton("填入终端", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        fillCommand(command);
                    }
                })
                .setNeutralButton("复制示例", null)
                .setNegativeButton("关闭", null)
                .show();
        // 覆盖 neutral 按钮的点击：复制后保持对话框打开，方便接着点「填入终端」
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyExample(command);
            }
        });
    }

    /** 把命令示例放进结果并返回终端页；不自动执行、不写历史。 */
    private void fillCommand(CommandCatalog.Command command) {
        Intent data = new Intent();
        data.putExtra(EXTRA_COMMAND, command.example);
        setResult(RESULT_OK, data);
        finish();
    }

    private void copyExample(CommandCatalog.Command command) {
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager == null) {
                Toast.makeText(this, "复制失败：系统剪贴板不可用", Toast.LENGTH_SHORT).show();
                return;
            }
            manager.setPrimaryClip(ClipData.newPlainText("命令示例", command.example));
            Toast.makeText(this, "已复制示例，可粘贴到终端输入框", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "复制失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== 列表适配器 ====================

    private final class CommandAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(CommandLookupActivity.this)
                        .inflate(R.layout.list_item_command, parent, false);
                holder = new ViewHolder();
                holder.name = convertView.findViewById(R.id.tv_cmd_name);
                holder.category = convertView.findViewById(R.id.tv_cmd_category);
                holder.summary = convertView.findViewById(R.id.tv_cmd_summary);
                holder.example = convertView.findViewById(R.id.tv_cmd_example);
                convertView.setTag(holder);
                // 整张卡片可点击：直接弹详情（不直接返回）；用 holder.position 避免复用错位
                convertView.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        ViewHolder tag = (ViewHolder) v.getTag();
                        if (tag != null && tag.position >= 0 && tag.position < shown.size()) {
                            hideKeyboard();
                            showDetailDialog(shown.get(tag.position));
                        }
                    }
                });
            } else {
                holder = (ViewHolder) convertView.getTag();
            }
            holder.position = position;
            CommandCatalog.Command command = shown.get(position);
            boolean danger = CommandCatalog.CATEGORY_DANGER.equals(command.category);
            holder.name.setText(command.name);
            holder.name.setTextColor(danger ? 0xFFFF9AA2 : 0xFF00E5FF);
            holder.category.setText(command.category);
            holder.category.setBackgroundResource(
                    danger ? R.drawable.cmd_tag_danger_bg : R.drawable.cmd_tag_bg);
            holder.category.setTextColor(danger ? 0xFFFF9AA2 : 0xFF66A0FF);
            holder.summary.setText(command.summary);
            holder.example.setText("$ " + command.example);
            return convertView;
        }
    }

    private static final class ViewHolder {
        int position = -1;
        TextView name;
        TextView category;
        TextView summary;
        TextView example;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
