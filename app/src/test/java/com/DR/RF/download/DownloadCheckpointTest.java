package com.DR.RF.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 断点表的纯 JVM 单测。 */
public class DownloadCheckpointTest {

    private File dir;

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("ws-ckpt-").toFile();
    }

    @After
    public void tearDown() {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    @Test
    public void segmentMathCoversEveryByteExactlyOnce() {
        long[] totals = {1, 9, 10, 11, 1000, 2_500_000L};
        int[] connections = {1, 3, 4, 8};
        for (long total : totals) {
            for (int c : connections) {
                long covered = 0;
                long size = DownloadCheckpoint.segmentSize(total, c);
                for (int i = 0; i < c; i++) {
                    assertEquals("segmentStart 应与 segmentSize*index 一致",
                            size * (long) i, DownloadCheckpoint.segmentStart(total, c, i));
                    long len = DownloadCheckpoint.segmentLength(total, c, i);
                    assertTrue(len >= 0);
                    covered += len;
                }
                assertEquals("分段应无重叠、无遗漏覆盖全部字节", total, covered);
            }
        }
        assertEquals(3, DownloadCheckpoint.segmentLength(10, 4, 0));
        assertEquals(3, DownloadCheckpoint.segmentLength(10, 4, 1));
        assertEquals(3, DownloadCheckpoint.segmentLength(10, 4, 2));
        assertEquals(1, DownloadCheckpoint.segmentLength(10, 4, 3));
        assertEquals(0, DownloadCheckpoint.segmentLength(5, 4, 3));
    }

    @Test
    public void setDoneClampsToSegmentRangeAndTotalDoneSums() {
        DownloadCheckpoint cp = new DownloadCheckpoint("https://e/x.bin", 1000, 4);
        assertEquals(0, cp.totalDone());
        assertFalse(cp.isComplete());
        cp.setDone(0, 250);
        cp.setDone(1, -5);
        cp.setDone(2, 99999);
        cp.setDone(99, 123);
        assertEquals(250, cp.getDone(0));
        assertEquals(0, cp.getDone(1));
        assertEquals(250, cp.getDone(2));
        assertEquals(500, cp.totalDone());
        assertEquals(0, cp.getDone(-1));
        assertArrayEquals(new int[]{250, 0, 250, 0}, cp.snapshot());
    }

    @Test
    public void jsonRoundTripKeepsLargeOffsetsAndBecomesComplete() throws Exception {
        DownloadCheckpoint cp = new DownloadCheckpoint("https://e/big.iso", 5_000_000_000L, 3);
        cp.setDone(0, 1_666_666_667L);
        cp.setDone(1, 1_666_666_667L);
        cp.setDone(2, 1_666_666_666L);
        assertTrue(cp.isComplete());
        DownloadCheckpoint back = DownloadCheckpoint.fromJson(cp.toJson(), "https://e/big.iso",
                5_000_000_000L, 3);
        assertNotNull(back);
        assertEquals(cp.totalDone(), back.totalDone());
        assertEquals(1_666_666_667L, back.getDone(0));
        assertEquals(1_666_666_666L, back.getDone(2));
    }

    @Test
    public void saveLoadAndDeleteWorkAcrossFiles() throws Exception {
        File file = new File(dir, "state/one.json");
        DownloadCheckpoint cp = new DownloadCheckpoint("https://e/a.zip", 3000, 4);
        cp.setDone(0, 100);
        cp.setDone(3, 7);
        assertTrue(cp.save(file));
        assertTrue(file.isFile());
        assertFalse(new File(file.getAbsolutePath() + ".tmp").exists());
        DownloadCheckpoint back = DownloadCheckpoint.load(file, "https://e/a.zip", 3000, 4);
        assertNotNull(back);
        assertEquals(107, back.totalDone());
        assertEquals(7, back.getDone(3));
        // 覆盖已有文件（第二次保存）
        cp.setDone(0, 200);
        assertTrue(cp.save(file));
        assertEquals(207, DownloadCheckpoint.load(file, "https://e/a.zip", 3000, 4).totalDone());
        DownloadCheckpoint.delete(file);
        assertFalse(file.exists());
        assertNull(DownloadCheckpoint.load(file, "https://e/a.zip", 3000, 4));
    }

    @Test
    public void rejectsMismatchedUrlTotalConnectionsOrVersion() throws Exception {
        DownloadCheckpoint cp = new DownloadCheckpoint("https://e/a.zip", 3000, 4);
        cp.setDone(0, 10);
        JSONObject json = cp.toJson();
        assertNull(DownloadCheckpoint.fromJson(json, "https://e/other.zip", 3000, 4));
        assertNull(DownloadCheckpoint.fromJson(json, "https://e/a.zip", 3001, 4));
        assertNull(DownloadCheckpoint.fromJson(json, "https://e/a.zip", 3000, 3));
        json.put("v", 2);
        assertNull(DownloadCheckpoint.fromJson(json, "https://e/a.zip", 3000, 4));
        assertNull(DownloadCheckpoint.fromJson(null, "https://e/a.zip", 3000, 4));
    }

    @Test
    public void rejectsCorruptTruncatedOrWrongLengthDoneArray() throws Exception {
        File bad = new File(dir, "bad.json");
        FileOutputStream out = new FileOutputStream(bad);
        out.write("{not json".getBytes(StandardCharsets.UTF_8));
        out.close();
        assertNull(DownloadCheckpoint.load(bad, "https://e/a.zip", 3000, 4));

        JSONObject wrong = new DownloadCheckpoint("https://e/a.zip", 3000, 4).toJson();
        wrong.put("done", new org.json.JSONArray());
        assertNull(DownloadCheckpoint.fromJson(wrong, "https://e/a.zip", 3000, 4));
        wrong.put("done", new org.json.JSONArray().put(1).put(2).put(3).put(4).put(5));
        assertNull(DownloadCheckpoint.fromJson(wrong, "https://e/a.zip", 3000, 4));
    }

    @Test
    public void loadReturnsNullForMissingOrZeroTotalCheckpoint() throws Exception {
        assertNull(DownloadCheckpoint.load(null, "u", 10, 2));
        assertNull(DownloadCheckpoint.load(new File(dir, "missing.json"), "u", 10, 2));
        DownloadCheckpoint zero = new DownloadCheckpoint("u", 0, 2);
        assertFalse(zero.isComplete());
        assertTrue(zero.save(new File(dir, "zero.json")));
        assertNotNull(DownloadCheckpoint.load(new File(dir, "zero.json"), "u", 0, 2));
    }
}
