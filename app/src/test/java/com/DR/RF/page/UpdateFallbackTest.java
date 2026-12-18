package com.DR.RF.page;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 0.1.15.1 更新检查 429 兜底的纯逻辑测试：APK 附件名识别、两条通道都失败时的提示文案。
 * 网络请求本身（API → update.json 顺序回退）在模拟器上用真实 429 响应验证。
 */
public class UpdateFallbackTest {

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
