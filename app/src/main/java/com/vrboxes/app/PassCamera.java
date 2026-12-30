package com.vrboxes.app;

import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** The back camera, so the real world can be seen inside the headset. */
class PassCamera {

    private static final int[] WIDTHS = {640, 1280, 1920};  // all 4:3

    private final Context context;
    private final Consumer<String> say;
    private final HandlerThread thread = new HandlerThread("camera");
    private final Handler handler;

    // Everything below is only touched on the camera thread
    private SurfaceTexture texture;
    private boolean wanted, opening;
    private CameraDevice device;
    private CameraCaptureSession session;
    private CaptureRequest.Builder request;
    private volatile CameraCharacteristics about;
    private Surface preview;
    private ImageReader photos, frames;
    private HandTracker hands;
    private volatile int upright;  // turn that makes the small pictures stand upright

    /** phone is how far the phone and the chosen view are turned, in degrees. */
    int sensorTurn(int phone) {
        CameraCharacteristics c = about;
        Integer sensor = c == null ? null : c.get(CameraCharacteristics.SENSOR_ORIENTATION);
        upright = ((sensor == null ? 90 : sensor) - phone + 720) % 360;
        return upright;
    }
    private int quality = 1, fps = 30, zoom = 10, light = 0, degrees = 0;
    private boolean torch;

    PassCamera(Context context, Consumer<String> say) {
        this.context = context;
        this.say = say;
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** Starts showing into this texture, or stops when it is null. */
    void show(SurfaceTexture target) {
        handler.post(() -> {
            wanted = target != null;
            if (!wanted) {
                close();
                torch = false;
            } else if (texture != target) {
                close();
                texture = target;
                open();
            } else if (device == null) {
                open();
            }
        });
    }

    /** zoom is in tenths, light is in camera exposure steps. */
    void set(int newQuality, int newFps, int newZoom, int newLight) {
        handler.post(() -> {
            boolean restart = newQuality != quality;
            quality = newQuality;
            fps = newFps;
            zoom = newZoom;
            light = newLight;
            if (restart && device != null) {
                close();
                open();
            } else {
                repeat();
            }
        });
    }

    /** Gives the tracker small pictures, or stops when it is null. */
    void hands(HandTracker tracker) {
        handler.post(() -> {
            if (hands == tracker) return;
            hands = tracker;
            if (device != null) {
                close();
                open();
            }
        });
    }

    private void look(ImageReader reader) {
        try (Image image = reader.acquireLatestImage()) {
            HandTracker tracker = hands;
            if (image == null || tracker == null || tracker.busy) return;
            tracker.look(small(image, upright));
        } catch (IllegalStateException e) {
            // the reader was closed while the picture was on its way
        }
    }

    /** A 320 pixel wide upright colour copy of a camera picture. */
    static Bitmap small(Image image, int degrees) {
        int step = Math.max(1, image.getWidth() / 320);
        int w = image.getWidth() / step, h = image.getHeight() / step;
        boolean sideways = degrees == 90 || degrees == 270;
        int outW = sideways ? h : w, outH = sideways ? w : h;
        Image.Plane[] planes = image.getPlanes();
        ByteBuffer ys = planes[0].getBuffer(), us = planes[1].getBuffer(),
                vs = planes[2].getBuffer();
        int yRow = planes[0].getRowStride(), yPixel = planes[0].getPixelStride();
        int cRow = planes[1].getRowStride(), cPixel = planes[1].getPixelStride();
        int[] colours = new int[outW * outH];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sx = x * step, sy = y * step;
                int light = ys.get(sy * yRow + sx * yPixel) & 0xff;
                int c = (sy / 2) * cRow + (sx / 2) * cPixel;
                int u = (us.get(c) & 0xff) - 128, v = (vs.get(c) & 0xff) - 128;
                int r = Math.max(0, Math.min(255, light + (1436 * v >> 10)));
                int g = Math.max(0, Math.min(255, light - (352 * u + 731 * v >> 10)));
                int b = Math.max(0, Math.min(255, light + (1815 * u >> 10)));
                int dx = x, dy = y;
                if (degrees == 90) {
                    dx = h - 1 - y;
                    dy = x;
                } else if (degrees == 180) {
                    dx = w - 1 - x;
                    dy = h - 1 - y;
                } else if (degrees == 270) {
                    dx = y;
                    dy = w - 1 - x;
                }
                colours[dy * outW + dx] = 0xff000000 | r << 16 | g << 8 | b;
            }
        }
        return Bitmap.createBitmap(colours, outW, outH, Bitmap.Config.ARGB_8888);
    }

    void torch(boolean on) {
        handler.post(() -> {
            torch = on;
            repeat();
        });
    }

    /** turned is how far the phone is rotated from upright, in degrees. */
    void photo(int turned) {
        handler.post(() -> {
            if (device == null || session == null || photos == null) {
                say.accept("شغّل الكاميرا أولاً");
                return;
            }
            try {
                CaptureRequest.Builder still =
                        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                still.addTarget(photos.getSurface());
                settings(still);
                Integer sensor = about.get(CameraCharacteristics.SENSOR_ORIENTATION);
                degrees = ((sensor == null ? 90 : sensor) - turned + 360) % 360;
                still.set(CaptureRequest.JPEG_ORIENTATION, degrees);
                session.capture(still.build(), null, handler);
            } catch (CameraAccessException | IllegalStateException e) {
                say.accept("ما گدرت أصوّر");
            }
        });
    }

    void quit() {
        handler.post(() -> {
            wanted = false;
            close();
            thread.quitSafely();
        });
    }

    @SuppressLint("MissingPermission")  // asked for by the activity before this
    private void open() {
        if (!wanted || opening || device != null || texture == null) return;
        CameraManager manager = context.getSystemService(CameraManager.class);
        try {
            String back = null;
            for (String id : manager.getCameraIdList()) {
                Integer facing = manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraMetadata.LENS_FACING_BACK) {
                    back = id;
                    break;
                }
            }
            if (back == null) {
                say.accept("ما لگيت كاميرا خلفية");
                return;
            }
            about = manager.getCameraCharacteristics(back);
            opening = true;
            manager.openCamera(back, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    opening = false;
                    device = camera;
                    if (wanted) start();
                    else close();
                }

                @Override public void onDisconnected(CameraDevice camera) {
                    lost(camera);
                }

                @Override public void onError(CameraDevice camera, int error) {
                    lost(camera);
                }
            }, handler);
        } catch (CameraAccessException | SecurityException e) {
            opening = false;
            say.accept("ما گدرت أفتح الكاميرا");
        }
    }

    /** Another app took the camera; try again a little later. */
    private void lost(CameraDevice camera) {
        opening = false;
        camera.close();
        if (device == camera) device = null;
        close();
        handler.postDelayed(this::open, 3000);
    }

    private static Size pick(Size[] sizes, int width) {
        Size best = null;
        for (Size s : sizes) {
            if (s.getWidth() * 3 != s.getHeight() * 4) continue;
            if (best == null || Math.abs(s.getWidth() - width)
                    < Math.abs(best.getWidth() - width)) best = s;
        }
        return best != null ? best : sizes[0];
    }

    private void start() {
        try {
            StreamConfigurationMap map =
                    about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size = pick(map.getOutputSizes(SurfaceTexture.class), WIDTHS[quality]);
            Size still = pick(map.getOutputSizes(ImageFormat.JPEG), 4000);
            texture.setDefaultBufferSize(size.getWidth(), size.getHeight());
            preview = new Surface(texture);
            photos = ImageReader.newInstance(still.getWidth(), still.getHeight(),
                    ImageFormat.JPEG, 2);
            photos.setOnImageAvailableListener(this::save, handler);
            CameraDevice current = device;
            List<Surface> outputs = new ArrayList<>(Arrays.asList(preview, photos.getSurface()));
            if (hands != null) {
                Size tiny = pick(map.getOutputSizes(ImageFormat.YUV_420_888), 640);
                frames = ImageReader.newInstance(tiny.getWidth(), tiny.getHeight(),
                        ImageFormat.YUV_420_888, 2);
                frames.setOnImageAvailableListener(this::look, handler);
                outputs.add(frames.getSurface());
            }
            current.createCaptureSession(outputs,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession made) {
                            if (device != current) return;
                            session = made;
                            try {
                                request = current.createCaptureRequest(
                                        CameraDevice.TEMPLATE_PREVIEW);
                                request.addTarget(preview);
                                if (frames != null) request.addTarget(frames.getSurface());
                                repeat();
                            } catch (CameraAccessException | IllegalStateException e) {
                                say.accept("ما گدرت أشغّل الكاميرا");
                            }
                        }

                        @Override public void onConfigureFailed(CameraCaptureSession made) {
                            say.accept("الكاميرا ما قبلت هاي الدقة، جرّب غيرها");
                        }
                    }, handler);
        } catch (CameraAccessException | RuntimeException e) {
            say.accept("ما گدرت أشغّل الكاميرا");
        }
    }

    private void settings(CaptureRequest.Builder builder) {
        builder.set(CaptureRequest.CONTROL_AF_MODE,
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
        Range<Float> zooms = about.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        if (zooms != null) builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zooms.clamp(zoom / 10f));
        Range<Integer> lights = about.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        if (lights != null) {
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, lights.clamp(light));
        }
        builder.set(CaptureRequest.FLASH_MODE, torch
                ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);
    }

    private void repeat() {
        if (session == null || request == null) return;
        try {
            settings(request);
            // The nearest speed the camera offers
            Range<Integer> best = null;
            Range<Integer>[] rates =
                    about.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (rates != null) {
                for (Range<Integer> r : rates) {
                    if (best == null
                            || Math.abs(r.getUpper() - fps) < Math.abs(best.getUpper() - fps)
                            || (r.getUpper().equals(best.getUpper())
                            && r.getLower() > best.getLower())) best = r;
                }
            }
            if (best != null) request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, best);
            session.setRepeatingRequest(request.build(), null, handler);
        } catch (CameraAccessException | IllegalStateException e) {
            say.accept("ما گدرت أغيّر إعداد الكاميرا");
        }
    }

    private void save(ImageReader reader) {
        try (Image image = reader.acquireLatestImage()) {
            if (image == null) return;
            ByteBuffer data = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME,
                    "vrboxes-" + System.currentTimeMillis() + ".jpg");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/VR Boxes");
            Uri uri = context.getContentResolver()
                    .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
                out.write(bytes);
            }
            say.accept("انحفظت الصورة بالمعرض");
        } catch (Exception e) {
            say.accept("ما گدرت أحفظ الصورة");
        }
    }

    private void close() {
        if (session != null) session.close();
        session = null;
        request = null;
        if (device != null) device.close();
        device = null;
        if (preview != null) preview.release();
        preview = null;
        if (photos != null) photos.close();
        photos = null;
        if (frames != null) frames.close();
        frames = null;
    }
}
