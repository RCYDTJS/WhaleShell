package com.DR.RF.filelogic;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 文件列表排序与隐藏文件过滤（0.1.17.0，纯 Java，可在 JVM 上单测）。
 *
 * <p>规则：文件夹永远排在文件前面；同一组内按所选字段排序。未知字段回退为按名称。
 * 名称不区分大小写；类型按扩展名比较（无扩展名排最后）。</p>
 */
public final class FileSort {

    public static final String BY_NAME = "name";
    public static final String BY_SIZE = "size";
    public static final String BY_TIME = "time";
    public static final String BY_TYPE = "type";

    public static final String[] KEYS = {BY_NAME, BY_SIZE, BY_TIME, BY_TYPE};

    private FileSort() {
    }

    public static boolean isValidKey(String key) {
        if (key == null) {
            return false;
        }
        for (String k : KEYS) {
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }

    public static String normalizeKey(String key) {
        return isValidKey(key) ? key : BY_NAME;
    }

    /** 以 '.' 开头的名称视为隐藏文件 / 文件夹（Android / Linux 习惯）。 */
    public static boolean isHiddenName(String name) {
        return name != null && name.startsWith(".");
    }

    /** 返回过滤隐藏项后的新列表（showHidden=true 时保留全部，但仍是新列表）。 */
    public static List<File> filterHidden(List<File> source, boolean showHidden) {
        List<File> out = new ArrayList<File>();
        if (source == null) {
            return out;
        }
        for (File file : source) {
            if (file == null) {
                continue;
            }
            if (!showHidden && isHiddenName(file.getName())) {
                continue;
            }
            out.add(file);
        }
        return out;
    }

    /**
     * 排序（不修改入参）。文件夹始终在前，文件在后；组内按字段比较。
     *
     * @param sortKey   name / size / time / type
     * @param ascending true 升序，false 降序
     */
    public static List<File> sorted(List<File> source, String sortKey, final boolean ascending) {
        List<File> out = new ArrayList<File>();
        if (source != null) {
            out.addAll(source);
        }
        final String key = normalizeKey(sortKey);
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                boolean aDir = a.isDirectory();
                boolean bDir = b.isDirectory();
                if (aDir != bDir) {
                    return aDir ? -1 : 1;
                }
                int cmp = 0;
                if (aDir) {
                    // 文件夹之间固定按名称升序，便于快速定位
                    cmp = compareName(a, b);
                } else if (BY_SIZE.equals(key)) {
                    cmp = Long.compare(a.length(), b.length());
                } else if (BY_TIME.equals(key)) {
                    cmp = Long.compare(a.lastModified(), b.lastModified());
                } else if (BY_TYPE.equals(key)) {
                    String ea = extension(a.getName());
                    String eb = extension(b.getName());
                    if (ea.isEmpty() != eb.isEmpty()) {
                        cmp = ea.isEmpty() ? 1 : -1;
                    } else {
                        cmp = ea.compareTo(eb);
                    }
                } else {
                    cmp = compareName(a, b);
                }
                if (cmp != 0) {
                    return ascending ? cmp : -cmp;
                }
                return compareName(a, b);
            }
        });
        return out;
    }

    private static int compareName(File a, File b) {
        int cmp = a.getName().compareToIgnoreCase(b.getName());
        if (cmp == 0) {
            cmp = a.getName().compareTo(b.getName());
        }
        return cmp;
    }

    /** 小写扩展名（不含点）；没有扩展名返回空串。 */
    public static String extension(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot >= name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
