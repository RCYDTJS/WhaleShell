package com.DR.RF.page;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 分段下载解析逻辑的纯 JVM 测试：Content-Range 头和速度格式化。
 */
public class UpdateDownloaderTest {

    @Test
    public void parsesContentRangeTotal() {
        assertEquals(17200014L, UpdateDownloader.parseContentRangeTotal("bytes 0-0/17200014"));
        assertEquals(1024L, UpdateDownloader.parseContentRangeTotal("bytes 0-1023/1024"));
        assertEquals(-1L, UpdateDownloader.parseContentRangeTotal("bytes 0-0/*"));
        assertEquals(-1L, UpdateDownloader.parseContentRangeTotal(null));
        assertEquals(-1L, UpdateDownloader.parseContentRangeTotal("bytes 0-0"));
    }

    @Test
    public void parsesContentRangeStart() {
        assertEquals(0L, UpdateDownloader.parseContentRangeStart("bytes 0-1023/4096"));
        assertEquals(1024L, UpdateDownloader.parseContentRangeStart("bytes 1024-2047/4096"));
        assertEquals(-1L, UpdateDownloader.parseContentRangeStart(null));
        assertEquals(-1L, UpdateDownloader.parseContentRangeStart("bytes */4096"));
    }

    @Test
    public void formatsSpeed() {
        assertEquals("—", UpdateDownloader.formatSpeed(0));
        assertEquals("512 B/s", UpdateDownloader.formatSpeed(512));
        assertEquals("900 KB/s", UpdateDownloader.formatSpeed(900 * 1024));
        assertEquals("1.5 MB/s", UpdateDownloader.formatSpeed((long) (1.5 * 1024 * 1024)));
    }
}
