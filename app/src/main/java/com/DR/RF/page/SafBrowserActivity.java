package com.DR.RF.page;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;

import com.DR.RF.R;
import com.DR.RF.filelogic.SafLegacyGrants;
import com.DR.RF.filelogic.TextFile;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 通过 SAF（系统文件选择器）授权的目录浏览器。
 *
 * <p>主要用途：在 Android 11+ 上访问 /sdcard/Android/data —— 普通 File API 被系统禁止，
 * 但用「零宽字符 β」让 DocumentsUI 选择该目录后，App 就能通过 content:// URI 读写。</p>
 *
 * <p>本版本新增「旧授权」回退：部分系统虽然已经不允许再选 Android/data，却仍保留着
 * WhaleShell 以前成功申请、没有被撤销的持久化树授权。打开本 Activity 时依次尝试：</p>
 * <ol>
 *   <li>显式传入的 {@link #EXTRA_TREE_URI}（例如设置页「旧授权」列表点击）；</li>
 *   <li>SharedPreferences 里已保存的 β 授权（{@link #PREF_TREE_URI}，即使不在系统 persisted
 *       列表里也先尝试）；</li>
 *   <li>系统仍为 WhaleShell 保留的旧授权：只读取
 *       {@code getContentResolver().getPersistedUriPermissions()}，优先 Android/data、Android/obb，
 *       其次其它 externalstorage 树。</li>
 * </ol>
 * <p>都没有时弹出可操作引导（重新用零宽 β 授权 / 查看旧授权列表），不会直接空白或死路。</p>
 *
 * <p><b>诚实说明</b>：持久授权是系统按 App 隔离的。这里只能看到 WhaleShell 自己申请且仍被系统
 * 保留的授权，无法看到、也不会尝试借用 MT 管理器等其他 App 的授权；授权被撤销、卸载或清除应用
 * 数据后无法恢复。读写标志以 {@code UriPermission.isReadPermission()/isWritePermission()} 为准；
 * 没有对应持久记录时（例如老版本 takePersistableUriPermission 失败但授权仍可用）才退回用
 * {@code DocumentFile.canWrite()} 判断，只读授权下文本编辑器以只读模式打开。</p>
 */
public class SafBrowserActivity extends AppCompatActivity {

    public static final String EXTRA_TREE_URI = "tree_uri";
    public static final String PREF_TREE_URI = "saf_data_tree_uri";

    /** 来源标签：系统仍为 WhaleShell 保留的持久化旧树授权。 */
    private static final String SOURCE_LEGACY = "旧授权";
    /** 来源标签：SharedPreferences 里保存的零宽 β 授权。 */
    private static final String SOURCE_PREF = "已保存的 SAF 授权";
    /** 来源标签：调用方显式通过 EXTRA_TREE_URI 传入、但没有对应持久记录的树。 */
    private static final String SOURCE_EXPLICIT = "指定 SAF 授权";

    private ListView listView;
    private TextView pathView;
    private TextView emptyView;
    private TextView titleView;
    private TextView subtitleView;

    private DocumentFile root;
    private DocumentFile current;
    private Uri treeUri;
    private final Deque<DocumentFile> stack = new ArrayDeque<>();
    private final List<DocumentFile> entries = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile boolean destroyed = false;

    // 当前生效授权的展示 / 权限状态。
    private SafLegacyGrants.Grant activeGrant;
    private String sourceLabel = "";
    private String permissionText = "";
    private String baseDisplayPath = "";
    private boolean readOnly = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_saf_browser);

        listView = findViewById(R.id.saf_list);
        pathView = findViewById(R.id.saf_path);
        emptyView = findViewById(R.id.saf_empty);
        titleView = findViewById(R.id.saf_title);
        subtitleView = findViewById(R.id.saf_subtitle);
        // 布局默认 ellipsize=start，长路径会把开头的「旧授权（只读）」截掉；改为中间省略，
        // 保证来源/权限标识和路径尾部同时可见。
        pathView.setEllipsize(TextUtils.TruncateAt.MIDDLE);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= entries.size()) {
                    return;
                }
                DocumentFile selected = entries.get(position);
                try {
                    if (selected.isDirectory()) {
                        stack.push(current);
                        current = selected;
                        loadCurrent();
                    } else {
                        openFile(selected);
                    }
                } catch (Exception e) {
                    Toast.makeText(SafBrowserActivity.this,
                            "无法访问：" + (e.getMessage() == null ? "授权可能已失效" : e.getMessage()),
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        findViewById(R.id.btn_saf_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goUp();
            }
        });

        pathView.setText("正在查找可用的 SAF 授权…");
        emptyView.setVisibility(View.GONE);
        listView.setVisibility(View.GONE);

        final String explicitUri = getIntent().getStringExtra(EXTRA_TREE_URI);
        final SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        final String prefUri = prefs.getString(PREF_TREE_URI, null);

        // 解析候选、DocumentFile.exists()/listFiles() 都可能访问 provider，放到后台线程做。
        io.execute(new Runnable() {
            @Override
            public void run() {
                final Resolution resolution = resolveTree(explicitUri, prefUri);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (resolution == null) {
                            showNoPermission();
                        } else {
                            applyResolution(resolution);
                        }
                    }
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
        io.shutdownNow();
    }

    // ==================== 候选解析：显式 → 已保存 pref → 系统旧授权 ====================

    /** 一条解析成功、当前可用的授权。 */
    private static final class Resolution {
        final DocumentFile root;
        final String rawUri;
        final String sourceLabel;
        final SafLegacyGrants.Grant record;
        final SafLegacyGrants.TreeInfo info;
        final boolean read;
        final boolean write;

        Resolution(DocumentFile root, String rawUri, String sourceLabel,
                   SafLegacyGrants.Grant record, SafLegacyGrants.TreeInfo info,
                   boolean read, boolean write) {
            this.root = root;
            this.rawUri = rawUri;
            this.sourceLabel = sourceLabel;
            this.record = record;
            this.info = info;
            this.read = read;
            this.write = write;
        }
    }

    /**
     * 在后台线程里按优先级尝试候选。只在需要时读取 WhaleShell 自己的 persisted 列表：
     * 用于拿到 UriPermission 的读写标志，也用于自动回退扫描。
     */
    private Resolution resolveTree(String explicitUri, String prefUri) {
        final List<SafLegacyGrants.Grant> persisted = readPersistedGrants(this);

        // 1) 显式 EXTRA_TREE_URI 最优先：即使不在 persisted 列表也尝试（可能是临时/历史授权）。
        if (!isBlank(explicitUri)) {
            SafLegacyGrants.Grant record = findPersisted(persisted, explicitUri);
            String label = record != null ? SOURCE_LEGACY : SOURCE_EXPLICIT;
            Resolution r = tryCandidate(explicitUri, label, record);
            if (r != null) {
                return r;
            }
        }

        // 2) 已保存的 pref：老版本 take 失败但授权仍可用时也要能打开；失效则继续向下回退。
        if (!isBlank(prefUri)) {
            SafLegacyGrants.Grant record = findPersisted(persisted, prefUri);
            Resolution r = tryCandidate(prefUri, SOURCE_PREF, record);
            if (r != null) {
                return r;
            }
        }

        // 3) 自动扫描系统仍为 WhaleShell 保留的旧授权（只有 externalstorage 树够格，已去重排序）。
        List<SafLegacyGrants.Grant> legacy = SafLegacyGrants.legacyGrants(persisted);
        for (SafLegacyGrants.Grant g : legacy) {
            if (g == null) {
                continue;
            }
            Resolution r = tryCandidate(g.uri, SOURCE_LEGACY, g);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    /**
     * 尝试把 URI 当作 SAF 树打开。可用条件：fromTreeUri 成功、root 存在、是目录、listFiles 可工作。
     * 任何 provider 异常都只当作此候选不可用，不向上抛。
     */
    private Resolution tryCandidate(String rawUri, String label, SafLegacyGrants.Grant record) {
        String trimmed = rawUri == null ? "" : rawUri.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        DocumentFile r;
        try {
            r = DocumentFile.fromTreeUri(this, Uri.parse(trimmed));
        } catch (Exception e) {
            return null;
        }
        if (!isUsableRoot(r, true)) {
            return null;
        }
        boolean read;
        boolean write;
        if (record != null) {
            // 写权限以 UriPermission.isWritePermission() 为准。
            read = record.read;
            write = record.write;
        } else {
            // 没有对应 persisted 记录：保守地用 DocumentFile.canWrite()，失败按只读处理。
            read = true;
            write = canWriteSafely(r);
        }
        SafLegacyGrants.TreeInfo info = record != null ? record.tree : SafLegacyGrants.parse(trimmed);
        return new Resolution(r, trimmed, label, record, info, read, write);
    }

    /**
     * 在 WhaleShell 自己的持久授权里找对应记录：先精确匹配 URI，再按 authority + 文档 ID 匹配。
     * 同一 URI/同一路径有多条时取权限最好（可读写 &gt; 只读 &gt; 仅写）且较新的。
     */
    private static SafLegacyGrants.Grant findPersisted(List<SafLegacyGrants.Grant> persisted,
                                                       String rawUri) {
        if (persisted == null || rawUri == null) {
            return null;
        }
        String trimmed = rawUri.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        SafLegacyGrants.TreeInfo want = SafLegacyGrants.parse(trimmed);
        SafLegacyGrants.Grant bestExact = null;
        SafLegacyGrants.Grant bestSamePath = null;
        for (SafLegacyGrants.Grant g : persisted) {
            if (g == null || g.tree == null) {
                continue;
            }
            if (g.uri.equals(trimmed) && betterGrant(g, bestExact)) {
                bestExact = g;
            }
            boolean samePath = want.treeUri && g.tree.treeUri
                    && want.externalStorage == g.tree.externalStorage
                    && want.authority.equals(g.tree.authority)
                    && want.docId.equalsIgnoreCase(g.tree.docId);
            if (samePath && betterGrant(g, bestSamePath)) {
                bestSamePath = g;
            }
        }
        return bestExact != null ? bestExact : bestSamePath;
    }

    private static boolean betterGrant(SafLegacyGrants.Grant candidate, SafLegacyGrants.Grant current) {
        if (current == null) {
            return true;
        }
        int sc = (candidate.read ? 2 : 0) + (candidate.write ? 1 : 0);
        int so = (current.read ? 2 : 0) + (current.write ? 1 : 0);
        if (sc != so) {
            return sc > so;
        }
        if (candidate.persistedTime != current.persistedTime) {
            return candidate.persistedTime > current.persistedTime;
        }
        return candidate.uri.compareTo(current.uri) < 0;
    }

    private static boolean isUsableRoot(DocumentFile dir, boolean requireListable) {
        if (dir == null) {
            return false;
        }
        try {
            if (!dir.exists() || !dir.isDirectory()) {
                return false;
            }
            if (requireListable && dir.listFiles() == null) {
                return false;
            }
            return true;
        } catch (Exception e) {
            // 个别 provider 的 exists()/listFiles() 会抛异常，按不可用处理。
            return false;
        }
    }

    private static boolean canWriteSafely(DocumentFile dir) {
        try {
            return dir != null && dir.canWrite();
        } catch (Exception e) {
            return false;
        }
    }

    // ==================== 展示 / 权限标识 ====================

    private void applyResolution(Resolution res) {
        root = res.root;
        current = root;
        stack.clear();
        treeUri = Uri.parse(res.rawUri);
        activeGrant = res.record;
        sourceLabel = res.sourceLabel;
        readOnly = !res.write;
        permissionText = SafLegacyGrants.permissionLabel(res.read, res.write);
        if (res.info != null && res.info.displayPath != null && !res.info.displayPath.isEmpty()) {
            baseDisplayPath = res.info.displayPath;
        } else {
            String name = safeName(root);
            baseDisplayPath = "?".equals(name) ? res.rawUri : "/" + name;
        }
        // 顶部标题/副标题按实际授权来源动态显示，避免“旧授权打开 Documents 却写着 Android/data”。
        if (titleView != null) {
            if (res.info != null && res.info.androidKind == SafLegacyGrants.KIND_ANDROID_DATA) {
                titleView.setText("Android/data");
            } else if (res.info != null && res.info.androidKind == SafLegacyGrants.KIND_ANDROID_OBB) {
                titleView.setText("Android/obb");
            } else {
                titleView.setText("SAF 目录浏览");
            }
        }
        if (subtitleView != null) {
            subtitleView.setText(sourceWithPermission());
        }
        setTitle(sourceWithPermission() + " · " + baseDisplayPath);
        emptyView.setText(readOnly
                ? "这个目录是空的，或当前授权无法列出内容（" + permissionText + "）"
                : "这个目录是空的，或当前授权无法列出内容");
        if (SOURCE_LEGACY.equals(sourceLabel)) {
            Toast.makeText(this, readOnly
                    ? "已通过旧授权打开（只读）：可浏览，文本文件只能查看、不能保存"
                    : "已通过旧授权打开（可读写）", Toast.LENGTH_LONG).show();
        }
        loadCurrent();
    }

    /** 例如「旧授权（只读）」「已保存的 SAF 授权（可读写）」。 */
    private String sourceWithPermission() {
        String label = isBlank(sourceLabel) ? "SAF 授权" : sourceLabel;
        return label + "（" + (isBlank(permissionText) ? "权限未知" : permissionText) + "）";
    }

    /**
     * 没有任何可用授权时的可操作引导：说明旧授权的来源限制，并提供重新用零宽 β 授权、
     * 查看旧授权列表两个出口（都会带上用于自动触发对应界面的 extra 打开设置页）。
     */
    private void showNoPermission() {
        String message = "没有找到 WhaleShell 自己仍保留的可用 SAF 授权：已保存的授权可能已失效，"
                + "系统里也没有可回退的旧授权。\n\n"
                + "旧授权只能是 WhaleShell 以前成功申请、且系统仍为你保留的；"
                + "MT 管理器等其他 App 的授权不能借用。授权被撤销、清除应用数据或卸载后无法恢复。\n\n"
                + "你可以：\n"
                + "• 重新用「零宽字符 β」授权 Android/data（部分系统可用）；\n"
                + "• 查看旧授权列表，确认系统是否还给 WhaleShell 保留了其它旧目录。";
        new LocalizedAlertDialogBuilder(this)
                .setTitle("没有可用的 SAF 授权")
                .setMessage(message)
                .setPositiveButton("重新授权（零宽 β）", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Intent intent = new Intent(SafBrowserActivity.this, SettingsActivity.class);
                        intent.putExtra(SettingsActivity.EXTRA_REQUEST_BETA_ON_START, true);
                        startActivity(intent);
                        finish();
                    }
                })
                .setNeutralButton("查看旧授权列表", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Intent intent = new Intent(SafBrowserActivity.this, SettingsActivity.class);
                        intent.putExtra(SettingsActivity.EXTRA_OPEN_LEGACY_GRANTS, true);
                        startActivity(intent);
                        finish();
                    }
                })
                .setNegativeButton("关闭", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        finish();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        finish();
                    }
                })
                .show();
    }

    // ==================== 目录浏览 ====================

    private void loadCurrent() {
        if (current == null || adapter == null) {
            return;
        }
        pathView.setText(buildPath());
        entries.clear();

        List<DocumentFile> sorted = new ArrayList<>();
        boolean listFailed = false;
        try {
            DocumentFile[] children = current.listFiles();
            if (children == null) {
                listFailed = true;
            } else {
                Collections.addAll(sorted, children);
            }
        } catch (Exception e) {
            listFailed = true;
        }
        Collections.sort(sorted, new Comparator<DocumentFile>() {
            @Override
            public int compare(DocumentFile a, DocumentFile b) {
                boolean ad = isDirSafely(a);
                boolean bd = isDirSafely(b);
                if (ad != bd) {
                    return ad ? -1 : 1;
                }
                return safeName(a).toLowerCase(Locale.ROOT)
                        .compareTo(safeName(b).toLowerCase(Locale.ROOT));
            }
        });

        List<String> labels = new ArrayList<>();
        for (DocumentFile child : sorted) {
            entries.add(child);
            String name = safeName(child);
            if (isDirSafely(child)) {
                labels.add("📁 " + name);
            } else {
                long len = 0;
                try {
                    len = child.length();
                } catch (Exception ignored) {
                }
                labels.add("📄 " + name + "    " + formatSize(len));
            }
        }
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
        if (listFailed) {
            emptyView.setText(sourceWithPermission()
                    + "：无法列出此目录，授权可能已失效或该目录不允许读取");
        } else if (labels.isEmpty()) {
            emptyView.setText(sourceWithPermission() + "：这个目录是空的");
        }
        emptyView.setVisibility(labels.isEmpty() ? View.VISIBLE : View.GONE);
        listView.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static boolean isDirSafely(DocumentFile file) {
        try {
            return file != null && file.isDirectory();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 完整显示路径 = 来源/权限标识 + 可读绝对路径（根目录为 /storage/...，其余 provider 退回其显示名）
     * + 进入的子目录名。例如「旧授权（只读） · /storage/emulated/0/Android/data/com.example」。
     */
    private String buildPath() {
        if (current == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(baseDisplayPath == null ? "" : baseDisplayPath);
        if (current != root) {
            // ArrayDeque 以 push 作栈：迭代顺序是「直接父目录 → … → root」，跳过 root 后正好由浅到深。
            for (DocumentFile dir : stack) {
                if (dir == root) {
                    continue;
                }
                appendName(sb, safeName(dir));
            }
            appendName(sb, safeName(current));
        }
        return sourceWithPermission() + " · " + sb;
    }

    private static void appendName(StringBuilder sb, String name) {
        if (sb.length() == 0 || sb.charAt(sb.length() - 1) != '/') {
            sb.append('/');
        }
        sb.append(name);
    }

    /** 显示用文件名：剥掉零宽字符，避免 UI 里出现看不见的字符。 */
    private static String safeName(DocumentFile file) {
        String name = file == null ? null : file.getName();
        if (name == null) {
            return "?";
        }
        String clean = SafLegacyGrants.stripInvisible(name);
        return clean.isEmpty() ? "?" : clean;
    }

    private void goUp() {
        if (!stack.isEmpty()) {
            current = stack.pop();
            loadCurrent();
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        goUp();
    }

    // ==================== 打开文件（只读授权以只读编辑器打开） ====================

    /** 先探测是否文本，再交给编辑器按 content:// 打开；只读授权附带 EXTRA_READ_ONLY。 */
    private void openFile(final DocumentFile file) {
        if (file == null) {
            return;
        }
        if (activeGrant != null && !activeGrant.read) {
            Toast.makeText(this, "当前授权没有读取权限，无法打开文件", Toast.LENGTH_SHORT).show();
            return;
        }
        long size = 0;
        try {
            size = file.length();
        } catch (Exception ignored) {
        }
        if (size > TextFile.EDITOR_LIMIT) {
            Toast.makeText(this, "文件超过 2MB，编辑器不支持", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "正在打开…", Toast.LENGTH_SHORT).show();
        io.execute(new Runnable() {
            @Override
            public void run() {
                boolean binary = false;
                String error = null;
                try {
                    InputStream in = getContentResolver().openInputStream(file.getUri());
                    if (in == null) {
                        error = "无法读取文件（授权可能已失效，或当前授权没有读权限）";
                    } else {
                        try {
                            byte[] head = TextFile.readBytes(in, 4096);
                            binary = TextFile.looksBinary(head);
                        } finally {
                            in.close();
                        }
                    }
                } catch (Exception e) {
                    error = "无法读取文件：" + (e.getMessage() == null ? "授权可能已失效" : e.getMessage());
                }
                final boolean finalBinary = binary;
                final String finalError = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (finalError != null) {
                            Toast.makeText(SafBrowserActivity.this, finalError, Toast.LENGTH_SHORT).show();
                        } else if (finalBinary) {
                            Toast.makeText(SafBrowserActivity.this,
                                    "这是二进制文件，暂不支持编辑", Toast.LENGTH_SHORT).show();
                        } else {
                            Intent intent = new Intent(SafBrowserActivity.this, FileEditorActivity.class);
                            intent.putExtra(FileEditorActivity.EXTRA_URI, file.getUri().toString());
                            if (readOnly) {
                                // 旧授权只读：编辑器隐藏保存按钮并禁止编辑，只能查看/选择复制。
                                intent.putExtra(FileEditorActivity.EXTRA_READ_ONLY, true);
                            }
                            startActivity(intent);
                        }
                    }
                });
            }
        });
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    // ==================== 供设置页复用的 Android 侧收集 / 探测 ====================

    /**
     * 读取 <b>WhaleShell 自己</b>通过系统持久化的全部 URI 授权（不筛选，含非树 URI）。
     * 只访问本应用 ContentResolver 的 {@code getPersistedUriPermissions()}：系统按 App 隔离，
     * 这里不可能看到、也不会读取 MT 管理器等其他 App 的授权。
     * 建议在后台线程调用。
     */
    public static List<SafLegacyGrants.Grant> readPersistedGrants(Context context) {
        List<SafLegacyGrants.Grant> result = new ArrayList<>();
        if (context == null) {
            return result;
        }
        try {
            List<UriPermission> permissions =
                    context.getContentResolver().getPersistedUriPermissions();
            if (permissions == null) {
                return result;
            }
            for (UriPermission p : permissions) {
                if (p == null) {
                    continue;
                }
                try {
                    Uri uri = p.getUri();
                    if (uri == null) {
                        continue;
                    }
                    boolean read = p.isReadPermission();
                    boolean write = p.isWritePermission();
                    long time = p.getPersistedTime();
                    SafLegacyGrants.Grant g =
                            SafLegacyGrants.fromPersisted(uri.toString(), read, write, time);
                    if (g != null) {
                        result.add(g);
                    }
                } catch (Exception ignored) {
                    // 单条记录异常不影响其他授权。
                }
            }
        } catch (Exception ignored) {
            // 个别系统/ROM 可能不提供 persisted 列表；按「没有旧授权」处理，不崩溃。
        }
        return result;
    }

    /**
     * 返回够格作为「旧授权」的持久化树授权：仅 externalstorage 树，已过滤、去重、排序
     * （Android/data、Android/obb 优先，其次其它 externalstorage 树，可读写优先）。
     * 设置页的旧授权列表与自动回退共用此方法。建议在后台线程调用。
     */
    public static List<SafLegacyGrants.Grant> loadLegacyGrants(Context context) {
        return SafLegacyGrants.legacyGrants(readPersistedGrants(context));
    }

    /**
     * 探测某条旧授权当前是否仍可访问（fromTreeUri 成功、存在、是目录、listFiles 能工作）。
     * 任何异常都视为不可用。会访问 provider，建议在后台线程调用。
     */
    public static boolean isTreeUsable(Context context, String uriString) {
        if (context == null || uriString == null || uriString.trim().isEmpty()) {
            return false;
        }
        try {
            DocumentFile dir = DocumentFile.fromTreeUri(context, Uri.parse(uriString.trim()));
            return isUsableRoot(dir, true);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
