package com.DR.RF.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 0.1.20.0 双更新源（GitCode / GitHub）的纯逻辑测试。 */
public class UpdateSourceTest {

    @Test
    public void normalizeSourceAcceptsBothAliasesAndFallsBackToGitCode() {
        assertEquals(UpdateChecker.SOURCE_GITCODE, UpdateChecker.normalizeSource(null));
        assertEquals(UpdateChecker.SOURCE_GITCODE, UpdateChecker.normalizeSource(""));
        assertEquals(UpdateChecker.SOURCE_GITCODE, UpdateChecker.normalizeSource("gitcode"));
        assertEquals(UpdateChecker.SOURCE_GITHUB, UpdateChecker.normalizeSource("github"));
        assertEquals(UpdateChecker.SOURCE_GITHUB, UpdateChecker.normalizeSource("  GitHub  "));
        assertEquals(UpdateChecker.SOURCE_GITCODE, UpdateChecker.normalizeSource("bitbucket"));
    }

    @Test
    public void otherSourceSwapsOnlyWhenGitHubIsExplicitlySelected() {
        assertEquals(UpdateChecker.SOURCE_GITHUB, UpdateChecker.otherSource(UpdateChecker.SOURCE_GITCODE));
        assertEquals(UpdateChecker.SOURCE_GITCODE, UpdateChecker.otherSource(UpdateChecker.SOURCE_GITHUB));
        assertEquals(UpdateChecker.SOURCE_GITHUB, UpdateChecker.otherSource("anything-else"));
    }

    @Test
    public void sourceLabelsAndDefaultReleasePagesMatchTheChosenSource() {
        assertEquals("GitCode", UpdateChecker.sourceLabel(UpdateChecker.SOURCE_GITCODE));
        assertEquals("GitHub", UpdateChecker.sourceLabel("GITHUB"));
        assertEquals(UpdateChecker.RELEASES_PAGE, UpdateChecker.releasesPageFor("gitcode"));
        assertEquals(UpdateChecker.GITHUB_RELEASES_PAGE, UpdateChecker.releasesPageFor("github"));
        assertEquals(UpdateChecker.GITHUB_RELEASES_PAGE, UpdateChecker.releasesPageFor("GITHUB"));
        assertTrue(UpdateChecker.GITHUB_RELEASES_PAGE.contains("RCYDTJS/WhaleShell"));
    }

    @Test
    public void infoDefaultsToGitCodeAndKeepsExplicitSource() {
        UpdateChecker.Info old = new UpdateChecker.Info("V1", "n", "a", "p");
        assertEquals(UpdateChecker.SOURCE_GITCODE, old.source);
        assertFalse(old.fallback);
        UpdateChecker.Info gh = new UpdateChecker.Info("V1", "n", "a", "p", true,
                UpdateChecker.SOURCE_GITHUB);
        assertEquals(UpdateChecker.SOURCE_GITHUB, gh.source);
        assertTrue(gh.fallback);
    }

    @Test
    public void dualFailureMentionsBothSourcesAndRateLimitWhenPrimaryWasThrottled() {
        String throttled = UpdateChecker.describeDualFailure(UpdateChecker.SOURCE_GITCODE,
                "HTTP 429 Too Many Requests", UpdateChecker.SOURCE_GITHUB, "HTTP 404");
        assertTrue(throttled.contains("GitCode"));
        assertTrue(throttled.contains("GitHub"));
        assertTrue(throttled.contains("限流"));
        assertTrue(throttled.contains("备用源"));
        assertTrue(throttled.contains("404"));
    }

    @Test
    public void dualFailureReportsBothErrorsWhenPrimaryWasNotThrottled() {
        String failed = UpdateChecker.describeDualFailure(UpdateChecker.SOURCE_GITHUB,
                "HTTP 500 服务器错误", UpdateChecker.SOURCE_GITCODE, "timeout");
        assertTrue(failed.startsWith("更新检查失败"));
        assertTrue(failed.contains("GitHub：HTTP 500"));
        assertTrue(failed.contains("GitCode：timeout"));
        assertFalse(failed.contains("限流"));
    }
}
