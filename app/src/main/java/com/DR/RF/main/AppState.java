package com.DR.RF.main;

/**
 * 应用内任务的运行状态，供「进程管理」页面读取。
 * 只记录状态，不持有 Activity/Context，避免内存泄漏。
 */
public final class AppState {

    public static volatile boolean scanning = false;
    public static volatile String scanDetail = "";

    public static volatile boolean aiBusy = false;
    public static volatile String aiDetail = "";

    public static volatile boolean terminalRunning = false;
    public static volatile String terminalDetail = "";

    public static volatile boolean monitorRunning = false;

    public static volatile boolean updating = false;
    public static volatile String updateDetail = "";

    public static volatile long lastScanFinishedAt = 0;

    /** 应用启动时的 elapsedRealtime，用于计算运行时长 */
    public static volatile long appStartedElapsed = 0;

    private AppState() {
    }
}
