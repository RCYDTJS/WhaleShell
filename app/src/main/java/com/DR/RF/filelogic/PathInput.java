package com.DR.RF.filelogic;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * 解析「输入路径访问文件夹」里用户填写的路径（纯 Java，可在 JVM 上单测）。
 *
 * <p>支持：</p>
 * <ul>
 *   <li>绝对路径：{@code /storage/emulated/0/Download}；</li>
 *   <li>{@code ~} / {@code ~/Download}：手机存储根目录（由调用方传入 homeDir，通常是
 *       {@code Environment.getExternalStorageDirectory()}）；</li>
 *   <li>相对路径：按 baseDir（当前所在目录）解析，如 {@code ../Pictures}、{@code Download/a}；</li>
 *   <li>常见别名：{@code /sdcard}、{@code /mnt/sdcard}、{@code /storage/self/primary}
 *       会映射到 homeDir，方便从其它 App / 教程里复制路径；</li>
 *   <li>{@code file://} 地址（会解码 %20 等转义）；</li>
 *   <li>两端成对的引号、反斜杠分隔符（Windows 习惯写法）。</li>
 * </ul>
 *
 * <p>安全性：结果统一 canonicalize，{@code ..} 会被正确折叠；本类只做路径解析/校验，
 * 不会创建、删除或修改任何文件。</p>
 */
public final class PathInput {

    private PathInput() {
    }

    public enum Error {
        /** 解析成功 */
        NONE,
        /** 输入为空 */
        EMPTY,
        /** 输入的是网址 / content:// 等，不是文件夹路径 */
        UNSUPPORTED_SCHEME,
        /** 路径写法无效 */
        INVALID,
        /** 路径不存在 */
        NOT_FOUND,
        /** 要打开的路径是一个文件，不是文件夹（仅 resolveDirectory 会返回） */
        NOT_DIRECTORY,
        /** 没有权限读取该文件夹（listFiles 返回 null） */
        NO_PERMISSION
    }

    /** 路径解析结果：成功时 file 非空；失败时 error != NONE 且 message 可直接展示给用户。 */
    public static final class Resolution {
        public final File file;
        public final Error error;
        public final String message;

        private Resolution(File file, Error error, String message) {
            this.file = file;
            this.error = error;
            this.message = message;
        }

        public boolean isOk() {
            return error == Error.NONE;
        }
    }

    /** 浏览定位结果：directory 是要进入的文件夹；若用户输入的是一个文件，则为它所在的文件夹。 */
    public static final class BrowseResult {
        public final File target;
        public final File directory;
        public final Error error;
        public final String message;

        private BrowseResult(File target, File directory, Error error, String message) {
            this.target = target;
            this.directory = directory;
            this.error = error;
            this.message = message;
        }

        public boolean isOk() {
            return error == Error.NONE;
        }

        /** 用户输入的是文件路径（会定位到它所在文件夹），而不是文件夹本身。 */
        public boolean isFileTarget() {
            return isOk() && target != null && target.isFile();
        }
    }

    /**
     * 只做路径语法解析与展开，不检查存在性。下载页「保存到文件夹」用它
     * （文件夹不存在时可以自动新建）。
     */
    public static Resolution resolve(String raw, File baseDir, File homeDir) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return new Resolution(null, Error.EMPTY, "请输入文件夹路径");
        }
        value = stripQuotes(value).trim();
        if (value.isEmpty()) {
            return new Resolution(null, Error.EMPTY, "请输入文件夹路径");
        }
        if (value.indexOf('\0') >= 0) {
            return new Resolution(null, Error.INVALID, "路径中包含无效字符");
        }
        value = value.replace('\\', '/');

        // Windows 盘符绝对路径（在电脑上跑单元测试时出现）：直接当作绝对路径
        boolean windowsDrive = value.length() >= 3
                && Character.isLetter(value.charAt(0))
                && value.charAt(1) == ':'
                && value.charAt(2) == '/';

        // file:// 或 file:/ 地址：按 URI 解码成文件路径
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("file:")) {
            try {
                URI uri = new URI(value.replace(" ", "%20"));
                File fromUri = new File(uri);
                return new Resolution(canonical(fromUri), Error.NONE, null);
            } catch (URISyntaxException | IllegalArgumentException e) {
                return new Resolution(null, Error.INVALID, "file:// 地址格式不正确，请直接填写文件夹路径");
            }
        }
        // 其它带协议头的地址（http://、https://、content://、ftp://…）
        int schemeSep = value.indexOf("://");
        if (!windowsDrive && (schemeSep > 0 || lower.startsWith("content:") || lower.startsWith("http:") || lower.startsWith("https:"))) {
            return new Resolution(null, Error.UNSUPPORTED_SCHEME,
                    "这里只能输入文件夹路径，不能输入网址。\n请直接填写 /storage/emulated/0/… 或 ~/Download 这样的路径。");
        }

        // 引号可能在去掉首尾空白后才出现，如  "~/Download"
        String homePath = homeDir == null ? null : homeDir.getAbsolutePath().replace('\\', '/');
        File resolved;
        if (value.equals("~")) {
            if (homeDir == null) {
                return new Resolution(null, Error.INVALID, "无法确定内部存储根目录，请填写完整路径");
            }
            resolved = new File(homeDir.getAbsolutePath());
        } else if (value.startsWith("~/")) {
            if (homeDir == null) {
                return new Resolution(null, Error.INVALID, "无法确定内部存储根目录，请填写完整路径");
            }
            resolved = new File(homeDir, value.substring(2));
        } else if (value.startsWith("~")) {
            return new Resolution(null, Error.INVALID, "不支持 ~用户名 写法；~ 表示手机内部存储根目录");
        } else if (homePath != null && matchAlias(value, "/sdcard") != null) {
            resolved = new File(homeDir, matchAlias(value, "/sdcard"));
        } else if (homePath != null && matchAlias(value, "/mnt/sdcard") != null) {
            resolved = new File(homeDir, matchAlias(value, "/mnt/sdcard"));
        } else if (homePath != null && matchAlias(value, "/storage/self/primary") != null) {
            resolved = new File(homeDir, matchAlias(value, "/storage/self/primary"));
        } else if (value.startsWith("/") || windowsDrive) {
            resolved = new File(value);
        } else {
            File base = baseDir != null ? baseDir : homeDir;
            if (base == null) {
                return new Resolution(null, Error.INVALID, "请输入完整路径（例如 /storage/emulated/0/Download）");
            }
            resolved = new File(base, value);
        }
        return new Resolution(canonical(resolved), Error.NONE, null);
    }

    /**
     * 浏览定位：解析路径并检查存在/可读。若目标是一个文件，则返回它所在的文件夹（并标记 isFileTarget）。
     * 这是文件页「点击路径输入访问」使用的入口。
     */
    public static BrowseResult resolveForBrowse(String raw, File baseDir, File homeDir) {
        Resolution r = resolve(raw, baseDir, homeDir);
        if (!r.isOk()) {
            return new BrowseResult(null, null, r.error, r.message);
        }
        File target = r.file;
        if (!target.exists()) {
            return new BrowseResult(target, null, Error.NOT_FOUND,
                    "找不到这个位置：\n" + target.getAbsolutePath());
        }
        File dir;
        if (target.isDirectory()) {
            dir = target;
        } else if (target.isFile()) {
            dir = target.getParentFile();
            if (dir == null) {
                return new BrowseResult(target, null, Error.NOT_FOUND,
                        "找不到这个文件所在的文件夹：\n" + target.getAbsolutePath());
            }
        } else {
            return new BrowseResult(target, null, Error.NOT_FOUND,
                    "找不到这个位置：\n" + target.getAbsolutePath());
        }
        if (dir.listFiles() == null) {
            return new BrowseResult(target, dir, Error.NO_PERMISSION,
                    "没有权限读取这个文件夹：\n" + dir.getAbsolutePath()
                            + "\n请确认已授予「所有文件访问权限」；Android/data 等目录需要单独授权。");
        }
        return new BrowseResult(target, dir, Error.NONE, null);
    }

    /**
     * 仅接受文件夹：用于「保存到文件夹」这类必须落到目录的场景。
     * 不存在 / 是文件 / 无权限分别返回对应错误。
     */
    public static BrowseResult resolveDirectory(String raw, File baseDir, File homeDir) {
        Resolution r = resolve(raw, baseDir, homeDir);
        if (!r.isOk()) {
            return new BrowseResult(null, null, r.error, r.message);
        }
        File target = r.file;
        if (!target.exists()) {
            return new BrowseResult(target, null, Error.NOT_FOUND,
                    "找不到这个文件夹：\n" + target.getAbsolutePath());
        }
        if (!target.isDirectory()) {
            return new BrowseResult(target, null, Error.NOT_DIRECTORY,
                    "这是一个文件，不是文件夹：\n" + target.getAbsolutePath());
        }
        if (target.listFiles() == null) {
            return new BrowseResult(target, target, Error.NO_PERMISSION,
                    "没有权限读取这个文件夹：\n" + target.getAbsolutePath()
                            + "\n请确认已授予「所有文件访问权限」；Android/data 等目录需要单独授权。");
        }
        return new BrowseResult(target, target, Error.NONE, null);
    }

    /** 若 value 恰好是 alias 或以 alias + "/" 开头，返回去掉别名的相对部分（可能是空串）；否则返回 null。 */
    private static String matchAlias(String value, String alias) {
        if (value.equals(alias)) {
            return "";
        }
        if (value.startsWith(alias + "/")) {
            return value.substring(alias.length() + 1);
        }
        return null;
    }

    private static String stripQuotes(String value) {
        String v = value.trim();
        while (v.length() >= 2) {
            char first = v.charAt(0);
            char last = v.charAt(v.length() - 1);
            boolean paired = (first == '"' && last == '"')
                    || (first == '\'' && last == '\'')
                    || (first == '\u201C' && last == '\u201D')
                    || (first == '\u2018' && last == '\u2019');
            if (!paired) {
                break;
            }
            v = v.substring(1, v.length() - 1).trim();
        }
        return v;
    }

    private static File canonical(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            return file.getAbsoluteFile();
        }
    }
}
