package com.DR.RF.filelogic;

import android.content.Context;

import java.io.File;

/**
 * 回收站根目录：优先 App 外部专属目录（与共享存储同一文件系统，移入 / 还原通常是瞬时 rename），
 * 外部目录不可用时退回内部私有目录。
 *
 * <p>路径类似 {@code /storage/emulated/0/Android/data/com.DR.RF/files/trash}；
 * 卸载 App 或清除应用数据会一起删除，重要文件请勿只留在回收站。</p>
 */
public final class TrashRoots {
    private TrashRoots() {
    }

    public static File get(Context context) {
        Context app = context.getApplicationContext();
        File base = null;
        try {
            base = app.getExternalFilesDir(null);
        } catch (Exception ignored) {
        }
        if (base == null) {
            base = app.getFilesDir();
        }
        return new File(base, "trash");
    }
}
