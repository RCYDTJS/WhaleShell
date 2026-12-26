package com.DR.RF.pan;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PanLinkTest {
    @Test
    public void parsesQuarkShareUrl() throws Exception {
        PanLink l = PanLink.parse("https://pan.quark.cn/s/f194e87e6678");
        assertEquals(PanLink.QUARK, l.provider);
        assertEquals("f194e87e6678", l.pwdId);
        assertEquals("", l.passcode);
        assertEquals("夸克网盘", l.providerLabel());
        assertEquals("https://pan.quark.cn/s/f194e87e6678", l.url);
    }

    @Test
    public void parsesUcShareUrl() throws Exception {
        PanLink l = PanLink.parse("https://drive.uc.cn/s/abc123def456?public=1");
        assertEquals(PanLink.UC, l.provider);
        assertEquals("abc123def456", l.pwdId);
        assertEquals("UC 网盘", l.providerLabel());
    }

    @Test
    public void acceptsUcFastAndQuarkPcHosts() throws Exception {
        assertEquals(PanLink.UC, PanLink.parse("https://fast.uc.cn/s/abc12345").provider);
        assertEquals(PanLink.QUARK, PanLink.parse("https://drive-pc.quark.cn/s/abc12345").provider);
    }

    @Test
    public void readsPasscodeFromQuery() throws Exception {
        PanLink l = PanLink.parse("https://pan.quark.cn/s/f194e87e6678?pwd=Ab12");
        assertEquals("Ab12", l.passcode);
        assertEquals("f194e87e6678", l.pwdId);
    }

    @Test
    public void readsPasscodeFromShareText() throws Exception {
        PanLink l = PanLink.parse("我用夸克网盘分享了「数学」\n链接：https://pan.quark.cn/s/f194e87e6678\n提取码：x9Y2");
        assertEquals(PanLink.QUARK, l.provider);
        assertEquals("f194e87e6678", l.pwdId);
        assertEquals("x9Y2", l.passcode);
    }

    @Test
    public void stripsTrailingPunctuationFromUrl() throws Exception {
        PanLink l = PanLink.parse("看这个 https://drive.uc.cn/s/abc123def456。");
        assertEquals("abc123def456", l.pwdId);
        assertFalse(l.url.endsWith("。"));
    }

    @Test
    public void overridePasscode() throws Exception {
        PanLink l = PanLink.parse("https://pan.quark.cn/s/f194e87e6678");
        assertEquals("zz99", PanLink.withPasscode(l, " zz99 ").passcode);
        assertEquals("", PanLink.withPasscode(l, "  ").passcode);
    }

    @Test
    public void rejectsUnsupportedHost() {
        try {
            PanLink.parse("https://pan.baidu.com/s/abc123def456");
            fail("应拒绝不支持的网盘");
        } catch (PanException e) {
            assertTrue(e.getMessage().contains("只支持夸克"));
        }
    }

    @Test
    public void rejectsMissingLink() {
        try {
            PanLink.parse("数学 高数 线性代数");
            fail("应拒绝没有链接的文本");
        } catch (PanException e) {
            assertTrue(e.getMessage().contains("没有找到"));
        }
    }

    @Test
    public void rejectsLinkWithoutShareId() {
        try {
            PanLink.parse("https://pan.quark.cn/list");
            fail("应拒绝没有 /s/ 的链接");
        } catch (PanException e) {
            assertTrue(e.getMessage().contains("分享 id"));
        }
    }

    @Test
    public void looksSupportedOnlyForQuarkAndUc() {
        assertTrue(PanLink.looksSupported("看看 https://pan.quark.cn/s/abc"));
        assertTrue(PanLink.looksSupported("https://drive.uc.cn/s/abc"));
        assertFalse(PanLink.looksSupported("https://pan.baidu.com/s/abc"));
        assertFalse(PanLink.looksSupported(null));
    }
}
