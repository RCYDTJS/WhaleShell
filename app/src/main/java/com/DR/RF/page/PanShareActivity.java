package com.DR.RF.page;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.DR.RF.R;
import com.DR.RF.download.DownloadCenter;
import com.DR.RF.download.DownloadService;
import com.DR.RF.download.DownloadUtils;
import com.DR.RF.download.MultiThreadDownloader;
import com.DR.RF.pan.PanClient;
import com.DR.RF.pan.PanDownloadTarget;
import com.DR.RF.pan.PanEntry;
import com.DR.RF.pan.PanException;
import com.DR.RF.pan.PanLink;
import com.DR.RF.pan.PanShare;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 网盘分享下载：粘贴夸克 / UC 的分享链接 → 解析根目录 → 浏览文件夹 → 勾选文件 →
 * 逐个换取直链并加入 {@link DownloadCenter} 的持久队列（由下载页暂停/继续/取消）。
 *
 * <p>只使用公开的分享解析接口；夸克 / UC 游客通常仅可列目录与下图片，非图片文件需要
 * 用户自己粘贴已登录 Cookie（只在本次页面内存里使用，不落盘、不上传）。</p>
 */
public class PanShareActivity extends AppCompatActivity {
    private static final int MAX_RENDER = 300;
    private static final int DOWNLOAD_THREADS = 8;

    private EditText etLink;
    private EditText etPasscode;
    private EditText etCookie;
    private Button btnResolve;
    private Button btnPaste;
    private Button btnUp;
    private Button btnDownload;
    private ProgressBar progress;
    private TextView tvStatus;
    private TextView tvPath;
    private TextView tvTitle;
    private TextView tvSelection;
    private LinearLayout cardPath;
    private LinearLayout cardList;
    private LinearLayout cardBottom;
    private LinearLayout entriesContainer;
    private ScrollView scroll;

    private final Handler main = new Handler(Looper.getMainLooper());
    private ExecutorService io;
    private volatile boolean busy;
    private PanShare share;
    private String cookieUsed = "";
    private String currentFid = "0";
    private List<PanEntry> currentEntries = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final List<Crumb> crumbs = new ArrayList<>();

    private static final class Crumb {
        final String fid;
        final String name;

        Crumb(String fid, String name) {
            this.fid = fid;
            this.name = name;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pan_share);
        io = Executors.newSingleThreadExecutor();

        etLink = findViewById(R.id.et_pan_link);
        etPasscode = findViewById(R.id.et_pan_passcode);
        etCookie = findViewById(R.id.et_pan_cookie);
        btnResolve = findViewById(R.id.btn_pan_resolve);
        btnPaste = findViewById(R.id.btn_pan_paste);
        btnUp = findViewById(R.id.btn_pan_up);
        btnDownload = findViewById(R.id.btn_pan_download);
        progress = findViewById(R.id.pan_progress);
        tvStatus = findViewById(R.id.tv_pan_status);
        tvPath = findViewById(R.id.tv_pan_path);
        tvTitle = findViewById(R.id.tv_pan_title);
        tvSelection = findViewById(R.id.tv_pan_selection);
        cardPath = findViewById(R.id.card_pan_path);
        cardList = findViewById(R.id.card_pan_list);
        cardBottom = findViewById(R.id.card_pan_bottom);
        entriesContainer = findViewById(R.id.container_pan_entries);
        scroll = findViewById(R.id.pan_scroll);

        findViewById(R.id.btn_pan_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        btnPaste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteFromClipboard();
            }
        });
        btnResolve.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resolveShare();
            }
        });
        btnUp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goUp();
            }
        });
        btnDownload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                downloadSelected();
            }
        });
        btnUp.setEnabled(false);
        btnDownload.setEnabled(false);
        setStatus("粘贴分享链接后点「解析分享」。只支持夸克 / UC 网盘。", false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (io != null) io.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }

    private void pasteFromClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = cm == null ? null : cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                setStatus("剪贴板是空的，请先复制分享链接", true);
                return;
            }
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            if (text == null || text.toString().trim().isEmpty()) {
                setStatus("剪贴板里没有文字", true);
                return;
            }
            etLink.setText(text.toString().trim());
            try {
                PanLink link = PanLink.parse(text.toString());
                if (!link.passcode.isEmpty() && etPasscode.getText().toString().trim().isEmpty()) {
                    etPasscode.setText(link.passcode);
                }
                setStatus("已识别：" + link.providerLabel() + " · 分享 id " + link.pwdId
                        + (link.passcode.isEmpty() ? "" : " · 提取码 " + link.passcode)
                        + "。点「解析分享」继续。", false);
            } catch (PanException e) {
                setStatus(e.getMessage(), true);
            }
        } catch (Exception e) {
            setStatus("读取剪贴板失败：" + e.getMessage(), true);
        }
    }

    private void resolveShare() {
        if (busy) return;
        final String linkText = etLink.getText().toString().trim();
        final String passcode = etPasscode.getText().toString().trim();
        final String cookie = etCookie.getText().toString().trim();
        if (linkText.isEmpty()) {
            setStatus("请先粘贴或输入分享链接", true);
            return;
        }
        final PanLink link;
        try {
            link = PanLink.parse(linkText);
        } catch (PanException e) {
            setStatus(e.getMessage(), true);
            return;
        }
        hideKeyboard();
        busy = true;
        refreshBusyUi();
            setStatus("正在解析 " + link.providerLabel() + " 分享…", false);
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final PanShare sh = PanClient.resolve(linkText, passcode, cookie);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            share = sh;
                            cookieUsed = cookie;
                            currentFid = "0";
                            crumbs.clear();
                            selected.clear();
                            currentEntries = new ArrayList<>(sh.entries);
                            busy = false;
                            refreshBusyUi();
                            renderShare();
                        }
                    });
                } catch (final PanException e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            busy = false;
                            refreshBusyUi();
                            setStatus(formatPanError(e), true);
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            busy = false;
                            refreshBusyUi();
                            setStatus("解析失败：" + e.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private String formatPanError(PanException e) {
        String msg = e.getMessage() == null ? "解析失败" : e.getMessage();
        if (e.needLogin) {
            msg += "\n→ 可以粘贴已登录 pan.quark.cn 或 drive.uc.cn 的 Cookie 后重新点「解析分享」。";
        }
        return msg;
    }

    private void renderShare() {
        if (share == null) return;
        cardPath.setVisibility(View.VISIBLE);
        cardList.setVisibility(View.VISIBLE);
        cardBottom.setVisibility(View.VISIBLE);
        tvTitle.setText(share.title + "  ·  " + (share.provider.equals(PanLink.QUARK) ? "夸克网盘" : "UC 网盘"));
        updatePathLabel();
        renderEntries();
        updateSelection();
        setStatus(crumbs.isEmpty()
                ? "已解析「" + share.title + "」：根目录 " + currentEntries.size() + " 项"
                        + (share.total > currentEntries.size() ? "（分享共 " + share.total + " 项）" : "")
                : "当前目录：" + currentEntries.size() + " 项", false);
        btnUp.setEnabled(!busy && !crumbs.isEmpty());
    }

    private void updatePathLabel() {
        StringBuilder sb = new StringBuilder("根目录");
        for (Crumb c : crumbs) sb.append(" / ").append(c.name);
        tvPath.setText(sb.toString());
    }

    private void enterFolder(PanEntry entry) {
        if (busy || share == null || !entry.dir) return;
        crumbs.add(new Crumb(entry.fid, entry.name));
        updatePathLabel();
        loadFolder(entry.fid, true);
    }

    private void goUp() {
        if (busy || share == null || crumbs.isEmpty()) return;
        crumbs.remove(crumbs.size() - 1);
        String fid = crumbs.isEmpty() ? "0" : crumbs.get(crumbs.size() - 1).fid;
        updatePathLabel();
        loadFolder(fid, false);
    }

    private void loadFolder(final String fid, final boolean pushed) {
        if (share == null) return;
        busy = true;
        refreshBusyUi();
        setStatus("正在读取目录…", false);
        final PanShare sh = share;
        final String cookie = cookieUsed;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final PanClient.Listing listing = PanClient.listAll(sh.provider, sh.pwdId, sh.stoken,
                            fid, cookie);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (share == sh) share = sh.withStoken(listing.stoken);
                            currentFid = fid;
                            currentEntries = new ArrayList<>(listing.entries);
                            selected.clear();
                            busy = false;
                            refreshBusyUi();
                            renderEntries();
                            updateSelection();
                            btnUp.setEnabled(!crumbs.isEmpty());
                            setStatus("当前目录：" + currentEntries.size() + " 项"
                                    + (listing.title.isEmpty() ? "" : " · " + listing.title), false);
                            scrollToTop();
                        }
                    });
                } catch (final PanException e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (pushed && !crumbs.isEmpty()) {
                                crumbs.remove(crumbs.size() - 1);
                                updatePathLabel();
                            } else if (!pushed) {
                                String oldFid = crumbs.isEmpty() ? "0" : crumbs.get(crumbs.size() - 1).fid;
                                currentFid = oldFid;
                            }
                            busy = false;
                            refreshBusyUi();
                            btnUp.setEnabled(!crumbs.isEmpty());
                            setStatus(formatPanError(e), true);
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (pushed && !crumbs.isEmpty()) {
                                crumbs.remove(crumbs.size() - 1);
                                updatePathLabel();
                            }
                            busy = false;
                            refreshBusyUi();
                            setStatus("读取目录失败：" + e.getMessage(), true);
                        }
                    });
                }
            }
        });
    }

    private void scrollToTop() {
        try {
            scroll.post(new Runnable() {
                @Override
                public void run() {
                    scroll.smoothScrollTo(0, 0);
                }
            });
        } catch (Exception ignored) {
        }
    }

    private void renderEntries() {
        entriesContainer.removeAllViews();
        int total = currentEntries.size();
        if (total == 0) {
            TextView empty = new TextView(this);
            empty.setText("这个文件夹里没有可显示的内容。");
            empty.setTextColor(color(R.color.app_text_secondary));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setPadding(dp(4), dp(14), dp(4), dp(14));
            entriesContainer.addView(empty);
            return;
        }
        int limit = Math.min(total, MAX_RENDER);
        for (int i = 0; i < limit; i++) {
            PanEntry e = currentEntries.get(i);
            if (e.dir) {
                entriesContainer.addView(buildFolderRow(e));
            } else {
                entriesContainer.addView(buildFileRow(e));
            }
            if (i < limit - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(color(R.color.app_divider));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                lp.setMargins(dp(6), 0, 0, 0);
                divider.setLayoutParams(lp);
                entriesContainer.addView(divider);
            }
        }
        if (total > limit) {
            TextView note = new TextView(this);
            note.setText("…还有 " + (total - limit) + " 项未显示（当前最多显示前 " + MAX_RENDER + " 项，避免卡顿）。");
            note.setTextColor(color(R.color.app_text_muted));
            note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            note.setPadding(dp(4), dp(10), dp(4), dp(4));
            entriesContainer.addView(note);
        }
    }

    private View buildFolderRow(final PanEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(11), dp(4), dp(11));
        row.setBackgroundResource(R.drawable.bg_soft_pill);

        TextView icon = new TextView(this);
        icon.setText("📁");
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.leftMargin = dp(4);
        row.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(e.name);
        name.setTextColor(color(R.color.app_text_primary));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView meta = new TextView(this);
        meta.setText("文件夹 · 点按进入");
        meta.setTextColor(color(R.color.app_text_secondary));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        meta.setPadding(0, dp(3), 0, 0);
        texts.addView(meta);
        row.addView(texts);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextColor(color(R.color.app_text_muted));
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        arrow.setPadding(dp(8), 0, dp(8), 0);
        row.addView(arrow);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                enterFolder(e);
            }
        });
        return row;
    }

    private View buildFileRow(final PanEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));

        final CheckBox cb = new CheckBox(this);
        cb.setChecked(selected.contains(e.fid));
        cb.setPadding(dp(2), 0, dp(2), 0);
        cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (isChecked) selected.add(e.fid);
                else selected.remove(e.fid);
                updateSelection();
            }
        });
        row.addView(cb, new LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(e.name);
        name.setTextColor(color(R.color.app_text_primary));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView meta = new TextView(this);
        meta.setText(DownloadUtils.formatBytes(e.size) + (e.isImage() ? " · 图片" : ""));
        meta.setTextColor(color(R.color.app_text_secondary));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        meta.setPadding(0, dp(3), 0, 0);
        texts.addView(meta);
        row.addView(texts);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy) return;
                cb.setChecked(!cb.isChecked());
            }
        });
        return row;
    }

    private void updateSelection() {
        int count = 0;
        StringBuilder names = new StringBuilder();
        for (PanEntry e : currentEntries) {
            if (e.dir || !selected.contains(e.fid)) continue;
            count++;
            if (count <= 3) {
                if (names.length() > 0) names.append("、");
                names.append(e.name);
            }
        }
        if (count == 0) {
            tvSelection.setText("尚未选择文件（可多选）");
        } else {
            tvSelection.setText("已选 " + count + " 项：" + names + (count > 3 ? " 等" : ""));
        }
        btnDownload.setText(count == 0 ? "下载选中文件" : "下载选中文件（" + count + " 项）");
        btnDownload.setEnabled(!busy && count > 0);
    }

    private void downloadSelected() {
        if (busy || share == null) return;
        final List<PanEntry> chosen = new ArrayList<>();
        for (PanEntry e : currentEntries) {
            if (!e.dir && selected.contains(e.fid)) chosen.add(e);
        }
        if (chosen.isEmpty()) {
            setStatus("请先勾选要下载的文件", true);
            return;
        }
        hideKeyboard();
        final PanShare sh = share;
        final String cookie = etCookie.getText().toString().trim();
        busy = true;
        refreshBusyUi();
        setStatus("正在获取直链：0/" + chosen.size() + "…", false);
        io.execute(new Runnable() {
            @Override
            public void run() {
                File dir = new File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS);
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    final String msg = "无法创建下载目录：" + dir.getAbsolutePath();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            busy = false;
                            refreshBusyUi();
                            setStatus(msg, true);
                        }
                    });
                    return;
                }
                DownloadCenter center = DownloadCenter.get();
                center.init(getApplicationContext());
                int ok = 0;
                final StringBuilder failed = new StringBuilder();
                for (int i = 0; i < chosen.size(); i++) {
                    final PanEntry e = chosen.get(i);
                    final int idx = i + 1;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                setStatus("正在获取直链：" + idx + "/" + chosen.size() + " · " + e.name, false);
                            }
                        }
                    });
                    try {
                        PanDownloadTarget t = PanClient.resolveDownload(sh, e, cookie);
                        MultiThreadDownloader.Request req = new MultiThreadDownloader.Request(
                                t.url, dir, e.name, DOWNLOAD_THREADS, t.referer, t.cookie, t.userAgent);
                        if (center.enqueue(req)) {
                            ok++;
                        } else {
                            failed.append("• ").append(e.name).append("：加入下载队列失败\n");
                        }
                    } catch (PanException ex) {
                        failed.append("• ").append(e.name).append("：").append(ex.getMessage()).append("\n");
                    } catch (Exception ex) {
                        failed.append("• ").append(e.name).append("：").append(ex.getMessage()).append("\n");
                    }
                }
                final int okCount = ok;
                final String failText = failed.toString();
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        busy = false;
                        refreshBusyUi();
                        if (okCount > 0) {
                            String tail = failText.isEmpty() ? "" : "\n以下文件未加入：\n" + failText;
                            setStatus("已把 " + okCount + " 个文件加入下载队列" + tail + "\n正在打开下载页…", false);
                            DownloadService.start(PanShareActivity.this);
                            main.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (isFinishing() || isDestroyed()) return;
                                    try {
                                        startActivity(new Intent(PanShareActivity.this, DownloadActivity.class));
                                    } catch (Exception ex) {
                                        Toast.makeText(PanShareActivity.this, "打开下载页失败：" + ex.getMessage(),
                                                Toast.LENGTH_LONG).show();
                                    }
                                }
                            }, 350);
                        } else {
                            setStatus("没有文件加入下载：\n" + failText, true);
                        }
                    }
                });
            }
        });
    }

    private void refreshBusyUi() {
        btnResolve.setEnabled(!busy);
        btnPaste.setEnabled(!busy);
        btnUp.setEnabled(!busy && !crumbs.isEmpty());
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        updateSelection();
    }

    private void setStatus(String text, boolean error) {
        tvStatus.setText(text == null ? "" : text);
        tvStatus.setTextColor(color(error ? R.color.app_danger : R.color.app_text_secondary));
        tvStatus.setVisibility(View.VISIBLE);
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private int color(int res) {
        return ContextCompat.getColor(this, res);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }
}
