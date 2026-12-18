package com.DR.RF.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 0.1.15.1 更新检查 429 兜底的纯逻辑测试：
 * APK 附件名识别、Git refs 解析（latest 标签 → 最新版本标签）、两条通道都失败时的提示文案。
 * 网络请求本身（API → git refs → Release 清单资产的回退顺序）在模拟器上用真实 429 响应验证。
 */
public class UpdateFallbackTest {

    private static final String SHA_OLD = "1111111111111111111111111111111111111111";
    private static final String SHA_V15_0_TAG = "2222222222222222222222222222222222222222";
    private static final String SHA_V15_0 = "3333333333333333333333333333333333333333";
    private static final String SHA_V15_1_TAG = "4444444444444444444444444444444444444444";
    private static final String SHA_V15_1 = "5555555555555555555555555555555555555555";
    private static final String SHA_OLD_V2 = "6666666666666666666666666666666666666666";

    private static String ref(String sha, String name) {
        return "0044" + sha + " refs/tags/" + name + "\n";
    }

    private static String header() {
        return "001e# service=git-upload-pack\n0000";
    }

    @Test
    public void recognizesApkAssetNames() {
        assertTrue(UpdateChecker.isApkName("WhaleShell_Managet_0.1.15.1.apk"));
        assertTrue(UpdateChecker.isApkName("  release.APK  "));
        assertFalse(UpdateChecker.isApkName("WhaleShell_0.1.15.1.zip"));
        assertFalse(UpdateChecker.isApkName("foo.apk.bak"));
        assertFalse(UpdateChecker.isApkName(""));
        assertFalse(UpdateChecker.isApkName(null));
    }

    @Test
    public void latestTagSelectsMatchingVersionEvenWithOldV2Tags() {
        // latest 是轻量标签，直接指向 V0.1.15.1 的提交；V0.1.15.1 是附注标签（direct != commit，peeled == commit）
        String refs = header()
                + ref(SHA_OLD, "V0.1.14.0") + ref(SHA_OLD, "V0.1.14.0^{}")
                + ref(SHA_V15_0_TAG, "V0.1.15.0") + ref(SHA_V15_0, "V0.1.15.0^{}")
                + ref(SHA_V15_1_TAG, "V0.1.15.1") + ref(SHA_V15_1, "V0.1.15.1^{}")
                + ref(SHA_OLD_V2, "V2.1.1") + ref(SHA_OLD_V2, "V2.1.1^{}")
                + ref(SHA_V15_1, "latest");
        assertEquals("V0.1.15.1", UpdateChecker.findLatestReleaseTag(refs));
    }

    @Test
    public void annotatedLatestTagUsesPeeledCommit() {
        String refs = header()
                + ref(SHA_V15_0_TAG, "V0.1.15.0") + ref(SHA_V15_0, "V0.1.15.0^{}")
                + ref(SHA_V15_1_TAG, "V0.1.15.1") + ref(SHA_V15_1, "V0.1.15.1^{}")
                + ref("7777777777777777777777777777777777777777", "latest")
                + ref(SHA_V15_1, "latest^{}");
        assertEquals("V0.1.15.1", UpdateChecker.findLatestReleaseTag(refs));
    }

    @Test
    public void lightweightVersionTagsAlsoWork() {
        String refs = header()
                + ref(SHA_V15_0, "V0.1.15.0")
                + ref(SHA_V15_1, "V0.1.15.1")
                + ref(SHA_OLD_V2, "V2.1.1")
                + ref(SHA_V15_1, "latest");
        assertEquals("V0.1.15.1", UpdateChecker.findLatestReleaseTag(refs));
    }

    @Test
    public void withoutLatestTagFallsBackToHighestV0Version() {
        String refs = header()
                + ref(SHA_OLD, "V0.1.14.0")
                + ref(SHA_V15_0, "V0.1.15.0")
                + ref(SHA_V15_1, "V0.1.15.1")
                + ref(SHA_OLD_V2, "V2.1.1");
        assertEquals("V0.1.15.1", UpdateChecker.findLatestReleaseTag(refs));
    }

    @Test
    public void staleLatestTagFallsBackToHighestV0Version() {
        // 如果发版后忘了移动 latest（还停在旧提交），仍尽量给出 V0.x 中最大的版本
        String refs = header()
                + ref(SHA_V15_0, "V0.1.15.0")
                + ref(SHA_V15_1, "V0.1.15.1")
                + ref(SHA_V15_0, "latest");
        assertEquals("V0.1.15.1", UpdateChecker.findLatestReleaseTag(refs));
    }

    @Test
    public void noUsableVersionTagReturnsNull() {
        assertNull(UpdateChecker.findLatestReleaseTag(null));
        assertNull(UpdateChecker.findLatestReleaseTag(""));
        assertNull(UpdateChecker.findLatestReleaseTag(header() + ref(SHA_OLD_V2, "V2.1.1")));
    }

    @Test
    public void rateLimitMessageExplains429AndPointsToReleasePage() {
        String msg = UpdateChecker.describeFailure("HTTP 429", "HTTP 404");
        assertTrue(msg.contains("429"));
        assertTrue(msg.contains("限流"));
        assertTrue(msg.contains("备用通道"));
        assertTrue(msg.contains("发布页"));
        assertTrue(msg.contains("HTTP 404"));
    }

    @Test
    public void rateLimitDetectionIsCaseInsensitive() {
        assertTrue(UpdateChecker.describeFailure("Too Many Requests", "timeout").contains("限流"));
    }

    @Test
    public void otherErrorsKeepBothChannelMessages() {
        String msg = UpdateChecker.describeFailure("HTTP 503", "连接超时");
        assertTrue(msg.contains("更新检查失败"));
        assertTrue(msg.contains("HTTP 503"));
        assertTrue(msg.contains("连接超时"));
        assertFalse(msg.contains("429"));
    }

    @Test
    public void emptyErrorsFallBackToReadableText() {
        String msg = UpdateChecker.describeFailure(null, "  ");
        assertTrue(msg.contains("未知错误"));
        assertTrue(msg.contains("更新检查失败"));
    }
}
