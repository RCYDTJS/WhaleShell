package com.DR.RF.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * CommandCatalog 纯 JVM 单元测试（不依赖 Android）。
 *
 * 覆盖：条数/字段完整性/分类覆盖、搜索（中英文、示例、别名、多关键字 AND、排序、空结果）、
 * 危险命令示例与警告、Alpine 与系统 Shell 可用性说明。
 */
public class CommandCatalogTest {

    private static final List<String> EXPECTED_CATEGORIES = Arrays.asList(
            "文件与目录", "文本处理", "搜索与查找", "压缩与解压", "权限与用户",
            "网络", "进程与系统", "磁盘与存储", "包管理", "危险命令");

    /** 中日韩统一表意文字（用于检查示例里不含中文） */
    private static final Pattern CJK = Pattern.compile("[\\u3400-\\u9fff\\uf900-\\ufaff]");

    private static List<String> names(List<CommandCatalog.Command> list) {
        List<String> out = new ArrayList<>();
        for (CommandCatalog.Command command : list) {
            out.add(command.name);
        }
        return out;
    }

    private static CommandCatalog.Command find(String name) {
        for (CommandCatalog.Command command : CommandCatalog.all()) {
            if (command.name.equals(name)) {
                return command;
            }
        }
        return null;
    }

    private static CommandCatalog.Command require(String name) {
        CommandCatalog.Command command = find(name);
        assertNotNull("目录里应该有命令：" + name, command);
        return command;
    }

    private static void assertContainsAll(List<CommandCatalog.Command> results, String... expectedNames) {
        List<String> actual = names(results);
        for (String expected : expectedNames) {
            assertTrue("搜索结果应包含 " + expected + "，实际：" + actual, actual.contains(expected));
        }
    }

    private static void assertContainsText(String actual, String... parts) {
        for (String part : parts) {
            assertTrue("应包含「" + part + "」，实际：" + actual, actual.contains(part));
        }
    }

    // ==================== 目录内容完整性 ====================

    @Test
    public void containsAtLeast70Commands() {
        assertTrue("命令条数应不少于 70，实际 " + CommandCatalog.all().size(),
                CommandCatalog.all().size() >= 70);
    }

    @Test
    public void commandNamesAreUnique() {
        Set<String> seen = new HashSet<>();
        for (CommandCatalog.Command command : CommandCatalog.all()) {
            assertTrue("命令名重复：" + command.name, seen.add(command.name));
        }
    }

    @Test
    public void allFieldsAreNonEmpty() {
        for (CommandCatalog.Command command : CommandCatalog.all()) {
            assertNotNull(command.name);
            assertFalse("name 不应为空", command.name.trim().isEmpty());
            assertNotNull(command.category);
            assertFalse(command.name + " 的 category 为空", command.category.trim().isEmpty());
            assertNotNull(command.summary);
            assertFalse(command.name + " 的 summary 为空", command.summary.trim().isEmpty());
            assertNotNull(command.example);
            assertFalse(command.name + " 的 example 为空", command.example.trim().isEmpty());
            assertNotNull(command.note);
            assertFalse(command.name + " 的 note 为空", command.note.trim().isEmpty());
            assertNotNull(command.name + " 的 keywords 为 null", command.keywords);
            assertTrue(command.name + " 的 keywords 为空", command.keywords.length > 0);
            for (String keyword : command.keywords) {
                assertNotNull(command.name + " 有关键字为 null", keyword);
                assertFalse(command.name + " 有空关键字", keyword.trim().isEmpty());
            }
            // 名称应在 keywords 里保留自身，便于按命令名搜索（大小写不敏感）
            boolean selfInKeywords = false;
            for (String keyword : command.keywords) {
                if (keyword.equalsIgnoreCase(command.name)) {
                    selfInKeywords = true;
                    break;
                }
            }
            assertTrue(command.name + " 的 keywords 应包含命令名本身", selfInKeywords);
        }
    }

    @Test
    public void examplesAreConcreteWithoutPlaceholdersOrChinese() {
        for (CommandCatalog.Command command : CommandCatalog.all()) {
            String example = command.example;
            assertFalse(command.name + " 的示例含占位符 '<'：" + example, example.contains("<"));
            assertFalse(command.name + " 的示例含省略号 '...'：" + example, example.contains("..."));
            assertFalse(command.name + " 的示例含中文：" + example, CJK.matcher(example).find());
            assertFalse(command.name + " 的示例含中文括号：" + example,
                    example.contains("（") || example.contains("）"));
            assertFalse(command.name + " 的示例首尾有空白：" + example,
                    !example.equals(example.trim()));
            assertTrue(command.name + " 的示例太短：" + example, example.length() >= 2);
            String lower = example.toLowerCase(Locale.ROOT);
            assertFalse(command.name + " 的示例含 TODO：" + example, lower.contains("todo"));
            assertFalse(command.name + " 的示例含 xxx：" + example, lower.contains("xxx"));
        }
    }

    @Test
    public void categoriesAreFixedOrderedAndAllUsed() {
        assertEquals("分类顺序应固定", EXPECTED_CATEGORIES, CommandCatalog.categories());

        List<String> allCategories = CommandCatalog.categories();
        Map<String, Integer> counts = new HashMap<>();
        for (String category : allCategories) {
            counts.put(category, 0);
        }
        for (CommandCatalog.Command command : CommandCatalog.all()) {
            assertTrue("出现未登记的分类：" + command.category, allCategories.contains(command.category));
            counts.put(command.category, counts.get(command.category) + 1);
        }
        for (String category : EXPECTED_CATEGORIES) {
            assertTrue("分类「" + category + "」至少应有 5 条命令，实际 " + counts.get(category),
                    counts.get(category) >= 5);
        }
    }

    @Test
    public void returnedListsAreDefensiveCopies() {
        List<CommandCatalog.Command> all = CommandCatalog.all();
        int size = all.size();
        all.clear();
        assertEquals("all() 返回的 List 被修改后不应影响目录", size, CommandCatalog.all().size());

        List<String> categories = CommandCatalog.categories();
        categories.clear();
        assertEquals("categories() 返回的 List 被修改后不应影响目录",
                EXPECTED_CATEGORIES, CommandCatalog.categories());

        List<CommandCatalog.Command> results = CommandCatalog.search("压缩");
        int resultSize = results.size();
        results.clear();
        assertEquals("search() 返回的 List 被修改后不应影响结果",
                resultSize, CommandCatalog.search("压缩").size());
        assertNotSame(CommandCatalog.all(), CommandCatalog.all());
    }

    // ==================== 搜索行为 ====================

    @Test
    public void emptyOrBlankQueryReturnsAll() {
        int total = CommandCatalog.all().size();
        assertEquals(total, CommandCatalog.search("").size());
        assertEquals(total, CommandCatalog.search("   ").size());
        assertEquals(total, CommandCatalog.search("\t\n ").size());
        assertEquals(total, CommandCatalog.search(null).size());
    }

    @Test
    public void searchIsCaseInsensitive() {
        List<CommandCatalog.Command> upper = CommandCatalog.search("LS");
        assertFalse("搜索 LS 应有结果", upper.isEmpty());
        assertEquals("ls 应排第一", "ls", upper.get(0).name);
        assertContainsAll(upper, "ls", "lsblk");

        assertEquals("大小写结果应一致",
                names(CommandCatalog.search("alpine")), names(CommandCatalog.search("ALPINE")));
        assertEquals("大小写结果应一致",
                names(CommandCatalog.search("SDCARD")), names(CommandCatalog.search("sdcard")));
    }

    @Test
    public void searchChineseCategoryFindsArchiveCommands() {
        List<CommandCatalog.Command> results = CommandCatalog.search("压缩");
        assertContainsAll(results, "tar", "zip", "unzip", "gzip", "gunzip", "bzip2", "xz");
        for (CommandCatalog.Command command : results) {
            boolean related = "压缩与解压".equals(command.category)
                    || command.summary.contains("压缩") || command.note.contains("压缩")
                    || command.example.contains("压缩") || containsKeyword(command, "压缩");
            assertTrue("搜索「压缩」不应返回无关命令：" + command.name, related);
        }
    }

    @Test
    public void searchEnglishNameSortsExactMatchFirst() {
        List<CommandCatalog.Command> findResults = CommandCatalog.search("find");
        assertEquals("find 应排第一", "find", findResults.get(0).name);
        assertContainsAll(findResults, "xargs");

        List<CommandCatalog.Command> apkResults = CommandCatalog.search("apk");
        assertEquals("apk 应排第一", "apk", apkResults.get(0).name);
        assertEquals("apk add 应以命令名前缀排第二", "apk add", apkResults.get(1).name);
        assertContainsAll(apkResults, "apk", "apk add", "apk del", "apk update", "apk search", "apk info",
                "zip", "curl", "git", "python3", "vim");

        List<CommandCatalog.Command> rmResults = CommandCatalog.search("rm");
        assertEquals("rm 应排第一", "rm", rmResults.get(0).name);
        assertEquals("rmdir 应以命令名前缀排第二", "rmdir", rmResults.get(1).name);
        assertEquals("rm -rf 应以命令名前缀排第三", "rm -rf", rmResults.get(2).name);

        List<CommandCatalog.Command> zipResults = CommandCatalog.search("zip");
        assertEquals("zip 应排第一", "zip", zipResults.get(0).name);
        assertContainsAll(zipResults, "unzip", "gzip", "gunzip", "bzip2", "bunzip2");
        assertEquals("前缀匹配优先于包含匹配，zip 之后应为 gzip", "gzip", zipResults.get(1).name);

        List<CommandCatalog.Command> killResults = CommandCatalog.search("kill");
        assertEquals("kill", killResults.get(0).name);
        assertEquals("killall", killResults.get(1).name);
        assertEquals("kill -9", killResults.get(2).name);

        assertEquals("rm -rf", CommandCatalog.search("RM -RF").get(0).name);
    }

    @Test
    public void searchChineseMeaningAndAliases() {
        List<CommandCatalog.Command> deleteResults = CommandCatalog.search("删除");
        assertContainsAll(deleteResults, "rm", "rm -rf", "rmdir");
        assertEquals("rm 应比 rm -rf 先出现（目录原顺序）",
                "rm", deleteResults.get(0).name);

        // 中文别名/同义词：list -> ls，备份 -> tar/zip/cp，查看内存 -> free
        assertContainsAll(CommandCatalog.search("list"), "ls");
        assertContainsAll(CommandCatalog.search("备份"), "tar", "zip", "cp");
        assertContainsAll(CommandCatalog.search("当前用户"), "whoami");
        assertContainsAll(CommandCatalog.search("查看内存"), "free");
        assertContainsAll(CommandCatalog.search("端口"), "netstat", "ss", "nc");
        assertContainsAll(CommandCatalog.search("安装"), "apk add", "apk");
        assertContainsAll(CommandCatalog.search("解压"), "tar", "unzip", "gunzip", "unxz");
    }

    @Test
    public void searchMatchesExampleFields() {
        assertContainsAll(CommandCatalog.search("sdcard"), "cd", "find", "rm -rf", "ls");
        assertContainsAll(CommandCatalog.search("backup.tar.gz"), "tar");
        assertContainsAll(CommandCatalog.search("mkdir -p"), "mkdir");
        assertContainsAll(CommandCatalog.search("of=test.img"), "dd");
        assertContainsAll(CommandCatalog.search("octocat"), "git");
        assertContainsAll(CommandCatalog.search("www.baidu.com"), "curl", "nslookup");
        assertContainsAll(CommandCatalog.search("rm -rf /sdcard/Download/temp"), "rm -rf");
    }

    @Test
    public void searchMatchesNoteFields() {
        assertContainsAll(CommandCatalog.search("toybox"), "ls", "ps", "grep", "top");
        assertContainsAll(CommandCatalog.search("proot"), "uname", "df", "reboot");
        assertContainsAll(CommandCatalog.search("清华镜像"), "apk");
        assertContainsAll(CommandCatalog.search("拦截"), "rm", "rm -rf");
        assertContainsAll(CommandCatalog.search("Operation not permitted"), "kill", "reboot", "chown");
    }

    @Test
    public void searchSupportsMultipleKeywordsWithAnd() {
        List<CommandCatalog.Command> results = CommandCatalog.search("删除 文件");
        List<String> actual = names(results);
        assertTrue("「删除 文件」应命中 rm", actual.contains("rm"));
        assertTrue("「删除 文件」应命中 rm -rf", actual.contains("rm -rf"));
        // rmdir 的分类是「文件与目录」，同时 summary 含「删除」，所以也会命中（分类也参与匹配）
        assertTrue("「删除 文件」应命中 rmdir（分类「文件与目录」+ 说明含删除）", actual.contains("rmdir"));
        // apk del 的「删除」只在别名里，但完全没有「文件」，不应命中 —— 验证 AND 语义
        assertFalse("「删除 文件」不应命中 apk del（不涉及文件）", actual.contains("apk del"));

        // 两个关键字必须同时命中：一个命中、一个不命中 -> 无结果
        assertTrue("「删除 zzz不存在」应为空", CommandCatalog.search("删除 zzz不存在").isEmpty());
        assertTrue("「压缩 不存在的词」应为空", CommandCatalog.search("压缩 不存在的词").isEmpty());

        // 压缩 + 解压：分类「压缩与解压」全部命中
        List<CommandCatalog.Command> archive = CommandCatalog.search("压缩 解压");
        assertContainsAll(archive, "tar", "zip", "unzip", "gzip", "gunzip", "bzip2", "bunzip2", "xz", "unxz");

        // 关键字顺序不影响结果
        assertEquals(names(CommandCatalog.search("文件 删除")), names(CommandCatalog.search("删除 文件")));
    }

    @Test
    public void searchNetworkHitsNetworkCategory() {
        List<CommandCatalog.Command> results = CommandCatalog.search("网络");
        assertContainsAll(results, "ping", "ip", "ifconfig", "netstat", "ss", "nc",
                "wget", "curl", "ssh", "scp", "traceroute", "nslookup");
        for (CommandCatalog.Command command : results) {
            assertEquals("搜索「网络」的结果应全部属于网络分类：" + command.name,
                    "网络", command.category);
        }
    }

    @Test
    public void searchNoResultReturnsEmpty() {
        assertTrue(CommandCatalog.search("zzzz_not_exist_zzzz").isEmpty());
        assertTrue(CommandCatalog.search("不存在的关键词组合").isEmpty());
        // 空结果应是新 List（可修改），再次搜索仍为空
        List<CommandCatalog.Command> empty = CommandCatalog.search("zzzz_not_exist_zzzz");
        empty.add(require("ls"));
        assertTrue(CommandCatalog.search("zzzz_not_exist_zzzz").isEmpty());
    }

    // ==================== 危险命令与安全提示 ====================

    @Test
    public void dangerousCommandsWarnAndUseRelativelySafeExamples() {
        // rm -rf：明确警告 + 相对安全示例（不是 rm -rf /），并说明会被 WhaleShell 拦截
        CommandCatalog.Command rmRf = require("rm -rf");
        assertEquals("危险命令", rmRf.category);
        assertContainsText(rmRf.note, "危险", "无法恢复", "拦截", "rm -rf /", "/sdcard", "/home");
        assertEquals("rm -rf /sdcard/Download/temp", rmRf.example);
        assertFalse("rm -rf 示例不能是根目录", rmRf.example.trim().equals("rm -rf /"));
        assertFalse("rm -rf 示例不能是 /sdcard 根目录", rmRf.example.trim().equals("rm -rf /sdcard"));

        // dd：示例只写普通文件，不写设备文件
        CommandCatalog.Command dd = require("dd");
        assertEquals("危险命令", dd.category);
        assertContainsText(dd.note, "危险", "of=", "无法恢复", "不会", "拦截");
        assertTrue(dd.example.contains("if=/dev/zero"));
        assertTrue(dd.example.contains("of=test.img"));
        assertFalse("dd 示例不能写真实设备", dd.example.contains("/dev/block"));

        // reboot / poweroff / shutdown：说明手机环境通常无效，建议用电源键
        CommandCatalog.Command reboot = require("reboot");
        assertEquals("危险命令", reboot.category);
        assertContainsText(reboot.note, "危险", "电源键", "拦截");
        assertEquals("reboot", reboot.example);

        CommandCatalog.Command poweroff = require("poweroff");
        assertEquals("危险命令", poweroff.category);
        assertContainsText(poweroff.note, "危险", "电源键");

        CommandCatalog.Command shutdown = require("shutdown");
        assertEquals("危险命令", shutdown.category);
        assertContainsText(shutdown.note, "危险", "电源键", "not found");
        assertEquals("shutdown -h now", shutdown.example);

        // kill -9 / chmod 777：慎用 + 说明后果
        CommandCatalog.Command kill9 = require("kill -9");
        assertEquals("危险命令", kill9.category);
        assertContainsText(kill9.note, "慎用", "SIGKILL", "数据丢失");
        assertEquals("kill -9 1234", kill9.example);

        CommandCatalog.Command chmod777 = require("chmod 777");
        assertEquals("危险命令", chmod777.category);
        assertContainsText(chmod777.note, "慎用", "777", "安全风险", "644", "755");
        assertEquals("chmod 777 notes.txt", chmod777.example);

        // mkfs：极危险 + 只对普通文件演示
        CommandCatalog.Command mkfs = require("mkfs");
        assertEquals("危险命令", mkfs.category);
        assertContainsText(mkfs.note, "极危险", "清空", "不会", "拦截", "mkfs.ext4", "mkfs.vfat");
        assertTrue(mkfs.example.contains("test.img"));

        // 危险分类所有命令都必须有明确警告
        for (CommandCatalog.Command command : CommandCatalog.all()) {
            if ("危险命令".equals(command.category)) {
                assertTrue(command.name + " 的提示应包含「危险」或「慎用」",
                        command.note.contains("危险") || command.note.contains("慎用"));
            }
        }
    }

    @Test
    public void rmWarningExplainsDangerGuardInterception() {
        CommandCatalog.Command rm = require("rm");
        assertContainsText(rm.note, "拦截", "/sdcard", "/home", "无法恢复");

        CommandCatalog.Command rmRf = require("rm -rf");
        assertContainsText(rmRf.note, "WhaleShell", "危险命令确认", "拦截");
        assertContainsText(rmRf.note, "rm -rf /", "rm -rf /sdcard", "rm -rf /home");
        // dd / reboot 等不会被拦截，必须明确告知用户
        assertContainsText(require("dd").note, "不会被 WhaleShell 的危险命令确认拦截");
        assertContainsText(require("reboot").note, "不拦截");
        assertContainsText(require("kill -9").note, "不拦截");
    }

    // ==================== Alpine 与系统 Shell 差异说明 ====================

    @Test
    public void apkIsOnlyAvailableInAlpine() {
        CommandCatalog.Command apk = require("apk");
        assertContainsText(apk.note, "仅 Alpine", "系统 Shell 没有 apk", "apk add", "apk del", "apk update");
        assertContainsText(apk.example, "apk add git");
        assertEquals("apk add git", apk.example);

        assertContainsText(require("apk add").note, "仅 Alpine", "系统 Shell 没有 apk");
        assertContainsText(require("apk del").note, "仅 Alpine", "系统 Shell 没有 apk");
        assertContainsText(require("apk update").note, "仅 Alpine", "系统 Shell 没有 apk");
        assertContainsText(require("apk search").note, "仅 Alpine", "系统 Shell 没有 apk");
        assertContainsText(require("apk info").note, "仅 Alpine", "系统 Shell 没有 apk");
        assertEquals("apk add git", require("apk").example);
        assertEquals("apk add curl", require("apk add").example);
        assertEquals("apk update", require("apk update").example);

        // 系统 Shell 里查 apk 应该查不到（which 的提示里说明了这一点）
        assertContainsText(require("which").note, "which apk");
    }

    @Test
    public void alpinePackagesNeedingApkAddAreMarked() {
        assertContainsText(require("zip").note, "apk add zip", "系统 Shell 一般没有 zip");
        assertContainsText(require("unzip").note, "busybox", "apk add unzip", "系统 Shell 一般没有 unzip");
        assertContainsText(require("curl").note, "apk add curl", "系统 Shell 一般没有 curl");
        assertContainsText(require("git").note, "apk add git", "系统 Shell 一般没有 git");
        assertContainsText(require("python3").note, "apk add python3", "系统 Shell 一般没有 python3");
        assertContainsText(require("vim").note, "apk add vim", "vi", "系统 Shell 一般没有 vim");
        assertContainsText(require("ssh").note, "apk add openssh-client");
        assertContainsText(require("scp").note, "apk add openssh-client");
        assertContainsText(require("xz").note, "apk add xz", "unxz");
        assertContainsText(require("htop").note, "apk add htop");
        assertContainsText(require("nano").note, "apk add nano");
        assertContainsText(require("file").note, "apk add file");
        assertContainsText(require("tree").note, "busybox", "tree");
    }

    @Test
    public void alpineAndSystemShellStorageDifferencesAreExplained() {
        // Alpine 的 /home 是终端自己的目录；看不到 /sdcard；系统 Shell 可直接访问 /sdcard
        assertContainsText(require("ls").note, "Alpine", "/home", "系统 Shell", "/sdcard");
        assertContainsText(require("cd").note, "系统 Shell", "/sdcard", "Alpine", "/home");
        assertContainsText(require("pwd").note, "Alpine", "/home", "系统 Shell");
        assertContainsText(require("find").note, "/sdcard", "Alpine", "/home");
        assertContainsText(require("wget").note, "/sdcard", "系统 Shell", "Alpine");
        assertContainsText(require("getprop").note, "仅系统 Shell", "Alpine");

        // 系统 Shell 是 App 普通权限；Alpine 默认 root
        assertContainsText(require("whoami").note, "Alpine", "root", "系统 Shell");
        assertContainsText(require("id").note, "uid=0(root)", "系统 Shell");
        assertContainsText(require("chown").note, "Alpine", "root", "系统 Shell", "Operation not permitted");
        assertContainsText(require("chmod").note, "Alpine", "/sdcard", "系统 Shell");
    }

    @Test
    public void sudoAndSuAreUnavailableOnPhone() {
        CommandCatalog.Command sudo = require("sudo");
        assertContainsText(sudo.note, "一般不可用", "Alpine", "root", "系统 Shell");
        CommandCatalog.Command su = require("su");
        assertContainsText(su.note, "一般不可用", "Alpine", "root", "系统 Shell");
        assertEquals("sudo ls /root", sudo.example);
        assertEquals("su", su.example);
    }

    @Test
    public void pingNotesWarnAboutRestrictions() {
        CommandCatalog.Command ping = require("ping");
        assertContainsText(ping.note, "可能受限", "ICMP", "失败不代表没网", "curl", "wget");
        assertEquals("ping -c 4 223.5.5.5", ping.example);
    }

    @Test
    public void keySuggestedCommandsAreCovered() {
        // 规格建议收录的命令都能在目录中找到（名称完全一致）
        String[] expected = {
                "ls", "cd", "pwd", "cp", "mv", "rm", "rmdir", "mkdir", "touch", "ln", "stat",
                "file", "tree", "find", "grep", "head", "tail", "cat", "less", "more", "wc",
                "sort", "uniq", "cut", "tr", "sed", "awk", "diff", "tee", "echo", "printf",
                "tar", "gzip", "gunzip", "zip", "unzip", "bzip2", "xz", "chmod", "chown",
                "chgrp", "umask", "whoami", "id", "groups", "sudo", "su", "ping", "wget",
                "curl", "ip", "ifconfig", "netstat", "ss", "ssh", "scp", "nc", "traceroute",
                "ps", "top", "kill", "killall", "jobs", "bg", "fg", "nohup", "sleep", "watch",
                "free", "uptime", "uname", "date", "history", "clear", "env", "export", "which",
                "whereis", "locate", "du", "df", "mount", "umount", "lsblk", "sync", "apk",
                "rm -rf", "dd", "mkfs", "reboot", "shutdown", "kill -9", "chmod 777"
        };
        Set<String> actual = new HashSet<>(names(CommandCatalog.all()));
        for (String name : expected) {
            assertTrue("规格建议的命令未收录：" + name, actual.contains(name));
        }
    }

    private static boolean containsKeyword(CommandCatalog.Command command, String text) {
        for (String keyword : command.keywords) {
            if (keyword.contains(text)) {
                return true;
            }
        }
        return false;
    }
}
