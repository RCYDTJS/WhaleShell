package com.DR.RF.pan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 一次已解析的分享（含 stoken，用于后续列目录 / 取直链）。 */
public final class PanShare {
    public final String provider;
    public final String pwdId;
    public final String passcode;
    public final String stoken;
    public final String title;
    public final long total;
    public final List<PanEntry> entries;

    public PanShare(String provider, String pwdId, String stoken, String title, long total,
                    List<PanEntry> entries) {
        this(provider, pwdId, "", stoken, title, total, entries);
    }

    public PanShare(String provider, String pwdId, String passcode, String stoken, String title,
                    long total, List<PanEntry> entries) {
        this.provider = provider;
        this.pwdId = pwdId;
        this.passcode = passcode == null ? "" : passcode;
        this.stoken = stoken == null ? "" : stoken;
        this.title = title == null ? "" : title;
        this.total = total;
        this.entries = entries == null ? Collections.<PanEntry>emptyList()
                : Collections.unmodifiableList(new ArrayList<PanEntry>(entries));
    }

    public PanShare withEntries(String title, long total, List<PanEntry> list) {
        return new PanShare(provider, pwdId, passcode, stoken,
                title == null ? this.title : title, total, list);
    }

    public PanShare withStoken(String freshStoken) {
        if (freshStoken == null || freshStoken.isEmpty() || freshStoken.equals(stoken)) return this;
        return new PanShare(provider, pwdId, passcode, freshStoken, title, total, entries);
    }
}
