package com.DR.RF.terminal;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 终端纯逻辑单元测试（不依赖 Android 运行时）。
 * 覆盖：cd 路径解析、marker 解析、命令脚本拼装/转义、proot 参数生成。
 */
public class TerminalLogicTest {

    private static AlpineRuntime.ExecSpec spec() {
        String[] args = {
                "--kill-on-exit", "--link2symlink", "-0",
                "-r", "/data/root",
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "/data/home:/home",
                "-w", "/home",
                "/usr/bin/env", "-i",
                "HOME=/home", "PATH=/bin", "PS1=x",
                "/bin/sh", "-l"
        };
        return new AlpineRuntime.ExecSpec(
                "/data/libproot.so", args, new HashMap<String, String>(),
                "x86_64", "Alpine test", new File("/data/root"), new File("/data/home"));
    }

    @Test
    public void resolveGuestPathWorks() {
        assertEquals("/", TerminalSession.resolveGuestPath("/home", ".."));
        assertEquals("/home/foo", TerminalSession.resolveGuestPath("/home", "foo"));
        assertEquals("/etc", TerminalSession.resolveGuestPath("/home", "/etc"));
        assertEquals("/", TerminalSession.resolveGuestPath("/", ".."));
        assertEquals("/home/x", TerminalSession.resolveGuestPath("/home", "~/x"));
        assertEquals("/home/bar", TerminalSession.resolveGuestPath("/home/foo", "../bar"));
        assertEquals("/home", TerminalSession.resolveGuestPath("/home", ""));
        assertEquals("/home", TerminalSession.resolveGuestPath("/home", "~"));
        // 空参数等价于 cd ~（回到 home），而不是保持原目录
        assertEquals("/home", TerminalSession.resolveGuestPath("/home/foo/", ""));
        assertEquals("/home/foo", TerminalSession.resolveGuestPath("/home/foo", "."));
        assertEquals("/home/foo", TerminalSession.resolveGuestPath("/home/foo", "./"));
    }

    @Test
    public void parseMarkerExitWorks() {
        assertEquals(3, TerminalSession.parseMarkerExit("xx __DFM_CMD_DONE__3__DFM_PWD__/home"));
        assertEquals(0, TerminalSession.parseMarkerExit("__DFM_CMD_DONE__0__DFM_PWD__/"));
        assertEquals(Integer.MIN_VALUE, TerminalSession.parseMarkerExit("no marker here"));
        assertEquals(Integer.MIN_VALUE,
                TerminalSession.parseMarkerExit("__DFM_CMD_DONE__abc__DFM_PWD__/home"));
    }

    @Test
    public void shellSingleQuoteEscapes() {
        assertEquals("'abc'", TerminalSession.shellSingleQuote("abc"));
        assertEquals("'a'\\''b'", TerminalSession.shellSingleQuote("a'b"));
        assertEquals("'ls /'", TerminalSession.shellSingleQuote("ls /"));
    }

    @Test
    public void commandModeScriptIsWellFormed() {
        String script = TerminalSession.buildCommandModeScript("ls /");
        assertTrue(script.startsWith("/bin/sh -c 'ls /'; "));
        assertTrue(script.contains("__DFM_CMD_DONE__%s__DFM_PWD__%s"));
        assertTrue(script.contains("\"$__dfm_ec\" \"$PWD\""));
        // 命令里带单引号时必须正确转义，不能把外层脚本结构破坏掉
        String quoted = TerminalSession.buildCommandModeScript("echo 'hi'");
        assertTrue(quoted.contains("/bin/sh -c 'echo '\\''hi'\\'''"));
    }

    @Test
    public void loginFlagCanBeRemoved() {
        AlpineRuntime.Variant variant = AlpineRuntime.buildVariants(spec()).get(0);
        String[] loginArgs = AlpineRuntime.buildArgsWithLogin(variant, true);
        assertArrayEquals(variant.prootArgs, loginArgs);
        String[] plainArgs = AlpineRuntime.buildArgsWithLogin(variant, false);
        assertEquals(loginArgs.length - 1, plainArgs.length);
        assertEquals("/bin/sh", plainArgs[plainArgs.length - 1]);
        assertFalse(contains(plainArgs, "-l"));
    }

    @Test
    public void commandArgsUseWorkingDirAndEnv() {
        AlpineRuntime.ExecSpec spec = spec();
        AlpineRuntime.Variant variant = AlpineRuntime.buildVariants(spec).get(0);
        Map<String, String> extraEnv = new LinkedHashMap<>();
        extraEnv.put("FOO", "bar");
        String[] args = AlpineRuntime.buildCommandArgs(spec, variant, "echo hi", extraEnv, "/etc");

        int wIndex = indexOf(args, "-w");
        assertTrue(wIndex >= 0);
        assertEquals("/etc", args[wIndex + 1]);
        assertTrue(contains(args, "FOO=bar"));
        assertFalse(contains(args, "-l"));
        // 结尾必须是 sh -c <script>
        assertEquals(3, args.length - indexOf(args, "/bin/sh"));
        int shIndex = indexOf(args, "/bin/sh");
        assertEquals("-c", args[shIndex + 1]);
        assertEquals("echo hi", args[shIndex + 2]);
        // env 必须在 sh 之前
        assertTrue(indexOf(args, "/usr/bin/env") < shIndex);
    }

    @Test
    public void variantsHaveExpectedShape() {
        List<AlpineRuntime.Variant> variants = AlpineRuntime.buildVariants(spec());
        assertEquals(4, variants.size());
        assertEquals("default", variants.get(0).id);
        assertEquals("no_seccomp", variants.get(1).id);
        assertEquals("no_link2symlink", variants.get(2).id);
        assertEquals("minimal", variants.get(3).id);
        assertTrue(contains(variants.get(0).prootArgs, "--link2symlink"));
        assertFalse(contains(variants.get(2).prootArgs, "--link2symlink"));
        assertTrue(bindPair(variants.get(2).prootArgs, "/proc"));
        assertFalse(bindPair(variants.get(3).prootArgs, "/proc"));
        assertFalse(bindPair(variants.get(3).prootArgs, "/sys"));
        assertEquals("1", variants.get(1).environment.get("PROOT_NO_SECCOMP"));
        assertEquals("1", variants.get(3).environment.get("PROOT_NO_SECCOMP"));
    }

    private static boolean contains(String[] values, String target) {
        return indexOf(values, target) >= 0;
    }

    private static int indexOf(String[] values, String target) {
        for (int i = 0; i < values.length; i++) {
            if (target.equals(values[i])) {
                return i;
            }
        }
        return -1;
    }

    private static boolean bindPair(String[] values, String guestPath) {
        for (int i = 0; i + 1 < values.length; i++) {
            if ("-b".equals(values[i]) && guestPath.equals(values[i + 1])) {
                return true;
            }
        }
        return false;
    }
}
