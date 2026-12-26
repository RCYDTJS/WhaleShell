package com.DR.RF.pan;

/** 一个解析出来的直链及下载它必须带上的请求头。 */
public final class PanDownloadTarget {
    public final String url;
    public final String cookie;
    public final String userAgent;
    public final String referer;

    public PanDownloadTarget(String url, String cookie, String userAgent, String referer) {
        this.url = url == null ? "" : url;
        this.cookie = cookie == null ? "" : cookie;
        this.userAgent = userAgent == null ? "" : userAgent;
        this.referer = referer == null ? "" : referer;
    }
}
