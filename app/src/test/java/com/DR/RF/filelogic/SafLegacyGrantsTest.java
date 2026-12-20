package com.DR.RF.filelogic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * SafLegacyGrants 的纯 JVM 单测：不碰 android.*，只验证 URI 解析、零宽字符清理、
 * 资格判断、去重与排序等纯逻辑。
 */
public class SafLegacyGrantsTest {

    private static final String EXT_TREE =
            "content://com.android.externalstorage.documents/tree/";

    private static String ext(String encodedDocId) {
        return EXT_TREE + encodedDocId;
    }

    private static SafLegacyGrants.Grant grant(String uri, boolean read, boolean write, long time) {
        SafLegacyGrants.Grant g = SafLegacyGrants.fromPersisted(uri, read, write, time);
        assertNotNull("fromPersisted 不应为有效 URI 返回 null: " + uri, g);
        return g;
    }

    private static List<String> uris(List<SafLegacyGrants.Grant> grants) {
        List<String> out = new ArrayList<>();
        for (SafLegacyGrants.Grant g : grants) {
            out.add(g.uri);
        }
        return out;
    }

    // ==================== 解析：Android/data、Android/obb ====================

    @Test
    public void parse_primaryAndroidData_isTierZeroAndReadablePath() {
        SafLegacyGrants.TreeInfo info = SafLegacyGrants.parse(ext("primary%3AAndroid%2Fdata"));

        assertTrue(info.contentUri);
        assertTrue(info.treeUri);
        assertTrue(info.externalStorage);
        assertEquals("com.android.externalstorage.documents", info.authority);
        assertEquals("primary:Android/data", info.docId);
        assertEquals("primary", info.volumeId);
        assertEquals("Android/data", info.relativePath);
        assertEquals("/storage/emulated/0/Android/data", info.displayPath);
        assertEquals("系统外部存储（ExternalStorageProvider）", info.providerLabel);
        assertTrue(info.androidDataOrObb);
        assertTrue(info.isAndroidData());
        assertFalse(info.isAndroidObb());
        assertEquals(SafLegacyGrants.KIND_ANDROID_DATA, info.androidKind);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, info.tier);
        assertTrue(info.eligible);
    }

    @Test
    public void parse_zeroWidthEncodedOrRaw_strippedBeforeJudgingAndDisplay() {
        // 零宽字符被百分号编码（DocumentsUI 实际保存的形态）
        SafLegacyGrants.TreeInfo encoded = SafLegacyGrants.parse(ext("primary%3AAndroid%2F%E2%80%8Bdata"));
        // 零宽字符原样出现在 URI 里
        SafLegacyGrants.TreeInfo raw = SafLegacyGrants.parse(EXT_TREE + "primary%3AAndroid%2F\u200Bdata");
        // 零宽字符插在 Android 和 data 之间且没有斜杠：剥离后会粘成 Androiddata，需要恢复目录名
        SafLegacyGrants.TreeInfo noSlash = SafLegacyGrants.parse(ext("primary%3AAndroid%E2%80%8Bdata"));
        // 零宽字符插在 Android 与斜杠之间
        SafLegacyGrants.TreeInfo beforeSlash = SafLegacyGrants.parse(ext("primary%3AAndroid%E2%80%8B%2Fdata"));

        for (SafLegacyGrants.TreeInfo info : Arrays.asList(encoded, raw, noSlash, beforeSlash)) {
            assertEquals("primary:Android/data", info.docId);
            assertEquals("/storage/emulated/0/Android/data", info.displayPath);
            assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, info.tier);
            assertTrue(info.eligible);
            assertTrue(info.isAndroidData());
            assertFalse("docId 不应残留零宽字符", info.docId.indexOf('\u200B') >= 0);
            assertFalse("显示路径不应残留零宽字符", info.displayPath.indexOf('\u200B') >= 0);
        }
    }

    @Test
    public void parse_androidDataSubdirAndObb_stillTierZero() {
        SafLegacyGrants.TreeInfo dataSub = SafLegacyGrants.parse(
                ext("primary%3AAndroid%2Fdata%2Fcom.tencent.mm"));
        assertEquals("primary:Android/data/com.tencent.mm", dataSub.docId);
        assertEquals("Android/data/com.tencent.mm", dataSub.relativePath);
        assertEquals("/storage/emulated/0/Android/data/com.tencent.mm", dataSub.displayPath);
        assertTrue(dataSub.androidDataOrObb);
        assertTrue(dataSub.isAndroidData());
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, dataSub.tier);
        assertTrue(dataSub.eligible);

        SafLegacyGrants.TreeInfo obbRoot = SafLegacyGrants.parse(ext("primary%3AAndroid%2Fobb"));
        assertEquals("Android/obb", obbRoot.relativePath);
        assertEquals("/storage/emulated/0/Android/obb", obbRoot.displayPath);
        assertTrue(obbRoot.isAndroidObb());
        assertFalse(obbRoot.isAndroidData());
        assertEquals(SafLegacyGrants.KIND_ANDROID_OBB, obbRoot.androidKind);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, obbRoot.tier);

        SafLegacyGrants.TreeInfo obbSub = SafLegacyGrants.parse(
                ext("primary%3AAndroid%2Fobb%2Fcom.example.game"));
        assertEquals("Android/obb/com.example.game", obbSub.relativePath);
        assertEquals("/storage/emulated/0/Android/obb/com.example.game", obbSub.displayPath);
        assertTrue(obbSub.isAndroidObb());
        assertTrue(obbSub.androidDataOrObb);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, obbSub.tier);
        assertTrue(obbSub.eligible);
    }

    @Test
    public void parse_zeroWidthInsideSubdir_isStrippedAndStillTierZero() {
        SafLegacyGrants.TreeInfo info = SafLegacyGrants.parse(
                ext("primary%3AAndroid%2F%E2%80%8Bdata%2F%E2%80%8Bcom.example%2F%E2%80%8Bcache"));
        assertEquals("primary:Android/data/com.example/cache", info.docId);
        assertEquals("/storage/emulated/0/Android/data/com.example/cache", info.displayPath);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, info.tier);
        assertTrue(info.eligible);
    }

    @Test
    public void parse_sdCardVolume_mapsToStorageVolumeId() {
        SafLegacyGrants.TreeInfo info = SafLegacyGrants.parse(ext("ABCD-1234%3AAndroid%2Fdata"));

        assertEquals("ABCD-1234:Android/data", info.docId);
        assertEquals("ABCD-1234", info.volumeId);
        assertEquals("/storage/ABCD-1234/Android/data", info.displayPath);
        assertTrue(info.externalStorage);
        assertTrue(info.isAndroidData());
        assertTrue(info.androidDataOrObb);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, info.tier);
        assertTrue(info.eligible);
    }

    @Test
    public void parse_homeVolume_isNotAndroidDataPriority() {
        SafLegacyGrants.TreeInfo data = SafLegacyGrants.parse(ext("home%3AAndroid%2Fdata"));
        assertTrue(data.externalStorage);
        assertEquals("home", data.volumeId);
        assertEquals("home:Android/data", data.docId);
        assertEquals("/storage/emulated/0/Documents/Android/data", data.displayPath);
        assertFalse("home 卷下的 Android/data 不是系统限制的那个 Android/data", data.androidDataOrObb);
        assertEquals(SafLegacyGrants.KIND_OTHER, data.androidKind);
        assertEquals(SafLegacyGrants.TIER_EXTERNAL_STORAGE, data.tier);
        assertTrue(data.eligible);

        SafLegacyGrants.TreeInfo root = SafLegacyGrants.parse(ext("home%3A"));
        assertEquals("home:", root.docId);
        assertEquals("", root.relativePath);
        assertEquals("/storage/emulated/0/Documents", root.displayPath);
        assertEquals(SafLegacyGrants.TIER_EXTERNAL_STORAGE, root.tier);
        assertTrue(root.eligible);
    }

    @Test
    public void parse_otherExternalStorageTrees_areTierOne() {
        SafLegacyGrants.TreeInfo primaryRoot = SafLegacyGrants.parse(ext("primary%3A"));
        assertEquals("primary:", primaryRoot.docId);
        assertEquals("", primaryRoot.relativePath);
        assertEquals("/storage/emulated/0", primaryRoot.displayPath);
        assertEquals(SafLegacyGrants.TIER_EXTERNAL_STORAGE, primaryRoot.tier);
        assertTrue(primaryRoot.eligible);
        assertFalse(primaryRoot.androidDataOrObb);

        SafLegacyGrants.TreeInfo docs = SafLegacyGrants.parse(ext("primary%3ADocuments%2Fnotes"));
        assertEquals("Documents/notes", docs.relativePath);
        assertEquals("/storage/emulated/0/Documents/notes", docs.displayPath);
        assertEquals(SafLegacyGrants.TIER_EXTERNAL_STORAGE, docs.tier);
        assertTrue(docs.eligible);

        SafLegacyGrants.TreeInfo sdRoot = SafLegacyGrants.parse(ext("ABCD-1234%3A"));
        assertEquals("/storage/ABCD-1234", sdRoot.displayPath);
        assertEquals(SafLegacyGrants.TIER_EXTERNAL_STORAGE, sdRoot.tier);
        assertTrue(sdRoot.eligible);
    }

    @Test
    public void parse_androidLookalikeDirs_areNotAndroidData() {
        for (String docId : new String[]{
                "primary%3AAndroid%2Fdatabase",
                "primary%3AAndroid%2Fdata2",
                "primary%3AAndroid%2Fdata-backup",
                "primary%3AAndroid%2Fdata_old",
                "primary%3AMyAndroid%2Fdata",
                "primary%3AAndroid%2Fdat",
        }) {
            SafLegacyGrants.TreeInfo info = SafLegacyGrants.parse(ext(docId));
            assertFalse("不应误判为 Android/data: " + docId, info.androidDataOrObb);
            assertFalse("不应误判为 Android/data: " + docId, info.isAndroidData());
            assertEquals("应作为普通 externalstorage 树: " + docId,
                    SafLegacyGrants.TIER_EXTERNAL_STORAGE, info.tier);
            assertTrue(info.eligible);
        }
    }

    @Test
    public void parse_androidDataWithDuplicateOrEncodedSlashes_normalizes() {
        SafLegacyGrants.TreeInfo trailing = SafLegacyGrants.parse(ext("primary%3AAndroid%2Fdata%2F"));
        assertEquals("primary:Android/data", trailing.docId);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, trailing.tier);

        SafLegacyGrants.TreeInfo extraSlash = SafLegacyGrants.parse(ext("primary%3A%2FAndroid%2Fdata"));
        assertEquals("primary:/Android/data", extraSlash.docId);
        assertEquals("Android/data", extraSlash.relativePath);
        assertEquals("/storage/emulated/0/Android/data", extraSlash.displayPath);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, extraSlash.tier);
        assertTrue(extraSlash.eligible);
    }

    // ==================== 解析：非树 / 其它提供方 / 非法输入 ====================

    @Test
    public void parse_documentUri_isNotATreeGrant() {
        SafLegacyGrants.TreeInfo info = SafLegacyGrants.parse(
                "content://com.android.externalstorage.documents/document/primary%3AAndroid%2Fdata");
        assertTrue(info.contentUri);
        assertFalse("document URI 不是树授权", info.treeUri);
        assertFalse(info.eligible);
        assertEquals(SafLegacyGrants.TIER_NOT_LEGACY, info.tier);
        assertEquals("primary:Android/data", info.docId);
    }

    @Test
    public void parse_otherProviders_areNotEligibleButKeepProviderLabel() {
        SafLegacyGrants.TreeInfo downloads = SafLegacyGrants.parse(
                "content://com.android.providers.downloads.documents/tree/"
                        + "raw%3A%2Fstorage%2Femulated%2F0%2FDownload");
        assertTrue(downloads.treeUri);
        assertFalse(downloads.externalStorage);
        assertFalse(downloads.eligible);
        assertEquals(SafLegacyGrants.TIER_NOT_LEGACY, downloads.tier);
        assertEquals("下载（DownloadProvider）", downloads.providerLabel);
        assertEquals("/storage/emulated/0/Download", downloads.displayPath);

        SafLegacyGrants.TreeInfo media = SafLegacyGrants.parse(
                "content://com.android.providers.media.documents/tree/primary%3AAndroid%2Fdata");
        assertFalse(media.externalStorage);
        assertFalse(media.eligible);
        assertEquals("媒体存储（MediaProvider）", media.providerLabel);

        SafLegacyGrants.TreeInfo unknown = SafLegacyGrants.parse(
                "content://com.example.provider/tree/foo%3Abar");
        assertFalse(unknown.externalStorage);
        assertFalse(unknown.eligible);
        assertEquals("com.example.provider", unknown.providerLabel);
        assertEquals("", unknown.displayPath);
        assertEquals("foo:bar", unknown.bestLabel());
    }

    @Test
    public void parse_invalidOrBlankInputs_neverThrowAndAreIneligible() {
        for (String raw : new String[]{null, "", "   ", "not a uri",
                "https://example.com/tree/primary%3AAndroid%2Fdata",
                "content://", "content://com.android.externalstorage.documents/tree/",
                "content://com.android.externalstorage.documents/tree"}) {
            SafLegacyGrants.TreeInfo info = SafLegacyGrants.parse(raw);
            assertNotNull(info);
            assertFalse("非法/非 content URI 不应够格: " + raw, info.eligible);
            assertEquals(SafLegacyGrants.TIER_NOT_LEGACY, info.tier);
        }
        SafLegacyGrants.TreeInfo empty = SafLegacyGrants.parse(null);
        assertEquals("", empty.rawUri);
        assertFalse(empty.contentUri);
        assertEquals("", empty.displayPath);
        assertEquals(SafLegacyGrants.PROVIDER_UNKNOWN, empty.providerLabel);
        assertEquals("", empty.bestLabel());
    }

    @Test
    public void parse_treeWithDocumentSuffixQueryAndFragment_usesTreeDocId() {
        SafLegacyGrants.TreeInfo withDoc = SafLegacyGrants.parse(
                ext("primary%3AAndroid%2Fdata/document/primary%3AAndroid%2Fdata"));
        assertEquals("primary:Android/data", withDoc.docId);
        assertEquals("/storage/emulated/0/Android/data", withDoc.displayPath);
        assertTrue(withDoc.treeUri);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, withDoc.tier);
        assertTrue(withDoc.eligible);

        SafLegacyGrants.TreeInfo withQuery = SafLegacyGrants.parse(
                ext("primary%3AAndroid%2Fdata/?foo=bar#frag"));
        assertEquals("primary:Android/data", withQuery.docId);
        assertEquals("/storage/emulated/0/Android/data", withQuery.displayPath);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, withQuery.tier);
        assertTrue(withQuery.eligible);
    }

    // ==================== 纯字符串工具 ====================

    @Test
    public void percentDecode_handlesUtf8PlusMalformedAndNull() {
        assertEquals("中文 a+b/c", SafLegacyGrants.percentDecode("%E4%B8%AD%E6%96%87%20a+b%2Fc"));
        assertEquals("Android/data", SafLegacyGrants.percentDecode("Android%2Fdata"));
        assertEquals("100%", SafLegacyGrants.percentDecode("100%"));
        assertEquals("%ZZ%2", SafLegacyGrants.percentDecode("%ZZ%2"));
        assertEquals("", SafLegacyGrants.percentDecode(null));
        assertEquals("plain", SafLegacyGrants.percentDecode("plain"));

        SafLegacyGrants.TreeInfo chinese = SafLegacyGrants.parse(
                ext("primary%3AAndroid%2Fdata%2F%E4%B8%AD%E6%96%87"));
        assertEquals("primary:Android/data/中文", chinese.docId);
        assertEquals("/storage/emulated/0/Android/data/中文", chinese.displayPath);
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, chinese.tier);
    }

    @Test
    public void stripInvisible_removesZeroWidthBidiControlsAndSoftHyphen() {
        assertEquals("ABCDE", SafLegacyGrants.stripInvisible("A\u200BB\u200C\u200DC\uFEFFD\u00ADE"));
        assertEquals("Android/data", SafLegacyGrants.stripInvisible("And\u200Broid/\u200Bdata"));
        assertEquals("abc", SafLegacyGrants.stripInvisible("a\u0000b\u0007c"));
        assertEquals("abc", SafLegacyGrants.stripInvisible("a\nb\tc"));
        assertEquals("正常文字", SafLegacyGrants.stripInvisible("正常文字"));
        assertEquals("", SafLegacyGrants.stripInvisible(null));
        assertEquals("ab", SafLegacyGrants.stripInvisible("a\u202Eb"));
    }

    @Test
    public void providerLabel_mapsKnownAndUnknown() {
        assertEquals("系统外部存储（ExternalStorageProvider）",
                SafLegacyGrants.providerLabel(SafLegacyGrants.AUTHORITY_EXTERNAL_STORAGE));
        assertEquals("下载（DownloadProvider）",
                SafLegacyGrants.providerLabel(SafLegacyGrants.AUTHORITY_DOWNLOADS));
        assertEquals("媒体存储（MediaProvider）",
                SafLegacyGrants.providerLabel(SafLegacyGrants.AUTHORITY_MEDIA));
        assertEquals("Google Drive",
                SafLegacyGrants.providerLabel(SafLegacyGrants.AUTHORITY_GOOGLE_DRIVE));
        assertEquals("com.example.Provider", SafLegacyGrants.providerLabel("com.example.Provider"));
        assertEquals(SafLegacyGrants.PROVIDER_UNKNOWN, SafLegacyGrants.providerLabel(null));
        assertEquals(SafLegacyGrants.PROVIDER_UNKNOWN, SafLegacyGrants.providerLabel("  "));
    }

    // ==================== Grant 与权限标志 ====================

    @Test
    public void fromPersisted_buildsGrantAndPermissionLabels() {
        String uri = ext("primary%3AAndroid%2Fdata");
        SafLegacyGrants.Grant rw = grant("  " + uri + "  ", true, true, 1234L);
        assertEquals(uri, rw.uri);
        assertTrue(rw.read);
        assertTrue(rw.write);
        assertTrue(rw.isEligible());
        assertFalse(rw.isReadOnly());
        assertEquals("可读写", rw.permissionLabel());
        assertEquals("/storage/emulated/0/Android/data", rw.displayPath());
        assertEquals("系统外部存储（ExternalStorageProvider）", rw.providerLabel());
        assertEquals(1234L, rw.persistedTime);

        SafLegacyGrants.Grant ro = grant(uri, true, false, 10L);
        assertTrue(ro.isReadOnly());
        assertFalse(ro.write);
        assertEquals("只读", ro.permissionLabel());

        SafLegacyGrants.Grant wo = grant(uri, false, true, 10L);
        assertFalse(wo.isReadOnly());
        assertEquals("仅写（不可读）", wo.permissionLabel());

        SafLegacyGrants.Grant none = grant(uri, false, false, 10L);
        assertEquals("无读写权限", none.permissionLabel());

        assertEquals("可读写", SafLegacyGrants.permissionLabel(true, true));
        assertEquals("只读", SafLegacyGrants.permissionLabel(true, false));
        assertEquals("仅写（不可读）", SafLegacyGrants.permissionLabel(false, true));
        assertEquals("无读写权限", SafLegacyGrants.permissionLabel(false, false));

        assertNull(SafLegacyGrants.fromPersisted(null, true, true, 1L));
        assertNull(SafLegacyGrants.fromPersisted("   ", true, true, 1L));
    }

    @Test
    public void legacyGrants_nullSafeAndFiltersOutIneligible() {
        assertTrue(SafLegacyGrants.legacyGrants(null).isEmpty());
        assertTrue(SafLegacyGrants.legacyGrants(Collections.<SafLegacyGrants.Grant>emptyList()).isEmpty());

        List<SafLegacyGrants.Grant> raw = new ArrayList<>();
        raw.add(null);
        raw.add(SafLegacyGrants.fromPersisted(" ", true, true, 1L));
        raw.add(grant("content://com.android.externalstorage.documents/document/"
                + "primary%3AAndroid%2Fdata", true, true, 9L));
        raw.add(grant("content://com.android.providers.downloads.documents/tree/"
                + "raw%3A%2Fstorage%2Femulated%2F0%2FDownload", true, true, 9L));
        raw.add(grant("content://com.android.providers.media.documents/tree/"
                + "primary%3AAndroid%2Fdata", true, true, 9L));
        raw.add(grant(ext("primary%3ADocuments"), true, true, 20L));
        raw.add(grant(ext("primary%3AAndroid%2Fdata"), true, false, 10L));

        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals(2, out.size());
        assertEquals(Arrays.asList(
                ext("primary%3AAndroid%2Fdata"),
                ext("primary%3ADocuments")), uris(out));
        assertEquals(SafLegacyGrants.TIER_ANDROID_DATA, out.get(0).tree.tier);
        assertEquals(SafLegacyGrants.TIER_EXTERNAL_STORAGE, out.get(1).tree.tier);
    }

    @Test
    public void legacyGrants_mergesSameUriAndOrsReadWriteFlags() {
        String uri = ext("primary%3AAndroid%2Fdata");
        List<SafLegacyGrants.Grant> raw = Arrays.asList(
                grant(uri, true, false, 100L),
                grant(uri, false, true, 200L));

        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals(1, out.size());
        SafLegacyGrants.Grant g = out.get(0);
        assertEquals(uri, g.uri);
        assertTrue("相同 URI 的读权限应合并", g.read);
        assertTrue("相同 URI 的写权限应合并", g.write);
        assertEquals(200L, g.persistedTime);
        assertEquals("可读写", g.permissionLabel());
    }

    @Test
    public void legacyGrants_samePathDifferentUris_prefersReadWriteRegardlessOfOrder() {
        String roUri = ext("primary%3AAndroid%2Fdata");
        String rwUri = ext("primary%3AAndroid%2Fdata/document/primary%3AAndroid%2Fdata");
        String upperUri = ext("primary%3Aandroid%2Fdata");

        // 读写在中间
        List<SafLegacyGrants.Grant> raw = Arrays.asList(
                grant(roUri, true, false, 300L),
                grant(rwUri, true, true, 100L),
                grant(upperUri, true, false, 400L));
        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals("同一路径只保留一条", 1, out.size());
        assertEquals(rwUri, out.get(0).uri);
        assertTrue(out.get(0).read);
        assertTrue(out.get(0).write);
        assertEquals("可读写", out.get(0).permissionLabel());

        // 顺序反过来结果相同
        Collections.reverse(raw);
        List<SafLegacyGrants.Grant> reversed = SafLegacyGrants.legacyGrants(raw);
        assertEquals(1, reversed.size());
        assertEquals(rwUri, reversed.get(0).uri);
        assertTrue(reversed.get(0).write);
    }

    @Test
    public void legacyGrants_samePath_readOnlyBeatsWriteOnly() {
        // 只读可浏览；仅写不可浏览。同路径去重时只读（权限分 2）优先于仅写（权限分 1）。
        List<SafLegacyGrants.Grant> raw = Arrays.asList(
                grant(ext("primary%3AAndroid%2Fdata"), false, true, 900L),
                grant(ext("primary%3AAndroid%2Fdata/document/primary%3AAndroid%2Fdata"), true, false, 100L));
        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals(1, out.size());
        assertTrue(out.get(0).read);
        assertFalse(out.get(0).write);
        assertEquals("只读", out.get(0).permissionLabel());
    }

    @Test
    public void legacyGrants_samePathRawUnencodedSlash_isDeduped() {
        // "primary%3AAndroid/data" 与 "primary%3AAndroid%2Fdata" 解码后是同一个路径。
        List<SafLegacyGrants.Grant> raw = Arrays.asList(
                grant(EXT_TREE + "primary%3AAndroid/data", true, true, 10L),
                grant(ext("primary%3AAndroid%2Fdata"), true, false, 999L));
        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals(1, out.size());
        assertTrue(out.get(0).write);
        assertEquals(EXT_TREE + "primary%3AAndroid/data", out.get(0).uri);
    }

    // ==================== 排序 ====================

    @Test
    public void legacyGrants_sortsByTierKindPermissionThenTime() {
        String docs = ext("primary%3ADocuments");                    // tier 1, 可读写, 500
        String obbRo = ext("primary%3AAndroid%2Fobb");               // tier 0 obb, 只读, 400
        String dataRo = ext("primary%3AAndroid%2Fdata");             // tier 0 data, 只读, 600
        String dataRw = ext("primary%3AAndroid%2Fdata%2Fcom.a");     // tier 0 data, 可读写, 100
        String sdDataRw = ext("ABCD-1234%3AAndroid%2Fdata");         // tier 0 data, 可读写, 200
        String sdObbRw = ext("ABCD-1234%3AAndroid%2Fobb");           // tier 0 obb, 可读写, 700

        List<SafLegacyGrants.Grant> raw = Arrays.asList(
                grant(docs, true, true, 500L),
                grant(obbRo, true, false, 400L),
                grant(dataRo, true, false, 600L),
                grant(dataRw, true, true, 100L),
                grant(sdDataRw, true, true, 200L),
                grant(sdObbRw, true, true, 700L));

        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals(Arrays.asList(sdDataRw, dataRw, dataRo, sdObbRw, obbRo, docs), uris(out));

        // 可读写的新 SD 卡 Android/data 排在只读的内部存储 Android/data 之前（同 tier 同 kind 按权限优先）。
        int indexSdData = uris(out).indexOf(sdDataRw);
        int indexDataRo = uris(out).indexOf(dataRo);
        assertTrue(indexSdData < indexDataRo);
        // 所有 Android/data、Android/obb 都排在普通 externalstorage 树之前。
        assertEquals(docs, out.get(out.size() - 1).uri);
        assertTrue(out.get(0).tree.isAndroidData());
        assertTrue(out.get(3).tree.isAndroidObb());
    }

    @Test
    public void legacyGrants_tieBreaksByNewerTimeThenAlphabeticalPath() {
        String a = ext("primary%3AAndroid%2Fdata%2Fa");
        String b = ext("primary%3AAndroid%2Fdata%2Fb");
        String c = ext("primary%3AAndroid%2Fdata%2Fc");
        String d = ext("primary%3AAndroid%2Fdata%2Fd");
        List<SafLegacyGrants.Grant> raw = Arrays.asList(
                grant(a, true, true, 300L),
                grant(b, true, true, 300L),
                grant(c, true, true, 500L),
                grant(d, true, true, 300L));

        List<SafLegacyGrants.Grant> out = SafLegacyGrants.legacyGrants(raw);
        assertEquals(Arrays.asList(c, a, b, d), uris(out));
    }

    @Test
    public void legacyGrants_areOrderIndependent() {
        List<SafLegacyGrants.Grant> raw = new ArrayList<>(Arrays.asList(
                grant(ext("primary%3ADocuments"), true, false, 50L),
                grant(ext("ABCD-1234%3AAndroid%2Fdata"), true, true, 10L),
                grant(ext("primary%3AAndroid%2Fdata"), true, true, 99L),
                grant(ext("primary%3AAndroid%2Fobb%2Fcom.x"), true, false, 20L)));
        List<String> expected = uris(SafLegacyGrants.legacyGrants(raw));

        for (int round = 0; round < 3; round++) {
            Collections.shuffle(raw, new java.util.Random(42 + round));
            assertEquals(expected, uris(SafLegacyGrants.legacyGrants(raw)));
        }
    }
}
