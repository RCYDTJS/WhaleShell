package com.DR.RF.filelogic;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.os.Build;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 媒体处理核心（Whale AI「媒体处理」工具的后端实现）：
 * <ul>
 *   <li>{@link #transformImage}：图片压缩 / 缩放 / 格式转换（JPEG / PNG / WebP）；</li>
 *   <li>{@link #inspect}：读取图片、音频、视频的尺寸、时长、码率、采样率、声道与标签。</li>
 * </ul>
 *
 * <p>所有失败都通过结果对象返回中文说明，不向调用方抛异常；Android 框架级别的异常、
 * OutOfMemoryError 均在内部兜底。纯 Java 的格式 / 尺寸 / 格式化和文件名辅助在
 * {@link MediaSupport}，可在 JVM 单测中验证。</p>
 *
 * <p><b>图片处理约定：</b>保持纵横比、不放大；JPEG/WebP 质量 1–100（≤0 用 85，>100 截 100），
 * PNG 无损并忽略质量；JPEG 会把透明区域垫白底，PNG/WebP 保留 alpha；JPEG 的 EXIF 方向会被
 * 摆正（API 24+，读取失败则按原方向处理），重编码后不保留 EXIF 等元数据；HEIC/HEIF 等格式
 * 是否可解码取决于系统平台。始终先写目标目录下的临时文件，校验编码成功后才替换目标；
 * 原地覆写（source 与 target 为同一文件）需要 overwrite=true，失败不会破坏源图。</p>
 *
 * <p><b>说明：</b>这里只接受 {@link File} 路径，不处理 content:// URI，也不申请权限；
 * 调用方（WhaleTools）负责把用户路径解析成 File，并确保应用已有存储读取权限。</p>
 */
public final class MediaTools {

    private MediaTools() {
    }

    /** 单张位图的单边安全上限（与常见 Android 位图实现的上限一致）。 */
    private static final int MAX_BITMAP_SIDE = 32767;
    /** 输出位图像素上限（约 128 MB ARGB_8888），超过则拒绝并提示缩小尺寸。 */
    private static final long MAX_OUTPUT_PIXELS = 32000000L;
    /** 解码位图 + 输出位图的合计像素上限，为 Canvas、编码器和系统留出余量。 */
    private static final long MAX_WORKING_PIXELS = 48000000L;
    /** ExifInterface.ORIENTATION_NORMAL 的数值；单独定义，避免在 API < 24 的路径上引用新类常量。 */
    private static final int ORIENTATION_NORMAL = 1;

    // ==================================================================
    // 功能 A：图片压缩 / 缩放 / 格式转换
    // ==================================================================

    /** 图片处理结果（成功 / 失败都有完整字段；失败时看 message）。 */
    public static final class ImageResult {
        /** 是否处理成功；只有输出文件已写完并校验为可解码图片后才为 true。 */
        public final boolean success;
        /** 可直接展示的中文说明（失败原因或成功摘要）。 */
        public final String message;
        /** 目标文件绝对路径；target 为 null 时为 null，其余失败场景也尽量给出预期路径。 */
        public final String outputPath;
        /**
         * 按 EXIF 方向摆正后的原图像素尺寸（不是未旋转的存储尺寸）。
         * 失败且尚未读到原图时为 0。
         */
        public final int originalWidth;
        public final int originalHeight;
        /** 实际输出图片的像素尺寸（从写出的文件重新读取）；失败时为 0。 */
        public final int width;
        public final int height;
        /** 写文件前记录的源文件字节数（原地覆写也取写前值）；源无效时为 0。 */
        public final long originalBytes;
        /** 成功时为目标文件实际字节数；失败时为 0。 */
        public final long outputBytes;
        /** 规范化输出格式："jpeg" / "png" / "webp"；格式尚未确定或非法时失败为 ""。 */
        public final String format;
        /**
         * 生效质量：JPEG/WebP 为 1–100（未指定时 85）；PNG 为 100（无损，quality 被忽略）。
         * 格式尚未确定或非法时失败为 0。
         */
        public final int quality;

        private ImageResult(boolean success, String message, String outputPath,
                            int originalWidth, int originalHeight, int width, int height,
                            long originalBytes, long outputBytes, String format, int quality) {
            this.success = success;
            this.message = message == null ? "" : message;
            this.outputPath = outputPath;
            this.originalWidth = originalWidth;
            this.originalHeight = originalHeight;
            this.width = width;
            this.height = height;
            this.originalBytes = originalBytes;
            this.outputBytes = outputBytes;
            this.format = format == null ? "" : format;
            this.quality = quality;
        }

        private static ImageResult failure(String message, String outputPath, long originalBytes,
                                           int originalWidth, int originalHeight, String format, int quality) {
            return new ImageResult(false, message, outputPath, originalWidth, originalHeight,
                    0, 0, originalBytes, 0L, format, quality);
        }

        private static ImageResult success(String message, String outputPath,
                                           int originalWidth, int originalHeight, int width, int height,
                                           long originalBytes, long outputBytes, String format, int quality) {
            return new ImageResult(true, message, outputPath, originalWidth, originalHeight,
                    width, height, originalBytes, outputBytes, format, quality);
        }
    }

    /**
     * 图片压缩 / 缩放 / 格式转换。
     *
     * <p>流程：校验参数与覆盖保护 → BitmapFactory.inJustDecodeBounds 判尺寸与可解码性 →
     * （API 24+ 且为 JPEG 时）读 EXIF 方向 → 计算保持纵横比的目标尺寸（不放大） → 选 2 的幂
     * inSampleSize → 解码 → Canvas 一次完成方向变换、白底（仅 JPEG）与精确缩放 → 写同目录临时
     * 文件 → 重新读取输出尺寸校验 → 替换目标。</p>
     *
     * <p>行为要点：</p>
     * <ul>
     *   <li>format 显式支持 jpeg/jpg/png/webp（忽略大小写）；为空时按 target 扩展名推断，
     *       显式给了不支持的格式直接失败。输出扩展名不强制与格式一致（以 format 为准）。</li>
     *   <li>target 已存在且 overwrite=false → 失败且不覆盖；target 与 source 是同一文件
     *       （canonical path 比较）且 overwrite=false → 失败并提示需 overwrite=true；
     *       overwrite=true 时先写同目录临时文件，编码、校验成功后才 rename 替换（必要时先备份旧目标、
     *       失败回滚），不会用半成品覆盖源图。</li>
     *   <li>target 的父目录不存在会尝试 mkdirs；target 是目录则失败。</li>
     *   <li>maxWidth/maxHeight 是上限，≤0 表示该方向不限；两者都 ≤0 时只做格式/质量转换。
     *       原图小于限制时保持原尺寸（不放大）。</li>
     *   <li>EXIF 方向：JPEG 的 2–8 方向会摆正（API &lt; 24 或读取失败则跳过，不报错）；
     *       重编码不保留 EXIF 等元数据。</li>
     *   <li>透明：JPEG 输出先在白底上绘制，透明区域变白；PNG/WebP 保留 alpha。</li>
     *   <li>防 OOM：2 的幂 inSampleSize + 输出 / 合计像素上限预检 + 捕获 OutOfMemoryError 返回失败；
     *       超大图（任一边 &gt; 12000 等）如无法在安全内存内完成会明确提示缩小 maxWidth/maxHeight。</li>
     * </ul>
     *
     * @param source   源图片文件（普通文件；支持 jpg/jpeg/png/webp/bmp/gif 首帧，HEIC/HEIF 视平台支持）
     * @param target   目标文件（不能是已存在的目录）
     * @param format   输出格式 jpeg/jpg/png/webp；null 或空白时按 target 扩展名推断
     * @param quality  质量 1–100；JPEG/WebP ≤0 用 85、>100 截 100；PNG 忽略（结果 quality=100）
     * @param maxWidth 最大宽度（像素，≤0 不限）
     * @param maxHeight 最大高度（像素，≤0 不限）
     * @param overwrite 目标已存在 / 原地替换时是否允许覆盖
     * @return 永不抛异常的处理结果；success 为 true 时输出文件已写完并确认可解码
     */
    public static ImageResult transformImage(File source, File target, String format, int quality,
                                             int maxWidth, int maxHeight, boolean overwrite) {
        try {
            return doTransformImage(source, target, format, quality, maxWidth, maxHeight, overwrite);
        } catch (OutOfMemoryError e) {
            // 最后一道兜底：主流程内部已捕获 OOM，这里防止参数检查等极早期阶段出现 OOM
            return ImageResult.failure("内存不足：图片过大，无法完成处理。请把 maxWidth/maxHeight 调小后重试，或关闭其他应用释放内存。",
                    target == null ? null : target.getAbsolutePath(), safeLength(source), 0, 0, "", 0);
        } catch (Exception e) {
            return ImageResult.failure("无法读取源文件或写入目标文件（可能没有权限、路径无效或存储空间不足）。",
                    target == null ? null : target.getAbsolutePath(), safeLength(source), 0, 0, "", 0);
        }
    }

    private static ImageResult doTransformImage(File source, File target, String format, int quality,
                                                int maxWidth, int maxHeight, boolean overwrite) {
        if (source == null) {
            return ImageResult.failure("源图片不能为空。", target == null ? null : target.getAbsolutePath(),
                    0L, 0, 0, "", 0);
        }
        if (target == null) {
            return ImageResult.failure("目标路径不能为空。", null, 0L, 0, 0, "", 0);
        }
        final String targetPath = target.getAbsolutePath();

        if (!source.exists()) {
            return ImageResult.failure("源图片不存在：" + source.getAbsolutePath(),
                    targetPath, 0L, 0, 0, "", 0);
        }
        if (!source.isFile()) {
            return ImageResult.failure("源路径不是普通文件，无法作为图片处理：" + source.getAbsolutePath(),
                    targetPath, 0L, 0, 0, "", 0);
        }
        final long originalBytes = source.length();

        if (target.exists() && target.isDirectory()) {
            return ImageResult.failure("目标路径是一个目录，请指定完整的输出文件名：" + targetPath,
                    targetPath, originalBytes, 0, 0, "", 0);
        }
        if (target.getName().trim().isEmpty()) {
            return ImageResult.failure("目标路径缺少文件名：" + targetPath,
                    targetPath, originalBytes, 0, 0, "", 0);
        }
        if (target.exists() && !target.isFile()) {
            return ImageResult.failure("目标路径已存在但不是普通文件：" + targetPath,
                    targetPath, originalBytes, 0, 0, "", 0);
        }

        // ---- 格式与质量 ----
        final String normalized = MediaSupport.normalizeFormat(format, target.getName());
        if (normalized == null) {
            String hint;
            if (format == null || format.trim().isEmpty()) {
                hint = "无法确定输出格式：请指定 jpeg/jpg、png 或 webp，或让目标文件名以 .jpg/.jpeg/.png/.webp 结尾。";
            } else {
                hint = "不支持的输出格式「" + format.trim() + "」：仅支持 jpeg/jpg、png、webp。";
            }
            return ImageResult.failure(hint, targetPath, originalBytes, 0, 0, "", 0);
        }
        final int effectiveQuality = MediaSupport.effectiveQuality(normalized, quality);

        // ---- 覆盖保护（canonical path 比较，避免 ../、符号链接、大小写等绕过）----
        final boolean sameFile = canonicalPath(source).equals(canonicalPath(target));
        final boolean targetExisted = target.exists();
        if (targetExisted && !overwrite) {
            if (sameFile) {
                return ImageResult.failure("目标路径与源文件相同。如确需原地替换，请把 overwrite 设为 true；否则请换一个输出文件名。",
                        targetPath, originalBytes, 0, 0, normalized, effectiveQuality);
            }
            return ImageResult.failure("目标文件已存在：" + targetPath + "。如需覆盖，请把 overwrite 设为 true，或换一个输出文件名。",
                    targetPath, originalBytes, 0, 0, normalized, effectiveQuality);
        }
        if (sameFile && !overwrite) {
            return ImageResult.failure("目标路径与源文件相同。如确需原地替换，请把 overwrite 设为 true；否则请换一个输出文件名。",
                    targetPath, originalBytes, 0, 0, normalized, effectiveQuality);
        }

        // ---- 仅读边界：判尺寸 / 是否可解码，不分配整张位图 ----
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try {
            BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        } catch (OutOfMemoryError e) {
            return ImageResult.failure("读取图片尺寸时内存不足，图片可能过大。",
                    targetPath, originalBytes, 0, 0, normalized, effectiveQuality);
        } catch (Exception e) {
            return ImageResult.failure("无法读取源图片：文件可能已损坏或格式不受支持。",
                    targetPath, originalBytes, 0, 0, normalized, effectiveQuality);
        }
        final int rawWidth = bounds.outWidth;
        final int rawHeight = bounds.outHeight;
        if (rawWidth <= 0 || rawHeight <= 0) {
            return ImageResult.failure("无法解码源图片：文件可能已损坏，或当前系统不支持该图片格式（HEIC/HEIF 需要 Android 8.0 及以上且设备支持）。",
                    targetPath, originalBytes, 0, 0, normalized, effectiveQuality);
        }

        // ---- EXIF 方向（仅 JPEG、API 24+；失败静默按原方向处理）----
        final int orientation = readJpegOrientation(source, bounds.outMimeType);
        final int[] originalSize = MediaSupport.orientedSize(rawWidth, rawHeight, orientation);
        final int originalWidth = originalSize[0];
        final int originalHeight = originalSize[1];

        // ---- 目标尺寸（保持比例、不放大）----
        final int[] targetSize = MediaSupport.computeTargetSize(originalWidth, originalHeight, maxWidth, maxHeight);
        final int outWidth = targetSize[0];
        final int outHeight = targetSize[1];
        if (outWidth <= 0 || outHeight <= 0) {
            return ImageResult.failure("无法计算输出尺寸，请检查 maxWidth/maxHeight 参数。",
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        }
        if (outWidth > MAX_BITMAP_SIDE || outHeight > MAX_BITMAP_SIDE) {
            return ImageResult.failure("目标尺寸 " + outWidth + "×" + outHeight + " 超过系统位图单边上限（"
                            + MAX_BITMAP_SIDE + " 像素）。请把 maxWidth/maxHeight 调小后重试。",
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        }
        final long outputPixels = (long) outWidth * (long) outHeight;
        if (outputPixels > MAX_OUTPUT_PIXELS) {
            return ImageResult.failure("目标尺寸 " + outWidth + "×" + outHeight + " 过大（约 "
                            + formatWanPixels(outputPixels) + " 万像素），超出内存安全上限（约 "
                            + (MAX_OUTPUT_PIXELS / 10000L) + " 万像素）。请把 maxWidth/maxHeight 调小后重试。",
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        }

        // ---- 先用 2 的幂 inSampleSize 降采样；再按预计峰值内存预检 ----
        final int sampleSize = MediaSupport.chooseInSampleSize(originalWidth, originalHeight, outWidth, outHeight);
        final long decodedPixels = (((long) originalWidth + sampleSize - 1L) / sampleSize)
                * (((long) originalHeight + sampleSize - 1L) / sampleSize);
        if (decodedPixels + outputPixels > MAX_WORKING_PIXELS) {
            return ImageResult.failure("原图 " + originalWidth + "×" + originalHeight
                            + " 过大，解码与输出预计占用的内存超出安全上限。请把 maxWidth/maxHeight 调小"
                            + "（例如把长边限制在 3000 像素以内）后重试。",
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        }

        // ---- 输出目录：不存在则 mkdirs ----
        final File parent = target.getAbsoluteFile().getParentFile();
        if (parent == null) {
            return ImageResult.failure("无法确定输出目录：" + targetPath,
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        }
        if (!parent.exists()) {
            if (!parent.mkdirs() && !parent.isDirectory()) {
                return ImageResult.failure("无法创建输出目录：" + parent.getAbsolutePath() + "（可能没有写入权限）。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
        }
        if (!parent.isDirectory()) {
            return ImageResult.failure("输出目录不可用（不是目录）：" + parent.getAbsolutePath(),
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        }

        // ---- 解码 / 绘制 / 编码 / 安装（所有资源在 finally 中回收）----
        final boolean jpegOutput = MediaSupport.FORMAT_JPEG.equals(normalized);
        final String formatLabel = formatDisplayName(normalized);
        Bitmap decoded = null;
        Bitmap outputBitmap = null;
        File tempFile = null;
        FileOutputStream outStream = null;
        try {
            BitmapFactory.Options decodeOptions = new BitmapFactory.Options();
            decodeOptions.inSampleSize = sampleSize;
            decodeOptions.inPreferredConfig = Bitmap.Config.ARGB_8888;
            decodeOptions.inScaled = false;
            decoded = BitmapFactory.decodeFile(source.getAbsolutePath(), decodeOptions);
            if (decoded == null) {
                return ImageResult.failure("无法解码源图片：文件可能已损坏，或当前系统不支持该图片格式。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
            final int decodedWidth = decoded.getWidth();
            final int decodedHeight = decoded.getHeight();
            if (decodedWidth <= 0 || decodedHeight <= 0) {
                return ImageResult.failure("无法解码源图片：解码结果尺寸无效。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
            final int uprightWidth = MediaSupport.orientationSwapsAxes(orientation) ? decodedHeight : decodedWidth;
            final int uprightHeight = MediaSupport.orientationSwapsAxes(orientation) ? decodedWidth : decodedHeight;

            outputBitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(outputBitmap);
            if (jpegOutput) {
                // JPEG 不支持 alpha：先把整张画布垫成白色，透明像素叠加后变白
                canvas.drawColor(Color.WHITE);
            }
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            paint.setFilterBitmap(true);
            paint.setDither(true);
            // 先把解码后（可能降采样、可能未旋转）的位图按 EXIF 方向摆正，再精确缩放到目标尺寸
            Matrix matrix = buildOrientationMatrix(orientation, decodedWidth, decodedHeight);
            matrix.postScale(outWidth / (float) uprightWidth, outHeight / (float) uprightHeight);
            canvas.drawBitmap(decoded, matrix, paint);

            // 绘制是同步完成的，立即释放解码位图以降低编码阶段的峰值内存
            decoded.recycle();
            decoded = null;

            // 同目录临时文件：成功后整体替换；失败不会碰目标 / 源图
            try {
                tempFile = File.createTempFile(".wsimg_", ".tmp", parent);
            } catch (IOException e) {
                return ImageResult.failure("无法在输出目录创建临时文件（可能没有写入权限）：" + parent.getAbsolutePath(),
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
            try {
                outStream = new FileOutputStream(tempFile);
            } catch (IOException e) {
                return ImageResult.failure("无法写入临时文件（可能存储空间不足或没有写入权限）：" + parent.getAbsolutePath(),
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }

            Bitmap.CompressFormat compressFormat = compressFormatFor(normalized);
            int compressQuality = MediaSupport.FORMAT_PNG.equals(normalized) ? 100 : effectiveQuality;
            boolean encoded = outputBitmap.compress(compressFormat, compressQuality, outStream);
            outStream.flush();
            outStream.close();
            outStream = null;
            outputBitmap.recycle();
            outputBitmap = null;

            if (!encoded) {
                return ImageResult.failure("图片编码失败：当前系统可能不支持输出为 " + formatLabel + "，或存储空间不足。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
            final long encodedBytes = tempFile.length();
            if (encodedBytes <= 0L) {
                return ImageResult.failure("图片编码失败：生成的输出文件为空。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }

            // 从实际写出的文件重新读取尺寸，确认它是可解码的有效图片，再替换目标
            BitmapFactory.Options outBounds = new BitmapFactory.Options();
            outBounds.inJustDecodeBounds = true;
            try {
                BitmapFactory.decodeFile(tempFile.getAbsolutePath(), outBounds);
            } catch (Exception ignored) {
                // 下面按 outWidth/outHeight <= 0 统一报错
            }
            final int actualWidth = outBounds.outWidth;
            final int actualHeight = outBounds.outHeight;
            if (actualWidth <= 0 || actualHeight <= 0) {
                return ImageResult.failure("图片编码失败：生成的文件无法被识别为有效图片。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }

            // 编码期间目标可能被别的进程创建：overwrite=false 时再防一次竞态
            if (!overwrite && target.exists()) {
                return ImageResult.failure("目标文件已存在：" + targetPath + "。如需覆盖，请把 overwrite 设为 true，或换一个输出文件名。",
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
            boolean installed = installOutput(tempFile, target, overwrite);
            if (!installed) {
                return ImageResult.failure("无法写入目标文件（可能没有写入权限、目标被占用或存储空间不足）：" + targetPath,
                        targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
            }
            long outputBytes = target.length();
            if (outputBytes <= 0L) {
                outputBytes = encodedBytes;
            }

            String message = buildSuccessMessage(target, formatLabel, normalized, effectiveQuality,
                    originalWidth, originalHeight, actualWidth, actualHeight,
                    originalBytes, outputBytes, sameFile, targetExisted, orientation);
            return ImageResult.success(message, targetPath,
                    originalWidth, originalHeight, actualWidth, actualHeight,
                    originalBytes, outputBytes, normalized, effectiveQuality);
        } catch (OutOfMemoryError e) {
            return ImageResult.failure("内存不足：图片过大，无法完成处理。请把 maxWidth/maxHeight 调小后重试，或关闭其他应用释放内存。",
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        } catch (Exception e) {
            return ImageResult.failure(describeTransformError(e),
                    targetPath, originalBytes, originalWidth, originalHeight, normalized, effectiveQuality);
        } finally {
            closeQuietly(outStream);
            if (decoded != null && !decoded.isRecycled()) {
                decoded.recycle();
            }
            if (outputBitmap != null && !outputBitmap.isRecycled()) {
                outputBitmap.recycle();
            }
            // 成功安装后 tempFile 已被改名（exists() 为 false）；失败 / 中断时清掉临时文件，不留下半成品
            if (tempFile != null && tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }
    }

    /** 成功时的中文摘要：格式 / 质量 / 路径 / 尺寸变化 / 体积变化 / 元数据与覆盖说明。 */
    private static String buildSuccessMessage(File target, String formatLabel, String normalized,
                                               int effectiveQuality, int originalWidth, int originalHeight,
                                               int actualWidth, int actualHeight, long originalBytes,
                                               long outputBytes, boolean sameFile, boolean targetExisted,
                                               int orientation) {
        StringBuilder sb = new StringBuilder();
        if (MediaSupport.FORMAT_PNG.equals(normalized)) {
            sb.append("已保存为 PNG（无损）：").append(target.getAbsolutePath());
        } else {
            sb.append("已保存为 ").append(formatLabel).append("（质量 ").append(effectiveQuality)
                    .append("）：").append(target.getAbsolutePath());
        }
        sb.append("\n尺寸：").append(originalWidth).append("×").append(originalHeight)
                .append(" → ").append(actualWidth).append("×").append(actualHeight);
        if (actualWidth == originalWidth && actualHeight == originalHeight) {
            sb.append("（保持原尺寸，不放大）");
        } else {
            sb.append("（已按比例缩放）");
        }
        sb.append("\n体积：").append(MediaSupport.formatSizeChange(originalBytes, outputBytes));
        sb.append("\n已重编码，不保留 EXIF 等元数据");
        if (orientation >= 2 && orientation <= 8) {
            sb.append("；已按 EXIF 方向摆正");
        }
        sb.append("。");
        if (MediaSupport.FORMAT_PNG.equals(normalized)) {
            sb.append("\nPNG 为无损格式，已忽略质量参数（quality 仅对 JPEG/WebP 生效）。");
        }
        if (sameFile) {
            sb.append("\n已原地替换源文件（先写临时文件，编码成功后才替换）。");
        } else if (targetExisted) {
            sb.append("\n已覆盖原目标文件。");
        }
        return sb.toString();
    }

    /** 根据规范化格式选编码器；API &lt; 30 只能用已弃用的 WEBP 常量。 */
    @SuppressWarnings("deprecation")
    private static Bitmap.CompressFormat compressFormatFor(String normalizedFormat) {
        if (MediaSupport.FORMAT_PNG.equals(normalizedFormat)) {
            return Bitmap.CompressFormat.PNG;
        }
        if (MediaSupport.FORMAT_WEBP.equals(normalizedFormat)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return Bitmap.CompressFormat.WEBP_LOSSY;
            }
            return Bitmap.CompressFormat.WEBP;
        }
        return Bitmap.CompressFormat.JPEG;
    }

    private static String formatDisplayName(String normalizedFormat) {
        if (MediaSupport.FORMAT_PNG.equals(normalizedFormat)) {
            return "PNG";
        }
        if (MediaSupport.FORMAT_WEBP.equals(normalizedFormat)) {
            return "WEBP";
        }
        return "JPEG";
    }

    private static String describeTransformError(Exception e) {
        if (e instanceof IOException) {
            return "写入输出文件失败（可能存储空间不足或没有写入权限）：请检查目标目录后重试，源文件未被改动。";
        }
        if (e instanceof SecurityException) {
            return "没有权限读取源图片或写入目标目录。";
        }
        if (e instanceof IllegalArgumentException) {
            return "图片尺寸或参数不受系统支持，处理失败。";
        }
        return "文件可能已损坏、格式不受支持，或输出路径不可写。";
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    private static long safeLength(File file) {
        try {
            return (file != null && file.isFile()) ? file.length() : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String formatWanPixels(long pixels) {
        return String.format(Locale.ROOT, "%.1f", pixels / 10000.0);
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------
    // EXIF 方向 / 变换矩阵
    // ------------------------------------------------------------------

    /**
     * 读取 JPEG 的 EXIF 方向。仅 API 24+ 尝试（android.media.ExifInterface 是 API 24 新增）；
     * 非 JPEG、低版本、读取失败（损坏 EXIF、个别 ROM 异常）都按正常方向 1 处理，绝不因此中断处理。
     */
    private static int readJpegOrientation(File source, String mime) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return ORIENTATION_NORMAL;
        }
        String ext = MediaSupport.extensionOf(source.getName());
        boolean maybeJpeg = "image/jpeg".equalsIgnoreCase(mime) || "image/jpg".equalsIgnoreCase(mime)
                || "image/pjpeg".equalsIgnoreCase(mime) || "jpg".equals(ext) || "jpeg".equals(ext);
        if (!maybeJpeg) {
            return ORIENTATION_NORMAL;
        }
        try {
            return readExifOrientation(source);
        } catch (Throwable ignored) {
            // 包括 IOException、RuntimeException 以及个别 ROM 上可能出现的 LinkageError；
            // 方向只是增强信息，读不到就按未旋转处理，不能因此让整个转换失败。
            return ORIENTATION_NORMAL;
        }
    }

    /** 独立方法隔离 API 24 类引用；只在 readJpegOrientation 的版本判断通过后调用。 */
    @TargetApi(Build.VERSION_CODES.N)
    private static int readExifOrientation(File source) throws IOException {
        ExifInterface exif = new ExifInterface(source.getAbsolutePath());
        return exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
    }

    /**
     * 构造把「解码后的位图坐标（宽 w、高 h）」映射为「EXIF 摆正后的坐标」的 Matrix。
     * Matrix.setValues 的顺序为 [MSCALE_X, MSKEW_X, MTRANS_X, MSKEW_Y, MSCALE_Y, MTRANS_Y, 0, 0, 1]，
     * 即 x' = a*x + b*y + tx，y' = c*x + d*y + ty。方向 5–8 的输出逻辑尺寸为 h×w。
     * 未识别的方向按恒等变换处理。
     */
    private static Matrix buildOrientationMatrix(int orientation, int width, int height) {
        Matrix matrix = new Matrix();
        float w = width;
        float h = height;
        switch (orientation) {
            case 2: // 水平翻转：x' = w - x, y' = y
                matrix.setValues(new float[]{-1f, 0f, w, 0f, 1f, 0f, 0f, 0f, 1f});
                break;
            case 3: // 旋转 180°：x' = w - x, y' = h - y
                matrix.setValues(new float[]{-1f, 0f, w, 0f, -1f, h, 0f, 0f, 1f});
                break;
            case 4: // 垂直翻转：x' = x, y' = h - y
                matrix.setValues(new float[]{1f, 0f, 0f, 0f, -1f, h, 0f, 0f, 1f});
                break;
            case 5: // 转置（主对角线翻转）：x' = y, y' = x
                matrix.setValues(new float[]{0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f});
                break;
            case 6: // 顺时针旋转 90°：x' = h - y, y' = x
                matrix.setValues(new float[]{0f, -1f, h, 1f, 0f, 0f, 0f, 0f, 1f});
                break;
            case 7: // 横向转置：x' = h - y, y' = w - x
                matrix.setValues(new float[]{0f, -1f, h, -1f, 0f, w, 0f, 0f, 1f});
                break;
            case 8: // 逆时针旋转 90°：x' = y, y' = w - x
                matrix.setValues(new float[]{0f, 1f, 0f, -1f, 0f, w, 0f, 0f, 1f});
                break;
            default: // 1 / 0 / 未知：恒等
                matrix.reset();
                break;
        }
        return matrix;
    }

    // ------------------------------------------------------------------
    // 目标文件的临时文件替换
    // ------------------------------------------------------------------

    /**
     * 把已编码校验过的临时文件安装到 target。
     *
     * <p>优先直接 renameTo（同目录内原子替换，Android / Linux 上对已存在目标也成立）。
     * 若平台不允许 rename 覆盖已有文件，则先把旧目标改名为备份，再 rename 临时文件，
     * 失败时把备份改回原目标（数据不丢）；备份只在成功替换后删除。overwrite=false 时
     * 一旦目标存在立即放弃，绝不覆盖。返回 true 表示 target 已是新文件。</p>
     */
    private static boolean installOutput(File temp, File target, boolean overwrite) {
        if (!overwrite && target.exists()) {
            return false;
        }
        if (temp.renameTo(target)) {
            return true;
        }
        // renameTo 失败：可能是目标已存在且平台不允许覆盖。先备份旧目标再试，失败回滚。
        final File parent = target.getAbsoluteFile().getParentFile();
        if (parent == null) {
            return false;
        }
        File backup = null;
        if (target.exists()) {
            // 生成一个当前不存在的备份名（同目录，保证 rename 不跨文件系统）
            backup = new File(parent, temp.getName() + ".bak");
            int n = 1;
            while (backup.exists() && n < 100) {
                backup = new File(parent, temp.getName() + ".bak" + n);
                n++;
            }
            if (backup.exists() || !target.renameTo(backup)) {
                // 无法安全挪开旧目标：不继续，保持原目标原样
                return false;
            }
        }
        if (temp.renameTo(target)) {
            if (backup != null) {
                //noinspection ResultOfMethodCallIgnored
                backup.delete();
            }
            return true;
        }
        // 临时文件改名失败：尽力恢复旧目标（备份文件无论如何都不主动删除，避免丢数据）
        if (backup != null) {
            if (!backup.renameTo(target)) {
                // 极端情况：回滚改名也失败。备份仍保留在同目录（*.bak），原数据未丢；
                // 调用方会报告失败并删除临时文件，源图内容不会丢失。
                return false;
            }
        }
        return false;
    }

    // ==================================================================
    // 功能 B：媒体信息 inspect
    // ==================================================================

    /** 媒体信息查询结果。成功时 error=""；失败时 success=false 且 error 为中文原因。 */
    public static final class MediaInfo {
        public final boolean success;
        /** 失败原因（中文）；成功为 ""。 */
        public final String error;
        /** "image" / "audio" / "video" / "unknown"（无法识别或失败时尽量保留已识别的大类）。 */
        public final String kind;
        /** 容器 MIME（优先 Retriever 报告，其次扩展名，最后轨道 MIME）；未知为 ""，不为 null。 */
        public final String mime;
        /** 图片 / 视频的像素宽高；音频或未知为 0。图片尺寸为解码器报告的存储尺寸（未按 EXIF 旋转）。 */
        public final int width;
        public final int height;
        /** 音视频时长（毫秒）；图片或未知为 -1。 */
        public final long durationMs;
        /** 整体码率（bps）：优先 Retriever 的 METADATA_KEY_BITRATE，缺失时用各轨道码率之和；未知为 -1。 */
        public final long bitrate;
        /** 音频采样率（Hz），视频取音轨的值；未知为 0。 */
        public final int sampleRate;
        /** 音频声道数，视频取音轨的值；未知为 0。 */
        public final int channels;
        /** 标签：未知为 ""，不为 null。 */
        public final String title;
        public final String artist;
        public final String album;
        /** 文件字节数（文件存在且可读时）。 */
        public final long sizeBytes;
        /** 可直接给用户 / AI 看的中文摘要；失败时为「无法读取媒体信息：…」。 */
        public final String summary;

        private MediaInfo(boolean success, String error, String kind, String mime,
                          int width, int height, long durationMs, long bitrate,
                          int sampleRate, int channels, String title, String artist, String album,
                          long sizeBytes, String summary) {
            this.success = success;
            this.error = error == null ? "" : error;
            this.kind = kind == null ? MediaSupport.KIND_UNKNOWN : kind;
            this.mime = mime == null ? "" : mime;
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
            this.bitrate = bitrate;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.sizeBytes = sizeBytes;
            this.summary = summary == null ? "" : summary;
        }

        private static MediaInfo failure(String error, String kind, String mime, long sizeBytes) {
            String e = error == null ? "" : error;
            return new MediaInfo(false, e, kind, mime, 0, 0, -1L, -1L, 0, 0,
                    "", "", "", sizeBytes, "无法读取媒体信息：" + e);
        }

        private static MediaInfo success(String kind, String mime, int width, int height,
                                         long durationMs, long bitrate, int sampleRate, int channels,
                                         String title, String artist, String album,
                                         long sizeBytes, String summary) {
            return new MediaInfo(true, "", kind, mime, width, height, durationMs, bitrate,
                    sampleRate, channels, title, artist, album, sizeBytes, summary);
        }
    }

    /**
     * 读取一个媒体文件的信息。永不抛异常。
     *
     * <p>流程：参数校验 → 扩展名 / 文件头判断大类（不把任意文件交给媒体框架）→
     * 图片走 BitmapFactory.inJustDecodeBounds；音频 / 视频先 MediaMetadataRetriever 取时长 / 标签 /
     * 码率 / 容器 MIME，再 MediaExtractor 遍历轨道取分辨率、帧率、采样率、声道、轨道码率与编解码器；
     * 两者都失败（或都没有可用信息）时返回 success=false 的中文错误。retriever / extractor 都在
     * finally 中 release。</p>
     *
     * <p>限制：MIME 与标签来自系统媒体组件，不同 ROM 返回的字段可能缺失；缺失字段用 0 / -1 / ""
     * 表示并在 summary 中省略。音视频时长与码率以系统解析结果为准，不保证与第三方工具逐字节一致。
     * 图片只读取解码器报告的宽高和 MIME，不读取 EXIF 日期 / 方向。未知扩展名会尝试按文件头嗅探；
     * 仍无法识别则返回 success=false，不会调用媒体框架。</p>
     */
    public static MediaInfo inspect(File file) {
        String fallbackKind = file == null ? MediaSupport.KIND_UNKNOWN : MediaSupport.kindFromName(file.getName());
        String fallbackMime = file == null ? "" : MediaSupport.mimeFromName(file.getName());
        long fallbackSize = 0L;
        try {
            if (file != null && file.isFile()) {
                fallbackSize = file.length();
            }
        } catch (Exception ignored) {
        }
        try {
            return inspectInternal(file);
        } catch (OutOfMemoryError e) {
            return MediaInfo.failure("读取媒体信息时内存不足。", fallbackKind, fallbackMime, fallbackSize);
        } catch (Exception e) {
            return MediaInfo.failure("读取媒体信息失败：文件可能已损坏或格式不受支持。",
                    fallbackKind, fallbackMime, fallbackSize);
        }
    }

    private static MediaInfo inspectInternal(File file) {
        if (file == null) {
            return MediaInfo.failure("文件不能为空。", MediaSupport.KIND_UNKNOWN, "", 0L);
        }
        final String kindHint = MediaSupport.kindFromName(file.getName());
        final String extMime = MediaSupport.mimeFromName(file.getName());
        if (!file.exists()) {
            return MediaInfo.failure("文件不存在：" + file.getAbsolutePath(), kindHint, extMime, 0L);
        }
        if (file.isDirectory()) {
            return MediaInfo.failure("这是一个目录，不是媒体文件：" + file.getAbsolutePath(),
                    MediaSupport.KIND_UNKNOWN, "", 0L);
        }
        if (!file.isFile()) {
            return MediaInfo.failure("不是普通文件，无法读取媒体信息：" + file.getAbsolutePath(),
                    kindHint, extMime, 0L);
        }
        final long sizeBytes = file.length();
        if (sizeBytes <= 0L) {
            return MediaInfo.failure("文件为空（0 字节）。", kindHint, extMime, sizeBytes);
        }
        if (!file.canRead()) {
            return MediaInfo.failure("无法读取文件（没有读取权限）：" + file.getAbsolutePath(),
                    kindHint, extMime, sizeBytes);
        }
        final String kind = MediaSupport.detectKind(file);
        if (MediaSupport.KIND_IMAGE.equals(kind)) {
            return inspectImage(file, extMime, sizeBytes);
        }
        if (MediaSupport.KIND_AUDIO.equals(kind) || MediaSupport.KIND_VIDEO.equals(kind)) {
            return inspectAudioVideo(file, kind, extMime, sizeBytes);
        }
        return MediaInfo.failure("无法识别的媒体类型：仅支持常见图片（jpg/png/webp/gif/bmp/heic/heif）、"
                        + "音频（mp3/flac/wav/m4a/aac/ogg/opus/amr/mid）和视频（mp4/mkv/mov/avi/3gp/webm/ts/flv/m4v）文件："
                        + file.getAbsolutePath(),
                MediaSupport.KIND_UNKNOWN, extMime, sizeBytes);
    }

    /** 图片信息：仅解码边界（不分配整张位图），宽高 / MIME 以解码器报告为准。 */
    private static MediaInfo inspectImage(File file, String extMime, long sizeBytes) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try {
            BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } catch (OutOfMemoryError e) {
            return MediaInfo.failure("内存不足，图片可能过大。",
                    MediaSupport.KIND_IMAGE, extMime, sizeBytes);
        } catch (Exception e) {
            return MediaInfo.failure("文件可能已损坏或格式不受支持。",
                    MediaSupport.KIND_IMAGE, extMime, sizeBytes);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            return MediaInfo.failure("无法解码图片：文件可能已损坏，或当前系统不支持该图片格式"
                            + "（HEIC/HEIF 需要 Android 8.0 及以上且设备支持）。",
                    MediaSupport.KIND_IMAGE, extMime, sizeBytes);
        }
        String mime = options.outMimeType == null ? "" : options.outMimeType.trim();
        if (mime.isEmpty()) {
            mime = extMime;
        }
        String label = MediaSupport.formatLabel(mime, file.getName());
        String summary = MediaSupport.buildMediaSummary(MediaSupport.KIND_IMAGE, label, -1L,
                options.outWidth, options.outHeight, 0f, -1L, 0, 0, sizeBytes,
                "", "", "", "");
        return MediaInfo.success(MediaSupport.KIND_IMAGE, mime, options.outWidth, options.outHeight,
                -1L, -1L, 0, 0, "", "", "", sizeBytes, summary);
    }

    /** 音频 / 视频信息：MediaMetadataRetriever（标签 / 时长 / 整体码率）+ MediaExtractor（轨道细节）。 */
    private static MediaInfo inspectAudioVideo(File file, String kindHint, String extMime, long sizeBytes) {
        final String path = file.getAbsolutePath();

        // ---------- 1) MediaMetadataRetriever：容器 MIME、时长、整体码率、标签、是否有音 / 视频轨 ----------
        String retMime = "";
        String retTitle = "";
        String retArtist = "";
        String retAlbum = "";
        long retDuration = -1L;
        long retBitrate = -1L;
        int retWidth = 0;
        int retHeight = 0;
        boolean retHasAudio = false;
        boolean retHasVideo = false;

        MediaMetadataRetriever retriever = null;
        try {
            retriever = new MediaMetadataRetriever();
            retriever.setDataSource(path);
            retDuration = parseLongMeta(extractMetadata(retriever,
                    MediaMetadataRetriever.METADATA_KEY_DURATION), -1L);
            retBitrate = parseLongMeta(extractMetadata(retriever,
                    MediaMetadataRetriever.METADATA_KEY_BITRATE), -1L);
            retWidth = (int) parseLongMeta(extractMetadata(retriever,
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 0L);
            retHeight = (int) parseLongMeta(extractMetadata(retriever,
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 0L);
            retHasAudio = "yes".equalsIgnoreCase(extractMetadata(retriever,
                    MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
            retHasVideo = "yes".equalsIgnoreCase(extractMetadata(retriever,
                    MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO));
            retMime = extractMetadata(retriever, MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            retTitle = extractMetadata(retriever, MediaMetadataRetriever.METADATA_KEY_TITLE);
            retArtist = extractMetadata(retriever, MediaMetadataRetriever.METADATA_KEY_ARTIST);
            retAlbum = extractMetadata(retriever, MediaMetadataRetriever.METADATA_KEY_ALBUM);
        } catch (Exception ignored) {
            // 损坏 / 不支持的容器，或个别 ROM 的 extractMetadata 异常：留给 MediaExtractor 再试一次；
            // 两者都不行则下方统一报失败。单次 extractMetadata 的异常已在 extractMetadata() 内部吞掉。
        } finally {
            // 无论正常结束、异常还是 OOM，都在这里释放原生资源
            if (retriever != null) {
                try {
                    retriever.release();
                } catch (Exception ignored) {
                }
            }
        }

        // ---------- 2) MediaExtractor：遍历轨道取分辨率 / 帧率 / 采样率 / 声道 / 轨道码率 / 时长 ----------
        String videoMime = "";
        String audioMime = "";
        int videoWidth = 0;
        int videoHeight = 0;
        int videoTrackCount = 0;
        int audioTrackCount = 0;
        int sampleRate = 0;
        int channels = 0;
        float frameRate = 0f;
        long videoBitrate = 0L;
        long audioBitrate = 0L;
        long trackDurationUs = -1L;
        final List<String> trackParts = new ArrayList<String>();

        MediaExtractor extractor = null;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(path);
            int trackCount = extractor.getTrackCount();
            for (int i = 0; i < trackCount; i++) {
                MediaFormat format = null;
                try {
                    format = extractor.getTrackFormat(i);
                } catch (Exception ignored) {
                    continue;
                }
                if (format == null) {
                    continue;
                }
                String trackMime = "";
                try {
                    String value = format.getString(MediaFormat.KEY_MIME);
                    if (value != null) {
                        trackMime = value.trim();
                    }
                } catch (Exception ignored) {
                }
                if (trackMime.startsWith("video/")) {
                    videoTrackCount++;
                    int trackWidth = getInt(format, MediaFormat.KEY_WIDTH, 0);
                    int trackHeight = getInt(format, MediaFormat.KEY_HEIGHT, 0);
                    if (videoWidth <= 0 && trackWidth > 0) {
                        videoWidth = trackWidth;
                    }
                    if (videoHeight <= 0 && trackHeight > 0) {
                        videoHeight = trackHeight;
                    }
                    int trackBitrate = getInt(format, MediaFormat.KEY_BIT_RATE, 0);
                    if (trackBitrate > 0) {
                        videoBitrate += trackBitrate;
                    }
                    float trackFps = getFrameRate(format);
                    if (frameRate <= 0f && trackFps > 0f) {
                        frameRate = trackFps;
                    }
                    long trackDuration = getLong(format, MediaFormat.KEY_DURATION, -1L);
                    if (trackDuration > trackDurationUs) {
                        trackDurationUs = trackDuration;
                    }
                    if (videoMime.isEmpty()) {
                        videoMime = trackMime;
                    }
                    if (trackParts.size() < 8) {
                        trackParts.add("视频 " + MediaSupport.codecDisplay(trackMime));
                    }
                } else if (trackMime.startsWith("audio/")) {
                    audioTrackCount++;
                    int trackSampleRate = getInt(format, MediaFormat.KEY_SAMPLE_RATE, 0);
                    int trackChannels = getInt(format, MediaFormat.KEY_CHANNEL_COUNT, 0);
                    if (sampleRate <= 0 && trackSampleRate > 0) {
                        sampleRate = trackSampleRate;
                    }
                    if (channels <= 0 && trackChannels > 0) {
                        channels = trackChannels;
                    }
                    int trackBitrate = getInt(format, MediaFormat.KEY_BIT_RATE, 0);
                    if (trackBitrate > 0) {
                        audioBitrate += trackBitrate;
                    }
                    long trackDuration = getLong(format, MediaFormat.KEY_DURATION, -1L);
                    if (trackDuration > trackDurationUs) {
                        trackDurationUs = trackDuration;
                    }
                    if (audioMime.isEmpty()) {
                        audioMime = trackMime;
                    }
                    if (trackParts.size() < 8) {
                        StringBuilder part = new StringBuilder("音频 ")
                                .append(MediaSupport.codecDisplay(trackMime));
                        if (trackSampleRate > 0) {
                            part.append(' ').append(MediaSupport.formatSampleRate(trackSampleRate));
                        }
                        if (trackChannels > 0) {
                            part.append(' ').append(MediaSupport.formatChannels(trackChannels));
                        }
                        trackParts.add(part.toString());
                    }
                }
            }
        } catch (Exception ignored) {
            // 轨道读取失败不影响 Retriever 已拿到的信息；若两者都无信息，下方返回失败
        } finally {
            if (extractor != null) {
                try {
                    extractor.release();
                } catch (Exception ignored) {
                }
            }
        }

        // ---------- 3) 汇总 ----------
        final boolean haveTracks = videoTrackCount > 0 || audioTrackCount > 0;
        final boolean haveRetrieverInfo = retDuration >= 0L || retBitrate > 0L || retWidth > 0 || retHeight > 0
                || retHasAudio || retHasVideo || !retMime.isEmpty()
                || !retTitle.isEmpty() || !retArtist.isEmpty() || !retAlbum.isEmpty();
        if (!haveTracks && !haveRetrieverInfo) {
            return MediaInfo.failure("文件可能已损坏、格式不受支持，或系统缺少对应的媒体组件。",
                    kindHint, extMime, sizeBytes);
        }

        final boolean hasVideo = videoTrackCount > 0 || retHasVideo;
        final boolean hasAudio = audioTrackCount > 0 || retHasAudio;
        String kind;
        if (hasVideo) {
            kind = MediaSupport.KIND_VIDEO;
        } else if (hasAudio) {
            kind = MediaSupport.KIND_AUDIO;
        } else if (MediaSupport.KIND_AUDIO.equals(kindHint) || MediaSupport.KIND_VIDEO.equals(kindHint)) {
            kind = kindHint;
        } else if (retMime.startsWith("video/")) {
            kind = MediaSupport.KIND_VIDEO;
        } else if (retMime.startsWith("audio/")) {
            kind = MediaSupport.KIND_AUDIO;
        } else if (videoMime.startsWith("video/")) {
            kind = MediaSupport.KIND_VIDEO;
        } else if (audioMime.startsWith("audio/")) {
            kind = MediaSupport.KIND_AUDIO;
        } else {
            kind = kindHint;
        }
        final boolean isVideoKind = MediaSupport.KIND_VIDEO.equals(kind);

        // 时长：优先 Retriever（毫秒）；缺失时用轨道 KEY_DURATION（微秒 → 毫秒）
        long durationMs;
        if (retDuration > 0L) {
            durationMs = retDuration;
        } else if (trackDurationUs > 0L) {
            durationMs = trackDurationUs / 1000L;
        } else if (retDuration == 0L) {
            durationMs = 0L;
        } else {
            durationMs = -1L;
        }

        // 分辨率：视频轨道优先，Retriever 兜底；音频 / 未知一律 0
        int width = 0;
        int height = 0;
        if (isVideoKind) {
            width = videoWidth > 0 ? videoWidth : Math.max(0, retWidth);
            height = videoHeight > 0 ? videoHeight : Math.max(0, retHeight);
        }

        // 整体码率：Retriever 优先，缺失时用各轨道码率之和；未知 -1
        long bitrate;
        if (retBitrate > 0L) {
            bitrate = retBitrate;
        } else {
            long trackBitrateSum = videoBitrate + audioBitrate;
            bitrate = trackBitrateSum > 0L ? trackBitrateSum : -1L;
        }

        // 容器 MIME：Retriever 优先 → 扩展名 → 轨道 MIME；都无则 ""
        String mime;
        if (!retMime.isEmpty()) {
            mime = retMime;
        } else if (!extMime.isEmpty()) {
            mime = extMime;
        } else if (isVideoKind && !videoMime.isEmpty()) {
            mime = videoMime;
        } else {
            mime = !audioMime.isEmpty() ? audioMime : videoMime;
        }

        // 轨道细节字符串：每条轨道用「；」分隔，最多 8 条
        StringBuilder details = new StringBuilder();
        for (int i = 0; i < trackParts.size(); i++) {
            if (i > 0) {
                details.append('；');
            }
            details.append(trackParts.get(i));
        }

        final String label = MediaSupport.formatLabel(mime, file.getName());
        final float displayFps = isVideoKind ? frameRate : 0f;
        final String summary = MediaSupport.buildMediaSummary(kind, label, durationMs,
                width, height, displayFps, bitrate, sampleRate, channels, sizeBytes,
                details.toString(), retTitle, retArtist, retAlbum);
        return MediaInfo.success(kind, mime, width, height, durationMs, bitrate,
                sampleRate, channels, retTitle, retArtist, retAlbum, sizeBytes, summary);
    }

    // ------------------------------------------------------------------
    // inspect 的 Android 元数据安全读取辅助
    // ------------------------------------------------------------------

    /** 单次 extractMetadata 的异常不应当中断其它字段读取：失败统一返回 ""。 */
    private static String extractMetadata(MediaMetadataRetriever retriever, int key) {
        try {
            String value = retriever.extractMetadata(key);
            return value == null ? "" : value.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static long parseLongMeta(String value, long fallback) {
        if (value == null) {
            return fallback;
        }
        String s = value.trim();
        if (s.isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 读取轨道整数元数据：兼容 API 21–23 上 KEY_FRAME_RATE 等以 Integer 存储、getFloat 抛异常的情况。 */
    private static int getInt(MediaFormat format, String key, int fallback) {
        try {
            if (format.containsKey(key)) {
                return format.getInteger(key);
            }
        } catch (Exception ignored) {
        }
        try {
            if (format.containsKey(key)) {
                return (int) format.getLong(key);
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    /** 读取可能为 Long 也可能为 Integer 的元数据（例如 KEY_DURATION 在个别设备上的存储类型）。 */
    private static long getLong(MediaFormat format, String key, long fallback) {
        try {
            if (!format.containsKey(key)) {
                return fallback;
            }
            try {
                return format.getLong(key);
            } catch (Exception e) {
                return format.getInteger(key);
            }
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /** 帧率：API 23 之前 KEY_FRAME_RATE 常为 Integer，API 23+ 多为 Float；两种都兼容。 */
    private static float getFrameRate(MediaFormat format) {
        try {
            if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                return 0f;
            }
            try {
                return format.getFloat(MediaFormat.KEY_FRAME_RATE);
            } catch (Exception e) {
                try {
                    return (float) format.getInteger(MediaFormat.KEY_FRAME_RATE);
                } catch (Exception ignored) {
                    return 0f;
                }
            }
        } catch (Exception ignored) {
            return 0f;
        }
    }

    // ==================================================================
    // 便捷辅助（供 WhaleTools 接线使用）
    // ==================================================================

    /**
     * 为 source 在同目录建议一个不覆盖已有文件的输出文件（可直接传给 transformImage 的 target）：
     * &lt;name&gt;_compressed.&lt;ext&gt;，存在冲突时自动尝试 -1、-2……；format 为空时沿用源文件格式。
     * 仅计算名字，不会创建文件；source 为 null 或格式无法确定时返回 null。
     */
    public static File suggestOutputFile(File source, String format) {
        if (source == null) {
            return null;
        }
        File dir = source.getAbsoluteFile().getParentFile();
        String name = MediaSupport.suggestOutputName(dir, source.getName(), format);
        if (name == null) {
            return null;
        }
        return dir == null ? new File(name) : new File(dir, name);
    }
}
