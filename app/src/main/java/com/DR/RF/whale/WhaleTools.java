package com.DR.RF.whale;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import com.DR.RF.filelogic.AppInventory;
import com.DR.RF.filelogic.TextFile;
import com.DR.RF.terminal.AlpineExec;
import com.DR.RF.terminal.AlpineRuntime;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Whale（AI）可以调用的工具集：内置 Linux 命令、文件读取/写入、目录浏览。
 *
 * 工具定义符合 OpenAI / DeepSeek 的 function calling 格式；
 * 所有方法都会阻塞，必须在后台线程调用。
 */
public final class WhaleTools {

    public static final String TOOL_RUN_COMMAND = "run_linux_command";
    public static final String TOOL_READ_FILE = "read_file";
    public static final String TOOL_WRITE_FILE = "write_file";
    public static final String TOOL_LIST_DIR = "list_dir";
    public static final String TOOL_LIST_APPS = "list_installed_apps";
    public static final String TOOL_LAUNCH_APP = "launch_app";
    public static final String TOOL_FETCH_WEB = "fetch_webpage";
    public static final String TOOL_DELETE_FILE = "delete_file";
    public static final String TOOL_OPEN_FILE = "open_file";
    public static final String TOOL_CREATE_DIR = "create_dir";

    /** 单次返回给模型的输出上限（字符） */
    private static final int MODEL_OUTPUT_LIMIT = 8000;
    private static final int MAX_LIST_ENTRIES = 300;

    private final Context context;
    private final AlpineExec exec;

    public WhaleTools(Context context, AlpineExec exec) {
        this.context = context.getApplicationContext();
        this.exec = exec;
    }

    /** 工具定义（每次新建，避免 JSONArray 被复用修改） */
    public static JSONArray definitions() {
        JSONArray tools = new JSONArray();

        JSONObject runParams = schemaObject();
        putObject(runParams, "properties", object(
                "command", stringProperty("要执行的 shell 命令。可以直接用 apk、python3、gcc、ls、cat 等 Alpine 里的命令。"),
                "cwd", stringProperty("工作目录（Alpine 内路径，如 /home、/etc、/tmp）。不填则沿用上次目录，首次为 /home。"),
                "timeout_seconds", integerProperty("超时时间（秒），默认 120，范围 5-600。")
        ));
        putArray(runParams, "required", arrayOf("command"));
        tools.put(tool(TOOL_RUN_COMMAND,
                "在内置的 Alpine Linux 虚拟机（proot）里执行一条 shell 命令，返回退出码、工作目录和输出。"
                        + "适合查看环境、处理文本、安装软件包（apk add）、运行脚本等。若 Alpine 不可用会自动改用系统 Shell。",
                runParams));

        JSONObject listParams = schemaObject();
        putObject(listParams, "properties", object(
                "path", stringProperty("要列出的目录。绝对路径，或 ~/xxx（~ 表示手机存储 /sdcard）。不填默认手机存储根目录。")
        ));
        putArray(listParams, "required", arrayOf());
        tools.put(tool(TOOL_LIST_DIR,
                "列出手机目录里的文件和子目录（名称、类型、大小、修改时间）。用于了解文件结构后再读写文件。",
                listParams));

        JSONObject readParams = schemaObject();
        putObject(readParams, "properties", object(
                "path", stringProperty("要读取的文件绝对路径，或 ~/xxx（~ 表示 /sdcard）。支持 UTF-8 / GB18030 / UTF-16 文本。")
        ));
        putArray(readParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_READ_FILE,
                "读取手机上的一个文本文件（最多 256KB）。二进制文件会拒绝读取，可改用 run_linux_command 里的 file/xxd 等命令。",
                readParams));

        JSONObject writeParams = schemaObject();
        putObject(writeParams, "properties", object(
                "path", stringProperty("要写入的文件绝对路径，或 ~/xxx（~ 表示 /sdcard）。父目录不存在会自动创建。"),
                "content", stringProperty("要写入的完整文本内容（UTF-8 编码，最多 1MB）。会覆盖原文件。")
        ));
        putArray(writeParams, "required", arrayOf("path", "content"));
        tools.put(tool(TOOL_WRITE_FILE,
                "把文本写入/覆盖手机上的文件（UTF-8）。修改用户的重要文件前，应先说明将要做什么。",
                writeParams));

        JSONObject appsParams = schemaObject();
        putObject(appsParams, "properties", object(
                "include_system", booleanProperty("是否包含系统应用，默认 false（只列用户安装的应用）。")
        ));
        putArray(appsParams, "required", arrayOf());
        tools.put(tool(TOOL_LIST_APPS,
                "列出手机已安装的应用（应用名、包名、版本）。可用于查找要启动的 App 包名。",
                appsParams));

        JSONObject launchParams = schemaObject();
        putObject(launchParams, "properties", object(
                "package", stringProperty("要启动的应用包名，例如 com.tencent.mm。")
        ));
        putArray(launchParams, "required", arrayOf("package"));
        tools.put(tool(TOOL_LAUNCH_APP,
                "按包名启动一个已安装的应用。可先用 list_installed_apps 找到包名。",
                launchParams));

        JSONObject webParams = schemaObject();
        putObject(webParams, "properties", object(
                "url", stringProperty("要读取的网页地址，必须以 http:// 或 https:// 开头。"),
                "max_chars", integerProperty("最多返回多少字符，默认 6000，最大 20000。")
        ));
        putArray(webParams, "required", arrayOf("url"));
        tools.put(tool(TOOL_FETCH_WEB,
                "打开并读取一个网页的标题和正文（不执行 JavaScript，不登录）。"
                        + "适合查资料、读文档、看新闻；需要链接时先向用户询问网址。",
                webParams));

        JSONObject deleteParams = schemaObject();
        putObject(deleteParams, "properties", object(
                "path", stringProperty("要删除的文件或目录（绝对路径，或 ~/xxx）。"),
                "recursive", booleanProperty("删除目录时是否递归删除，默认 true。")
        ));
        putArray(deleteParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_DELETE_FILE,
                "删除手机上的文件或目录（危险操作：执行前必须先向用户说明要删什么）。"
                        + "只允许删除手机存储或应用私有 home 里的内容，系统目录会被拒绝。",
                deleteParams));

        JSONObject openParams = schemaObject();
        putObject(openParams, "properties", object(
                "path", stringProperty("要打开的文件路径（绝对路径，或 ~/xxx）。")
        ));
        putArray(openParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_OPEN_FILE,
                "用系统里的其他 App 打开一个文件（弹出发送/打开方式选择）。"
                        + "适合打开图片、PDF、文档、视频等。",
                openParams));

        JSONObject mkdirParams = schemaObject();
        putObject(mkdirParams, "properties", object(
                "path", stringProperty("要创建的目录路径（父目录会自动创建）。")
        ));
        putArray(mkdirParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_CREATE_DIR,
                "创建一个新目录（父目录会自动创建）。",
                mkdirParams));

        return tools;
    }

    /**
     * 执行一个工具调用。
     *
     * @param name          工具名
     * @param argumentsJson 模型给出的 arguments 字符串（JSON）
     * @return 给模型看的文本结果（不会抛异常，失败时返回错误说明）
     */
    public String execute(String name, String argumentsJson) {
        JSONObject arguments;
        try {
            arguments = (argumentsJson == null || argumentsJson.trim().isEmpty())
                    ? new JSONObject() : new JSONObject(argumentsJson);
        } catch (JSONException e) {
            return "参数不是合法 JSON：" + e.getMessage();
        }
        try {
            if (TOOL_RUN_COMMAND.equals(name)) {
                return runCommand(arguments);
            }
            if (TOOL_READ_FILE.equals(name)) {
                return readFile(arguments);
            }
            if (TOOL_WRITE_FILE.equals(name)) {
                return writeFile(arguments);
            }
            if (TOOL_LIST_DIR.equals(name)) {
                return listDir(arguments);
            }
            if (TOOL_LIST_APPS.equals(name)) {
                return listInstalledApps(arguments);
            }
            if (TOOL_LAUNCH_APP.equals(name)) {
                return launchApp(arguments);
            }
            if (TOOL_FETCH_WEB.equals(name)) {
                return fetchWebPage(arguments);
            }
            if (TOOL_DELETE_FILE.equals(name)) {
                return deleteFile(arguments);
            }
            if (TOOL_OPEN_FILE.equals(name)) {
                return openFile(arguments);
            }
            if (TOOL_CREATE_DIR.equals(name)) {
                return createDir(arguments);
            }
            return "未知工具：" + name;
        } catch (Exception e) {
            return "工具 " + name + " 执行失败：" + e.getMessage();
        }
    }

    // ==================== 具体工具 ====================

    private String runCommand(JSONObject args) {
        String command = args.optString("command", "").trim();
        if (command.isEmpty()) {
            return "缺少 command 参数。";
        }
        String workDir = args.optString("cwd", "").trim();
        int timeoutSeconds = args.optInt("timeout_seconds", 120);
        if (timeoutSeconds < 5) {
            timeoutSeconds = 5;
        }
        if (timeoutSeconds > 600) {
            timeoutSeconds = 600;
        }

        AlpineExec.Result result = exec.run(command,
                workDir.isEmpty() ? null : workDir, timeoutSeconds * 1000L);

        StringBuilder sb = new StringBuilder();
        sb.append("后端：").append(result.backend).append('\n');
        sb.append("工作目录：").append(result.cwd).append('\n');
        if (result.completed) {
            sb.append("退出码：").append(result.exitCode).append('\n');
        } else {
            sb.append("退出码：无（命令未正常结束").append(result.timedOut ? "，已超时" : "").append("）\n");
        }
        if (result.timedOut) {
            sb.append("注意：命令超过 ").append(timeoutSeconds).append(" 秒，已被强制结束。\n");
        }
        sb.append("输出：\n").append(result.output.isEmpty() ? "（无输出）" : result.output);
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String readFile(JSONObject args) throws Exception {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File file = new File(absolute);
        if (!file.exists()) {
            return "文件不存在：" + absolute;
        }
        if (file.isDirectory()) {
            return "这是一个目录，请用 list_dir 查看内容：" + absolute;
        }
        TextFile.Content content = TextFile.load(file, TextFile.TOOL_READ_LIMIT);
        if (content.binary) {
            return "这是二进制文件（" + content.size + " 字节），不能按文本读取。"
                    + "可以在 run_linux_command 里用 file / xxd / strings 等命令分析。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("路径：").append(file.getAbsolutePath()).append('\n');
        sb.append("编码：").append(content.charset.name()).append('\n');
        sb.append("大小：").append(content.size).append(" 字节");
        if (content.truncated) {
            sb.append("（文件较大，仅读取前 256KB）");
        }
        sb.append("\n\n").append(content.text);
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String writeFile(JSONObject args) throws Exception {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        String content = args.optString("content", "");
        if (content.length() > TextFile.WRITE_LIMIT) {
            return "内容太长（" + content.length() + " 字符），单次最多写入 1MB。请拆分成多个文件或分段写入。";
        }
        File file = new File(absolute);
        if (file.isDirectory()) {
            return "目标是目录，不能写入：" + absolute;
        }
        long bytes = TextFile.save(file, content, java.nio.charset.StandardCharsets.UTF_8);
        return "已写入 " + bytes + " 字节到 " + file.getAbsolutePath() + "（UTF-8）。";
    }

    private String createDir(JSONObject args) throws Exception {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File dir = new File(absolute);
        if (dir.isDirectory()) {
            return "目录已存在：" + dir.getAbsolutePath();
        }
        if (dir.exists()) {
            return "同名文件已存在，无法创建目录：" + dir.getAbsolutePath();
        }
        if (dir.mkdirs()) {
            return "已创建目录：" + dir.getAbsolutePath();
        }
        return "创建目录失败（权限不足）：" + dir.getAbsolutePath();
    }

    private String deleteFile(JSONObject args) throws Exception {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File target = new File(absolute);
        if (!target.exists()) {
            return "文件或目录不存在：" + target.getAbsolutePath();
        }
        if (!isSafeToDelete(target)) {
            return "出于安全考虑，拒绝删除该路径（只能删除手机存储或应用 home 里的内容）："
                    + target.getAbsolutePath();
        }
        boolean recursive = args.optBoolean("recursive", true);
        if (target.isDirectory() && !recursive) {
            return "目标是目录，需要 recursive=true 才能删除。";
        }
        boolean ok = deleteRecursively(target);
        return ok ? "已删除：" + target.getAbsolutePath()
                : "删除失败（权限不足或被占用）：" + target.getAbsolutePath();
    }

    private boolean isSafeToDelete(File file) {
        try {
            String path = file.getCanonicalPath();
            File external = AlpineExec.externalRoot().getCanonicalFile();
            File appExternal = context.getExternalFilesDir(null);
            File linuxHome = AlpineRuntime.getHomeDir(context).getCanonicalFile();
            return isUnder(path, external.getAbsolutePath())
                    || (appExternal != null && isUnder(path, appExternal.getCanonicalPath()))
                    || isUnder(path, linuxHome.getAbsolutePath());
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isUnder(String path, String root) {
        return path != null && root != null
                && !path.equals(root)
                && path.startsWith(root + File.separator);
    }

    private static boolean deleteRecursively(File file) {
        if (file == null) {
            return false;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return file.delete();
    }

    private String openFile(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File file = new File(absolute);
        if (!file.exists()) {
            return "文件不存在：" + absolute;
        }
        if (file.isDirectory()) {
            return "目标是目录，请用 list_dir 查看内容。";
        }
        try {
            Uri uri = FileProvider.getUriForFile(context,
                    context.getPackageName() + ".fileprovider", file);
            String mime = guessMimeType(file.getName());
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return "已请求系统打开：" + file.getName() + "（" + mime + "）。";
        } catch (Exception e) {
            return "打开失败（可能没有能处理该类型的 App）：" + e.getMessage();
        }
    }

    private static String guessMimeType(String fileName) {
        if (fileName == null) {
            return "application/octet-stream";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot >= 0 && dot < fileName.length() - 1) {
            String extension = fileName.substring(dot + 1).toLowerCase();
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            if (mime != null && !mime.isEmpty()) {
                return mime;
            }
        }
        return "application/octet-stream";
    }

    private String listDir(JSONObject args) throws Exception {
        String absolute = resolvePath(args.optString("path", ""));
        File dir = absolute.isEmpty() ? AlpineExec.externalRoot() : new File(absolute);
        if (!dir.exists()) {
            return "目录不存在：" + dir.getAbsolutePath();
        }
        if (!dir.isDirectory()) {
            return "不是目录：" + dir.getAbsolutePath();
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return "没有权限读取该目录：" + dir.getAbsolutePath();
        }
        List<File> entries = new ArrayList<>(Arrays.asList(children));
        Collections.sort(entries, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                return a.getName().toLowerCase(Locale.ROOT)
                        .compareTo(b.getName().toLowerCase(Locale.ROOT));
            }
        });
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("目录：").append(dir.getAbsolutePath()).append('\n');
        int shown = 0;
        for (File child : entries) {
            if (shown >= MAX_LIST_ENTRIES) {
                sb.append("…（还有 ").append(entries.size() - shown).append(" 项未显示）\n");
                break;
            }
            sb.append(child.isDirectory() ? "d " : "- ");
            sb.append(child.getName());
            if (child.isDirectory()) {
                sb.append('/');
            } else {
                sb.append("  ").append(child.length()).append("B");
            }
            sb.append("  ").append(format.format(new Date(child.lastModified()))).append('\n');
            shown++;
        }
        if (entries.isEmpty()) {
            sb.append("（空目录）\n");
        }
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    // ==================== 应用相关工具 ====================

    private String listInstalledApps(JSONObject args) {
        boolean includeSystem = args.optBoolean("include_system", false);
        AppInventory.Result inventory = AppInventory.load(context);
        List<String> lines = new ArrayList<>();
        for (AppInventory.AppEntry entry : inventory.apps) {
            if (!includeSystem && entry.system) {
                continue;
            }
            lines.add(entry.label + " | " + entry.packageName
                    + (entry.version == null || entry.version.isEmpty() ? "" : " | v" + entry.version));
        }
        StringBuilder sb = new StringBuilder();
        sb.append("已安装应用（").append(includeSystem ? "含系统应用" : "仅用户应用").append("）：")
                .append(lines.size()).append(" 个");
        if (inventory.shellFallback) {
            sb.append("（PackageManager 枚举受限，已用 pm 命令读取）");
        }
        sb.append('\n');
        int limit = Math.min(lines.size(), MAX_LIST_ENTRIES);
        for (int i = 0; i < limit; i++) {
            sb.append(lines.get(i)).append('\n');
        }
        if (lines.size() > limit) {
            sb.append("…（还有 ").append(lines.size() - limit).append(" 个未显示）\n");
        }
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String launchApp(JSONObject args) {
        String packageName = args.optString("package", "").trim();
        if (packageName.isEmpty()) {
            return "缺少 package 参数（应用包名）。";
        }
        PackageManager pm = context.getPackageManager();
        Intent intent = null;
        try {
            intent = pm.getLaunchIntentForPackage(packageName);
        } catch (Exception ignored) {
        }
        if (intent == null) {
            String component = AppInventory.resolveLauncherComponent(packageName);
            if (component != null) {
                int slash = component.indexOf('/');
                if (slash > 0) {
                    String pkg = component.substring(0, slash);
                    String cls = component.substring(slash + 1);
                    if (cls.startsWith(".")) {
                        cls = pkg + cls;
                    }
                    intent = new Intent();
                    intent.setClassName(pkg, cls);
                }
            }
        }
        if (intent == null) {
            return "找不到可启动的应用：" + packageName
                    + "（包名是否正确？部分系统应用没有启动界面）。";
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (Exception e) {
            return "启动失败：" + e.getMessage();
        }
        String label = packageName;
        try {
            label = pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString();
        } catch (Exception ignored) {
        }
        return "已启动：" + label + "（" + packageName + "）。";
    }

    // ==================== 网页读取 ====================

    private String fetchWebPage(JSONObject args) {
        String url = args.optString("url", "").trim();
        if (url.isEmpty()) {
            return "缺少 url 参数。";
        }
        int maxChars = args.optInt("max_chars", 6000);
        try {
            WebPageFetcher.Page page = WebPageFetcher.fetch(url, maxChars);
            StringBuilder sb = new StringBuilder();
            if (page.title != null && !page.title.isEmpty()) {
                sb.append("标题：").append(page.title).append('\n');
            }
            sb.append("网址：").append(page.url).append("\n\n");
            sb.append(page.text.isEmpty() ? "（页面没有可读文本）" : page.text);
            return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
        } catch (Exception e) {
            return "读取网页失败：" + e.getMessage();
        }
    }

    // ==================== 路径 / JSON 辅助 ====================

    /** 把 ~/xxx、相对路径统一成绝对路径（相对路径基于手机存储根目录） */
    String resolvePath(String raw) {
        if (raw == null) {
            return "";
        }
        String path = raw.trim();
        if (path.isEmpty()) {
            return "";
        }
        File root = AlpineExec.externalRoot();
        if ("~".equals(path)) {
            return root.getAbsolutePath();
        }
        if (path.startsWith("~/")) {
            return new File(root, path.substring(2)).getAbsolutePath();
        }
        if (path.startsWith("/")) {
            return path;
        }
        return new File(root, path).getAbsolutePath();
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        int head = maxChars * 8 / 10;
        int tail = maxChars - head;
        return text.substring(0, head)
                + "\n…（内容过长，中间省略 " + (text.length() - maxChars) + " 个字符）…\n"
                + text.substring(text.length() - tail);
    }

    private static JSONObject tool(String name, String description, JSONObject parameters) {
        JSONObject function = new JSONObject();
        put(function, "name", name);
        put(function, "description", description);
        put(function, "parameters", parameters);
        JSONObject tool = new JSONObject();
        put(tool, "type", "function");
        put(tool, "function", function);
        return tool;
    }

    private static JSONObject schemaObject() {
        JSONObject schema = new JSONObject();
        put(schema, "type", "object");
        return schema;
    }

    private static JSONObject stringProperty(String description) {
        JSONObject property = new JSONObject();
        put(property, "type", "string");
        put(property, "description", description);
        return property;
    }

    private static JSONObject integerProperty(String description) {
        JSONObject property = new JSONObject();
        put(property, "type", "integer");
        put(property, "description", description);
        return property;
    }

    private static JSONObject booleanProperty(String description) {
        JSONObject property = new JSONObject();
        put(property, "type", "boolean");
        put(property, "description", description);
        return property;
    }

    private static JSONObject object(String key1, JSONObject value1) {
        JSONObject result = new JSONObject();
        put(result, key1, value1);
        return result;
    }

    private static JSONObject object(String key1, JSONObject value1,
                                     String key2, JSONObject value2) {
        JSONObject result = new JSONObject();
        put(result, key1, value1);
        put(result, key2, value2);
        return result;
    }

    private static JSONObject object(String key1, JSONObject value1,
                                     String key2, JSONObject value2,
                                     String key3, JSONObject value3) {
        JSONObject result = object(key1, value1, key2, value2);
        put(result, key3, value3);
        return result;
    }

    private static JSONArray arrayOf(String... values) {
        JSONArray array = new JSONArray();
        for (String value : values) {
            array.put(value);
        }
        return array;
    }

    private static void put(JSONObject object, String key, Object value) {
        try {
            object.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException("构建 JSON 失败：" + e.getMessage(), e);
        }
    }

    private static void putObject(JSONObject object, String key, JSONObject value) {
        put(object, key, value);
    }

    private static void putArray(JSONObject object, String key, JSONArray value) {
        put(object, key, value);
    }
}
