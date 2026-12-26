package com.DR.RF.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 0.1.19.0 手机存储路由纯逻辑测试：
 * rw / ro / off 三种挂载模式下的命令与 cwd 改写、系统 Shell 回退、URL 不误伤。
 */
public class AlpinePathRouterTest {

    private static final String HOST = "/storage/emulated/0";
    private static final String HOME = "/data/user/0/com.DR.RF/files/alpine/home";

    private static AlpinePathRouter.Plan plan(String cmd, String cwd, String mode) {
        return AlpinePathRouter.plan(cmd, cwd, mode, HOST, HOME);
    }

    @Test
    public void rwMapsSdcardAndPrimaryStorageIntoAlpine() {
        AlpinePathRouter.Plan a = plan("ls /sdcard/Download", "/home", "rw");
        assertFalse(a.useSystemShell);
        assertEquals("ls /mnt/sdcard/Download", a.command);
        assertEquals("/home", a.cwd);
        assertTrue(a.mapped);
        assertTrue(a.note.contains("/mnt/sdcard"));

        AlpinePathRouter.Plan b = plan("ls /storage/emulated/0", "/home", "rw");
        assertFalse(b.useSystemShell);
        assertEquals("ls /mnt/sdcard", b.command);

        AlpinePathRouter.Plan c = plan("ls /storage/self/primary/Music", "/home", "rw");
        assertFalse(c.useSystemShell);
        assertEquals("ls /mnt/sdcard/Music", c.command);
    }

    @Test
    public void alreadyGuestPathsStayUnchanged() {
        AlpinePathRouter.Plan p = plan("ls /mnt/sdcard/Download", "/home", "rw");
        assertFalse(p.useSystemShell);
        assertEquals("ls /mnt/sdcard/Download", p.command);
        assertTrue(p.mapped);
    }

    @Test
    public void pureAlpineCommandGetsNoStorageNote() {
        AlpinePathRouter.Plan p = plan("ls /etc && cat /home/a.txt", "/home", "rw");
        assertFalse(p.useSystemShell);
        assertEquals("ls /etc && cat /home/a.txt", p.command);
        assertFalse(p.mapped);
        assertEquals("", p.note);
    }

    @Test
    public void quotedPathsAndOperatorsArePreserved() {
        assertEquals("cat \"/mnt/sdcard/My File.txt\"",
                plan("cat \"/sdcard/My File.txt\"", "/home", "rw").command);
        assertEquals("ls /mnt/sdcard; echo done",
                plan("ls /sdcard; echo done", "/home", "rw").command);
        assertEquals("echo /mnt/sdcard/a>/tmp/x",
                plan("echo /sdcard/a>/tmp/x", "/home", "rw").command);
        assertEquals("OUT=/mnt/sdcard/a.txt echo hi",
                plan("OUT=/sdcard/a.txt echo hi", "/home", "rw").command);
    }

    @Test
    public void urlsAndRelativePathsAreNotRewritten() {
        String cmd = "curl https://example.com/sdcard/x && cat ./sdcard/a && echo a/sdcard";
        AlpinePathRouter.Plan p = plan(cmd, "/home", "rw");
        assertFalse(p.useSystemShell);
        assertEquals(cmd, p.command);
        assertFalse(p.mapped);
    }

    @Test
    public void roModeStillUsesAlpineAndSaysReadOnly() {
        AlpinePathRouter.Plan p = plan("cat /sdcard/a.txt", "/home", "ro");
        assertFalse(p.useSystemShell);
        assertEquals("cat /mnt/sdcard/a.txt", p.command);
        assertTrue(p.mapped);
        assertTrue(p.note.contains("只读"));
    }

    @Test
    public void offModeRoutesStorageCommandsToSystemShell() {
        AlpinePathRouter.Plan p = plan("ls /sdcard/Download && cat /storage/emulated/0/a", "/home", "off");
        assertTrue(p.useSystemShell);
        assertEquals("ls " + HOST + "/Download && cat " + HOST + "/a", p.command);
        assertEquals(HOME, p.cwd);
        assertTrue(p.mapped);
        assertTrue(p.note.contains("存储挂载已关闭"));
    }

    @Test
    public void offModeKeepsNonStorageCommandsInAlpine() {
        AlpinePathRouter.Plan p = plan("ls /etc", "/home", "off");
        assertFalse(p.useSystemShell);
        assertEquals("ls /etc", p.command);
        assertEquals("/home", p.cwd);
        assertFalse(p.mapped);
    }

    @Test
    public void unmappableStorageFallsBackToSystemEvenInRw() {
        AlpinePathRouter.Plan p = plan("ls /storage/emulated/1 && cat /home/a.txt", "/home", "rw");
        assertTrue(p.useSystemShell);
        assertTrue(p.note.contains("无法映射"));
        assertEquals("ls /storage/emulated/1 && cat " + HOME + "/a.txt", p.command);
        assertEquals(HOME, p.cwd);
    }

    @Test
    public void currentCwdIsMappedForEachBackend() {
        AlpinePathRouter.Plan alpine = plan("ls", "/storage/emulated/0/Download", "rw");
        assertFalse(alpine.useSystemShell);
        assertEquals("/mnt/sdcard/Download", alpine.cwd);
        assertTrue(alpine.mapped);

        AlpinePathRouter.Plan system = plan("ls", "/mnt/sdcard/Download", "off");
        assertTrue(system.useSystemShell);
        assertEquals(HOST + "/Download", system.cwd);

        AlpinePathRouter.Plan homeBack = plan("pwd", HOME + "/work", "rw");
        assertFalse(homeBack.useSystemShell);
        assertEquals("/home/work", homeBack.cwd);
    }

    @Test
    public void toAlpinePathAndToSystemPathCoverAllAliases() {
        assertEquals("/mnt/sdcard", AlpinePathRouter.toAlpinePath("/sdcard"));
        assertEquals("/mnt/sdcard/Download", AlpinePathRouter.toAlpinePath("/storage/emulated/0/Download"));
        assertEquals("/mnt/sdcard/Music", AlpinePathRouter.toAlpinePath("/storage/self/primary/Music"));
        assertNull(AlpinePathRouter.toAlpinePath("/storage/emulated/1"));
        assertEquals("/home/x", AlpinePathRouter.toAlpinePath("/home/x"));

        assertEquals(HOST + "/Download", AlpinePathRouter.toSystemPath("/mnt/sdcard/Download", HOST, HOME));
        assertEquals(HOST + "/a", AlpinePathRouter.toSystemPath("/sdcard/a", HOST, HOME));
        assertEquals(HOME + "/x", AlpinePathRouter.toSystemPath("/home/x", HOST, HOME));
    }

    @Test
    public void rewriteForSystemMapsWholeCommand() {
        String out = AlpinePathRouter.rewriteForSystem(
                "cd /mnt/sdcard/Download && cp /sdcard/a /home/b", HOST, HOME);
        assertEquals("cd " + HOST + "/Download && cp " + HOST + "/a " + HOME + "/b", out);
    }

    @Test
    public void nullAndBlankInputsAreSafe() {
        AlpinePathRouter.Plan p = AlpinePathRouter.plan(null, null, null, null, null);
        assertFalse(p.useSystemShell);
        assertEquals("", p.command);
        assertEquals("/home", p.cwd);
        assertEquals("", AlpinePathRouter.toSystemPath("", HOST, HOME));
    }
}
