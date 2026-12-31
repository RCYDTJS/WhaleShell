package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 0.1.22.0：文件类型图标分类回归（Markdown / 文本 / 代码 / 未知 等）。 */
public class FileTypeCatalogTest {
    @Test public void markdownIsDistinctFromText() {
        assertEquals(FileTypeCatalog.MARKDOWN, FileTypeCatalog.kindOfName("README.md"));
        assertEquals(FileTypeCatalog.MARKDOWN, FileTypeCatalog.kindOfName("notes.MARKDOWN"));
        assertEquals(FileTypeCatalog.TEXT, FileTypeCatalog.kindOfName("note.txt"));
        assertEquals(FileTypeCatalog.TEXT, FileTypeCatalog.kindOfName("config.json"));
        assertEquals(FileTypeCatalog.TEXT, FileTypeCatalog.kindOfName("settings.yaml"));
    }

    @Test public void sourceCodeHasOwnIcon() {
        assertEquals(FileTypeCatalog.CODE, FileTypeCatalog.kindOfName("MainActivity.java"));
        assertEquals(FileTypeCatalog.CODE, FileTypeCatalog.kindOfName("script.py"));
        assertEquals(FileTypeCatalog.CODE, FileTypeCatalog.kindOfName("index.ts"));
        assertEquals(FileTypeCatalog.CODE, FileTypeCatalog.kindOfName("build.gradle"));
        assertEquals(FileTypeCatalog.MARKDOWN, FileTypeCatalog.kindOfName("README.md"));
    }

    @Test public void commonMediaAndDocuments() {
        assertEquals(FileTypeCatalog.IMAGE, FileTypeCatalog.kindOfName("photo.JPG"));
        assertEquals(FileTypeCatalog.VIDEO, FileTypeCatalog.kindOfName("demo.mp4"));
        assertEquals(FileTypeCatalog.AUDIO, FileTypeCatalog.kindOfName("song.flac"));
        assertEquals(FileTypeCatalog.DOCUMENT, FileTypeCatalog.kindOfName("report.pdf"));
        assertEquals(FileTypeCatalog.ARCHIVE, FileTypeCatalog.kindOfName("backup.zip"));
        assertEquals(FileTypeCatalog.APK, FileTypeCatalog.kindOfName("app.apk"));
    }

    @Test public void unknownAndEdgeCases() {
        assertEquals(FileTypeCatalog.UNKNOWN, FileTypeCatalog.kindOfName("data.xyz"));
        assertEquals(FileTypeCatalog.UNKNOWN, FileTypeCatalog.kindOfName("LICENSE"));
        assertEquals(FileTypeCatalog.UNKNOWN, FileTypeCatalog.kindOfName("trailing."));
        assertEquals(FileTypeCatalog.UNKNOWN, FileTypeCatalog.kindOfName(null));
        assertEquals(FileTypeCatalog.CODE, FileTypeCatalog.kindOfName("/tmp/demo.py"));
    }
}
