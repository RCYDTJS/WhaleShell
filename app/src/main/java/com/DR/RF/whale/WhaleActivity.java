package com.DR.RF.whale;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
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
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.main.AppState;
import com.DR.RF.main.BottomNavHelper;
import com.DR.RF.page.DeepSeekClient;
import com.DR.RF.terminal.AlpineExec;
import com.DR.RF.terminal.AlpineStorage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Whale：与 DeepSeek AI 聊天的页面。
 *
 * 2.1 起支持 Tool Calls：AI 可以调用内置 Alpine Linux 虚拟机执行命令，
 * 也可以读取/写入手机文件和浏览目录（见 {@link WhaleTools}）。
 */
public class WhaleActivity extends AppCompatActivity {

    private static final String PREF_API_KEY = "deepseek_api_key";
    private static final String PREF_LINUX_ENABLED = "whale_linux_enabled";
    private static final String PREF_TOOLS_UNSUPPORTED = "whale_tools_unsupported";
    /** true = AI 只用 /system/bin/sh（鸿蒙卓易通等 proot 不可用的环境） */
    private static final String PREF_FORCE_SYSTEM = "whale_force_system_shell";

    /** 一次提问里最多允许的“模型思考 + 工具调用”轮数 */
    private static final int MAX_TOOL_ROUNDS = 12;
    private static final int MAX_HISTORY_MESSAGES = 120;
    private static final int MAX_HISTORY_CHARS = 60000;
    private static final int TOOL_BUBBLE_LIMIT = 1400;

    /** 从文件管理器「发送给 AI」进来时传的文件路径（图片或任意文件） */
    public static final String EXTRA_FILE_PATH = "file_path";
    /** 旧版图片入口，保留兼容 */
    public static final String EXTRA_IMAGE_PATH = "image_path";
    /** 跨应用分享进来时预填到输入框的文字 */
    public static final String EXTRA_PROMPT = "prompt";
    private static final int REQUEST_PICK_IMAGE = 4001;
    private static final int REQUEST_PICK_FILE = 4002;
    /** 历史里最多重新附带几张图片，避免每轮请求都上传一大堆图片 */
    private static final int MAX_HISTORY_IMAGES = 3;
    /** 最近一次用的是哪个选择器，失败重选时沿用（图片 / 任意文件） */
    private int lastPickRequest = REQUEST_PICK_FILE;

    private LinearLayout chatContainer;
    private ScrollView chatScroll;
    private EditText chatInput;
    private Button btnSend;
    private Button btnLinux;
    private TextView tvLinuxStatus;
    private View bottomNav;
    private boolean keyboardVisible = false;
    private SharedPreferences prefs;

    private View imagePreviewBar;
    private ImageView ivAttachPreview;
    private TextView tvAttachName;
    /** 待发送的附件（图片已复制到应用目录） */
    private Attachment pendingAttachment;

    private final List<DeepSeekClient.Message> history = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private volatile boolean busy = false;
    private boolean toolsUnsupported = false;

    private AlpineExec linuxExec;
    private WhaleTools whaleTools;

    private ChatStore chatStore;
    /** 当前会话 id；-1 表示新对话（尚未落库） */
    private long conversationId = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_whale);

        chatContainer = findViewById(R.id.chat_container);
        chatScroll = findViewById(R.id.chat_scroll);
        chatInput = findViewById(R.id.chat_input);
        btnSend = findViewById(R.id.btn_send);
        btnLinux = findViewById(R.id.btn_linux);
        tvLinuxStatus = findViewById(R.id.tv_linux_status);
        imagePreviewBar = findViewById(R.id.image_preview_bar);
        ivAttachPreview = findViewById(R.id.iv_attach_preview);
        tvAttachName = findViewById(R.id.tv_attach_name);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        toolsUnsupported = prefs.getBoolean(PREF_TOOLS_UNSUPPORTED, false);

        chatStore = new ChatStore(this);
        chatStore.purgeOlderThan(System.currentTimeMillis() - ChatStore.RETENTION_MS);

        bottomNav = findViewById(R.id.bottom_nav);
        BottomNavHelper.setup(this, bottomNav, R.id.DeepSeek_AI, false);
        setupKeyboardWatcher();

        findViewById(R.id.btn_api_key).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showApiKeyDialog();
            }
        });

        findViewById(R.id.btn_history).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showConversationList();
            }
        });

        btnLinux.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean enabled = !isLinuxEnabled();
                prefs.edit().putBoolean(PREF_LINUX_ENABLED, enabled).apply();
                if (enabled && toolsUnsupported) {
                    // 用户重新打开 Linux 时再给工具调用一次机会
                    toolsUnsupported = false;
                    prefs.edit().remove(PREF_TOOLS_UNSUPPORTED).apply();
                }
                updateLinuxUi();
                Toast.makeText(WhaleActivity.this,
                        enabled ? "已允许 AI 使用内置 Linux" : "已禁止 AI 使用内置 Linux",
                        Toast.LENGTH_SHORT).show();
            }
        });

        // 点击状态栏：切换 AI 执行环境（自动 / 仅系统 Shell）
        tvLinuxStatus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showExecModeDialog();
            }
        });

        btnSend.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendMessage();
            }
        });

        findViewById(R.id.btn_attach_image).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickAttachment(true);
            }
        });
        View btnAttachFile = findViewById(R.id.btn_attach_file);
        if (btnAttachFile != null) {
            btnAttachFile.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickAttachment(false);
                }
            });
        }
        findViewById(R.id.btn_attach_remove).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearPendingAttachment();
            }
        });

        chatInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendMessage();
                    return true;
                }
                return false;
            }
        });

        // 打开时恢复最近一次对话（30 天内的）；没有历史就显示欢迎语
        ChatStore.Conversation latest = chatStore.latestConversation();
        if (latest != null) {
            loadConversation(latest.id);
        } else {
            startNewConversation();
        }
        updateLinuxUi();

        // 从文件管理器 / 其它 App 进来：把文件挂到输入框上方；分享的文字预填到输入框
        if (savedInstanceState == null) {
            handleIncomingIntent(getIntent());
        }
    }

    /** 处理「发送给 AI」/ 跨应用分享带进来的文件或文字 */
    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String prompt = intent.getStringExtra(EXTRA_PROMPT);
        if (prompt != null && !prompt.trim().isEmpty()) {
            chatInput.setText(prompt.trim());
            chatInput.setSelection(chatInput.getText().length());
        }
        String path = intent.getStringExtra(EXTRA_FILE_PATH);
        if (path == null || path.trim().isEmpty()) {
            path = intent.getStringExtra(EXTRA_IMAGE_PATH);
        }
        if (path == null || path.trim().isEmpty()) {
            return;
        }
        Attachment attachment = Attachment.fromPath(path);
        if (attachment == null) {
            Toast.makeText(this, "文件不存在或无法读取", Toast.LENGTH_SHORT).show();
            return;
        }
        setPendingAttachment(attachment);
        if (attachment.isImage()) {
            chatInput.setHint("想让我看这张图的什么？");
        } else {
            chatInput.setHint("想让我对这个文件做什么？");
        }
    }

    /** 新对话：清空界面，等第一条消息再落库 */
    private void startNewConversation() {
        conversationId = -1;
        history.clear();
        chatContainer.removeAllViews();
        TextView welcome = appendBubble("你好，我是 Whale 🐋（DeepSeek AI）。\n"
                + "点右上角「API Key」填入 DeepSeek API Key 即可开始。\n\n"
                + "我已经接入了软件内置的 Alpine Linux 虚拟机：你可以让我\n"
                + "• 执行命令（ls、grep、apk add、python3…）\n"
                + "• 查看 / 修改手机里的文件\n"
                + "• 列出已安装应用 / 启动其他 App\n"
                + "• 看图：点输入框左边的图片按钮，或在文件页长按图片选「发送给 AI」\n"
                + "• 直接发文件：点「📎」选任意文件（文本会直接读给你），或在文件页长按选「发送给 AI」；\n"
                + "  其它 App 里「用 WhaleShell 打开 / 分享」也会送到这里，不需要我再去翻目录\n"
                + "• 分头做事：遇到整理目录、批量分析这类任务，我会派子智能体去跑，只把结论带回来\n"
                + "• 分析项目、写脚本\n"
                + "• 手机存储互通：Alpine 里的 /mnt/sdcard 就是手机存储（写 /sdcard 也会自动映射），默认读写；可在终端「设置」里改只读或关闭\n"
                + "• 装常用工具/换国内镜像源：终端「设置」→「Alpine 工具与镜像源…」；长任务可开启后台保活\n"
                + "• 下载与网盘：给我直链可以加入后台队列（可暂停 / 继续）；夸克 / UC 分享链接可以解析、浏览并选文件下载\n"
                + "• 复制与导出：每条回复下方有「复制全部 / 选择部分复制 / 导出 .md」，导出的 Markdown 保存在 Download/WhaleMarkdown\n"
                + "鸿蒙/卓易通上 proot 不可用时，AI 会自动改用系统 Shell；"
                + "也可以点下方状态栏手动选「仅系统 Shell」。\n"
                + "右上角「Linux: 开/关」可以随时关闭这个能力。", false);
        attachCopyActions(welcome);
        if (getApiKey().isEmpty()) {
            appendBubble("提示：API Key 可在 platform.deepseek.com 的 API Keys 页面申请，只保存在本机。", false);
        }
        scrollToBottom();
    }

    // ==================== 附件输入 ====================

    /**
     * @param imagesOnly true = 图片按钮，只列图片；false = 文件按钮，任意文件（文本会直接内联给 AI）
     */
    private void pickAttachment(boolean imagesOnly) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(imagesOnly ? "image/*" : "*/*");
        try {
            startActivityForResult(intent, imagesOnly ? REQUEST_PICK_IMAGE : REQUEST_PICK_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode != REQUEST_PICK_IMAGE && requestCode != REQUEST_PICK_FILE)
                || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        lastPickRequest = requestCode;
        Toast.makeText(this, "正在读取文件…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Attachment imported = Attachment.importFromUri(WhaleActivity.this, uri);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                setPendingAttachment(imported);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                showImportError(e);
                            }
                        }
                    });
                }
            }
        }, "whale-file-import").start();
    }

    /** 附件导入失败：说清楚原因（权限 / 文件没了 / 太大），并允许重选 */
    private void showImportError(final Exception error) {
        String hint = Attachment.importErrorHint(error);
        String detail = error.getMessage() == null ? error.toString() : error.getMessage();
        String message = (hint.isEmpty() ? "" : hint + "\n\n") + "错误：" + detail;
        new AlertDialog.Builder(this)
                .setTitle("读取文件失败")
                .setMessage(message)
                .setPositiveButton("重新选择", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        pickAttachment(lastPickRequest == REQUEST_PICK_IMAGE);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void setPendingAttachment(Attachment attachment) {
        pendingAttachment = attachment;
        imagePreviewBar.setVisibility(View.VISIBLE);
        tvAttachName.setText(attachment.summary());
        if (attachment.isImage()) {
            Bitmap thumbnail = decodeThumbnail(attachment.file, 200);
            if (thumbnail != null) {
                ivAttachPreview.setImageBitmap(thumbnail);
            } else {
                ivAttachPreview.setImageResource(R.drawable.ic_image);
            }
        } else {
            ivAttachPreview.setImageResource(R.drawable.ic_doc);
        }
    }

    private void clearPendingAttachment() {
        pendingAttachment = null;
        imagePreviewBar.setVisibility(View.GONE);
        ivAttachPreview.setImageDrawable(null);
    }

    /** 只解码一个很小的缩略图，避免大图占内存 */
    private static Bitmap decodeThumbnail(File file, int maxSide) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 把历史里带路径的图片编码成 data URL（在后台线程调用）。
     * 只保留最近 {@link #MAX_HISTORY_IMAGES} 张，控制请求体和 token 消耗。
     */
    private void prepareImages() {
        int attached = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            DeepSeekClient.Message message = history.get(i);
            if (message.hasImages()) {
                attached++;
                continue;
            }
            if (message.imagePath == null) {
                continue;
            }
            if (attached >= MAX_HISTORY_IMAGES) {
                message.imagePath = null;
                continue;
            }
            try {
                message.imageDataUrls.add(
                        ImageAttachment.toDataUrl(new File(message.imagePath)));
                attached++;
            } catch (final Exception e) {
                message.imagePath = null;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing()) {
                            Toast.makeText(WhaleActivity.this,
                                    "有图片没能发送：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }
    }

    private static boolean hasImages(List<DeepSeekClient.Message> messages) {
        for (DeepSeekClient.Message message : messages) {
            if (message.hasImages()) {
                return true;
            }
        }
        return false;
    }

    /** 加载历史会话到界面 */
    private void loadConversation(long id) {
        conversationId = id;
        history.clear();
        chatContainer.removeAllViews();
        List<ChatStore.StoredMessage> stored = chatStore.loadMessages(id);
        if (stored.isEmpty()) {
            startNewConversation();
            return;
        }
        for (ChatStore.StoredMessage message : stored) {
            String role = message.role == null ? "" : message.role;
            if ("tool".equals(role)) {
                history.add(DeepSeekClient.Message.tool(
                        decodeToolCallId(message.payload), message.content));
                continue;
            }
            if ("assistant".equals(role) && message.payload != null
                    && !message.payload.trim().isEmpty()) {
                List<DeepSeekClient.ToolCall> calls = decodeToolCalls(message.payload);
                history.add(DeepSeekClient.Message.assistantToolCalls(message.content, calls));
                if (message.content != null && !message.content.trim().isEmpty()) {
                    attachCopyActions(appendBubble(message.content, false));
                }
                continue;
            }
            boolean user = "user".equals(role);
            Attachment attachment = user ? Attachment.fromPayload(message.payload) : null;
            String caption = message.content == null ? "" : message.content;
            String display = caption;
            if (user && attachment != null) {
                display = attachment.bubbleLabel()
                        + (caption.trim().isEmpty() ? "" : "\n" + caption);
            } else if (user) {
                String name = Attachment.payloadName(message.payload);
                if (!name.isEmpty()) {
                    display = "📎 " + name + "（文件已不在了）"
                            + (caption.trim().isEmpty() ? "" : "\n" + caption);
                }
            }
            TextView restoredBubble = appendBubble(display, user);
            if (!user && !display.trim().isEmpty()) {
                // 普通 AI 回复（没有工具调用 payload）同样要有「复制全部 / 选择部分复制」。
                attachCopyActions(restoredBubble);
            }
            String modelContent = caption;
            if (user && attachment != null && attachment.savedBlock != null) {
                modelContent = caption + (caption.trim().isEmpty() ? "" : "\n\n") + attachment.savedBlock;
            }
            DeepSeekClient.Message restored = user
                    ? DeepSeekClient.Message.user(modelContent)
                    : DeepSeekClient.Message.assistant(caption);
            if (user && attachment != null && attachment.isImage()) {
                restored.imagePath = attachment.file.getAbsolutePath();
            }
            history.add(restored);
        }
        trimHistory();
        scrollToBottom();
    }

    /** 近期对话列表（保留 30 天） */
    private void showConversationList() {
        if (busy) {
            Toast.makeText(this, "当前对话进行中，等这条消息完成后再切换", Toast.LENGTH_SHORT).show();
            return;
        }
        chatStore.purgeOlderThan(System.currentTimeMillis() - ChatStore.RETENTION_MS);
        final List<ChatStore.Conversation> items = chatStore.listConversations();
        if (items.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("近期对话（保留 30 天）")
                    .setMessage("还没有历史对话。")
                    .setPositiveButton("新对话", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            startNewConversation();
                        }
                    })
                    .setNeutralButton("AI 权限", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            showAiSafetyDialog();
                        }
                    })
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }
        final ListView listView = new ListView(this);
        listView.setAdapter(new ConversationAdapter(items));
        // 仅视觉：透明分隔线 + 8dp 间距 + 两侧留白，让每段历史成为独立的圆角玻璃小卡
        listView.setDivider(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        listView.setDividerHeight(dp(8));
        listView.setSelector(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        listView.setPadding(dp(12), dp(8), dp(12), dp(4));
        listView.setClipToPadding(false);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("近期对话（保留 30 天）")
                .setView(listView)
                .setPositiveButton("新对话", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        startNewConversation();
                    }
                })
                .setNegativeButton("关闭", null)
                .setNeutralButton("AI 权限", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        showAiSafetyDialog();
                    }
                })
                .create();
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                loadConversation(items.get(position).id);
                dialog.dismiss();
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                confirmDeleteConversation(items.get(position), dialog);
                return true;
            }
        });
        dialog.show();
    }

    // ===== 0.1.22.0 AI 操作权限 / 记录 / 撤销 =====

    private String currentAiPermissionMode() {
        return AiPermissionPolicy.normalizeMode(
                AiOperationLog.prefs(this).getString("permission_mode", AiPermissionPolicy.MODE_CONFIRM));
    }

    private void setAiPermissionMode(String mode) {
        AiOperationLog.prefs(this).edit()
                .putString("permission_mode", AiPermissionPolicy.normalizeMode(mode)).apply();
    }

    /** 工作线程调用：在 UI 线程弹确认框并等待用户选择。180 秒未选视为拒绝。 */
    private boolean askToolPermission(final DeepSeekClient.ToolCall call, final String mode) {
        final boolean[] allow = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) {
                    latch.countDown();
                    return;
                }
                String msg = AiPermissionPolicy.preview(call.name, call.arguments)
                        + "\n\n当前权限：" + AiPermissionPolicy.modeLabel(mode);
                new AlertDialog.Builder(WhaleActivity.this)
                        .setTitle("AI 请求执行操作")
                        .setMessage(msg)
                        .setPositiveButton("允许本次", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                allow[0] = true;
                                latch.countDown();
                            }
                        })
                        .setNegativeButton("拒绝", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                latch.countDown();
                            }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override
                            public void onCancel(DialogInterface d) {
                                latch.countDown();
                            }
                        })
                        .show();
            }
        });
        try {
            latch.await(180, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return allow[0];
    }

    private void showAiSafetyDialog() {
        final String mode = currentAiPermissionMode();
        final List<String> lines = AiOperationLog.readLines(this);
        StringBuilder sb = new StringBuilder();
        sb.append("当前权限：").append(AiPermissionPolicy.modeLabel(mode)).append("\n");
        sb.append("记录只保存在本机，最多保留 40 条。\n");
        if (lines.isEmpty()) {
            sb.append("\n还没有 AI 操作记录。");
        } else {
            sb.append("\n最近记录（新→旧）：\n");
            for (int i = 0; i < lines.size(); i++) {
                sb.append("— ").append(lines.get(i)).append("\n");
            }
        }
        String pending = AiUndoManager.pendingLabel(this);
        if (!pending.isEmpty()) {
            sb.append("\n可撤销：最近一次文件操作（").append(pending).append("）");
        } else {
            sb.append("\n可撤销：暂无（只记录普通文件的写入/重命名/移动/复制/删除；命令、下载、安装等不可撤销）");
        }
        new AlertDialog.Builder(this)
                .setTitle("AI 权限与操作记录")
                .setMessage(sb.toString())
                .setPositiveButton("关闭", null)
                .setNeutralButton("切换权限", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        showAiPermissionChooser();
                    }
                })
                .setNegativeButton("撤销最近一次", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        confirmAiUndo();
                    }
                })
                .show();
    }

    private void showAiPermissionChooser() {
        final String[] modes = {AiPermissionPolicy.MODE_READONLY,
                AiPermissionPolicy.MODE_CONFIRM, AiPermissionPolicy.MODE_AUTO};
        final String[] labels = {
                AiPermissionPolicy.modeLabel(modes[0]) + "\n只允许读取和查询；写入、下载、安装、命令都会被拦截",
                AiPermissionPolicy.modeLabel(modes[1]) + "\n每次写入、改文件、执行命令、下载或安装前弹窗，可拒绝",
                AiPermissionPolicy.modeLabel(modes[2]) + "\n不弹窗，只留记录（旧行为，风险最高）"};
        int checked = 1;
        String cur = currentAiPermissionMode();
        for (int i = 0; i < modes.length; i++) if (modes[i].equals(cur)) checked = i;
        new AlertDialog.Builder(this)
                .setTitle("AI 操作权限")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        setAiPermissionMode(modes[which]);
                        d.dismiss();
                        Toast.makeText(WhaleActivity.this,
                                "AI 权限已切换为：" + AiPermissionPolicy.modeLabel(modes[which]),
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmAiUndo() {
        if (!AiUndoManager.hasPending(this)) {
            Toast.makeText(this, "没有可撤销的 AI 文件操作", Toast.LENGTH_SHORT).show();
            return;
        }
        final String label = AiUndoManager.pendingLabel(this);
        new AlertDialog.Builder(this)
                .setTitle("撤销最近一次 AI 文件操作")
                .setMessage("将恢复被覆盖的旧文件，并删除由「" + label + "」刚创建的目标文件。继续吗？")
                .setPositiveButton("撤销", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String r = AiUndoManager.undoLast(WhaleActivity.this);
                        Toast.makeText(WhaleActivity.this, r, Toast.LENGTH_LONG).show();
                        showAiSafetyDialog();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDeleteConversation(final ChatStore.Conversation conversation,
                                           final AlertDialog listDialog) {
        new AlertDialog.Builder(this)
                .setTitle("删除对话")
                .setMessage("确定删除「" + conversation.title + "」吗？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        chatStore.deleteConversation(conversation.id);
                        if (conversationId == conversation.id) {
                            startNewConversation();
                        }
                        listDialog.dismiss();
                        Toast.makeText(WhaleActivity.this, "已删除对话", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static String makeTitle(String text) {
        String title = text.replace('\n', ' ').trim();
        if (title.length() > 20) {
            title = title.substring(0, 20) + "…";
        }
        return title.isEmpty() ? "新对话" : title;
    }

    private String formatConversationTime(long time) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(time));
    }

    private final class ConversationAdapter extends BaseAdapter {
        private final List<ChatStore.Conversation> items;

        ConversationAdapter(List<ChatStore.Conversation> items) {
            this.items = items;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return items.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(WhaleActivity.this)
                        .inflate(R.layout.list_item_conversation, parent, false);
            }
            ChatStore.Conversation item = items.get(position);
            TextView title = convertView.findViewById(R.id.tv_conv_title);
            TextView subtitle = convertView.findViewById(R.id.tv_conv_subtitle);
            title.setText(item.title);
            subtitle.setText(formatConversationTime(item.updatedAt)
                    + " · " + item.messageCount + " 条消息");
            return convertView;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bottomNav != null) {
            // 自绘悬浮导航：回到本页时重新套用选中态（替代旧的 setSelectedItemId）
            BottomNavHelper.setup(this, bottomNav, R.id.DeepSeek_AI, false);
        }
        updateLinuxUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        worker.shutdownNow();
        if (chatStore != null) {
            chatStore.close();
        }
    }

    private boolean isLinuxEnabled() {
        return prefs.getBoolean(PREF_LINUX_ENABLED, true);
    }

    private boolean isForceSystemShell() {
        return prefs.getBoolean(PREF_FORCE_SYSTEM, false);
    }

    private String getApiKey() {
        return prefs.getString(PREF_API_KEY, "").trim();
    }

    private void updateLinuxUi() {
        boolean enabled = isLinuxEnabled();
        btnLinux.setText(enabled ? "Linux: 开" : "Linux: 关");
        // 开 = 薄荷绿玻璃胶囊；关 = 灰白玻璃胶囊（仅呈现，不改变开关逻辑）
        btnLinux.setTextColor(enabled ? 0xFFA6FFD0 : 0xFFD6E0EA);
        btnLinux.setBackgroundResource(enabled
                ? R.drawable.ui_whale_linux_on : R.drawable.ui_whale_linux_off);
        if (!enabled) {
            tvLinuxStatus.setText("内置 Linux：已关闭，AI 只能聊天（在文件页仍可手动使用终端）");
        } else if (isForceSystemShell()) {
            tvLinuxStatus.setText("内置 Linux：AI 使用系统 Shell（/system/bin/sh），点击可切换");
        } else if (linuxExec != null && linuxExec.isPrepared()) {
            tvLinuxStatus.setText("内置 Linux：" + linuxExec.getBackendLabel() + "（点击切换执行环境）");
        } else {
            tvLinuxStatus.setText("内置 Linux：就绪，首次执行命令时自动准备（点击切换执行环境）");
        }
    }

    /** 切换 AI 执行环境：自动（优先 Alpine）/ 仅系统 Shell */
    private void showExecModeDialog() {
        if (busy) {
            Toast.makeText(this, "当前对话进行中，等这条消息完成后再切换", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] items = {
                "自动：优先 Alpine，失败自动回退系统 Shell",
                "仅系统 Shell：/system/bin/sh（鸿蒙 / 卓易通推荐）"
        };
        int checked = isForceSystemShell() ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle("AI 执行环境")
                .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        boolean forceSystem = which == 1;
                        prefs.edit().putBoolean(PREF_FORCE_SYSTEM, forceSystem).apply();
                        resetLinux();
                        updateLinuxUi();
                        Toast.makeText(WhaleActivity.this,
                                forceSystem ? "AI 将只使用 /system/bin/sh" : "AI 将优先使用 Alpine",
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 切换执行环境后重建执行器，让设置立刻生效 */
    private synchronized void resetLinux() {
        linuxExec = null;
        whaleTools = null;
    }

    private synchronized WhaleTools getWhaleTools() {
        if (whaleTools == null) {
            linuxExec = new AlpineExec(this, new AlpineExec.Progress() {
                @Override
                public void onProgress(final String message) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && tvLinuxStatus != null) {
                                tvLinuxStatus.setText("内置 Linux：" + message);
                            }
                        }
                    });
                }
            }, isForceSystemShell());
            whaleTools = new WhaleTools(this, linuxExec, getApiKey(), 0);
        }
        return whaleTools;
    }

    private void showApiKeyDialog() {
        final EditText editText = new EditText(this);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        editText.setHint("sk-...");
        editText.setText(getApiKey());

        new AlertDialog.Builder(this)
                .setTitle("DeepSeek API Key")
                .setMessage("在 platform.deepseek.com → API Keys 里创建，形如 sk-xxxx")
                .setView(editText)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        prefs.edit().putString(PREF_API_KEY, editText.getText().toString().trim()).apply();
                        // 换了 Key，重新尝试工具调用；子智能体也要用新 Key，所以重建工具集
                        toolsUnsupported = false;
                        prefs.edit().remove(PREF_TOOLS_UNSUPPORTED).apply();
                        resetLinux();
                        Toast.makeText(WhaleActivity.this, "API Key 已保存", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void sendMessage() {
        if (busy) {
            Toast.makeText(this, "上一条消息还在处理，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        final String typed = chatInput.getText().toString().trim();
        final Attachment attachment = pendingAttachment;
        if (typed.isEmpty() && attachment == null) {
            return;
        }
        final String text;
        if (!typed.isEmpty()) {
            text = typed;
        } else if (attachment.isImage()) {
            text = "看看这张图片";
        } else {
            text = "帮我看看这个文件";
        }
        final String apiKey = getApiKey();
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "请先设置 DeepSeek API Key", Toast.LENGTH_SHORT).show();
            showApiKeyDialog();
            return;
        }

        chatInput.setText("");
        if (conversationId <= 0) {
            conversationId = chatStore.createConversation(makeTitle(text));
        }
        String payload = null;
        String modelContent = text;
        if (attachment != null) {
            try {
                payload = attachment.toPayload().toString();
            } catch (Exception ignored) {
            }
            modelContent = text + "\n\n" + attachment.promptBlock();
        }
        chatStore.appendMessage(conversationId, "user", text, payload);
        appendBubble(attachment == null ? text : attachment.bubbleLabel() + "\n" + text, true);
        DeepSeekClient.Message userMessage = DeepSeekClient.Message.user(modelContent);
        if (attachment != null && attachment.isImage()) {
            userMessage.imagePath = attachment.file.getAbsolutePath();
        }
        history.add(userMessage);
        clearPendingAttachment();
        final TextView thinking = appendBubble(attachment == null ? "思考中…"
                : (attachment.isImage() ? "正在看图片…" : "正在读文件…"), false);

        busy = true;
        btnSend.setEnabled(false);
        worker.execute(new Runnable() {
            @Override
            public void run() {
                // 先把图片编码成 data URL（大图需要几百毫秒），再发请求
                prepareImages();
                runAgentLoop(apiKey, thinking);
            }
        });
    }

    /**
     * Agent 循环：模型请求 → 执行工具 → 把结果回传 → 直到模型给出最终回答。
     */
    private void runAgentLoop(String apiKey, final TextView thinking) {
        String finalAnswer = null;
        final boolean[] usedTools = {false};
        final List<String> actionLog = new ArrayList<>();
        final Map<String, Integer> callCounts = new HashMap<>();
        AppState.aiBusy = true;
        AppState.aiDetail = "正在请求 AI…";
        try {
            DeepSeekClient client = new DeepSeekClient(apiKey, buildSystemPrompt());
            List<DeepSeekClient.Message> messages = new ArrayList<>();
            messages.add(DeepSeekClient.Message.system(buildSystemPrompt()));
            messages.addAll(history);

            // 带图片时必须用支持视觉的模型，否则 API 会返回 400
            final String model = hasImages(messages)
                    ? DeepSeekClient.MODEL_VISION : DeepSeekClient.MODEL;

            outer:
            for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
                final boolean useTools = isLinuxEnabled() && !toolsUnsupported;
                DeepSeekClient.Reply reply;
                try {
                    reply = client.complete(messages, useTools ? getWhaleTools().definitionsForModel() : null, model);
                } catch (DeepSeekClient.ApiException apiError) {
                    if (useTools && apiError.statusCode == 400
                            && looksLikeToolsUnsupported(apiError.responseBody)) {
                        // 当前 API Key / 模型不支持工具调用：退化为普通聊天，并记住
                        toolsUnsupported = true;
                        prefs.edit().putBoolean(PREF_TOOLS_UNSUPPORTED, true).apply();
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!isFinishing()) {
                                    tvLinuxStatus.setText("内置 Linux：当前模型不支持工具调用，已退化为普通聊天");
                                }
                            }
                        });
                        reply = client.complete(messages, null, model);
                    } else {
                        throw apiError;
                    }
                }

                if (!reply.hasToolCalls()) {
                    finalAnswer = reply.content;
                    if (finalAnswer == null || finalAnswer.trim().isEmpty()) {
                        finalAnswer = "（模型没有返回内容，请再试一次）";
                    }
                    messages.add(DeepSeekClient.Message.assistant(finalAnswer));
                    break;
                }

                // 同一调用重复太多次说明模型在原地打转，先停下来并给出进度
                boolean duplicate = false;
                for (DeepSeekClient.ToolCall call : reply.toolCalls) {
                    Integer used = callCounts.get(callSignature(call));
                    if (used != null && used >= 2) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) {
                    finalAnswer = buildStepSummary(
                            "检测到同样的工具调用已经重复执行过，继续下去只会原地打转，先停在这里。",
                            actionLog);
                    break outer;
                }

                if (!usedTools[0]) {
                    usedTools[0] = true;
                    AppState.aiDetail = "正在执行工具…";
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                thinking.setText("🔧 正在使用内置工具…");
                            }
                        }
                    });
                }

                if (conversationId > 0) {
                    chatStore.appendMessage(conversationId, "assistant",
                            reply.content == null ? "" : reply.content,
                            encodeToolCalls(reply.toolCalls));
                }
                history.add(DeepSeekClient.Message.assistantToolCalls(reply.content, reply.toolCalls));
                messages.add(DeepSeekClient.Message.assistantToolCalls(reply.content, reply.toolCalls));

                for (final DeepSeekClient.ToolCall call : reply.toolCalls) {
                    String signature = callSignature(call);
                    Integer used = callCounts.get(signature);
                    callCounts.put(signature, used == null ? 1 : used + 1);

                    final String action = describeToolCall(call);
                    postBubble("🛠 " + action, false, true);
                    String result;
                    final String aiMode = currentAiPermissionMode();
                    AiPermissionPolicy.Decision decision = AiPermissionPolicy.decide(aiMode, call.name);
                    boolean allowed = decision != AiPermissionPolicy.Decision.DENY;
                    String undoToken = "";
                    try {
                        if (decision == AiPermissionPolicy.Decision.DENY) {
                            result = "【只读模式已拦截】工具 " + call.name
                                    + " 需要写入文件、执行命令或变更系统状态；当前 AI 权限为「只读」。"
                                    + "可在「对话 → AI 权限」里调整。";
                        } else {
                            if (decision == AiPermissionPolicy.Decision.CONFIRM) {
                                allowed = askToolPermission(call, aiMode);
                            }
                            if (!allowed) {
                                result = "【已取消】用户拒绝执行工具 " + call.name + "，本次未做任何改动。";
                            } else {
                                undoToken = AiUndoManager.captureBefore(this, call.name, call.arguments);
                                try {
                                    result = getWhaleTools().execute(call.name, call.arguments);
                                } catch (Exception e) {
                                    result = "工具执行异常：" + e.getMessage();
                                    if (!undoToken.isEmpty()) {
                                        AiUndoManager.discard(this);
                                        undoToken = "";
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        result = "工具执行异常：" + e.getMessage();
                    }
                    AiOperationLog.add(this, aiMode, call.name, call.arguments, allowed,
                            result == null ? "" : result);
                    postBubble(result, false, true);
                    refreshLinuxStatus();

                    if (conversationId > 0) {
                        chatStore.appendMessage(conversationId, "tool", result,
                                encodeToolCallId(call.id));
                    }
                    history.add(DeepSeekClient.Message.tool(call.id, result));
                    messages.add(DeepSeekClient.Message.tool(call.id, result));
                    actionLog.add(describeAction(call, result));
                }
            }

            if (finalAnswer == null) {
                finalAnswer = buildStepSummary(
                        "本轮工具调用次数已达上限（" + MAX_TOOL_ROUNDS + " 轮），先停在这里。",
                        actionLog);
            }

            history.add(DeepSeekClient.Message.assistant(finalAnswer));
            if (conversationId > 0) {
                chatStore.appendMessage(conversationId, "assistant", finalAnswer);
            }
            trimHistory();

            final String answer = finalAnswer;
            final boolean withTools = usedTools[0];
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing()) {
                        if (withTools) {
                            // 用过工具时，最终回答放到最下面，状态气泡移除
                            removeBubbleView(thinking);
                            attachCopyActions(appendBubble(answer, false));
                        } else {
                            thinking.setText(answer);
                            attachCopyActions(thinking);
                        }
                        scrollToBottom();
                    }
                }
            });
        } catch (final Exception e) {
            final String friendly = friendlyError(e);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing()) {
                        thinking.setText("⚠ " + friendly);
                        scrollToBottom();
                    }
                }
            });
        } finally {
            AppState.aiBusy = false;
            AppState.aiDetail = "";
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    busy = false;
                    btnSend.setEnabled(true);
                    scrollToBottom();
                }
            });
        }
    }

    private static String callSignature(DeepSeekClient.ToolCall call) {
        return call.name + "|" + (call.arguments == null ? "" : call.arguments);
    }

    private static String buildStepSummary(String reason, List<String> actions) {
        StringBuilder sb = new StringBuilder(reason).append("\n\n");
        if (actions == null || actions.isEmpty()) {
            sb.append("（这一轮还没有成功执行任何工具）\n");
        } else {
            sb.append("已执行的操作：\n");
            int start = Math.max(0, actions.size() - 8);
            for (int i = start; i < actions.size(); i++) {
                sb.append("• ").append(actions.get(i)).append('\n');
            }
        }
        sb.append("\n回复「继续」会从当前进度接着做，不会重复上面已经完成的步骤。");
        return sb.toString();
    }

    private static String describeAction(DeepSeekClient.ToolCall call, String result) {
        String brief = briefArguments(call);
        String first = firstLine(result, 90);
        return call.name + (brief.isEmpty() ? "" : " " + brief)
                + (first.isEmpty() ? "" : " → " + first);
    }

    private static String briefArguments(DeepSeekClient.ToolCall call) {
        try {
            JSONObject args = new JSONObject(call.arguments == null ? "{}" : call.arguments);
            String value = args.optString("command", "");
            if (value.isEmpty()) value = args.optString("path", "");
            if (value.isEmpty()) value = args.optString("package", "");
            if (value.isEmpty()) value = args.optString("url", "");
            if (value.isEmpty()) value = args.optString("task", "");
            return value.length() > 120 ? value.substring(0, 120) + "…" : value;
        } catch (Exception e) {
            return "";
        }
    }

    private static String firstLine(String text, int max) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\r', ' ').trim();
        int newline = value.indexOf('\n');
        if (newline >= 0) {
            value = value.substring(0, newline).trim();
        }
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }

    private static String encodeToolCalls(List<DeepSeekClient.ToolCall> calls) {
        JSONArray array = new JSONArray();
        for (DeepSeekClient.ToolCall call : calls) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", call.id);
                item.put("name", call.name);
                item.put("arguments", call.arguments == null ? "{}" : call.arguments);
            } catch (Exception ignored) {
            }
            array.put(item);
        }
        return array.toString();
    }

    private static List<DeepSeekClient.ToolCall> decodeToolCalls(String payload) {
        List<DeepSeekClient.ToolCall> calls = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(payload);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                calls.add(new DeepSeekClient.ToolCall(
                        item.optString("id", "call_" + i),
                        item.optString("name", ""),
                        item.optString("arguments", "{}")));
            }
        } catch (Exception ignored) {
        }
        return calls;
    }

    private static String encodeToolCallId(String toolCallId) {
        JSONObject item = new JSONObject();
        try {
            item.put("tool_call_id", toolCallId == null ? "" : toolCallId);
        } catch (Exception ignored) {
        }
        return item.toString();
    }

    private static String decodeToolCallId(String payload) {
        try {
            return new JSONObject(payload == null ? "{}" : payload)
                    .optString("tool_call_id", "");
        } catch (Exception e) {
            return "";
        }
    }
    private void refreshLinuxStatus() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing()) {
                    updateLinuxUi();
                }
            }
        });
    }

    private void postBubble(final String text, final boolean user, final boolean monospace) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing()) {
                    appendBubble(text, user, monospace);
                }
            }
        });
    }

    private String describeToolCall(DeepSeekClient.ToolCall call) {
        JSONObject args = null;
        try {
            args = new JSONObject(call.arguments == null ? "{}" : call.arguments);
        } catch (Exception ignored) {
        }
        String command = args == null ? "" : args.optString("command", "");
        String path = args == null ? "" : args.optString("path", "");
        if (WhaleTools.TOOL_RUN_COMMAND.equals(call.name)) {
            return "执行命令\n$ " + (command.length() > 400 ? command.substring(0, 400) + "…" : command);
        }
        if (WhaleTools.TOOL_READ_FILE.equals(call.name)) {
            return "读取文件 " + path;
        }
        if (WhaleTools.TOOL_WRITE_FILE.equals(call.name)) {
            return "写入文件 " + path;
        }
        if (WhaleTools.TOOL_LIST_DIR.equals(call.name)) {
            return "列出目录 " + (path.isEmpty() ? "（手机存储根目录）" : path);
        }
        if (WhaleTools.TOOL_RUN_SUBAGENT.equals(call.name)) {
            String task = args == null ? "" : args.optString("task", "");
            return "启动子智能体\n" + (task.length() > 300 ? task.substring(0, 300) + "…" : task);
        }
        return "调用工具 " + call.name;
    }

    private static boolean looksLikeToolsUnsupported(String body) {
        if (body == null) {
            return false;
        }
        String lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("tool") || lower.contains("function");
    }

    private String friendlyError(Exception e) {
        if (e instanceof DeepSeekClient.ApiException) {
            DeepSeekClient.ApiException apiError = (DeepSeekClient.ApiException) e;
            if (apiError.statusCode == 401) {
                return "API Key 无效或已过期（401），请重新设置。";
            }
            if (apiError.statusCode == 402) {
                return "DeepSeek 账户余额不足（402），请充值后再试。";
            }
            if (apiError.statusCode == 429) {
                return "请求太频繁（429），请稍后再试。";
            }
            if (apiError.statusCode == 400 && apiError.responseBody != null
                    && (apiError.responseBody.contains("image")
                    || apiError.responseBody.contains("vision")
                    || apiError.responseBody.contains("content"))) {
                return "图片发送失败：请确认这张图片格式是 JPEG/PNG/GIF/WebP、单张不超过 32MB，"
                        + "并且当前 API Key 能用 deepseek-flash（视觉模型）。\n"
                        + apiError.getMessage();
            }
            if (apiError.statusCode == 404 && apiError.responseBody != null
                    && apiError.responseBody.contains("model")) {
                return "当前 API Key 好像用不了 deepseek-flash 视觉模型。"
                        + "请到 platform.deepseek.com 确认这个模型是否开放。\n"
                        + apiError.getMessage();
            }
            return "请求失败（HTTP " + apiError.statusCode + "）。\n" + apiError.getMessage();
        }
        String message = e.getMessage();
        return message == null || message.trim().isEmpty() ? e.toString() : message;
    }

    private void trimHistory() {
        while (history.size() > MAX_HISTORY_MESSAGES) {
            history.remove(0);
        }
        int totalChars = 0;
        for (DeepSeekClient.Message message : history) {
            totalChars += messageChars(message);
        }
        while (totalChars > MAX_HISTORY_CHARS && history.size() > 2) {
            totalChars -= messageChars(history.remove(0));
        }
        // 保证历史的第一条是用户消息，避免把 assistant/tool 的半截工具调用发给 API
        while (!history.isEmpty() && !"user".equals(history.get(0).role)) {
            history.remove(0);
        }
    }

    private static int messageChars(DeepSeekClient.Message message) {
        int chars = message.content == null ? 0 : message.content.length();
        if (message.toolCalls != null) {
            for (DeepSeekClient.ToolCall call : message.toolCalls) {
                chars += (call.arguments == null ? 0 : call.arguments.length());
            }
        }
        return chars;
    }

    /**
     * 告诉 AI 是哪个软件在承载这次对话、当前运行环境，以及它可以调用哪些工具。
     */
    private String buildSystemPrompt() {
        String version = "";
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "unknown";
        StringBuilder sb = new StringBuilder();
        sb.append("本次对话发生在「WhaleShell Managet」App（包名 com.DR.RF")
                .append(version.isEmpty() ? "" : "，版本 " + version)
                .append("，由 AI 维护）的 Whale 页面中。它是一款 Android 文件管理工具，")
                .append("内置文件扫描/变化检测、文件编辑，以及基于 proot 的 Alpine Linux 虚拟机终端。")
                .append("当前运行环境：Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT)
                .append(")，设备主 ABI ").append(abi).append("。");
        if (isLinuxEnabled() && !toolsUnsupported) {
            sb.append("\n\n你可以调用以下工具来真正操作这台手机：\n")
                    .append("1) run_linux_command：执行 shell 命令（优先使用内置 Alpine Linux；proot 不可用时会改用 Android 的 /system/bin/sh）；");
            if (isForceSystemShell()) {
                sb.append("用户已选择「仅系统 Shell」：命令只在 /system/bin/sh 里执行，")
                        .append("没有 apk / apt 等 Alpine 命令，请用 Android 自带的 ls、cat、grep、sh 等。");
            } else if (linuxExec != null && linuxExec.isPrepared()) {
                sb.append("当前后端是「").append(linuxExec.getBackendLabel()).append("」。");
            } else {
                sb.append("首次调用时会自动准备环境（可能需要几秒解压 rootfs）。");
            }
            sb.append("手机存储挂载：").append(AlpineStorage.describe(AlpineStorage.getMode(this)))
                    .append("。Alpine 内手机存储路径是 /mnt/sdcard（/sdcard、/storage/emulated/0 是软链接）；")
                    .append("run_linux_command 里可以直接写 /sdcard/... 或 /storage/emulated/0/...，会自动映射到 /mnt/sdcard；")
                    .append("只读模式下 Alpine 内不能写手机存储（写入会被内核拒绝），不要尝试 chmod 绕过；")
                    .append("关闭挂载或路径无法映射时命令会自动改用系统 Shell，返回的“后端”字段会注明。");
            sb.append("\n2) read_file / write_file：读写手机存储里的文本文件（~ 表示 /sdcard）。")
                    .append("\n3) list_dir：列出目录内容。")
                    .append("\n4) list_installed_apps：列出手机已安装的应用（应用名 + 包名 + 版本）。")
                    .append("\n5) launch_app：按包名启动一个已安装应用。")
                    .append("\n6) fetch_webpage：读取一个网页的标题和正文（需要 http/https 链接）。")
                    .append("\n7) delete_file：永久删除文件/目录（危险操作，执行前先说明；不想永久删除时改用 trash_file 移入回收站）。")
                    .append("\n8) open_file：用系统里的其他 App 打开文件。")
                    .append("\n9) create_dir：创建目录（父目录自动创建）。")
                    .append("\n10) list_images：列出目录里的图片（分辨率、大小、修改时间），可递归搜索。")
                    .append("\n11) image_info：查看单张图片的格式、分辨率、大小等信息。")
                    .append("\n12) copy_file / move_file / rename_file：复制、移动、重命名文件（整理图片/相册时用）。")
                    .append("\n13) set_wallpaper：把图片设为桌面壁纸（会立即生效，执行前先确认）。")
                    .append("\n14) run_subagent：把一件相对独立的小任务交给子智能体，它有自己的上下文、")
                    .append("能自己调用文件/命令工具，只把结论交回来。适合批量分析多个文件、把一个目录整理成摘要、")
                    .append("查资料后对比。它看不到当前对话，任务描述里必须写清绝对路径、背景和期望输出；")
                    .append("一次提问最多用 2 次，子智能体不能再创建子智能体。")
                    .append("\n15) get_file_info：查看文件 / 文件夹详情（大小、修改时间、类型、统计）；文件可传 sha256=true 计算 SHA-256，用于校验下载或判断内容是否相同。")
                    .append("\n16) storage_summary：只读分析一个目录的存储占用——总大小、类型占用（图片/视频/文档等）、最大的文件与文件夹。适合回答「空间被什么占了」。")
                    .append("\n17) find_duplicate_files：按大小 + SHA-256 查找内容完全相同的重复文件（只读、不删除）。清理前先给用户看结果并确认保留哪份，再用 trash_file 把多余副本移入回收站。")
                    .append("\n18) trash_file / list_trash / restore_trash：移入 WhaleShell 回收站、列出回收站、恢复（可恢复，不是永久删除）。")
                    .append("\n19) list_dir 支持 sort_by（name/size/time/type）、order（asc/desc）、show_hidden（默认 true）。")
                    .append("\n20) compress_files / extract_archive：把文件或整个文件夹压缩成 zip / tar.gz，或解压 zip / tar / tar.gz / tgz / tar.bz2 / gz。")
                    .append("默认不覆盖已有文件；压缩包/解压目录位置要选清楚；解压前先确认目标位置（大包会占空间），rar / 7z 不支持。")
                    .append("\n21) search_files：按文件名（包含或 * ? 通配）、文件内容（字面搜索，返回行号与片段）、大小、修改时间递归查找文件；只读。")
                    .append("结果会注明是否因条数/扫描数/时间上限而截断；全盘搜索慢，尽量缩小 path；找到多个同名文件先核对路径再操作。")
                    .append("\n22) edit_file：文本精细编辑——replace 局部替换、append 末尾追加、insert_lines 按行插入、replace_lines 替换连续行、delete_lines 删除连续行。")
                    .append("修改前先 read_file 看清内容与行号；old_text 按字面匹配、要带足上下文，或明确 replace_all=true；默认自动备份原文件为 .whale.bak；")
                    .append("不要用 shell 的 sed/重定向去改用户重要文本，优先用 edit_file；需要整篇重写才用 write_file。")
                    .append("\n23) process_image / media_info：process_image 压缩、缩放、转换图片格式（输出 jpeg / png / webp，可设质量与最大宽高，保持比例不放大，自动按 EXIF 摆正、不保留 EXIF）；")
                    .append("media_info 读取图片/音频/视频信息（尺寸、时长、码率、分辨率、采样率、声道、标题/艺术家等）。处理/覆盖原图前先向用户确认，默认不要原地覆盖（overwrite 只在用户同意时用 true）。")
                    .append("\n24) get_app_info：查看某个应用的版本、UID、安装/更新时间、APK 路径与大小、权限（申请/已授予）、系统允许时统计的占用；先用 list_installed_apps 找准确包名。")
                    .append("\n25) install_apk / uninstall_app / open_app_settings：安装 APK 或卸载应用都会打开系统确认页，需要用户手动确认，你不能也不得绕过；")
                    .append("卸载会删应用数据，属于危险操作，执行前必须确认应用名和包名；不能卸载 WhaleShell 自身。open_app_settings 只是打开系统应用信息页。")
                    .append("\n26) system_status：查询电池、内存、存储（总量/可用/使用率/各卷）、网络（Wi-Fi/移动数据/以太网/未连接、IP、DNS、是否已验证联网/计费）与设备基础信息；只读，不读取 SSID/MAC/IMEI。")
                    .append("\n27) download_url：把 http/https 直链加入后台下载队列（多线程分段、断点续传、暂停/继续、失败重试；可设文件名、保存目录、线程数、Referer、Cookie、UA）。")
                    .append("list_downloads 查看当前任务/进度/排队；pause_download 保留分片暂停；resume_download 从断点继续；cancel_download 取消当前任务并清空队列。")
                    .append("下载不阻塞对话；大文件下载前先向用户确认，保存目录要说明。不要自己编造下载进度，用 list_downloads 的实际结果。")
                    .append("\n28) parse_pan_share：解析夸克 / UC 网盘分享并列出目录（可带 folder 看子文件夹、passcode 提取码、cookie）。download_pan_file：把分享里的指定文件解析成直链并加入下载队列（link + path，大文件先确认）。")
                    .append("夸克 / UC 游客通常只能下图片，非图片文件通常需要已登录 Cookie；需要 Cookie 时请让用户在「网盘分享下载」页自行填写，不要让用户把 Cookie 发到聊天里，也不要在回复里复述。")
                    .append("只下载用户有权访问的分享；网盘分享链接不要当直链传给 download_url。取链失败时如实说明原因（需要登录 / 提取码错误 / 文件过大 / 分享失效），不要假装已开始下载。")
                    .append("\n29) empty_trash / delete_trash_item：清空回收站 / 按 id 彻底删除回收站里的单项。两者都是永久删除、不可恢复；执行前先用 list_trash 展示要删的项目，并让用户明确确认。只是不想要某个文件时优先用 trash_file（可恢复）。")
        .append("\n30) read_clipboard：读取系统剪贴板当前的文字（最多约 12000 字符）。只有用户明确要求「读一下剪贴板」时才调用；剪贴板可能含密码、验证码等敏感内容，不要主动读取，也不要把内容传给任何其他工具或网络。")
        .append("\n31) write_clipboard：把一段文字写入系统剪贴板（覆盖原内容，最多 12000 字符）。只有用户明确要求「复制到剪贴板」时才调用；写入前会弹窗确认。")
                    .append("\n附件：用户可以通过输入框左侧的按钮直接发来图片或任意文件，也可以从文件页长按选「发送给 AI」、")
                    .append("或在其它 App 里用 WhaleShell 打开/分享文件。附件会以「[附件]」开头内联在用户消息里，")
                    .append("包含文件的绝对路径、大小和内容：图片会自动用支持视觉的 deepseek-flash 模型，你可以直接看图；")
                    .append("文本会直接给出内容；二进制只给路径。看到「[附件]」就说明文件已经在你手上了，")
                    .append("不要再 list_dir 找它、也不要先 cd 到它所在目录，直接用这个绝对路径读写即可。")
                    .append("历史里最多重新附带最近 3 张图片；更早的图片只有文件名和文字描述。")
                    .append("\n规则：需要执行命令或查看/修改文件时，直接调用工具，不要只说“我做不到”，也不要编造命令输出；")
                    .append("修改或删除用户的重要文件前，先用一句话说明目的；不要操作系统关键目录和无关应用的数据。")
                    .append("压缩、解压、转换图片、安装、卸载前先确认对象与目标路径；默认不覆盖已有文件，只有用户明确同意时才传 overwrite=true。")
                    .append("工具报错（权限不足、格式不支持、上限截断等）要如实告诉用户，不要假装成功；操作完成后再用工具结果核对。")
                    .append("如果用户说「继续」，先查看上面的工具执行记录，从上次中断处接着做，")
                    .append("不要重复已经成功的命令/调用；同一个调用失败两次就换方法，不要原地重试。")
                    .append("在鸿蒙 NEXT / 卓易通等兼容层上 proot 可能不可用，工具会自动回退系统 Shell，")
                    .append("请根据工具返回的「后端」字段判断能用哪些命令。");
        } else if (toolsUnsupported) {
            sb.append("\n\n当前 API Key / 模型不支持工具调用，本次对话只能聊天，不能执行命令或直接读写文件。")
                    .append("可以提示用户更换支持 Tool Calls 的模型或 API Key。");
        } else {
            sb.append("\n\n用户已关闭「AI 使用内置 Linux」开关，本次对话只能聊天，不能执行命令或直接读写文件。")
                    .append("如果用户需要执行命令，可以提示他在 Whale 页面右上角打开「Linux: 开」。");
        }
        sb.append("\n\n请用中文回答，简洁、准确、可操作。");
        return sb.toString();
    }

    private TextView appendBubble(String text, boolean user) {
        return appendBubble(text, user, false);
    }

    // ==================== AI 回复复制（0.1.18.0） ====================

    /**
     * 给一条 AI 回复气泡挂上复制入口：
     * - 气泡下方两个小胶囊：「复制全部」「选择部分复制」；
     * - 长按气泡本身也会弹出同样的两个选项。
     */
    private void attachCopyActions(final TextView bubble) {
        if (bubble == null) {
            return;
        }
        bubble.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showReplyCopyMenu(bubble);
                return true;
            }
        });
        TextView copyAll = createReplyActionButton("复制全部", "复制这条 AI 回复的全部文字");
        TextView selectPart = createReplyActionButton("选择部分复制", "选择这条 AI 回复的一部分文字复制");
        TextView exportMd = createReplyActionButton("导出 .md", "把这条 AI 回复保存为 Markdown 文件");
        copyAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyWholeReply(bubble);
            }
        });
        selectPart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSelectCopyDialog(bubble);
            }
        });
        exportMd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportReplyMarkdown(bubble);
            }
        });

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        first.rightMargin = dp(8);
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        second.rightMargin = dp(8);
        actions.addView(copyAll, first);
        actions.addView(selectPart, second);
        actions.addView(exportMd, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.leftMargin = dp(38); // 与气泡文字左缘对齐（头像 30dp + 8dp 间距）
        rowLp.topMargin = dp(3);
        rowLp.bottomMargin = dp(2);
        chatContainer.addView(actions, rowLp);
    }

    private TextView createReplyActionButton(String label, String description) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setContentDescription(description);
        button.setTextSize(12);
        button.setTextColor(ContextCompat.getColor(this, R.color.app_accent));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(6), dp(12), dp(6));
        button.setBackgroundResource(R.drawable.bg_reply_copy_action);
        button.setClickable(true);
        button.setFocusable(true);
        button.setMinHeight(dp(32));
        return button;
    }

    private static String replyTextOf(TextView bubble) {
        if (bubble == null || bubble.getText() == null) {
            return "";
        }
        return bubble.getText().toString();
    }

    private void copyWholeReply(TextView bubble) {
        String text = replyTextOf(bubble);
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "这条回复没有可复制的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        copyToClipboard(text, true);
    }

    /** 把 AI 回复原样导出为 UTF-8 的 .md 文件，存到 Download/WhaleMarkdown。 */
    private void exportReplyMarkdown(final TextView bubble) {
        final String text = replyTextOf(bubble);
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "这条回复没有可导出的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File root = AlpineExec.externalRoot();
            if (root == null) {
                throw new IllegalStateException("存储不可用");
            }
            File dir = new File(root, "Download/WhaleMarkdown");
            final ReplyMarkdownExporter.Result result =
                    ReplyMarkdownExporter.write(dir, text, System.currentTimeMillis());
            final String path = result.file.getAbsolutePath();
            new AlertDialog.Builder(this)
                    .setTitle("已导出 Markdown")
                    .setMessage("文件名：" + result.file.getName()
                            + "\n保存位置：" + path
                            + "\n\n共 " + result.chars + " 个字符，UTF-8 编码；保留了回复里的标题、列表、代码块等 Markdown 写法。")
                    .setPositiveButton("关闭", null)
                    .setNeutralButton("复制路径", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            copyToClipboard(path, true);
                        }
                    })
                    .show();
        } catch (Exception e) {
            Toast.makeText(this, "导出 .md 失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 长按 AI 气泡：弹出「复制全部 / 选择部分复制 / 导出 .md」 */
    private void showReplyCopyMenu(final TextView bubble) {
        final String text = replyTextOf(bubble);
        if (text.trim().isEmpty()) {
            Toast.makeText(this, "这条回复没有可复制的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("复制 AI 回复")
                .setItems(new String[]{"复制全部", "选择部分复制", "导出为 .md 文件"}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            copyWholeReply(bubble);
                        } else if (which == 1) {
                            showSelectCopyDialog(bubble);
                        } else {
                            exportReplyMarkdown(bubble);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 「选择部分复制」：弹出一个可滚动、可原生选字的对话框。
     * 用户长按文字并拖动两端手柄选择范围，再点「复制选中」。
     */
    private void showSelectCopyDialog(final TextView sourceBubble) {
        final String full = replyTextOf(sourceBubble);
        if (full.trim().isEmpty()) {
            Toast.makeText(this, "这条回复没有可复制的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(6), dp(20), dp(2));

        TextView hint = new TextView(this);
        hint.setText("长按下面的文字，拖动两端手柄选中要复制的部分，再点「复制选中」。\n也可以直接用系统弹出的「复制」菜单。");
        hint.setTextSize(12);
        hint.setLineSpacing(dp(2), 1.12f);
        hint.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary));
        box.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView selectable = new TextView(this);
        selectable.setTextSize(15);
        selectable.setLineSpacing(dp(4), 1.15f);
        selectable.setTextColor(ContextCompat.getColor(this, R.color.app_text_primary));
        selectable.setPadding(dp(2), dp(10), dp(2), dp(10));
        selectable.setTextIsSelectable(true);
        selectable.setFocusable(true);
        selectable.setFocusableInTouchMode(true);
        selectable.setText(full);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(selectable, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        // 固定一个可滚动高度，长回复不会把按钮挤出屏幕；小回复下方留一点空白可接受。
        int dialogTextHeight = Math.max(dp(120),
                (int) (getResources().getDisplayMetrics().heightPixels * 0.50f));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dialogTextHeight);
        scrollLp.topMargin = dp(4);
        box.addView(scroll, scrollLp);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选择部分复制")
                .setView(box)
                .setPositiveButton("复制选中", null)
                .setNeutralButton("复制全部", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                int start = selectable.getSelectionStart();
                                int end = selectable.getSelectionEnd();
                                String selected = ReplyCopy.selectedSlice(full, start, end);
                                if (selected == null || selected.trim().isEmpty()) {
                                    Toast.makeText(WhaleActivity.this,
                                            "请先长按文字并拖动两端手柄选择要复制的部分",
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                copyToClipboard(selected, false);
                                dialog.dismiss();
                            }
                        });
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                copyToClipboard(full, true);
                                dialog.dismiss();
                            }
                        });
            }
        });
        dialog.show();
    }

    /** 写入系统剪贴板；wholeReply 只影响剪贴板浮层上的标签文字 */
    private void copyToClipboard(String text, boolean wholeReply) {
        if (text == null || text.isEmpty()) {
            Toast.makeText(this, "没有可复制的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager == null) {
                Toast.makeText(this, "系统剪贴板不可用", Toast.LENGTH_SHORT).show();
                return;
            }
            manager.setPrimaryClip(ClipData.newPlainText(ReplyCopy.clipLabel(text, wholeReply), text));
            Toast.makeText(this,
                    (wholeReply ? "已复制全部回复" : "已复制选中内容")
                            + "（" + text.length() + " 字）",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "复制失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private TextView appendBubble(String text, boolean user, boolean monospace) {
        String display = text == null ? "" : text;
        if (monospace && display.length() > TOOL_BUBBLE_LIMIT) {
            display = display.substring(0, TOOL_BUBBLE_LIMIT)
                    + "\n…（界面显示已截断，完整结果已交给 AI）";
        }
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int maxWidth = (int) (screenWidth * 0.84f);
        TextView tv = new TextView(this);
        tv.setText(display);
        tv.setTextSize(monospace ? 12 : 15);
        tv.setLineSpacing(dp(monospace ? 2 : 4), 1.12f);
        tv.setBackgroundResource(monospace ? R.drawable.bg_bubble_tool
                : (user ? R.drawable.bubble_user : R.drawable.bubble_ai));

        if (monospace) {
            // 工具执行记录：等宽深蓝玻璃小卡，缩进到与 AI 气泡左缘对齐（不配头像）
            tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setTextColor(ContextCompat.getColor(this, R.color.ui_whale_tool_text));
            tv.setPadding(dp(14), dp(10), dp(14), dp(10));
            tv.setMaxWidth(maxWidth - dp(38));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(7);
            lp.leftMargin = dp(38);
            lp.gravity = Gravity.START;
            chatContainer.addView(tv, lp);
        } else if (user) {
            // 用户消息：右对齐的深海蓝渐变大圆角气泡，白字
            tv.setTextColor(android.graphics.Color.WHITE);
            tv.setPadding(dp(16), dp(11), dp(16), dp(11));
            tv.setElevation(dp(2));
            tv.setMaxWidth(maxWidth);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(12);
            lp.gravity = Gravity.END;
            chatContainer.addView(tv, lp);
        } else {
            // AI 消息：小鲸鱼星芒圆章 + 白色 / 深色卡片气泡（宽屏下占比与用户气泡一致）
            tv.setTextColor(ContextCompat.getColor(this, R.color.app_text_primary));
            tv.setPadding(dp(15), dp(12), dp(15), dp(12));
            tv.setElevation(dp(2));
            tv.setMaxWidth(maxWidth - dp(38));
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tvLp.leftMargin = dp(8);
            tvLp.gravity = Gravity.TOP;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);

            ImageView avatar = new ImageView(this);
            avatar.setImageResource(R.drawable.ic_whale_spark);
            avatar.setBackgroundResource(R.drawable.ui_whale_avatar_bg);
            avatar.setPadding(dp(6), dp(6), dp(6), dp(6));
            avatar.setContentDescription("Whale");
            row.addView(avatar, new LinearLayout.LayoutParams(dp(30), dp(30)));
            row.addView(tv, tvLp);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(12);
            chatContainer.addView(row, rowLp);
        }
        scrollToBottom();
        return tv;
    }

    /**
     * 键盘弹出时暂时隐藏悬浮底部导航，把高度让给聊天记录和输入卡；收起后恢复。
     * 仅界面呈现，不改变聊天 / 输入逻辑。
     */
    private void setupKeyboardWatcher() {
        final View root = findViewById(R.id.whale_root);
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
                        if (bottomNav != null) {
                            bottomNav.setVisibility(visible ? View.GONE : View.VISIBLE);
                        }
                    }
                });
    }

    /** 移除一个聊天气泡：AI 气泡在「头像 + 气泡」行容器内，需要连同外层行一起移除 */
    private void removeBubbleView(View bubble) {
        if (bubble == null) {
            return;
        }
        ViewParent parent = bubble.getParent();
        if (parent instanceof View && ((View) parent).getParent() == chatContainer) {
            chatContainer.removeView((View) parent);
        } else {
            chatContainer.removeView(bubble);
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void scrollToBottom() {
        chatScroll.post(new Runnable() {
            @Override
            public void run() {
                chatScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }
}
