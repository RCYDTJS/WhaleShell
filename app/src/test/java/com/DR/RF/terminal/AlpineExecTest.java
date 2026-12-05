package com.DR.RF.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * AlpineExec 纯逻辑单元测试（不依赖 Android 运行时）：
 * 命令脚本拼装、marker 解析、输出截断、ANSI 清理。
 */
public class AlpineExecTest {

    @Test
    public void markerIsUniqueAndWellFormed() {
        String first = AlpineExec.newMarker();
        String second = AlpineExec.newMarker();
        assertTrue(first.startsWith("__WHALE_"));
        assertTrue(first.endsWith("__"));
        assertNotEquals(first, second);
    }

    @Test
    public void alpineScriptQuotesCommand() {
        String marker = "__WHALE_test__";
        String script = AlpineExec.buildCommandScript("echo 'hi'", marker);
        assertTrue(script.startsWith("/bin/sh -c 'echo '\\''hi'\\'''"));
        assertTrue(script.contains(marker));
        assertTrue(script.contains(AlpineExec.PWD_MARK));
        assertTrue(script.contains("\"$__whale_ec\" \"$PWD\""));
    }

    @Test
    public void systemScriptUsesPathSh() {
        String script = AlpineExec.buildSystemScript("ls /", "__WHALE_x__");
        assertTrue(script.startsWith("sh -c 'ls /'"));
        assertTrue(script.contains(AlpineExec.PWD_MARK));
    }

    @Test
    public void markerLineParsesExitCodeAndCwd() {
        String marker = "__WHALE_abc__";
        AlpineExec.MarkerInfo info = AlpineExec.parseMarkerLine(
                marker + "0" + AlpineExec.PWD_MARK + "/home", marker);
        assertTrue(info.found);
        assertEquals(0, info.exitCode);
        assertEquals("/home", info.cwd);

        AlpineExec.MarkerInfo failed = AlpineExec.parseMarkerLine(
                "some output " + marker + "127" + AlpineExec.PWD_MARK + "/etc", marker);
        assertTrue(failed.found);
        assertEquals(127, failed.exitCode);
        assertEquals("/etc", failed.cwd);
    }

    @Test
    public void markerLineHandlesBadExitCode() {
        String marker = "__WHALE_abc__";
        AlpineExec.MarkerInfo info = AlpineExec.parseMarkerLine(
                marker + "oops" + AlpineExec.PWD_MARK + "/home", marker);
        assertFalse(info.found);
        assertEquals(-1, info.exitCode);

        AlpineExec.MarkerInfo missing = AlpineExec.parseMarkerLine("plain output", marker);
        assertFalse(missing.found);
    }

    @Test
    public void shellSingleQuoteEscapes() {
        assertEquals("'abc'", AlpineExec.shellSingleQuote("abc"));
        assertEquals("'a'\\''b'", AlpineExec.shellSingleQuote("a'b"));
    }

    @Test
    public void truncateKeepsHeadAndTail() {
        assertEquals("short", AlpineExec.truncate("short", 100));
        assertEquals("", AlpineExec.truncate(null, 100));

        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            builder.append('x');
        }
        builder.append("TAIL_MARK");
        String truncated = AlpineExec.truncate(builder.toString(), 100);
        assertTrue(truncated.startsWith("xxx"));
        assertTrue(truncated.contains("输出过长"));
        assertTrue(truncated.endsWith("TAIL_MARK"));
        assertTrue(truncated.length() < 250);
    }

    @Test
    public void stripAnsiRemovesColorCodes() {
        assertEquals("hello", AlpineExec.stripAnsi("\u001B[1;32mhello\u001B[0m"));
        assertEquals("plain", AlpineExec.stripAnsi("plain"));
    }
}
