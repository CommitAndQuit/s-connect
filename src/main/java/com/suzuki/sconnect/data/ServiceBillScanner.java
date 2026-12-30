package com.suzuki.sconnect.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.suzuki.sconnect.utils.DebugLogger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs on-device Google ML Kit Latin OCR on a service bill image and parses it
 * via {@link SuzukiServiceBillParser}.
 */
public final class ServiceBillScanner {

    private static final String TAG = "ServiceBillScanner";
    private static final int OCR_MAX_DIM = 2000;
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public interface ScanCallback {
        void onSuccess(SuzukiServiceBillParser.ParsedBill bill);
        void onError(String message);
    }

    private ServiceBillScanner() {
    }

    public static void scanFromUri(Context context, Uri imageUri, ScanCallback callback) {
        if (context == null || imageUri == null || callback == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            Bitmap bitmap = ServiceBillPhotoStore.loadOrientedBitmap(appContext, imageUri, OCR_MAX_DIM);
            if (bitmap == null) {
                MAIN_HANDLER.post(() -> callback.onError("Could not read image. Try another photo."));
                return;
            }
            InputImage image = InputImage.fromBitmap(bitmap, 0);
            TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            recognizer.process(image)
                    .addOnSuccessListener(result -> {
                        try {
                            List<SuzukiServiceBillParser.OcrLine> lines = new ArrayList<>();
                            for (Text.TextBlock block : result.getTextBlocks()) {
                                for (Text.Line line : block.getLines()) {
                                    Rect box = line.getBoundingBox();
                                    int left = box != null ? box.left : 0;
                                    int top = box != null ? box.top : 0;
                                    int right = box != null ? box.right : 0;
                                    int bottom = box != null ? box.bottom : 1;
                                    lines.add(new SuzukiServiceBillParser.OcrLine(
                                            line.getText(), left, top, right, bottom));
                                }
                            }
                            SuzukiServiceBillParser.ParsedBill parsed = SuzukiServiceBillParser.parse(lines);
                            DebugLogger.i(TAG, "OCR extracted " + lines.size() + " lines -> "
                                    + parsed.items.size() + " items, net=" + parsed.netTotalAmount);
                            callback.onSuccess(parsed);
                        } catch (Exception e) {
                            DebugLogger.e(TAG, "Error parsing OCR text", e);
                            callback.onError("Failed to parse bill text: " + e.getMessage());
                        } finally {
                            recognizer.close();
                            bitmap.recycle();
                        }
                    })
                    .addOnFailureListener(e -> {
                        DebugLogger.e(TAG, "ML Kit OCR failed", e);
                        recognizer.close();
                        bitmap.recycle();
                        callback.onError("OCR failed: " + e.getMessage());
                    });
        });
    }
}
