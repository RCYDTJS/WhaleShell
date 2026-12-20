package com.DR.RF.filelogic;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * MediaSupport 的纯 JVM 单测：格式归一、输出名避让、体积 / 时长 / 码率 / 采样率 / 帧率格式化、
 * 扩展名与文件头嗅探、目标尺寸与 inSampleSize 选择、EXIF 方向尺寸、摘要拼接。
 *
 * <p>这里不触碰任何 android.* 桩：MediaTools 中依赖 BitmapFactory / ExifInterface /
 * MediaMetadataRetriever / MediaExtractor 的实际转换与读取需在 Android 设备 / 模拟器上验证
 * （步骤见类末尾注释）。</p>
 */
public class MediaSupportTest {

    private File root;

    @Before
    public void setUp() throws IOException {
        root = Files.createTempDirectory("ws-media-support-").toFile();
    }

    @After
    public void tearDown() throws IOException {
        if (root != null && root.exists()) {
            try (java.util.stream.Stream<Path> walk = Files.walk(root.toPath())) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[]... arrays) {
        int length = 0;
        for (byte[] array : arrays) {
            length += array.length;
        }
        byte[] out = new byte[length];
        int offset = 0;
        for (byte[] array : arrays) {
            System.arraycopy(array, 0, out, offset, array.length);
            offset += array.length;
        }
        return out;
    }

    /** 构造 ISO BMFF 的 ftyp 头：4 字节长度占位 + "ftyp" + 4 字节品牌。 */
    private static byte[] ftyp(String brand) {
        return concat(bytes(0, 0, 0, 0x18), ascii("ftyp" + brand));
    }

    /** 构造 RIFF 头：RIFF + 4 字节长度占位 + 表单类型（WEBP / WAVE / AVI ）。 */
    private static byte[] riff(String form) {
        return concat(ascii("RIFF"), bytes(0, 0, 0, 0), ascii(form));
    }

    private File write(String relative, byte[] data) throws IOException {
        File file = new File(root, relative);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            assertTrue(parent.mkdirs());
        }
        Files.write(file.toPath(), data);
        return file;
    }

    // ------------------------------------------------------------------
    // 扩展名 / 格式归一 / 质量
    // ------------------------------------------------------------------

    @Test
    public void extensionOfHandlesNormalHiddenAndDotDirectories() {
        assertEquals("jpg", MediaSupport.extensionOf("photo.JPG"));
        assertEquals("gz", MediaSupport.extensionOf("archive.tar.gz"));
        assertEquals("png", MediaSupport.extensionOf("dir.with.dot/photo.PNG"));
        assertEquals("", MediaSupport.extensionOf("noext"));
        assertEquals("", MediaSupport.extensionOf(".hidden"));
        assertEquals("", MediaSupport.extensionOf("dir.with.dot/photo"));
        assertEquals("", MediaSupport.extensionOf("photo."));
        assertEquals("", MediaSupport.extensionOf(""));
        assertEquals("", MediaSupport.extensionOf(null));
    }

    @Test
    public void normalizeFormatAcceptsAliasesAndTrims() {
        assertEquals("jpeg", MediaSupport.normalizeFormat("jpeg", "x.png"));
        assertEquals("jpeg", MediaSupport.normalizeFormat("JPG", "x.png"));
        assertEquals("jpeg", MediaSupport.normalizeFormat(" .JpEg ", "x"));
        assertEquals("jpeg", MediaSupport.normalizeFormat("jpe", null));
        assertEquals("png", MediaSupport.normalizeFormat("png", "x.jpg"));
        assertEquals("png", MediaSupport.normalizeFormat("PNG", null));
        assertEquals("webp", MediaSupport.normalizeFormat("WEBP", "x.jpg"));
        assertEquals("webp", MediaSupport.normalizeFormat(" .webp ", null));

        // 显式给了不支持的格式：直接失败（返回 null），不能偷偷改用目标扩展名
        assertNull(MediaSupport.normalizeFormat("bmp", "out.png"));
        assertNull(MediaSupport.normalizeFormat("gif", "out.png"));
        assertNull(MediaSupport.normalizeFormat("tiff", "out.jpg"));
        assertNull(MediaSupport.normalizeFormat("image/jpeg", "out.png"));
    }

    @Test
    public void normalizeFormatFallsBackToTargetExtensionOnlyWhenBlank() {
        assertEquals("jpeg", MediaSupport.normalizeFormat(null, "out.JPG"));
        assertEquals("jpeg", MediaSupport.normalizeFormat("", "out.jpeg"));
        assertEquals("png", MediaSupport.normalizeFormat("   ", "out.PNG"));
        assertEquals("webp", MediaSupport.normalizeFormat(null, "out.webp"));
        assertNull(MediaSupport.normalizeFormat(null, "out.bmp"));
        assertNull(MediaSupport.normalizeFormat("", "out.gif"));
        assertNull(MediaSupport.normalizeFormat(null, "noext"));
        assertNull(MediaSupport.normalizeFormat(null, null));

        assertEquals("jpeg", MediaSupport.inferFormatFromName("a.JPG"));
        assertEquals("jpeg", MediaSupport.inferFormatFromName("a.jpeg"));
        assertEquals("png", MediaSupport.inferFormatFromName("a.png"));
        assertEquals("webp", MediaSupport.inferFormatFromName("a.webp"));
        assertNull(MediaSupport.inferFormatFromName("a.gif"));
        assertNull(MediaSupport.inferFormatFromName(null));
    }

    @Test
    public void extensionForFormatMapsNormalizedFormats() {
        assertEquals("jpg", MediaSupport.extensionForFormat("jpeg"));
        assertEquals("jpg", MediaSupport.extensionForFormat("JPG"));
        assertEquals("jpg", MediaSupport.extensionForFormat(".jpeg"));
        assertEquals("png", MediaSupport.extensionForFormat("png"));
        assertEquals("webp", MediaSupport.extensionForFormat("WEBP"));
        assertNull(MediaSupport.extensionForFormat("gif"));
        assertNull(MediaSupport.extensionForFormat(""));
        assertNull(MediaSupport.extensionForFormat(null));
    }

    @Test
    public void effectiveQualityAppliesDefaultsClampAndPngRule() {
        assertEquals(85, MediaSupport.effectiveQuality("jpeg", 0));
        assertEquals(85, MediaSupport.effectiveQuality("jpeg", -3));
        assertEquals(85, MediaSupport.effectiveQuality("webp", 0));
        assertEquals(1, MediaSupport.effectiveQuality("jpeg", 1));
        assertEquals(99, MediaSupport.effectiveQuality("webp", 99));
        assertEquals(100, MediaSupport.effectiveQuality("jpeg", 100));
        assertEquals(100, MediaSupport.effectiveQuality("jpeg", 150));
        assertEquals(100, MediaSupport.effectiveQuality("webp", 101));
        // PNG 无损：忽略传入质量，恒为 100
        assertEquals(100, MediaSupport.effectiveQuality("png", 10));
        assertEquals(100, MediaSupport.effectiveQuality("png", 0));
        assertEquals(100, MediaSupport.effectiveQuality("png", 1));
    }

    // ------------------------------------------------------------------
    // 输出名建议
    // ------------------------------------------------------------------

    @Test
    public void suggestOutputNameUsesCompressedSuffixAndFormat() {
        assertEquals("photo_compressed.jpg", MediaSupport.suggestOutputName(root, "photo.jpg", null));
        assertEquals("photo_compressed.jpg", MediaSupport.suggestOutputName(root, "photo.jpg", ""));
        assertEquals("photo_compressed.jpg", MediaSupport.suggestOutputName(root, "photo.jpg", "   "));
        assertEquals("photo_compressed.jpg", MediaSupport.suggestOutputName(root, "photo.jpg", "JPG"));
        assertEquals("photo_compressed.jpg", MediaSupport.suggestOutputName(root, "photo.jpg", ".jpeg"));
        assertEquals("photo_compressed.png", MediaSupport.suggestOutputName(root, "photo.jpg", "png"));
        assertEquals("photo_compressed.webp", MediaSupport.suggestOutputName(root, "photo.jpg", "WEBP"));
        assertEquals("photo_compressed.jpg", MediaSupport.suggestOutputName(root, "photo.png", "jpg"));
        // format 为空时沿用源文件格式
        assertEquals("photo_compressed.png", MediaSupport.suggestOutputName(root, "photo.png", null));
        assertEquals("photo_compressed.webp", MediaSupport.suggestOutputName(root, "photo.WEBP", ""));
        // 仅建议名字，不创建文件
        assertFalse(new File(root, "photo_compressed.jpg").exists());
        assertFalse(new File(root, "photo_compressed.png").exists());
    }

    @Test
    public void suggestOutputNameAvoidsExistingFilesWithCounter() throws IOException {
        File dir = new File(root, "collide");
        assertTrue(dir.mkdirs());
        write("collide/photo_compressed.jpg", new byte[]{1});
        assertEquals("photo_compressed-1.jpg", MediaSupport.suggestOutputName(dir, "photo.jpg", "jpg"));

        write("collide/photo_compressed-1.jpg", new byte[]{1});
        assertEquals("photo_compressed-2.jpg", MediaSupport.suggestOutputName(dir, "photo.jpg", "jpg"));

        // 其它扩展名不受 .jpg 占用影响
        assertEquals("photo_compressed.png", MediaSupport.suggestOutputName(dir, "photo.jpg", "png"));
        write("collide/photo_compressed.png", new byte[]{1});
        write("collide/photo_compressed-1.png", new byte[]{1});
        assertEquals("photo_compressed-2.png", MediaSupport.suggestOutputName(dir, "photo.jpg", "png"));

        // format 为空：按源 .png 推断，且同样避让已有文件
        File dir2 = new File(root, "collide2");
        assertTrue(dir2.mkdirs());
        write("collide2/pic_compressed.png", new byte[]{1});
        assertEquals("pic_compressed-1.png", MediaSupport.suggestOutputName(dir2, "pic.png", null));

        // 只建议，不落盘
        assertFalse(new File(dir, "photo_compressed-2.png").exists());
        assertFalse(new File(dir2, "pic_compressed-1.png").exists());
    }

    @Test
    public void suggestOutputNameHandlesOddNamesNullDirAndInvalidFormat() {
        File dir = new File(root, "odd");
        assertTrue(dir.mkdirs());

        assertEquals("photo_compressed.webp", MediaSupport.suggestOutputName(dir, "dir/photo.JPG", "webp"));
        assertEquals("README_compressed.jpg", MediaSupport.suggestOutputName(dir, "README", "jpeg"));
        assertEquals("a.tar_compressed.jpg", MediaSupport.suggestOutputName(dir, "a.tar.gz", "jpg"));
        assertEquals(".hidden_compressed.jpg", MediaSupport.suggestOutputName(dir, ".hidden", "jpg"));
        assertEquals("image_compressed.png", MediaSupport.suggestOutputName(dir, null, "png"));
        // directory 为 null：仍返回第一个候选名，不检查存在性
        assertEquals("photo_compressed.png", MediaSupport.suggestOutputName(null, "photo.jpg", "png"));
        // 不支持的显式格式 / 源扩展名 + 空格式 → null
        assertNull(MediaSupport.suggestOutputName(dir, "photo.jpg", "bmp"));
        assertNull(MediaSupport.suggestOutputName(dir, "photo.jpg", "gif"));
        assertNull(MediaSupport.suggestOutputName(dir, "photo.bmp", null));
        assertNull(MediaSupport.suggestOutputName(dir, "data.bin", ""));
    }

    // ------------------------------------------------------------------
    // 格式化
    // ------------------------------------------------------------------

    @Test
    public void humanSizeFormatsBoundaries() {
        assertEquals("0 B", MediaSupport.humanSize(0));
        assertEquals("0 B", MediaSupport.humanSize(-5));
        assertEquals("512 B", MediaSupport.humanSize(512));
        assertEquals("1023 B", MediaSupport.humanSize(1023));
        assertEquals("1.0 KB", MediaSupport.humanSize(1024));
        assertEquals("1.5 KB", MediaSupport.humanSize(1536));
        assertEquals("210.0 KB", MediaSupport.humanSize(215040));
        assertEquals("1.0 MB", MediaSupport.humanSize(1048576));
        assertEquals("2.0 MB", MediaSupport.humanSize(2L * 1024 * 1024));
        assertEquals("2.3 MB", MediaSupport.humanSize(2411725L));
        assertEquals("1.00 GB", MediaSupport.humanSize(1024L * 1024 * 1024));
        assertEquals("3.00 GB", MediaSupport.humanSize(3L * 1024 * 1024 * 1024));
        assertEquals("2.00 TB", MediaSupport.humanSize(2048L * 1024 * 1024 * 1024));
    }

    @Test
    public void formatSizeChangeReportsPercentagesAndEdgeCases() {
        assertEquals("2.3 MB → 210.0 KB（减少 91%）", MediaSupport.formatSizeChange(2411725L, 215040L));
        assertEquals("1.0 MB → 512.0 KB（减少 50%）", MediaSupport.formatSizeChange(1048576L, 524288L));
        assertEquals("1000 B → 0 B（减少 100%）", MediaSupport.formatSizeChange(1000L, 0L));
        assertEquals("1000 B → 2.4 KB（增加 150%）", MediaSupport.formatSizeChange(1000L, 2500L));
        assertEquals("100 B → 300 B（增加 200%）", MediaSupport.formatSizeChange(100L, 300L));
        assertEquals("1000 B → 1000 B（大小不变）", MediaSupport.formatSizeChange(1000L, 1000L));
        assertEquals("1.0 KB → 1.0 KB（大小不变）", MediaSupport.formatSizeChange(1024L, 1024L));
        assertEquals("1000 B → 998 B（减少不到 1%）", MediaSupport.formatSizeChange(1000L, 998L));
        assertEquals("9.8 KB → 9.8 KB（增加不到 1%）", MediaSupport.formatSizeChange(10000L, 10001L));
        // before <= 0 时不算百分比
        assertEquals("0 B → 2.0 KB", MediaSupport.formatSizeChange(0L, 2048L));
        assertEquals("0 B → 1.0 KB", MediaSupport.formatSizeChange(-5L, 1024L));
    }

    @Test
    public void formatDurationHandlesMinutesHoursAndUnknown() {
        assertEquals("--:--", MediaSupport.formatDuration(-1L));
        assertEquals("--:--", MediaSupport.formatDuration(Long.MIN_VALUE));
        assertEquals("00:00", MediaSupport.formatDuration(0L));
        assertEquals("00:00", MediaSupport.formatDuration(999L));
        assertEquals("00:01", MediaSupport.formatDuration(1000L));
        assertEquals("00:59", MediaSupport.formatDuration(59999L));
        assertEquals("01:00", MediaSupport.formatDuration(60000L));
        assertEquals("03:45", MediaSupport.formatDuration(225000L));
        assertEquals("59:59", MediaSupport.formatDuration(3599000L));
        assertEquals("01:00:00", MediaSupport.formatDuration(3600000L));
        assertEquals("01:02:03", MediaSupport.formatDuration(3723000L));
        assertEquals("10:00:00", MediaSupport.formatDuration(36000000L));
    }

    @Test
    public void formatBitrateSampleRateAndChannels() {
        assertEquals("", MediaSupport.formatBitrate(0L));
        assertEquals("", MediaSupport.formatBitrate(-5L));
        assertEquals("999 bps", MediaSupport.formatBitrate(999L));
        assertEquals("1 kbps", MediaSupport.formatBitrate(1000L));
        assertEquals("128 kbps", MediaSupport.formatBitrate(128000L));
        assertEquals("320 kbps", MediaSupport.formatBitrate(320000L));
        assertEquals("1.0 Mbps", MediaSupport.formatBitrate(1000000L));
        assertEquals("1.5 Mbps", MediaSupport.formatBitrate(1500000L));
        assertEquals("8.0 Mbps", MediaSupport.formatBitrate(8000000L));

        assertEquals("", MediaSupport.formatSampleRate(0));
        assertEquals("", MediaSupport.formatSampleRate(-1));
        assertEquals("500 Hz", MediaSupport.formatSampleRate(500));
        assertEquals("8 kHz", MediaSupport.formatSampleRate(8000));
        assertEquals("16 kHz", MediaSupport.formatSampleRate(16000));
        assertEquals("44.1 kHz", MediaSupport.formatSampleRate(44100));
        assertEquals("48 kHz", MediaSupport.formatSampleRate(48000));
        assertEquals("22.05 kHz", MediaSupport.formatSampleRate(22050));

        assertEquals("", MediaSupport.formatChannels(0));
        assertEquals("", MediaSupport.formatChannels(-1));
        assertEquals("单声道", MediaSupport.formatChannels(1));
        assertEquals("立体声", MediaSupport.formatChannels(2));
        assertEquals("6 声道", MediaSupport.formatChannels(6));
        assertEquals("8 声道", MediaSupport.formatChannels(8));
    }

    @Test
    public void formatFrameRateHandlesWholeAndFractionalRates() {
        assertEquals("", MediaSupport.formatFrameRate(0f));
        assertEquals("", MediaSupport.formatFrameRate(-1f));
        assertEquals("", MediaSupport.formatFrameRate(Float.NaN));
        assertEquals("", MediaSupport.formatFrameRate(Float.POSITIVE_INFINITY));
        assertEquals("30 fps", MediaSupport.formatFrameRate(30f));
        assertEquals("25 fps", MediaSupport.formatFrameRate(25f));
        assertEquals("29.97 fps", MediaSupport.formatFrameRate(29.97f));
        assertEquals("23.98 fps", MediaSupport.formatFrameRate(23.976f));
        assertEquals("59.94 fps", MediaSupport.formatFrameRate(59.94f));
    }

    // ------------------------------------------------------------------
    // 类型 / MIME / 文件头
    // ------------------------------------------------------------------

    @Test
    public void kindFromNameRecognizesAllSupportedExtensions() {
        String[] images = {"a.jpg", "a.JPEG", "a.Png", "a.webp", "a.gif", "a.bmp",
                "a.heic", "a.heif", "a.avif"};
        for (String name : images) {
            assertEquals(name, MediaSupport.KIND_IMAGE, MediaSupport.kindFromName(name));
        }
        String[] audios = {"a.mp3", "a.FLAC", "a.wav", "a.m4a", "a.aac", "a.ogg",
                "a.opus", "a.amr", "a.mid", "a.midi", "a.wma"};
        for (String name : audios) {
            assertEquals(name, MediaSupport.KIND_AUDIO, MediaSupport.kindFromName(name));
        }
        String[] videos = {"a.mp4", "a.mkv", "a.mov", "a.avi", "a.3gp", "a.webm",
                "a.ts", "a.flv", "a.m4v"};
        for (String name : videos) {
            assertEquals(name, MediaSupport.KIND_VIDEO, MediaSupport.kindFromName(name));
        }
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.kindFromName("a.txt"));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.kindFromName("a.webm.txt"));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.kindFromName("a"));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.kindFromName(""));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.kindFromName(null));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.kindFromName("dir.mp4/file"));
    }

    @Test
    public void mimeFromNameGuessesCommonTypes() {
        assertEquals("image/jpeg", MediaSupport.mimeFromName("a.JPG"));
        assertEquals("image/png", MediaSupport.mimeFromName("a.png"));
        assertEquals("image/webp", MediaSupport.mimeFromName("a.webp"));
        assertEquals("image/heic", MediaSupport.mimeFromName("a.heic"));
        assertEquals("audio/flac", MediaSupport.mimeFromName("song.flac"));
        assertEquals("audio/mp4", MediaSupport.mimeFromName("x.m4a"));
        assertEquals("audio/mpeg", MediaSupport.mimeFromName("x.mp3"));
        assertEquals("video/x-matroska", MediaSupport.mimeFromName("x.mkv"));
        assertEquals("video/mp4", MediaSupport.mimeFromName("x.m4v"));
        assertEquals("video/mp2t", MediaSupport.mimeFromName("x.ts"));
        assertEquals("", MediaSupport.mimeFromName("x.bin"));
        assertEquals("", MediaSupport.mimeFromName(null));
    }

    @Test
    public void kindFromHeaderRecognizesImageSignatures() {
        assertEquals(MediaSupport.KIND_IMAGE,
                MediaSupport.kindFromHeader(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10)));
        assertEquals(MediaSupport.KIND_IMAGE,
                MediaSupport.kindFromHeader(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.kindFromHeader(ascii("GIF89a")));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.kindFromHeader(ascii("GIF87a")));
        assertEquals(MediaSupport.KIND_IMAGE,
                MediaSupport.kindFromHeader(concat(ascii("BM"), bytes(0x36, 0, 0, 0))));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.kindFromHeader(riff("WEBP")));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.kindFromHeader(ftyp("heic")));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.kindFromHeader(ftyp("mif1")));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.kindFromHeader(ftyp("avif")));
    }

    @Test
    public void kindFromHeaderRecognizesAudioAndVideoSignatures() {
        // 音频
        assertEquals(MediaSupport.KIND_AUDIO,
                MediaSupport.kindFromHeader(concat(ascii("ID3"), bytes(4, 0, 0, 0, 0, 0, 0))));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(bytes(0xFF, 0xFB, 0x90, 0x64)));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(bytes(0xFF, 0xF1, 0x50, 0x80)));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(ascii("fLaC")));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(riff("WAVE")));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(ascii("OggS")));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(ascii("#!AMR\n")));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(ascii("MThd")));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.kindFromHeader(ftyp("M4A ")));

        // 视频
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.kindFromHeader(ftyp("isom")));
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.kindFromHeader(ftyp("qt  ")));
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.kindFromHeader(ftyp("3gp4")));
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.kindFromHeader(ftyp("M4V ")));
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.kindFromHeader(riff("AVI ")));
        assertEquals(MediaSupport.KIND_VIDEO,
                MediaSupport.kindFromHeader(bytes(0x1A, 0x45, 0xDF, 0xA3, 0x9F, 0x42, 0x86, 0x81)));
        assertEquals(MediaSupport.KIND_VIDEO,
                MediaSupport.kindFromHeader(bytes(0x46, 0x4C, 0x56, 0x01, 0x05)));
        assertEquals(MediaSupport.KIND_VIDEO,
                MediaSupport.kindFromHeader(bytes(0x47, 0x40, 0x00, 0x10)));
    }

    @Test
    public void kindFromHeaderRejectsShortOrUnknownData() {
        assertNull(MediaSupport.kindFromHeader(null));
        assertNull(MediaSupport.kindFromHeader(new byte[0]));
        assertNull(MediaSupport.kindFromHeader(bytes(0xFF)));
        assertNull(MediaSupport.kindFromHeader(ascii("hello world")));
        assertNull(MediaSupport.kindFromHeader(ascii("not a media file")));
        assertNull(MediaSupport.kindFromHeader(bytes(0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07)));
    }

    @Test
    public void detectKindUsesExtensionFirstThenHeader() {
        byte[] png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);
        byte[] id3 = concat(ascii("ID3"), bytes(4, 0, 0, 0, 0, 0, 0));

        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind("noext", png));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind("photo.unknown", png));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.detectKind("noext", id3));
        assertEquals(MediaSupport.KIND_VIDEO,
                MediaSupport.detectKind("clip.xyz", bytes(0x1A, 0x45, 0xDF, 0xA3)));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.detectKind("notes.txt", ascii("hello")));
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.detectKind("clip.mp4", null));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind("photo.JPG", null));
        // 已知媒体扩展名优先于文件头：扩展名与实际内容不符时，交给解码器解码失败后给出中文错误
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind("mismatch.jpg", id3));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind(null, png));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.detectKind(null, null));
    }

    @Test
    public void detectKindReadsRealFilesAndSniffsUnknownExtensions() throws IOException {
        write("image_noext",
                bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00));
        write("audio_blob.dat", concat(ascii("ID3"), bytes(4, 0, 0, 0, 0, 0, 0)));
        write("video_blob.mystery", bytes(0x1A, 0x45, 0xDF, 0xA3, 0x9F, 0x42, 0x86, 0x81));
        write("notes.txt", ascii("just plain text"));
        write("empty_blob", new byte[0]);

        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind(new File(root, "image_noext")));
        assertEquals(MediaSupport.KIND_AUDIO, MediaSupport.detectKind(new File(root, "audio_blob.dat")));
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.detectKind(new File(root, "video_blob.mystery")));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.detectKind(new File(root, "notes.txt")));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.detectKind(new File(root, "empty_blob")));
        assertEquals(MediaSupport.KIND_UNKNOWN, MediaSupport.detectKind((File) null));
        // 已知扩展名不需要读文件内容
        assertEquals(MediaSupport.KIND_VIDEO, MediaSupport.detectKind(new File(root, "missing.mp4")));
        assertEquals(MediaSupport.KIND_IMAGE, MediaSupport.detectKind(new File(root, "missing.jpg")));
    }

    // ------------------------------------------------------------------
    // 目标尺寸 / inSampleSize / EXIF 方向
    // ------------------------------------------------------------------

    @Test
    public void computeTargetSizeKeepsAspectAndNeverUpscales() {
        assertArrayEquals(new int[]{1280, 960}, MediaSupport.computeTargetSize(4000, 3000, 1280, 0));
        assertArrayEquals(new int[]{960, 720}, MediaSupport.computeTargetSize(4000, 3000, 0, 720));
        assertArrayEquals(new int[]{960, 720}, MediaSupport.computeTargetSize(4000, 3000, 1280, 720));
        assertArrayEquals(new int[]{1280, 960}, MediaSupport.computeTargetSize(4000, 3000, 1280, 1280));
        assertArrayEquals(new int[]{1280, 720}, MediaSupport.computeTargetSize(1920, 1080, 1280, 720));
        assertArrayEquals(new int[]{800, 600}, MediaSupport.computeTargetSize(800, 600, 2000, 2000));
        assertArrayEquals(new int[]{800, 600}, MediaSupport.computeTargetSize(800, 600, 800, 600));
        assertArrayEquals(new int[]{800, 600}, MediaSupport.computeTargetSize(800, 600, 0, 0));
        assertArrayEquals(new int[]{800, 600}, MediaSupport.computeTargetSize(800, 600, -1, -1));
        assertArrayEquals(new int[]{400, 300}, MediaSupport.computeTargetSize(800, 600, 400, 0));
        assertArrayEquals(new int[]{300, 400}, MediaSupport.computeTargetSize(600, 800, 0, 400));
        assertArrayEquals(new int[]{300, 600}, MediaSupport.computeTargetSize(500, 1000, 800, 600));
        assertArrayEquals(new int[]{0, 0}, MediaSupport.computeTargetSize(0, 100, 200, 200));
        assertArrayEquals(new int[]{0, 0}, MediaSupport.computeTargetSize(100, -1, 200, 200));
        assertArrayEquals(new int[]{0, 0}, MediaSupport.computeTargetSize(-1, -1, -1, -1));
    }

    @Test
    public void computeTargetSizeHandlesExtremeRatiosAndRounding() {
        assertArrayEquals(new int[]{300, 100}, MediaSupport.computeTargetSize(1000, 333, 300, 0));
        assertArrayEquals(new int[]{1, 1}, MediaSupport.computeTargetSize(100, 100, 1, 1));
        assertArrayEquals(new int[]{2, 1}, MediaSupport.computeTargetSize(3, 2, 2, 1));
        // 只限制高度时，宽度不受限；原高度本就不超过限制时不做任何缩放
        assertArrayEquals(new int[]{100, 1}, MediaSupport.computeTargetSize(100, 1, 0, 50));
        assertArrayEquals(new int[]{10000, 1}, MediaSupport.computeTargetSize(10000, 1, 0, 50));
        assertArrayEquals(new int[]{50, 50}, MediaSupport.computeTargetSize(10000, 10000, 0, 50));
        assertArrayEquals(new int[]{33, 100}, MediaSupport.computeTargetSize(100, 300, 1000, 100));
        assertArrayEquals(new int[]{1, 500}, MediaSupport.computeTargetSize(2, 1000, 1, 500));
        assertArrayEquals(new int[]{1, 1}, MediaSupport.computeTargetSize(1, 1, 100, 100));

        int[] size = MediaSupport.computeTargetSize(4000, 3000, 1280, 960);
        assertEquals(2, size.length);
        assertTrue(size[0] <= 1280 && size[1] <= 960);
        assertTrue(size[0] <= 4000 && size[1] <= 3000);
    }

    @Test
    public void chooseInSampleSizeIsPowerOfTwoAndCoversTarget() {
        assertEquals(1, MediaSupport.chooseInSampleSize(4000, 3000, 4000, 3000));
        assertEquals(2, MediaSupport.chooseInSampleSize(4000, 3000, 1280, 960));
        assertEquals(2, MediaSupport.chooseInSampleSize(4000, 3000, 1280, 720));
        assertEquals(4, MediaSupport.chooseInSampleSize(4000, 3000, 960, 720));
        assertEquals(16, MediaSupport.chooseInSampleSize(4000, 3000, 100, 100));
        assertEquals(64, MediaSupport.chooseInSampleSize(100, 100, 1, 1));
        assertEquals(1, MediaSupport.chooseInSampleSize(101, 101, 100, 100));
        assertEquals(2, MediaSupport.chooseInSampleSize(200, 200, 100, 100));
        assertEquals(2, MediaSupport.chooseInSampleSize(1000, 500, 250, 250));
        // 非法参数安全回退为 1
        assertEquals(1, MediaSupport.chooseInSampleSize(4000, 3000, 0, 0));
        assertEquals(1, MediaSupport.chooseInSampleSize(0, 3000, 100, 100));
        assertEquals(1, MediaSupport.chooseInSampleSize(4000, -1, 100, 100));
        assertEquals(1, MediaSupport.chooseInSampleSize(1, 1, 1, 1));

        int[][] cases = {
                {4000, 3000, 4000, 3000},
                {4000, 3000, 1280, 960},
                {4000, 3000, 960, 720},
                {4000, 3000, 100, 100},
                {100, 100, 1, 1},
                {1000, 500, 250, 250},
                {101, 101, 100, 100},
                {12000, 9000, 3000, 2250},
                {12000, 9000, 4000, 3000}
        };
        for (int[] c : cases) {
            int sample = MediaSupport.chooseInSampleSize(c[0], c[1], c[2], c[3]);
            assertTrue("sample 应为 2 的幂: " + sample, sample >= 1 && (sample & (sample - 1)) == 0);
            // 解码后的两个方向都不小于目标尺寸（无需放大），且再降一半就会不足（已尽量大）
            assertTrue("解码宽度不足: " + sample, c[0] / sample >= c[2]);
            assertTrue("解码高度不足: " + sample, c[1] / sample >= c[3]);
            int next = sample * 2;
            assertTrue("sample 还可以更大: " + sample, c[0] / next < c[2] || c[1] / next < c[3]);
        }
    }

    @Test
    public void orientedSizeSwapsOnlyForTransposedOrientations() {
        for (int o : new int[]{0, 1, 2, 3, 4, 9, -1, 99}) {
            assertFalse("orientation " + o, MediaSupport.orientationSwapsAxes(o));
            assertArrayEquals("orientation " + o, new int[]{4000, 3000},
                    MediaSupport.orientedSize(4000, 3000, o));
        }
        for (int o : new int[]{5, 6, 7, 8}) {
            assertTrue("orientation " + o, MediaSupport.orientationSwapsAxes(o));
            assertArrayEquals("orientation " + o, new int[]{3000, 4000},
                    MediaSupport.orientedSize(4000, 3000, o));
        }
        assertArrayEquals(new int[]{0, 0}, MediaSupport.orientedSize(0, 3000, 6));
        assertArrayEquals(new int[]{0, 0}, MediaSupport.orientedSize(4000, -1, 6));
        assertArrayEquals(new int[]{0, 0}, MediaSupport.orientedSize(0, 3000, 1));
    }

    // ------------------------------------------------------------------
    // 标签 / 摘要
    // ------------------------------------------------------------------

    @Test
    public void formatLabelAndCodecDisplayMapCommonTypes() {
        assertEquals("JPEG", MediaSupport.formatLabel("image/jpeg", null));
        assertEquals("JPEG", MediaSupport.formatLabel("image/jpeg; charset=binary", "photo.bin"));
        assertEquals("PNG", MediaSupport.formatLabel("image/png", "photo.jpg"));
        assertEquals("WEBP", MediaSupport.formatLabel("image/webp", ""));
        assertEquals("MP3", MediaSupport.formatLabel("audio/mpeg", "song.mp3"));
        assertEquals("M4A", MediaSupport.formatLabel("audio/mp4", "song.m4a"));
        assertEquals("MP4", MediaSupport.formatLabel("video/mp4", "clip.bin"));
        assertEquals("MKV", MediaSupport.formatLabel("video/x-matroska", null));
        assertEquals("AVI", MediaSupport.formatLabel("video/x-msvideo", ""));
        assertEquals("FLAC", MediaSupport.formatLabel("", "song.FLAC"));
        assertEquals("MKV", MediaSupport.formatLabel(null, "movie.mkv"));
        assertEquals("AVI", MediaSupport.formatLabel("application/octet-stream", "movie.avi"));
        assertEquals("", MediaSupport.formatLabel(null, null));

        assertEquals("H.264", MediaSupport.codecLabel("video/avc"));
        assertEquals("H.265", MediaSupport.codecLabel("video/hevc"));
        assertEquals("VP9", MediaSupport.codecLabel("video/x-vnd.on2.vp9"));
        assertEquals("AV1", MediaSupport.codecLabel("video/av01"));
        assertEquals("AAC", MediaSupport.codecLabel("audio/mp4a-latm"));
        assertEquals("MP3", MediaSupport.codecLabel("audio/mpeg"));
        assertEquals("Opus", MediaSupport.codecLabel("audio/opus"));
        assertEquals("FLAC", MediaSupport.codecLabel("audio/flac"));
        assertEquals("PCM", MediaSupport.codecLabel("audio/raw"));
        assertEquals("", MediaSupport.codecLabel("video/x-unknown"));
        assertEquals("", MediaSupport.codecLabel(null));

        assertEquals("H.264（video/avc）", MediaSupport.codecDisplay("video/avc"));
        assertEquals("AAC（audio/mp4a-latm）", MediaSupport.codecDisplay("audio/mp4a-latm"));
        assertEquals("MP3（audio/mpeg）", MediaSupport.codecDisplay("audio/mpeg"));
        assertEquals("Opus（audio/opus）", MediaSupport.codecDisplay("audio/opus"));
        assertEquals("video/x-unknown", MediaSupport.codecDisplay("video/x-unknown"));
        assertEquals("", MediaSupport.codecDisplay(""));
        assertEquals("", MediaSupport.codecDisplay(null));
    }

    @Test
    public void buildMediaSummaryImage() {
        String summary = MediaSupport.buildMediaSummary(MediaSupport.KIND_IMAGE, "JPEG", -1L,
                1920, 1080, 0f, -1L, 0, 0, 2411725L, "", "", "", "");
        assertEquals("图片 · JPEG · 1920×1080 · 2.3 MB", summary);

        String webp = MediaSupport.buildMediaSummary(MediaSupport.KIND_IMAGE, "WEBP", -1L,
                800, 600, 0f, -1L, 0, 0, 512L, "", "", "", "");
        assertEquals("图片 · WEBP · 800×600 · 512 B", webp);
    }

    @Test
    public void buildMediaSummaryAudioWithTracksAndTags() {
        String summary = MediaSupport.buildMediaSummary(MediaSupport.KIND_AUDIO, "MP3", 225000L,
                0, 0, 0f, 320000L, 44100, 2, 2411725L,
                "音频 MP3（audio/mpeg） 44.1 kHz 立体声", "夜曲", "周杰伦", "十一月的萧邦");
        assertEquals("音频 · MP3 · 03:45 · 320 kbps · 44.1 kHz · 立体声 · 2.3 MB\n"
                + "轨道：音频 MP3（audio/mpeg） 44.1 kHz 立体声\n"
                + "标题：夜曲\n"
                + "歌手：周杰伦\n"
                + "专辑：十一月的萧邦", summary);
    }

    @Test
    public void buildMediaSummaryVideoWithFpsAndTrackDetails() {
        String summary = MediaSupport.buildMediaSummary(MediaSupport.KIND_VIDEO, "MP4", 83000L,
                1920, 1080, 30f, 8000000L, 48000, 2, 2411725L,
                "视频 H.264（video/avc）；音频 AAC（audio/mp4a-latm） 48 kHz 立体声",
                "演示视频", "", "");
        assertEquals("视频 · MP4 · 01:23 · 1920×1080 · 30 fps · 8.0 Mbps · 2.3 MB\n"
                + "轨道：视频 H.264（video/avc）；音频 AAC（audio/mp4a-latm） 48 kHz 立体声\n"
                + "标题：演示视频", summary);

        String noDuration = MediaSupport.buildMediaSummary(MediaSupport.KIND_VIDEO, "MKV", -1L,
                3840, 2160, 29.97f, -1L, 0, 0, 1024L, "", "", "", "");
        assertEquals("视频 · MKV · 3840×2160 · 29.97 fps · 1.0 KB", noDuration);
    }

    @Test
    public void buildMediaSummaryOmitsUnknownFields() {
        String audio = MediaSupport.buildMediaSummary(MediaSupport.KIND_AUDIO, "FLAC", -1L,
                0, 0, 0f, -1L, 0, 0, 512L, "", "", "", "");
        assertEquals("音频 · FLAC · 512 B", audio);

        String image = MediaSupport.buildMediaSummary(MediaSupport.KIND_IMAGE, "", -1L,
                0, 0, 0f, -1L, 0, 0, 512L, "", "", "", "");
        assertEquals("图片 · 512 B", image);

        String video = MediaSupport.buildMediaSummary(MediaSupport.KIND_VIDEO, "MKV", -1L,
                0, 0, 0f, -1L, 0, 0, 512L, "", "", "", "");
        assertEquals("视频 · MKV · 512 B", video);

        String titleOnly = MediaSupport.buildMediaSummary(MediaSupport.KIND_AUDIO, "MP3", 60000L,
                0, 0, 0f, 128000L, 0, 0, 512L, "   ", "标题A", "", "   ");
        assertEquals("音频 · MP3 · 01:00 · 128 kbps · 512 B\n标题：标题A", titleOnly);
        assertFalse(titleOnly.contains("· ·"));
        assertFalse(titleOnly.endsWith("\n"));
        assertEquals("媒体 · 0 B", MediaSupport.buildMediaSummary(MediaSupport.KIND_UNKNOWN, null, -1L,
                0, 0, 0f, -1L, 0, 0, 0L, null, null, null, null));
    }
}
