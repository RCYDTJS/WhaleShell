package com.DR.RF.download;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 多线程分段下载的断点表（纯 Java，可单测）。
 *
 * <p>记录每个分段的起始位置（按 done 字节数推进），以便暂停/应用被杀后从已写入的位置继续。
 * 保存采用「先写临时文件再改名」，避免写到一半断电留下损坏的 JSON。</p>
 */
public final class DownloadCheckpoint {

    public final String url;
    public final long total;
    public final int connections;
    private final long[] done;

    public DownloadCheckpoint(String url, long total, int connections) {
        if (connections <= 0) {
            throw new IllegalArgumentException("connections must be > 0");
        }
        this.url = url == null ? "" : url;
        this.total = total;
        this.connections = connections;
        this.done = new long[connections];
    }

    public static long segmentStart(long total, int connections, int index) {
        long size = segmentSize(total, connections);
        return size * (long) index;
    }

    public static long segmentSize(long total, int connections) {
        return (total + connections - 1) / connections;
    }

    public static long segmentLength(long total, int connections, int index) {
        long start = segmentStart(total, connections, index);
        if (start >= total) return 0;
        long end = Math.min(start + segmentSize(total, connections), total);
        return Math.max(0, end - start);
    }

    public synchronized long getDone(int index) {
        if (index < 0 || index >= done.length) return 0;
        return done[index];
    }

    /** 设置该分段已完成字节数（自动夹到 0..分段长度）。 */
    public synchronized void setDone(int index, long bytes) {
        if (index < 0 || index >= done.length) return;
        long max = segmentLength(total, connections, index);
        done[index] = Math.max(0, Math.min(max, bytes));
    }

    public synchronized long totalDone() {
        long sum = 0;
        for (long d : done) sum += d;
        return sum;
    }

    public synchronized boolean isComplete() {
        return total > 0 && totalDone() >= total;
    }

    public synchronized int[] snapshot() {
        int[] out = new int[done.length];
        for (int i = 0; i < done.length; i++) {
            out[i] = (int) Math.min(Integer.MAX_VALUE, done[i]);
        }
        return out;
    }

    public synchronized JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("v", 1);
        o.put("url", url);
        o.put("total", total);
        o.put("connections", connections);
        JSONArray arr = new JSONArray();
        for (long d : done) arr.put(d);
        o.put("done", arr);
        return o;
    }

    /** 解析并校验；参数不匹配（不同文件/大小/连接数）返回 null。 */
    public static DownloadCheckpoint fromJson(JSONObject o, String expectUrl, long expectTotal,
                                              int expectConnections) {
        if (o == null) return null;
        try {
            if (o.optInt("v", 0) != 1) return null;
            long total = o.optLong("total", -1);
            int conns = o.optInt("connections", 0);
            String url = o.optString("url", "");
            if (total != expectTotal || conns != expectConnections || conns <= 0) return null;
            if (expectUrl != null && !expectUrl.equals(url)) return null;
            JSONArray arr = o.optJSONArray("done");
            if (arr == null || arr.length() != conns) return null;
            DownloadCheckpoint cp = new DownloadCheckpoint(url, total, conns);
            for (int i = 0; i < conns; i++) {
                cp.setDone(i, arr.optLong(i, 0));
            }
            return cp;
        } catch (Exception e) {
            return null;
        }
    }

    public static DownloadCheckpoint load(File file, String expectUrl, long expectTotal, int expectConnections) {
        if (file == null || !file.isFile()) return null;
        try {
            FileInputStream in = new FileInputStream(file);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close();
            byte[] data = bos.toByteArray();
            String text = new String(data, StandardCharsets.UTF_8);
            return fromJson(new JSONObject(text), expectUrl, expectTotal, expectConnections);
        } catch (Exception e) {
            return null;
        }
    }

    /** 原子保存；失败返回 false（不影响下载本身）。 */
    public synchronized boolean save(File file) {
        if (file == null) return false;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        FileOutputStream out = null;
        try {
            byte[] data = toJson().toString().getBytes(StandardCharsets.UTF_8);
            out = new FileOutputStream(tmp, false);
            out.write(data);
            out.flush();
            out.close();
            out = null;
            if (file.exists() && !file.delete()) {
                // 某些文件系统不支持覆盖改名；退化为直接写
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                out = new FileOutputStream(file, false);
                out.write(data);
                out.flush();
                return true;
            }
            return tmp.renameTo(file);
        } catch (Exception e) {
            return false;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static void delete(File file) {
        if (file == null) return;
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        //noinspection ResultOfMethodCallIgnored
        new File(file.getAbsolutePath() + ".tmp").delete();
    }

    /** 读取一个目录下的所有 checkpoint 文件（测试/清理用）。 */
    public static boolean deleteQuietly(File file) {
        try {
            return file != null && (!file.exists() || file.delete());
        } catch (Exception e) {
            return false;
        }
    }
}
