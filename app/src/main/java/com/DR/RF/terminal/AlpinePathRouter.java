package com.DR.RF.terminal;

/**
 * 手机存储路径路由（纯 Java，可在 JVM 单测）。
 *
 * 三种存储挂载状态（AlpineStorage 的键 alpine_sdcard_mode）：
 *   rw（默认）—— /storage/emulated/0 以可读写 bind 到 Alpine 的 /mnt/sdcard
 *   ro         —— 同样的 bind，但由 Landlock 沙箱强制只读
 *   off        —— 不挂载；终端 / AI 里涉及存储的命令改走系统 Shell
 *
 * Alpine 内：
 *   /sdcard、/storage/emulated/0、/storage/self/primary → /mnt/sdcard
 * 系统 Shell 内：
 *   /mnt/sdcard、/sdcard、/storage/self/primary → /storage/emulated/0
 *   /home → 应用的 Linux/home 真实目录
 * 其它 /storage/... 路径 Alpine 无法保证可达，遇到就回退系统 Shell 并说明原因。
 */
public final class AlpinePathRouter {

    public static final String GUEST_ROOT = "/mnt/sdcard";
    public static final String HOST_ROOT = "/storage/emulated/0";

    private AlpinePathRouter() {
    }

    /** 路由结果。command/cwd 已按 useSystemShell 改写完成；note 非空时调用方应展示给用户。 */
    public static final class Plan {
        public final boolean useSystemShell;
        public final String command;
        public final String cwd;
        public final boolean mapped;
        public final String note;

        Plan(boolean useSystemShell, String command, String cwd, boolean mapped, String note) {
            this.useSystemShell = useSystemShell;
            this.command = command;
            this.cwd = cwd;
            this.mapped = mapped;
            this.note = note == null ? "" : note;
        }
    }

    private static final class Stats {
        boolean storageTouched;
        boolean blocked;
    }

    private static boolean isOff(String mode) {
        return mode != null && "off".equalsIgnoreCase(mode.trim());
    }

    private static String hostRoot(String externalRoot) {
        String root = (externalRoot == null || externalRoot.trim().isEmpty())
                ? HOST_ROOT : externalRoot.trim();
        while (root.length() > 1 && root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        return root;
    }

    private static boolean isTokenStart(String text, int i) {
        if (text.charAt(i) != '/') {
            return false;
        }
        if (i == 0) {
            return true;
        }
        char prev = text.charAt(i - 1);
        // 脚本里路径通常出现在开头、空白、引号、=、:、;、|、&、<、>、( 之后。
        // 前面紧跟字母数字 / . _ - 时说明是相对路径或 URL 的一部分，不当作绝对路径。
        return !(Character.isLetterOrDigit(prev) || prev == '/' || prev == '.' || prev == '_' || prev == '-');
    }

    private static boolean isTokenEnd(char c) {
        return Character.isWhitespace(c) || c == '"' || c == '\'' || c == '`'
                || c == ';' || c == '|' || c == '&' || c == '<' || c == '>' || c == '(' || c == ')';
    }

    private static boolean atOrUnder(String token, String prefix) {
        return token.equals(prefix) || token.startsWith(prefix + "/");
    }

    private static String suffix(String token, String prefix) {
        return token.substring(prefix.length());
    }

    /** 把命令里的绝对路径 token 按方向改写。不移动字符串（含引号等原样保留）。 */
    private static String rewriteCommand(String command, boolean toSystem, String hostRoot, String homeRoot,
                                         Stats stats) {
        if (command == null || command.isEmpty()) {
            return command == null ? "" : command;
        }
        StringBuilder out = new StringBuilder(command.length() + 24);
        int i = 0;
        int n = command.length();
        while (i < n) {
            char c = command.charAt(i);
            if (c == '/' && isTokenStart(command, i)) {
                int end = i + 1;
                while (end < n && !isTokenEnd(command.charAt(end))) {
                    end++;
                }
                String token = command.substring(i, end);
                String replacement = mapToken(token, toSystem, hostRoot, homeRoot, stats);
                out.append(replacement == null ? token : replacement);
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** 单个 token 的映射。Alpine 方向无法映射时置 stats.blocked 并返回 null。 */
    private static String mapToken(String token, boolean toSystem, String hostRoot, String homeRoot, Stats stats) {
        if (!toSystem) {
            if (atOrUnder(token, GUEST_ROOT)) {
                stats.storageTouched = true;
                return token;
            }
            if (atOrUnder(token, "/sdcard")) {
                stats.storageTouched = true;
                return GUEST_ROOT + suffix(token, "/sdcard");
            }
            if (atOrUnder(token, HOST_ROOT)) {
                stats.storageTouched = true;
                return GUEST_ROOT + suffix(token, HOST_ROOT);
            }
            if (atOrUnder(token, "/storage/self/primary")) {
                stats.storageTouched = true;
                return GUEST_ROOT + suffix(token, "/storage/self/primary");
            }
            if (token.startsWith("/storage") || token.startsWith("/sdcard")) {
                // /storage/emulated/1、/storage、/sdcard2 等：Alpine 无对应挂载点
                stats.storageTouched = true;
                stats.blocked = true;
                return null;
            }
            return token;
        }

        // 系统 Shell 方向：尽量让原来 Alpine 内的路径落到真实位置
        if (atOrUnder(token, GUEST_ROOT)) {
            stats.storageTouched = true;
            return hostRoot + suffix(token, GUEST_ROOT);
        }
        if (atOrUnder(token, "/sdcard")) {
            stats.storageTouched = true;
            return hostRoot + suffix(token, "/sdcard");
        }
        if (atOrUnder(token, HOST_ROOT)) {
            stats.storageTouched = true;
            return hostRoot + suffix(token, HOST_ROOT);
        }
        if (atOrUnder(token, "/storage/self/primary")) {
            stats.storageTouched = true;
            return hostRoot + suffix(token, "/storage/self/primary");
        }
        if (homeRoot != null && !homeRoot.isEmpty()) {
            if (token.equals("/home")) {
                return homeRoot;
            }
            if (token.startsWith("/home/")) {
                return homeRoot + token.substring("/home".length());
            }
        }
        return token;
    }

    private static String mapCwdForAlpine(String cwd, String homeRoot, Stats stats) {
        if (cwd == null || cwd.isEmpty()) {
            return "/home";
        }
        String token = cwd;
        if (homeRoot != null && !homeRoot.isEmpty()) {
            // 系统 Shell 回退后 cwd 可能变成 Alpine home 的真实路径；下一次用 Alpine 时再映射回 /home
            if (token.equals(homeRoot)) {
                return "/home";
            }
            if (token.startsWith(homeRoot + "/")) {
                return "/home" + token.substring(homeRoot.length());
            }
        }
        if (atOrUnder(token, GUEST_ROOT)) {
            // cwd 就在挂载点里：命令即使没有显式路径也算“涉及手机存储”
            stats.storageTouched = true;
            return token;
        }
        if (atOrUnder(token, "/sdcard")) {
            stats.storageTouched = true;
            return GUEST_ROOT + suffix(token, "/sdcard");
        }
        if (atOrUnder(token, HOST_ROOT)) {
            stats.storageTouched = true;
            return GUEST_ROOT + suffix(token, HOST_ROOT);
        }
        if (atOrUnder(token, "/storage/self/primary")) {
            stats.storageTouched = true;
            return GUEST_ROOT + suffix(token, "/storage/self/primary");
        }
        if (token.startsWith("/storage")) {
            stats.storageTouched = true;
            stats.blocked = true;
            return token;
        }
        return token;
    }

    private static String mapCwdForSystem(String cwd, String hostRoot, String homeRoot) {
        if (cwd == null || cwd.isEmpty()) {
            return homeRoot == null || homeRoot.isEmpty() ? "/" : homeRoot;
        }
        Stats ignore = new Stats();
        String mapped = mapToken(cwd, true, hostRoot, homeRoot, ignore);
        return mapped == null ? cwd : mapped;
    }

    /**
     * 计算一条命令的路由。
     *
     * @param command      原始命令
     * @param cwd          当前工作目录（Alpine 视角如 /home、/mnt/sdcard/Download，或系统视角如 /storage/emulated/0/Download）
     * @param mode         rw / ro / off（null 或空按 rw）
     * @param externalRoot 手机存储根，一般 /storage/emulated/0
     * @param homeRoot     Alpine home 在手机上的真实目录（系统 Shell 回退时把 /home 映射到它）
     */
    public static Plan plan(String command, String cwd, String mode,
                            String externalRoot, String homeRoot) {
        String cmd = command == null ? "" : command;
        String host = hostRoot(externalRoot);
        String home = (homeRoot == null || homeRoot.isEmpty()) ? "/home" : homeRoot;
        String current = (cwd == null || cwd.trim().isEmpty()) ? "/home" : cwd.trim();
        boolean off = isOff(mode);

        Stats guestStats = new Stats();
        String guestCommand = rewriteCommand(cmd, false, host, home, guestStats);
        String guestCwd = mapCwdForAlpine(current, home, guestStats);
        boolean touchesStorage = guestStats.storageTouched;
        boolean blocked = guestStats.blocked;

        if (!off && !blocked) {
            String note = guestStats.storageTouched
                    ? "已把存储路径映射到 Alpine 的 /mnt/sdcard（" + ("ro".equalsIgnoreCase(mode == null ? "" : mode.trim()) ? "只读" : "读写") + "挂载）。"
                    : "";
            return new Plan(false, guestCommand, guestCwd, guestStats.storageTouched, note);
        }
        if (off && !touchesStorage) {
            // 完全不碰手机存储的命令继续由 Alpine 执行（/home 等照常可用）
            return new Plan(false, guestCommand, guestCwd, false, "");
        }

        Stats systemStats = new Stats();
        String systemCommand = rewriteCommand(cmd, true, host, home, systemStats);
        String systemCwd = mapCwdForSystem(current, host, home);
        String note = off
                ? "存储挂载已关闭，这条命令涉及手机存储，已改用系统 Shell 执行（Alpine 内看不到 /sdcard）。"
                : "路径中包含 Alpine 无法映射的存储位置，已改用系统 Shell 执行。";
        return new Plan(true, systemCommand, systemCwd, true, note);
    }

    /**
     * 把单个用户路径（如终端 cd 的目标）从主机/Alpine 常见写法映射到 Alpine 视角。
     * 返回 null 表示这是 Alpine 内无法映射的存储路径（调用方应提示或改走系统 Shell）。
     */
    public static String toAlpinePath(String path) {
        if (path == null || path.isEmpty()) {
            return path;
        }
        if (atOrUnder(path, GUEST_ROOT)) {
            return path;
        }
        if (atOrUnder(path, "/sdcard")) {
            return GUEST_ROOT + suffix(path, "/sdcard");
        }
        if (atOrUnder(path, HOST_ROOT)) {
            return GUEST_ROOT + suffix(path, HOST_ROOT);
        }
        if (atOrUnder(path, "/storage/self/primary")) {
            return GUEST_ROOT + suffix(path, "/storage/self/primary");
        }
        if (path.startsWith("/storage") || path.startsWith("/sdcard")) {
            return null;
        }
        return path;
    }

    /** 把 Alpine/主机路径映射成系统 Shell 可用的真实路径；无特殊映射时原样返回。 */
    public static String toSystemPath(String path, String externalRoot, String homeRoot) {
        if (path == null || path.isEmpty()) {
            return path;
        }
        String host = hostRoot(externalRoot);
        Stats ignore = new Stats();
        String mapped = mapToken(path, true, host, (homeRoot == null || homeRoot.isEmpty()) ? "/home" : homeRoot, ignore);
        return mapped == null ? path : mapped;
    }

    /** 把整条命令按系统 Shell 视角改写（/mnt/sdcard、/sdcard、/home 等落到真实路径）。 */
    public static String rewriteForSystem(String command, String externalRoot, String homeRoot) {
        String home = (homeRoot == null || homeRoot.isEmpty()) ? "/home" : homeRoot;
        return rewriteCommand(command == null ? "" : command, true, hostRoot(externalRoot), home, new Stats());
    }
}
