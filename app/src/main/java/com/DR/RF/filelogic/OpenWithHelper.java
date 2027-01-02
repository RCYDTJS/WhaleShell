package com.DR.RF.filelogic;

import com.DR.RF.ui.LocalizedAlertDialogBuilder;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.text.format.Formatter;
import android.webkit.MimeTypeMap;
import com.DR.RF.ui.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.DR.RF.page.FileEditorActivity;
import com.DR.RF.whale.WhaleActivity;
import com.DR.RF.whale.WhaleTools;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 文件打开方式（0.1.14.0 新增）。
 *
 * 三种方式：
 *  - 直接打开（默认）：文本文件进内置编辑器；其它文件（或超过 2MB 的文本）显示文件信息，
 *    在信息框里可以再选「用其它应用打开」或「Whale 打开」——与原有点击行为一致；
 *  - 用其它应用打开文件：通过 FileProvider 生成 content:// 地址，弹系统选择器交给别的 App；
 *  - Whale 打开：把文件作为附件发给 Whale AI（图片会走视觉模型）。
 *
 * 「点击文件」时用哪种方式由设置页的「点击文件的打开方式」决定，默认直接打开。
 * 长按文件 →「打开方式…」可以临时选一次，不影响默认设置。
 */
public final class OpenWithHelper {

    public static final String MODE_DIRECT = "direct";
    public static final String MODE_OTHER_APP = "other_app";
    public static final String MODE_WHALE = "whale";

    /** 与 OpenWithHelper.MODES 一一对应；设置页与「打开方式」对话框共用 */
    public static final String[] MODES = {MODE_DIRECT, MODE_OTHER_APP, MODE_WHALE};

    private static final String PREFS_NAME = "app_settings";
    private static final String KEY_DEFAULT_OPEN_MODE = "default_open_mode";

    private OpenWithHelper() {
    }

    // ===================== 默认打开方式（设置） =====================

    public static boolean isKnownMode(String mode) {
        return MODE_DIRECT.equals(mode) || MODE_OTHER_APP.equals(mode) || MODE_WHALE.equals(mode);
    }

    public static String getDefaultMode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String mode = prefs.getString(KEY_DEFAULT_OPEN_MODE, MODE_DIRECT);
        return isKnownMode(mode) ? mode : MODE_DIRECT;
    }

    public static void setDefaultMode(Context context, String mode) {
        if (!isKnownMode(mode)) {
            mode = MODE_DIRECT;
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_DEFAULT_OPEN_MODE, mode).apply();
    }

    /** 「打开方式」对话框 / 设置状态里显示的文案（按需求固定这三个名字） */
    public static String label(String mode) {
        if (MODE_OTHER_APP.equals(mode)) {
            return "用其它应用打开文件";
        }
        if (MODE_WHALE.equals(mode)) {
            return "Whale 打开";
        }
        return "直接打开（默认）";
    }

    /** 设置页单选项里附带的一句说明 */
    public static String description(String mode) {
        if (MODE_OTHER_APP.equals(mode)) {
            return "交给手机里能打开它的其它 App（每次弹系统选择器）";
        }
        if (MODE_WHALE.equals(mode)) {
            return "把文件作为附件发给 Whale AI，让它看 / 分析";
        }
        return "文本用内置编辑器；其它文件显示信息，可再用其它应用打开";
    }

    // ===================== 打开动作 =====================

    /** 按指定方式打开一个文件；目录不在这里处理（点击目录仍是进入目录） */
    public static void open(Activity activity, File file, String mode) {
        if (activity == null || file == null) {
            return;
        }
        if (!file.exists()) {
            Toast.makeText(activity, "文件被删除或无法访问", Toast.LENGTH_SHORT).show();
            return;
        }
        if (MODE_OTHER_APP.equals(mode)) {
            openWithOtherApp(activity, file);
        } else if (MODE_WHALE.equals(mode)) {
            openWithWhale(activity, file);
        } else {
            openDirect(activity, file);
        }
    }

    /** 点击文件：用设置里的默认打开方式 */
    public static void openDefault(Activity activity, File file) {
        open(activity, file, getDefaultMode(activity));
    }

    /** 直接打开：文本 → 内置编辑器；其它 → 文件信息（内含其它应用 / Whale 入口） */
    public static void openDirect(Activity activity, File file) {
        if (file == null || !file.exists()) {
            if (activity != null) {
                Toast.makeText(activity, "文件被删除或无法访问", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (file.isFile() && isEditableText(file)) {
            Intent intent = new Intent(activity, FileEditorActivity.class);
            intent.putExtra(FileEditorActivity.EXTRA_PATH, file.getAbsolutePath());
            intent.putExtra(FileEditorActivity.EXTRA_IS_NEW, false);
            activity.startActivity(intent);
        } else {
            showFileInfoDialog(activity, file);
        }
    }

    /** 用其它应用打开：FileProvider → content:// → 系统选择器 */
    public static boolean openWithOtherApp(Activity activity, File file) {
        if (activity == null || file == null || !file.isFile()) {
            return false;
        }
        Intent view = buildViewIntent(activity, file);
        if (view == null) {
            Toast.makeText(activity, "这个位置的文件无法分享给其它应用（不在可分享目录内）",
                    Toast.LENGTH_LONG).show();
            return false;
        }
        try {
            PackageManager pm = activity.getPackageManager();
            if (view.resolveActivity(pm) == null) {
                Toast.makeText(activity, "没有找到可以打开此文件的应用，可以试试「Whale 打开」",
                        Toast.LENGTH_LONG).show();
                return false;
            }
            activity.startActivity(Intent.createChooser(view, "用其它应用打开"));
            return true;
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "没有找到可以打开此文件的应用，可以试试「Whale 打开」",
                    Toast.LENGTH_LONG).show();
            return false;
        } catch (SecurityException e) {
            Toast.makeText(activity, "其它应用没有获得读取权限：" + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            return false;
        }
    }

    /** Whale 打开：把文件作为附件发给 AI（图片走视觉模型） */
    public static void openWithWhale(Activity activity, File file) {
        if (activity == null || file == null) {
            return;
        }
        if (!file.isFile()) {
            Toast.makeText(activity, "Whale 打开只支持文件，不支持文件夹", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(activity, WhaleActivity.class);
        intent.putExtra(WhaleActivity.EXTRA_FILE_PATH, file.getAbsolutePath());
        intent.putExtra(WhaleActivity.EXTRA_PROMPT,
                WhaleTools.isImageName(file.getName()) ? "看看这张图片" : "帮我看看这个文件");
        activity.startActivity(intent);
    }

    /** 长按 →「打开方式…」：临时选一次，不修改默认设置 */
    public static void showOpenWithDialog(final Activity activity, final File file) {
        if (activity == null || file == null) {
            return;
        }
        if (file.isDirectory()) {
            Toast.makeText(activity, "文件夹没有「打开方式」，点击即可进入", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] labels = new String[MODES.length];
        for (int i = 0; i < MODES.length; i++) {
            labels[i] = label(MODES[i]);
        }
        new LocalizedAlertDialogBuilder(activity)
                .setTitle("打开方式：" + file.getName())
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        open(activity, file, MODES[which]);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ===================== 直接打开时显示的文件信息 =====================

    private static void showFileInfoDialog(final Activity activity, final File file) {
        StringBuilder msg = new StringBuilder();
        msg.append("名称：").append(file.getName()).append("\n");
        msg.append("类型：").append(typeLabel(file)).append("\n");
        msg.append("路径：").append(file.getAbsolutePath()).append("\n");
        if (file.isFile()) {
            msg.append("大小：").append(Formatter.formatFileSize(activity, file.length()))
                    .append("（").append(file.length()).append(" 字节）\n");
        }
        msg.append("修改时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(new Date(file.lastModified()))).append("\n\n");
        if (file.isFile() && TextFile.isProbablyText(file) && file.length() > TextFile.EDITOR_LIMIT) {
            msg.append("文本超过 2MB，内置编辑器不直接打开；可以用其它应用打开。");
        } else {
            msg.append("「直接打开」对文本文件用内置编辑器，其它文件显示本信息；\n");
            msg.append("可以继续选择「用其它应用打开」或「Whale 打开」。");
        }

        AlertDialog.Builder builder = new LocalizedAlertDialogBuilder(activity)
                .setTitle("文件信息")
                .setMessage(msg.toString())
                .setNegativeButton("关闭", null);
        if (file.isFile()) {
            builder.setPositiveButton("用其它应用打开", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openWithOtherApp(activity, file);
                }
            });
            builder.setNeutralButton("Whale 打开", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openWithWhale(activity, file);
                }
            });
        }
        builder.show();
    }

    // ===================== FileProvider / MIME =====================

    /**
     * 构造交给其它 App 的 ACTION_VIEW Intent；文件不在 FileProvider 可分享目录内时返回 null。
     * 使用 ${applicationId}.fileprovider，路径配置见 res/xml/file_paths.xml。
     */
    public static Intent buildViewIntent(Context context, File file) {
        if (context == null || file == null || !file.isFile()) {
            return null;
        }
        try {
            Uri uri = FileProvider.getUriForFile(context,
                    context.getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mimeTypeFor(file.getName()));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return intent;
        } catch (IllegalArgumentException e) {
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 按扩展名猜 MIME；先查内置表（保证 md / log / 代码文件等准确），再交给系统 MimeTypeMap */
    public static String mimeTypeFor(String fileName) {
        if (fileName == null) {
            return "*/*";
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String ext = dot >= 0 ? lower.substring(dot + 1) : "";
        String manual = manualMime(ext);
        if (manual != null) {
            return manual;
        }
        if (!ext.isEmpty()) {
            try {
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mime != null && !mime.isEmpty()) {
                    return mime;
                }
            } catch (Exception ignored) {
                // JVM 单元测试 / 系统缺少 MimeTypeMap 时走兜底
            }
        }
        return "*/*";
    }

    private static String manualMime(String ext) {
        switch (ext) {
            case "txt":
            case "log":
            case "conf":
            case "ini":
            case "properties":
            case "csv":
                return "text/plain";
            case "md":
            case "markdown":
                return "text/markdown";
            case "json":
                return "application/json";
            case "xml":
                return "text/xml";
            case "html":
            case "htm":
                return "text/html";
            case "css":
                return "text/css";
            case "js":
                return "application/javascript";
            case "java":
                return "text/x-java-source";
            case "c":
            case "h":
                return "text/x-c";
            case "cpp":
            case "cc":
            case "hpp":
                return "text/x-c++";
            case "py":
                return "text/x-python";
            case "sh":
                return "application/x-sh";
            case "yml":
            case "yaml":
                return "text/yaml";
            case "pdf":
                return "application/pdf";
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            case "bmp":
                return "image/bmp";
            case "svg":
                return "image/svg+xml";
            case "ico":
                return "image/x-icon";
            case "heic":
                return "image/heic";
            case "mp3":
                return "audio/mpeg";
            case "wav":
                return "audio/wav";
            case "flac":
                return "audio/flac";
            case "aac":
                return "audio/aac";
            case "ogg":
                return "audio/ogg";
            case "m4a":
                return "audio/mp4";
            case "mp4":
                return "video/mp4";
            case "mkv":
                return "video/x-matroska";
            case "avi":
                return "video/x-msvideo";
            case "mov":
                return "video/quicktime";
            case "webm":
                return "video/webm";
            case "3gp":
                return "video/3gpp";
            case "zip":
                return "application/zip";
            case "tar":
                return "application/x-tar";
            case "gz":
            case "tgz":
                return "application/gzip";
            case "bz2":
            case "tbz2":
                return "application/x-bzip2";
            case "7z":
                return "application/x-7z-compressed";
            case "rar":
                return "application/vnd.rar";
            case "apk":
                return "application/vnd.android.package-archive";
            case "doc":
                return "application/msword";
            case "docx":
                return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls":
                return "application/vnd.ms-excel";
            case "xlsx":
                return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt":
                return "application/vnd.ms-powerpoint";
            case "pptx":
                return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "epub":
                return "application/epub+zip";
            case "ttf":
                return "font/ttf";
            case "otf":
                return "font/otf";
            case "iso":
                return "application/x-iso9660-image";
            default:
                return null;
        }
    }

    // ===================== 小工具 =====================

    /** 能用内置编辑器直接打开的文本（≤2MB 且判定为文本） */
    public static boolean isEditableText(File file) {
        return file != null && file.isFile()
                && file.length() <= TextFile.EDITOR_LIMIT
                && TextFile.isProbablyText(file);
    }

    /** 给信息框用的人类可读类型 */
    public static String typeLabel(File file) {
        if (file == null) {
            return "未知";
        }
        if (file.isDirectory()) {
            return "文件夹";
        }
        String mime = mimeTypeFor(file.getName());
        if (mime.startsWith("image/")) {
            return "图片";
        }
        if (mime.startsWith("video/")) {
            return "视频";
        }
        if (mime.startsWith("audio/")) {
            return "音频";
        }
        if ("application/pdf".equals(mime)) {
            return "PDF 文档";
        }
        if ("application/zip".equals(mime) || mime.contains("tar") || mime.contains("gzip")
                || mime.contains("bzip2") || mime.contains("compressed") || mime.contains("rar")) {
            return "压缩包";
        }
        if ("application/vnd.android.package-archive".equals(mime)) {
            return "安卓安装包（APK）";
        }
        if (mime.startsWith("text/") || "application/json".equals(mime)
                || "application/javascript".equals(mime) || "application/x-sh".equals(mime)) {
            return "文本";
        }
        if (mime.startsWith("font/")) {
            return "字体";
        }
        return "文件";
    }
}
