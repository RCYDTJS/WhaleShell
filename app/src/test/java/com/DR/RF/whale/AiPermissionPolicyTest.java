package com.DR.RF.whale;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 0.1.22.0 AI 权限策略：只读/确认/自动三种模式与操作预览。 */
public class AiPermissionPolicyTest {

    @Test
    public void readOnlyModeAllowsOnlyReadTools() {
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "read_file"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "list_dir"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "parse_pan_share"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "list_downloads"));
        assertEquals(AiPermissionPolicy.Decision.DENY,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "write_file"));
        assertEquals(AiPermissionPolicy.Decision.DENY,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "delete_file"));
        assertEquals(AiPermissionPolicy.Decision.DENY,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "run_linux_command"));
        assertEquals(AiPermissionPolicy.Decision.DENY,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "download_url"));
        assertEquals(AiPermissionPolicy.Decision.DENY,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_READONLY, "install_apk"));
    }

    @Test
    public void confirmModeAsksForWriteToolsAndAllowsReads() {
        assertEquals(AiPermissionPolicy.Decision.CONFIRM,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_CONFIRM, "write_file"));
        assertEquals(AiPermissionPolicy.Decision.CONFIRM,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_CONFIRM, "run_linux_command"));
        assertEquals(AiPermissionPolicy.Decision.CONFIRM,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_CONFIRM, "download_pan_file"));
        assertEquals(AiPermissionPolicy.Decision.CONFIRM,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_CONFIRM, "some_future_tool"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_CONFIRM, "read_file"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_CONFIRM, "get_file_info"));
    }

    @Test
    public void autoModeAllowsAllButUnknownModeFallsBackToConfirm() {
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_AUTO, "write_file"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_AUTO, "delete_file"));
        assertEquals(AiPermissionPolicy.Decision.ALLOW,
                AiPermissionPolicy.decide(AiPermissionPolicy.MODE_AUTO, "run_linux_command"));
        assertEquals(AiPermissionPolicy.Decision.CONFIRM,
                AiPermissionPolicy.decide("garbage", "write_file"));
    }

    @Test
    public void modeNormalizationAndLabels() {
        assertEquals(AiPermissionPolicy.MODE_READONLY,
                AiPermissionPolicy.normalizeMode(AiPermissionPolicy.MODE_READONLY));
        assertEquals(AiPermissionPolicy.MODE_AUTO,
                AiPermissionPolicy.normalizeMode(AiPermissionPolicy.MODE_AUTO));
        assertEquals(AiPermissionPolicy.MODE_CONFIRM, AiPermissionPolicy.normalizeMode(null));
        assertEquals(AiPermissionPolicy.MODE_CONFIRM, AiPermissionPolicy.normalizeMode(""));
        assertEquals(AiPermissionPolicy.MODE_CONFIRM, AiPermissionPolicy.normalizeMode("unknown"));
        assertTrue(AiPermissionPolicy.modeLabel(AiPermissionPolicy.MODE_READONLY).contains("只读"));
        assertTrue(AiPermissionPolicy.modeLabel(AiPermissionPolicy.MODE_CONFIRM).contains("确认"));
        assertTrue(AiPermissionPolicy.modeLabel(AiPermissionPolicy.MODE_AUTO).contains("自动"));
        assertTrue(AiPermissionPolicy.isReadOnlyTool("search_files"));
        assertFalse(AiPermissionPolicy.isReadOnlyTool("some_future_tool"));
        assertFalse(AiPermissionPolicy.isReadOnlyTool(null));
    }

    @Test
    public void previewShowsWhatWillHappen() {
        String cmd = AiPermissionPolicy.preview("run_linux_command",
                "{\"command\":\"rm -rf /storage/emulated/0/Download/a.txt\"}");
        assertTrue(cmd.contains("将执行 Linux 命令"));
        assertTrue(cmd.contains("rm -rf"));
        String rename = AiPermissionPolicy.preview("rename_file",
                "{\"path\":\"/sdcard/a.txt\",\"new_name\":\"b.txt\"}");
        assertTrue(rename.contains("/sdcard/a.txt"));
        assertTrue(rename.contains("b.txt"));
        String download = AiPermissionPolicy.preview("download_url",
                "{\"url\":\"https://example.com/a.apk\",\"filename\":\"a.apk\"}");
        assertTrue(download.contains("将下载到后台队列"));
        assertTrue(download.contains("文件名：a.apk"));
        String unknown = AiPermissionPolicy.preview("some_future_tool", "{\"x\":1}");
        assertTrue(unknown.contains("工具参数"));
        assertTrue(unknown.contains("some_future_tool"));
    }

    @Test
    public void longCommandPreviewIsClipped() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2000; i++) sb.append('a');
        String p = AiPermissionPolicy.preview("run_linux_command",
                "{\"command\":\"" + sb + "\"}");
        assertTrue(p.contains("已截断"));
        assertTrue(p.length() < 1900);
    }
}
