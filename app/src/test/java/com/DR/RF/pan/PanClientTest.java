package com.DR.RF.pan;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PanClientTest {
    @Test
    public void firstDownloadUrlFromDataObject() throws Exception {
        JSONObject root = new JSONObject("{\"status\":200,\"code\":0,\"data\":{\"download_url\":\"https://cdn.example/a\"}}");
        assertEquals("https://cdn.example/a", PanClient.firstDownloadUrl(root));
    }

    @Test
    public void firstDownloadUrlFromDataList() throws Exception {
        JSONObject root = new JSONObject("{\"data\":{\"list\":[{\"fid\":\"1\"},{\"download_url\":\"https://cdn.example/b\"}]}}");
        assertEquals("https://cdn.example/b", PanClient.firstDownloadUrl(root));
    }

    @Test
    public void firstDownloadUrlFromDataArray() throws Exception {
        JSONArray arr = new JSONArray();
        arr.put(new JSONObject("{\"fid\":\"1\"}"));
        arr.put(new JSONObject("{\"url\":\"https://cdn.example/c\"}"));
        JSONObject root = new JSONObject().put("data", arr);
        assertEquals("https://cdn.example/c", PanClient.firstDownloadUrl(root));
    }

    @Test
    public void firstDownloadUrlEmptyWhenMissing() throws Exception {
        assertEquals("", PanClient.firstDownloadUrl(new JSONObject("{\"data\":{}}")));
        assertEquals("", PanClient.firstDownloadUrl(new JSONObject("{\"data\":[]}")));
        assertEquals("", PanClient.firstDownloadUrl(null));
    }

    @Test
    public void mergeCookiesKeepsExistingAndAddsResponseCookie() {
        String merged = PanClient.mergeCookies("a=1; b=2",
                Arrays.asList("__pugs=xyz; Path=/; HttpOnly", "b=22; Max-Age=60", "bad-cookie"));
        assertEquals("a=1; b=22; __pugs=xyz", merged);
    }

    @Test
    public void mergeCookiesHandlesEmptyInputs() {
        assertEquals("", PanClient.mergeCookies(null, null));
        assertEquals("__pugs=1", PanClient.mergeCookies(" ", Collections.singletonList("__pugs=1; Path=/")));
    }

    @Test
    public void panEntryFromJson() throws Exception {
        PanEntry e = PanEntry.from(new JSONObject(
                "{\"fid\":\"f1\",\"file_name\":\"高数7上.pdf\",\"size\":57911657,\"dir\":false,\"share_fid_token\":\"tok\"}"));
        assertEquals("f1", e.fid);
        assertEquals("高数7上.pdf", e.name);
        assertEquals(57911657L, e.size);
        assertEquals(false, e.dir);
        assertEquals("tok", e.shareFidToken);
        assertTrue(PanEntry.from(new JSONObject("{\"fid\":\"d1\",\"file_name\":\"子目录\",\"dir\":1}")).dir);
        assertNull(PanEntry.from(new JSONObject("{\"file_name\":\"没有 fid\"}")));
    }

    @Test
    public void panEntryImageDetection() {
        assertTrue(new PanEntry("1", "照片.JPG", 1, false, "").isImage());
        assertTrue(new PanEntry("2", "图.webp", 1, false, "").isImage());
        assertEquals(false, new PanEntry("3", "文档.pdf", 1, false, "").isImage());
    }

    @Test
    public void panShareExposesTitleTotalAndEntries() {
        PanShare s = new PanShare(PanLink.QUARK, "pwd", "tok", "数学", 3,
                Collections.singletonList(new PanEntry("f1", "a.pdf", 10, false, "t")));
        assertEquals("数学", s.title);
        assertEquals(3L, s.total);
        assertEquals(1, s.entries.size());
        PanShare s2 = s.withEntries("新标题", 5, Collections.<PanEntry>emptyList());
        assertEquals("新标题", s2.title);
        assertEquals("tok", s2.stoken);
        assertEquals(0, s2.entries.size());
    }
}
