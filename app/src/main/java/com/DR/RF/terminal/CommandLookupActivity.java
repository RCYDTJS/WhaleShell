package com.DR.RF.terminal;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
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
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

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
 * <p>0.1.15.0 Ocean Glass 2.0：本页保持全屏深色终端美学（固定深海蓝渐变 + 青色微光、
 * 圆角深蓝顶栏、玻璃搜索框、胶囊 chips、玻璃命令卡片与代码条、深色圆角详情对话框）。
 * 界面资源全部在 cmd_* / ui_cmd_* / ic_cmd_* 及 ui_cmd_colors/ui_cmd_styles 中，
 * 不改共享 colors/styles；搜索、分类过滤、详情、复制、填入终端的行为保持不变。</p>
 */
public class CommandLookupActivity extends AppCompatActivity {

    /** 点「填入终端」时返回给 TerminalActivity 的命令示例。 */
    public static final String EXTRA_COMMAND = "command_lookup_command";

    private static final String CATEGORY_ALL = "全部";
    private static final String STATE_QUERY = "cmd_lookup_query";
    private static final String STATE_CATEGORY = "cmd_lookup_category";

    // ==================== 固定深色配色（与 values/ui_cmd_colors.xml 保持一致） ====================
    private static final int COLOR_NAME_CYAN = 0xFF5CE1FF;
    private static final int COLOR_NAME_DANGER = 0xFFFF9FA8;
    private static final int COLOR_TAG_TEXT = 0xFF8FD8FF;
    private static final int COLOR_TAG_DANGER_TEXT = 0xFFFFA3AB;
    private static final int COLOR_PROMPT = 0xFF56E0F5;
    private static final int COLOR_CHIP_SELECTED = 0xFFF4FDFF;
    private static final int COLOR_CHIP_UNSELECTED = 0xFFB9CCDE;
    private static final int COLOR_TEXT_SUMMARY = 0xFFE9F2FB;
    private static final int COLOR_TEXT_EXAMPLE = 0xFF8CF5C0;
    private static final int COLOR_TEXT_NOTE = 0xFFF2D79B;
    private static final int COLOR_DIALOG_LABEL = 0xFF8FC3DD;
    private static final int COLOR_BTN_POSITIVE = 0xFFFFFFFF;
    private static final int COLOR_BTN_NEUTRAL = 0xFF63E3F7;
    private static final int COLOR_BTN_NEGATIVE = 0xFFAFC4D8;
    private static final int COLOR_STATUS_BAR = 0xFF091C31;

    private EditText searchEdit;
    private View clearButton;
    private LinearLayout chipContainer;
    private TextView countText;
    private ListView listView;
    /** 空状态整块容器（图标 + 标题 + 说明），显隐由 applyFilter 控制；标题 tv_cmd_empty 保留原 id。 */
    private View emptyState;
    /** 底部提示玻璃小卡（键盘弹出时整块隐藏）；文字 tv_cmd_hint 保留原 id。 */
    private View hintCard;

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
        // 顶栏为深蓝色，状态栏同步为深海蓝（主题里已保证状态栏图标为浅色）
        getWindow().setStatusBarColor(COLOR_STATUS_BAR);

        searchEdit = findViewById(R.id.et_cmd_search);
        clearButton = findViewById(R.id.btn_cmd_clear);
        chipContainer = findViewById(R.id.cmd_chips);
        countText = findViewById(R.id.tv_cmd_count);
        listView = findViewById(R.id.lv_commands);
        emptyState = findViewById(R.id.cmd_empty_state);
        hintCard = findViewById(R.id.cmd_hint_card);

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
            chip.setTextSize(12.5f);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), 0, dp(16), 0);
            chip.setLetterSpacing(0.02f);
            // 34dp 高的胶囊：比旧版 30dp 更舒展，但仍不占用过多纵向空间
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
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
            // 背景仍走 cmd_chip_selected / cmd_chip_unselected：选中为青蓝渐变+亮青描边，未选中为深色玻璃胶囊
            chip.setBackgroundResource(selected
                    ? R.drawable.cmd_chip_selected : R.drawable.cmd_chip_unselected);
            chip.setTextColor(selected ? COLOR_CHIP_SELECTED : COLOR_CHIP_UNSELECTED);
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
        // 空状态改为图标 + 标题 + 说明的整块容器；显隐切换语义与原 tv_cmd_empty 一致
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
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
                        // 小屏上键盘弹出时隐藏底部提示卡，把空间让给列表（逻辑与旧版一致，仅目标改为整块提示卡）
                        if (hintCard != null) {
                            hintCard.setVisibility(visible ? View.GONE : View.VISIBLE);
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

    // ==================== 详情对话框（深色圆角） ====================

    private void showDetailDialog(final CommandCatalog.Command command) {
        final boolean danger = CommandCatalog.CATEGORY_DANGER.equals(command.category);

        // 自定义深色标题：终端图标 + 等宽命令名。AppCompat 会把 customTitle 直接加入 topPanel，
        // 不会套用默认标题模板的内边距，所以这里自带 24dp 左右边距与 20dp 顶部留白。
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(24), dp(20), dp(24), dp(4));

        ImageView titleIcon = new ImageView(this);
        titleIcon.setImageResource(R.drawable.ic_cmd_terminal);
        titleIcon.setBackgroundResource(R.drawable.ui_cmd_icon_bg);
        titleIcon.setPadding(dp(7), dp(7), dp(7), dp(7));
        titleIcon.setColorFilter(danger ? COLOR_NAME_DANGER : COLOR_NAME_CYAN, PorterDuff.Mode.SRC_IN);
        titleRow.addView(titleIcon, new LinearLayout.LayoutParams(dp(30), dp(30)));

        TextView title = new TextView(this);
        title.setText(command.name);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        title.setTextColor(danger ? COLOR_NAME_DANGER : COLOR_NAME_CYAN);
        title.setTextSize(20f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(10);
        titleRow.addView(title, titleParams);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(10), dp(24), dp(6));

        // 分类：改成胶囊小标签（普通=冰蓝，危险=红），固定浅色文字保证在深色面板上的对比度
        TextView meta = new TextView(this);
        meta.setText("分类：" + command.category);
        meta.setTextColor(danger ? COLOR_TAG_DANGER_TEXT : COLOR_TAG_TEXT);
        meta.setTextSize(11f);
        meta.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        meta.setLetterSpacing(0.04f);
        meta.setBackgroundResource(danger ? R.drawable.cmd_tag_danger_bg : R.drawable.cmd_tag_bg);
        meta.setPadding(dp(10), dp(4), dp(10), dp(4));
        content.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView summary = new TextView(this);
        summary.setText(command.summary);
        summary.setTextColor(COLOR_TEXT_SUMMARY);
        summary.setTextSize(14.5f);
        summary.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = dp(12);
        content.addView(summary, summaryParams);

        TextView exampleLabel = new TextView(this);
        exampleLabel.setText("示例（可直接填入终端）");
        exampleLabel.setTextColor(COLOR_DIALOG_LABEL);
        exampleLabel.setTextSize(11.5f);
        exampleLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        exampleLabel.setLetterSpacing(0.05f);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(16);
        content.addView(exampleLabel, labelParams);

        TextView example = new TextView(this);
        example.setText(command.example);
        example.setTextColor(COLOR_TEXT_EXAMPLE);
        example.setTextSize(13.5f);
        example.setTypeface(Typeface.MONOSPACE);
        example.setBackgroundResource(R.drawable.cmd_example_bg);
        example.setPadding(dp(14), dp(12), dp(14), dp(12));
        example.setTextIsSelectable(true);
        example.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams exampleParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        exampleParams.topMargin = dp(6);
        content.addView(example, exampleParams);

        if (command.note != null && !command.note.trim().isEmpty()) {
            TextView noteLabel = new TextView(this);
            noteLabel.setText("提示（Alpine / 系统 Shell 可用性与注意事项）");
            noteLabel.setTextColor(COLOR_DIALOG_LABEL);
            noteLabel.setTextSize(11.5f);
            noteLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            noteLabel.setLetterSpacing(0.05f);
            LinearLayout.LayoutParams noteLabelParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            noteLabelParams.topMargin = dp(16);
            content.addView(noteLabel, noteLabelParams);

            TextView note = new TextView(this);
            note.setText(command.note);
            note.setTextColor(COLOR_TEXT_NOTE);
            note.setTextSize(12.5f);
            note.setLineSpacing(dp(3), 1f);
            note.setBackgroundResource(R.drawable.cmd_note_bg);
            note.setPadding(dp(14), dp(12), dp(14), dp(12));
            note.setTextIsSelectable(true);
            LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            noteParams.topMargin = dp(6);
            content.addView(note, noteParams);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(content);

        final AlertDialog dialog = new LocalizedAlertDialogBuilder(this, R.style.WS_CmdDialog)
                .setCustomTitle(titleRow)
                .setView(scroll)
                .setPositiveButton("填入终端", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        fillCommand(command);
                    }
                })
                .setNeutralButton("复制示例", null)
                .setNegativeButton("关闭", null)
                .create();
        dialog.show();

        // 深色主题下按钮文字/主按钮渐变在 show() 后显式着色，保证三种按钮清晰可见且行为不变：
        // 「填入终端」= 青蓝渐变胶囊 + 白字；「复制示例」= 亮青文字（复制后不关闭）；「关闭」= 柔和浅蓝文字。
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setAllCaps(false);
            positive.setTextColor(COLOR_BTN_POSITIVE);
            positive.setTextSize(14f);
            positive.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            positive.setLetterSpacing(0.02f);
            positive.setBackgroundResource(R.drawable.ui_cmd_btn_primary);
            positive.setPadding(dp(18), 0, dp(18), 0);
            positive.setGravity(Gravity.CENTER);
            // 不覆盖按钮默认的最小高度：与「复制示例 / 关闭」保持同一行高，文字基线对齐
        }
        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutral != null) {
            neutral.setAllCaps(false);
            neutral.setTextColor(COLOR_BTN_NEUTRAL);
            neutral.setTextSize(14f);
            neutral.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            // 覆盖 neutral 按钮的点击：复制后保持对话框打开，方便接着点「填入终端」
            neutral.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyExample(command);
                }
            });
        }
        Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) {
            negative.setAllCaps(false);
            negative.setTextColor(COLOR_BTN_NEGATIVE);
            negative.setTextSize(14f);
        }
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
                holder.icon = convertView.findViewById(R.id.iv_cmd_icon);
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
            holder.name.setTextColor(danger ? COLOR_NAME_DANGER : COLOR_NAME_CYAN);
            // 命令名前的小终端图标：普通=亮青，危险=警示红（与命令名、红色标签呼应）
            holder.icon.setColorFilter(danger ? COLOR_NAME_DANGER : COLOR_NAME_CYAN,
                    PorterDuff.Mode.SRC_IN);
            holder.category.setText(command.category);
            holder.category.setBackgroundResource(
                    danger ? R.drawable.cmd_tag_danger_bg : R.drawable.cmd_tag_bg);
            holder.category.setTextColor(danger ? COLOR_TAG_DANGER_TEXT : COLOR_TAG_TEXT);
            holder.summary.setText(command.summary);
            // 示例代码条：把开头「$ 」提示符染成亮青色，命令文本沿用布局里的柔和青色
            SpannableStringBuilder exampleText = new SpannableStringBuilder();
            exampleText.append("$ ");
            exampleText.setSpan(new ForegroundColorSpan(COLOR_PROMPT), 0, exampleText.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            exampleText.append(command.example);
            holder.example.setText(exampleText);
            return convertView;
        }
    }

    private static final class ViewHolder {
        int position = -1;
        ImageView icon;
        TextView name;
        TextView category;
        TextView summary;
        TextView example;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
