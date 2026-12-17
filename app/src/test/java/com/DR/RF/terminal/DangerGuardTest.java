package com.DR.RF.terminal;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 危险命令识别单元测试。
 * 重点：会清空根目录 / 手机存储 / App 数据 / home 的递归删除必须命中，普通删除不能误报。
 */
public class DangerGuardTest {

    private static void dangerous(String command) {
        assertNotNull("应当判定为危险: " + command, DangerGuard.check(command, true));
        assertNotNull("应当判定为危险(Alpine): " + command, DangerGuard.check(command, false));
    }

    private static void dangerousSystemOnly(String command) {
        assertNotNull("系统 Shell 下应当判定为危险: " + command, DangerGuard.check(command, true));
    }

    private static void safe(String command) {
        assertNull("不应判定为危险: " + command, DangerGuard.check(command, true));
        assertNull("不应判定为危险(Alpine): " + command, DangerGuard.check(command, false));
    }

    @Test
    public void rootWipeIsDetected() {
        dangerous("rm -rf /");
        dangerous("rm -rf /*");
        dangerous("rm -fr /");
        dangerous("rm -rf --no-preserve-root /");
        dangerous("rm --recursive --force /*");
        dangerous("rm -rf -- /");
        dangerous("sudo rm -rf /");
        dangerous("/system/bin/rm -rf /");
        dangerous("busybox rm -rf /*");
        dangerous("rm -rf \"/\"");
        dangerous("rm -rf / ; echo done");
    }

    @Test
    public void storageWipeIsDetected() {
        dangerous("rm -rf /sdcard");
        dangerous("rm -rf /sdcard/");
        dangerous("rm -rf /sdcard/*");
        dangerous("rm -rf /storage/emulated/0");
        dangerous("rm -rf /storage/emulated/0/*");
    }

    @Test
    public void homeAndAppDataWipeIsDetected() {
        dangerous("rm -rf ~");
        dangerous("rm -rf ~/*");
        dangerous("rm -rf $HOME");
        dangerous("rm -rf ${HOME}/*");
        dangerous("rm -rf /home");
        dangerous("rm -rf /home/*");
        dangerous("rm -rf /data");
        dangerous("rm -rf /data/data/com.DR.RF");
        dangerous("rm -rf /data/user/0/com.DR.RF");
    }

    @Test
    public void wildcardInCurrentDirectoryIsDetected() {
        dangerous("rm -rf *");
        dangerous("rm -rf ./*");
        dangerous("cd / && rm -rf *");
    }

    @Test
    public void normalDeletesAreNotFlagged() {
        safe("rm -rf /tmp/build");
        safe("rm -rf build");
        safe("rm -rf /home/user/project/cache");
        safe("rm file.txt");
        safe("rm -f a.log b.log");
        safe("rm -r ./dist");
        safe("echo rm -rf /");
        safe("ls -la /");
        safe("rm -rf /sdcard/Download/old.zip");
        safe("rm -rf /storage/emulated/0/Download/old.zip");
        safe("apk add python3");
    }

    @Test
    public void messageExplainsSystemShellDanger() {
        DangerGuard.Risk risk = DangerGuard.check("rm -rf /*", true);
        assertNotNull(risk);
        assertTrue(risk.title.contains("根目录"));
        assertTrue(risk.detail.contains("所有文件访问权限"));
    }

    @Test
    public void messageExplainsAlpineDanger() {
        DangerGuard.Risk risk = DangerGuard.check("rm -rf /*", false);
        assertNotNull(risk);
        assertTrue(risk.detail.contains("Alpine"));
        assertFalse(risk.detail.contains("所有文件访问权限"));
    }

    @Test
    public void nullAndBlankAreSafe() {
        assertNull(DangerGuard.check(null, true));
        assertNull(DangerGuard.check("   ", true));
        assertNull(DangerGuard.check("", false));
    }
}
