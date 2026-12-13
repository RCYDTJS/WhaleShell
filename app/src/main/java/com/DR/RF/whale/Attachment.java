package com.DR.RF.whale;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.DR.RF.filelogic.TextFile;

import org.json.JSONObject;

import java.io.File;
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
     */
    public static Attachment importFromUri(Context context, Uri uri) throws IOException {
        if (uri == null) {
            throw new IOException("没有选择文件");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme();
        if ("file".equals(scheme)) {
            File direct = new File(uri.getPath() == null ? "" : uri.getPath());
            if (direct.isFile()) {
                return fromFile(direct);
            }
            throw new IOException("文件不存在：" + uri);
        }
        File dir = new File(context.getFilesDir(), "whale_files");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建附件目录");
        }
        purgeOldFiles(dir);
        String name = queryDisplayName(context, uri);
        if (name == null || name.trim().isEmpty()) {
            name = "file_" + System.currentTimeMillis();
        }
        name = name.replace('/', '_').replace('\\', '_').replace('\u0000', '_');
        // 每次导入放在单独子目录里，文件名保持原样（避免同名学生时间戳前缀）
        File targetDir = new File(dir, String.valueOf(System.currentTimeMillis()));
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("无法创建附件目录");
        }
        File target = new File(targetDir, name);
        InputStream input = null;
        FileOutputStream output = null;
        try {
            input = context.getContentResolver().openInputStream(uri);
            if (input == null) {
                throw new IOException("无法读取文件内容");
            }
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
        Attachment attachment = fromFile(target);
        if (attachment == null) {
            target.delete();
            throw new IOException("文件读取失败");
        }
        return attachment;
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
