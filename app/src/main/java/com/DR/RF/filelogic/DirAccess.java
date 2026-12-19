package com.DR.RF.filelogic;

import java.io.File;

/**
 * 目录访问兼容工具（纯 Java，可在 JVM 上单测）。
 *
 * <p>背景：部分系统（鸿蒙 / 卓易通等）上，普通 File API 能列出
 * {@code /Android/data} 这一层，却读不到它下面的子目录；而应用自己的包目录有时又只能通过
 * 「零宽字符 α」的写法（{@code Android/\u200Bdata}）读取。0.1.16.0 的路径输入在输入时会尝试零宽写法，
 * 但点击文件夹、返回上级仍只认普通路径，于是出现「输路径能进、点文件夹进不去、进得去出不来」。</p>
 *
 * <p>本类把「找一个实际可读的目录」「出不来时找最近的可用上级」统一起来：</p>
 * <ol>
 *   <li>先试传进来的路径本身；</li>
 *   <li>如果它带零宽字符，再试去掉零宽字符的普通写法；</li>
 *   <li>若开启了「零宽字符 α」，再试在 {@code Android/data}、{@code Android/obb} 中插入零宽字符的写法。</li>
 * </ol>
 * 哪个先满足「是目录且 listFiles() 非 null」就用哪个。搜索祖先时一层层往上，跳过不可读的目录，
 * 直到找到可读的目录或到达指定边界（通常是内部存储根目录）。
 */
public final class DirAccess {

    public static final char ZERO_WIDTH = '\u200B';

    private DirAccess() {
    }

    /** 去掉路径中所有零宽字符（U+200B），得到用户可读 / 可复制的普通路径。 */
    public static String logicalPath(File dir) {
        if (dir == null) {
            return "";
        }
        return dir.getAbsolutePath().replace(String.valueOf(ZERO_WIDTH), "");
    }

    public static String logicalPath(String path) {
        return path == null ? "" : path.replace(String.valueOf(ZERO_WIDTH), "");
    }

    /**
     * 在路径的 Android/data、Android/obb 中插入零宽字符。已经是零宽写法或没有可插入位置时原样返回。
     */
    public static File withZeroWidth(File dir) {
        if (dir == null) {
            return null;
        }
        String path = nativePath(dir);
        String transformed = insertZeroWidth(path);
        return transformed.equals(path) ? dir : new File(transformed);
    }

    /** 字符串版：把 Android/data → Android/​data（U+200B）、Android/obb → Android/​obb。 */
    public static String insertZeroWidth(String path) {
        if (path == null) {
            return null;
        }
        // 统一用 '/' 匹配（Windows 单测里路径可能是反斜杠）；返回值保持 '/' 写法，便于跨平台断言。
        String value = path.replace('\\', '/');
        if (value.contains("Android/data")) {
            value = value.replace("Android/data", "Android/" + ZERO_WIDTH + "data");
        }
        if (value.contains("Android/obb")) {
            value = value.replace("Android/obb", "Android/" + ZERO_WIDTH + "obb");
        }
        return value;
    }

    /** 去掉零宽字符，得到普通路径；没有零宽字符时原样返回。 */
    public static File withoutZeroWidth(File dir) {
        if (dir == null) {
            return null;
        }
        String path = nativePath(dir);
        String normalized = logicalPath(path);
        return normalized.equals(path) ? dir : new File(normalized);
    }

    /**
     * 返回一个实际可读的目录：优先 candidate 本身；其次去掉零宽字符的写法；最后（开启零宽字符 α 时）
     * 插入零宽字符的写法。都不可读返回 null（不会创建任何文件 / 目录）。
     */
    public static File resolveReadableDirectory(File candidate, boolean zeroWidthEnabled) {
        if (candidate == null) {
            return null;
        }
        if (isReadableDirectory(candidate)) {
            return candidate;
        }
        File normalized = withoutZeroWidth(candidate);
        if (!rawSame(normalized, candidate) && isReadableDirectory(normalized)) {
            return normalized;
        }
        if (zeroWidthEnabled) {
            File zw = withZeroWidth(candidate);
            if (!rawSame(zw, candidate) && isReadableDirectory(zw)) {
                return zw;
            }
        }
        return null;
    }

    /**
     * 从 start 开始往上找最近的可读目录（包括 start 本身；每一层都会尝试普通 / 去零宽 / 零宽写法）。
     * 到达 stopAt（含）仍未找到则停止；stopAt 可为 null（一直找到文件系统根）。找不到返回 null。
     */
    public static File nearestReadableAncestor(File start, boolean zeroWidthEnabled, File stopAt) {
        File current = start;
        int guard = 0;
        while (current != null && guard++ < 128) {
            File readable = resolveReadableDirectory(current, zeroWidthEnabled);
            if (readable != null) {
                return readable;
            }
            if (stopAt != null && samePath(current, stopAt)) {
                break;
            }
            current = current.getParentFile();
        }
        return null;
    }

    /** 是目录且 listFiles() 非 null（listFiles 为 null 说明被系统权限限制）。 */
    public static boolean isReadableDirectory(File dir) {
        return dir != null && dir.isDirectory() && dir.listFiles() != null;
    }

    /** 判断两个路径是否指向同一个字符串路径（忽略零宽字符与分隔符差异）。 */
    public static boolean samePath(File a, File b) {
        if (a == null || b == null) {
            return a == b;
        }
        return logicalPath(nativePath(a)).equals(logicalPath(nativePath(b)));
    }

    /** 不做零宽字符归一的严格路径比较（用于判断「换了另一种写法」）。 */
    private static boolean rawSame(File a, File b) {
        if (a == null || b == null) {
            return a == b;
        }
        return nativePath(a).equals(nativePath(b));
    }

    /** 用当前平台的分隔符表示路径：Android 上是 '/'，Windows（跑单测）上是 '\\'。 */
    private static String nativePath(File file) {
        return file.getAbsolutePath().replace('/', File.separatorChar).replace('\\', File.separatorChar);
    }

    private static String nativePath(String path) {
        return path.replace('/', File.separatorChar).replace('\\', File.separatorChar);
    }
}
