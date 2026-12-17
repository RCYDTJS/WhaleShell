package com.DR.RF.terminal;

import java.util.ArrayList;
import java.util.List;

/**
 * 危险命令检查：识别会清空根目录 / 手机存储 / App 数据 / home 目录的递归删除命令。
 *
 * 背景：在鸿蒙（卓易通）等 proot 不可用的环境里，终端会自动回退到系统 Shell
 * （/system/bin/sh），它和 App 用同一个进程身份运行，而本 App 又申请了
 * 「所有文件访问权限」——一条 `rm -rf /*` 就能删掉手机共享存储甚至 App 自己的数据，
 * 导致 App 之后再难启动。Alpine（proot）模式下 `rm -rf /*` 同样会清空整个 Alpine 系统。
 *
 * 这里只做「识别与提醒」，不做拦截（是否执行由调用方决定）：
 *  - 终端里输入的命令：调用 {@link #check(String, boolean)}，命中后弹确认框；
 *  - AI 的 run_linux_command 工具：命中后直接拒绝执行（AI 不能替用户确认）。
 *
 * 纯 Java，无 Android 依赖，方便单元测试。
 */
public final class DangerGuard {

    /** 一条被判定为危险的命令说明。 */
    public static final class Risk {
        /** 简短原因，例如「递归删除根目录 /」 */
        public final String title;
        /** 给用户看的后果说明 */
        public final String detail;

        Risk(String title, String detail) {
            this.title = title;
            this.detail = detail;
        }
    }

    private DangerGuard() {
    }

    /**
     * 检查一条命令（可以是 ; && || 连接的复合命令）。
     *
     * @param command     要检查的命令原文
     * @param systemShell true 表示当前是系统 Shell（App 权限、能读写手机存储），
     *                    false 表示 Alpine（proot）/ 其他受限环境
     * @return 命中危险规则时返回说明；没有命中返回 null
     */
    public static Risk check(String command, boolean systemShell) {
        if (command == null) {
            return null;
        }
        String trimmed = command.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        // 不解析引号里的分隔符：宁可多确认一次，也不要漏掉藏在复合命令里的 rm
        String[] segments = trimmed.split("[;&|\\n]+");
        for (String raw : segments) {
            Risk risk = checkSegment(raw.trim(), systemShell);
            if (risk != null) {
                return risk;
            }
        }
        return null;
    }

    private static Risk checkSegment(String segment, boolean systemShell) {
        if (segment.isEmpty()) {
            return null;
        }
        List<String> tokens = tokenize(segment);
        if (tokens.isEmpty()) {
            return null;
        }
        int i = 0;
        // 跳过 sudo / busybox / command / env / 变量赋值前缀
        while (i < tokens.size()) {
            String t = tokens.get(i);
            if ("sudo".equals(t) || "busybox".equals(t) || "command".equals(t)) {
                i++;
                continue;
            }
            if ("env".equals(t)) {
                i++;
                while (i < tokens.size() && tokens.get(i).contains("=")) {
                    i++;
                }
                continue;
            }
            if (i == 0 && t.contains("=") && !t.startsWith("-")) {
                i++;
                continue;
            }
            break;
        }
        if (i >= tokens.size()) {
            return null;
        }
        if (!"rm".equals(basename(tokens.get(i)))) {
            return null;
        }

        boolean recursive = false;
        boolean endOfOptions = false;
        List<String> targets = new ArrayList<>();
        for (int k = i + 1; k < tokens.size(); k++) {
            String t = tokens.get(k);
            if (!endOfOptions && "--".equals(t)) {
                endOfOptions = true;
                continue;
            }
            if (!endOfOptions && t.startsWith("--")) {
                if ("--recursive".equals(t)) {
                    recursive = true;
                }
                continue;
            }
            if (!endOfOptions && t.startsWith("-") && t.length() > 1) {
                String flags = t.substring(1);
                if (flags.indexOf('r') >= 0 || flags.indexOf('R') >= 0) {
                    recursive = true;
                }
                continue;
            }
            targets.add(t);
        }
        if (!recursive) {
            return null; // 普通 rm（不递归）由用户自己判断，不打扰
        }
        for (String target : targets) {
            Boolean[] kinds = classify(target);
            if (kinds == null) {
                continue;
            }
            return buildRisk(target, kinds[0], kinds[1], kinds[2], kinds[3], kinds[4], systemShell);
        }
        return null;
    }

    /**
     * 判定删除目标的危险类型：{ root, home, storage, wildcard, appData }，都不命中返回 null。
     */
    private static Boolean[] classify(String rawTarget) {
        String target = normalize(rawTarget);
        if (target.isEmpty()) {
            return null;
        }
        boolean root = "/".equals(target) || "/*".equals(target) || "//".equals(target);
        boolean home = "~".equals(target) || "~/*".equals(target)
                || "$HOME".equals(target) || "$HOME/*".equals(target)
                || "${HOME}".equals(target) || "${HOME}/*".equals(target)
                || "/home".equals(target) || "/home/*".equals(target);
        boolean storage = "/sdcard".equals(target) || "/sdcard/*".equals(target)
                || "/storage".equals(target) || "/storage/*".equals(target)
                || "/storage/emulated".equals(target) || "/storage/emulated/*".equals(target)
                || "/storage/emulated/0".equals(target) || "/storage/emulated/0/*".equals(target)
                || "/mnt/sdcard".equals(target) || "/mnt/sdcard/*".equals(target)
                || "/data/media".equals(target) || "/data/media/*".equals(target)
                || "/data/media/0".equals(target) || "/data/media/0/*".equals(target);
        boolean wildcard = "*".equals(target) || "./*".equals(target)
                || "../*".equals(target) || ".\\*".equals(target);
        boolean appData = "/data".equals(target) || "/data/*".equals(target)
                || target.startsWith("/data/data/")
                || target.startsWith("/data/user/0/")
                || target.startsWith("/data/app/");
        if (!root && !home && !storage && !wildcard && !appData) {
            return null;
        }
        return new Boolean[]{root, home, storage, wildcard, appData};
    }

    private static Risk buildRisk(String target, boolean root, boolean home, boolean storage,
                                  boolean wildcard, boolean appData, boolean systemShell) {
        if (root) {
            String detail = systemShell
                    ? "在系统 Shell 模式下 / 是 Android 的根目录，而 WhaleShell 拥有「所有文件访问权限」："
                    + "这条命令会递归删除手机共享存储里的文件（照片、下载、文档等）和 App 自己的数据，"
                    + "App 可能因此无法再启动。"
                    : "这条命令会清空 Alpine 的根文件系统，终端和 AI 的内置 Linux 会变得不可用，"
                    + "需要重新解压（终端设置 → 清除 Alpine 文件系统）。";
            return new Risk("递归删除根目录 /", detail);
        }
        if (storage) {
            return new Risk("递归删除手机存储",
                    "这条命令会递归删除手机共享存储里的内容（" + target + "），照片、下载、文档等删除后通常无法恢复。");
        }
        if (appData) {
            return new Risk("递归删除 App 数据目录",
                    "这条命令会递归删除 App 自己的数据目录（" + target + "）：设置、聊天记录、终端 home、"
                            + "内置 Linux 等都会被清空，App 可能无法再启动。");
        }
        if (home) {
            String detail = systemShell
                    ? "这条命令会递归删除终端主目录里的全部文件（" + target + "），删除后无法恢复。"
                    : "这条命令会递归删除 Alpine 的 /home 目录里的全部文件（" + target + "），删除后无法恢复。";
            return new Risk("清空 home 目录", detail);
        }
        // wildcard
        return new Risk("删除当前目录下所有内容",
                "这条命令会递归删除当前目录下的全部文件（" + target + "）。"
                        + "确认当前目录不是 / 或 /home 再继续；在系统 Shell 下当前目录可能是手机存储。");
    }

    private static String normalize(String target) {
        String t = target.trim();
        if (t.length() > 1) {
            while (t.length() > 1 && t.endsWith("/")) {
                t = t.substring(0, t.length() - 1);
            }
        }
        return t;
    }

    private static String basename(String token) {
        int slash = token.lastIndexOf('/');
        return slash >= 0 ? token.substring(slash + 1) : token;
    }

    /** 简易分词：去掉引号，按空白切分；转义字符原样保留。 */
    static List<String> tokenize(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else {
                    cur.append(c);
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (Character.isWhitespace(c)) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }
}
