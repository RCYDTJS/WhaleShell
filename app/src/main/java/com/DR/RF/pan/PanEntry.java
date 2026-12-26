package com.DR.RF.pan;

import org.json.JSONObject;

import java.util.Locale;

/** 网盘分享里的一个文件或文件夹。 */
public final class PanEntry {
    public final String fid;
    public final String name;
    public final long size;
    public final boolean dir;
    public final String shareFidToken;

    public PanEntry(String fid, String name, long size, boolean dir, String shareFidToken) {
        this.fid = fid == null ? "" : fid;
        this.name = name == null ? "" : name;
        this.size = Math.max(0, size);
        this.dir = dir;
        this.shareFidToken = shareFidToken == null ? "" : shareFidToken;
    }

    public static PanEntry from(JSONObject o) {
        if (o == null) return null;
        String fid = o.optString("fid", "");
        if (fid.isEmpty()) return null;
        boolean isDir = o.optBoolean("dir", false) || o.optInt("dir", 0) == 1;
        return new PanEntry(fid, o.optString("file_name", o.optString("name", "")),
                o.optLong("size", 0), isDir,
                o.optString("share_fid_token", o.optString("fid_token", "")));
    }

    public boolean isImage() {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
                || n.endsWith(".gif") || n.endsWith(".bmp") || n.endsWith(".heic") || n.endsWith(".avif");
    }
}
