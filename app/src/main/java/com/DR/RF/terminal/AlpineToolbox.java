package com.DR.RF.terminal;

import java.util.ArrayList;
import java.util.List;

/**
 * 「Alpine 工具与镜像源」的纯数据模型：常用命令行工具 → apk 包名 → 安装命令。
 * 实际安装由 AlpineToolboxActivity 通过 AlpineExec 在 proot 内执行 apk add。
 */
public final class AlpineToolbox {

    public static final class Tool {
        public final String id;
        public final String name;
        public final String packages;
        public final String summary;

        Tool(String id, String name, String packages, String summary) {
            this.id = id;
            this.name = name;
            this.packages = packages;
            this.summary = summary;
        }
    }

    private static final Tool[] TOOLS = {
            new Tool("git", "git", "git", "版本管理 / 克隆仓库"),
            new Tool("curl", "curl", "curl", "命令行下载 / 调试接口"),
            new Tool("python3", "Python 3", "python3 py3-pip", "Python 3 解释器 + pip"),
            new Tool("vim", "Vim", "vim", "Vim 编辑器"),
            new Tool("unzip", "unzip", "unzip", "解压 ZIP"),
            new Tool("p7zip", "p7zip (7z)", "p7zip", "7z 压缩 / 解压"),
            new Tool("tmux", "tmux", "tmux", "终端复用 / 保持长任务")
    };

    private AlpineToolbox() {
    }

    public static Tool[] tools() {
        return TOOLS.clone();
    }

    public static String[] ids() {
        String[] result = new String[TOOLS.length];
        for (int i = 0; i < TOOLS.length; i++) {
            result[i] = TOOLS[i].id;
        }
        return result;
    }

    public static Tool byId(String id) {
        if (id == null) {
            return null;
        }
        for (Tool tool : TOOLS) {
            if (tool.id.equals(id.trim())) {
                return tool;
            }
        }
        return null;
    }

    /**
     * 把选中的工具 ID 转成 apk 包名列表（去重、按目录顺序）。
     * 未知 ID 忽略；空列表返回空串。
     */
    public static String packagesFor(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Tool tool : TOOLS) {
            if (ids.contains(tool.id)) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(tool.packages);
            }
        }
        return sb.toString();
    }

    /**
     * 安装选中工具的命令（一条 apk add 同时安装多个包）；没有有效选择返回空串。
     * 例：apk add --no-cache git curl python3 py3-pip
     */
    public static String installCommand(List<String> ids) {
        String packages = packagesFor(ids);
        return packages.isEmpty() ? "" : "apk add --no-cache " + packages;
    }

    public static String allInstallCommand() {
        List<String> all = new ArrayList<>();
        for (Tool tool : TOOLS) {
            all.add(tool.id);
        }
        return installCommand(all);
    }

    /** 刷新软件包索引（换镜像后建议先刷新；apk add 也会自动拉索引）。 */
    public static String updateCommand() {
        return "apk update";
    }

    /** 按名字选中后用于“已安装”提示的粗略检查命令：全部存在才返回 0。 */
    public static String checkCommand(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (Tool tool : TOOLS) {
            if (ids != null && ids.contains(tool.id)) {
                String bin = "python3".equals(tool.id) ? "python3" : ("p7zip".equals(tool.id) ? "7z" : tool.id);
                if (sb.length() > 0) {
                    sb.append(" && ");
                }
                sb.append("command -v ").append(bin).append(" >/dev/null");
            }
        }
        return sb.toString();
    }
}
