package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 网页正文提取的纯逻辑测试（不依赖 Android / 网络）。
 */
public class WebPageFetcherTest {

    @Test
    public void extractsTitleAndText() {
        String html = "<html><head><title>测试标题</title><style>.x{color:red}</style></head>"
                + "<body><h1>Hello</h1><script>alert(1)</script><p>第一段</p><p>第二段</p></body></html>";
        WebPageFetcher.Page page = WebPageFetcher.extractHtml(html, "https://example.com");
        assertEquals("测试标题", page.title);
        assertTrue(page.text.contains("Hello"));
        assertTrue(page.text.contains("第一段"));
        assertTrue(page.text.contains("第二段"));
        assertTrue(!page.text.contains("alert(1)"));
        assertTrue(!page.text.contains("color:red"));
    }

    @Test
    public void handlesEmptyHtml() {
        WebPageFetcher.Page page = WebPageFetcher.extractHtml("", "https://example.com");
        assertEquals("", page.title);
        assertEquals("", page.text);
    }
}
