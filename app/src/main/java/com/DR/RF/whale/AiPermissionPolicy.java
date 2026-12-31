package com.DR.RF.whale;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * AI 工具权限策略（0.1.22.0）：
 * readonly  只读：只允许查询/读取类工具，写入、下载、安装与命令一律拦截；
 * confirm   写入与命令需确认（默认，推荐）：非只读工具每次执行前弹窗展示将做什么；
 * auto      全部自动：不弹窗（旧行为），仍写操作记录。
 */
public final class AiPermissionPolicy {
    public static final String MODE_READONLY = "readonly";
    public static final String MODE_CONFIRM = "confirm";
    public static final String MODE_AUTO = "auto";

    public enum Decision {ALLOW, CONFIRM, DENY}

    private static final Set<String> READ_ONLY = new HashSet<String>(Arrays.asList(
            "read_file", "list_dir", "list_installed_apps", "fetch_webpage", "list_images",
            "image_info", "get_file_info", "storage_summary", "find_duplicate_files",
            "list_trash", "search_files", "media_info", "get_app_info", "system_status",
            "list_downloads", "parse_pan_share"));

    private AiPermissionPolicy() {
    }

    public static String normalizeMode(String raw) {
        if (MODE_READONLY.equals(raw) || MODE_AUTO.equals(raw)) return raw;
        return MODE_CONFIRM;
    }

    public static String modeLabel(String raw) {
        String mode = normalizeMode(raw);
        if (MODE_READONLY.equals(mode)) return "只读（仅查询，不能改文件或执行命令）";
        if (MODE_AUTO.equals(mode)) return "全部自动（不弹窗；仍写操作记录）";
        return "写入与命令需确认（推荐）";
    }

    public static boolean isReadOnlyTool(String tool) {
        return tool != null && READ_ONLY.contains(tool);
    }

    public static Decision decide(String mode, String tool) {
        String m = normalizeMode(mode);
        if (isReadOnlyTool(tool)) return Decision.ALLOW;
        if (MODE_AUTO.equals(m)) return Decision.ALLOW;
        if (MODE_READONLY.equals(m)) return Decision.DENY;
        return Decision.CONFIRM;
    }

    private static String opt(JSONObject o, String key) {
        if (o == null) return "";
        String v = o.optString(key, "");
        return v == null ? "" : v.trim();
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        s = s.replace("\r", "");
        if (s.length() <= max) return s;
        return s.substring(0, max) + "\n…（内容较长，已截断）";
    }

    /**
     * 给用户看的「将执行什么」。尽量展示具体命令 / 文件路径；未知工具退回参数摘要。
     */
    public static String preview(String tool, String args) {
        JSONObject o = null;
        try {
            o = new JSONObject(args == null || args.trim().isEmpty() ? "{}" : args);
        } catch (Exception ignored) {
        }
        String head;
        if ("run_linux_command".equals(tool)) {
            head = "将执行 Linux 命令：\n" + clip(opt(o, "command"), 1600);
        } else if ("write_file".equals(tool)) {
            head = "将写入文件：\n" + opt(o, "path") + "\n（如已存在会先备份，可撤销）";
        } else if ("edit_file".equals(tool)) {
            head = "将编辑文件：\n" + opt(o, "path") + "\n（会先备份原文件，可撤销）";
        } else if ("create_dir".equals(tool)) {
            head = "将创建文件夹：\n" + opt(o, "path");
        } else if ("delete_file".equals(tool)) {
            head = "将永久删除（不进回收站）：\n" + opt(o, "path") + "\n（仅普通文件且不超过 20MB 时可撤销）";
        } else if ("trash_file".equals(tool)) {
            head = "将移入回收站：\n" + opt(o, "path") + "\n（可在回收站恢复）";
        } else if ("empty_trash".equals(tool)) {
            head = "将清空回收站：\n永久删除回收站里的全部项目，不可恢复。";
        } else if ("delete_trash_item".equals(tool)) {
            head = "将彻底删除回收站项目：\nid=" + opt(o, "id") + "\n（永久删除，不可恢复）";
        } else if ("read_clipboard".equals(tool)) {
            head = "将读取系统剪贴板里的当前文字（可能包含密码、验证码等敏感内容）。";
        } else if ("write_clipboard".equals(tool)) {
            head = "将把文字写入系统剪贴板（会覆盖原剪贴板内容）：\n" + clip(opt(o, "text"), 600);
        } else if ("rename_file".equals(tool)) {
            head = "将重命名：\n" + opt(o, "path") + "\n→ " + opt(o, "new_name");
        } else if ("copy_file".equals(tool)) {
            head = "将复制：\n" + opt(o, "source") + "\n→ " + opt(o, "target");
        } else if ("move_file".equals(tool)) {
            head = "将移动：\n" + opt(o, "source") + "\n→ " + opt(o, "target");
        } else if ("download_url".equals(tool)) {
            head = "将下载到后台队列：\n" + clip(opt(o, "url"), 600);
            String name = opt(o, "filename");
            if (!name.isEmpty()) head += "\n文件名：" + name;
        } else if ("download_pan_file".equals(tool)) {
            head = "将解析并下载网盘分享文件：\n" + clip(opt(o, "link"), 500);
            String path = opt(o, "path");
            if (!path.isEmpty()) head += "\n目标文件：" + path;
        } else if ("compress_files".equals(tool)) {
            head = "将压缩文件：\n" + clip(opt(o, "source"), 400) + "\n→ " + opt(o, "target");
        } else if ("extract_archive".equals(tool)) {
            head = "将解压：\n" + opt(o, "path") + "\n到：" + opt(o, "target");
        } else if ("process_image".equals(tool)) {
            head = "将处理图片：\n" + opt(o, "path") + "\n→ " + opt(o, "target");
        } else if ("set_wallpaper".equals(tool)) {
            head = "将设置系统壁纸：\n" + opt(o, "path");
        } else if ("install_apk".equals(tool)) {
            head = "将打开系统安装页安装 APK：\n" + opt(o, "path");
        } else if ("uninstall_app".equals(tool)) {
            head = "将打开系统卸载确认页：\n" + opt(o, "package");
        } else if ("open_file".equals(tool) || "launch_app".equals(tool) || "open_app_settings".equals(tool)) {
            head = "将打开 / 启动：\n" + clip(opt(o, "path").isEmpty() ? opt(o, "package") : opt(o, "path"), 500);
        } else if ("run_subagent".equals(tool)) {
            head = "将派出子智能体执行子任务：\n" + clip(opt(o, "task"), 1200);
        } else if ("pause_download".equals(tool) || "resume_download".equals(tool) || "cancel_download".equals(tool)) {
            head = "将变更后台下载任务：" + clip(opt(o, "id"), 100);
        } else if ("restore_trash".equals(tool)) {
            head = "将从回收站恢复：\n" + clip(opt(o, "id"), 100);
        } else {
            head = "工具参数：\n" + clip(args == null ? "" : args, 800);
        }
        return "工具：" + tool + "\n" + head;
    }
}
