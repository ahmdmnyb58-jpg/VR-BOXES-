package com.vrboxes.app;

import android.app.Activity;
import android.media.Image;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;

import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Camera;
import com.google.ar.core.CameraConfig;
import com.google.ar.core.CameraConfigFilter;
import com.google.ar.core.Config;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Pose;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;

import java.util.function.Consumer;

/**
 * Follows where the phone is in the room, with Google's ARCore. While it runs it owns
 * the camera, so it also supplies the camera picture and the hand tracker's pictures.
 */
class Motion {

    private final Activity activity;
    private final Consumer<String> say;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Session session;
    private boolean wanted, running, askedInstall = true;
    private HandTracker hands;
    volatile int upright;  // turn that makes the camera pictures stand upright

    // Filled by update(), read by the drawing thread only
    float aspect = 4f / 3f;
    final float[] matrix = new float[16];  // from the upright picture to the texture
    final float[] position = new float[3];
    float heading;
    boolean tracked;

    Motion(Activity activity, Consumer<String> say) {
        this.activity = activity;
        this.say = say;
    }

    synchronized void start(HandTracker tracker) {
        hands = tracker;
        if (wanted) return;
        wanted = true;
        // the ordinary camera needs a moment to let go
        handler.postDelayed(() -> resume(4), 700);
    }

    private synchronized void resume(int tries) {
        if (!wanted || running) return;
        try {
            if (session == null) {
                if (ArCoreApk.getInstance().requestInstall(activity, askedInstall)
                        == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    askedInstall = false;
                    wanted = false;
                    say.accept("ثبّت خدمات الواقع المعزز من گوگل، وبعدين ارجع للتطبيق");
                    return;
                }
                session = new Session(activity);
                configure();
            }
            session.resume();
            running = true;
        } catch (Exception e) {
            if (tries > 0) {
                handler.postDelayed(() -> resume(tries - 1), 800);
            } else {
                wanted = false;
                say.accept("تتبّع الحركة ما اشتغل: " + e.getClass().getSimpleName());
            }
        }
    }

    /** A camera mode whose two pictures have the same shape, 4:3 if there is one. */
    private void configure() {
        CameraConfig chosen = null;
        float best = Float.MAX_VALUE;
        for (CameraConfig c : session.getSupportedCameraConfigs(new CameraConfigFilter(session))) {
            Size picture = c.getImageSize(), texture = c.getTextureSize();
            float shape = (float) picture.getWidth() / picture.getHeight();
            float other = (float) texture.getWidth() / texture.getHeight();
            float score = Math.abs(shape - other) * 10 + Math.abs(shape - 4f / 3f);
            if (score < best) {
                best = score;
                chosen = c;
            }
        }
        if (chosen != null) {
            session.setCameraConfig(chosen);
            aspect = (float) chosen.getImageSize().getWidth() / chosen.getImageSize().getHeight();
        }
        Config config = new Config(session);
        config.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
        config.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED);
        config.setLightEstimationMode(Config.LightEstimationMode.DISABLED);
        config.setFocusMode(Config.FocusMode.AUTO);
        session.configure(config);
    }

    synchronized void stop() {
        wanted = false;
        tracked = false;
        if (running) session.pause();
        running = false;
    }

    synchronized void close() {
        stop();
        if (session != null) session.close();
        session = null;
    }

    /** Called on the drawing thread; false while ARCore is not running. */
    synchronized boolean update(int textureId) {
        if (!running) return false;
        try {
            session.setCameraTextureName(textureId);
            Frame frame = session.update();
            // Three corners of the upright picture tell how it lies on the texture
            float[] from = {0, 1, 1, 1, 0, 0};
            float[] to = new float[6];
            frame.transformCoordinates2d(Coordinates2d.IMAGE_NORMALIZED, from,
                    Coordinates2d.TEXTURE_NORMALIZED, to);
            java.util.Arrays.fill(matrix, 0);
            matrix[0] = to[2] - to[0];
            matrix[1] = to[3] - to[1];
            matrix[4] = to[4] - to[0];
            matrix[5] = to[5] - to[1];
            matrix[10] = matrix[15] = 1;
            matrix[12] = to[0];
            matrix[13] = to[1];

            Camera camera = frame.getCamera();
            tracked = camera.getTrackingState() == TrackingState.TRACKING;
            if (tracked) {
                Pose pose = camera.getPose();
                position[0] = pose.tx();
                position[1] = pose.ty();
                position[2] = pose.tz();
                float[] behind = pose.getZAxis();  // the camera looks the other way
                heading = (float) Math.atan2(-behind[0], behind[2]);
            }
            HandTracker tracker = hands;
            if (tracker != null && !tracker.busy) {
                try (Image image = frame.acquireCameraImage()) {
                    tracker.look(PassCamera.small(image, upright));
                } catch (Exception notReady) {
                    // no picture for this frame
                }
            }
            return true;
        } catch (Exception e) {
            tracked = false;
            return false;
        }
    }
}
