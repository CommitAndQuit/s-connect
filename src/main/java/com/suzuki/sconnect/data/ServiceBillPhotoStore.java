package com.suzuki.sconnect.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;

import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;

import com.suzuki.sconnect.utils.DebugLogger;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Manages temporary camera captures and compressed local storage of service bill photos.
 */
public final class ServiceBillPhotoStore {

    private static final String TAG = "ServiceBillPhotoStore";
    private static final String CAMERA_DIR = "camera_captures";
    private static final String STORAGE_DIR = "service_bills";
    private static final int SAVED_MAX_DIM = 1600;
    private static final int SAVED_JPEG_QUALITY = 82;

    private ServiceBillPhotoStore() {
    }

    public static File createTempCaptureFile(Context context) throws IOException {
        File dir = new File(context.getCacheDir(), CAMERA_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Unable to create camera cache directory");
        }
        return File.createTempFile("bill_capture_", ".jpg", dir);
    }

    public static Uri getFileProviderUri(Context context, File file) {
        return FileProvider.getUriForFile(
                context, context.getPackageName() + ".fileprovider", file);
    }

    /**
     * Copies, EXIF-orients, downscales, and saves a JPEG copy under app-private storage.
     */
    public static String saveCompressedCopy(Context context, Uri sourceUri, String recordId) {
        if (context == null || sourceUri == null || recordId == null || recordId.isEmpty()) {
            return null;
        }
        File dir = new File(context.getFilesDir(), STORAGE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            DebugLogger.e(TAG, "Unable to create service_bills storage directory");
            return null;
        }
        Bitmap bitmap = loadOrientedBitmap(context, sourceUri, SAVED_MAX_DIM);
        if (bitmap == null) {
            return null;
        }
        File dest = new File(dir, recordId + ".jpg");
        try (FileOutputStream fos = new FileOutputStream(dest)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, SAVED_JPEG_QUALITY, fos);
            fos.flush();
            return dest.getAbsolutePath();
        } catch (IOException e) {
            DebugLogger.e(TAG, "Failed saving bill photo copy", e);
            return null;
        } finally {
            bitmap.recycle();
        }
    }

    public static Bitmap loadOrientedBitmap(Context context, Uri uri, int maxDim) {
        if (context == null || uri == null) {
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) {
                    return null;
                }
                BitmapFactory.decodeStream(is, null, bounds);
            }

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim);
            Bitmap decoded;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) {
                    return null;
                }
                decoded = BitmapFactory.decodeStream(is, null, opts);
            }
            if (decoded == null) {
                return null;
            }

            int rotation = readExifRotation(context, uri);
            if (rotation != 0) {
                Matrix matrix = new Matrix();
                matrix.postRotate(rotation);
                Bitmap rotated = Bitmap.createBitmap(
                        decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true);
                if (rotated != decoded) {
                    decoded.recycle();
                }
                decoded = rotated;
            }

            int largest = Math.max(decoded.getWidth(), decoded.getHeight());
            if (maxDim > 0 && largest > maxDim) {
                float scale = (float) maxDim / largest;
                int w = Math.max(1, Math.round(decoded.getWidth() * scale));
                int h = Math.max(1, Math.round(decoded.getHeight() * scale));
                Bitmap scaled = Bitmap.createScaledBitmap(decoded, w, h, true);
                if (scaled != decoded) {
                    decoded.recycle();
                }
                decoded = scaled;
            }
            return decoded;
        } catch (Exception e) {
            DebugLogger.e(TAG, "Failed to load bitmap from URI", e);
            return null;
        }
    }

    public static void deletePhoto(String photoPath) {
        if (photoPath == null || photoPath.isEmpty()) {
            return;
        }
        try {
            File f = new File(photoPath);
            if (f.exists()) {
                f.delete();
            }
        } catch (Exception e) {
            DebugLogger.w(TAG, "Unable to delete photo: " + e.getMessage());
        }
    }

    private static int readExifRotation(Context context, Uri uri) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return 0;
            }
            ExifInterface exif = new ExifInterface(is);
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return 90;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return 180;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static int calculateInSampleSize(int width, int height, int maxDim) {
        int inSampleSize = 1;
        if (maxDim <= 0) {
            return inSampleSize;
        }
        int largest = Math.max(width, height);
        while ((largest / inSampleSize) > maxDim * 2) {
            inSampleSize *= 2;
        }
        return inSampleSize;
    }
}
