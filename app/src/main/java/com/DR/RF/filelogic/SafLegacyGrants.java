package com.DR.RF.filelogic;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 「旧授权」纯 Java 解析 / 排序辅助（不依赖 android.*，可在 JVM 单测里直接运行）。
 *
 * <p>背景：WhaleShell 的「零宽字符 β」通过 ACTION_OPEN_DOCUMENT_TREE 申请 Android/data 的
 * SAF 树授权。部分系统即使后来不允许再选择 Android/data，仍会把 WhaleShell 以前成功申请、
 * 且没有被撤销的持久化树授权保留在系统里（{@code ContentResolver.getPersistedUriPermissions()}）。
 * 本类负责把这些 content:// 树 URI 解析成人能看懂的路径，并判断它们是否够格作为「旧授权」。</p>
 *
 * <p><b>能力边界（诚实说明）</b>：旧授权只可能是 <b>WhaleShell 自己</b>以前成功申请、且系统仍为其
 * 保留的授权。本类不读取、也无法读取 MT 管理器等其他 App 的授权；授权被撤销、应用被卸载或清除
 * 数据后无法恢复；旧授权可能只有只读权限，此时只能浏览/查看，不能写入。</p>
 *
 * <p>这里只做字符串解析、去重、排序，不访问 Android API、不访问文件系统。真正调用
 * {@code getPersistedUriPermissions()} 与 {@code DocumentFile.fromTreeUri()} 的收集/探测逻辑在
 * {@code SafBrowserActivity} 里。</p>
 */
public final class SafLegacyGrants {

    private SafLegacyGrants() {
    }

    /** 系统外部存储（DocumentsUI 里选择内部存储/SD 卡时使用的 provider）。 */
    public static final String AUTHORITY_EXTERNAL_STORAGE = "com.android.externalstorage.documents";
    public static final String AUTHORITY_DOWNLOADS = "com.android.providers.downloads.documents";
    public static final String AUTHORITY_MEDIA = "com.android.providers.media.documents";
    public static final String AUTHORITY_GOOGLE_DRIVE = "com.google.android.apps.docs.storage";

    /** 优先级 0：externalstorage 卷上的 Android/data 或 Android/obb（含子目录）。 */
    public static final int TIER_ANDROID_DATA = 0;
    /** 优先级 1：其它 externalstorage 树（如内部存储根目录、Documents、SD 卡其它目录）。 */
    public static final int TIER_EXTERNAL_STORAGE = 1;
    /** 不参与旧授权回退：非树 URI、非 externalstorage 提供方、无法解析等。 */
    public static final int TIER_NOT_LEGACY = 2;

    public static final int KIND_OTHER = 0;
    public static final int KIND_ANDROID_DATA = 1;
    public static final int KIND_ANDROID_OBB = 2;

    public static final String PROVIDER_UNKNOWN = "未知提供方";

    /**
     * 解析后的树 URI 信息（不可变）。
     *
     * <p>{@link #displayPath} 是给人看的可读路径：externalstorage 的 primary 卷映射为
     * /storage/emulated/0，home 卷映射为 /storage/emulated/0/Documents，其它卷映射为
     * /storage/&lt;卷 ID&gt;；下载 provider 的 raw: 路径尽量显示原始路径；其余无法可靠还原时为空串。
     * 所有字段都不会包含零宽字符。</p>
     */
    public static final class TreeInfo {
        /** 原始 URI（trim 后）；非法输入时保留原样。 */
        public final String rawUri;
        /** 小写 authority；没有则为空串。 */
        public final String authority;
        /** 百分号解码并剥离零宽/控制字符后的文档 ID（如 primary:Android/data）；没有则为空串。 */
        public final String docId;
        /** 卷 ID（primary / home / ABCD-1234 / raw 等）；没有则为空串。 */
        public final String volumeId;
        /** 卷内相对路径（如 Android/data/com.example）；卷根为空串。 */
        public final String relativePath;
        /** 可读的绝对路径（推测）；无法还原时为空串。 */
        public final String displayPath;
        /** 提供方显示标签。 */
        public final String providerLabel;
        /** 是否为 content:// URI。 */
        public final boolean contentUri;
        /** 是否带 /tree/ 段（真正可用于 DocumentFile.fromTreeUri 的树 URI）。 */
        public final boolean treeUri;
        /** 是否来自系统外部存储 provider（com.android.externalstorage.documents）。 */
        public final boolean externalStorage;
        /** 是否 externalstorage 卷上的 Android/data 或 Android/obb（含子目录，不含 home 卷）。 */
        public final boolean androidDataOrObb;
        /** Android/data、Android/obb 或其它，见 KIND_* 常量。 */
        public final int androidKind;
        /** 优先级，见 TIER_* 常量。 */
        public final int tier;
        /** 是否够格作为「旧授权」参与回退（tier 为 0 或 1）。 */
        public final boolean eligible;

        private TreeInfo(String rawUri, String authority, String docId, String volumeId,
                         String relativePath, String displayPath, String providerLabel,
                         boolean contentUri, boolean treeUri, boolean externalStorage,
                         int androidKind, int tier) {
            this.rawUri = rawUri;
            this.authority = authority;
            this.docId = docId;
            this.volumeId = volumeId;
            this.relativePath = relativePath;
            this.displayPath = displayPath;
            this.providerLabel = providerLabel;
            this.contentUri = contentUri;
            this.treeUri = treeUri;
            this.externalStorage = externalStorage;
            this.androidKind = androidKind;
            this.androidDataOrObb = androidKind == KIND_ANDROID_DATA || androidKind == KIND_ANDROID_OBB;
            this.tier = tier;
            this.eligible = tier == TIER_ANDROID_DATA || tier == TIER_EXTERNAL_STORAGE;
        }

        public boolean isAndroidData() {
            return androidKind == KIND_ANDROID_DATA;
        }

        public boolean isAndroidObb() {
            return androidKind == KIND_ANDROID_OBB;
        }

        /** 列表/提示里优先使用的路径：可读路径优先，否则退回清理过的原始 URI 或文档 ID。 */
        public String bestLabel() {
            if (!displayPath.isEmpty()) {
                return displayPath;
            }
            if (!docId.isEmpty()) {
                return docId;
            }
            return rawUri;
        }

        @Override
        public String toString() {
            return "TreeInfo{" + rawUri + " -> " + displayPath + ", docId=" + docId
                    + ", tier=" + tier + '}';
        }
    }

    /**
     * 一条持久化授权（纯数据）：URI + 解析结果 + 系统给出的读写标志 + 持久化时间。
     * 读写权限以系统 {@code UriPermission.isReadPermission()/isWritePermission()} 为准。
     */
    public static final class Grant {
        /** 原始 URI（trim 后）。 */
        public final String uri;
        /** URI 解析结果。 */
        public final TreeInfo tree;
        /** 系统是否给了读权限。 */
        public final boolean read;
        /** 系统是否给了写权限。 */
        public final boolean write;
        /** 系统持久化时间（毫秒）；未知时 <= 0。仅用于排序/展示。 */
        public final long persistedTime;

        private Grant(String uri, TreeInfo tree, boolean read, boolean write, long persistedTime) {
            this.uri = uri;
            this.tree = tree;
            this.read = read;
            this.write = write;
            this.persistedTime = persistedTime;
        }

        public boolean isEligible() {
            return tree != null && tree.eligible;
        }

        /** 只读 = 有读权限且没有写权限。 */
        public boolean isReadOnly() {
            return read && !write;
        }

        public String permissionLabel() {
            return SafLegacyGrants.permissionLabel(read, write);
        }

        public String displayPath() {
            return tree == null ? "" : tree.displayPath;
        }

        public String providerLabel() {
            return tree == null ? PROVIDER_UNKNOWN : tree.providerLabel;
        }

        @Override
        public String toString() {
            return uri + " [" + permissionLabel() + ", tier=" + (tree == null ? -1 : tree.tier) + ']';
        }
    }

    /**
     * 解析任意 URI 字符串。永不返回 null；非法或空输入返回一个 eligible=false 的空结果。
     * 不依赖 android.net.Uri，所有百分号解码 / 零宽字符剥离都在这里完成。
     */
    public static TreeInfo parse(String uriString) {
        String raw = uriString == null ? "" : uriString.trim();
        if (raw.isEmpty()) {
            return new TreeInfo(raw, "", "", "", "", "", PROVIDER_UNKNOWN,
                    false, false, false, KIND_OTHER, TIER_NOT_LEGACY);
        }
        boolean contentUri = raw.regionMatches(true, 0, "content://", 0, 10);
        if (!contentUri) {
            return new TreeInfo(raw, "", "", "", "", "", PROVIDER_UNKNOWN,
                    false, false, false, KIND_OTHER, TIER_NOT_LEGACY);
        }

        int authStart = 10;
        int authEnd = raw.length();
        for (int i = authStart; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                authEnd = i;
                break;
            }
        }
        String authority = raw.substring(authStart, authEnd).toLowerCase(Locale.ROOT);

        String path = authEnd < raw.length() ? raw.substring(authEnd) : "";
        int cut = path.length();
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '?' || c == '#') {
                cut = i;
                break;
            }
        }
        if (cut < path.length()) {
            path = path.substring(0, cut);
        }

        boolean treeUri = false;
        String rawDocId = "";
        int treeIdx = path.indexOf("/tree/");
        if (treeIdx >= 0) {
            treeUri = true;
            rawDocId = path.substring(treeIdx + "/tree/".length());
            // 形如 /tree/<docId>/document/<docId>：只取树部分的文档 ID。
            int docIdx = rawDocId.indexOf("/document/");
            if (docIdx >= 0) {
                rawDocId = rawDocId.substring(0, docIdx);
            }
        } else {
            // 普通 document URI：只解析 docId 供展示，不算树授权。
            int docIdx = path.indexOf("/document/");
            if (docIdx >= 0) {
                rawDocId = path.substring(docIdx + "/document/".length());
            }
        }

        String docId = normalizeDocumentId(stripInvisible(percentDecode(rawDocId)));

        int colon = docId.indexOf(':');
        String volume;
        String relRaw;
        if (colon >= 0) {
            volume = docId.substring(0, colon).trim();
            relRaw = docId.substring(colon + 1);
        } else {
            volume = docId.trim();
            relRaw = "";
        }
        String rel = trimSlashes(relRaw);
        // 个别系统/工具会只留下 Android<零宽>data（零宽替换了斜杠）；剥离零宽字符后
        // 会粘成 Androiddata / Androidobb，这里恢复成标准目录名再判断。
        String repairedRel = repairMergedAndroidDir(rel);
        if (!repairedRel.equals(rel)) {
            rel = repairedRel;
            // 同步修正对外暴露的 docId，避免显示/去重时还带着粘在一起的 Androiddata。
            docId = colon >= 0 ? volume + ":" + rel : rel;
        }

        boolean externalStorage = AUTHORITY_EXTERNAL_STORAGE.equals(authority);
        boolean homeVolume = "home".equalsIgnoreCase(volume);
        String lowerRel = rel.toLowerCase(Locale.ROOT);
        int androidKind = KIND_OTHER;
        // home 卷下的 Android/data 实际位于 Documents/Android/data，不是系统限制的那个
        // Android/data，因此不按 Android/data 优先，只算普通 externalstorage 树。
        if (externalStorage && !homeVolume) {
            if (lowerRel.equals("android/data") || lowerRel.startsWith("android/data/")) {
                androidKind = KIND_ANDROID_DATA;
            } else if (lowerRel.equals("android/obb") || lowerRel.startsWith("android/obb/")) {
                androidKind = KIND_ANDROID_OBB;
            }
        }

        String displayPath = "";
        if (externalStorage) {
            String volumePath = "";
            if ("primary".equalsIgnoreCase(volume)) {
                volumePath = "/storage/emulated/0";
            } else if ("home".equalsIgnoreCase(volume)) {
                volumePath = "/storage/emulated/0/Documents";
            } else if (!volume.isEmpty()) {
                volumePath = "/storage/" + volume;
            }
            if (!volumePath.isEmpty()) {
                displayPath = rel.isEmpty() ? volumePath : volumePath + "/" + rel;
            }
        } else if ("raw".equalsIgnoreCase(volume) && !rel.isEmpty()) {
            // DownloadProvider 的树文档 ID 常见为 raw:/storage/emulated/0/Download。
            displayPath = "/" + rel;
        }

        int tier = TIER_NOT_LEGACY;
        if (treeUri && externalStorage && !docId.isEmpty()) {
            tier = (androidKind == KIND_ANDROID_DATA || androidKind == KIND_ANDROID_OBB)
                    ? TIER_ANDROID_DATA : TIER_EXTERNAL_STORAGE;
        }

        return new TreeInfo(raw, authority, docId, volume, rel, displayPath,
                providerLabel(authority), true, treeUri, externalStorage, androidKind, tier);
    }

    /**
     * 由系统持久化授权构造 Grant。uri 为空白时返回 null；不判断是否够格（由 {@link #legacyGrants}
     * 统一过滤），以便调用方还能用它在全部持久授权里匹配读写标志。
     */
    public static Grant fromPersisted(String uri, boolean read, boolean write, long persistedTime) {
        if (uri == null || uri.trim().isEmpty()) {
            return null;
        }
        String trimmed = uri.trim();
        return new Grant(trimmed, parse(trimmed), read, write, persistedTime);
    }

    /** 权限文字：可读写 / 只读 / 仅写（不可读） / 无读写权限。 */
    public static String permissionLabel(boolean read, boolean write) {
        if (read && write) {
            return "可读写";
        }
        if (read) {
            return "只读";
        }
        if (write) {
            return "仅写（不可读）";
        }
        return "无读写权限";
    }

    /** 提供方显示标签；未知时返回 authority 本身或「未知提供方」。 */
    public static String providerLabel(String authority) {
        if (authority == null || authority.trim().isEmpty()) {
            return PROVIDER_UNKNOWN;
        }
        String a = authority.trim().toLowerCase(Locale.ROOT);
        if (AUTHORITY_EXTERNAL_STORAGE.equals(a)) {
            return "系统外部存储（ExternalStorageProvider）";
        }
        if (AUTHORITY_DOWNLOADS.equals(a)) {
            return "下载（DownloadProvider）";
        }
        if (AUTHORITY_MEDIA.equals(a)) {
            return "媒体存储（MediaProvider）";
        }
        if (AUTHORITY_GOOGLE_DRIVE.equals(a)) {
            return "Google Drive";
        }
        return authority.trim();
    }

    /**
     * 过滤 + 去重 + 排序：
     * <ol>
     *   <li>只留下合法且够格的 externalstorage 树（tier 0/1）；Document URI、非 externalstorage
     *       提供方的树、空白 URI 一律丢弃；</li>
     *   <li>相同 URI：合并读写标志（有写即写、有读即读），持久化时间取较新；</li>
     *   <li>同一路径（authority + 文档 ID，忽略大小写）：只保留一条，权限高者优先
     *       （可读写 &gt; 只读 &gt; 仅写 &gt; 无权限；同分取持久化时间新、URI 字典序小）；</li>
     *   <li>排序：先按 tier（Android/data、Android/obb → 其它 externalstorage），同 tier 内
     *       Android/data 在 Android/obb 前，再按权限高→低、持久化时间新→旧、路径、URI。</li>
     * </ol>
     */
    public static List<Grant> legacyGrants(List<Grant> raw) {
        List<Grant> result = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }

        // 1) 相同 URI 合并。
        Map<String, Grant> byUri = new LinkedHashMap<>();
        for (Grant g : raw) {
            if (g == null || g.tree == null || !g.tree.eligible || g.uri == null) {
                continue;
            }
            String key = g.uri.trim();
            if (key.isEmpty()) {
                continue;
            }
            Grant old = byUri.get(key);
            if (old == null) {
                byUri.put(key, g);
            } else {
                byUri.put(key, new Grant(key, g.tree, old.read || g.read, old.write || g.write,
                        Math.max(old.persistedTime, g.persistedTime)));
            }
        }

        // 2) 相同路径只留权限最好的一条（读写优先）。
        Map<String, Grant> byPath = new LinkedHashMap<>();
        for (Grant g : byUri.values()) {
            String key = g.tree.authority + "|" + g.tree.docId.toLowerCase(Locale.ROOT);
            Grant old = byPath.get(key);
            if (old == null || prefer(g, old)) {
                byPath.put(key, g);
            }
        }

        result.addAll(byPath.values());
        Collections.sort(result, GRANT_ORDER);
        return result;
    }

    /** 百分号解码（UTF-8）；'+' 保持为 '+'（路径里的加号不是空格）；非法 % 序列原样保留。 */
    public static String percentDecode(String text) {
        if (text == null || text.isEmpty()) {
            return text == null ? "" : text;
        }
        if (text.indexOf('%') < 0) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '%' && i + 2 < text.length()) {
                int hi = hexValue(text.charAt(i + 1));
                int lo = hexValue(text.charAt(i + 2));
                if (hi >= 0 && lo >= 0) {
                    bytes.reset();
                    while (i + 2 < text.length() && text.charAt(i) == '%') {
                        int h = hexValue(text.charAt(i + 1));
                        int l = hexValue(text.charAt(i + 2));
                        if (h < 0 || l < 0) {
                            break;
                        }
                        bytes.write((h << 4) | l);
                        i += 3;
                    }
                    sb.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    continue;
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    /**
     * 去掉零宽字符、双向控制符、软连字符以及控制字符（仅用于显示/判断，不用于真实写入路径）。
     * 主要处理 U+200B（零宽空格）以及相邻的 U+200C/U+200D/U+FEFF 等不可见字符。
     */
    public static String stripInvisible(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u200B' || c == '\u200C' || c == '\u200D' || c == '\u200E' || c == '\u200F'
                    || (c >= '\u202A' && c <= '\u202E')
                    || (c >= '\u2060' && c <= '\u2064')
                    || c == '\uFEFF' || c == '\u00AD') {
                continue;
            }
            if (c < 0x20 || c == 0x7F) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    // ==================== 内部纯函数 ====================

    private static int hexValue(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    private static String normalizeDocumentId(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastSlash = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '/') {
                if (!lastSlash && sb.length() > 0) {
                    sb.append('/');
                }
                lastSlash = true;
            } else {
                sb.append(c);
                lastSlash = false;
            }
        }
        String out = sb.toString();
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out.trim();
    }

    private static String trimSlashes(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == '/') {
            start++;
        }
        while (end > start && s.charAt(end - 1) == '/') {
            end--;
        }
        return s.substring(start, end);
    }

    /** 把零宽字符被剥离后粘在一起的 Androiddata / Androidobb 恢复为 Android/data、Android/obb。 */
    private static String repairMergedAndroidDir(String rel) {
        if (rel == null || rel.isEmpty()) {
            return "";
        }
        String lower = rel.toLowerCase(Locale.ROOT);
        if (lower.equals("androiddata") || lower.startsWith("androiddata/")) {
            return "Android/data" + rel.substring("androiddata".length());
        }
        if (lower.equals("androidobb") || lower.startsWith("androidobb/")) {
            return "Android/obb" + rel.substring("androidobb".length());
        }
        return rel;
    }

    /** 权限打分：可读写 3 > 只读 2 > 仅写 1 > 无 0。用于同路径去重与排序。 */
    private static int permissionScore(Grant g) {
        return (g.read ? 2 : 0) + (g.write ? 1 : 0);
    }

    private static boolean prefer(Grant candidate, Grant current) {
        int sc = permissionScore(candidate);
        int so = permissionScore(current);
        if (sc != so) {
            return sc > so;
        }
        if (candidate.persistedTime != current.persistedTime) {
            return candidate.persistedTime > current.persistedTime;
        }
        return candidate.uri.compareTo(current.uri) < 0;
    }

    private static int kindRank(int androidKind) {
        if (androidKind == KIND_ANDROID_DATA) {
            return 0;
        }
        if (androidKind == KIND_ANDROID_OBB) {
            return 1;
        }
        return 2;
    }

    private static final Comparator<Grant> GRANT_ORDER = new Comparator<Grant>() {
        @Override
        public int compare(Grant a, Grant b) {
            int c = Integer.compare(a.tree.tier, b.tree.tier);
            if (c != 0) {
                return c;
            }
            c = Integer.compare(kindRank(a.tree.androidKind), kindRank(b.tree.androidKind));
            if (c != 0) {
                return c;
            }
            c = Integer.compare(permissionScore(b), permissionScore(a));
            if (c != 0) {
                return c;
            }
            c = Long.compare(b.persistedTime, a.persistedTime);
            if (c != 0) {
                return c;
            }
            c = a.tree.displayPath.compareToIgnoreCase(b.tree.displayPath);
            if (c != 0) {
                return c;
            }
            return a.uri.compareTo(b.uri);
        }
    };
}
