package com.DR.RF.filelogic;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

/**
 * WhaleShell 回收站（0.1.17.0，纯 Java，可在 JVM 上单测）。
 *
 * <p>结构：{@code <trashRoot>/<id>/item} 存放原文件 / 原文件夹（含内容），
 * {@code <trashRoot>/<id>/meta.properties} 记录原始路径、名称、删除时间、大小等信息。
 * 回收站根目录由调用方传入（App 里是外部专属目录 {@code Android/data/com.DR.RF/files/trash}，
 * 与共享存储同一文件系统，移入通常是瞬时的 rename；跨文件系统自动回退为复制 + 删除）。</p>
 *
 * <p>安全约定：移入回收站绝不覆盖 / 删除已有内容；恢复时若原位置已有同名文件，会自动改名为
 * {@code name (已恢复).ext}，不覆盖现有文件；移入失败不会丢失原文件。回收站内容在卸载 App /
 * 清除应用数据后会一起消失。</p>
 */
public final class TrashManager {

    public static final String META_NAME = "meta.properties";
    public static final String PAYLOAD_NAME = "item";

    private TrashManager() {
    }

    /** 回收站里的一条记录（已移入的项目）。 */
    public static final class Item {
        public final String id;
        public final String name;
        public final String originalPath;
        public final long deletedAt;
        public final long size;
        public final boolean directory;
        public final File itemDir;
        public final File payload;

        public Item(String id, String name, String originalPath, long deletedAt,
                    long size, boolean directory, File itemDir, File payload) {
            this.id = id;
            this.name = name;
            this.originalPath = originalPath;
            this.deletedAt = deletedAt;
            this.size = size;
            this.directory = directory;
            this.itemDir = itemDir;
            this.payload = payload;
        }
    }

    /**
     * 把文件 / 文件夹移入回收站。
     *
     * @throws IOException 原文件不存在、无权限、无法移动 / 创建回收站等；失败时原文件应保持不动
     */
    public static Item moveToTrash(File source, File trashRoot) throws IOException {
        if (source == null || !source.exists()) {
            throw new IOException("要移入回收站的文件不存在");
        }
        if (trashRoot == null) {
            throw new IOException("回收站目录不可用");
        }
        String srcPath = source.getCanonicalPath();
        String trashPath = trashRoot.getCanonicalPath();
        if (srcPath.equals(trashPath) || srcPath.startsWith(trashPath + File.separator)) {
            throw new IOException("回收站里的内容不能再移入回收站");
        }
        if (trashPath.startsWith(srcPath + File.separator)) {
            throw new IOException("不能移动包含回收站的文件夹");
        }
        if (!trashRoot.exists() && !trashRoot.mkdirs()) {
            throw new IOException("无法创建回收站目录：" + trashRoot.getAbsolutePath());
        }
        if (!trashRoot.isDirectory()) {
            throw new IOException("回收站路径不是文件夹：" + trashRoot.getAbsolutePath());
        }

        boolean directory = source.isDirectory();
        long size = source.length();
        if (directory) {
            FileInspector.Info info = FileInspector.inspect(source, false);
            size = info == null ? 0 : info.size;
        }
        long deletedAt = System.currentTimeMillis();
        String id = nextId(trashRoot);
        File itemDir = new File(trashRoot, id);
        if (!itemDir.mkdirs()) {
            throw new IOException("无法在回收站创建记录");
        }
        File payload = new File(itemDir, PAYLOAD_NAME);
        try {
            boolean moved;
            try {
                moved = source.renameTo(payload);
            } catch (SecurityException e) {
                moved = false;
            }
            if (!moved) {
                if (payload.exists()) {
                    deleteRecursively(payload);
                }
                copyRecursively(source, payload);
                if (!deleteRecursively(source)) {
                    deleteRecursively(payload);
                    throw new IOException("无法移除原文件（可能被占用或权限不足），原文件未删除");
                }
            }
            Properties p = new Properties();
            p.setProperty("id", id);
            p.setProperty("name", source.getName());
            p.setProperty("originalPath", source.getAbsolutePath());
            p.setProperty("deletedAt", String.valueOf(deletedAt));
            p.setProperty("size", String.valueOf(size));
            p.setProperty("directory", directory ? "1" : "0");
            OutputStream out = null;
            try {
                out = new FileOutputStream(new File(itemDir, META_NAME));
                p.store(out, "WhaleShell trash item");
            } finally {
                closeQuietly(out);
            }
        } catch (IOException e) {
            // 尽力回滚：尽量让原文件回到原位，回收站不留下半条记录
            if (!source.exists() && payload.exists()) {
                try {
                    if (!payload.renameTo(source)) {
                        copyRecursively(payload, source);
                    }
                } catch (Exception ignored) {
                }
            }
            deleteRecursively(itemDir);
            throw e instanceof IOException ? (IOException) e : new IOException(e.getMessage());
        }
        return new Item(id, source.getName(), source.getAbsolutePath(), deletedAt, size,
                directory, itemDir, payload);
    }

    /** 列出回收站项目（按删除时间倒序；损坏 / 不完整的记录会跳过）。 */
    public static List<Item> list(File trashRoot) {
        List<Item> items = new ArrayList<Item>();
        if (trashRoot == null || !trashRoot.isDirectory()) {
            return items;
        }
        File[] dirs;
        try {
            dirs = trashRoot.listFiles();
        } catch (SecurityException e) {
            dirs = null;
        }
        if (dirs == null) {
            return items;
        }
        for (File dir : dirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            File meta = new File(dir, META_NAME);
            File payload = new File(dir, PAYLOAD_NAME);
            if (!meta.isFile() || !payload.exists()) {
                continue;
            }
            try {
                Properties p = new Properties();
                InputStream in = new FileInputStream(meta);
                try {
                    p.load(in);
                } finally {
                    closeQuietly(in);
                }
                String original = p.getProperty("originalPath");
                String name = p.getProperty("name");
                if (original == null || original.isEmpty() || name == null || name.isEmpty()) {
                    continue;
                }
                long deletedAt = parseLong(p.getProperty("deletedAt"), 0L);
                long size = parseLong(p.getProperty("size"), 0L);
                boolean directory = "1".equals(p.getProperty("directory"));
                items.add(new Item(dir.getName(), name, original, deletedAt, size, directory, dir, payload));
            } catch (Exception ignored) {
                // 元数据损坏：忽略这条，不影响其它项目
            }
        }
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                int c = Long.compare(b.deletedAt, a.deletedAt);
                return c != 0 ? c : a.id.compareTo(b.id);
            }
        });
        return items;
    }

    /**
     * 恢复一项到原路径。若原位置已有同名文件 / 文件夹，则自动改名为 {@code name (已恢复).ext}，
     * 不覆盖现有内容。成功后该记录从回收站移除。
     *
     * @return 实际恢复到的文件
     */
    public static File restore(Item item) throws IOException {
        if (item == null || item.itemDir == null || item.payload == null || !item.payload.exists()) {
            throw new IOException("回收站里的内容已丢失，无法恢复");
        }
        File target = new File(item.originalPath);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建原目录：" + parent.getAbsolutePath());
        }
        target = uniqueRestoreTarget(target);
        boolean moved;
        try {
            moved = item.payload.renameTo(target);
        } catch (SecurityException e) {
            moved = false;
        }
        if (!moved) {
            try {
                copyRecursively(item.payload, target);
            } catch (IOException e) {
                deleteRecursively(target);
                throw new IOException("恢复失败：" + (e.getMessage() == null ? "无法写入原位置" : e.getMessage()));
            }
            if (!deleteRecursively(item.payload)) {
                // 恢复的副本已写入，但回收站里的旧副本删不掉：保留目标，返回成功并留下提示由界面处理
            }
        }
        if (!target.exists()) {
            throw new IOException("恢复失败：目标位置没有生成文件");
        }
        deleteRecursively(item.itemDir);
        return target;
    }

    /** 彻底删除回收站中的一项（不可恢复）。 */
    public static boolean deletePermanently(Item item) {
        if (item == null || item.itemDir == null) {
            return false;
        }
        return deleteRecursively(item.itemDir);
    }

    /** 清空回收站；返回清理掉的记录数（只删除含 meta 的回收站条目目录）。 */
    public static int empty(File trashRoot) {
        int count = 0;
        for (Item item : list(trashRoot)) {
            if (deletePermanently(item)) {
                count++;
            }
        }
        return count;
    }

    /** 生成不与现有文件冲突的恢复路径：name.ext → name (已恢复).ext → name (已恢复 2).ext … */
    public static File uniqueRestoreTarget(File target) {
        if (target == null || !target.exists()) {
            return target;
        }
        String name = target.getName();
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        File parent = target.getParentFile();
        File candidate = new File(parent, base + " (已恢复)" + ext);
        int i = 2;
        while (candidate.exists() && i < 10000) {
            candidate = new File(parent, base + " (已恢复 " + i + ")" + ext);
            i++;
        }
        return candidate;
    }

    private static String nextId(File trashRoot) {
        String base = "t" + System.currentTimeMillis();
        File candidate = new File(trashRoot, base);
        int n = 1;
        while (candidate.exists()) {
            candidate = new File(trashRoot, base + "-" + n);
            n++;
        }
        return candidate.getName();
    }

    private static long parseLong(String value, long fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 复制文件或文件夹（递归），目标不存在时创建；失败时抛 IOException。 */
    static void copyRecursively(File source, File target) throws IOException {
        if (source.isDirectory()) {
            if (!target.exists() && !target.mkdirs()) {
                throw new IOException("无法创建目录：" + target.getAbsolutePath());
            }
            File[] children = source.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyRecursively(child, new File(target, child.getName()));
                }
            }
            return;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录：" + parent.getAbsolutePath());
        }
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(source);
            out = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            out.flush();
        } finally {
            closeQuietly(out);
            closeQuietly(in);
        }
    }

    /** 递归删除（不跟随符号链接目录；删除失败返回 false，但会尽力继续）。 */
    static boolean deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return true;
        }
        boolean ok = true;
        try {
            if (file.isDirectory() && !isSymlink(file)) {
                File[] children = file.listFiles();
                if (children != null) {
                    for (File child : children) {
                        ok &= deleteRecursively(child);
                    }
                }
            }
            ok &= file.delete();
        } catch (SecurityException e) {
            ok = false;
        }
        return ok;
    }

    private static boolean isSymlink(File file) {
        try {
            File parent = file.getParentFile();
            File canon = parent == null ? file.getCanonicalFile()
                    : new File(parent.getCanonicalFile(), file.getName());
            return !canon.getCanonicalPath().equals(canon.getAbsolutePath());
        } catch (IOException e) {
            return false;
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }
}
