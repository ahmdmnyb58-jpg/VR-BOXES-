package com.vrboxes.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;

import java.util.List;
import java.util.function.Consumer;

/** Finds one hand in the camera's pictures: 21 points, with MediaPipe on the phone. */
class HandTracker {

    private final Context context;
    private final Consumer<float[]> found;
    private final Consumer<String> say;
    private final HandlerThread thread = new HandlerThread("hand");
    private final Handler handler;
    private HandLandmarker landmarker;
    private boolean broken;
    private long lastTime;
    volatile boolean busy;

    /** found gets x,y pairs as parts of the picture, or null when there is no hand. */
    HandTracker(Context context, Consumer<float[]> found, Consumer<String> say) {
        this.context = context;
        this.found = found;
        this.say = say;
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    void look(Bitmap picture) {
        busy = true;
        handler.post(() -> {
            try {
                find(picture);
            } finally {
                picture.recycle();
                busy = false;
            }
        });
    }

    private void find(Bitmap picture) {
        if (broken) return;
        try {
            if (landmarker == null) {
                landmarker = HandLandmarker.createFromOptions(context,
                        HandLandmarker.HandLandmarkerOptions.builder()
                                .setBaseOptions(BaseOptions.builder()
                                        .setModelAssetPath("hand_landmarker.task").build())
                                .setRunningMode(RunningMode.VIDEO)
                                .setNumHands(1)
                                .build());
            }
            // the times given to the video mode must always grow
            lastTime = Math.max(lastTime + 1, SystemClock.uptimeMillis());
            HandLandmarkerResult result = landmarker.detectForVideo(
                    new BitmapImageBuilder(picture).build(), lastTime);
            if (result.landmarks().isEmpty()) {
                found.accept(null);
                return;
            }
            List<NormalizedLandmark> hand = result.landmarks().get(0);
            float[] points = new float[42];
            for (int i = 0; i < 21; i++) {
                points[i * 2] = hand.get(i).x();
                points[i * 2 + 1] = hand.get(i).y();
            }
            found.accept(points);
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            broken = true;
            found.accept(null);
            say.accept("تتبّع اليد ما اشتغل على هذا التلفون");
        }
    }

    void quit() {
        handler.post(() -> {
            if (landmarker != null) landmarker.close();
            thread.quitSafely();
        });
    }
}
