package com.DR.RF.whale;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** AI 工具操作记录（0.1.22.0）：只保存在本机，最多 40 条，新记录在前。 */
public final class AiOperationLog {
    private static final String PREFS = "whale_ai_safety";
    private static final String KEY_LOG = "operation_log";
    private static final int MAX = 40;

    private AiOperationLog() {
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized void add(Context c, String mode, String tool, String args,
                                        boolean allowed, String result) {
        try {
            SharedPreferences sp = prefs(c);
            JSONArray old = null;
            try {
                old = new JSONArray(sp.getString(KEY_LOG, "[]"));
            } catch (Exception ignored) {
            }
            JSONArray arr = new JSONArray();
            JSONObject rec = new JSONObject();
            rec.put("t", System.currentTimeMillis());
            rec.put("mode", AiPermissionPolicy.normalizeMode(mode));
            rec.put("tool", tool == null ? "" : tool);
            String pv = AiPermissionPolicy.preview(tool, args);
            rec.put("preview", pv.length() > 600 ? pv.substring(0, 600) + "…" : pv);
            rec.put("allowed", allowed);
            String rs = result == null ? "" : result.replace("\r", "");
            rec.put("result", rs.length() > 300 ? rs.substring(0, 300) + "…" : rs);
            arr.put(rec);
            if (old != null) {
                for (int i = 0; i < old.length() && arr.length() < MAX; i++) {
                    JSONObject o = old.optJSONObject(i);
                    if (o != null) arr.put(o);
                }
            }
            sp.edit().putString(KEY_LOG, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized List<String> readLines(Context c) {
        List<String> out = new ArrayList<String>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_LOG, "[]"));
            SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String flag = o.optBoolean("allowed", false) ? "已允许" : "已拒绝 / 被拦截";
                String tool = o.optString("tool", "");
                String line = fmt.format(new Date(o.optLong("t"))) + " · " + flag + " · " + tool
                        + "\n" + o.optString("preview", "").replace("\n", " ").replace("工具：" + tool, "").trim();
                out.add(line);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static synchronized boolean hasAny(Context c) {
        try {
            return new JSONArray(prefs(c).getString(KEY_LOG, "[]")).length() > 0;
        } catch (Exception e) {
            return false;
        }
    }
}
