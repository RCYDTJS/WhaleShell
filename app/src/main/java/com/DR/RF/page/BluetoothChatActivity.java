package com.DR.RF.page;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.chat.ChatFrameCodec;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 蓝牙聊天页：两台手机通过经典蓝牙 RFCOMM（SPP UUID）直连，不耗流量。
 *
 * <p>使用流程（真实设备）：双方先在系统设置里完成蓝牙配对 → 都打开本页 → 一台点
 * 「等待对方连接（监听）」，另一台在「已配对设备」里点对方设备发起连接 → 连接成功后
 * 双方即可收发文本消息。</p>
 *
 * <p>实现要点：</p>
 * <ul>
 *     <li>监听 / 连接 / 读取 / 发送全部在后台线程执行，主线程只做 UI（通过 Handler post）。</li>
 *     <li>用 {@code linkLock} 保护会话状态；每次监听/连接/断开都会递增 {@code sessionSeq}，
 *     旧会话线程醒来后发现序号不匹配就静默关闭自己的 socket，不会覆盖新会话的状态。</li>
 *     <li>消息帧编解码完全复用纯 Java 的 {@link ChatFrameCodec}：UTF-8 + 单个换行分隔，
 *     发送前把消息内换行等空白清洗为空格，接收侧按字节流增量切帧（可处理 UTF-8 多字节拆包、
 *     一次读到多条消息、超长行丢弃）。</li>
 *     <li>模拟器 / 没有经典蓝牙的设备：{@link BluetoothAdapter#getDefaultAdapter()} 为 null
 *     或蓝牙未开启时只显示中文状态提示，不会崩溃，也不会假装可用。</li>
 * </ul>
 *
 * <p>限制：经典蓝牙 RFCOMM 只能在两台已配对且距离足够近的真实手机之间使用；模拟器没有
 * 真实蓝牙硬件，无法完成连接与收发验证。聊天记录只保存在内存里，页面关闭即丢失。</p>
 */
public class BluetoothChatActivity extends AppCompatActivity {

    /** 标准串口服务（SPP）UUID。 */
    private static final String SPP_UUID_STRING = "00001101-0000-1000-8000-00805F9B34FB";
    private static final UUID SPP_UUID = UUID.fromString(SPP_UUID_STRING);
    /** 注册到 SDP 的服务名。 */
    private static final String SPP_SERVICE_NAME = "WhaleShell Chat";

    private static final int REQ_BT_PERMISSIONS = 4101;
    private static final int REQ_ENABLE_BT = 4102;

    private static final int LINK_IDLE = 0;
    private static final int LINK_LISTENING = 1;
    private static final int LINK_CONNECTING = 2;
    private static final int LINK_CONNECTED = 3;

    /** 聊天区最多保留的条目数（气泡 + 系统提示），超出丢弃最旧的。 */
    private static final int MAX_CHAT_ITEMS = 200;
    private static final int READ_BUFFER_BYTES = 1024;

    private static final String STATE_PERMISSION_REQUESTED = "bt_permission_requested";

    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(1);

    // ---- 视图 ----
    private ScrollView scrollBody;
    private TextView tvBtState;
    private TextView tvDeviceInfo;
    private TextView tvConnDetail;
    private TextView tvPairedCount;
    private TextView tvPairedEmpty;
    private TextView tvChatEmpty;
    private Button btnEnableBt;
    private Button btnRefresh;
    private Button btnListen;
    private Button btnDisconnect;
    private Button btnBtSettings;
    private Button btnSend;
    private EditText etMessage;
    private LinearLayout pairedContainer;
    private LinearLayout chatContainer;

    // ---- 线程与生命周期 ----
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 监听/连接/读/关闭 socket 等阻塞 IO 用的守护线程池。 */
    private ExecutorService ioExecutor;
    /** 单独一个发送线程，保证消息按点击顺序写出，不阻塞主线程。 */
    private ExecutorService writerExecutor;
    private volatile boolean destroyed = false;

    // ---- 权限 / 蓝牙状态 ----
    private BluetoothAdapter adapter;
    /** Android 12+ 是否已经发起过运行时权限申请（避免用户拒绝后在重建时反复弹窗）。 */
    private boolean permissionRequested = false;
    /** Android 12+ 用户是否刚刚拒绝过「附近设备」权限，用于给出更明确的中文提示。 */
    private boolean permissionDenied = false;

    // ---- 链路状态（受 linkLock 保护） ----
    private final Object linkLock = new Object();
    private int linkState = LINK_IDLE;
    private int sessionSeq = 0;
    private BluetoothServerSocket pendingServer;
    private BluetoothSocket pendingSocket;
    private BluetoothSocket connectedSocket;
    private OutputStream connectedOut;
    private String connectedPeer = "";
    private String connectedPeerMac = "";
    private String pendingPeerName = "";
    private String pendingPeerMac = "";
    /** 空闲状态下展示的最近一次状态提示（失败原因 / 已取消监听 / 尚未连接等）。 */
    private String linkNotice = "";

    // =====================================================================================
    // 生命周期
    // =====================================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            permissionRequested = savedInstanceState.getBoolean(STATE_PERMISSION_REQUESTED, false);
        }
        setContentView(R.layout.activity_bluetooth_chat);

        scrollBody = findViewById(R.id.scrollBody);
        tvBtState = findViewById(R.id.tvBtState);
        tvDeviceInfo = findViewById(R.id.tvDeviceInfo);
        tvConnDetail = findViewById(R.id.tvConnDetail);
        tvPairedCount = findViewById(R.id.tvPairedCount);
        tvPairedEmpty = findViewById(R.id.tvPairedEmpty);
        tvChatEmpty = findViewById(R.id.tvChatEmpty);
        btnEnableBt = findViewById(R.id.btnEnableBt);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnListen = findViewById(R.id.btnListen);
        btnDisconnect = findViewById(R.id.btnDisconnect);
        btnBtSettings = findViewById(R.id.btnBtSettings);
        btnSend = findViewById(R.id.btnSend);
        etMessage = findViewById(R.id.etMessage);
        pairedContainer = findViewById(R.id.pairedContainer);
        chatContainer = findViewById(R.id.chatContainer);
        ImageView btnBack = findViewById(R.id.btnBack);

        ioExecutor = Executors.newCachedThreadPool(daemonFactory("bt-chat-io"));
        writerExecutor = Executors.newSingleThreadExecutor(daemonFactory("bt-chat-writer"));
        adapter = BluetoothAdapter.getDefaultAdapter();

        btnBack.setOnClickListener(v -> finish());
        btnEnableBt.setOnClickListener(v -> onEnableBtClicked());
        btnRefresh.setOnClickListener(v -> onRefreshClicked());
        btnListen.setOnClickListener(v -> onListenClicked());
        btnDisconnect.setOnClickListener(v -> onDisconnectClicked());
        btnBtSettings.setOnClickListener(v -> openBluetoothSettings());
        btnSend.setOnClickListener(v -> onSendClicked());
        etMessage.setOnEditorActionListener((v, actionId, event) -> {
            boolean imeSend = actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE;
            boolean enterDown = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (imeSend || enterDown) {
                onSendClicked();
                return true;
            }
            return false;
        });

        refreshAll();

        // Android 12+ 首次进入自动申请附近设备权限；拒绝后可通过「授予蓝牙权限」按钮再次申请。
        if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission() && !permissionRequested) {
            requestBtPermissions();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (destroyed) return;
        adapter = BluetoothAdapter.getDefaultAdapter();

        // 蓝牙 / 权限在页面停留期间被关掉或撤销时，主动结束当前链路并给出提示。
        boolean active;
        synchronized (linkLock) {
            active = linkState != LINK_IDLE;
        }
        if (active) {
            String reason = null;
            if (adapter == null) {
                reason = "蓝牙不可用，连接已断开";
            } else if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission()) {
                reason = "蓝牙权限已被撤销，连接已断开";
            } else if (!isBluetoothEnabledSafe()) {
                reason = "蓝牙已关闭，连接已断开";
            }
            if (reason != null) {
                disconnectActive(reason, true);
            }
        }
        refreshAll();
    }

    @Override
    public void onBackPressed() {
        // 返回时立即释放 socket 与后台线程（onDestroy 里再次调用是幂等的）。
        shutdownAll();
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        shutdownAll();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_PERMISSION_REQUESTED, permissionRequested);
    }

    /** 页面销毁 / 返回时释放全部资源：关闭 server / client socket，停掉 IO 线程池，清理待执行回调。 */
    private void shutdownAll() {
        if (destroyed) return;
        destroyed = true;
        final BluetoothSocket s;
        final BluetoothSocket ps;
        final BluetoothServerSocket server;
        synchronized (linkLock) {
            sessionSeq++;
            s = connectedSocket;
            ps = pendingSocket;
            server = pendingServer;
            connectedSocket = null;
            connectedOut = null;
            connectedPeer = "";
            connectedPeerMac = "";
            pendingSocket = null;
            pendingServer = null;
            pendingPeerName = "";
            pendingPeerMac = "";
            linkState = LINK_IDLE;
        }
        final ExecutorService io = ioExecutor;
        if (io != null) {
            try {
                io.execute(() -> {
                    closeQuietly(s);
                    closeQuietly(ps);
                    closeQuietly(server);
                });
            } catch (RejectedExecutionException ignored) {
                closeQuietly(s);
                closeQuietly(ps);
                closeQuietly(server);
            }
            io.shutdown();
        } else {
            closeQuietly(s);
            closeQuietly(ps);
            closeQuietly(server);
        }
        if (writerExecutor != null) {
            writerExecutor.shutdownNow();
        }
        mainHandler.removeCallbacksAndMessages(null);
    }

    // =====================================================================================
    // 权限
    // =====================================================================================

    /** Android 12+ 需要 BLUETOOTH_CONNECT 才能读取蓝牙状态、已配对设备、监听与连接；旧系统无需运行时权限。 */
    private boolean hasBtConnectPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasBtScanPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBtPermissions() {
        if (Build.VERSION.SDK_INT < 31) return;
        permissionRequested = true;
        try {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN
            }, REQ_BT_PERMISSIONS);
        } catch (RuntimeException e) {
            permissionDenied = true;
            renderBtState();
            toast("无法弹出权限申请，请到系统设置 → 应用 → WhaleShell → 权限中开启「附近设备」");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_BT_PERMISSIONS) return;
        if (Build.VERSION.SDK_INT < 31) return;
        boolean connectGranted = hasBtConnectPermission();
        boolean scanGranted = hasBtScanPermission();
        if (!connectGranted) {
            permissionDenied = true;
            toast("未授予「附近设备」权限，蓝牙聊天暂不可用；可点「授予蓝牙权限」重新申请");
        } else if (!scanGranted) {
            permissionDenied = false;
            toast("已获得连接权限；未授予扫描权限，连接前取消搜索可能受限");
        } else {
            permissionDenied = false;
            toast("已获得蓝牙权限");
        }
        refreshAll();
    }

    // =====================================================================================
    // 蓝牙状态卡
    // =====================================================================================

    private void refreshAll() {
        if (destroyed) return;
        renderBtState();
        renderLinkState();
        refreshPairedDevices();
    }

    private boolean isBluetoothEnabledSafe() {
        if (adapter == null) return false;
        try {
            return adapter.isEnabled();
        } catch (SecurityException e) {
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void renderBtState() {
        if (destroyed || tvBtState == null) return;
        if (Build.VERSION.SDK_INT < 31 || hasBtConnectPermission()) {
            permissionDenied = false;
        }
        if (adapter == null) {
            tvBtState.setText("此设备不支持蓝牙");
            tvDeviceInfo.setText("当前设备没有经典蓝牙适配器，无法使用蓝牙聊天（模拟器通常如此）。");
            btnEnableBt.setEnabled(false);
            btnEnableBt.setAlpha(0.45f);
            btnEnableBt.setText("开启蓝牙");
            return;
        }
        btnEnableBt.setEnabled(true);
        btnEnableBt.setAlpha(1f);

        if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission()) {
            btnEnableBt.setText("授予蓝牙权限");
            if (permissionDenied) {
                tvBtState.setText("未授予蓝牙权限，蓝牙聊天暂不可用");
                tvDeviceInfo.setText("你刚才拒绝了「附近设备」权限。请点「授予蓝牙权限」重新申请，或到系统设置 → 应用 → WhaleShell → 权限中开启。");
            } else {
                tvBtState.setText("需要「附近设备」权限");
                tvDeviceInfo.setText("Android 12 及以上连接经典蓝牙需要该权限，请点「授予蓝牙权限」。");
            }
            return;
        }

        btnEnableBt.setText("开启蓝牙");
        if (!isBluetoothEnabledSafe()) {
            tvBtState.setText("蓝牙未开启");
            tvDeviceInfo.setText("请点「开启蓝牙」或到系统设置中打开蓝牙；模拟器没有真实蓝牙硬件时也会显示未开启。");
            return;
        }

        String name = null;
        String address = null;
        try {
            name = adapter.getName();
        } catch (SecurityException ignored) {
        } catch (RuntimeException ignored) {
        }
        try {
            address = adapter.getAddress();
        } catch (SecurityException ignored) {
        } catch (RuntimeException ignored) {
        }
        if (name == null || name.trim().isEmpty()) name = "未知";
        if (address == null || address.trim().isEmpty()) address = "未知";
        tvBtState.setText("蓝牙已开启");
        tvDeviceInfo.setText("本机名称：" + name.trim() + "  ·  地址：" + address.trim().toUpperCase(Locale.US));
    }

    private void onEnableBtClicked() {
        if (adapter == null) {
            renderBtState();
            toast("此设备不支持蓝牙");
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission()) {
            requestBtPermissions();
            return;
        }
        if (isBluetoothEnabledSafe()) {
            toast("蓝牙已开启");
            refreshAll();
            return;
        }
        try {
            Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
            startActivityForResult(intent, REQ_ENABLE_BT);
        } catch (RuntimeException e) {
            toast("无法弹出系统蓝牙开关，请在系统设置中手动开启");
            openBluetoothSettings();
        }
    }

    private void openBluetoothSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            return;
        } catch (RuntimeException ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (RuntimeException e) {
            toast("无法打开系统设置，请手动到系统设置中打开蓝牙");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_ENABLE_BT) return;
        refreshAll();
        if (resultCode == RESULT_OK) {
            toast("蓝牙已开启");
        } else {
            toast("未开启蓝牙，蓝牙聊天暂不可用");
        }
    }

    private void onRefreshClicked() {
        if (adapter == null) {
            renderBtState();
            toast("此设备不支持蓝牙");
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission()) {
            refreshAll();
            toast("未授予蓝牙权限，无法读取已配对设备");
            return;
        }
        refreshAll();
        if (!isBluetoothEnabledSafe()) {
            toast("蓝牙未开启，无法读取已配对设备");
        } else {
            toast("已刷新已配对设备");
        }
    }

    // =====================================================================================
    // 已配对设备列表
    // =====================================================================================

    private void showPairedMessage(String message) {
        if (destroyed || pairedContainer == null) return;
        pairedContainer.removeAllViews();
        tvPairedEmpty.setText(message);
        tvPairedEmpty.setVisibility(View.VISIBLE);
        tvPairedCount.setText("0 台");
    }

    private void refreshPairedDevices() {
        if (destroyed || pairedContainer == null) return;
        if (adapter == null) {
            showPairedMessage("当前设备不支持蓝牙，无法读取已配对设备。");
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission()) {
            showPairedMessage("未授予「附近设备」权限，无法读取已配对设备。授权后会自动刷新。");
            return;
        }
        if (!isBluetoothEnabledSafe()) {
            showPairedMessage("蓝牙未开启，开启后这里会列出已配对设备。");
            return;
        }

        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (SecurityException e) {
            showPairedMessage("缺少蓝牙权限，无法读取已配对设备。");
            return;
        } catch (RuntimeException e) {
            showPairedMessage("读取已配对设备失败：" + describe(e));
            return;
        }
        if (bonded == null || bonded.isEmpty()) {
            showPairedMessage("暂无已配对设备。请先到系统蓝牙设置里与对方手机完成配对，再回来点「刷新已配对设备」。");
            return;
        }

        List<BluetoothDevice> devices = new ArrayList<>(bonded);
        try {
            Collections.sort(devices, (a, b) -> {
                boolean ac = isConnectedTo(a);
                boolean bc = isConnectedTo(b);
                if (ac != bc) return ac ? -1 : 1;
                return safeDeviceName(a).compareToIgnoreCase(safeDeviceName(b));
            });
        } catch (RuntimeException ignored) {
            // 排序失败不影响展示，保持原有顺序。
        }

        pairedContainer.removeAllViews();
        tvPairedEmpty.setVisibility(View.GONE);
        int shown = 0;
        for (BluetoothDevice device : devices) {
            if (device == null) continue;
            pairedContainer.addView(buildPairedRow(device));
            shown++;
        }
        if (shown == 0) {
            showPairedMessage("暂无已配对设备。请先到系统蓝牙设置里与对方手机完成配对，再回来点「刷新已配对设备」。");
        } else {
            tvPairedCount.setText(shown + " 台");
        }
    }

    private boolean isConnectedTo(BluetoothDevice device) {
        String mac = safeAddress(device);
        if (mac.isEmpty()) return false;
        synchronized (linkLock) {
            return linkState == LINK_CONNECTED && mac.equalsIgnoreCase(connectedPeerMac);
        }
    }

    private View buildPairedRow(final BluetoothDevice device) {
        final String name = safeDeviceName(device);
        final String mac = safeAddress(device);

        final String status;
        final int statusColor;
        synchronized (linkLock) {
            if (linkState == LINK_CONNECTED && !mac.isEmpty() && mac.equalsIgnoreCase(connectedPeerMac)) {
                status = "已连接";
                statusColor = color(R.color.app_success);
            } else if (linkState == LINK_CONNECTING && !mac.isEmpty() && mac.equalsIgnoreCase(pendingPeerMac)) {
                status = "连接中…";
                statusColor = color(R.color.app_accent);
            } else {
                status = "点击连接";
                statusColor = color(R.color.app_accent);
            }
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_soft_pill);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setClickable(true);
        row.setFocusable(true);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvName = new TextView(this);
        tvName.setText(name);
        tvName.setTextSize(13.5f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setTextColor(color(R.color.app_text_primary));
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(tvName);

        TextView tvMac = new TextView(this);
        tvMac.setText(mac.isEmpty() ? "已配对 · MAC 未知（缺少权限）" : "已配对 · MAC " + mac);
        tvMac.setTextSize(11.5f);
        tvMac.setTextColor(color(R.color.app_text_muted));
        tvMac.setPadding(0, dp(2), 0, 0);
        tvMac.setSingleLine(true);
        tvMac.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(tvMac);

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(textCol, colLp);

        TextView tvStatus = new TextView(this);
        tvStatus.setText(status);
        tvStatus.setTextSize(11.5f);
        tvStatus.setTypeface(Typeface.DEFAULT_BOLD);
        tvStatus.setTextColor(statusColor);
        tvStatus.setPadding(dp(8), 0, 0, 0);
        tvStatus.setSingleLine(true);
        row.addView(tvStatus);

        row.setOnClickListener(v -> onDeviceClicked(device));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(6);
        row.setLayoutParams(rowLp);
        return row;
    }

    // =====================================================================================
    // 链路控制（主线程触发）
    // =====================================================================================

    /** 用户主动操作前的检查：不支持 / 无权限 / 未开启 时给出中文提示并返回 false。 */
    private boolean checkBtReady() {
        if (adapter == null) {
            renderBtState();
            toast("此设备不支持蓝牙");
            return false;
        }
        if (Build.VERSION.SDK_INT >= 31 && !hasBtConnectPermission()) {
            permissionDenied = true;
            renderBtState();
            refreshPairedDevices();
            toast("未授予「附近设备」权限，无法使用蓝牙聊天；请点「授予蓝牙权限」");
            return false;
        }
        if (!isBluetoothEnabledSafe()) {
            renderBtState();
            refreshPairedDevices();
            toast("蓝牙未开启，请先开启蓝牙");
            return false;
        }
        return true;
    }

    private void onListenClicked() {
        if (!checkBtReady()) return;
        final int seq;
        synchronized (linkLock) {
            if (linkState != LINK_IDLE) {
                if (linkState == LINK_LISTENING) {
                    toast("已经在等待对方连接");
                } else if (linkState == LINK_CONNECTING) {
                    toast("正在连接中，请稍候");
                } else {
                    toast("当前已连接，请先断开连接");
                }
                return;
            }
            linkNotice = "";
            pendingPeerName = "";
            pendingPeerMac = "";
            linkState = LINK_LISTENING;
            seq = ++sessionSeq;
        }
        renderLinkState();
        refreshPairedDevices();
        if (!submitIo(() -> listenLoop(seq))) {
            handleFailure(seq, "无法启动监听：后台线程不可用");
        }
    }

    private void onDeviceClicked(final BluetoothDevice device) {
        if (device == null) return;
        if (!checkBtReady()) return;
        final String name = safeDeviceName(device);
        final String mac = safeAddress(device);
        final int seq;
        synchronized (linkLock) {
            if (linkState == LINK_CONNECTED) {
                if (!mac.isEmpty() && mac.equalsIgnoreCase(connectedPeerMac)) {
                    toast("已连接到该设备");
                } else {
                    toast("当前已连接其他设备，请先断开连接");
                }
                return;
            }
            if (linkState == LINK_LISTENING) {
                toast("正在等待对方连接；请先点「断开连接」取消监听，再点设备发起连接");
                return;
            }
            if (linkState == LINK_CONNECTING) {
                toast("正在连接中，请稍候；如需更换设备请先点「断开连接」");
                return;
            }
            linkNotice = "";
            pendingPeerName = name;
            pendingPeerMac = mac;
            linkState = LINK_CONNECTING;
            seq = ++sessionSeq;
        }
        renderLinkState();
        refreshPairedDevices();
        if (!submitIo(() -> connectLoop(seq, device))) {
            handleFailure(seq, "无法发起连接：后台线程不可用");
        }
    }

    private void onDisconnectClicked() {
        boolean idle;
        synchronized (linkLock) {
            idle = linkState == LINK_IDLE;
        }
        if (idle) {
            toast("当前没有连接");
            return;
        }
        disconnectActive(null, true);
    }

    /**
     * 主动断开当前链路（监听 / 连接中 / 已连接），使旧会话线程失效并关闭相关 socket。
     *
     * @param noticeOrNull 自定义状态提示；null 时按原状态生成「已断开连接 / 已取消监听 / 已取消连接」
     * @param showToast    是否用 Toast 提示
     * @return 之前是否存在活动链路
     */
    private boolean disconnectActive(String noticeOrNull, boolean showToast) {
        final BluetoothSocket s;
        final BluetoothSocket ps;
        final BluetoothServerSocket server;
        final int prev;
        final String notice;
        synchronized (linkLock) {
            prev = linkState;
            if (prev == LINK_IDLE) return false;
            sessionSeq++;
            s = connectedSocket;
            ps = pendingSocket;
            server = pendingServer;
            connectedSocket = null;
            connectedOut = null;
            connectedPeer = "";
            connectedPeerMac = "";
            pendingSocket = null;
            pendingServer = null;
            pendingPeerName = "";
            pendingPeerMac = "";
            linkState = LINK_IDLE;
            if (noticeOrNull != null) {
                notice = noticeOrNull;
            } else if (prev == LINK_CONNECTED) {
                notice = "已断开连接";
            } else if (prev == LINK_LISTENING) {
                notice = "已取消监听";
            } else {
                notice = "已取消连接";
            }
            linkNotice = notice;
        }
        // 关闭 socket 会打断阻塞在 accept() / connect() / read() / write() 的旧会话线程。
        closeAsync(s);
        closeAsync(ps);
        closeAsync(server);
        if (destroyed) return true;
        if (prev == LINK_CONNECTED) {
            appendSystemLine(notice);
        }
        renderLinkState();
        refreshPairedDevices();
        if (showToast) toast(notice);
        return true;
    }

    private void renderLinkState() {
        if (destroyed || tvConnDetail == null) return;
        final int state;
        final String peer;
        final String notice;
        final String pendingName;
        final String pendingMac;
        synchronized (linkLock) {
            state = linkState;
            peer = connectedPeer;
            notice = linkNotice;
            pendingName = pendingPeerName;
            pendingMac = pendingPeerMac;
        }
        final String detail;
        switch (state) {
            case LINK_CONNECTED:
                detail = "已连接：" + (peer == null ? "" : peer);
                break;
            case LINK_LISTENING:
                detail = "正在等待对方连接…\n请让对方在「已配对设备」里点选本机。";
                break;
            case LINK_CONNECTING:
                detail = "正在连接：" + peerLabel(pendingName, pendingMac) + "…";
                break;
            case LINK_IDLE:
            default:
                detail = "未连接" + (notice == null || notice.isEmpty() ? "" : "\n" + notice);
                break;
        }
        tvConnDetail.setText(detail);
        if (state == LINK_CONNECTED) {
            tvConnDetail.setTextColor(color(R.color.app_accent));
        } else if (state == LINK_LISTENING || state == LINK_CONNECTING) {
            tvConnDetail.setTextColor(color(R.color.app_accent));
        } else {
            tvConnDetail.setTextColor(color(R.color.app_text_primary));
        }

        final boolean idle = state == LINK_IDLE;
        btnListen.setEnabled(idle);
        btnListen.setAlpha(idle ? 1f : 0.45f);
        btnListen.setText(state == LINK_LISTENING ? "正在等待对方连接…" : "等待对方连接（监听）");
        btnDisconnect.setEnabled(!idle);
        btnDisconnect.setAlpha(idle ? 0.45f : 1f);
    }

    // =====================================================================================
    // 后台线程：监听 / 连接 / 读取
    // =====================================================================================

    /** 监听线程：注册 SPP 服务并 accept 一次；成功后转入读取循环。 */
    private void listenLoop(final int seq) {
        BluetoothServerSocket server = null;
        try {
            BluetoothAdapter current = adapter;
            if (current == null) throw new IOException("蓝牙不可用");
            server = current.listenUsingRfcommWithServiceRecord(SPP_SERVICE_NAME, SPP_UUID);
            synchronized (linkLock) {
                if (seq != sessionSeq || destroyed) {
                    closeQuietly(server);
                    return;
                }
                pendingServer = server;
            }

            BluetoothSocket client = server.accept();
            // 已经接到一个连接：监听 socket 不再需要，立即关闭以释放 SDP 记录，避免影响下一次监听。
            closeQuietly(server);
            synchronized (linkLock) {
                if (pendingServer == server) pendingServer = null;
                if (seq != sessionSeq || destroyed) {
                    closeQuietly(client);
                    return;
                }
                pendingSocket = client;
                linkState = LINK_CONNECTING;
            }

            String peerName = "";
            String peerMac = "";
            try {
                BluetoothDevice remote = client.getRemoteDevice();
                peerName = safeDeviceName(remote);
                peerMac = safeAddress(remote);
            } catch (RuntimeException ignored) {
                // 读不到对端名称/地址不影响聊天，后面用「未知设备」兜底。
            }
            synchronized (linkLock) {
                if (seq != sessionSeq || destroyed) {
                    closeQuietly(client);
                    return;
                }
                pendingPeerName = peerName;
                pendingPeerMac = peerMac;
            }
            postUi(this::renderLinkState);
            establishSession(seq, client, peerName, peerMac);
        } catch (IOException e) {
            if (isCurrent(seq)) {
                failOnMain(seq, "监听失败：" + describe(e) + "。请确认蓝牙已开启，并检查是否被其他应用占用。");
            }
        } catch (SecurityException e) {
            if (isCurrent(seq)) {
                failOnMain(seq, "缺少蓝牙权限，无法监听：" + describe(e));
            }
        } catch (RuntimeException e) {
            if (isCurrent(seq)) {
                failOnMain(seq, "监听异常：" + describe(e));
            }
        } finally {
            closeQuietly(server);
            synchronized (linkLock) {
                if (pendingServer == server) pendingServer = null;
            }
        }
    }

    /** 连接线程：对已配对设备发起 RFCOMM 连接；成功后转入读取循环。 */
    private void connectLoop(final int seq, final BluetoothDevice device) {
        BluetoothSocket socket = null;
        try {
            BluetoothAdapter current = adapter;
            if (current == null) throw new IOException("蓝牙不可用");
            try {
                current.cancelDiscovery();
            } catch (SecurityException ignored) {
                // 没有扫描权限时可能抛 SecurityException；不影响对已配对设备的连接尝试。
            }
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID);
            synchronized (linkLock) {
                if (seq != sessionSeq || destroyed) {
                    closeQuietly(socket);
                    return;
                }
                pendingSocket = socket;
            }
            socket.connect();
            synchronized (linkLock) {
                if (seq != sessionSeq || destroyed) {
                    closeQuietly(socket);
                    return;
                }
                pendingSocket = null;
            }
            establishSession(seq, socket, safeDeviceName(device), safeAddress(device));
        } catch (IOException e) {
            closeQuietly(socket);
            synchronized (linkLock) {
                if (pendingSocket == socket) pendingSocket = null;
            }
            if (isCurrent(seq)) {
                failOnMain(seq, "连接失败：" + describe(e) + "。请确认双方已配对、对方已点「等待对方连接（监听）」且距离足够近");
            }
        } catch (SecurityException e) {
            closeQuietly(socket);
            synchronized (linkLock) {
                if (pendingSocket == socket) pendingSocket = null;
            }
            if (isCurrent(seq)) {
                failOnMain(seq, "缺少蓝牙权限，无法连接：" + describe(e));
            }
        } catch (RuntimeException e) {
            closeQuietly(socket);
            synchronized (linkLock) {
                if (pendingSocket == socket) pendingSocket = null;
            }
            if (isCurrent(seq)) {
                failOnMain(seq, "连接异常：" + describe(e));
            }
        }
    }

    /** 连接建立后：登记会话、更新 UI，然后在当前后台线程进入读取循环直到断开。 */
    private void establishSession(final int seq, final BluetoothSocket socket,
                                  final String peerName, final String peerMac) {
        final InputStream in;
        final OutputStream out;
        try {
            in = socket.getInputStream();
            out = socket.getOutputStream();
        } catch (IOException e) {
            closeQuietly(socket);
            synchronized (linkLock) {
                if (pendingSocket == socket) pendingSocket = null;
            }
            if (isCurrent(seq)) {
                failOnMain(seq, "连接已建立但无法打开数据通道：" + describe(e));
            }
            return;
        } catch (RuntimeException e) {
            closeQuietly(socket);
            synchronized (linkLock) {
                if (pendingSocket == socket) pendingSocket = null;
            }
            if (isCurrent(seq)) {
                failOnMain(seq, "连接已建立但无法打开数据通道：" + describe(e));
            }
            return;
        }

        final String peer;
        synchronized (linkLock) {
            if (seq != sessionSeq || destroyed) {
                closeQuietly(socket);
                return;
            }
            connectedSocket = socket;
            connectedOut = out;
            peer = peerLabel(peerName, peerMac);
            connectedPeer = peer;
            connectedPeerMac = peerMac == null ? "" : peerMac;
            pendingSocket = null;
            pendingServer = null;
            pendingPeerName = "";
            pendingPeerMac = "";
            linkNotice = "";
            linkState = LINK_CONNECTED;
        }
        postUi(() -> {
            if (destroyed) return;
            appendSystemLine("已连接：" + peer + "，可以开始聊天了");
            renderLinkState();
            refreshPairedDevices();
            toast("已连接：" + peer);
        });

        readLoop(seq, in);
    }

    /** 读取线程：按 UTF-8 换行帧增量解码，逐条 post 到主线程显示气泡。 */
    private void readLoop(final int seq, final InputStream in) {
        final ChatFrameCodec.LineDecoder decoder = ChatFrameCodec.newDecoder();
        final byte[] buffer = new byte[READ_BUFFER_BYTES];
        try {
            while (true) {
                if (destroyed || !isCurrent(seq)) return;
                int n = in.read(buffer);
                if (n == -1) break;
                if (n == 0) continue;
                List<String> lines = decoder.feed(buffer, 0, n);
                for (String raw : lines) {
                    final String text = ChatFrameCodec.sanitize(raw);
                    if (text.isEmpty()) continue;
                    postUi(() -> {
                        if (destroyed) return;
                        addBubble(text, false);
                    });
                }
            }
            if (isCurrent(seq)) {
                failOnMain(seq, "对方已断开连接");
            }
        } catch (IOException e) {
            if (isCurrent(seq)) {
                failOnMain(seq, "连接已断开：" + describe(e));
            }
        } catch (RuntimeException e) {
            if (isCurrent(seq)) {
                failOnMain(seq, "接收消息异常：" + describe(e));
            }
        }
    }

    /**
     * 任意后台线程报告失败：post 到主线程后让当前会话失效、关闭 socket、恢复空闲并显示中文提示。
     * 若 seq 对应的会话已经被用户断开 / 被新会话取代，则静默忽略。
     */
    private void failOnMain(final int seq, final String message) {
        postUi(() -> handleFailure(seq, message));
    }

    private void handleFailure(final int seq, final String message) {
        if (destroyed) return;
        final BluetoothSocket s;
        final BluetoothSocket ps;
        final BluetoothServerSocket server;
        final int prev;
        synchronized (linkLock) {
            if (seq != sessionSeq || linkState == LINK_IDLE) return;
            prev = linkState;
            sessionSeq++;
            s = connectedSocket;
            ps = pendingSocket;
            server = pendingServer;
            connectedSocket = null;
            connectedOut = null;
            connectedPeer = "";
            connectedPeerMac = "";
            pendingSocket = null;
            pendingServer = null;
            pendingPeerName = "";
            pendingPeerMac = "";
            linkState = LINK_IDLE;
            linkNotice = message == null ? "" : message;
        }
        closeAsync(s);
        closeAsync(ps);
        closeAsync(server);
        if (prev == LINK_CONNECTED) {
            appendSystemLine(message == null || message.isEmpty() ? "连接已断开" : message);
        }
        renderLinkState();
        refreshPairedDevices();
        if (message != null && !message.isEmpty()) {
            toast(message);
        }
    }

    // =====================================================================================
    // 发送与聊天区
    // =====================================================================================

    private void onSendClicked() {
        if (destroyed) return;
        final OutputStream out;
        final int seq;
        final String notConnectedNotice;
        synchronized (linkLock) {
            if (linkState == LINK_CONNECTED && connectedOut != null && connectedSocket != null) {
                out = connectedOut;
                seq = sessionSeq;
                notConnectedNotice = null;
            } else {
                out = null;
                seq = -1;
                if (linkState == LINK_LISTENING) {
                    notConnectedNotice = "尚未连接：正在等待对方连接，消息未发送";
                } else if (linkState == LINK_CONNECTING) {
                    notConnectedNotice = "尚未连接：正在连接中，请稍候再发送";
                } else {
                    notConnectedNotice = "尚未连接，消息未发送";
                }
            }
        }
        if (out == null) {
            // 未连接：给出「尚未连接」提示，保留输入框内容不清空。
            linkNotice = notConnectedNotice;
            renderLinkState();
            toast("尚未连接");
            return;
        }

        final String raw = etMessage.getText() == null ? "" : etMessage.getText().toString();
        final String clean = ChatFrameCodec.sanitize(raw);
        if (clean.isEmpty()) {
            toast("请输入消息内容");
            return;
        }
        final byte[] frame = ChatFrameCodec.encode(clean);
        if (frame.length == 0) {
            toast("请输入消息内容");
            return;
        }
        if (writerExecutor == null || writerExecutor.isShutdown()) {
            linkNotice = "页面正在关闭，消息未发送";
            renderLinkState();
            toast("发送失败：页面正在关闭");
            return;
        }

        // 先清空输入并乐观显示自己的气泡，再交给写线程真正写 socket。
        etMessage.setText("");
        addBubble(clean, true);
        try {
            writerExecutor.execute(() -> {
                try {
                    out.write(frame);
                    out.flush();
                } catch (IOException e) {
                    failOnMain(seq, "发送失败：" + describe(e) + "，连接已断开");
                } catch (RuntimeException e) {
                    failOnMain(seq, "发送失败：" + describe(e) + "，连接已断开");
                }
            });
        } catch (RejectedExecutionException e) {
            linkNotice = "页面正在关闭，消息未发送";
            renderLinkState();
            toast("发送失败：页面正在关闭");
        }
    }

    /** 在聊天区右侧（自己）或左侧（对方）追加一个消息气泡。必须在主线程调用。 */
    private void addBubble(final String text, final boolean mine) {
        if (destroyed || chatContainer == null) return;
        tvChatEmpty.setVisibility(View.GONE);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(mine ? Gravity.END : Gravity.START);

        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(14f);
        bubble.setLineSpacing(0f, 1.15f);
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9));
        bubble.setTextColor(mine ? Color.WHITE : Color.parseColor("#FF10243A"));
        bubble.setBackground(buildBubbleBackground(mine));
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.72f));
        row.addView(bubble, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        chatContainer.addView(row, rowLp);
        trimChat();
        scrollToBottom();
    }

    /** 在聊天区追加一条居中的系统提示（连接成功 / 已断开 / 断线原因）。必须在主线程调用。 */
    private void appendSystemLine(final String text) {
        if (destroyed || chatContainer == null) return;
        tvChatEmpty.setVisibility(View.GONE);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTextColor(color(R.color.app_text_muted));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        tv.setBackgroundResource(R.drawable.bg_soft_pill);
        row.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        chatContainer.addView(row, rowLp);
        trimChat();
        scrollToBottom();
    }

    private void trimChat() {
        while (chatContainer.getChildCount() > MAX_CHAT_ITEMS) {
            chatContainer.removeViewAt(0);
        }
    }

    private GradientDrawable buildBubbleBackground(final boolean mine) {
        GradientDrawable gd = new GradientDrawable();
        final float big = dp(16);
        final float small = dp(4);
        if (mine) {
            // 自己：靠右的蓝色渐变气泡，左下角小圆角。
            gd.setOrientation(GradientDrawable.Orientation.TL_BR);
            gd.setColors(new int[]{Color.parseColor("#FF2F8FFF"), Color.parseColor("#FF1456D8")});
            gd.setCornerRadii(new float[]{big, big, big, big, small, small, big, big});
        } else {
            // 对方：靠左的浅色半透明感气泡（固定浅蓝底 + 深色字，浅色 / 深色主题下都清晰），左上角小圆角。
            gd.setColor(Color.parseColor("#FFEAF3FF"));
            gd.setStroke(Math.max(1, dp(1)), Color.parseColor("#FFCFE0F5"));
            gd.setCornerRadii(new float[]{small, small, big, big, big, big, big, big});
        }
        return gd;
    }

    private void scrollToBottom() {
        if (scrollBody == null) return;
        // 直接滚到内容底部，不用 fullScroll(FOCUS_DOWN)：后者可能把焦点从输入框挪到某个可点击行上。
        scrollBody.post(() -> {
            if (destroyed || scrollBody == null) return;
            View content = scrollBody.getChildAt(0);
            if (content != null) {
                int target = content.getBottom() + scrollBody.getPaddingBottom();
                scrollBody.smoothScrollTo(0, target);
            }
        });
    }

    // =====================================================================================
    // 小工具
    // =====================================================================================

    private void postUi(final Runnable action) {
        mainHandler.post(() -> {
            if (!destroyed) action.run();
        });
    }

    private boolean submitIo(final Runnable task) {
        final ExecutorService io = ioExecutor;
        if (io == null || io.isShutdown()) return false;
        try {
            io.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private void closeAsync(final Closeable closeable) {
        if (closeable == null) return;
        final ExecutorService io = ioExecutor;
        if (io != null && !io.isShutdown()) {
            try {
                io.execute(() -> closeQuietly(closeable));
                return;
            } catch (RejectedExecutionException ignored) {
                // 线程池已关闭：退化为当前线程关闭。
            }
        }
        closeQuietly(closeable);
    }

    private boolean isCurrent(final int seq) {
        synchronized (linkLock) {
            return !destroyed && seq == sessionSeq;
        }
    }

    private void toast(final String message) {
        if (destroyed || isFinishing()) return;
        try {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException ignored) {
        }
    }

    private int dp(final int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    private int color(final int resId) {
        return ContextCompat.getColor(this, resId);
    }

    private static String safeDeviceName(final BluetoothDevice device) {
        if (device != null) {
            try {
                String name = device.getName();
                if (name != null && !name.trim().isEmpty()) return name.trim();
            } catch (SecurityException ignored) {
            } catch (RuntimeException ignored) {
            }
        }
        return "未知设备";
    }

    /** @return 大写 MAC 地址；读取失败（无权限 / 异常）时返回空串。 */
    private static String safeAddress(final BluetoothDevice device) {
        if (device != null) {
            try {
                String address = device.getAddress();
                if (address != null && !address.trim().isEmpty()) return address.trim().toUpperCase(Locale.US);
            } catch (SecurityException ignored) {
            } catch (RuntimeException ignored) {
            }
        }
        return "";
    }

    private static String peerLabel(final String name, final String mac) {
        final String n = name == null ? "" : name.trim();
        final String a = mac == null ? "" : mac.trim();
        if (!n.isEmpty() && !a.isEmpty()) return n + "（" + a + "）";
        if (!n.isEmpty()) return n;
        if (!a.isEmpty()) return a;
        return "未知设备";
    }

    private static String describe(final Throwable t) {
        if (t == null) return "未知错误";
        String message = t.getMessage();
        if (message == null || message.trim().isEmpty()) return t.getClass().getSimpleName();
        return message.trim();
    }

    private static void closeQuietly(final Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        } catch (RuntimeException ignored) {
        }
    }

    private static ThreadFactory daemonFactory(final String prefix) {
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + THREAD_SEQ.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }
}
