package com.DR.RF.whale;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 把一条 AI 回复原样保存成 .md 文件（UTF-8，不覆盖已有文件）。 */
public final class ReplyMarkdownExporter {
    private ReplyMarkdownExporter() {
    }

    public static final class Result {
        public final File file;
        public final int chars;

        Result(File file, int chars) {
            this.file = file;
            this.chars = chars;
        }
    }

    /** 形如 whale_reply_20261231_221545.md；同一秒内重复导出自动追加 _2、_3。 */
    public static String fileName(long nowMillis) {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
                .format(new Date(nowMillis));
        return "whale_reply_" + stamp + ".md";
    }

    public static Result write(File dir, String markdown, long nowMillis) throws Exception {
        if (dir == null) {
            throw new IllegalArgumentException("目录为空");
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录：" + dir.getAbsolutePath());
        }
        if (!dir.isDirectory()) {
            throw new IllegalStateException("不是文件夹：" + dir.getAbsolutePath());
        }
        String text = markdown == null ? "" : markdown;
        String base = fileName(nowMillis);
        File file = new File(dir, base);
        int n = 1;
        while (file.exists()) {
            n++;
            file = new File(dir, base.substring(0, base.length() - 3) + "_" + n + ".md");
        }
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(text);
            if (!text.isEmpty() && !text.endsWith("\n")) {
                writer.write('\n');
            }
        }
        return new Result(file, text.length());
    }
}
