package com.DR.RF.whale;

/**
 * Whale AI 回复复制相关的小工具（纯 Java，可在 JVM 单元测试里运行）。
 *
 * <p>0.1.18.0：AI 回复支持「复制全部」与「选择部分复制」。选择部分复制使用 Android
 * {@code TextView} 的原生文字选择；本类只负责把选择区间安全地截成字符串，避免
 * 选区为空、起止颠倒或越界时崩溃/复制出错误内容。
 */
public final class ReplyCopy {

    private ReplyCopy() {
    }

    /**
     * 取 {@code text} 在 {@code [start, end)} 区间内的文字。
     *
     * <p>规则：
     * <ul>
     *   <li>text 为 null 或空 → 返回 null；</li>
     *   <li>start/end 为负或超过长度 → 夹到合法范围；</li>
     *   <li>start &gt; end（部分输入法/设备会这样）→ 自动交换；</li>
     *   <li>交换后 start == end（没有选中任何东西）→ 返回 null。</li>
     * </ul>
     * 返回的是原文的精确片段（不 trim，保留用户选中的换行/空格）；是否允许纯空白由调用方决定。
     */
    public static String selectedSlice(CharSequence text, int start, int end) {
        if (text == null) {
            return null;
        }
        int length = text.length();
        if (length == 0) {
            return null;
        }
        int s = Math.max(0, Math.min(start, length));
        int e = Math.max(0, Math.min(end, length));
        if (s > e) {
            int swap = s;
            s = e;
            e = swap;
        }
        if (s == e) {
            return null;
        }
        return text.subSequence(s, e).toString();
    }

    /** 给系统剪贴板条目的纯文本标签（Android 13+ 会在剪贴板浮层显示） */
    public static String clipLabel(String selected, boolean wholeReply) {
        return wholeReply ? "Whale AI 回复" : "Whale AI 回复（节选）";
    }
}
