package com.DR.RF.filelogic;

/**
 * 扫描类后台任务（存储空间分析 / 重复文件查找）的进度与取消回调。
 *
 * <p>实现方需保证回调线程安全（这些方法会从扫描线程调用，而不是 UI 线程）。
 * 回调里抛出的 {@link RuntimeException} 会被扫描器吞掉，不会中断扫描。</p>
 */
public interface ScanListener {
    /** Called from the scanning thread, roughly every 150-300ms or 200 entries. */
    void onProgress(String message);

    boolean isCancelled();
}
