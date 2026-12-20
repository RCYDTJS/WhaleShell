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
 * 都在 definitions 里，主智能体 23 个、子智能体 22 个（不含 run_subagent）。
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
                WhaleTools.TOOL_LIST_TRASH, WhaleTools.TOOL_RESTORE_TRASH
        };
        for (String name : required) {
            assertTrue("缺少工具：" + name, names.contains(name));
        }
        assertEquals("主智能体工具总数", 23, tools.length());
        assertEquals(23, names.size());
    }

    @Test
    public void subAgentHasNoRunSubagentTool() throws Exception {
        JSONArray tools = WhaleTools.definitions(false);
        Set<String> names = names(tools);
        assertFalse(names.contains("run_subagent"));
        assertEquals(22, tools.length());
        assertTrue(names.contains("get_file_info"));
        assertTrue(names.contains("trash_file"));
        assertTrue(names.contains("restore_trash"));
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
}
