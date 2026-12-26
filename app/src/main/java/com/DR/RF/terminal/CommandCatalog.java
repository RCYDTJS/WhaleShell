package com.DR.RF.terminal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Linux 终端命令目录（纯 Java，不依赖 Android，方便单元测试）。
 *
 * <p>收录常用命令和少量危险命令，供「命令查询」页面搜索、查看用法并填入终端。
 * 每条命令都带中文说明、可直接执行的示例、使用提示（重点说明 Alpine 与系统 Shell
 * 的可用性差异）和额外搜索词。</p>
 *
 * <p>环境约定（与 WhaleShell 终端实际实现一致）：</p>
 * <ul>
 *   <li>Alpine（proot）：自带 busybox 与 apk；当前目录 /home 是终端自己的 home
 *       （App 私有目录 files/Linux/home，不是手机共享存储；卸载或清除 App 数据会一起删除）；
 *       默认把手机共享存储 /storage/emulated/0 读写挂载到 /mnt/sdcard（/sdcard、
 *       /storage/emulated/0、/storage/self/primary 在 Alpine 内是指向它的软链接）；
 *       终端设置里还可选「只读挂载」（Landlock 禁止写入）或「关闭挂载」（涉及存储的命令
 *       自动改走系统 Shell）；默认以 root 运行。</li>
 *   <li>系统 Shell（/system/bin/sh，Android 自带 toybox）：可以直接访问 /sdcard；
 *       以 App 的普通用户身份运行，没有 apk，也不能提权；命令和参数随 Android
 *       版本/机型不同而有差异。</li>
 * </ul>
 *
 * <p>搜索规则：空白分隔的多个关键字必须全部命中（AND）；匹配命令名、分类、说明、
 * 示例、提示和搜索词，忽略大小写；排序优先级为「命令名完全相等 &gt; 命令名前缀 &gt;
 * 命令名包含 &gt; 其它（保持原顺序）」。</p>
 */
public final class CommandCatalog {

    /** 一条命令的完整信息。 */
    public static final class Command {
        /** 命令名，如 "ls"、"rm -rf"（在目录中唯一） */
        public final String name;
        /** 分类，如 "文件与目录" */
        public final String category;
        /** 中文一句话说明 */
        public final String summary;
        /** 可直接执行的示例，不含占位符或中文 */
        public final String example;
        /** 用法 / Alpine 与系统 Shell 可用性 / 危险提示，可为 ""，本目录中均非空 */
        public final String note;
        /** 额外搜索词（中文别名、英文别名等） */
        public final String[] keywords;

        public Command(String name, String category, String summary, String example,
                       String note, String[] keywords) {
            this.name = name == null ? "" : name;
            this.category = category == null ? "" : category;
            this.summary = summary == null ? "" : summary;
            this.example = example == null ? "" : example;
            this.note = note == null ? "" : note;
            this.keywords = keywords == null ? new String[0] : keywords.clone();
        }
    }

    private static final String FILE = "文件与目录";
    private static final String TEXT = "文本处理";
    private static final String SEARCH = "搜索与查找";
    private static final String ARCHIVE = "压缩与解压";
    private static final String PERM = "权限与用户";
    private static final String NET = "网络";
    private static final String PROC = "进程与系统";
    private static final String DISK = "磁盘与存储";
    private static final String PKG = "包管理";
    private static final String DANGER = "危险命令";

    /** 危险命令分类名（供界面给危险命令打红色标签）。 */
    public static final String CATEGORY_DANGER = DANGER;

    /** 固定分类顺序（与界面 chips 顺序一致）。 */
    private static final List<String> CATEGORIES = Collections.unmodifiableList(Arrays.asList(
            FILE, TEXT, SEARCH, ARCHIVE, PERM, NET, PROC, DISK, PKG, DANGER));

    private static final List<Command> ALL = Collections.unmodifiableList(buildAll());

    private CommandCatalog() {
    }

    /** 返回全部命令（新 List，修改它不影响目录本身）。 */
    public static List<Command> all() {
        return new ArrayList<>(ALL);
    }

    /** 返回固定顺序的分类列表：["文件与目录", "文本处理", ...]。 */
    public static List<String> categories() {
        return new ArrayList<>(CATEGORIES);
    }

    /**
     * 按关键字搜索命令。
     *
     * <p>query 先 trim；为空返回全部命令。多个关键字用空白分隔，必须全部命中
     * （AND）。匹配范围：命令名、分类、说明、示例、提示、搜索词，忽略大小写。
     * 排序：命令名完全相等 &gt; 命令名前缀 &gt; 命令名包含 &gt; 其它（保持原顺序）。
     * 返回新 List。</p>
     */
    public static List<Command> search(String query) {
        List<Command> result = new ArrayList<>();
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            result.addAll(ALL);
            return result;
        }
        String lowerQuery = trimmed.toLowerCase(Locale.ROOT);
        String[] terms = lowerQuery.split("\\s+");
        for (Command command : ALL) {
            if (matchesAll(command, terms)) {
                result.add(command);
            }
        }
        // Collections.sort 是稳定排序，同一优先级内保持目录原顺序
        Collections.sort(result, new Comparator<Command>() {
            @Override
            public int compare(Command a, Command b) {
                return Integer.compare(rank(a, lowerQuery), rank(b, lowerQuery));
            }
        });
        return result;
    }

    private static boolean matchesAll(Command command, String[] terms) {
        for (String term : terms) {
            if (term.isEmpty()) {
                continue;
            }
            if (!matches(command, term)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(Command command, String term) {
        if (containsIgnoreCase(command.name, term)
                || containsIgnoreCase(command.category, term)
                || containsIgnoreCase(command.summary, term)
                || containsIgnoreCase(command.example, term)
                || containsIgnoreCase(command.note, term)) {
            return true;
        }
        for (String keyword : command.keywords) {
            if (containsIgnoreCase(keyword, term)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsIgnoreCase(String text, String lowerTerm) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerTerm);
    }

    /** 0=命令名完全相等，1=命令名前缀，2=命令名包含，3=其它。 */
    private static int rank(Command command, String lowerQuery) {
        String name = command.name.toLowerCase(Locale.ROOT);
        if (name.equals(lowerQuery)) {
            return 0;
        }
        if (name.startsWith(lowerQuery)) {
            return 1;
        }
        if (name.contains(lowerQuery)) {
            return 2;
        }
        return 3;
    }

    private static void add(List<Command> out, String name, String category, String summary,
                            String example, String note, String... keywords) {
        // keywords 的第一项始终是命令名本身（去重），保证「按命令名/别名搜索」都能命中
        List<String> allKeywords = new ArrayList<>();
        allKeywords.add(name);
        if (keywords != null) {
            for (String keyword : keywords) {
                if (keyword != null && !keyword.trim().isEmpty() && !allKeywords.contains(keyword)) {
                    allKeywords.add(keyword);
                }
            }
        }
        out.add(new Command(name, category, summary, example, note,
                allKeywords.toArray(new String[0])));
    }

    private static List<Command> buildAll() {
        List<Command> list = new ArrayList<>();

        // ==================== 文件与目录 ====================
        add(list, "ls", FILE,
                "列出目录内容",
                "ls -la",
                "Alpine 与系统 Shell 都有（系统 Shell 是 Android 自带的 toybox 版本，参数比 GNU 少）；"
                        + "默认列出当前目录，Alpine 的当前目录是 /home，系统 Shell 的当前目录是终端 home。"
                        + "`ls -la /sdcard/Download` 在 Alpine（默认读写/只读挂载时自动映射到 /mnt/sdcard）"
                        + "与系统 Shell 里都能查看手机存储；关闭挂载后涉及存储的命令会自动改用系统 Shell。",
                "列出", "列表", "目录", "文件", "查看目录", "list", "dir");
        add(list, "cd", FILE,
                "切换当前目录",
                "cd /sdcard/Download",
                "cd 是 shell 内置命令，两种环境都支持。默认读写/只读挂载时，在 Alpine 里 "
                        + "`cd /sdcard/Download` 会进入 /mnt/sdcard/Download（/storage/emulated/0 同样能进）；"
                        + "关闭挂载后，涉及手机存储的 cd 会自动改用系统 Shell。Alpine 的 /home 是终端自己的目录，"
                        + "也可 `cd /home`、`cd ..` 或 `cd 子目录名`。不带参数时回到 home，`cd -` 返回上一个目录。",
                "切换目录", "进入目录", "进入", "目录", "change directory", "跳转");
        add(list, "pwd", FILE,
                "显示当前所在目录",
                "pwd",
                "shell 内置命令，两种环境都有。Alpine 里在终端 home 时显示 /home（映射到 App 内部的 Linux/home）；"
                        + "进入手机存储后会显示 /mnt/sdcard（如 `cd /sdcard` 后是 /mnt/sdcard）；"
                        + "系统 Shell 里显示真实路径（App 内部 home 的完整路径，或 /storage/emulated/0/...）。",
                "当前目录", "路径", "位置", "所在目录", "print working directory");
        add(list, "cp", FILE,
                "复制文件或目录",
                "cp notes.txt notes.bak",
                "先有 notes.txt（可先 `touch notes.txt` 或 `echo hello > notes.txt`）；"
                        + "`cp -r docs docs_bak` 递归复制目录；两种环境都有（系统 Shell 是 toybox 版，参数较少）。"
                        + "默认读写/只读挂载的 Alpine 里可以直接复制 `/sdcard/Download`（实际是 /mnt/sdcard）下的文件；"
                        + "关闭挂载时涉及存储的命令会自动改走系统 Shell。",
                "复制", "拷贝", "备份", "副本", "copy", "文件");
        add(list, "mv", FILE,
                "移动或重命名文件/目录",
                "mv notes.bak notes_old.txt",
                "同一分区内移动很快；目标已存在会被直接覆盖，先确认；两种环境都有。"
                        + "把文件移到手机存储（如 `mv notes.txt /sdcard/Download/`）在默认读写挂载的 Alpine 与系统 Shell 里都可执行；"
                        + "只读挂载下 Alpine 的写入会被 Landlock 拒绝（可改走系统 Shell 或切回读写），关闭挂载时涉及存储的命令会自动改用系统 Shell。",
                "移动", "重命名", "改名", "剪切", "move", "rename");
        add(list, "rm", FILE,
                "删除文件",
                "rm notes.txt",
                "删除后一般无法恢复，先确认文件名；`rm -r 目录` 递归删目录（危险，见 rm -rf）；"
                        + "删除 /、/home、/sdcard、~ 等会被 WhaleShell 的危险命令确认拦截，但普通路径不会拦截，仍要自己小心。"
                        + "两种环境通常都有。",
                "删除", "删除文件", "移除", "删掉", "remove", "delete", "删");
        add(list, "rmdir", FILE,
                "删除空目录",
                "rmdir empty_dir",
                "只能删空目录（可先 `mkdir empty_dir` 建一个试手）；目录非空会报错，需改用 `rm -r 目录`；"
                        + "两种环境通常都有。",
                "删除目录", "空目录", "移除目录", "remove directory", "rmdir");
        add(list, "mkdir", FILE,
                "创建目录（文件夹）",
                "mkdir -p demo/docs",
                "`-p` 自动创建上级目录，目录已存在也不报错；示例在当前目录创建 demo/docs，两种环境都可用"
                        + "（Alpine 当前目录是 /home，系统 Shell 当前目录是终端 home）；"
                        + "在系统 Shell 里也可以 `mkdir -p /sdcard/Download/demo` 建到手机存储。",
                "创建目录", "新建文件夹", "新建目录", "文件夹", "make directory", "新建");
        add(list, "touch", FILE,
                "创建空文件或更新修改时间",
                "touch notes.txt",
                "文件不存在则创建空文件；已存在只更新修改时间，不覆盖原有内容；两种环境都有。",
                "新建文件", "创建文件", "空文件", "时间戳", "create file", "新建");
        add(list, "ln", FILE,
                "创建链接（软链接/硬链接）",
                "ln -s notes.txt notes_link.txt",
                "`-s` 创建软链接（类似快捷方式），先有 notes.txt；Alpine 一般可用；"
                        + "系统 Shell 里对 /sdcard 等共享存储创建链接可能失败，失败时直接用 cp 复制即可。"
                        + "删除链接用 `rm notes_link.txt`，不会删掉原文件。",
                "链接", "软链接", "快捷方式", "符号链接", "symlink", "link");
        add(list, "stat", FILE,
                "查看文件详细信息",
                "stat notes.txt",
                "显示大小、权限、修改时间等；两种环境通常都有（系统 Shell 为 toybox 版，输出格式略有不同）；"
                        + "Alpine 里可看 /home 下文件，系统 Shell 里可看 /sdcard 下文件。",
                "文件信息", "属性", "大小", "修改时间", "详情", "file info");
        add(list, "file", FILE,
                "判断文件类型",
                "file notes.txt",
                "内置 Alpine 默认没有 file，需先 `apk add file`；系统 Shell 视 Android 版本（部分机型没有）；"
                        + "判断文本文件也可以直接 `cat`，或回 WhaleShell 文件页打开查看。",
                "文件类型", "类型", "二进制", "文本", "判断类型", "file type");
        add(list, "tree", FILE,
                "树状显示目录结构",
                "tree /home",
                "内置 Alpine 的 busybox 自带 tree，可直接用；系统 Shell 一般没有；"
                        + "若提示找不到可 `apk add tree`。目录很大时输出很长，可加 `-L 2` 只看两层（如 `tree -L 2 /home`）。",
                "目录树", "树状", "结构", "文件夹", "目录结构", "tree");
        add(list, "basename", FILE,
                "取路径中的文件名部分",
                "basename /home/docs/readme.txt",
                "输出 readme.txt；常用于脚本里从完整路径提取文件名；两种环境通常都有（系统 Shell 的 toybox 也支持）；"
                        + "路径不存在也能计算，不会去检查文件。",
                "文件名", "提取文件名", "路径", "脚本", "path");
        add(list, "dirname", FILE,
                "取路径中的目录部分",
                "dirname /home/docs/readme.txt",
                "输出 /home/docs；常与 basename 配合处理路径；两种环境通常都有；路径不存在也能计算。",
                "目录名", "提取目录", "路径", "脚本", "path");

        // ==================== 文本处理 ====================
        add(list, "cat", TEXT,
                "显示文件全部内容",
                "cat notes.txt",
                "先有 notes.txt；文件较大时内容会刷屏，建议改用 `less notes.txt` 或 `head -n 20 notes.txt`；"
                        + "`cat -n notes.txt` 可显示行号；两种环境都有。",
                "查看文件", "内容", "显示", "打印", "查看文本", "view");
        add(list, "less", TEXT,
                "分页查看文件内容",
                "less notes.txt",
                "空格翻页、方向键滚动、按 q 退出；先有 notes.txt；内置 Alpine 自带 busybox 版 less；"
                        + "系统 Shell 一般没有 less，可改用 `more` 或 `head`/`tail`；"
                        + "less 是交互式程序，需终端处于交互式 shell（默认「自动」模式一般可用，「逐条命令」模式下可能无法运行）。",
                "分页", "查看文件", "阅读", "翻页", "pager", "查看文本");
        add(list, "more", TEXT,
                "分页查看文件内容（简易版）",
                "more notes.txt",
                "空格翻页、按 q 退出，功能比 less 简单；先有 notes.txt；"
                        + "系统 Shell 通常有，Alpine 也有；文件很大时比 cat 安全。",
                "分页", "查看文件", "翻页", "阅读", "pager");
        add(list, "head", TEXT,
                "查看文件开头几行",
                "head -n 20 notes.txt",
                "`-n 20` 表示显示前 20 行（默认 10 行）；先有 notes.txt；常用来快速看日志/配置开头；两种环境都有。",
                "开头", "前几行", "头部", "查看", "日志", "前20行");
        add(list, "tail", TEXT,
                "查看文件末尾几行",
                "tail -n 20 notes.txt",
                "`-n 20` 显示最后 20 行；先有 notes.txt；`tail -f 日志文件` 可实时跟踪新内容（按 Ctrl+C 结束）；"
                        + "两种环境通常都有（系统 Shell 的 toybox 版可能不支持 -f）。",
                "末尾", "最后几行", "日志", "跟踪", "实时", "follow");
        add(list, "wc", TEXT,
                "统计行数/单词数/字节数",
                "wc -l notes.txt",
                "`-l` 统计行数、`-w` 单词数、`-c` 字节数，不带参数三个都显示；先有 notes.txt；"
                        + "常配合管道，如 `ls | wc -l` 统计文件个数；两种环境都有。",
                "统计", "行数", "字数", "计数", "多少行", "count");
        add(list, "sort", TEXT,
                "对文本行排序",
                "sort notes.txt",
                "默认按字典序；`-r` 倒序、`-n` 按数字大小排序、`-u` 去重；先有 notes.txt；"
                        + "只输出到屏幕，要写回文件用 `sort notes.txt -o sorted.txt`；两种环境通常都有。",
                "排序", "排列", "去重", "顺序", "order", "文本");
        add(list, "uniq", TEXT,
                "去掉相邻的重复行",
                "sort notes.txt | uniq",
                "只去掉相邻的重复行，所以通常先 sort 再 uniq；先有 notes.txt；`uniq -c` 会统计每行出现次数；"
                        + "两种环境通常都有。",
                "去重", "重复", "唯一", "统计次数", "unique");
        add(list, "cut", TEXT,
                "按列截取文本",
                "cut -d, -f1 data.csv",
                "`-d,` 表示用逗号分隔、`-f1` 取第 1 列；先有 `data.csv`（可用 `printf 'a,b\\n' > data.csv` 创建）；"
                        + "两种环境通常都有（toybox 版参数可能较少）。",
                "截取", "列", "字段", "分割", "csv", "提取");
        add(list, "tr", TEXT,
                "替换或删除字符",
                "echo hello | tr 'a-z' 'A-Z'",
                "示例把 hello 转成 HELLO；tr 只从标准输入读数据，读文件可写 `tr 'a-z' 'A-Z' < notes.txt`；"
                        + "常配合管道使用；两种环境通常都有。",
                "替换", "转换", "大小写", "字符", "translate", "转换字符");
        add(list, "sed", TEXT,
                "流式文本替换/行处理",
                "sed 's/old/new/g' notes.txt",
                "示例把 notes.txt 每行里的 old 换成 new 并输出到屏幕（不改原文件）；先有 notes.txt；"
                        + "加 `-i` 才直接改写文件（建议先 cp 备份）；内置 Alpine 的 busybox sed 支持常见用法；"
                        + "系统 Shell 的 toybox sed 参数较少。",
                "替换", "编辑", "文本", "正则", "流编辑", "replace", "修改文本");
        add(list, "awk", TEXT,
                "按列处理文本",
                "awk '{print $1}' data.csv",
                "`$1` 表示第一列，默认按空白分隔；先有 data.csv；`-F,` 指定逗号分隔，如 `awk -F, '{print $1}' data.csv`；"
                        + "内置 Alpine 的 busybox 自带 awk；系统 Shell 一般没有 awk（可先 `which awk` 确认）。",
                "列处理", "提取列", "文本", "脚本", "字段", "处理文本");
        add(list, "diff", TEXT,
                "比较两个文件的差异",
                "diff notes.txt notes.bak",
                "逐行比较并显示不同之处；先准备两个文件，如 `cp notes.txt notes.bak` 后修改其中一个再比较；"
                        + "两种环境通常都有（toybox 版参数较少）。",
                "比较", "差异", "对比", "不同", "compare", "文件对比");
        add(list, "tee", TEXT,
                "同时输出到屏幕和文件",
                "echo \"hello\" | tee notes.txt",
                "把 hello 同时显示在屏幕上并写入 notes.txt（覆盖原内容）；`tee -a notes.txt` 追加；"
                        + "常配合管道记录命令输出；两种环境通常都有。",
                "保存", "输出", "写入", "记录", "管道", "重定向");
        add(list, "echo", TEXT,
                "输出文本或变量",
                "echo \"Hello WhaleShell\"",
                "shell 内置命令，两种环境都有；`echo \"文字\" >> notes.txt` 追加到文件，`echo $HOME` 查看变量；"
                        + "配合 `>` 或 `>>` 是写文本文件最简单的办法。",
                "输出", "打印", "显示", "文本", "变量", "print");
        add(list, "printf", TEXT,
                "格式化输出文本",
                "printf \"%s\\n\" \"hello\"",
                "按格式输出，比 echo 更可控（不会把 -n 等当成选项）；`printf \"%s\\n\" a b c` 会每个参数输出一行；"
                        + "写脚本时常用；两种环境都有。",
                "格式化", "输出", "打印", "format", "print");

        // ==================== 搜索与查找 ====================
        add(list, "find", SEARCH,
                "递归查找文件或目录",
                "find . -name \"*.txt\"",
                "示例在当前目录查找 .txt 文件（Alpine 当前目录是 /home，系统 Shell 当前目录是终端 home）；"
                        + "`-type f` 只找文件、`-type d` 只找目录、`-iname` 忽略大小写；"
                        + "系统 Shell 里搜手机存储可写 `find /sdcard -name \"*.txt\"`；两种环境通常都有（系统 Shell 为 toybox 版）。",
                "查找", "搜索", "找文件", "文件名", "递归", "文件", "搜索文件");
        add(list, "grep", SEARCH,
                "在文件内容中搜索文本",
                "grep -rn \"hello\" .",
                "`-r` 递归目录、`-n` 显示行号、`-i` 忽略大小写；示例在当前目录所有文件里找 hello；"
                        + "只搜一个文件可写 `grep 'hello' notes.txt`；Alpine 与系统 Shell 通常都有（系统 Shell 是 toybox 版，功能较少）。",
                "搜索内容", "查找文本", "过滤", "匹配", "文本搜索", "search", "关键词");
        add(list, "which", SEARCH,
                "查找命令所在路径",
                "which ls",
                "显示命令在 PATH 里的位置；查不到说明当前环境没装这个命令（例如系统 Shell 里 `which apk` 没有结果）；"
                        + "两种环境通常都有（toybox 也有 which），也可用 `which curl git` 一次查多个。",
                "命令位置", "路径", "查找命令", "可执行", "有没有", "在哪");
        add(list, "whereis", SEARCH,
                "查找命令/手册的位置",
                "whereis ls",
                "内置 Alpine 与系统 Shell 通常都没有 whereis；查命令位置用 `which ls` 更可靠，查文件用 find；"
                        + "如果提示 not found 属正常现象，换用 which 即可。",
                "命令位置", "手册", "帮助", "查找命令", "路径", "在哪");
        add(list, "locate", SEARCH,
                "按文件名快速查找（需索引库）",
                "locate notes.txt",
                "locate 依赖提前建立的文件索引数据库（updatedb），内置 Alpine 与系统 Shell 都没有预装；"
                        + "日常找文件请用 `find`，或回 WhaleShell 文件页使用「搜索文件」（后台搜索、可停止、支持当前目录/整个存储）。",
                "快速查找", "索引", "数据库", "文件名", "搜索", "找文件");
        add(list, "xargs", SEARCH,
                "把输入拼接成命令参数",
                "find . -name \"*.tmp\" | xargs rm -f",
                "把前一个命令的输出逐行作为参数传给后面的命令；示例删除当前目录下所有 .tmp 文件，"
                        + "执行前先用 `find . -name \"*.tmp\"` 确认要删的文件；文件名含空格时用 "
                        + "`find . -name \"*.tmp\" -print0 | xargs -0 rm -f`；两种环境通常都有。",
                "批量", "参数", "管道", "批量处理", "组合", "批量删除");

        // ==================== 压缩与解压 ====================
        add(list, "tar", ARCHIVE,
                "打包/解包 tar 归档（支持 gzip/bzip2）",
                "tar -czf backup.tar.gz docs",
                "先有 docs 目录（可先 `mkdir -p docs && touch docs/readme.txt`）；`-c` 创建、`-z` 用 gzip 压缩、"
                        + "`-f` 指定归档文件名；解压用 `tar -xzf backup.tar.gz`，查看内容用 `tar -tzf backup.tar.gz`；"
                        + ".tar.bz2 用 `-xjf` 解压；内置 Alpine 自带 busybox tar；系统 Shell 的 toybox tar 也支持常见用法，"
                        + "但 tar.bz2 建议在 Alpine 里处理。WhaleShell 文件页长按文件夹也可直接压缩。",
                "打包", "压缩", "解压", "归档", "备份", "tar.gz", "tgz", "archive");
        add(list, "gzip", ARCHIVE,
                "压缩单个文件为 .gz",
                "gzip notes.txt",
                "生成 notes.txt.gz，默认会删除原文件（想保留可先 `cp notes.txt notes.bak`）；`gzip -d notes.txt.gz` 解压；"
                        + "内置 Alpine 与系统 Shell 通常都有；要打包整个文件夹请用 tar，不要直接 gzip 目录。",
                "压缩", "gz", "压缩文件", "减小体积", "compress", "压缩单个文件");
        add(list, "gunzip", ARCHIVE,
                "解压 .gz 文件",
                "gunzip notes.txt.gz",
                "把 notes.txt.gz 还原成 notes.txt，默认会删除 .gz 文件（想保留可先 cp 备份）；等价于 `gzip -d`；"
                        + "内置 Alpine 与系统 Shell 通常都有。",
                "解压", "gz", "还原", "解压缩", "decompress", "解压文件");
        add(list, "zip", ARCHIVE,
                "创建 ZIP 压缩包",
                "zip -r backup.zip docs",
                "`-r` 递归压缩目录；先有 docs 目录；内置 Alpine 默认没有 zip，需先 `apk add zip`（需联网）；"
                        + "系统 Shell 一般没有 zip。WhaleShell 文件页长按文件夹也能直接压缩为 zip，不需要命令。",
                "压缩", "打包", "zip", "压缩包", "归档", "备份");
        add(list, "unzip", ARCHIVE,
                "解压 ZIP 压缩包",
                "unzip backup.zip",
                "先有 backup.zip；默认解压到当前目录，`-d 目标目录` 指定位置，`-l backup.zip` 只查看内容；"
                        + "内置 Alpine 自带 busybox 版 unzip，可解压常见 zip；若提示找不到或参数不支持，可 `apk add unzip`；"
                        + "系统 Shell 一般没有 unzip。WhaleShell 文件页长按压缩包可解压并选择目标目录。",
                "解压", "zip", "解压缩", "压缩包", "解包", "extract");
        add(list, "bzip2", ARCHIVE,
                "bzip2 压缩单个文件",
                "bzip2 notes.txt",
                "生成 notes.txt.bz2，默认删除原文件；`-d` 解压或直接用 bunzip2；"
                        + "内置 Alpine 与系统 Shell 通常都有；压缩率比 gzip 高但更慢。",
                "压缩", "bz2", "bzip2", "压缩文件", "压缩单个文件");
        add(list, "bunzip2", ARCHIVE,
                "解压 .bz2 文件",
                "bunzip2 notes.txt.bz2",
                "还原成 notes.txt，默认删除 .bz2 文件；等价于 `bzip2 -d`；内置 Alpine 与系统 Shell 通常都有；"
                        + "如果是 .tar.bz2 请用 `tar -xjf 文件名.tar.bz2` 解压。",
                "解压", "bz2", "解压缩", "还原", "bzip2");
        add(list, "xz", ARCHIVE,
                "xz 压缩（压缩率高）",
                "xz notes.txt",
                "生成 notes.txt.xz；内置 Alpine 自带 unxz/xzcat 可解压 .xz，但没有 xz 压缩命令，要压缩需先 `apk add xz`；"
                        + "系统 Shell 一般没有 xz；WhaleShell 的压缩/解压界面暂不支持 xz，需要时用命令行。",
                "压缩", "xz", "高压缩", "压缩率", "压缩文件");
        add(list, "unxz", ARCHIVE,
                "解压 .xz 文件",
                "unxz notes.txt.xz",
                "还原成 notes.txt，默认删除 .xz 文件；等价于 `xz -d`；内置 Alpine 自带 busybox 的 unxz，可直接用；"
                        + "系统 Shell 一般没有；.tar.xz 可先 unxz 得到 .tar 再 `tar -xf`。",
                "解压", "xz", "解压缩", "还原", "解压文件");
        add(list, "zcat", ARCHIVE,
                "不解压直接查看 .gz 内容",
                "zcat app.log.gz",
                "把 .gz 内容直接输出到屏幕，常配合 grep：`zcat app.log.gz | grep 'error'`；"
                        + "内置 Alpine 与系统 Shell 通常都有；先有 app.log.gz（可先 `gzip app.log`）。",
                "查看", "gz", "解压", "日志", "内容", "压缩文件");

        // ==================== 权限与用户 ====================
        add(list, "chmod", PERM,
                "修改文件或目录权限",
                "chmod +x run.sh",
                "`+x` 添加执行权限；常见还有 `chmod 644 notes.txt`（普通文件）、`chmod 755 run.sh`（可执行脚本/目录）；"
                        + "先有 run.sh（可 `touch run.sh`）；Alpine 里有效；系统 Shell 对 /sdcard 等共享存储改权限通常无效"
                        + "（FUSE 限制），对 App 内部目录可能生效；不要随便用 777（见 chmod 777）。",
                "权限", "可执行", "修改权限", "执行权限", "755", "644", "chmod");
        add(list, "chown", PERM,
                "修改文件所有者",
                "chown root:root notes.txt",
                "先有 notes.txt；Alpine 里默认就是 root，通常不需要改所有者，可执行；"
                        + "系统 Shell 以 App 普通用户身份运行，不能改所有者，一般会报 Operation not permitted。",
                "所有者", "属主", "用户", "修改所有者", "owner", "chown");
        add(list, "chgrp", PERM,
                "修改文件所属组",
                "chgrp root notes.txt",
                "先有 notes.txt；Alpine 里默认 root 组，通常不需要；系统 Shell 是 App 权限，改所属组一般会失败；"
                        + "日常使用基本用不到。",
                "所属组", "用户组", "修改组", "group", "chgrp");
        add(list, "umask", PERM,
                "查看/设置新建文件的默认权限掩码",
                "umask",
                "不带参数显示当前掩码（常见 0022）；`umask 077` 让之后新建的文件仅自己可读写（只对当前会话有效，"
                        + "退出终端后恢复）；shell 内置命令，两种环境都支持。",
                "默认权限", "掩码", "权限", "新建文件", "安全", "umask");
        add(list, "whoami", PERM,
                "显示当前用户",
                "whoami",
                "Alpine 里输出 root；系统 Shell 里输出 App 的用户名（类似 u0_a123），不是 root；"
                        + "两种环境通常都有。",
                "当前用户", "用户", "身份", "我是谁", "账号", "root");
        add(list, "id", PERM,
                "显示用户和组 ID",
                "id",
                "Alpine 里显示 uid=0(root)；系统 Shell 里显示 App 的 uid（普通用户，非 root）；两种环境通常都有。",
                "用户", "组", "uid", "gid", "身份", "权限");
        add(list, "groups", PERM,
                "显示用户所属的组",
                "groups",
                "Alpine 里为 root；系统 Shell 里是 App 所属的用户组；两种环境通常都有；排查权限问题时可用。",
                "用户组", "组", "权限", "身份", "group", "所属组");
        add(list, "sudo", PERM,
                "以 root 身份运行命令",
                "sudo ls /root",
                "手机环境一般不可用：Alpine 里默认就是 root（且未预装 sudo），不需要 sudo；"
                        + "系统 Shell 是 App 的普通权限，无法提权，sudo 一般不存在；不要在手机上依赖 sudo。",
                "提权", "root", "管理员", "权限", "超级用户", "sudo");
        add(list, "su", PERM,
                "切换用户",
                "su",
                "手机环境一般不可用：Alpine 里默认就是 root，不需要 su；系统 Shell 是 App 的普通权限，"
                        + "普通手机没有可用的 su（未 root），执行通常提示找不到或权限不足；不要用它尝试提权；"
                        + "另外 su 需要交互式 shell 输入密码（「逐条命令」模式下无法交互）。",
                "切换用户", "提权", "root", "管理员", "超级用户", "su");
        add(list, "adduser", PERM,
                "添加用户（Alpine）",
                "adduser -D demo",
                "内置 Alpine 的 busybox 自带 adduser，`-D` 创建无密码用户 demo；系统 Shell 没有该命令；"
                        + "Alpine 默认以 root 运行，个人使用一般不需要建用户；删除用 `deluser demo`（同样仅 Alpine）。",
                "添加用户", "新建用户", "用户", "账号", "alpine", "adduser");

        // ==================== 网络 ====================
        add(list, "ping", NET,
                "测试网络连通性",
                "ping -c 4 223.5.5.5",
                "`-c 4` 只发 4 个包后停止（不加会一直刷屏，可按 Ctrl+C 结束）；手机环境可能受限："
                        + "部分手机/ROM 或兼容层不允许 ICMP，可能提示权限不足或一直超时，失败不代表没网，"
                        + "可改用 `curl -I https://www.baidu.com`（需先装 curl）或 `wget` 测试；内置 Alpine 与系统 Shell 通常都有 ping。",
                "网络", "连通性", "延迟", "丢包", "测试网络", "icmp", "ping");
        add(list, "wget", NET,
                "下载文件/网页",
                "wget -O index.html https://example.com",
                "`-O index.html` 指定保存文件名；需先联网；内置 Alpine 的 busybox 自带 wget，默认下载到当前目录（Alpine 里是 /home）；"
                        + "系统 Shell 一般没有 wget（toybox 不含）；Alpine 默认读写/只读挂载下可以把文件存到 `/sdcard/Download`"
                        + "（实际是 /mnt/sdcard/Download；只读时写入会被拒绝，可改存 /home）；关闭挂载时涉及存储的命令会自动改用系统 Shell，"
                        + "此时可改用其它应用下载，或开启挂载后再用 Alpine 的 wget。",
                "下载", "网络", "网页", "http", "文件", "保存", "wget");
        add(list, "curl", NET,
                "发送 HTTP 请求/下载文件",
                "curl -I https://www.baidu.com",
                "`-I` 只查看响应头（测试网站是否可访问）、`-o 文件名` 保存到文件、`-L` 跟随跳转；"
                        + "内置 Alpine 默认未预装，需先 `apk add curl`（需联网）；系统 Shell 一般没有 curl。",
                "下载", "请求", "http", "接口", "网络", "测试网络", "api", "curl");
        add(list, "ip", NET,
                "查看网络接口与 IP 地址",
                "ip addr",
                "查看本机 IP 和网卡（wlan0 等）用 `ip addr`；内置 Alpine 的 busybox 自带 ip；"
                        + "系统 Shell 视 Android 版本（较新机型通常带 toybox 的 ip，可先 `which ip`，没有时试 `ifconfig`）；"
                        + "普通 App 只能查看，不能修改网络配置（需要系统权限）。",
                "ip", "地址", "网卡", "接口", "网络", "查看ip", "本机ip");
        add(list, "ifconfig", NET,
                "查看网络接口信息",
                "ifconfig",
                "查看 wlan0 的 IP、MAC 和收发流量；内置 Alpine 自带 busybox ifconfig；"
                        + "系统 Shell 视 Android 版本/机型（可先 `which ifconfig`，部分新系统没有，可试 `ip addr`）；"
                        + "修改网络配置需要 root，普通环境只能查看。",
                "ip", "网卡", "网络接口", "地址", "查看ip", "本机ip", "ifconfig");
        add(list, "netstat", NET,
                "查看网络连接与监听端口",
                "netstat -tuln",
                "`-t` TCP、`-u` UDP、`-l` 只看监听、`-n` 数字显示端口；内置 Alpine 自带 busybox netstat；"
                        + "系统 Shell 视 Android 版本（toybox 通常带 netstat，Android 10+ 对连接信息有限制，可能只能看到部分）；"
                        + "查端口也可用 `ss`（需另行安装）。",
                "端口", "连接", "监听", "网络", "tcp", "udp", "查看端口", "netstat");
        add(list, "ss", NET,
                "查看套接字/端口（比 netstat 新）",
                "ss -tuln",
                "`-t` TCP、`-u` UDP、`-l` 监听、`-n` 数字端口；内置 Alpine 没有 ss（可用 netstat 代替，"
                        + "或 `apk add iproute2`）；系统 Shell 一般没有；普通 App 只能看到自己权限范围内的连接信息。",
                "端口", "连接", "套接字", "监听", "网络", "socket", "ss");
        add(list, "ssh", NET,
                "远程登录其它主机",
                "ssh root@192.168.1.10",
                "用 SSH 登录局域网里另一台开了 SSH 服务的机器（示例 IP 请换成你实际的服务器地址，用户名按对方账号改）；"
                        + "内置 Alpine 默认未预装，需 `apk add openssh-client`（需联网）；系统 Shell 一般没有 ssh；"
                        + "首次连接会提示确认主机指纹，输入 yes 后按提示输密码；需交互式 shell 才能输入密码"
                        + "（终端默认「自动」模式一般可用，「逐条命令」模式下无法交互）。",
                "远程", "登录", "服务器", "远程连接", "局域网", "openssh", "ssh");
        add(list, "scp", NET,
                "通过 SSH 复制文件",
                "scp notes.txt root@192.168.1.10:/tmp/notes.txt",
                "把当前目录的 notes.txt 复制到远程主机的 /tmp/notes.txt（示例 IP、用户名、路径请按实际修改）；"
                        + "需先 `apk add openssh-client`（仅 Alpine）；系统 Shell 一般没有 scp；"
                        + "Alpine 里可访问 /home 与 /mnt/sdcard（/sdcard、/storage/emulated/0 是软链，能否写入取决于存储挂载模式）；输入密码需交互式 shell"
                        + "（终端默认「自动」模式一般可用，「逐条命令」模式下无法交互）。",
                "远程", "复制", "传输", "上传", "下载", "服务器", "openssh", "scp");
        add(list, "nc", NET,
                "网络调试/端口探测（netcat）",
                "nc -zv 192.168.1.10 80",
                "`-z` 只探测端口不传数据、`-v` 显示结果（示例探测 192.168.1.10 的 80 端口是否开放，请换成目标 IP）；"
                        + "内置 Alpine 自带 busybox nc；系统 Shell 视版本（部分有 toybox netcat/nc，可先 `which nc`）；"
                        + "部分精简版 nc 不支持 -z，可改用 `nc -w 2 192.168.1.10 80` 测试连接；"
                        + "监听端口可用 `nc -l -p 8080`（busybox 与其它版本参数可能不同）。",
                "端口", "探测", "网络", "连接", "netcat", "调试", "测试端口", "nc");
        add(list, "traceroute", NET,
                "跟踪数据包经过的网络路由",
                "traceroute 223.5.5.5",
                "显示数据包到目标经过的路由节点；内置 Alpine 自带 busybox traceroute；系统 Shell 视版本（可能没有）；"
                        + "部分手机/网络会因权限或防火墙限制导致超时或显示 *，属常见现象。",
                "路由", "网络", "跟踪", "延迟", "路径", "诊断", "traceroute");
        add(list, "nslookup", NET,
                "查询域名解析（DNS）",
                "nslookup www.baidu.com",
                "查看域名解析到的 IP，排查 DNS 问题；内置 Alpine 自带 busybox nslookup；系统 Shell 一般没有；"
                        + "也可用 `ping www.baidu.com` 间接判断域名是否解析成功（ping 可能受限）。",
                "dns", "域名", "解析", "网络", "ip", "查询域名", "nslookup");

        // ==================== 进程与系统 ====================
        add(list, "ps", PROC,
                "查看进程列表",
                "ps -A",
                "示例 `ps -A` 列出全部进程（在 App 权限范围内）；内置 Alpine 的 busybox 也可 `ps -A -o pid,ppid,args`；"
                        + "系统 Shell 的 toybox 用 `ps -A` 或直接 `ps`（`ps -ef` 在部分 busybox/toybox 上不支持，别照搬网上的 GNU 写法）；"
                        + "普通 App 只能看到自己权限范围内的进程，看不到全部系统进程（Android 权限限制）。",
                "进程", "查看进程", "任务", "列表", "process", "进程列表", "ps");
        add(list, "top", PROC,
                "实时查看进程与资源占用",
                "top -n 1",
                "`-n 1` 只刷新一次就退出，避免一直占屏；内置 Alpine 的 busybox top 支持 `-n 1`；"
                        + "系统 Shell 的 toybox top 参数可能不同，不支持时直接输入 `top` 后按 Ctrl+C 退出；"
                        + "手机屏幕小，建议用 `top -n 1` 看一眼；top 是交互式程序，需终端处于交互式 shell"
                        + "（默认「自动」模式一般可用，「逐条命令」模式下可能无法运行）。",
                "进程", "资源", "cpu", "内存", "监控", "负载", "top");
        add(list, "kill", PROC,
                "结束指定进程",
                "kill 1234",
                "1234 是进程号（PID），先用 `ps` 或 `pgrep` 查到再替换；默认发送 TERM 信号让进程正常退出；"
                        + "只能结束当前用户/App 权限内的进程，系统进程会提示 Operation not permitted；"
                        + "强制结束用 `kill -9`（见 kill -9）。",
                "结束进程", "杀进程", "停止", "进程", "pid", "终止", "kill");
        add(list, "killall", PROC,
                "按名称结束进程",
                "killall wget",
                "结束所有名为 wget 的进程（示例；先确认没有正在下载的重要任务）；只能结束当前用户/App 权限内的进程；"
                        + "内置 Alpine 自带 killall；系统 Shell 视版本（可先 `which killall`）；更精确可用 `pkill -f`。",
                "结束进程", "杀进程", "按名称", "批量", "进程", "停止", "killall");
        add(list, "pgrep", PROC,
                "按名称查找进程号",
                "pgrep sleep",
                "列出所有名为 sleep 的进程 PID；`-f` 匹配完整命令行（如 `pgrep -f wget`）；"
                        + "常配合 kill：`kill $(pgrep sleep)`；内置 Alpine 自带 pgrep；系统 Shell 视版本（可先 `which pgrep`）。",
                "查找进程", "进程号", "pid", "进程", "查找", "搜索进程", "pgrep");
        add(list, "pkill", PROC,
                "按名称结束进程",
                "pkill sleep",
                "结束所有名为 sleep 的进程（示例）；`-f` 按完整命令行匹配；执行前先用 `pgrep sleep` 确认不会误杀；"
                        + "只能结束当前用户/App 权限内的进程；内置 Alpine 自带 pkill；系统 Shell 视版本。",
                "结束进程", "杀进程", "按名称", "进程", "停止", "pkill");
        add(list, "jobs", PROC,
                "查看当前 shell 的后台任务",
                "jobs",
                "先有后台任务才看得到：先执行 `sleep 60 &` 把 sleep 放到后台，再执行 `jobs`；"
                        + "`fg` 调回前台、`bg` 让暂停的任务继续；只在当前终端会话有效，退出终端后不保留；"
                        + "仅在交互式 shell 中有效（终端默认「自动」模式一般可用，「逐条命令」模式下不可用）。",
                "后台", "任务", "作业", "后台任务", "管理", "shell", "jobs");
        add(list, "bg", PROC,
                "让暂停的任务在后台继续",
                "bg",
                "配合 Ctrl+Z 使用：先按 Ctrl+Z 暂停前台任务，再输入 `bg` 让它在后台继续；"
                        + "用 `jobs` 查看任务编号，`bg %1` 可指定某个任务；手机终端切到后台后进程可能被系统暂停或回收；"
                        + "仅在交互式 shell 中有效（终端默认「自动」模式一般可用，「逐条命令」模式下不可用）。",
                "后台", "继续", "暂停", "任务", "作业", "后台运行", "bg");
        add(list, "fg", PROC,
                "把后台任务调回前台",
                "fg",
                "把当前后台任务调回前台；有多个任务时用 `fg %1` 指定编号（编号看 `jobs`）；"
                        + "调回后按 Ctrl+C 可结束它；在 Alpine（ash）与系统 Shell 中都可使用；"
                        + "仅在交互式 shell 中有效（终端默认「自动」模式一般可用，「逐条命令」模式下不可用）。",
                "前台", "调回", "任务", "作业", "后台", "恢复", "fg");
        add(list, "nohup", PROC,
                "忽略挂断信号运行命令（后台运行）",
                "nohup sleep 30 > nohup.out 2>&1 &",
                "`nohup` 让命令忽略终端挂断信号，`> nohup.out 2>&1` 把输出写入 nohup.out，`&` 放到后台；"
                        + "手机系统可能回收后台进程，不能保证一直运行；先确认当前目录可写；"
                        + "内置 Alpine 自带 nohup，系统 Shell 通常也有。",
                "后台", "后台运行", "挂断", "长期运行", "守护", "nohup");
        add(list, "sleep", PROC,
                "延时等待",
                "sleep 2",
                "等待 2 秒后返回；常配合 `&&` 串起来（如 `sleep 2 && date`）或放到后台；单位默认秒，"
                        + "部分版本支持 `sleep 1m`；两种环境通常都有。",
                "延时", "等待", "暂停", "定时", "延时执行", "sleep");
        add(list, "watch", PROC,
                "定时重复执行命令",
                "watch -n 2 date",
                "每 2 秒刷新执行一次 date（按 Ctrl+C 退出）；内置 Alpine 自带 busybox watch；"
                        + "系统 Shell 视版本（可能没有），没有时可改用 `while true; do date; sleep 2; done`（按 Ctrl+C 退出）；"
                        + "watch 是交互式程序，需交互式 shell（默认「自动」模式一般可用，「逐条命令」模式下可能无法运行）。",
                "定时", "重复", "监控", "刷新", "周期", "循环", "watch");
        add(list, "free", PROC,
                "查看内存使用情况",
                "free -m",
                "`-m` 以 MB 显示内存和交换分区；内置 Alpine 自带 busybox free；系统 Shell 视版本"
                        + "（部分机型有 toybox free，若提示找不到可 `cat /proc/meminfo` 查看）；"
                        + "Android 内存管理比较激进，数字仅供参考。",
                "内存", "内存使用", "剩余内存", "ram", "查看内存", "资源", "free");
        add(list, "uptime", PROC,
                "查看运行时间和平均负载",
                "uptime",
                "显示系统已运行时间、登录用户数和 1/5/15 分钟平均负载；Alpine 里显示的是 proot 环境的信息；"
                        + "系统 Shell 显示真实系统信息；两种环境通常都有。",
                "运行时间", "负载", "开机时间", "系统", "平均负载", "uptime");
        add(list, "uname", PROC,
                "查看内核与架构信息",
                "uname -a",
                "`-a` 显示全部信息（内核版本、主机名、架构等）；Alpine 里显示 proot 模拟的内核/架构信息，"
                        + "可能与手机真实情况不同；系统 Shell 显示真实 Android 内核；两种环境通常都有。",
                "内核", "架构", "系统信息", "版本", "系统", "设备信息", "uname");
        add(list, "date", PROC,
                "显示或格式化日期时间",
                "date",
                "不带参数显示当前日期时间；格式化用 `date +%Y-%m-%d`（输出如 2026-01-31）；"
                        + "修改系统时间需要 root，手机普通环境下不可用；两种环境通常都有。",
                "时间", "日期", "时钟", "当前时间", "格式化", "date");
        add(list, "clear", PROC,
                "清空屏幕",
                "clear",
                "清掉当前屏幕上的输出，让终端变干净；终端顶部还有「清屏」按钮，效果相同；"
                        + "若提示终端类型问题，直接点「清屏」即可；两种环境通常都有。",
                "清屏", "清除", "清理", "屏幕", "清空", "clear");
        add(list, "history", PROC,
                "查看当前会话的命令历史",
                "history",
                "列出当前终端会话输入过的命令（内置 Alpine 的 ash 支持；系统 Shell 视版本，可能没有）；"
                        + "终端顶部的「↑」「↓」快捷按键随时可以调出历史命令；历史一般只在当前会话保留，"
                        + "退出或重启终端后不保留。",
                "历史", "历史命令", "记录", "之前", "命令记录", "查看历史", "history");
        add(list, "env", PROC,
                "查看环境变量",
                "env",
                "列出当前所有环境变量；Alpine 里 HOME=/home、PATH 为 Linux 标准路径；"
                        + "系统 Shell 里 HOME 是 App 内部 home、PATH 指向 /system/bin 等；两种环境通常都有。",
                "环境变量", "变量", "环境", "配置", "查看环境", "env");
        add(list, "export", PROC,
                "设置/导出环境变量",
                "export EDITOR=vi",
                "设置当前会话的环境变量（示例把默认编辑器设为 vi）；只在当前终端会话有效，退出终端后失效；"
                        + "查看用 `echo $EDITOR`；两种环境都支持。",
                "环境变量", "设置变量", "变量", "配置", "导出", "export");
        add(list, "getprop", PROC,
                "查看 Android 系统属性",
                "getprop ro.build.version.release",
                "仅系统 Shell 可用（Android 自带的 getprop），Alpine 里没有该命令；示例查看 Android 版本号；"
                        + "不带参数 `getprop` 会列出全部属性（很长，可加 `| grep` 过滤）；普通 App 只能读取公开属性。",
                "android", "系统属性", "版本", "手机信息", "设备信息", "属性", "getprop");

        // ==================== 磁盘与存储 ====================
        add(list, "df", DISK,
                "查看磁盘剩余空间",
                "df -h",
                "`-h` 以 GB/MB 等易读单位显示；内置 Alpine 与系统 Shell 通常都有；"
                        + "Alpine 里显示的是 proot 内的挂载点（可用空间通常来自手机 /data 分区）；"
                        + "系统 Shell 里能看到 /data、/sdcard 等真实分区。",
                "磁盘", "空间", "剩余空间", "存储", "容量", "硬盘", "df");
        add(list, "du", DISK,
                "统计目录/文件占用空间",
                "du -sh .",
                "`-s` 只显示汇总、`-h` 易读单位；示例统计当前目录总大小（Alpine 的 /home 或系统 Shell 的终端 home）；"
                        + "`du -sh /sdcard/Download` 可看手机存储里的目录（Alpine 默认读写/只读挂载下映射到 /mnt/sdcard，关闭挂载时自动改用系统 Shell）；内置 Alpine 与系统 Shell 通常都有。",
                "大小", "占用", "目录大小", "空间", "统计", "磁盘", "du");
        add(list, "mount", DISK,
                "查看挂载信息",
                "mount",
                "列出当前挂载点；内置 Alpine 与系统 Shell 通常都有；Alpine 里看到的是 proot 虚拟出来的挂载"
                        + "（含 /home 映射）；系统 Shell 能看到 Android 的真实分区；普通 App 一般不能挂载新分区（需要 root），"
                        + "只查看信息是安全的。",
                "挂载", "分区", "磁盘", "文件系统", "存储", "查看", "mount");
        add(list, "umount", DISK,
                "卸载挂载点",
                "umount /mnt/usb",
                "卸载前先确认挂载点和占用情况，避免数据损坏；示例 /mnt/usb 是外接 U 盘常见路径，请按实际挂载点修改；"
                        + "手机普通 App 无权限卸载系统分区，一般只在外接存储或已 root 场景用；内置 Alpine 与系统 Shell 通常都有。",
                "卸载", "挂载", "分区", "磁盘", "u盘", "存储", "umount");
        add(list, "lsblk", DISK,
                "列出块设备/分区",
                "lsblk",
                "内置 Alpine 与系统 Shell 通常都没有 lsblk；查看分区可试 `cat /proc/partitions` 或 `fdisk -l`"
                        + "（fdisk 内置 Alpine 有），查看剩余空间用 `df -h` 更直接。",
                "块设备", "分区", "磁盘", "硬盘", "存储", "查看分区", "lsblk");
        add(list, "sync", DISK,
                "把缓存数据写入磁盘",
                "sync",
                "把内存中的文件缓存刷写到存储设备，拔 U 盘/外接存储或关机前执行更稳妥；没有输出是正常的；"
                        + "内置 Alpine 与系统 Shell 通常都有；手机内部存储一般由系统自动同步，不必经常手动执行。",
                "同步", "刷盘", "缓存", "写入", "磁盘", "安全拔出", "sync");

        // ==================== 包管理 ====================
        add(list, "apk", PKG,
                "Alpine 软件包管理器",
                "apk add git",
                "仅 Alpine 可用（Alpine 的软件包管理器）；系统 Shell 没有 apk。常用：`apk update` 更新索引、"
                        + "`apk add 包名` 安装、`apk del 包名` 卸载、`apk search 关键字` 搜索、`apk info` 查看已装包；"
                        + "本应用默认已把软件源换成阿里云镜像（也可切清华镜像 / USTC / 官方）；安装需联网；装到 Alpine 里，不会影响手机系统。",
                "安装", "软件包", "包管理", "alpine", "安装软件", "卸载", "apk", "更新");
        add(list, "apk add", PKG,
                "安装 Alpine 软件包",
                "apk add curl",
                "仅 Alpine；一次可装多个：`apk add git vim curl`；安装前建议先 `apk update`；需联网并等待下载解压；"
                        + "卸载用 `apk del 包名`；系统 Shell 没有 apk，装不了这些工具。",
                "安装", "安装软件", "装软件", "软件包", "包管理", "alpine", "下载");
        add(list, "apk del", PKG,
                "卸载 Alpine 软件包",
                "apk del curl",
                "仅 Alpine；卸载用 `apk add` 安装的包；卸载只影响 Alpine 系统里的软件包，不会动你在 /home 下保存的资料；"
                        + "系统 Shell 没有 apk；不确定包名时先 `apk info` 查看。",
                "卸载", "删除软件", "移除软件", "软件包", "包管理", "alpine");
        add(list, "apk update", PKG,
                "更新 Alpine 软件包索引",
                "apk update",
                "仅 Alpine；从软件源拉取最新的包列表（需联网）；装新包前先执行一次可避免「找不到包」；"
                        + "只更新索引，不升级已安装的软件（升级用 `apk upgrade`）；系统 Shell 没有 apk。",
                "更新", "索引", "软件源", "包管理", "alpine", "刷新");
        add(list, "apk search", PKG,
                "搜索 Alpine 软件包",
                "apk search git",
                "仅 Alpine；按名称/描述搜索可安装的包，示例搜 git；`apk search -v git` 显示版本；"
                        + "搜不到可先 `apk update` 再试；系统 Shell 没有 apk。",
                "搜索", "查找软件", "找包", "软件包", "包管理", "alpine");
        add(list, "apk info", PKG,
                "查看 Alpine 已安装的包",
                "apk info",
                "仅 Alpine；不带参数列出已安装的包；`apk info git` 查看某个包的详情，"
                        + "`apk info -L git` 列出它包含的文件；系统 Shell 没有 apk。",
                "已安装", "软件包", "信息", "查看", "包管理", "alpine");
        add(list, "git", PKG,
                "版本控制/克隆代码仓库",
                "git clone https://github.com/octocat/Hello-World.git",
                "内置 Alpine 默认未预装，需先 `apk add git`（需联网）；系统 Shell 一般没有 git；"
                        + "示例克隆 GitHub 上的一个小示例仓库到当前目录（Alpine 当前目录是 /home），克隆后生成 Hello-World 目录；"
                        + "访问 GitHub 慢时可换用国内镜像仓库地址。",
                "代码", "版本控制", "克隆", "仓库", "github", "下载代码", "拉取", "git");
        add(list, "python3", PKG,
                "运行 Python 3 脚本",
                "python3 -c \"print('hello')\"",
                "内置 Alpine 默认未预装，需先 `apk add python3`（需联网）；系统 Shell 一般没有 python3；"
                        + "示例直接打印 hello，也可 `python3 脚本.py` 运行文件；装第三方库还需 `apk add py3-pip` 后用 pip 安装。",
                "python", "脚本", "编程", "运行脚本", "解释器", "python3");
        add(list, "vim", PKG,
                "文本编辑器（终端内）",
                "vim notes.txt",
                "内置 Alpine 默认未预装（自带的是 busybox 版 `vi`），需 `apk add vim`；系统 Shell 一般没有 vim；"
                        + "手机软键盘操作 vim 不太方便：按 `i` 进入编辑，`:wq` 保存退出，`:q!` 放弃修改；"
                        + "简单改文件建议用 WhaleShell 文件页的编辑器；vim 是交互式程序，需交互式 shell"
                        + "（终端默认「自动」模式一般可用，「逐条命令」模式下无法运行）。",
                "编辑", "编辑器", "修改文件", "文本编辑", "vi", "编辑文件", "vim");
        add(list, "nano", PKG,
                "简单文本编辑器",
                "nano notes.txt",
                "内置 Alpine 默认未预装，需 `apk add nano`；系统 Shell 一般没有；比 vim 容易上手（底部有快捷键提示），"
                        + "但手机软键盘可能没有 Ctrl 键；简单改文件建议直接用 WhaleShell 文件页的编辑器；"
                        + "nano 是交互式程序，需交互式 shell（默认「自动」模式一般可用，「逐条命令」模式下无法运行）。",
                "编辑", "编辑器", "修改文件", "文本编辑", "编辑文件", "nano");
        add(list, "htop", PKG,
                "交互式进程/资源查看器",
                "htop",
                "内置 Alpine 默认未预装，需 `apk add htop`；系统 Shell 一般没有；界面交互在手机小屏和软键盘下操作不便，"
                        + "建议用 `top -n 1` 或 `free -m` 替代；htop 是交互式程序，需交互式 shell"
                        + "（默认「自动」模式一般可用，「逐条命令」模式下无法运行）。",
                "进程", "资源", "监控", "cpu", "内存", "交互", "htop");

        // ==================== 危险命令 ====================
        add(list, "rm -rf", DANGER,
                "递归强制删除文件/目录（极危险）",
                "rm -rf /sdcard/Download/temp",
                "危险！`-r` 递归删除目录、`-f` 不询问直接删，删掉的文件通常无法恢复。示例只删除 Download 下的 temp 临时目录"
                        + "（默认读写挂载的 Alpine 与系统 Shell 均可执行，Alpine 里写 /sdcard 同样会被危险命令确认拦截；只读挂载时可能写失败，关闭挂载时自动改走系统 Shell；也可改为 `/home/temp` 这类 Alpine 自己的临时目录，并先确认是你自己的目录）；"
                        + "`rm -rf /`、`rm -rf /sdcard`、`rm -rf /home`、`rm -rf ~` 等会被 WhaleShell 的危险命令确认拦截，"
                        + "但其它路径不会拦截，仍要自己确认路径；不确定时先 `ls` 看清楚再删。",
                "删除", "强制删除", "递归删除", "删除目录", "删除文件", "危险", "清空", "remove", "force");
        add(list, "dd", DANGER,
                "按块复制/写入数据（危险）",
                "dd if=/dev/zero of=test.img bs=1M count=1",
                "危险！`of=` 写错位置会直接覆盖数据且无法恢复。示例在当前目录生成一个 1MB 的 test.img"
                        + "（安全练习，用完 `rm test.img` 删掉即可）；千万不要把 `of=` 写成 `/dev/block/...`、`/dev/mmcblk...` 等设备文件；"
                        + "dd 不会被 WhaleShell 的危险命令确认拦截，务必自己核对命令；内置 Alpine 与系统 Shell 通常都有 dd。",
                "镜像", "写入", "复制", "磁盘", "危险", "覆盖", "块设备", "备份镜像", "dd");
        add(list, "mkfs", DANGER,
                "格式化文件系统（极危险）",
                "mkfs.ext4 -F test.img",
                "极危险！格式化会清空目标分区/设备上的全部数据，几乎无法恢复。示例 `mkfs.ext4 -F test.img` 只是把当前目录的 "
                        + "test.img 普通文件格式化成 ext4 镜像（需先有 test.img，且 Alpine 需 `apk add e2fsprogs` 才有 mkfs.ext4；"
                        + "内置 Alpine 只有 busybox 的 mkfs.vfat）；系统 Shell 一般没有 mkfs；绝对不要对 /dev/block 下的真实分区执行；"
                        + "WhaleShell 不会拦截 mkfs。",
                "格式化", "分区", "文件系统", "危险", "清空", "磁盘", "ext4", "fat", "mkfs");
        add(list, "reboot", DANGER,
                "重启设备/环境（危险）",
                "reboot",
                "危险操作：在系统 Shell 里普通 App 没有重启权限，通常只会提示 Operation not permitted；"
                        + "在 Alpine 里受 proot 限制一般也不会真的重启手机；重启手机请直接长按电源键。"
                        + "WhaleShell 的危险命令确认不拦截 reboot，不要随意执行。",
                "重启", "关机", "危险", "系统", "电源", "重新启动", "reboot");
        add(list, "poweroff", DANGER,
                "关机（危险）",
                "poweroff",
                "危险操作：关机/断电前请保存好正在编辑的文件；系统 Shell 里普通 App 无权限，通常提示 Operation not permitted；"
                        + "Alpine 里受 proot 限制一般不会真的关机（内置 Alpine 自带 poweroff）；关机请用手机电源键；"
                        + "WhaleShell 不拦截该命令。",
                "关机", "断电", "电源", "危险", "停止", "关闭", "poweroff");
        add(list, "shutdown", DANGER,
                "关机/重启（危险）",
                "shutdown -h now",
                "危险操作：`-h` 关机、`-r` 重启、`now` 立即执行；手机环境一般用不了：系统 Shell 没有 shutdown，"
                        + "内置 Alpine 也没有 shutdown（自带的是 poweroff/halt/reboot），执行通常提示 not found；"
                        + "关机/重启请直接用手机电源键；WhaleShell 不拦截该命令。",
                "关机", "重启", "定时关机", "电源", "危险", "关闭", "shutdown");
        add(list, "kill -9", DANGER,
                "强制结束进程（慎用）",
                "kill -9 1234",
                "慎用！`-9` 发送 SIGKILL 强制结束进程，进程来不及保存数据，可能造成文件损坏或数据丢失"
                        + "（例如正在写入的下载/拷贝任务）。1234 是进程号（PID），先用 `ps` 或 `pgrep` 查到目标再替换；"
                        + "只能结束自己权限内的进程；优先试普通 `kill PID`；WhaleShell 不拦截 kill -9。",
                "强制结束", "强杀", "结束进程", "杀进程", "进程", "危险", "sigkill", "kill -9");
        add(list, "chmod 777", DANGER,
                "给所有用户完全权限（慎用）",
                "chmod 777 notes.txt",
                "慎用！777 表示任何用户都可读、写、执行；在共享存储或多用户系统上会带来安全风险，也可能让脚本被他人篡改。"
                        + "示例只对当前目录的 notes.txt 演示（先 `touch notes.txt`）；普通文件用 644、脚本/目录用 755 更合适；"
                        + "系统 Shell 对 /sdcard 改权限通常无效；Alpine 里改 /home 文件权限有效，但一般也不需要 777；"
                        + "不要对系统目录使用。",
                "权限", "777", "完全权限", "安全", "危险", "可执行", "所有用户", "chmod 777");

        return list;
    }
}
