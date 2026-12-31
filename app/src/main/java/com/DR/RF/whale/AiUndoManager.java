package com.DR.RF.whale;

import android.content.Context;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * AI 文件操作撤销（0.1.22.0，轻量版）：
 * 在执行确认过的文件类工具之前，把会被覆盖的普通文件（≤20MB）复制到私有目录并记下新建的目标；
 * 「撤销最近一次」会恢复旧文件、删除刚创建的目标。目录递归、超大文件与命令 / 下载等不做快照，
 * 但它们仍会出现在操作记录里，并明确提示不可撤销。
 */
public final class AiUndoManager {
    private static final long MAX_BACKUP = 20L * 1024 * 1024;
    private static final String DIR = "ai_undo";
    private static final String STATE = "last.json";

    private AiUndoManager() {
    }

    private static File dir(Context c) {
        return new File(c.getFilesDir(), DIR);
    }

    private static File stateFile(Context c) {
        return new File(dir(c), STATE);
    }

    public static synchronized boolean hasPending(Context c) {
        File f = stateFile(c);
        return f.isFile() && f.length() > 4;
    }

    public static synchronized String pendingLabel(Context c) {
        if (!hasPending(c)) return "";
        try {
            JSONObject s = new JSONObject(readText(stateFile(c)));
            return s.optString("tool", "");
        } catch (Exception e) {
            return "";
        }
    }

    private static String normalize(Context c, String raw) {
        if (raw == null) return "";
        String p = raw.trim();
        if (p.isEmpty()) return "";
        if ("~".equals(p)) return Environment.getExternalStorageDirectory().getAbsolutePath();
        if (p.startsWith("~/")) p = Environment.getExternalStorageDirectory().getAbsolutePath() + p.substring(1);
        if (!p.startsWith("/")) return "";
        while (p.contains("//")) p = p.replace("//", "/");
        return p;
    }

    private static String opt(JSONObject o, String key) {
        return o == null ? "" : o.optString(key, "").trim();
    }

    private static List<String> targetsFor(Context c, String tool, JSONObject o) {
        List<String> out = new ArrayList<String>();
        if ("write_file".equals(tool) || "edit_file".equals(tool) || "create_dir".equals(tool)
                || "delete_file".equals(tool) || "trash_file".equals(tool)) {
            out.add(normalize(c, opt(o, "path")));
        } else if ("rename_file".equals(tool)) {
            String p = normalize(c, opt(o, "path"));
            out.add(p);
            String nn = opt(o, "new_name");
            if (!p.isEmpty() && !nn.isEmpty() && nn.indexOf('/') < 0 && nn.indexOf('\\') < 0) {
                File parent = new File(p).getParentFile();
                if (parent != null) out.add(new File(parent, nn).getAbsolutePath());
            }
        } else if ("copy_file".equals(tool) || "move_file".equals(tool)) {
            out.add(normalize(c, opt(o, "source")));
            out.add(normalize(c, opt(o, "target")));
            if ("copy_file".equals(tool)) out.remove(0); // 复制不改源文件；只记录目标
        }
        return out;
    }

    private static boolean supports(String tool) {
        return "write_file".equals(tool) || "edit_file".equals(tool) || "create_dir".equals(tool)
                || "delete_file".equals(tool) || "trash_file".equals(tool)
                || "rename_file".equals(tool) || "move_file".equals(tool) || "copy_file".equals(tool);
    }

    /**
     * 在执行工具前调用。成功记录了可撤销内容时返回 "ok"（之后失败请调用 discard），否则返回 ""。
     */
    public static synchronized String captureBefore(Context c, String tool, String args) {
        if (!supports(tool)) return "";
        JSONObject o;
        try {
            o = new JSONObject(args == null || args.trim().isEmpty() ? "{}" : args);
        } catch (Exception e) {
            return "";
        }
        boolean creates = "write_file".equals(tool) || "edit_file".equals(tool)
                || "create_dir".equals(tool) || "copy_file".equals(tool)
                || "move_file".equals(tool) || "rename_file".equals(tool);
        List<String> paths = targetsFor(c, tool, o);
        File d = dir(c);
        deleteTree(d);
        if (!d.mkdirs() && !d.isDirectory()) return "";
        try {
            JSONArray items = new JSONArray();
            int backupNo = 0;
            List<String> seen = new ArrayList<String>();
            for (String p : paths) {
                if (p.isEmpty() || seen.contains(p)) continue;
                seen.add(p);
                File f = new File(p);
                if (f.isFile() && f.length() <= MAX_BACKUP) {
                    File b = new File(d, "b" + (backupNo++));
                    copyFile(f, b);
                    JSONObject it = new JSONObject();
                    it.put("action", "restore");
                    it.put("path", f.getAbsolutePath());
                    it.put("backup", b.getName());
                    items.put(it);
                } else if (!f.exists() && creates) {
                    JSONObject it = new JSONObject();
                    it.put("action", "remove");
                    it.put("path", f.getAbsolutePath());
                    items.put(it);
                }
            }
            if (items.length() == 0) {
                deleteTree(d);
                return "";
            }
            JSONObject s = new JSONObject();
            s.put("tool", tool);
            s.put("ts", System.currentTimeMillis());
            s.put("items", items);
            writeText(stateFile(c), s.toString());
            return "ok";
        } catch (Exception e) {
            deleteTree(d);
            return "";
        }
    }

    public static synchronized void discard(Context c) {
        deleteTree(dir(c));
    }

    /**
     * 撤销最近一次已记录的文件操作。返回给用户看的结果文字。
     */
    public static synchronized String undoLast(Context c) {
        File sf = stateFile(c);
        if (!sf.isFile()) return "没有可撤销的 AI 文件操作（命令、下载、安装等不在快照范围内）。";
        try {
            JSONObject s = new JSONObject(readText(sf));
            String tool = s.optString("tool", "");
            JSONArray items = s.optJSONArray("items");
            int restored = 0;
            int removed = 0;
            List<String> failed = new ArrayList<String>();
            if (items != null) {
                for (int i = items.length() - 1; i >= 0; i--) {
                    JSONObject it = items.optJSONObject(i);
                    if (it == null) continue;
                    String action = it.optString("action", "");
                    File p = new File(it.optString("path", ""));
                    if ("restore".equals(action)) {
                        File b = new File(dir(c), it.optString("backup", ""));
                        if (!b.isFile()) {
                            failed.add(p.getName() + "（备份缺失）");
                            continue;
                        }
                        File parent = p.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        copyFile(b, p);
                        restored++;
                    } else if ("remove".equals(action)) {
                        if (p.isFile()) {
                            if (p.delete()) removed++;
                            else failed.add(p.getName());
                        } else if (p.isDirectory()) {
                            String[] kids = p.list();
                            if (kids != null && kids.length == 0 && p.delete()) removed++;
                            else failed.add(p.getName() + "（非空目录）");
                        }
                    }
                }
            }
            deleteTree(dir(c));
            String msg = "已撤销最近一次 AI 文件操作（" + tool + "）：恢复 " + restored + " 项，删除新建 " + removed + " 项。";
            if (!failed.isEmpty()) msg += "\n未能处理：" + failed;
            return msg;
        } catch (Exception e) {
            return "撤销失败：" + e.getMessage();
        }
    }

    private static String readText(File f) throws Exception {
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[(int) Math.min(f.length(), 1024 * 1024)];
            int off = 0;
            int n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return new String(buf, 0, off, Charset.forName("UTF-8"));
        } finally {
            in.close();
        }
    }

    private static void writeText(File f, String s) throws Exception {
        OutputStream out = new FileOutputStream(f);
        try {
            out.write(s.getBytes(Charset.forName("UTF-8")));
        } finally {
            out.close();
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
            try {
                out.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteTree(k);
            }
        }
        try {
            f.delete();
        } catch (Exception ignored) {
        }
    }
}
