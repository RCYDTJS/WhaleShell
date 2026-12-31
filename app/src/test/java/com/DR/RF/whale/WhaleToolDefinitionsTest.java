package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

/**
 * 工具定义的 JVM 检查（借助 testImplementation org.json，避免 Android 桩）：0.1.17.0 新增的 6 个工具
 * 历史新增工具与 0.1.20.0 下载/网盘 7 个工具都在 definitions 里；0.1.25.0 再加 3 个回收站/剪贴板工具。
 * 主智能体 45 个、子智能体 44 个（不含 run_subagent）。
 */
public class WhaleToolDefinitionsTest {

    private static Set<String> names(JSONArray tools) throws Exception {
        Set<String> names = new HashSet<String>();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.getJSONObject(i);
            names.add(tool.getJSONObject("function").getString("name"));
        }
        return names;
    }

    @Test
    public void includesAllNewToolsAndExistingOnes() throws Exception {
        JSONArray tools = WhaleTools.definitions(true);
        Set<String> names = names(tools);
        String[] required = {
                "run_linux_command", "read_file", "write_file", "list_dir", "list_installed_apps",
                "launch_app", "fetch_webpage", "delete_file", "open_file", "create_dir",
                "list_images", "image_info", "copy_file", "move_file", "rename_file",
                "set_wallpaper", "run_subagent",
                WhaleTools.TOOL_GET_FILE_INFO, WhaleTools.TOOL_STORAGE_SUMMARY,
                WhaleTools.TOOL_FIND_DUPLICATES, WhaleTools.TOOL_TRASH_FILE,
                WhaleTools.TOOL_LIST_TRASH, WhaleTools.TOOL_RESTORE_TRASH,
                // 0.1.18.0：压缩/解压、搜索、文本编辑、媒体、包管理、系统状态
                "compress_files", "extract_archive", "search_files", "edit_file",
                "process_image", "media_info", "get_app_info", "install_apk",
                "uninstall_app", "open_app_settings", "system_status",
                // 0.1.20.0：下载队列与夸克/UC 网盘分享
                "download_url", "list_downloads", "pause_download", "resume_download",
                "cancel_download", "parse_pan_share", "download_pan_file",
                // 0.1.25.0：清空回收站 / 彻底删除回收站单项 / 读取剪贴板
                "empty_trash", "delete_trash_item", "read_clipboard", "write_clipboard"
        };
        for (String name : required) {
            assertTrue("缺少工具：" + name, names.contains(name));
        }
        assertEquals("主智能体工具总数", 45, tools.length());
        assertEquals(45, names.size());
    }

    @Test
    public void subAgentHasNoRunSubagentTool() throws Exception {
        JSONArray tools = WhaleTools.definitions(false);
        Set<String> names = names(tools);
        assertFalse(names.contains("run_subagent"));
        assertEquals(44, tools.length());
        assertTrue(names.contains("get_file_info"));
        assertTrue(names.contains("trash_file"));
        assertTrue(names.contains("restore_trash"));
        assertTrue(names.contains("compress_files"));
        assertTrue(names.contains("edit_file"));
        assertTrue(names.contains("system_status"));
    }

    @Test
    public void listDirExposesSortAndHiddenParameters() throws Exception {
        JSONArray tools = WhaleTools.definitions(false);
        for (int i = 0; i < tools.length(); i++) {
            JSONObject fn = tools.getJSONObject(i).getJSONObject("function");
            if ("list_dir".equals(fn.getString("name"))) {
                JSONObject props = fn.getJSONObject("parameters").getJSONObject("properties");
                assertTrue(props.has("path"));
                assertTrue(props.has("sort_by"));
                assertTrue(props.has("order"));
                assertTrue(props.has("show_hidden"));
                return;
            }
        }
        throw new AssertionError("没有 list_dir 工具定义");
    }

    @Test
    public void newToolsExposeExpectedSchemas() throws Exception {
        JSONArray tools = WhaleTools.definitions(false);
        for (int i = 0; i < tools.length(); i++) {
            JSONObject fn = tools.getJSONObject(i).getJSONObject("function");
            String name = fn.getString("name");
            JSONObject params = fn.getJSONObject("parameters");
            JSONObject props = params.getJSONObject("properties");
            if ("edit_file".equals(name)) {
                assertTrue(props.has("path"));
                assertTrue(props.has("operation"));
                assertTrue(props.has("old_text"));
                assertTrue(props.has("new_text"));
                assertTrue(props.has("content"));
                assertTrue(props.has("line"));
                assertTrue(props.has("start_line"));
                assertTrue(props.has("end_line"));
                assertTrue(props.has("replace_all"));
                assertTrue(props.has("backup"));
                assertEquals(2, params.getJSONArray("required").length());
            } else if ("search_files".equals(name)) {
                assertTrue(props.has("path"));
                assertTrue(props.has("name"));
                assertTrue(props.has("content"));
                assertTrue(props.has("min_size"));
                assertTrue(props.has("max_size"));
                assertTrue(props.has("modified_after"));
                assertTrue(props.has("modified_before"));
                assertTrue(props.has("include_dirs"));
                assertTrue(props.has("case_sensitive"));
                assertTrue(props.has("max_results"));
            } else if ("compress_files".equals(name)) {
                assertTrue(props.has("source"));
                assertTrue(props.has("output"));
                assertTrue(props.has("format"));
                assertTrue(props.has("overwrite"));
            } else if ("extract_archive".equals(name)) {
                assertTrue(props.has("archive"));
                assertTrue(props.has("output_dir"));
                assertTrue(props.has("overwrite"));
            } else if ("process_image".equals(name)) {
                assertTrue(props.has("path"));
                assertTrue(props.has("output"));
                assertTrue(props.has("format"));
                assertTrue(props.has("quality"));
                assertTrue(props.has("max_width"));
                assertTrue(props.has("max_height"));
                assertTrue(props.has("overwrite"));
            } else if ("media_info".equals(name)) {
                assertTrue(props.has("path"));
            } else if ("get_app_info".equals(name)
                    || "uninstall_app".equals(name) || "open_app_settings".equals(name)) {
                assertTrue(props.has("package"));
            } else if ("install_apk".equals(name)) {
                assertTrue(props.has("path"));
            } else if ("system_status".equals(name)) {
                assertTrue(props.has("section"));
            }
        }
    }
}
