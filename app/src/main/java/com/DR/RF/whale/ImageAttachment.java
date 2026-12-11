package com.DR.RF.whale;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * 把本地图片转成模型能看的 data URL（base64），以及把选中的图片复制到应用目录。
 *
 * DeepSeek 的图片输入只支持 JPEG / PNG / GIF / WebP，单张最大 32MiB，
 * 并且服务端会把图片缩放到大约 1300×1300 再计费；这里先在本地缩到 1568px、压成 JPEG，
 * 既省流量也避免请求体过大。
 */
public final class ImageAttachment {

    /** 长边最多保留多少像素（服务端本来也会缩，先本地缩可显著减小上传体积） */
    public static final int MAX_SIDE = 1568;
    private static final int JPEG_QUALITY = 88;
    private static final long MAX_FILE_BYTES = 40L * 1024 * 1024;
    private static final long MAX_STORED_AGE_MS = 30L * 24 * 60 * 60 * 1000;

    private ImageAttachment() {
    }

    public static boolean isImageFile(File file) {
        return file != null && file.isFile() && WhaleTools.isImageName(file.getName());
    }

    /** 读取图片并编码成 data:image/...;base64,... */
    public static String toDataUrl(File file) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException("图片不存在");
        }
        if (file.length() > MAX_FILE_BYTES) {
            throw new IOException("图片太大（超过 40MB）");
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try {
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        } catch (Exception e) {
            throw new IOException("无法读取图片");
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("无法解码这张图片（格式可能不受支持）");
        }
        int sample = 1;
        int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxSide / (sample * 2) >= MAX_SIDE) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap = null;
        try {
            bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            if (bitmap == null) {
                throw new IOException("无法解码这张图片");
            }
            bitmap = scaleDown(bitmap, MAX_SIDE);
            boolean alpha = bitmap.hasAlpha();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Bitmap.CompressFormat format = alpha
                    ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG;
            bitmap.compress(format, alpha ? 100 : JPEG_QUALITY, output);
            String base64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
            return "data:" + (alpha ? "image/png" : "image/jpeg") + ";base64," + base64;
        } catch (OutOfMemoryError e) {
            throw new IOException("图片太大，内存不足");
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    /** 把用户选中的图片复制到应用私有目录，避免系统授予的临时 URI 过期 */
    public static File importFromUri(Context context, Uri uri) throws IOException {
        if (uri == null) {
            throw new IOException("没有选择图片");
        }
        File dir = new File(context.getFilesDir(), "whale_images");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建图片目录");
        }
        purgeOldFiles(dir);
        String name = queryDisplayName(context, uri);
        if (name == null || name.trim().isEmpty()) {
            name = "image_" + System.currentTimeMillis() + ".jpg";
        }
        name = name.replace('/', '_').replace('\\', '_');
        File target = new File(dir, System.currentTimeMillis() + "_" + name);
        InputStream input = null;
        FileOutputStream output = null;
        try {
            input = context.getContentResolver().openInputStream(uri);
            if (input == null) {
                throw new IOException("无法读取选中的图片");
            }
            output = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_FILE_BYTES) {
                    throw new IOException("图片太大（超过 40MB）");
                }
                output.write(buffer, 0, read);
            }
            output.flush();
        } catch (IOException e) {
            target.delete();
            throw e;
        } finally {
            closeQuietly(output);
            closeQuietly(input);
        }
        return target;
    }

    private static String queryDisplayName(Context context, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        String path = uri.getLastPathSegment();
        return path == null ? null : path.substring(path.lastIndexOf('/') + 1);
    }

    private static void purgeOldFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long deadline = System.currentTimeMillis() - MAX_STORED_AGE_MS;
        for (File file : files) {
            if (file.isFile() && file.lastModified() < deadline) {
                file.delete();
            }
        }
    }

    private static Bitmap scaleDown(Bitmap source, int maxSide) {
        int width = source.getWidth();
        int height = source.getHeight();
        int max = Math.max(width, height);
        if (max <= maxSide) {
            return source;
        }
        float ratio = maxSide / (float) max;
        int targetWidth = Math.max(1, Math.round(width * ratio));
        int targetHeight = Math.max(1, Math.round(height * ratio));
        Bitmap scaled = Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true);
        if (scaled != source) {
            source.recycle();
        }
        return scaled;
    }

    public static String describe(File image) {
        if (image == null) {
            return "";
        }
        long size = image.length();
        String sizeText;
        if (size < 1024) {
            sizeText = size + "B";
        } else if (size < 1024 * 1024) {
            sizeText = String.format(Locale.ROOT, "%.0fKB", size / 1024.0);
        } else {
            sizeText = String.format(Locale.ROOT, "%.1fMB", size / (1024.0 * 1024.0));
        }
        return image.getName() + "（" + sizeText + "）";
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}
