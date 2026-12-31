package com.DR.RF.whale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.TimeZone;

public class ReplyMarkdownExporterTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void fileNameHasMarkdownExtensionAndTimestamp() {
        TimeZone old = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+8"));
            String name = ReplyMarkdownExporter.fileName(1798726545000L); // 2026-12-31 22:15:45 +08:00
            assertEquals("whale_reply_20261231_221545.md", name);
        } finally {
            TimeZone.setDefault(old);
        }
    }

    @Test
    public void writesUtf8MarkdownWithoutDroppingContent() throws Exception {
        File dir = new File(tmp.getRoot(), "WhaleMarkdown");
        String md = "# 标题\n\n- 中文内容\n- `code`";
        ReplyMarkdownExporter.Result r = ReplyMarkdownExporter.write(dir, md, 1798726545000L);
        assertTrue(r.file.isFile());
        assertEquals("whale_reply_20261231_221545.md", r.file.getName());
        String back = new String(Files.readAllBytes(r.file.toPath()), StandardCharsets.UTF_8);
        assertEquals(md + "\n", back);
        assertEquals(md.length(), r.chars);
    }

    @Test
    public void doesNotOverwriteAndMakesUniqueNames() throws Exception {
        File dir = tmp.newFolder("md");
        long now = 1798726545000L;
        File first = ReplyMarkdownExporter.write(dir, "first", now).file;
        File second = ReplyMarkdownExporter.write(dir, "second", now).file;
        assertFalse(first.getAbsolutePath().equals(second.getAbsolutePath()));
        assertEquals("whale_reply_20261231_221545_2.md", second.getName());
        String firstText = new String(Files.readAllBytes(first.toPath()), StandardCharsets.UTF_8);
        assertEquals("first\n", firstText);
    }
}
