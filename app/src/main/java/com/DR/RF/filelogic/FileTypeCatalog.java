package com.DR.RF.filelogic;

import java.io.File;
import java.util.Locale;

/**
 * 0.1.22.0 文件类型目录：纯 Java、无 Android 依赖，列表图标与单元测试共用。
 *
 * <p>旧版把 Markdown、txt、JSON 和 Java/Python 源码全部当作「文档」，
 * 新版拆成：文档 / Markdown / 文本 / 代码 / 未知文件，各自使用不同图标与配色。</p>
 */
public final class FileTypeCatalog {
    public static final int FOLDER = 0;
    public static final int DOCUMENT = 1;
    public static final int IMAGE = 2;
    public static final int ARCHIVE = 3;
    public static final int APK = 4;
    public static final int AUDIO = 5;
    public static final int VIDEO = 6;
    public static final int MARKDOWN = 7;
    public static final int TEXT = 8;
    public static final int CODE = 9;
    public static final int UNKNOWN = 10;

    private FileTypeCatalog() {
    }

    public static int kindOf(File file) {
        if (file == null) return UNKNOWN;
        if (file.isDirectory()) return FOLDER;
        return kindOfName(file.getName());
    }

    /** 只看文件名（不访问文件系统），方便列表绑定与单测。 */
    public static int kindOfName(String name) {
        if (name == null) return UNKNOWN;
        String lower = name.toLowerCase(Locale.ROOT);
        int slash = Math.max(lower.lastIndexOf('/'), lower.lastIndexOf('\\'));
        if (slash >= 0) lower = lower.substring(slash + 1);
        int dot = lower.lastIndexOf('.');
        if (dot < 0 || dot == lower.length() - 1) return UNKNOWN;
        String ext = lower.substring(dot + 1);
        switch (ext) {
            case "md": case "markdown": case "mdown": case "mkd": case "mkdn":
                return MARKDOWN;
            case "txt": case "log": case "csv": case "tsv": case "json": case "xml":
            case "yml": case "yaml": case "ini": case "conf": case "cfg": case "toml":
            case "properties": case "srt": case "lrc": case "asc": case "nfo":
                return TEXT;
            case "java": case "kt": case "kts": case "py": case "js": case "mjs":
            case "cjs": case "ts": case "tsx": case "jsx": case "html": case "htm":
            case "css": case "scss": case "less": case "sh": case "bash": case "zsh":
            case "c": case "cc": case "cpp": case "cxx": case "h": case "hpp":
            case "go": case "rs": case "rb": case "php": case "swift": case "dart":
            case "lua": case "sql": case "vue": case "gradle": case "groovy": case "asm":
            case "s": case "r": case "pl": case "m": case "mm":
                return CODE;
            case "pdf": case "doc": case "docx": case "xls": case "xlsx": case "ppt":
            case "pptx": case "rtf": case "odt": case "ods": case "odp": case "epub":
            case "wps": case "pages": case "numbers": case "key":
                return DOCUMENT;
            case "png": case "jpg": case "jpeg": case "gif": case "webp": case "bmp":
            case "svg": case "heic": case "heif": case "ico": case "tif": case "tiff":
            case "avif": case "raw": case "psd":
                return IMAGE;
            case "zip": case "rar": case "7z": case "tar": case "gz": case "bz2":
            case "xz": case "tgz": case "tbz2": case "zst": case "lz4": case "iso":
            case "jar": case "war": case "aar":
                return ARCHIVE;
            case "apk": case "apks": case "xapk": case "aab": case "apex":
                return APK;
            case "mp3": case "wav": case "flac": case "aac": case "ogg": case "m4a":
            case "amr": case "wma": case "opus": case "mid": case "midi": case "ape":
                return AUDIO;
            case "mp4": case "mkv": case "avi": case "mov": case "webm": case "3gp":
            case "flv": case "m4v": case "wmv": case "mpg": case "mpeg":
            case "rmvb": case "ogv": case "m2ts":
                return VIDEO;
            default:
                return UNKNOWN;
        }
    }
}
