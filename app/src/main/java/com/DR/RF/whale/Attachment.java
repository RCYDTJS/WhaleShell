package com.DR.RF.whale;

import android.content.ContentProviderClient;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.provider.OpenableColumns;
import android.util.Log;

import com.DR.RF.filelogic.TextFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * 用户直接发给 AI 的文件（图片 / 文本 / 其它任意类型）。
 *
 * 目的：用户从文件页、其它 App 分享或聊天框里选中文件后，AI 不需要先 list_dir、再 cd 到目录，
 * 打开消息就能拿到文件路径和内容：
 *  - 图片：附在消息里，交给视觉模型（deepseek-flash）直接看；
 *  - 文本：把内容内联进消息（超过 {@link #INLINE_CHARS} 字符时截断）；
 *  - 二进制：只给绝对路径和类型，需要时让 AI 用工具处理。
 */
public final class Attachment {

    public enum Kind { IMAGE, TEXT, BINARY }

    private static final String TAG = "WhaleAttachment";

    /** 文本文件内联进消息的最大字符数（控制请求体大小与 token） */
    public static final int INLINE_CHARS = 40_000;
    /** 从其它 App 分享进来的文件最大字节数 */
    private static final long MAX_IMPORT_BYTES = 200L * 1024 * 1024;
    private static final long MAX_STORED_AGE_MS = 30L * 24 * 60 * 60 * 1000;
    /** 写进会话记录的附件描述上限，避免数据库里塞进整本书 */
    private static final int PAYLOAD_BLOCK_LIMIT = 60_000;

    public final File file;
    public final Kind kind;
    /** 文本文件的内联内容；非文本为 null */
    public final String text;
    public final String charsetName;
    public final boolean truncated;
    /** 从历史记录恢复时保存的附件描述（含文件内容），新附件为 null */
    public final String savedBlock;

    private Attachment(File file, Kind kind, String text, String charsetName,
                       boolean truncated, String savedBlock) {
        this.file = file;
        this.kind = kind;
        this.text = text;
        this.charsetName = charsetName;
        this.truncated = truncated;
        this.savedBlock = savedBlock;
    }

    /** 本地文件 → 附件；文件不存在返回 null */
    public static Attachment fromFile(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        if (ImageAttachment.isImageFile(file)) {
            return new Attachment(file, Kind.IMAGE, null, null, false, null);
        }
        if (file.length() <= TextFile.TOOL_READ_LIMIT && TextFile.isProbablyText(file)) {
            try {
                TextFile.Content content = TextFile.load(file, TextFile.TOOL_READ_LIMIT);
                if (!content.binary) {
                    String body = content.text == null ? "" : content.text;
                    boolean cut = content.truncated || body.length() > INLINE_CHARS;
                    if (body.length() > INLINE_CHARS) {
                        body = body.substring(0, INLINE_CHARS);
                    }
                    return new Attachment(file, Kind.TEXT, body,
                            content.charset == null ? "UTF-8" : content.charset.name(), cut, null);
                }
            } catch (Exception ignored) {
                // 读不出来就按二进制处理，让 AI 自己用工具分析
            }
        }
        return new Attachment(file, Kind.BINARY, null, null, false, null);
    }

    public static Attachment fromPath(String path) {
        if (path == null || path.trim().isEmpty()) {
            return null;
        }
        return fromFile(new File(path.trim()));
    }

    /**
     * 其它 App 通过 content:// 分享过来的文件：复制到应用目录后再用，
     * 避免系统授予的临时读取权限过期后 AI 打不开文件。
     *
     * 各家系统的文件提供方实现差异很大（微信、鸿蒙/卓易通的转发层、SAF 的 DocumentsProvider），
     * 有的只实现了 openFile、有的 openTypedAssetFile 会返回坏掉的管道，所以这里依次尝试
     * 4 种读法，最后再试一次「把 URI 里的真实路径直接读」，尽量别让用户卡在「接收失败」。
     */
    public static Attachment importFromUri(Context context, Uri uri) throws IOException {
        if (uri == null) {
            throw new IOException("没有选择文件");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ("file".equals(scheme)) {
            File direct = new File(uri.getPath() == null ? "" : uri.getPath());
            if (direct.isFile()) {
                return fromFile(direct);
            }
            throw new IOException("文件不存在：" + uri);
        }
        IOException last = null;
        // 个别提供方第一次打开会失败（授权还没同步），隔 200ms 再试一次
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return importContentUri(context, uri);
            } catch (IOException e) {
                last = e;
                Log.w(TAG, "import attempt " + (attempt + 1) + " failed: " + uri, e);
                if (attempt == 0) {
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        if (last == null) {
            last = new IOException("无法读取文件：" + uri);
        }
        throw last;
    }

    private static Attachment importContentUri(Context context, Uri uri) throws IOException {
        File dir = new File(context.getFilesDir(), "whale_files");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建附件目录");
        }
        purgeOldFiles(dir);
        String name = queryDisplayName(context, uri);
        if (name == null || name.trim().isEmpty()) {
            name = "file_" + System.currentTimeMillis();
        }
        name = sanitizeName(name);
        // 每次导入放在单独子目录里，文件名保持原样（避免同名学生时间戳前缀）
        File targetDir = new File(dir, String.valueOf(System.currentTimeMillis()));
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("无法创建附件目录");
        }
        File target = new File(targetDir, name);

        IOException firstError = null;

        // 1) 普通 ContentResolver.openInputStream（大多数 App 走这条）
        try {
            return readViaStream(context, uri, target);
        } catch (Exception e) {
            if (fatalImportError(e)) {
                throw asIOException(e);
            }
            firstError = asIOException(e);
        }

        // 2) 只拿文件描述符：绕开对 AssetFileDescriptor 偏移/长度的处理
        try {
            return readViaDescriptor(context, uri, target);
        } catch (Exception e) {
            if (fatalImportError(e)) {
                throw asIOException(e);
            }
            if (firstError == null) {
                firstError = asIOException(e);
            }
        }

        // 3) 直接问提供方要 fd：有的实现只重写了 openFile，openTypedAssetFile 会返回坏管道
        try {
            return readViaProvider(context, uri, target);
        } catch (Exception e) {
            if (fatalImportError(e)) {
                throw asIOException(e);
            }
            if (firstError == null) {
                firstError = asIOException(e);
            }
        }

        // 4) 兜底：提供方给了 _data 真实路径，并且当前进程读得到
        String realPath = queryDataPath(context, uri);
        if (realPath != null) {
            File direct = new File(realPath);
            if (direct.isFile() && direct.canRead()) {
                try {
                    copyTo(new FileInputStream(direct), target);
                    return finishImport(target);
                } catch (Exception e) {
                    if (fatalImportError(e)) {
                        throw asIOException(e);
                    }
                    if (firstError == null) {
                        firstError = asIOException(e);
                    }
                }
            }
        }

        target.delete();
        throw firstError == null ? new IOException("无法读取文件内容") : firstError;
    }

    // 三种读法分开写，任何一种失败都不影响后面继续试
    private static Attachment readViaStream(Context context, Uri uri, File target) throws IOException {
        InputStream input = context.getContentResolver().openInputStream(uri);
        if (input == null) {
            throw new IOException("无法读取文件内容");
        }
        copyTo(input, target);
        return finishImport(target);
    }

    private static Attachment readViaDescriptor(Context context, Uri uri, File target) throws IOException {
        ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r");
        if (pfd == null) {
            throw new IOException("无法打开文件");
        }
        try {
            copyTo(new ParcelFileDescriptor.AutoCloseInputStream(pfd), target);
        } finally {
            closeQuietly(pfd);
        }
        return finishImport(target);
    }

    private static Attachment readViaProvider(Context context, Uri uri, File target)
            throws IOException, RemoteException {
        ContentProviderClient client = context.getContentResolver().acquireContentProviderClient(uri);
        if (client == null) {
            throw new IOException("无法连接文件提供方");
        }
        ParcelFileDescriptor pfd = null;
        try {
            pfd = client.openFile(uri, "r");
            if (pfd == null) {
                throw new IOException("文件提供方没有返回内容");
            }
            copyTo(new ParcelFileDescriptor.AutoCloseInputStream(pfd), target);
            pfd = null;
        } finally {
            closeQuietly(pfd);
            client.release();
        }
        return finishImport(target);
    }

    private static IOException asIOException(Exception error) {
        if (error instanceof IOException) {
            return (IOException) error;
        }
        String message = error.getMessage();
        return new IOException(message == null ? error.toString() : message, error);
    }

    private static void copyTo(InputStream input, File target) throws IOException {
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_IMPORT_BYTES) {
                    throw new IOException("文件太大（超过 200MB）");
                }
                output.write(buffer, 0, read);
            }
            output.flush();
        } catch (IOException e) {
            target.delete();
            throw e;
        } finally {
            closeQuietly(output);
            closeQuietly(input);
        }
    }

    /** 换一种读法也没用的错误：文件太大、存储空间不足，直接报给用户，不再重试 */
    private static boolean fatalImportError(Exception error) {
        if (!(error instanceof IOException)) {
            return false;
        }
        String message = error.getMessage();
        return message != null && (message.contains("文件太大") || message.contains("存储空间不足")
                || message.contains("ENOSPC"));
    }

    private static Attachment finishImport(File target) throws IOException {
        Attachment attachment = fromFile(target);
        if (attachment == null) {
            target.delete();
            throw new IOException("文件读取失败");
        }
        return attachment;
    }

    private static String sanitizeName(String name) {
        String cleaned = name.replace('/', '_').replace('\\', '_').replace('\u0000', '_').trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "file_" + System.currentTimeMillis();
        }
        // 文件名太长会在写文件时报 ENAMETOOLONG，截断时保留扩展名
        if (cleaned.length() > 120) {
            int dot = cleaned.lastIndexOf('.');
            String ext = dot > 0 && cleaned.length() - dot <= 12 ? cleaned.substring(dot) : "";
            cleaned = cleaned.substring(0, 100) + ext;
        }
        return cleaned;
    }

    /**
     * 接收失败时的中文说明。不同系统的报错差别很大，这里把它翻译成用户能照着做的建议。
     */
    public static String importErrorHint(Throwable error) {
        return importErrorHint(error, null);
    }

    /**
     * @param uriString 来源 URI。鸿蒙原生 App 转发过来的文件是 {@code content://ohos/<包名>/data/storage/el2/...}，
     *                  这类地址只转了路径、没转读权限，换几种读法都读不到，要单独给操作步骤。
     */
    public static String importErrorHint(Throwable error, String uriString) {
        if (isHarmonyShareUri(uriString)) {
            return "这是鸿蒙原生应用（比如微信）分享出来的沙箱文件：卓易通只把路径转给了 Android 应用，"
                    + "没有把读权限一起给过来，所以 WhaleShell 读不到内容，换几种读法也一样。\n"
                    + "可以这样做：\n"
                    + "① 在微信里点开这个文件 → 右上角「…」→「保存到手机」；\n"
                    + "② 打开「卓易通 → 我的 → 文件互传」，点右下角「+」把文件导入；\n"
                    + "③ 回到 WhaleShell，点下面的「重新选择」，在系统文件选择器里选它。";
        }
        if (error == null) {
            return "";
        }
        if (error instanceof SecurityException || error.getCause() instanceof SecurityException) {
            return "没有拿到这个文件的临时读取权限（授权可能已经过期）。"
                    + "请回到原来的 App 再分享一次，或点下面的「重新选择」用文件选择器挑文件。";
        }
        String message = error.getMessage() == null ? "" : error.getMessage();
        if (message.contains("EACCES") || message.contains("EPERM")
                || message.contains("Permission denied")) {
            return "系统没有放行这个文件。它可能在别的 App 的私有目录里（例如微信/QQ 收到的文档、"
                    + "其它 App 的缓存），Android 只允许那个 App 自己读。\n"
                    + "可以先把文件「保存到手机」，或在卓易通里用「文件互传」导入，"
                    + "再从文件管理器长按文件发送给 Whale。";
        }
        if (message.contains("ENOENT") || message.contains("No such file")
                || message.contains("文件不存在")) {
            return "文件已经被移动或删除，找不到原来的位置了。";
        }
        if (message.contains("ENOSPC") || message.contains("No space")) {
            return "手机存储空间不足，文件没能保存下来。";
        }
        if (message.contains("ENAMETOOLONG")) {
            return "文件名太长，系统不接受。请先把文件改个短一点的名字再发送。";
        }
        return "";
    }

    /** 鸿蒙（卓易通）把原生沙箱文件转给 Android 时会用 content://ohos/<包名>/data/storage/el2/... */
    private static boolean isHarmonyShareUri(String uriString) {
        if (uriString == null) {
            return false;
        }
        String lower = uriString.toLowerCase(Locale.ROOT);
        return lower.startsWith("content://ohos/")
                || lower.contains("/data/storage/el2/")
                || lower.contains("content://ohos%2f");
    }

    public boolean isImage() {
        return kind == Kind.IMAGE;
    }

    /** 显示在聊天气泡上的简短标签 */
    public String bubbleLabel() {
        return (isImage() ? "🖼 " : "📎 ") + file.getName();
    }

    /** 附件栏的一行说明：文件名 · 大小 · 类型 */
    public String summary() {
        String size = WhaleTools.humanSize(file.length());
        if (kind == Kind.IMAGE) {
            return file.getName() + " · " + size + " · 图片";
        }
        if (kind == Kind.TEXT) {
            return file.getName() + " · " + size + " · 文本 "
                    + (text == null ? 0 : text.length()) + " 字";
        }
        return file.getName() + " · " + size + " · 文件";
    }

    /**
     * 内联进用户消息的说明。AI 看到这段就知道文件在哪、内容是什么，不需要再切换目录。
     */
    public String promptBlock() {
        StringBuilder sb = new StringBuilder();
        sb.append("[附件] 用户直接把这个文件发给你了，不需要再 list_dir 查找或 cd 到目录。\n");
        sb.append("文件名：").append(file.getName()).append('\n');
        sb.append("路径：").append(file.getAbsolutePath()).append('\n');
        sb.append("大小：").append(WhaleTools.humanSize(file.length())).append('\n');
        File parent = file.getParentFile();
        if (parent != null) {
            sb.append("所在目录：").append(parent.getAbsolutePath()).append('\n');
        }
        if (kind == Kind.IMAGE) {
            sb.append("类型：图片（已随本条消息附上，你可以直接看到画面内容）\n");
        } else if (kind == Kind.TEXT) {
            sb.append("类型：文本（编码 ").append(charsetName == null ? "UTF-8" : charsetName).append("）");
            if (truncated) {
                sb.append("，文件较大只内联了开头 ").append(INLINE_CHARS).append(" 字符");
            }
            sb.append("，内容如下：\n```\n")
                    .append(text == null ? "" : text)
                    .append("\n```");
        } else {
            sb.append("类型：二进制或不支持预览，内容没有内联。");
            sb.append("需要分析时直接按上面的绝对路径调用工具（read_file / run_linux_command 里的 file、xxd、unzip 等），")
                    .append("不要猜测文件内容。\n");
        }
        return sb.toString();
    }

    /** 写进 ChatStore 的 JSON（含内容，历史恢复后 AI 仍能看到文件内容） */
    public JSONObject toPayload() throws Exception {
        JSONObject json = new JSONObject();
        json.put("file", file.getAbsolutePath());
        json.put("name", file.getName());
        json.put("kind", kind.name().toLowerCase(Locale.ROOT));
        String block = promptBlock();
        if (block.length() > PAYLOAD_BLOCK_LIMIT) {
            block = block.substring(0, PAYLOAD_BLOCK_LIMIT) + "\n…（附件内容过长，已截断）";
        }
        json.put("block", block);
        return json;
    }

    /**
     * 历史记录 → 附件。文件已被删除时返回 null；
     * 文件还在时 {@link #savedBlock} 是当时保存的描述，直接用它可以避免重新读一遍大文件。
     */
    public static Attachment fromPayload(String payload) {
        if (payload == null || payload.trim().isEmpty() || payload.startsWith("[")) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(payload);
            String path = json.optString("file", "");
            if (path.isEmpty()) {
                path = json.optString("image", "");
            }
            if (path.isEmpty()) {
                return null;
            }
            File file = new File(path);
            if (!file.isFile()) {
                return null;
            }
            String kindName = json.optString("kind", "");
            Kind kind;
            if ("text".equalsIgnoreCase(kindName)) {
                kind = Kind.TEXT;
            } else if ("binary".equalsIgnoreCase(kindName)) {
                kind = Kind.BINARY;
            } else {
                kind = ImageAttachment.isImageFile(file) ? Kind.IMAGE : Kind.BINARY;
            }
            String block = json.optString("block", "");
            return new Attachment(file, kind, null, null, false,
                    block.isEmpty() ? null : block);
        } catch (Exception e) {
            return null;
        }
    }

    /** 历史记录里只有路径（旧版 {"image": ...} 或文件已删除）时，取出文件名用于显示 */
    public static String payloadName(String payload) {
        if (payload == null || payload.trim().isEmpty() || payload.startsWith("[")) {
            return "";
        }
        try {
            JSONObject json = new JSONObject(payload);
            String name = json.optString("name", "");
            if (!name.isEmpty()) {
                return name;
            }
            String path = json.optString("file", "");
            if (path.isEmpty()) {
                path = json.optString("image", "");
            }
            int slash = path.lastIndexOf('/');
            return slash >= 0 && slash + 1 < path.length() ? path.substring(slash + 1) : path;
        } catch (Exception e) {
            return "";
        }
    }

    private static String queryDisplayName(Context context, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        String path = uri.getLastPathSegment();
        return path == null ? null : path.substring(path.lastIndexOf('/') + 1);
    }

    /** 有些提供方（下载、媒体库、部分系统的文件转发层）会给出真实路径，能直接读就不用走 fd */
    private static String queryDataPath(Context context, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(uri, new String[]{"_data"}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex("_data");
                if (index >= 0) {
                    String path = cursor.getString(index);
                    if (path != null && !path.trim().isEmpty()) {
                        return path;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return null;
    }

    private static void purgeOldFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long deadline = System.currentTimeMillis() - MAX_STORED_AGE_MS;
        for (File file : files) {
            if (file.lastModified() >= deadline) {
                continue;
            }
            if (file.isDirectory()) {
                deleteRecursively(file);
            } else {
                file.delete();
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}
