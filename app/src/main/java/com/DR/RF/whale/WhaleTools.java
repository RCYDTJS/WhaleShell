package com.DR.RF.whale;

import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import com.DR.RF.filelogic.AppInventory;
import com.DR.RF.filelogic.TextFile;
import com.DR.RF.terminal.AlpineExec;
import com.DR.RF.terminal.AlpineRuntime;
import com.DR.RF.terminal.DangerGuard;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Whale（AI）可以调用的工具集：内置 Linux 命令、文件读取/写入、目录浏览、子智能体。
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
    public static final String TOOL_LIST_IMAGES = "list_images";
    public static final String TOOL_IMAGE_INFO = "image_info";
    public static final String TOOL_COPY_FILE = "copy_file";
    public static final String TOOL_MOVE_FILE = "move_file";
    public static final String TOOL_RENAME_FILE = "rename_file";
    public static final String TOOL_SET_WALLPAPER = "set_wallpaper";
    public static final String TOOL_RUN_SUBAGENT = "run_subagent";

    /** 子智能体最多几轮“思考 + 工具调用” */
    private static final int MAX_SUBAGENT_ROUNDS = 6;
    /** 一次提问里最多启动几个子智能体，避免费用失控 */
    private static final int MAX_SUBAGENTS_PER_TURN = 2;
    /** 只允许「主智能体 → 子智能体」一层，子智能体不能再往下分 */
    private static final int MAX_SUBAGENT_DEPTH = 1;

    /** 可识别的图片扩展名（小写，不带点） */
    private static final String[] IMAGE_EXTENSIONS = {
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif"
    };

    /** 单次返回给模型的输出上限（字符） */
    private static final int MODEL_OUTPUT_LIMIT = 8000;
    private static final int MAX_LIST_ENTRIES = 300;

    private final Context context;
    private final AlpineExec exec;
    /** 子智能体要用同一个 Key 发请求；为空时不出现在工具列表里 */
    private final String apiKey;
    /** 0 = 主智能体，1 = 子智能体（不能再往下分） */
    private final int depth;
    private final AtomicInteger subAgentRuns = new AtomicInteger();

    public WhaleTools(Context context, AlpineExec exec) {
        this(context, exec, null, 0);
    }

    public WhaleTools(Context context, AlpineExec exec, String apiKey, int depth) {
        this.context = context.getApplicationContext();
        this.exec = exec;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.depth = depth;
    }

    /** 当前会话可用的工具；没有 API Key（或已经是子智能体）时不提供 run_subagent */
    public JSONArray definitionsForModel() {
        boolean withSubAgent = !apiKey.isEmpty() && depth < MAX_SUBAGENT_DEPTH;
        return definitions(withSubAgent);
    }

    /** 工具定义（每次新建，避免 JSONArray 被复用修改） */
    public static JSONArray definitions() {
        return definitions(true);
    }

    /**
     * @param includeSubAgent 是否包含 run_subagent（子智能体自己的工具列表里不能有这个）
     */
    public static JSONArray definitions(boolean includeSubAgent) {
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

        JSONObject listImagesParams = schemaObject();
        putObject(listImagesParams, "properties", object(
                "path", stringProperty("要搜索的目录，默认手机存储的 Pictures；也可以填 ~/DCIM 等。"),
                "recursive", booleanProperty("是否递归搜索子目录，默认 false（只看当前目录）。"),
                "max_results", integerProperty("最多返回多少张，默认 60，最大 200。")
        ));
        putArray(listImagesParams, "required", arrayOf());
        tools.put(tool(TOOL_LIST_IMAGES,
                "列出目录里的图片文件（jpg/png/webp/gif/bmp/heic），返回路径、分辨率、大小、修改时间。"
                        + "用于找图、整理相册、按时间/大小筛选。",
                listImagesParams));

        JSONObject imageInfoParams = schemaObject();
        putObject(imageInfoParams, "properties", object(
                "path", stringProperty("图片文件路径（绝对路径，或 ~/xxx）。")
        ));
        putArray(imageInfoParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_IMAGE_INFO,
                "查看一张图片的详细信息：格式、分辨率、大小、修改时间、所在目录。",
                imageInfoParams));

        JSONObject copyParams = schemaObject();
        putObject(copyParams, "properties", object(
                "source", stringProperty("源文件路径（绝对路径，或 ~/xxx）。"),
                "target", stringProperty("目标路径：可以是完整的新文件名，也可以是一个已存在的目录（会保留原文件名）。"),
                "overwrite", booleanProperty("目标已存在时是否覆盖，默认 false。")
        ));
        putArray(copyParams, "required", arrayOf("source", "target"));
        tools.put(tool(TOOL_COPY_FILE,
                "复制文件（图片、文档等都行），保留原文件。适合备份、整理图片到新文件夹。",
                copyParams));

        JSONObject moveParams = schemaObject();
        putObject(moveParams, "properties", object(
                "source", stringProperty("源文件路径（绝对路径，或 ~/xxx）。"),
                "target", stringProperty("目标路径：可以是完整的新文件名，也可以是一个已存在的目录（会保留原文件名）。"),
                "overwrite", booleanProperty("目标已存在时是否覆盖，默认 false。")
        ));
        putArray(moveParams, "required", arrayOf("source", "target"));
        tools.put(tool(TOOL_MOVE_FILE,
                "移动文件（同盘是重命名，跨盘会自动复制后删除源文件）。适合把图片归到不同相册目录。",
                moveParams));

        JSONObject renameParams = schemaObject();
        putObject(renameParams, "properties", object(
                "path", stringProperty("要重命名的文件路径。"),
                "new_name", stringProperty("新的文件名（只写名字，不能包含 /，需要自己带扩展名，如 IMG_001.jpg）。")
        ));
        putArray(renameParams, "required", arrayOf("path", "new_name"));
        tools.put(tool(TOOL_RENAME_FILE,
                "给文件重命名（保持在同一目录）。适合整理照片文件名。",
                renameParams));

        JSONObject wallpaperParams = schemaObject();
        putObject(wallpaperParams, "properties", object(
                "path", stringProperty("要设为壁纸的图片路径。")
        ));
        putArray(wallpaperParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_SET_WALLPAPER,
                "把一张图片设置为手机桌面壁纸（会立即生效，执行前先向用户确认）。",
                wallpaperParams));

        if (includeSubAgent) {
            JSONObject subParams = schemaObject();
            putObject(subParams, "properties", object(
                    "task", stringProperty("交给子智能体的完整任务描述。它看不到当前对话，"
                            + "要把背景、文件绝对路径、目标写清楚，例如「读取 /sdcard/Download/报告.txt，"
                            + "总结出 3 条结论和所有日期」。"),
                    "focus", stringProperty("可选：希望子智能体重点给出什么（例如只返回文件清单、只返回结论）。"),
                    "max_rounds", integerProperty("子智能体最多执行几轮，默认 4，最大 6。")
            ));
            putArray(subParams, "required", arrayOf("task"));
            tools.put(tool(TOOL_RUN_SUBAGENT,
                    "把一件相对独立的小任务交给子智能体去做：它有自己的对话上下文，"
                            + "能自己调用文件/命令工具，最后只把结论交回来，不占用当前对话的上下文。"
                            + "适合：批量分析多个文件、把一个目录整理成摘要、查资料后对比、需要大量试错和中间输出的任务。"
                            + "一次提问最多用 2 次，子智能体不能再创建子智能体。",
                    subParams));
        }

        android.util.Log.d("WhaleTools", "tool definitions: " + tools.length());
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
            if (TOOL_LIST_IMAGES.equals(name)) {
                return listImages(arguments);
            }
            if (TOOL_IMAGE_INFO.equals(name)) {
                return imageInfo(arguments);
            }
            if (TOOL_COPY_FILE.equals(name)) {
                return copyFile(arguments);
            }
            if (TOOL_MOVE_FILE.equals(name)) {
                return moveFile(arguments);
            }
            if (TOOL_RENAME_FILE.equals(name)) {
                return renameFile(arguments);
            }
            if (TOOL_SET_WALLPAPER.equals(name)) {
                return setWallpaper(arguments);
            }
            if (TOOL_RUN_SUBAGENT.equals(name)) {
                return runSubAgent(arguments);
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
        DangerGuard.Risk risk = DangerGuard.check(command, true);
        if (risk != null) {
            return "已拦截危险命令（" + risk.title + "）：" + risk.detail
                    + "\n为了安全，AI 不会执行会清空根目录、手机存储或 App 数据的命令；"
                    + "如果确实需要，请让用户在「终端」页手动输入，并在确认弹窗里点「仍要执行」。";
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
        if (!isAllowedPath(target)) {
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

    private boolean isAllowedPath(File file) {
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

    // ==================== 图片与文件整理 ====================

    /** 收集目录里的图片；返回实际扫描的条目数，用于判断是否超限 */
    private static int collectImages(File dir, boolean recursive, List<File> out, int max) {
        ArrayDeque<File> queue = new ArrayDeque<>();
        queue.add(dir);
        int scanned = 0;
        int visitedDirs = 0;
        while (!queue.isEmpty() && out.size() < max && scanned < 20000 && visitedDirs < 500) {
            File current = queue.poll();
            visitedDirs++;
            File[] children = current.listFiles();
            if (children == null) {
                continue;
            }
            for (File child : children) {
                scanned++;
                if (child.isHidden()) {
                    continue;
                }
                if (child.isDirectory()) {
                    // 跳过 Android/ 这种巨大的隐藏数据目录，递归时才继续
                    if (recursive && !"Android".equalsIgnoreCase(child.getName())) {
                        queue.add(child);
                    }
                } else if (isImageFile(child)) {
                    out.add(child);
                    if (out.size() >= max) {
                        break;
                    }
                }
            }
        }
        return scanned;
    }

    private String listImages(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        File start;
        if (absolute.isEmpty()) {
            start = new File(AlpineExec.externalRoot(), "Pictures");
            if (!start.isDirectory()) {
                start = AlpineExec.externalRoot();
            }
        } else {
            start = new File(absolute);
        }
        if (!start.exists()) {
            return "目录不存在：" + start.getAbsolutePath();
        }
        if (start.isFile()) {
            return isImageFile(start) ? describeImage(start) : "这不是图片文件：" + start.getAbsolutePath();
        }
        if (!start.isDirectory()) {
            return "路径不可用：" + start.getAbsolutePath();
        }
        boolean recursive = args.optBoolean("recursive", false);
        int max = args.optInt("max_results", 60);
        max = Math.max(1, Math.min(max, 200));

        List<File> images = new ArrayList<>();
        int scanned = collectImages(start, recursive, images, max);
        Collections.sort(images, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });

        StringBuilder sb = new StringBuilder();
        sb.append("目录：").append(start.getAbsolutePath())
                .append(recursive ? "（含子目录）" : "（仅当前目录）").append('\n');
        if (images.isEmpty()) {
            sb.append("没有找到图片（扫描了 ").append(scanned).append(" 个条目）。\n");
            sb.append("提示：相册通常在 ~/DCIM、~/Pictures、~/Download。");
            return sb.toString();
        }
        sb.append("找到 ").append(images.size()).append(" 张图片");
        if (images.size() >= max) {
            sb.append("（已达上限 ").append(max).append("，可调大 max_results）");
        }
        sb.append("：\n");
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (File image : images) {
            int[] size = readImageSize(image);
            sb.append("- ").append(image.getAbsolutePath());
            if (size != null) {
                sb.append(" | ").append(size[0]).append('x').append(size[1]);
            }
            sb.append(" | ").append(humanSize(image.length()));
            sb.append(" | ").append(format.format(new Date(image.lastModified())));
            sb.append('\n');
        }
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String imageInfo(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File file = new File(absolute);
        if (!file.exists()) {
            return "文件不存在：" + absolute;
        }
        if (file.isDirectory()) {
            return "这是目录，请用 list_images 查看里面的图片：" + absolute;
        }
        if (!isImageFile(file)) {
            return "不是支持的图片格式（支持 jpg/jpeg/png/webp/gif/bmp/heic/heif/avif）：" + absolute;
        }
        return describeImage(file);
    }

    private String describeImage(File file) {
        int[] size = readImageSize(file);
        BitmapFactory.Options options = decodeOptions(file);
        StringBuilder sb = new StringBuilder();
        sb.append("路径：").append(file.getAbsolutePath()).append('\n');
        if (size != null) {
            sb.append("分辨率：").append(size[0]).append(" x ").append(size[1]).append('\n');
            sb.append("宽高比：").append(String.format(Locale.ROOT, "%.2f",
                    size[1] == 0 ? 0 : size[0] / (double) size[1])).append('\n');
        } else {
            sb.append("分辨率：无法读取（可能是损坏的文件或不支持的格式）\n");
        }
        if (options != null && options.outMimeType != null) {
            sb.append("格式：").append(options.outMimeType).append('\n');
        }
        sb.append("大小：").append(humanSize(file.length()))
                .append("（").append(file.length()).append(" 字节）\n");
        sb.append("修改时间：")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                        .format(new Date(file.lastModified()))).append('\n');
        File parent = file.getParentFile();
        if (parent != null) {
            sb.append("所在目录：").append(parent.getAbsolutePath());
        }
        return sb.toString();
    }

    /** 读取图片宽高，失败返回 null */
    private static int[] readImageSize(File file) {
        BitmapFactory.Options options = decodeOptions(file);
        if (options == null || options.outWidth <= 0 || options.outHeight <= 0) {
            return null;
        }
        return new int[]{options.outWidth, options.outHeight};
    }

    private static BitmapFactory.Options decodeOptions(File file) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            return options;
        } catch (Exception e) {
            return null;
        }
    }

    private String copyFile(JSONObject args) {
        String sourcePath = resolvePath(args.optString("source", ""));
        String targetPath = resolvePath(args.optString("target", ""));
        if (sourcePath.isEmpty() || targetPath.isEmpty()) {
            return "缺少 source 或 target 参数。";
        }
        File source = new File(sourcePath);
        if (!source.exists()) {
            return "源文件不存在：" + source.getAbsolutePath();
        }
        if (source.isDirectory()) {
            return "暂不支持复制整个目录，请逐个文件复制，或用 run_linux_command 的 cp -r。";
        }
        File target = resolveTarget(source, targetPath);
        if (!isAllowedPath(source) || !isAllowedPath(target)) {
            return "出于安全考虑，只能在手机存储或应用 home 里复制文件。";
        }
        boolean overwrite = args.optBoolean("overwrite", false);
        if (target.exists()) {
            if (!overwrite) {
                return "目标已存在：" + target.getAbsolutePath() + "（需要覆盖请传 overwrite=true）";
            }
            if (!target.delete()) {
                return "目标已存在且无法覆盖：" + target.getAbsolutePath();
            }
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return "无法创建目标目录：" + parent.getAbsolutePath();
        }
        try {
            copyFileContents(source, target);
        } catch (Exception e) {
            target.delete();
            return "复制失败：" + e.getMessage();
        }
        return "已复制：" + source.getAbsolutePath() + " → " + target.getAbsolutePath()
                + "（" + humanSize(target.length()) + "）";
    }

    private String moveFile(JSONObject args) {
        String sourcePath = resolvePath(args.optString("source", ""));
        String targetPath = resolvePath(args.optString("target", ""));
        if (sourcePath.isEmpty() || targetPath.isEmpty()) {
            return "缺少 source 或 target 参数。";
        }
        File source = new File(sourcePath);
        if (!source.exists()) {
            return "源文件不存在：" + source.getAbsolutePath();
        }
        if (source.isDirectory()) {
            return "暂不支持移动整个目录，请逐个文件移动，或用 run_linux_command 的 mv。";
        }
        File target = resolveTarget(source, targetPath);
        if (!isAllowedPath(source) || !isAllowedPath(target)) {
            return "出于安全考虑，只能在手机存储或应用 home 里移动文件。";
        }
        boolean overwrite = args.optBoolean("overwrite", false);
        if (target.exists()) {
            if (!overwrite) {
                return "目标已存在：" + target.getAbsolutePath() + "（需要覆盖请传 overwrite=true）";
            }
            if (!target.delete()) {
                return "目标已存在且无法覆盖：" + target.getAbsolutePath();
            }
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return "无法创建目标目录：" + parent.getAbsolutePath();
        }
        if (source.renameTo(target)) {
            return "已移动：" + source.getAbsolutePath() + " → " + target.getAbsolutePath();
        }
        // 跨分区时 renameTo 会失败，退回复制后删除
        try {
            copyFileContents(source, target);
        } catch (Exception e) {
            target.delete();
            return "移动失败：" + e.getMessage();
        }
        if (!source.delete()) {
            return "已复制到 " + target.getAbsolutePath() + "，但源文件删除失败（可能被占用）。";
        }
        return "已移动（跨分区，复制后删除源文件）：" + target.getAbsolutePath();
    }

    private String renameFile(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        String newName = args.optString("new_name", "").trim();
        if (absolute.isEmpty() || newName.isEmpty()) {
            return "缺少 path 或 new_name 参数。";
        }
        if (newName.contains("/") || newName.contains("\\") || ".".equals(newName) || "..".equals(newName)) {
            return "new_name 只能是文件名，不能包含 / 或 \\。";
        }
        File source = new File(absolute);
        if (!source.exists()) {
            return "文件不存在：" + source.getAbsolutePath();
        }
        File parent = source.getParentFile();
        if (parent == null) {
            return "无法重命名根目录下的文件：" + source.getAbsolutePath();
        }
        if (newName.equals(source.getName())) {
            return "新名字和原名相同，没有改动。";
        }
        File target = new File(parent, newName);
        if (!isAllowedPath(target)) {
            return "出于安全考虑，只能重命名手机存储或应用 home 里的文件。";
        }
        if (target.exists()) {
            return "同目录下已存在同名文件：" + target.getAbsolutePath();
        }
        if (!source.renameTo(target)) {
            return "重命名失败（权限不足或文件被占用）：" + source.getAbsolutePath();
        }
        return "已重命名：" + source.getName() + " → " + newName;
    }

    private String setWallpaper(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File file = new File(absolute);
        if (!file.isFile()) {
            return "图片不存在：" + absolute;
        }
        if (!isImageFile(file)) {
            return "不是支持的图片格式：" + absolute;
        }
        BitmapFactory.Options bounds = decodeOptions(file);
        if (bounds == null || bounds.outWidth <= 0) {
            return "无法解码这张图片（可能已损坏）：" + absolute;
        }
        int sample = 1;
        int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxSide / sample > 2400) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap = null;
        try {
            bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            if (bitmap == null) {
                return "无法解码这张图片（格式可能不受支持）：" + absolute;
            }
            WallpaperManager manager = WallpaperManager.getInstance(context);
            manager.setBitmap(bitmap);
            return "已把「" + file.getName() + "」设为桌面壁纸（"
                    + bitmap.getWidth() + " x " + bitmap.getHeight() + "）。";
        } catch (SecurityException e) {
            return "没有设置壁纸的权限（SET_WALLPAPER），无法执行。";
        } catch (Exception e) {
            return "设置壁纸失败：" + e.getMessage();
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    // ==================== 子智能体 ====================

    /**
     * 主智能体调用：新建一个只带文件/命令工具的子智能体跑完子任务，返回它的结论。
     * 子智能体看不到当前对话，所以任务描述必须自包含。
     */
    private String runSubAgent(JSONObject args) {
        if (apiKey.isEmpty()) {
            return "当前没有可用的 DeepSeek API Key，无法启动子智能体。";
        }
        if (depth >= MAX_SUBAGENT_DEPTH) {
            return "子智能体不能再创建子智能体，请自己完成这个任务。";
        }
        int used = subAgentRuns.incrementAndGet();
        if (used > MAX_SUBAGENTS_PER_TURN) {
            return "这次提问已经启动过 " + MAX_SUBAGENTS_PER_TURN + " 个子智能体了，剩下的部分请自己完成。";
        }
        String task = args.optString("task", "").trim();
        if (task.isEmpty()) {
            return "缺少 task 参数：请写清楚要子智能体做什么（它看不到当前对话）。";
        }
        String focus = args.optString("focus", "").trim();
        int rounds = args.optInt("max_rounds", 4);
        rounds = Math.max(1, Math.min(rounds, MAX_SUBAGENT_ROUNDS));

        final WhaleTools child = new WhaleTools(context, exec, apiKey, depth + 1);
        JSONArray childTools = definitions(false);
        String result = SubAgent.run(apiKey, task, focus, rounds, childTools,
                new SubAgent.ToolHandler() {
                    @Override
                    public String execute(String name, String arguments) {
                        if (TOOL_RUN_SUBAGENT.equals(name)) {
                            return "子智能体不能再创建子智能体。";
                        }
                        return child.execute(name, arguments);
                    }
                }, deviceBrief());
        return result;
    }

    /** 给子智能体一句话环境说明，避免它猜路径 */
    private String deviceBrief() {
        String backend;
        if (exec == null) {
            backend = "未初始化";
        } else if (exec.isPrepared()) {
            backend = exec.getBackendLabel();
        } else {
            backend = "首次执行命令时自动准备（优先 Alpine，失败回退系统 Shell）";
        }
        return "运行环境：Android API " + android.os.Build.VERSION.SDK_INT
                + "；手机存储根目录 " + AlpineExec.externalRoot().getAbsolutePath()
                + "（文件工具里 ~ 就表示它）；命令后端：" + backend + "。";
    }

    /** 目标参数是已存在的目录时，保留源文件名 */
    private static File resolveTarget(File source, String targetPath) {
        File target = new File(targetPath);
        if (target.isDirectory()) {
            return new File(target, source.getName());
        }
        return target;
    }

    private static void copyFileContents(File source, File target) throws Exception {
        FileInputStream input = null;
        FileOutputStream output = null;
        try {
            input = new FileInputStream(source);
            output = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            output.flush();
        } finally {
            closeQuietly(output);
            closeQuietly(input);
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean isImageName(String name) {
        if (name == null) {
            return false;
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return false;
        }
        String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        for (String supported : IMAGE_EXTENSIONS) {
            if (supported.equals(extension)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isImageFile(File file) {
        return file != null && file.isFile() && isImageName(file.getName());
    }

    static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + "B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1fKB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1fMB", bytes / (1024.0 * 1024.0));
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
