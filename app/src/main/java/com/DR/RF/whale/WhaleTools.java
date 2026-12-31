package com.DR.RF.whale;

import android.app.WallpaperManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Environment;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import com.DR.RF.filelogic.AppInventory;
import com.DR.RF.filelogic.AppTools;
import com.DR.RF.filelogic.ArchiveManager;
import com.DR.RF.filelogic.DuplicateFinder;
import com.DR.RF.filelogic.FileFinder;
import com.DR.RF.filelogic.FileInspector;
import com.DR.RF.filelogic.FileSort;
import com.DR.RF.filelogic.MediaSupport;
import com.DR.RF.filelogic.MediaTools;
import com.DR.RF.filelogic.ScanListener;
import com.DR.RF.filelogic.StorageAnalyzer;
import com.DR.RF.filelogic.SystemStatusTools;
import com.DR.RF.filelogic.TextFile;
import com.DR.RF.filelogic.TextEditEngine;
import com.DR.RF.filelogic.TrashManager;
import com.DR.RF.filelogic.TrashRoots;
import com.DR.RF.download.DownloadCenter;
import com.DR.RF.download.DownloadService;
import com.DR.RF.download.DownloadUtils;
import com.DR.RF.download.MultiThreadDownloader;
import com.DR.RF.pan.PanClient;
import com.DR.RF.pan.PanDownloadTarget;
import com.DR.RF.pan.PanEntry;
import com.DR.RF.pan.PanException;
import com.DR.RF.pan.PanLink;
import com.DR.RF.pan.PanShare;
import com.DR.RF.terminal.AlpineExec;
import com.DR.RF.terminal.AlpineRuntime;
import com.DR.RF.terminal.AlpineStorage;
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
    // 0.1.17.0 新增：详情与校验 / 存储分析 / 重复文件 / 回收站
    public static final String TOOL_GET_FILE_INFO = "get_file_info";
    public static final String TOOL_STORAGE_SUMMARY = "storage_summary";
    public static final String TOOL_FIND_DUPLICATES = "find_duplicate_files";
    public static final String TOOL_TRASH_FILE = "trash_file";
    public static final String TOOL_LIST_TRASH = "list_trash";
    public static final String TOOL_RESTORE_TRASH = "restore_trash";
    // 0.1.25.0 新增：清空回收站 / 彻底删除回收站单项 / 读取剪贴板
    public static final String TOOL_EMPTY_TRASH = "empty_trash";
    public static final String TOOL_DELETE_TRASH_ITEM = "delete_trash_item";
    public static final String TOOL_READ_CLIPBOARD = "read_clipboard";
    public static final String TOOL_WRITE_CLIPBOARD = "write_clipboard";
    // 0.1.18.0 新增：压缩/解压、搜索、文本精细编辑、媒体处理、包管理、系统状态
    public static final String TOOL_COMPRESS_FILES = "compress_files";
    public static final String TOOL_EXTRACT_ARCHIVE = "extract_archive";
    public static final String TOOL_SEARCH_FILES = "search_files";
    public static final String TOOL_EDIT_FILE = "edit_file";
    public static final String TOOL_PROCESS_IMAGE = "process_image";
    public static final String TOOL_MEDIA_INFO = "media_info";
    public static final String TOOL_GET_APP_INFO = "get_app_info";
    public static final String TOOL_INSTALL_APK = "install_apk";
    public static final String TOOL_UNINSTALL_APP = "uninstall_app";
    public static final String TOOL_OPEN_APP_SETTINGS = "open_app_settings";
    public static final String TOOL_SYSTEM_STATUS = "system_status";
    public static final String TOOL_DOWNLOAD_URL = "download_url";
    public static final String TOOL_LIST_DOWNLOADS = "list_downloads";
    public static final String TOOL_PAUSE_DOWNLOAD = "pause_download";
    public static final String TOOL_RESUME_DOWNLOAD = "resume_download";
    public static final String TOOL_CANCEL_DOWNLOAD = "cancel_download";
    public static final String TOOL_PARSE_PAN_SHARE = "parse_pan_share";
    public static final String TOOL_DOWNLOAD_PAN_FILE = "download_pan_file";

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
                "command", stringProperty("要执行的 shell 命令。可以直接用 apk、python3、gcc、ls、cat 等 Alpine 里的命令；"
                        + "手机存储路径可写 /mnt/sdcard/...，也可直接写 /sdcard/... 或 /storage/emulated/0/...（会自动映射）。"),
                "cwd", stringProperty("工作目录（Alpine 内路径，如 /home、/etc、/tmp、/mnt/sdcard/Download；/sdcard 别名也可用）。不填则沿用上次目录，首次为 /home。"),
                "timeout_seconds", integerProperty("超时时间（秒），默认 120，范围 5-600。")
        ));
        putArray(runParams, "required", arrayOf("command"));
        tools.put(tool(TOOL_RUN_COMMAND,
                "在内置的 Alpine Linux 虚拟机（proot）里执行一条 shell 命令，返回退出码、工作目录和输出。"
                        + "适合查看环境、处理文本、安装软件包（apk add）、运行脚本、读写手机存储等。"
                        + "手机主存储默认读写挂载在 Alpine 的 /mnt/sdcard，/sdcard 与 /storage/emulated/0 是它的软链接，"
                        + "命令里写 /sdcard/... 会自动映射；只读模式下 Alpine 的写入会被拒绝；"
                        + "关闭存储挂载或路径无法映射时会自动改用系统 Shell（返回的“后端”字段会注明）。若 Alpine 不可用也会改用系统 Shell。",
                runParams));

        JSONObject listParams = schemaObject();
        putObject(listParams, "properties", object(
                "path", stringProperty("要列出的目录。绝对路径，或 ~/xxx（~ 表示手机存储 /sdcard）。不填默认手机存储根目录。"),
                "sort_by", stringProperty("可选排序字段：name（名称，默认）/ size（大小）/ time（修改时间）/ type（扩展名）。文件夹始终排在文件前面。"),
                "order", stringProperty("可选排序方向：asc（升序，默认）/ desc（降序）。"),
                "show_hidden", booleanProperty("是否包含以 . 开头的隐藏文件，默认 true（保持旧行为）；只想看普通文件时可设 false。")
        ));
        putArray(listParams, "required", arrayOf());
        tools.put(tool(TOOL_LIST_DIR,
                "列出手机目录里的文件和子目录（名称、类型、大小、修改时间）。用于了解文件结构后再读写文件。"
                        + "可按名称 / 大小 / 时间 / 类型排序、升序或降序，并选择是否显示隐藏文件。",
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

        JSONObject infoParams = schemaObject();
        putObject(infoParams, "properties", object(
                "path", stringProperty("要查看的文件或文件夹路径（绝对路径，或 ~/xxx）。"),
                "sha256", booleanProperty("对文件是否计算 SHA-256（默认 false；需要校验文件完整性 / 对比是否相同文件时设 true）。文件夹会递归统计大小与数量。")
        ));
        putArray(infoParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_GET_FILE_INFO,
                "查看文件 / 文件夹详情：大小、修改时间、类型分类；文件可计算 SHA-256（用于校验下载 / 判断两个文件是否内容相同），"
                        + "文件夹会递归统计文件数、子文件夹数和总大小。",
                infoParams));

        JSONObject storageParams = schemaObject();
        putObject(storageParams, "properties", object(
                "path", stringProperty("要分析的目录，默认 ~（手机内部存储根目录）。"),
                "top_n", integerProperty("返回最大的文件 / 文件夹各多少项，默认 10，最大 30。")
        ));
        putArray(storageParams, "required", arrayOf());
        tools.put(tool(TOOL_STORAGE_SUMMARY,
                "分析一个目录的存储占用：总大小、文件 / 文件夹数量、按类型（图片/视频/音频/文档/压缩包/安装包/其他）占用、"
                        + "最大的文件与一级子文件夹。适合回答「手机空间被什么占了」「哪里有大文件」。只读扫描，不会删除任何文件；"
                        + "目录很大时最多扫描 12 万项 / 25 秒（宁可不完整也不卡死），结果会注明。",
                storageParams));

        JSONObject dupParams = schemaObject();
        putObject(dupParams, "properties", object(
                "path", stringProperty("要扫描的目录，默认 ~（手机内部存储根目录）。"),
                "min_size", integerProperty("只考虑不小于该字节数的文件，默认 1024（1KB）；传 0 表示包含所有非空文件。"),
                "max_groups", integerProperty("最多返回多少组重复文件，默认 20，最大 50。")
        ));
        putArray(dupParams, "required", arrayOf());
        tools.put(tool(TOOL_FIND_DUPLICATES,
                "查找目录中内容完全相同的重复文件：先按大小分组，再对候选计算 SHA-256，返回重复组（每组文件路径、大小、可释放空间）。"
                        + "只读，不会删除文件；结果多时只返回可释放空间最大的前 N 组（total_groups / duplicate_bytes 为总数）。"
                        + "清理前先向用户展示并确认；确认后可用 trash_file 把多余副本移入回收站（可恢复）。",
                dupParams));

        JSONObject trashParams = schemaObject();
        putObject(trashParams, "properties", object(
                "path", stringProperty("要移入回收站的文件或文件夹路径（绝对路径，或 ~/xxx）。")
        ));
        putArray(trashParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_TRASH_FILE,
                "把文件或文件夹移入 WhaleShell 回收站（不是永久删除；可在侧边栏「回收站」或 restore_trash 恢复）。"
                        + "执行前先向用户说明要移入什么；永久删除用 delete_file（危险，需用户确认）。",
                trashParams));

        JSONObject listTrashParams = schemaObject();
        putObject(listTrashParams, "properties", new JSONObject());
        putArray(listTrashParams, "required", arrayOf());
        tools.put(tool(TOOL_LIST_TRASH,
                "列出 WhaleShell 回收站里的项目：id、原文件名、原位置、删除时间、大小、是否文件夹。",
                listTrashParams));

        JSONObject restoreTrashParams = schemaObject();
        putObject(restoreTrashParams, "properties", object(
                "id", stringProperty("要恢复的回收站项目 id（来自 list_trash；如果回收站只有一项也可以留空）。")
        ));
        putArray(restoreTrashParams, "required", arrayOf());
        tools.put(tool(TOOL_RESTORE_TRASH,
                "把回收站里的一项恢复到原位置。若原位置已有同名文件，会自动改名为「name (已恢复).ext」，不会覆盖现有文件。",
                restoreTrashParams));

        JSONObject emptyTrashParams = schemaObject();
        putObject(emptyTrashParams, "properties", new JSONObject());
        putArray(emptyTrashParams, "required", arrayOf());
        tools.put(tool(TOOL_EMPTY_TRASH,
                "清空 WhaleShell 回收站：永久删除回收站里的全部项目（不可撤销，不进系统回收站）。"
                        + "这是危险操作；先调用 list_trash 向用户展示内容，并让用户明确确认后再执行。",
                emptyTrashParams));

        JSONObject deleteTrashItemParams = schemaObject();
        putObject(deleteTrashItemParams, "properties", object(
                "id", stringProperty("要永久删除的回收站项目 id（来自 list_trash；必填）。")
        ));
        putArray(deleteTrashItemParams, "required", arrayOf("id"));
        tools.put(tool(TOOL_DELETE_TRASH_ITEM,
                "彻底删除回收站里的指定一项（按 id）：永久删除，不可恢复。先 list_trash 确认 id 和文件名，并向用户说明。",
                deleteTrashItemParams));

        JSONObject readClipboardParams = schemaObject();
        putObject(readClipboardParams, "properties", new JSONObject());
        putArray(readClipboardParams, "required", arrayOf());
        tools.put(tool(TOOL_READ_CLIPBOARD,
                "读取系统剪贴板里当前的文字（最多返回 12000 字符）。剪贴板可能含密码、验证码等敏感内容：只在用户明确要求时调用，不要把内容发送到任何网络服务。",
                readClipboardParams));

        JSONObject writeClipboardParams = schemaObject();
        putObject(writeClipboardParams, "properties", object(
                "text", stringProperty("要写入系统剪贴板的文字（必填，最多 12000 字符）。")
        ));
        putArray(writeClipboardParams, "required", arrayOf("text"));
        tools.put(tool(TOOL_WRITE_CLIPBOARD,
                "把一段文字写入系统剪贴板（会覆盖原剪贴板内容）。用于用户要求“复制到剪贴板”。需要确认；不要把密码、验证码等敏感内容写入日志或发送到网络。",
                writeClipboardParams));

        // ===== 0.1.18.0 新增：压缩/解压、搜索、文本编辑、媒体、包管理、系统状态 =====

        JSONObject compressParams = schemaObject();
        JSONObject compressProps = new JSONObject();
        put(compressProps, "source", stringProperty("要压缩的源文件或文件夹（绝对路径，或 ~/xxx）。整个文件夹会递归打包，空目录也会保留。"));
        put(compressProps, "output", stringProperty("可选：压缩包保存路径。不填时默认放在源文件同目录，命名为「源文件名.zip / .tar.gz」，并自动避开同名文件。"));
        put(compressProps, "format", stringProperty("压缩格式：zip（默认，通用）或 tar.gz（Linux / 终端常用）；也可写 tgz。不填时按 output 扩展名推断，否则 zip。"));
        put(compressProps, "overwrite", booleanProperty("output 已存在时是否覆盖，默认 false（不覆盖，自动另起名字的只有未指定 output 时）。"));
        putObject(compressParams, "properties", compressProps);
        putArray(compressParams, "required", arrayOf("source"));
        tools.put(tool(TOOL_COMPRESS_FILES,
                "把单个文件或整个文件夹压缩成 zip 或 tar.gz 压缩包（源文件夹递归包含所有子文件与空目录）。"
                        + "默认放在源文件同目录、自动避开同名文件；不覆盖已有文件，除非明确 overwrite=true。"
                        + "返回压缩包路径、大小、打包文件数；不支持 rar / 7z 压缩。",
                compressParams));

        JSONObject extractParams = schemaObject();
        JSONObject extractProps = new JSONObject();
        put(extractProps, "archive", stringProperty("要解压的压缩包路径（绝对路径，或 ~/xxx）。"));
        put(extractProps, "output_dir", stringProperty("可选：解压到的目录。不填默认解压到压缩包同目录的「压缩包名（去扩展名）」文件夹，自动避开已有目录。"));
        put(extractProps, "overwrite", booleanProperty("目标目录已有同名文件时是否覆盖，默认 false（已存在的文件会跳过，不覆盖）。"));
        putObject(extractParams, "properties", extractProps);
        putArray(extractParams, "required", arrayOf("archive"));
        tools.put(tool(TOOL_EXTRACT_ARCHIVE,
                "解压 zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / gz 压缩包到指定目录（单文件 .gz 会还原为去掉 .gz 的文件）。"
                        + "支持中文文件名；内置 Zip Slip 防护，会跳过绝对路径/../ 等不安全条目；默认不覆盖已有文件。"
                        + "不支持 rar / 7z（可用 run_linux_command 尝试系统/ Alpine 工具）；解压会占用存储空间，解压大包前先和用户确认目标位置。",
                extractParams));

        JSONObject searchParams = schemaObject();
        JSONObject searchProps = new JSONObject();
        put(searchProps, "path", stringProperty("要搜索的目录（绝对路径，或 ~/xxx）。不填默认 ~（手机内部存储根目录）。目录越大越慢，建议尽量指定子目录。"));
        put(searchProps, "name", stringProperty("文件名关键字：包含即匹配，忽略大小写（除非 case_sensitive=true）；支持 * 和 ? 通配符（匹配整个文件名，如 *.jpg、IMG_????.png）。"));
        put(searchProps, "content", stringProperty("文件内容关键字：只在文本文件里按字面搜索（自动识别 UTF-8 / UTF-16 / GB18030），返回每个命中文件的匹配行号与所在行片段；二进制文件、超过 1MB 的文本不做内容匹配。"));
        put(searchProps, "min_size", integerProperty("文件最小字节数（含边界）。不填或 0 表示不限。"));
        put(searchProps, "max_size", integerProperty("文件最大字节数（含边界）。不填或 0 表示不限。"));
        put(searchProps, "modified_after", stringProperty("修改时间不早于该时间；格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm（本地时区），也可传毫秒时间戳。"));
        put(searchProps, "modified_before", stringProperty("修改时间不晚于该时间；格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm（本地时区），也可传毫秒时间戳。"));
        put(searchProps, "include_dirs", booleanProperty("是否把符合条件的文件夹也列入结果，默认 false（只找文件）；内容搜索时文件夹永不匹配。"));
        put(searchProps, "include_hidden", booleanProperty("是否搜索以 . 开头的隐藏文件和目录，默认 true。"));
        put(searchProps, "case_sensitive", booleanProperty("名称/内容匹配是否区分大小写，默认 false（不区分）。"));
        put(searchProps, "max_results", integerProperty("最多返回多少条结果，默认 50，范围 1–200。"));
        put(searchProps, "max_depth", integerProperty("最多向下递归多少层目录，默认 32，范围 1–64。"));
        put(searchProps, "time_limit_seconds", integerProperty("最长搜索时间（秒），默认 20，范围 1–60；超时会返回已找到的结果并注明。"));
        putObject(searchParams, "properties", searchProps);
        putArray(searchParams, "required", arrayOf());
        tools.put(tool(TOOL_SEARCH_FILES,
                "按文件名 / 文件内容 / 大小 / 修改时间在目录中递归搜索文件（条件同时满足；名称为包含或通配符匹配，内容为字面文本搜索）。"
                        + "只读、不修改文件；返回路径、大小、修改时间；内容命中还会给出行号与片段。"
                        + "自动跳过无权限目录、符号链接环和回收站；默认最多返回 50 条、扫描 3 万个文件、最长 20 秒（达到上限会注明结果不完整）。"
                        + "全盘搜索可能较慢，能缩小 path 就缩小；搜索结果里多个同名文件时先确认再操作。",
                searchParams));

        JSONObject editParams = schemaObject();
        JSONObject editProps = new JSONObject();
        put(editProps, "path", stringProperty("要编辑的文本文件路径（绝对路径，或 ~/xxx）。需先确认是文本文件；二进制、超过 2MB 的文件会被拒绝。"));
        put(editProps, "operation", stringProperty("操作：replace（局部字面替换）/ append（末尾追加）/ insert_lines（按行插入）/ replace_lines（替换一段连续行）/ delete_lines（删除一段连续行）。"));
        put(editProps, "old_text", stringProperty("replace 必填：要查找的旧文本，按字面匹配（不是正则）；空格、缩进、换行必须完全一致。"));
        put(editProps, "new_text", stringProperty("replace：替换后的文本，可为空字符串表示删除原文本。"));
        put(editProps, "occurrence", integerProperty("replace 且 replace_all=false 时：替换第几个匹配（从 1 开始），默认 1。"));
        put(editProps, "replace_all", booleanProperty("replace：是否替换全部匹配，默认 false（只替换 occurrence 指定的那一个）；为 true 时忽略 occurrence。"));
        put(editProps, "content", stringProperty("append / insert_lines / replace_lines 要写入的文本（可包含换行）；delete_lines 不需要。"));
        put(editProps, "line", integerProperty("insert_lines：在第几行前面插入（从 1 开始）；填「总行数+1」可追加到文件末尾。"));
        put(editProps, "start_line", integerProperty("replace_lines / delete_lines 的起始行号（从 1 开始，包含该行）。"));
        put(editProps, "end_line", integerProperty("replace_lines / delete_lines 的结束行号（从 1 开始，包含该行）。"));
        put(editProps, "ensure_newline", booleanProperty("append：原文件末尾没有换行时，是否先补一个换行再追加，默认 true。"));
        put(editProps, "backup", booleanProperty("是否在修改前把原文件备份为同目录的「原文件名.whale.bak」，默认 true（更安全）。"));
        putObject(editParams, "properties", editProps);
        putArray(editParams, "required", arrayOf("path", "operation"));
        tools.put(tool(TOOL_EDIT_FILE,
                "精细编辑文本文件（比 write_file 覆盖全文更安全）：局部字面替换 replace、末尾追加 append、按行插入 insert_lines、替换连续行 replace_lines、删除连续行 delete_lines。"
                        + "行号从 1 开始；保留原文件编码（UTF-8 / UTF-16 / GB18030）和换行风格；默认先备份为 .whale.bak。"
                        + "修改前先 read_file 看内容；replace 的 old_text 要带足够上下文以免改错，或明确 replace_all=true。"
                        + "修改重要文件前先向用户说明改什么；如只想看/查，请不要 edit。",
                editParams));

        JSONObject processImageParams = schemaObject();
        JSONObject processImageProps = new JSONObject();
        put(processImageProps, "path", stringProperty("原图片路径（绝对路径，或 ~/xxx）。支持平台可解码的 jpg / png / webp / bmp / gif（首帧）/ heic 等。"));
        put(processImageProps, "output", stringProperty("可选：输出图片路径。不填默认保存到原图同目录，名为「原文件名_compressed.<格式>」或「原文件名_converted.<格式>」，自动避开同名文件。"));
        put(processImageProps, "format", stringProperty("输出格式：jpeg（或 jpg）/ png / webp。不填时按 output 扩展名推断；再不行：原图是 jpg/png/webp 就保持原格式，否则用 jpeg。"));
        put(processImageProps, "quality", integerProperty("压缩质量 1–100，默认 85（对 jpeg / webp 有效；png 无损会忽略）。"));
        put(processImageProps, "max_width", integerProperty("输出最大宽度（像素）；保持比例、不会放大。不填或 0 表示不限制宽度。"));
        put(processImageProps, "max_height", integerProperty("输出最大高度（像素）；保持比例、不会放大。不填或 0 表示不限制高度。"));
        put(processImageProps, "overwrite", booleanProperty("输出文件已存在时是否覆盖，默认 false（不覆盖）；output 指向原图时也需要 true 才允许原地替换。"));
        putObject(processImageParams, "properties", processImageProps);
        putArray(processImageParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_PROCESS_IMAGE,
                "压缩、缩放或转换图片格式：支持设置 JPEG/WEBP 质量（1–100）、限定最大宽高（保持比例、不放大）、输出 jpeg / png / webp。"
                        + "会按 EXIF 方向把照片摆正；会重新编码，不保留 EXIF 位置等隐私元数据；JPEG 不支持透明（透明区域铺白），PNG 无损。"
                        + "默认不覆盖已有文件；原地压缩需明确 overwrite=true。返回原/新尺寸、前后字节数与节省比例。大图可能耗时数秒。",
                processImageParams));

        JSONObject mediaInfoParams = schemaObject();
        putObject(mediaInfoParams, "properties", object(
                "path", stringProperty("要查看的图片 / 音频 / 视频文件路径（绝对路径，或 ~/xxx）。")
        ));
        putArray(mediaInfoParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_MEDIA_INFO,
                "读取本地图片 / 音频 / 视频的媒体信息：图片返回格式、尺寸、大小；音频 / 视频返回 MIME、时长、分辨率、码率、采样率、声道数、标题 / 艺术家 / 专辑等标签。"
                        + "只读，不解码整段视频、不联网；用于回答「这个视频多长 / 什么分辨率 / 码率多少」「这首歌的歌手 / 时长」等。",
                mediaInfoParams));

        JSONObject appInfoParams = schemaObject();
        putObject(appInfoParams, "properties", object(
                "package", stringProperty("应用包名，例如 com.tencent.mm。可先用 list_installed_apps 查包名。")
        ));
        putArray(appInfoParams, "required", arrayOf("package"));
        tools.put(tool(TOOL_GET_APP_INFO,
                "查看一个已安装应用的详情：应用名、包名、版本号 / versionCode、UID、是否系统应用、安装 / 更新时间、APK 路径与大小、数据目录、申请的权限与已授予的权限，以及系统允许时统计的应用占用（APK / 数据 / 缓存）。"
                        + "PackageManager 被系统限制时会通过 pm 命令与 APK 解析回退；无法拿到占用时会注明，不会编造。",
                appInfoParams));

        JSONObject installApkParams = schemaObject();
        putObject(installApkParams, "properties", object(
                "path", stringProperty("要安装的 .apk 文件路径（绝对路径，或 ~/xxx）。")
        ));
        putArray(installApkParams, "required", arrayOf("path"));
        tools.put(tool(TOOL_INSTALL_APK,
                "调用系统安装器安装一个 APK：把 APK 暂存到 WhaleShell 缓存后打开系统安装确认页，需要用户手动点「安装」，不能静默安装；"
                        + "若尚未授予「安装未知应用」会先打开系统授权页并提示重试。执行前先向用户确认要安装的 APK（包名 / 版本 / 来源）；"
                        + "安装完成后可再用 get_app_info 确认是否成功。",
                installApkParams));

        JSONObject uninstallParams = schemaObject();
        putObject(uninstallParams, "properties", object(
                "package", stringProperty("要卸载的应用包名。可先用 list_installed_apps 或 get_app_info 核对应用名和包名。")
        ));
        putArray(uninstallParams, "required", arrayOf("package"));
        tools.put(tool(TOOL_UNINSTALL_APP,
                "打开系统卸载确认页来卸载指定包名的应用（需要用户手动确认；不能卸载 WhaleShell 自身；系统应用可能无法卸载）。"
                        + "卸载会删除该应用的数据，属于危险操作，执行前必须先用一句话向用户确认应用名与包名。",
                uninstallParams));

        JSONObject appSettingsParams = schemaObject();
        putObject(appSettingsParams, "properties", object(
                "package", stringProperty("要打开系统「应用信息」页面的应用包名。")
        ));
        putArray(appSettingsParams, "required", arrayOf("package"));
        tools.put(tool(TOOL_OPEN_APP_SETTINGS,
                "打开系统里的「应用信息」页面（用户可以手动强行停止、清除数据、管理权限等）；需要用户自己操作。",
                appSettingsParams));

        JSONObject statusParams = schemaObject();
        putObject(statusParams, "properties", object(
                "section", stringProperty("要查询的部分：all（默认，全部）/ battery / memory / storage / network / device；也可以用逗号分隔多个，如 battery,network。")
        ));
        putArray(statusParams, "required", arrayOf());
        tools.put(tool(TOOL_SYSTEM_STATUS,
                "查询手机当前系统状态（只读）：电池（电量 / 充电状态 / 温度 / 电压 / 健康 / 功耗等）、内存（总 / 可用 / 已用 / 低内存阈值 / 本应用占用）、"
                        + "存储（内部数据分区与主外部存储的总容量 / 可用 / 使用率，以及各存储卷）、网络（Wi-Fi / 移动数据 / 以太网 / 未连接、是否已验证联网、是否计费、IP / DNS / 接口）、"
                        + "设备基础信息（品牌型号、Android 版本、ABI、CPU 核数、运行时间等）。不读取 SSID / MAC / IMEI 等隐私标识。适合回答「手机还有多少空间 / 内存」「现在网络怎么样」「电池温度多少」等。",
                statusParams));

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

        JSONObject dlParams = schemaObject();
        JSONObject dlProps = new JSONObject();
        put(dlProps, "url", stringProperty("要下载的 http/https 直链。"));
        put(dlProps, "filename", stringProperty("可选：保存的文件名（含扩展名）。不填则按响应头或 URL 推断。"));
        put(dlProps, "directory", stringProperty("可选：保存目录，默认 /sdcard/Download（也可写 ~/Download）。"));
        put(dlProps, "threads", integerProperty("并行连接数，默认 4，范围 1-8。支持 Range 的服务器会多线程分段下载。"));
        put(dlProps, "referer", stringProperty("可选：Referer 请求头。"));
        put(dlProps, "cookie", stringProperty("可选：Cookie 请求头。仅本次下载使用，不保存。"));
        put(dlProps, "user_agent", stringProperty("可选：User-Agent 请求头。"));
        putObject(dlParams, "properties", dlProps);
        putArray(dlParams, "required", arrayOf("url"));
        tools.put(tool(TOOL_DOWNLOAD_URL,
                "把 http/https 直链加入手机上的后台下载队列（支持多线程分段、断点续传、暂停/继续、失败重试）。"
                        + "任务不阻塞：加入后用 list_downloads 查看进度；大文件先和用户确认再下载。"
                        + "只负责下载；网盘分享链接请用 download_pan_file，不要直接当直链传进来。"
                        + "如果用户给了 Cookie，不要在回复里复述 Cookie。",
                dlParams));

        JSONObject emptyParams = schemaObject();
        putObject(emptyParams, "properties", new JSONObject());
        putArray(emptyParams, "required", arrayOf());
        tools.put(tool(TOOL_LIST_DOWNLOADS,
                "查看当前下载状态、正在下载的文件、进度和排队中的任务列表。", emptyParams));
        tools.put(tool(TOOL_PAUSE_DOWNLOAD,
                "暂停当前正在进行的下载：保留已下载的分段和断点，之后可以 resume_download 继续。", emptyParams));
        tools.put(tool(TOOL_RESUME_DOWNLOAD,
                "继续之前暂停的下载（队列会从断点自动接着下）。", emptyParams));
        tools.put(tool(TOOL_CANCEL_DOWNLOAD,
                "取消当前下载并清空下载队列，同时删除这次任务的临时分片和断点文件；已下载完成的其他文件不受影响。"
                        + "执行前先向用户确认。", emptyParams));

        JSONObject parsePanParams = schemaObject();
        JSONObject parsePanProps = new JSONObject();
        put(parsePanProps, "link", stringProperty("夸克或 UC 的分享链接（可以带文字/提取码）。"));
        put(parsePanProps, "passcode", stringProperty("可选：提取码；链接里已带就不用填。"));
        put(parsePanProps, "folder", stringProperty("可选：要查看的子文件夹路径，如「数学」或「软件/驱动」；不填就看根目录。"));
        put(parsePanProps, "cookie", stringProperty("可选：已登录的 pan.quark.cn 或 drive.uc.cn Cookie。夸克/UC 游客通常只能下图片，非图片文件需要登录 Cookie；Cookie 只用于本次调用，不保存。"));
        putObject(parsePanParams, "properties", parsePanProps);
        putArray(parsePanParams, "required", arrayOf("link"));
        tools.put(tool(TOOL_PARSE_PAN_SHARE,
                "解析夸克 / UC 网盘分享链接并列出目录内容（名称、大小、是否文件夹、路径）。只读，不下载。"
                        + "看不到内容时可以带 cookie 再试；不要把 Cookie 回显给用户。",
                parsePanParams));

        JSONObject panDlParams = schemaObject();
        JSONObject panDlProps = new JSONObject();
        put(panDlProps, "link", stringProperty("夸克或 UC 的分享链接。"));
        put(panDlProps, "path", stringProperty("要下载的文件：写文件名（在根目录或当前 folder 下），或从根目录开始的斜杠路径，如「数学/线性代数.pdf」。"));
        put(panDlProps, "folder", stringProperty("可选：先进入的子文件夹路径；与 path 里的文件名配合。"));
        put(panDlProps, "passcode", stringProperty("可选：提取码。"));
        put(panDlProps, "cookie", stringProperty("可选：已登录 Cookie；夸克/UC 非图片文件通常需要它。仅本次使用，不保存。"));
        put(panDlProps, "threads", integerProperty("并行连接数，默认 4，范围 1-8。"));
        put(panDlProps, "directory", stringProperty("可选：保存目录，默认 /sdcard/Download。"));
        putObject(panDlParams, "properties", panDlProps);
        putArray(panDlParams, "required", arrayOf("link", "path"));
        tools.put(tool(TOOL_DOWNLOAD_PAN_FILE,
                "解析夸克 / UC 分享链接，把其中指定文件解析成下载直链并加入后台下载队列（支持暂停/继续、多线程、断点续传）。"
                        + "先用 parse_pan_share 确认文件和大小，再下载；大文件先和用户确认。"
                        + "取链失败时会返回具体原因（例如需要登录 Cookie、分享失效、文件过大）。只下载用户有权访问的分享内容。",
                panDlParams));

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
            if (TOOL_GET_FILE_INFO.equals(name)) {
                return getFileInfo(arguments);
            }
            if (TOOL_STORAGE_SUMMARY.equals(name)) {
                return storageSummary(arguments);
            }
            if (TOOL_FIND_DUPLICATES.equals(name)) {
                return findDuplicates(arguments);
            }
            if (TOOL_TRASH_FILE.equals(name)) {
                return trashFile(arguments);
            }
            if (TOOL_LIST_TRASH.equals(name)) {
                return listTrash(arguments);
            }
            if (TOOL_RESTORE_TRASH.equals(name)) {
                return restoreTrash(arguments);
            }
            if (TOOL_EMPTY_TRASH.equals(name)) {
                return emptyTrash(arguments);
            }
            if (TOOL_DELETE_TRASH_ITEM.equals(name)) {
                return deleteTrashItem(arguments);
            }
            if (TOOL_READ_CLIPBOARD.equals(name)) {
                return readClipboard(arguments);
            }
            if (TOOL_WRITE_CLIPBOARD.equals(name)) {
                return writeClipboard(arguments);
            }
            if (TOOL_COMPRESS_FILES.equals(name)) {
                return compressFiles(arguments);
            }
            if (TOOL_EXTRACT_ARCHIVE.equals(name)) {
                return extractArchive(arguments);
            }
            if (TOOL_SEARCH_FILES.equals(name)) {
                return searchFiles(arguments);
            }
            if (TOOL_EDIT_FILE.equals(name)) {
                return editFile(arguments);
            }
            if (TOOL_PROCESS_IMAGE.equals(name)) {
                return processImage(arguments);
            }
            if (TOOL_MEDIA_INFO.equals(name)) {
                return mediaInfo(arguments);
            }
            if (TOOL_GET_APP_INFO.equals(name)) {
                return getAppInfo(arguments);
            }
            if (TOOL_INSTALL_APK.equals(name)) {
                return installApk(arguments);
            }
            if (TOOL_UNINSTALL_APP.equals(name)) {
                return uninstallApp(arguments);
            }
            if (TOOL_OPEN_APP_SETTINGS.equals(name)) {
                return openAppSettings(arguments);
            }
            if (TOOL_SYSTEM_STATUS.equals(name)) {
                return systemStatus(arguments);
            }
            if (TOOL_DOWNLOAD_URL.equals(name)) {
                return downloadUrl(arguments);
            }
            if (TOOL_LIST_DOWNLOADS.equals(name)) {
                return listDownloads(arguments);
            }
            if (TOOL_PAUSE_DOWNLOAD.equals(name)) {
                return pauseDownload(arguments);
            }
            if (TOOL_RESUME_DOWNLOAD.equals(name)) {
                return resumeDownload(arguments);
            }
            if (TOOL_CANCEL_DOWNLOAD.equals(name)) {
                return cancelDownload(arguments);
            }
            if (TOOL_PARSE_PAN_SHARE.equals(name)) {
                return parsePanShare(arguments);
            }
            if (TOOL_DOWNLOAD_PAN_FILE.equals(name)) {
                return downloadPanFile(arguments);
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
        String storageMode = context == null ? AlpineStorage.MODE_RW : AlpineStorage.getMode(context);
        return "运行环境：Android API " + android.os.Build.VERSION.SDK_INT
                + "；手机存储根目录 " + AlpineExec.externalRoot().getAbsolutePath()
                + "（文件工具里 ~ 就表示它）；命令后端：" + backend + "。"
                + "手机存储挂载：" + AlpineStorage.describe(storageMode)
                + "；Alpine 内手机存储是 /mnt/sdcard（/sdcard、/storage/emulated/0 是软链接，run_linux_command 会自动映射或回退系统 Shell）。";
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
        if (!args.optBoolean("show_hidden", true)) {
            entries = FileSort.filterHidden(entries, false);
        }
        String sortBy = args.optString("sort_by", FileSort.BY_NAME);
        boolean ascending = !"desc".equalsIgnoreCase(args.optString("order", "asc").trim());
        entries = FileSort.sorted(entries, sortBy, ascending);
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("目录：").append(dir.getAbsolutePath())
                .append("（排序：").append(FileSort.normalizeKey(sortBy))
                .append(" ").append(ascending ? "升序" : "降序")
                .append(args.optBoolean("show_hidden", true) ? "" : "，不含隐藏文件").append("）\n");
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

    // ==================== 详情 / 存储分析 / 重复文件 / 回收站（0.1.17.0） ====================

    private File trashRoot() {
        return TrashRoots.get(context);
    }

    private String getFileInfo(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File file = new File(absolute);
        if (!file.exists()) {
            return "文件不存在：" + absolute;
        }
        boolean wantHash = args.optBoolean("sha256", false);
        FileInspector.Info info = FileInspector.inspect(file, wantHash && file.isFile());
        if (info == null) {
            return "无法读取：" + absolute;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(FileInspector.describe(info));
        if (file.isFile() && info.sha256 == null) {
            sb.append("\n提示：本次未计算 SHA-256；需要校验文件完整性 / 判断是否与其它文件内容相同时，请把 sha256 设为 true 再调用。");
        }
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String storageSummary(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        File dir = absolute.isEmpty() ? AlpineExec.externalRoot() : new File(absolute);
        if (!dir.exists()) {
            return "目录不存在：" + dir.getAbsolutePath();
        }
        if (!dir.isDirectory()) {
            return "不是目录：" + dir.getAbsolutePath() + "（查看单个文件请用 get_file_info）";
        }
        int topN = args.optInt("top_n", 10);
        topN = Math.max(1, Math.min(30, topN));
        StorageAnalyzer.Result r = StorageAnalyzer.analyze(dir, topN, trashRoot(), null);
        if (r == null) {
            return "无法读取该目录：" + dir.getAbsolutePath();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("目录：").append(r.root.getAbsolutePath()).append('\n');
        sb.append("已统计：").append(StorageAnalyzer.humanSize(r.totalBytes))
                .append("（").append(r.totalBytes).append(" 字节）· 文件 ").append(r.fileCount)
                .append(" 个 · 文件夹 ").append(r.dirCount).append(" 个\n");
        try {
            long total = r.root.getTotalSpace();
            long free = r.root.getUsableSpace();
            if (total > 0) {
                sb.append("所在存储：总容量 ").append(StorageAnalyzer.humanSize(total))
                        .append(" · 可用 ").append(StorageAnalyzer.humanSize(free)).append('\n');
            }
        } catch (Exception ignored) {
        }
        if (r.truncated) {
            sb.append("注意：目录很大，扫描达到上限（12 万项 / 25 秒），以下为部分统计。\n");
        }
        sb.append("\n按类型占用：\n");
        boolean anyCat = false;
        if (r.categoryBytes != null) {
            for (String cat : FileInspector.CATEGORIES) {
                Long bytes = r.categoryBytes.get(cat);
                if (bytes == null || bytes <= 0) {
                    continue;
                }
                anyCat = true;
                double pct = r.totalBytes <= 0 ? 0 : bytes * 100.0 / r.totalBytes;
                sb.append("- ").append(cat).append("：").append(StorageAnalyzer.humanSize(bytes))
                        .append("（").append(String.format(Locale.ROOT, "%.1f", pct)).append("%）\n");
            }
        }
        if (!anyCat) {
            sb.append("（没有文件）\n");
        }
        sb.append("\n最大的文件（Top ").append(topN).append("）：\n");
        if (r.largestFiles == null || r.largestFiles.isEmpty()) {
            sb.append("（无文件）\n");
        } else {
            for (int i = 0; i < r.largestFiles.size(); i++) {
                File f = r.largestFiles.get(i);
                sb.append(i + 1).append(". ").append(f.getAbsolutePath())
                        .append(" | ").append(StorageAnalyzer.humanSize(f.length())).append('\n');
            }
        }
        sb.append("\n最大的文件夹（一级子目录）：\n");
        if (r.largestDirectories == null || r.largestDirectories.isEmpty()) {
            sb.append("（没有子文件夹）\n");
        } else {
            for (int i = 0; i < r.largestDirectories.size(); i++) {
                StorageAnalyzer.DirSize d = r.largestDirectories.get(i);
                sb.append(i + 1).append(". ").append(d.dir.getAbsolutePath())
                        .append(" | ").append(StorageAnalyzer.humanSize(d.bytes))
                        .append(" | ").append(d.fileCount).append(" 个文件\n");
            }
        }
        sb.append("\n提示：本次只读扫描，未删除任何文件。想清理可先用 find_duplicate_files 找重复文件，");
        sb.append("或请用户在文件页长按把文件「移入回收站」。");
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String findDuplicates(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        File dir = absolute.isEmpty() ? AlpineExec.externalRoot() : new File(absolute);
        if (!dir.exists()) {
            return "目录不存在：" + dir.getAbsolutePath();
        }
        if (!dir.isDirectory()) {
            return "不是目录：" + dir.getAbsolutePath();
        }
        long minSize = args.optLong("min_size", 1024L);
        if (minSize < 0) {
            minSize = 0;
        }
        int maxGroups = args.optInt("max_groups", 20);
        maxGroups = Math.max(1, Math.min(50, maxGroups));
        DuplicateFinder.Result r = DuplicateFinder.find(dir, minSize, maxGroups, trashRoot(), null);
        if (r == null) {
            return "无法读取该目录：" + dir.getAbsolutePath();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("扫描目录：").append(dir.getAbsolutePath()).append('\n');
        sb.append("过滤：只考虑 ≥ ").append(StorageAnalyzer.humanSize(minSize))
                .append(" 的非空文件；已检查 ").append(r.scannedFiles).append(" 个文件，实际校验 ")
                .append(r.hashedFiles).append(" 个候选。\n");
        if (r.truncated) {
            sb.append("注意：文件很多，扫描达到上限（3 万个文件 / 25 秒），结果可能不完整。\n");
        }
        if (r.totalGroups <= 0) {
            sb.append("没有发现内容相同的重复文件。\n");
            if (minSize > 0) {
                sb.append("提示：默认忽略小于 1KB 的文件；如需检查小文件可传 min_size=0。\n");
            }
            return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
        }
        sb.append("共找到 ").append(r.totalGroups).append(" 组重复文件，理论上可释放 ")
                .append(StorageAnalyzer.humanSize(r.duplicateBytes)).append("（只读扫描，未删除任何文件）。\n");
        if (r.groups.size() < r.totalGroups) {
            sb.append("下面只列出可释放空间最大的前 ").append(r.groups.size())
                    .append(" 组；调大 max_groups 可看更多。\n");
        }
        for (int gi = 0; gi < r.groups.size(); gi++) {
            DuplicateFinder.Group g = r.groups.get(gi);
            sb.append("\n重复组 ").append(gi + 1).append("：每个 ").append(StorageAnalyzer.humanSize(g.size))
                    .append(" · ").append(g.files.size()).append(" 个副本 · 可释放 ")
                    .append(StorageAnalyzer.humanSize(g.wastedBytes())).append('\n');
            for (File f : g.files) {
                sb.append("  - ").append(f.getAbsolutePath()).append('\n');
            }
        }
        sb.append("\n清理建议：先把上面的重复组给用户看并确认保留哪一份；确认后可用 trash_file 把多余的副本移入回收站")
                .append("（可恢复、不是永久删除）。不要未经确认就删除。");
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String trashFile(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数。";
        }
        File source = new File(absolute);
        if (!source.exists()) {
            return "文件不存在：" + absolute;
        }
        try {
            TrashManager.Item item = TrashManager.moveToTrash(source, trashRoot());
            return "已移入回收站：" + item.name
                    + "\n原位置：" + item.originalPath
                    + "\n类型：" + (item.directory ? "文件夹" : "文件")
                    + " · 大小：" + StorageAnalyzer.humanSize(item.size)
                    + "\n回收站 id：" + item.id
                    + "\n可在侧边栏「回收站」恢复 / 彻底删除，或调用 restore_trash（id=" + item.id + "）恢复。";
        } catch (Exception e) {
            return "移入回收站失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private String listTrash(JSONObject args) {
        List<TrashManager.Item> items = TrashManager.list(trashRoot());
        if (items.isEmpty()) {
            return "回收站是空的。";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("回收站（").append(items.size()).append(" 项）：\n");
        for (TrashManager.Item item : items) {
            sb.append("- id=").append(item.id).append(" | ").append(item.name)
                    .append(" | ").append(item.directory ? "文件夹" : "文件")
                    .append(" | ").append(StorageAnalyzer.humanSize(item.size))
                    .append(" | 删除于 ").append(fmt.format(new Date(item.deletedAt))).append('\n');
            sb.append("  原位置：").append(item.originalPath).append('\n');
        }
        sb.append("提示：restore_trash 可恢复；delete_trash_item 可彻底删除单项；empty_trash 清空全部（两者都不可恢复，执行前必须让用户确认）。");
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String emptyTrash(JSONObject args) {
        File root = trashRoot();
        List<TrashManager.Item> items = TrashManager.list(root);
        if (items.isEmpty()) {
            return "回收站已经是空的，不需要清空。";
        }
        try {
            int removed = TrashManager.empty(root);
            return "已清空回收站：永久删除了 " + removed + " 项（不可恢复）。";
        } catch (Exception e) {
            return "清空回收站失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private String deleteTrashItem(JSONObject args) {
        String id = args.optString("id", "").trim();
        if (id.isEmpty()) {
            return "缺少 id 参数；请先调用 list_trash 获取回收站项目 id。";
        }
        List<TrashManager.Item> items = TrashManager.list(trashRoot());
        TrashManager.Item target = null;
        for (TrashManager.Item item : items) {
            if (id.equals(item.id)) {
                target = item;
                break;
            }
        }
        if (target == null) {
            return "回收站里没有 id=" + id + " 的项目。请重新调用 list_trash 查看当前列表。";
        }
        boolean ok = TrashManager.deletePermanently(target);
        if (!ok) {
            return "彻底删除失败：" + target.name + "（可能已被其他操作删除或没有权限）。";
        }
        return "已彻底删除回收站项目：" + target.name + "（id=" + target.id + "，原位置：" + target.originalPath + "）。此操作不可恢复。";
    }

    private String readClipboard(JSONObject args) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                return "这台设备没有可用的剪贴板服务。";
            }
            if (!cm.hasPrimaryClip()) {
                return "剪贴板里现在没有文字。";
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return "剪贴板里现在没有文字。";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < clip.getItemCount(); i++) {
                CharSequence text = clip.getItemAt(i).coerceToText(context);
                if (text == null) {
                    continue;
                }
                String s = text.toString();
                if (s.isEmpty()) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append("\n---\n");
                }
                sb.append(s);
            }
            if (sb.length() == 0) {
                return "剪贴板里没有可读取的文字（可能只有图片或文件）。";
            }
            return truncate("剪贴板文字（" + sb.length() + " 字符）：\n" + sb.toString(), 12000);
        } catch (Exception e) {
            return "读取剪贴板失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private String writeClipboard(JSONObject args) {
        String text = args.optString("text", "");
        if (text.isEmpty()) {
            return "剪贴板内容为空，未写入。请提供 text。";
        }
        if (text.length() > 12000) {
            return "文字太长（" + text.length() + " 字符），最多写入 12000 字符。";
        }
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                return "这台设备没有可用的剪贴板服务。";
            }
            cm.setPrimaryClip(ClipData.newPlainText("WhaleShell", text));
            return "已写入系统剪贴板（" + text.length() + " 字符）。";
        } catch (Exception e) {
            return "写入剪贴板失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private String restoreTrash(JSONObject args) {
        String id = args.optString("id", "").trim();
        List<TrashManager.Item> items = TrashManager.list(trashRoot());
        if (items.isEmpty()) {
            return "回收站是空的，没有可恢复的项目。";
        }
        TrashManager.Item target = null;
        if (id.isEmpty()) {
            if (items.size() == 1) {
                target = items.get(0);
            } else {
                StringBuilder ids = new StringBuilder();
                for (TrashManager.Item item : items) {
                    if (ids.length() > 0) {
                        ids.append("、");
                    }
                    ids.append(item.id).append("（").append(item.name).append("）");
                }
                return "请提供 id 参数；当前回收站有 " + items.size() + " 项：" + ids;
            }
        } else {
            for (TrashManager.Item item : items) {
                if (id.equals(item.id)) {
                    target = item;
                    break;
                }
            }
            if (target == null) {
                return "找不到 id=" + id + " 的回收站项目；可先用 list_trash 查看现有 id。";
            }
        }
        try {
            File restored = TrashManager.restore(target);
            return "已恢复：" + target.name + "\n恢复位置：" + restored.getAbsolutePath()
                    + (restored.getAbsolutePath().equals(target.originalPath) ? "" : "\n（原位置已有同名文件，已自动改名，未覆盖现有文件）");
        } catch (Exception e) {
            return "恢复失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    // ==================== 压缩 / 解压（0.1.18.0） ====================

    private String compressFiles(JSONObject args) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
            return "当前系统版本过低（Android " + android.os.Build.VERSION.RELEASE
                    + "），压缩/解压功能需要 Android 8.0 及以上。";
        }
        String sourcePath = resolvePath(args.optString("source", ""));
        if (sourcePath.isEmpty()) {
            return "缺少 source 参数（要压缩的文件或文件夹）。";
        }
        File source = new File(sourcePath);
        if (!source.exists()) {
            return "源文件或文件夹不存在：" + source.getAbsolutePath();
        }
        if (!isAllowedPath(source)) {
            return "出于安全考虑，只能压缩手机存储或应用 home 里的文件。";
        }

        boolean overwrite = args.optBoolean("overwrite", false);
        String outputArg = resolvePath(args.optString("output", ""));
        boolean outputExplicit = !outputArg.isEmpty();
        String formatArg = args.optString("format", "").trim().toLowerCase(Locale.ROOT);
        if (formatArg.isEmpty()) {
            String lowerOut = outputArg.toLowerCase(Locale.ROOT);
            formatArg = (lowerOut.endsWith(".tar.gz") || lowerOut.endsWith(".tgz"))
                    ? ArchiveManager.FORMAT_TAR_GZ : ArchiveManager.FORMAT_ZIP;
        } else if ("tgz".equals(formatArg) || "targz".equals(formatArg) || "tar-gz".equals(formatArg)) {
            formatArg = ArchiveManager.FORMAT_TAR_GZ;
        }
        if (!ArchiveManager.FORMAT_ZIP.equals(formatArg)
                && !ArchiveManager.FORMAT_TAR_GZ.equals(formatArg)) {
            return "不支持的压缩格式：" + formatArg + "。支持 zip 与 tar.gz（tgz）。";
        }

        File dest;
        if (outputExplicit) {
            dest = new File(outputArg);
            if (dest.isDirectory()) {
                return "output 是目录，请给出压缩包的完整文件名（以 .zip 或 .tar.gz 结尾）。";
            }
            String lowerName = dest.getName().toLowerCase(Locale.ROOT);
            if (!lowerName.endsWith(".zip") && !lowerName.endsWith(".tar.gz") && !lowerName.endsWith(".tgz")) {
                // 用户给了没有扩展名的 output：按所选格式补上，避免生成一个双击打不开的文件。
                dest = new File(dest.getParentFile(), dest.getName() + "."
                        + (ArchiveManager.FORMAT_ZIP.equals(formatArg) ? "zip" : "tar.gz"));
            }
            if (!isAllowedPath(dest)) {
                return "出于安全考虑，压缩包只能保存到手机存储或应用 home 里：" + dest.getAbsolutePath();
            }
            if (dest.exists() && !dest.isDirectory() && !overwrite) {
                return "压缩包已存在：" + dest.getAbsolutePath()
                        + "（需要覆盖请传 overwrite=true，或换一个 output 路径）";
            }
            if (dest.exists() && dest.isDirectory()) {
                return "目标路径是一个目录，不能作为压缩包：" + dest.getAbsolutePath();
            }
        } else {
            dest = ArchiveManager.suggestArchiveFile(source, formatArg);
            if (dest == null) {
                return "无法确定压缩包保存位置，请显式传 output。";
            }
            if (!isAllowedPath(dest)) {
                return "无法在源文件所在位置创建压缩包（该位置不在可写范围内），请换一个 output 路径。";
            }
        }

        File backup = null;
        boolean movedToBackup = false;
        if (dest.exists() && overwrite) {
            backup = new File(dest.getParentFile(), dest.getName() + ".whale.bak");
            if (backup.exists() && !backup.delete()) {
                return "无法清理旧备份：" + backup.getAbsolutePath() + "，未开始压缩。";
            }
            if (!dest.renameTo(backup)) {
                return "目标压缩包已存在，但无法备份/替换它：" + dest.getAbsolutePath();
            }
            movedToBackup = true;
        }

        ArchiveManager.Result result;
        try {
            result = ArchiveManager.compress(source, dest, formatArg, null, null);
        } catch (LinkageError e) {
            restoreArchiveBackup(dest, backup, movedToBackup);
            return "当前系统环境不支持压缩/解压（需要 Android 8.0 以上的 java.nio.file 支持）。";
        } catch (Exception e) {
            restoreArchiveBackup(dest, backup, movedToBackup);
            return "压缩失败：" + describeException(e);
        }
        if (result == null) {
            restoreArchiveBackup(dest, backup, movedToBackup);
            return "压缩失败：没有返回结果。";
        }
        if (!result.success) {
            String restored = restoreArchiveBackup(dest, backup, movedToBackup);
            StringBuilder sb = new StringBuilder();
            sb.append("压缩失败：").append(result.message).append('\n');
            sb.append("未能生成压缩包：").append(dest.getAbsolutePath());
            if (restored != null) {
                sb.append('\n').append(restored);
            }
            appendArchiveErrors(sb, result);
            return sb.toString();
        }

        String backupNote = "";
        if (movedToBackup && backup != null) {
            if (backup.delete()) {
                backupNote = "\n（已覆盖旧压缩包；旧版本已丢弃）";
            } else {
                backupNote = "\n（旧压缩包已备份到：" + backup.getAbsolutePath() + "，可手动删除）";
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(result.message).append('\n');
        sb.append("压缩包：").append(dest.getAbsolutePath()).append('\n');
        sb.append("压缩包大小：").append(FileInspector.humanSize(dest.length())).append('\n');
        sb.append("内容：").append(result.files).append(" 个文件");
        if (result.dirs > 0) {
            sb.append("、").append(result.dirs).append(" 个文件夹");
        }
        if (result.skipped > 0) {
            sb.append("；跳过 ").append(result.skipped).append(" 项");
        }
        if (result.failed > 0) {
            sb.append("；失败 ").append(result.failed).append(" 项");
        }
        sb.append(backupNote);
        appendArchiveErrors(sb, result);
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String extractArchive(JSONObject args) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
            return "当前系统版本过低（Android " + android.os.Build.VERSION.RELEASE
                    + "），压缩/解压功能需要 Android 8.0 及以上。";
        }
        String archivePath = resolvePath(args.optString("archive", ""));
        if (archivePath.isEmpty()) {
            return "缺少 archive 参数（要解压的压缩包）。";
        }
        File archive = new File(archivePath);
        if (!archive.exists()) {
            return "压缩包不存在：" + archive.getAbsolutePath();
        }
        if (!archive.isFile()) {
            return "不是普通文件，无法解压：" + archive.getAbsolutePath();
        }
        if (!ArchiveManager.isSupportedArchive(archive.getName())) {
            return "暂不支持该压缩格式：" + archive.getName()
                    + "。支持 zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / gz；不支持 rar / 7z 等格式"
                    + "（可在终端里尝试其他工具）。";
        }
        if (!isAllowedPath(archive)) {
            return "出于安全考虑，只能解压手机存储或应用 home 里的压缩包。";
        }
        boolean overwrite = args.optBoolean("overwrite", false);
        String outArg = resolvePath(args.optString("output_dir", ""));
        File dest;
        if (outArg.isEmpty()) {
            dest = ArchiveManager.suggestExtractDir(archive);
            if (dest == null) {
                return "无法确定解压目录，请显式传 output_dir。";
            }
        } else {
            dest = new File(outArg);
            if (dest.exists() && !dest.isDirectory()) {
                return "output_dir 是一个已存在的文件，不能作为解压目录：" + dest.getAbsolutePath();
            }
        }
        if (!isAllowedPath(dest)) {
            return "出于安全考虑，只能解压到手机存储或应用 home 内的子目录（不能直接解压到存储根目录）："
                    + dest.getAbsolutePath();
        }

        ArchiveManager.Result result;
        try {
            result = ArchiveManager.extract(archive, dest, overwrite, null, null);
        } catch (LinkageError e) {
            return "当前系统环境不支持压缩/解压（需要 Android 8.0 以上的 java.nio.file 支持）。";
        } catch (Exception e) {
            return "解压失败：" + describeException(e);
        }
        if (result == null) {
            return "解压失败：没有返回结果。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(result.success ? "解压完成：" : "解压未成功：").append(result.message).append('\n');
        sb.append("压缩包：").append(archive.getAbsolutePath()).append('\n');
        sb.append("目标目录：").append(dest.getAbsolutePath()).append('\n');
        sb.append("文件：").append(result.files).append(" 个");
        if (result.dirs > 0) {
            sb.append("，文件夹：").append(result.dirs).append(" 个");
        }
        if (result.skipped > 0) {
            sb.append("，跳过：").append(result.skipped).append(" 项");
        }
        if (result.failed > 0) {
            sb.append("，失败：").append(result.failed).append(" 项");
        }
        if (result.bytes > 0) {
            sb.append("，写出：").append(FileInspector.humanSize(result.bytes));
        }
        sb.append('\n');
        if (result.skipped > 0 && !overwrite) {
            sb.append("（目标目录里已有的同名文件没有覆盖；需要覆盖请传 overwrite=true）\n");
        }
        appendArchiveErrors(sb, result);
        return truncate(sb.toString().trim(), MODEL_OUTPUT_LIMIT);
    }

    /** 压缩失败时恢复被移到 .whale.bak 的旧压缩包。返回给用户看的说明，或 null。 */
    private static String restoreArchiveBackup(File dest, File backup, boolean movedToBackup) {
        if (!movedToBackup || backup == null) {
            return null;
        }
        if (dest.exists() && !dest.delete()) {
            return "旧压缩包备份在：" + backup.getAbsolutePath() + "（恢复失败，原位置被新文件占用）";
        }
        if (backup.renameTo(dest)) {
            return "已恢复原来的压缩包。";
        }
        return "旧压缩包仍备份在：" + backup.getAbsolutePath();
    }

    private static void appendArchiveErrors(StringBuilder sb, ArchiveManager.Result result) {
        if (result.errors == null || result.errors.isEmpty()) {
            return;
        }
        int shown = Math.min(result.errors.size(), 5);
        sb.append("错误详情（前 ").append(shown).append(" 条）：\n");
        for (int i = 0; i < shown; i++) {
            sb.append("· ").append(result.errors.get(i)).append('\n');
        }
        if (result.errors.size() > shown) {
            sb.append("…还有 ").append(result.errors.size() - shown).append(" 条未显示\n");
        }
    }

    private static String describeException(Exception e) {
        String message = e.getMessage();
        return (message == null || message.trim().isEmpty()) ? e.getClass().getSimpleName() : message;
    }

    private String searchFiles(JSONObject args) {
        String pathArg = resolvePath(args.optString("path", ""));
        File root = pathArg.isEmpty() ? AlpineExec.externalRoot() : new File(pathArg);
        if (!root.exists()) {
            return "搜索目录不存在：" + root.getAbsolutePath();
        }
        if (!root.isDirectory()) {
            return "不是目录：" + root.getAbsolutePath() + "（search_files 需要搜索目录，查单个文件请用 get_file_info）。";
        }
        String name = args.optString("name", "").trim();
        String content = args.optString("content", "").trim();
        long minSize = Math.max(0L, args.optLong("min_size", 0L));
        long maxSize = Math.max(0L, args.optLong("max_size", 0L));
        long modifiedAfter;
        long modifiedBefore;
        try {
            modifiedAfter = parseSearchTimeArg(args.optString("modified_after", ""), false);
            modifiedBefore = parseSearchTimeArg(args.optString("modified_before", ""), true);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        if (name.isEmpty() && content.isEmpty()
                && minSize <= 0L && maxSize <= 0L && modifiedAfter <= 0L && modifiedBefore <= 0L) {
            return "至少提供一个搜索条件：name（文件名）、content（文件内容）、min_size / max_size（大小）或 modified_after / modified_before（修改时间）。";
        }
        if (minSize > 0 && maxSize > 0 && minSize > maxSize) {
            return "大小范围不合理：min_size（" + minSize + "）大于 max_size（" + maxSize + "）。";
        }
        if (modifiedAfter > 0 && modifiedBefore > 0 && modifiedAfter > modifiedBefore) {
            return "时间范围不合理：modified_after 晚于 modified_before。";
        }
        boolean includeDirs = args.optBoolean("include_dirs", false);
        boolean includeHidden = args.optBoolean("include_hidden", true);
        boolean caseSensitive = args.optBoolean("case_sensitive", false);
        int maxResults = Math.max(1, Math.min(200, args.optInt("max_results", 50)));
        int maxDepth = Math.max(1, Math.min(64, args.optInt("max_depth", 32)));
        int timeLimitSeconds = Math.max(1, Math.min(60, args.optInt("time_limit_seconds", 20)));
        if (content.length() > 0 && includeDirs) {
            includeDirs = false; // FileFinder 的内容搜索本来就不会返回目录；避免给出互相矛盾的提示
        }

        FileFinder.Query q = new FileFinder.Query();
        q.roots.add(root);
        q.nameQuery = name;
        q.contentQuery = content;
        q.minSize = minSize;
        q.maxSize = maxSize;
        q.modifiedAfter = modifiedAfter;
        q.modifiedBefore = modifiedBefore;
        q.includeDirs = includeDirs;
        q.includeHidden = includeHidden;
        q.caseSensitive = caseSensitive;
        q.maxResults = maxResults;
        q.maxDepth = maxDepth;
        q.timeLimitMs = timeLimitSeconds * 1000L;

        FileFinder.Outcome outcome = FileFinder.search(q);

        StringBuilder sb = new StringBuilder();
        sb.append("搜索目录：").append(root.getAbsolutePath()).append('\n');
        sb.append("条件：").append(describeSearchQuery(name, content, minSize, maxSize,
                modifiedAfter, modifiedBefore, includeDirs, includeHidden, caseSensitive)).append('\n');
        sb.append("结果：").append(outcome.matches.size()).append(" 条");
        if (outcome.truncated) {
            sb.append("（已达到 max_results=").append(maxResults).append(" 上限，可能还有更多结果）");
        }
        sb.append('\n');
        sb.append("扫描：").append(outcome.scannedFiles).append(" 个文件、")
                .append(outcome.scannedDirs).append(" 个目录，用时 ")
                .append(outcome.elapsedMs).append(" 毫秒");
        if (outcome.unreadableDirs > 0) {
            sb.append("；").append(outcome.unreadableDirs).append(" 个目录无法读取（已跳过）");
        }
        sb.append('\n');
        if (outcome.timedOut) {
            sb.append("注意：已达到时间上限 ").append(timeLimitSeconds)
                    .append(" 秒，搜索结果可能不完整。\n");
        }
        if (outcome.scanLimitReached) {
            sb.append("注意：已达到最多检查 ").append(q.maxScannedFiles)
                    .append(" 个文件的上限，搜索结果可能不完整。\n");
        }
        if (outcome.contentBytesLimitReached) {
            sb.append("注意：内容搜索读取量已达到 64MB 上限，结果可能不完整（可缩小目录或加文件名条件）。\n");
        }
        if (content.length() > 0 && (outcome.skippedLargeFiles > 0 || outcome.skippedBinaryFiles > 0)) {
            sb.append("内容搜索跳过了 ").append(outcome.skippedLargeFiles)
                    .append(" 个超过 1MB 的文本、").append(outcome.skippedBinaryFiles)
                    .append(" 个二进制文件。\n");
        }
        if (outcome.matches.isEmpty()) {
            sb.append("没有找到符合条件的文件。");
            if (content.length() > 0) {
                sb.append("（内容搜索只查文本文件，且关键字按字面匹配）");
            }
            return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (int i = 0; i < outcome.matches.size(); i++) {
            FileFinder.Match m = outcome.matches.get(i);
            sb.append('[').append(i + 1).append("] ").append(m.file.getAbsolutePath());
            if (m.directory) {
                sb.append('/');
            }
            sb.append('\n');
            sb.append("    ").append(m.directory ? "目录" : FileInspector.humanSize(m.size))
                    .append(" · 修改 ").append(m.modifiedTime > 0 ? fmt.format(new Date(m.modifiedTime)) : "未知");
            if (m.lineNumber > 0) {
                sb.append(" · 内容命中第 ").append(m.lineNumber).append(" 行");
            }
            sb.append('\n');
            if (m.snippet != null && !m.snippet.isEmpty()) {
                sb.append("    “").append(m.snippet).append("”\n");
            }
        }
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    /**
     * 解析 search_files 的时间条件：YYYY-MM-DD / YYYY-MM-DD HH:mm（可带 :ss，也接受 / 分隔），
     * 或纯数字毫秒时间戳。空串返回 0（不限）。日期格式非法抛 IllegalArgumentException（中文消息）。
     */
    private static long parseSearchTimeArg(String raw, boolean endOfDay) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return 0L;
        }
        boolean digits = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                digits = false;
                break;
            }
        }
        if (digits) {
            try {
                long v = Long.parseLong(s);
                if (v < 0) {
                    throw new NumberFormatException();
                }
                return v;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("时间戳超出范围：" + raw + "（应为毫秒时间戳）。");
            }
        }
        String normalized = s.replace('/', '-').replace('T', ' ');
        String[] patterns = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd"};
        for (int i = 0; i < patterns.length; i++) {
            SimpleDateFormat f = new SimpleDateFormat(patterns[i], Locale.ROOT);
            f.setLenient(false);
            java.text.ParsePosition pos = new java.text.ParsePosition(0);
            Date d = f.parse(normalized, pos);
            if (d == null || pos.getIndex() != normalized.length()) {
                continue;
            }
            long t = d.getTime();
            if (endOfDay) {
                if (i == 2) {
                    t += 24L * 60L * 60L * 1000L - 1L; // 只写日期：包含当天全天
                } else if (i == 1) {
                    t += 60L * 1000L - 1L; // 只写分钟：包含这一整分钟
                }
            }
            return t;
        }
        throw new IllegalArgumentException("时间格式不对：" + raw
                + "。支持 YYYY-MM-DD、YYYY-MM-DD HH:mm（本地时区），或毫秒时间戳。");
    }

    private static String describeSearchQuery(String name, String content, long minSize, long maxSize,
                                              long modifiedAfter, long modifiedBefore,
                                              boolean includeDirs, boolean includeHidden,
                                              boolean caseSensitive) {
        List<String> parts = new ArrayList<>();
        if (!name.isEmpty()) {
            parts.add("名称" + (name.indexOf('*') >= 0 || name.indexOf('?') >= 0 ? "匹配 " : "包含 ")
                    + "「" + name + "」");
        }
        if (!content.isEmpty()) {
            parts.add("内容包含「" + content + "」");
        }
        if (minSize > 0) {
            parts.add("大小 ≥ " + FileInspector.humanSize(minSize));
        }
        if (maxSize > 0) {
            parts.add("大小 ≤ " + FileInspector.humanSize(maxSize));
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        if (modifiedAfter > 0) {
            parts.add("修改时间 ≥ " + fmt.format(new Date(modifiedAfter)));
        }
        if (modifiedBefore > 0) {
            parts.add("修改时间 ≤ " + fmt.format(new Date(modifiedBefore)));
        }
        if (includeDirs) {
            parts.add("包含目录");
        }
        if (!includeHidden) {
            parts.add("不含隐藏文件");
        }
        if (caseSensitive) {
            parts.add("区分大小写");
        }
        return parts.isEmpty() ? "（无）" : joinStrings(parts, "；");
    }

    private static String joinStrings(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private String editFile(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数（要编辑的文本文件）。";
        }
        File file = new File(absolute);
        if (!isAllowedPath(file)) {
            return "出于安全考虑，只能编辑手机存储或应用 home 里的文本文件：" + file.getAbsolutePath();
        }
        String op = args.optString("operation", "").trim().toLowerCase(Locale.ROOT)
                .replace('-', '_').replace(' ', '_');
        if (op.isEmpty()) {
            return "缺少 operation 参数。可选：replace / append / insert_lines / replace_lines / delete_lines。";
        }
        boolean backup = args.optBoolean("backup", true);
        TextEditEngine.Result result;
        if ("replace".equals(op)) {
            String oldText = args.optString("old_text", "");
            if (oldText.isEmpty()) {
                return "replace 需要非空的 old_text（要查找的旧文本，按字面匹配）。";
            }
            if (!args.has("new_text")) {
                return "replace 需要 new_text（替换后的文本；要删除旧文本请显式传空字符串 \"\"）。";
            }
            String newText = args.optString("new_text", "");
            boolean replaceAll = args.optBoolean("replace_all", false);
            int occurrence = args.optInt("occurrence", 1);
            result = TextEditEngine.replace(file, oldText, newText, occurrence, replaceAll, backup);
        } else if ("append".equals(op)) {
            if (!args.has("content")) {
                return "append 需要 content（要追加到文件末尾的文本）。";
            }
            result = TextEditEngine.append(file, args.optString("content", ""),
                    args.optBoolean("ensure_newline", true), backup);
        } else if ("insert_lines".equals(op)) {
            if (!args.has("line")) {
                return "insert_lines 需要 line（在第几行前面插入，从 1 开始；填总行数+1 可追加到末尾）。先用 read_file 确认行号。";
            }
            if (!args.has("content")) {
                return "insert_lines 需要 content（要插入的文本）。";
            }
            result = TextEditEngine.insertLines(file, args.optInt("line", -1),
                    args.optString("content", ""), backup);
        } else if ("replace_lines".equals(op)) {
            if (!args.has("start_line") || !args.has("end_line")) {
                return "replace_lines 需要 start_line 与 end_line（均为从 1 开始的行号，包含两端）。";
            }
            if (!args.has("content")) {
                return "replace_lines 需要 content（替换后的文本；传空字符串表示删除这些行）。";
            }
            result = TextEditEngine.replaceLines(file, args.optInt("start_line", -1),
                    args.optInt("end_line", -1), args.optString("content", ""), backup);
        } else if ("delete_lines".equals(op)) {
            if (!args.has("start_line") || !args.has("end_line")) {
                return "delete_lines 需要 start_line 与 end_line（均为从 1 开始的行号，包含两端）。";
            }
            result = TextEditEngine.deleteLines(file, args.optInt("start_line", -1),
                    args.optInt("end_line", -1), backup);
        } else {
            return "不支持的 operation：「" + op + "」。可选：replace / append / insert_lines / replace_lines / delete_lines。";
        }
        if (result == null) {
            return "编辑失败：没有返回结果（原文件未修改）。";
        }
        if (!result.success) {
            return "编辑失败：" + result.message
                    + (result.backupPath.isEmpty() ? "" : "\n已保留的备份：" + result.backupPath);
        }
        if (!result.changed) {
            return "未修改：" + result.message;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(result.message).append('\n');
        sb.append("文件：").append(file.getAbsolutePath()).append('\n');
        sb.append("行数：").append(result.lineCount).append("；大小：")
                .append(result.bytesBefore).append(" → ").append(result.bytesAfter).append(" 字节");
        if (!result.backupPath.isEmpty() && !result.message.contains(result.backupPath)) {
            sb.append("\n备份：").append(result.backupPath);
        }
        sb.append("\n提示：可用 read_file 再确认结果；改错时可用备份文件恢复。");
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String processImage(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数（要处理的图片路径）。";
        }
        File source = new File(absolute);
        if (!source.exists()) {
            return "原图片不存在：" + source.getAbsolutePath();
        }
        if (!source.isFile()) {
            return "不是图片文件：" + source.getAbsolutePath();
        }
        if (!isAllowedPath(source)) {
            return "出于安全考虑，只能处理手机存储或应用 home 里的图片。";
        }
        String outputArg = resolvePath(args.optString("output", ""));
        String formatArg = args.optString("format", "").trim();
        String targetName = outputArg.isEmpty() ? "" : new File(outputArg).getName();
        String normalized = MediaSupport.normalizeFormat(formatArg, targetName);
        if (normalized == null) {
            if (!formatArg.isEmpty()) {
                return "不支持的输出格式「" + formatArg + "」：仅支持 jpeg（jpg）/ png / webp。";
            }
            // 没给 format，也没给 output（或 output 没有可识别扩展名）：优先沿用源格式，否则默认转 jpeg。
            normalized = MediaSupport.normalizeFormat("", source.getName());
            if (normalized == null) {
                if (!outputArg.isEmpty()) {
                    return "无法确定输出格式：output 没有图片扩展名，且原图格式不是 jpg/png/webp。"
                            + "请传 format（jpeg / png / webp），或让 output 以 .jpg / .png / .webp 结尾。";
                }
                normalized = "jpeg";
            }
        }
        File target;
        if (outputArg.isEmpty()) {
            target = MediaTools.suggestOutputFile(source, normalized);
            if (target == null) {
                return "无法确定输出文件名，请显式传 output。";
            }
        } else {
            target = new File(outputArg);
            if (target.exists() && target.isDirectory()) {
                return "output 是目录，请给出输出图片的完整文件名（如 /sdcard/Download/out.jpg）。";
            }
            String lowerName = target.getName().toLowerCase(Locale.ROOT);
            boolean hasImageExt = lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")
                    || lowerName.endsWith(".png") || lowerName.endsWith(".webp");
            if (!hasImageExt) {
                String ext = MediaSupport.extensionForFormat(normalized);
                if (ext == null) {
                    return "无法确定输出图片扩展名，请把 output 写成 .jpg / .png / .webp 结尾。";
                }
                target = new File(target.getParentFile(), target.getName() + "." + ext);
            }
        }
        if (!isAllowedPath(target)) {
            return "出于安全考虑，输出图片只能保存到手机存储或应用 home 里：" + target.getAbsolutePath();
        }

        int quality = args.optInt("quality", 85);
        int maxWidth = Math.max(0, args.optInt("max_width", 0));
        int maxHeight = Math.max(0, args.optInt("max_height", 0));
        boolean overwrite = args.optBoolean("overwrite", false);
        MediaTools.ImageResult result = MediaTools.transformImage(source, target, normalized,
                quality, maxWidth, maxHeight, overwrite);
        if (result == null) {
            return "图片处理失败：没有返回结果（原图未修改）。";
        }
        if (!result.success) {
            return "图片处理失败：" + result.message;
        }
        return truncate(result.message, MODEL_OUTPUT_LIMIT);
    }

    private String mediaInfo(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数（图片 / 音频 / 视频文件路径）。";
        }
        File file = new File(absolute);
        if (!file.exists()) {
            return "文件不存在：" + file.getAbsolutePath();
        }
        if (!file.isFile()) {
            return "不是普通文件，无法读取媒体信息：" + file.getAbsolutePath();
        }
        MediaTools.MediaInfo info = MediaTools.inspect(file);
        if (info == null) {
            return "读取媒体信息失败：没有返回结果。";
        }
        if (!info.success) {
            if (info.summary != null && !info.summary.trim().isEmpty()) {
                return info.summary;
            }
            return "读取媒体信息失败：" + (info.error == null ? "未知错误" : info.error);
        }
        return truncate(info.summary, MODEL_OUTPUT_LIMIT);
    }

    private String getAppInfo(JSONObject args) {
        String packageName = args.optString("package", "").trim();
        if (packageName.isEmpty()) {
            return "缺少 package 参数（应用包名）。可先用 list_installed_apps 查询。";
        }
        AppTools.AppDetails details = AppTools.getAppInfo(context, packageName);
        if (details == null) {
            return "查询应用信息失败：没有返回结果。";
        }
        if (!details.success) {
            return "查询应用信息失败：" + (details.error == null ? "未知错误" : details.error);
        }
        return truncate(details.summary, MODEL_OUTPUT_LIMIT);
    }

    private String installApk(JSONObject args) {
        String absolute = resolvePath(args.optString("path", ""));
        if (absolute.isEmpty()) {
            return "缺少 path 参数（要安装的 .apk 文件路径）。";
        }
        File apk = new File(absolute);
        if (!apk.exists()) {
            return "APK 文件不存在：" + apk.getAbsolutePath();
        }
        if (!isAllowedPath(apk)) {
            return "出于安全考虑，只能安装手机存储或应用 home 里的 APK：" + apk.getAbsolutePath();
        }
        AppTools.ActionResult result = AppTools.installApk(context, apk);
        if (result == null) {
            return "安装请求失败：没有返回结果。";
        }
        return result.message;
    }

    private String uninstallApp(JSONObject args) {
        String packageName = args.optString("package", "").trim();
        if (packageName.isEmpty()) {
            return "缺少 package 参数（要卸载的应用包名）。可先用 list_installed_apps 或 get_app_info 核对。";
        }
        AppTools.ActionResult result = AppTools.uninstallApp(context, packageName);
        if (result == null) {
            return "卸载请求失败：没有返回结果。";
        }
        return result.message;
    }

    private String openAppSettings(JSONObject args) {
        String packageName = args.optString("package", "").trim();
        if (packageName.isEmpty()) {
            return "缺少 package 参数（应用包名）。";
        }
        AppTools.ActionResult result = AppTools.openAppSettings(context, packageName);
        if (result == null) {
            return "打开应用信息页失败：没有返回结果。";
        }
        return result.message;
    }

    private String systemStatus(JSONObject args) {
        String section = args.optString("section", "all");
        SystemStatusTools.Status status = SystemStatusTools.collect(context, section);
        if (status == null) {
            return "读取系统状态失败：没有返回结果。";
        }
        if (status.summary != null && !status.summary.trim().isEmpty()) {
            return truncate(status.summary, MODEL_OUTPUT_LIMIT);
        }
        return status.success ? "没有采集到系统状态信息。" : ("读取系统状态失败：" + status.error);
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

    // ==================== 下载 / 网盘工具 ====================

    private static final class PanView {
        PanShare share;
        List<PanEntry> entries;
        long total;
        String title;
        String folder;
    }

    private static String normalizeFolder(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static PanEntry findEntry(List<PanEntry> entries, String name, boolean wantDir) {
        for (PanEntry e : entries) {
            if (e.dir == wantDir && e.name.equals(name)) return e;
        }
        for (PanEntry e : entries) {
            if (e.dir == wantDir && e.name.equalsIgnoreCase(name)) return e;
        }
        return null;
    }

    private PanView browsePan(String linkText, String passcode, String cookie, String folderRaw)
            throws Exception {
        PanShare cur = PanClient.resolve(linkText, passcode == null ? "" : passcode.trim(), cookie);
        List<PanEntry> entries = cur.entries;
        long total = cur.total;
        String title = cur.title;
        String folder = normalizeFolder(folderRaw);
        if (!folder.isEmpty()) {
            for (String seg : folder.split("/")) {
                if (seg.isEmpty()) continue;
                PanEntry dir = findEntry(entries, seg, true);
                if (dir == null) {
                    throw new PanException("找不到子文件夹「" + seg + "」。可以先用 parse_pan_share 查看当前目录。");
                }
                PanClient.Listing listing = PanClient.listAll(cur.provider, cur.pwdId,
                        cur.stoken, dir.fid, cookie);
                cur = cur.withStoken(listing.stoken);
                entries = listing.entries;
                total = listing.total;
                if (listing.title != null && !listing.title.isEmpty()) title = listing.title;
            }
        }
        PanView v = new PanView();
        v.share = cur;
        v.entries = entries;
        v.total = total;
        v.title = title;
        v.folder = folder;
        return v;
    }

    private static String describePanError(PanException e) {
        String msg = e.getMessage() == null ? "网盘操作失败" : e.getMessage();
        if (e.needLogin) {
            msg += "\n这个文件需要登录 Cookie。请让用户在「网盘分享下载」页填写已登录的 "
                    + "pan.quark.cn 或 drive.uc.cn Cookie（不要把 Cookie 发到聊天里），或由用户手动下载。";
        }
        return msg;
    }

    private static String panProviderLabel(String provider) {
        return PanLink.QUARK.equals(provider) ? "夸克网盘" : "UC 网盘";
    }

    private String parsePanShare(JSONObject args) {
        String link = args.optString("link", "").trim();
        if (link.isEmpty()) return "缺少 link 参数。";
        String passcode = args.optString("passcode", "");
        String cookie = args.optString("cookie", "").trim();
        String folder = args.optString("folder", "");
        try {
            PanView v = browsePan(link, passcode, cookie, folder);
            StringBuilder sb = new StringBuilder();
            sb.append(panProviderLabel(v.share.provider)).append(" · ").append(v.title).append('\n');
            sb.append("当前目录：").append(v.folder.isEmpty() ? "根目录" : v.folder).append('\n');
            sb.append("条目：").append(v.entries.size()).append(" 项");
            if (v.total > v.entries.size()) sb.append("（分享总计约 ").append(v.total).append(" 项）");
            sb.append('\n');
            int limit = Math.min(v.entries.size(), 100);
            for (int i = 0; i < limit; i++) {
                PanEntry e = v.entries.get(i);
                if (e.dir) {
                    sb.append(" [文件夹] ").append(e.name).append('\n');
                } else {
                    sb.append(" - ").append(e.name).append("  (").append(DownloadUtils.formatBytes(e.size))
                            .append(")\n");
                }
            }
            if (v.entries.size() > limit) {
                sb.append(" …还有 ").append(v.entries.size() - limit).append(" 项未显示。\n");
            }
            sb.append("\n下载某个文件请调用 download_pan_file（link + path）；path 可写文件名，也可写「文件夹/文件名」；")
                    .append("要查看子文件夹请用 parse_pan_share 的 folder 参数。夸克 / UC 非图片文件通常需要登录 Cookie。");
            return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
        } catch (PanException e) {
            return describePanError(e);
        } catch (Exception e) {
            return "解析分享失败：" + e.getMessage();
        }
    }

    private File resolveDownloadDir(String raw) {
        File root = AlpineExec.externalRoot();
        String d = raw == null ? "" : raw.trim();
        if (d.isEmpty()) {
            d = new File(root, Environment.DIRECTORY_DOWNLOADS).getAbsolutePath();
        } else if ("/sdcard".equals(d)) {
            d = root.getAbsolutePath();
        } else if (d.startsWith("/sdcard/")) {
            d = new File(root, d.substring("/sdcard/".length())).getAbsolutePath();
        } else if (d.startsWith("~/")) {
            d = new File(root, d.substring(2)).getAbsolutePath();
        } else if (!d.startsWith("/")) {
            d = new File(root, d).getAbsolutePath();
        }
        File dir = new File(d);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return null;
        return dir;
    }

    private String startDownloadServiceNote() {
        try {
            DownloadService.start(context);
            return "";
        } catch (Exception e) {
            return "\n（提示：前置保活服务启动失败，请保持应用在前台，或重新打开文件下载页）";
        }
    }

    private String downloadUrl(JSONObject args) {
        String raw = args.optString("url", "").trim();
        String url = DownloadUtils.extractUrl(raw);
        if (url == null || !DownloadUtils.isHttpUrl(url)) {
            return "url 不是有效的 http/https 链接。网盘分享链接请用 download_pan_file。";
        }
        String name = args.optString("filename", "").trim();
        if (!name.isEmpty()) {
            String problem = DownloadUtils.validateUserFileName(name);
            if (problem != null) return "filename 不合法：" + problem;
        }
        File dir = resolveDownloadDir(args.optString("directory", ""));
        if (dir == null) return "保存目录不存在且无法创建。";
        String referer = args.optString("referer", "").trim();
        if (!referer.isEmpty() && !DownloadUtils.isHttpUrl(referer)) return "referer 不是有效的 http/https 链接。";
        String cookie = args.optString("cookie", "").trim();
        String ua = args.optString("user_agent", "").trim();
        int threads = DownloadUtils.normalizeThreads(args.optInt("threads", DownloadUtils.DEFAULT_THREADS));
        MultiThreadDownloader.Request request = new MultiThreadDownloader.Request(url, dir,
                name.isEmpty() ? null : name, threads,
                referer.isEmpty() ? null : referer,
                cookie.isEmpty() ? null : cookie,
                ua.isEmpty() ? null : ua);
        DownloadCenter center = DownloadCenter.get();
        center.init(context);
        if (!center.enqueue(request)) return "加入下载队列失败（当前任务状态不允许，或链接无效）。";
        String note = startDownloadServiceNote();
        DownloadCenter.Snapshot s = center.getSnapshot();
        return "已加入下载队列。\n保存目录：" + dir.getAbsolutePath()
                + "\n文件名：" + (name.isEmpty() ? "按响应头/URL 自动确定" : name)
                + "\n线程：" + threads + "\n当前状态：" + s.state + "；排队 " + s.queued + " 项" + note
                + "\n用 list_downloads 查看进度；pause_download / resume_download / cancel_download 控制。";
    }

    private String listDownloads(JSONObject args) {
        DownloadCenter center = DownloadCenter.get();
        center.init(context);
        List<DownloadCenter.TaskInfo> tasks = center.getTaskInfos();
        DownloadCenter.Snapshot s = center.getSnapshot();
        if (tasks.isEmpty() && s.state == DownloadCenter.State.IDLE) {
            return "下载队列为空（没有进行中或排队的任务）。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("总体状态：").append(s.state)
                .append("；排队：").append(s.queued).append(" 项\n");
        if (s.error != null && !s.error.isEmpty()) sb.append("最近错误：").append(s.error).append('\n');
        if (tasks.isEmpty()) {
            sb.append("当前：").append(s.fileName == null ? "（准备中）" : s.fileName)
                    .append("  ").append(DownloadUtils.formatBytes(s.downloaded));
            if (s.total > 0) sb.append(" / ").append(DownloadUtils.formatBytes(s.total));
            sb.append("  ").append(s.speed > 0 ? DownloadUtils.formatSpeed(s.speed) : "");
        } else {
            for (int i = 0; i < tasks.size(); i++) {
                DownloadCenter.TaskInfo t = tasks.get(i);
                sb.append(i + 1).append(". [").append(t.status).append("] ").append(t.name)
                        .append("  ").append(DownloadUtils.formatBytes(t.downloaded));
                if (t.total > 0) sb.append(" / ").append(DownloadUtils.formatBytes(t.total));
                sb.append("  → ").append(t.dirPath).append('\n');
            }
        }
        return truncate(sb.toString(), MODEL_OUTPUT_LIMIT);
    }

    private String pauseDownload(JSONObject args) {
        DownloadCenter center = DownloadCenter.get();
        center.init(context);
        DownloadCenter.State st = center.getSnapshot().state;
        if (center.isPaused() || st == DownloadCenter.State.PAUSED) return "当前下载已经处于暂停状态。";
        if (!center.isActive()) return "当前没有正在进行的下载，无法暂停（状态：" + st + "）。";
        center.pause();
        return "已请求暂停下载：会保留已下载的分段和断点，之后可用 resume_download 继续。";
    }

    private String resumeDownload(JSONObject args) {
        DownloadCenter center = DownloadCenter.get();
        center.init(context);
        DownloadCenter.State st = center.getSnapshot().state;
        if (center.isActive()) return "当前正在下载中，无需继续。";
        if (!center.isPaused()) return "没有已暂停的任务可继续（状态：" + st + "）。";
        boolean ok = center.resume();
        if (!ok) return "继续下载失败：没有可恢复的暂停任务。";
        String note = startDownloadServiceNote();
        return "已继续下载，将从断点接着下。" + note;
    }

    private String cancelDownload(JSONObject args) {
        DownloadCenter center = DownloadCenter.get();
        center.init(context);
        DownloadCenter.State st = center.getSnapshot().state;
        if (st == DownloadCenter.State.IDLE) return "当前没有可取消的下载任务。";
        center.cancel();
        return "已请求取消当前下载并清空队列，同时清理这次任务的临时分片和断点文件。已完成的其它文件不受影响。";
    }

    private String downloadPanFile(JSONObject args) {
        String link = args.optString("link", "").trim();
        if (link.isEmpty()) return "缺少 link 参数。";
        String path = args.optString("path", "").trim().replace('\\', '/');
        if (path.isEmpty()) return "缺少 path 参数（文件名或 文件夹/文件名）。";
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        String folder = args.optString("folder", "");
        int slash = path.lastIndexOf('/');
        String fileName = path;
        if (slash >= 0) {
            String extra = path.substring(0, slash);
            folder = folder.trim().isEmpty() ? extra : (normalizeFolder(folder) + "/" + extra);
            fileName = path.substring(slash + 1);
        }
        if (fileName.isEmpty()) return "path 需要以文件名结尾。";
        String passcode = args.optString("passcode", "");
        String cookie = args.optString("cookie", "").trim();
        File dir = resolveDownloadDir(args.optString("directory", ""));
        if (dir == null) return "保存目录不存在且无法创建。";
        try {
            PanView v = browsePan(link, passcode, cookie, folder);
            PanEntry file = findEntry(v.entries, fileName, false);
            if (file == null) {
                StringBuilder names = new StringBuilder();
                int n = 0;
                for (PanEntry e : v.entries) {
                    if (e.dir || n >= 12) continue;
                    if (names.length() > 0) names.append("、");
                    names.append(e.name);
                    n++;
                }
                return "在目录「" + (normalizeFolder(folder).isEmpty() ? "根目录" : normalizeFolder(folder))
                        + "」里找不到文件「" + fileName + "」。"
                        + (names.length() == 0 ? "该目录下没有文件，可能是子文件夹，请用 parse_pan_share 查看 folder。"
                        : "该目录下的文件有：" + names + "。");
            }
            PanDownloadTarget target = PanClient.resolveDownload(v.share, file, cookie);
            String safeName = DownloadUtils.sanitizeFileName(file.name);
            if (safeName == null || safeName.trim().isEmpty()) safeName = "download.bin";
            int threads = DownloadUtils.normalizeThreads(args.optInt("threads", DownloadUtils.DEFAULT_THREADS));
            MultiThreadDownloader.Request request = new MultiThreadDownloader.Request(
                    target.url, dir, safeName, threads, target.referer, target.cookie, target.userAgent);
            DownloadCenter center = DownloadCenter.get();
            center.init(context);
            if (!center.enqueue(request)) return "加入下载队列失败（当前任务状态不允许，或直链无效）。";
            String note = startDownloadServiceNote();
            return "已把网盘文件加入下载队列。\n文件：" + file.name + "（" + DownloadUtils.formatBytes(file.size) + "）"
                    + "\n来源：" + panProviderLabel(v.share.provider) + " · " + v.title
                    + "\n保存目录：" + dir.getAbsolutePath() + "\n当前状态：" + center.getSnapshot().state + note
                    + "\n用 list_downloads 查看进度；pause_download / resume_download / cancel_download 控制。";
        } catch (PanException e) {
            return "网盘取链失败：" + describePanError(e);
        } catch (Exception e) {
            return "网盘下载失败：" + e.getMessage();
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

    private static JSONObject object(String key1, JSONObject value1,
                                     String key2, JSONObject value2,
                                     String key3, JSONObject value3,
                                     String key4, JSONObject value4) {
        JSONObject result = object(key1, value1, key2, value2, key3, value3);
        put(result, key4, value4);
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
