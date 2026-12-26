package com.DR.RF.pan;

/** 网盘分享解析 / 取链失败。message 直接面向用户。 */
public class PanException extends Exception {
    public final boolean needLogin;

    public PanException(String message) {
        this(message, false);
    }

    public PanException(String message, boolean needLogin) {
        super(message);
        this.needLogin = needLogin;
    }
}
