package com.vrboxes.app;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int PER_PAGE = 9;  // a row of 5 and a row of 4
    // These appear first in the menu
    private static final List<String> FAVOURITES = Arrays.asList(
            "com.google.android.youtube", "com.instagram.android", "com.zhiliaoapp.musically",
            "com.whatsapp", "com.openai.chatgpt", "com.google.android.apps.bard",
            "com.anthropic.claude", "com.android.chrome", "com.hihonor.photos",
            "com.google.android.apps.photos", "com.facebook.katana");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<ResolveInfo> apps = new ArrayList<>();

    private GLSurfaceView view;
    private VrRenderer renderer;
    private IVrService service;
    private Surface[] surfaces;
    // Package shown in each window, and the windows from newest to oldest
    private final String[] slots = new String[VrRenderer.WINDOWS];
    private final List<Integer> order = new ArrayList<>();
    private int page;
    private static final int APPS = 0, PLACE = 1, CONTROL = 2, LENS = 3, SCREEN = 4,
            SETTINGS = 5, SOUND = 6, HEAT = 7, SHORTCUTS = 8, DEVICE = 9, KEYBOARD = 10, CREDITS = 11,
            CAMERA = 12;
    private int sheet;  // page inside a settings tab
    private int quality, fps, clarity, theme;
    private int dwell, mouseSpeed, padSpeed;
    private int ink, muted, panelColour, buttonColour;
    private float anchorX = -1, anchorY;
    private long anchorTime;
    private boolean dwelled;
    private final int[] slotWidth = new int[VrRenderer.WINDOWS];
    private final int[] slotHeight = new int[VrRenderer.WINDOWS];
    private final int[] slotDpi = new int[VrRenderer.WINDOWS];
    private String place;
    private final java.util.Map<String, Bitmap> thumbnails = new java.util.HashMap<>();
    // Resizing a window by an edge or a corner
    private boolean resizeX, resizeY, swallow;
    private float grabX, grabY, startWide, startHigh;
    // Typing
    private String typed = "";
    private Ambience ambience;
    private PassCamera camera;
    private HandTracker hands;
    private Motion walking;
    private boolean motionOn;
    private boolean handOn, handPinch, handOver, pinching;
    private int handLook, handSpeed;
    private long handSeen;
    private float[] handSmooth, pinchStart;
    private android.graphics.SurfaceTexture cameraTarget;
    private boolean started, torch;
    private int camQuality, camFps, camZoom, camLight, camSize, camTurn;
    private int ambienceLevel;
    private volatile boolean gameMode;
    private boolean pinned;
    private String barFor;  // the app the bar was drawn for
    private final boolean[] enlarged = new boolean[VrRenderer.WINDOWS];
    // Apps made for upright screens, opened as their computer site to be wide
    private static final java.util.Map<String, String> SITES = new java.util.HashMap<>();
    static {
        SITES.put("com.zhiliaoapp.musically", "https://www.tiktok.com/foryou");
        SITES.put("com.ss.android.ugc.trill", "https://www.tiktok.com/foryou");
        SITES.put("com.instagram.android", "https://www.instagram.com/");
        SITES.put("com.facebook.katana", "https://www.facebook.com/");
        SITES.put("com.facebook.lite", "https://www.facebook.com/");
        SITES.put("com.snapchat.android", "https://web.snapchat.com/");
    }
    private boolean resumed;
    private float rightStick;
    private long lastScroll;
    private String lastInput = "ماكو شي لحد هسه";
    // These open upright unless chosen otherwise
    private static final List<String> UPRIGHT = Arrays.asList(
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.instagram.android",
            "com.facebook.katana", "com.facebook.lite", "com.snapchat.android");
    private int typingSlot, language;
    private android.speech.SpeechRecognizer recognizer;

    /** name, title, weather effect, colour */
    private static final Object[][] PLACES = {
            {"camera", "غرفتك", 0, 1f, 1f, 1f},
            {"cinema", "سينما مظلمة", 0, 1f, 1f, 1f},
            {"campfire", "نار في ليلة ممطرة", 5, 1f, 1f, 1f},
            {"rainforest", "مطر في الغابة", 1, 0.75f, 0.8f, 0.85f},
            {"storm", "عاصفة رعدية", 4, 0.4f, 0.42f, 0.5f},
            {"desertnight", "ليلة في الصحراء", 0, 0.8f, 0.85f, 1f},
            {"snownight", "ليلة ثلجية", 2, 0.45f, 0.52f, 0.7f},
            {"sandstorm", "عاصفة رملية", 3, 1f, 0.9f, 0.75f},
            {"forest", "غابة", 0, 1f, 1f, 1f},
            {"beach", "شاطئ", 0, 1f, 1f, 1f},
            {"sunrise", "شروق البحر", 0, 1f, 1f, 1f},
            {"lake", "بحيرة", 0, 1f, 1f, 1f},
            {"stars", "ليل النجوم", 0, 1f, 1f, 1f},
            {"lounge", "صالة فخمة", 0, 1f, 1f, 1f},
    };
    private static final int ACCENT = 0xff2ec4a6;
    private int tab = APPS;

    /** A clickable area of the menu, in menu bitmap pixels. */
    private static class Hit {
        final android.graphics.RectF area;
        final Runnable action;
        Hit(float l, float t, float r, float b, Runnable action) {
            area = new android.graphics.RectF(l, t, r, b);
            this.action = action;
        }
    }
    private final List<Hit> hits = new ArrayList<>();
    private int curve, brightness;

    private boolean headTracking;
    private SensorManager sensors;
    private Sensor rotationSensor;
    private float yawNow, yawCentre;
    private int moving = -1;  // the window being carried by the head
    private boolean headPointer, touchOn, devicesOn;
    private boolean needCentre = true;

    // Lens settings, in the order shown on screen
    private static final String[] NAMES = {"المسافة بين العينين", "حجم الصورة",
            "ارتفاع الصورة", "انحناء العدسة"};
    private static final String[] KEYS = {"separation", "size", "lift", "distortion"};
    private static final int[] DEFAULTS = {0, 100, 0, 20};
    private static final int[] MIN = {-30, 50, -30, 0};
    private static final int[] MAX = {30, 150, 30, 60};
    private final int[] lens = new int[4];

    private boolean pressed;
    private float pressX, pressY;
    private float stickX, stickY;
    private float lastTouchX, lastTouchY, touchTravel;

    private final Shizuku.UserServiceArgs serviceArgs = new Shizuku.UserServiceArgs(
            new ComponentName("com.vrboxes.app", VrService.class.getName()))
            .daemon(false).processNameSuffix("vr").version(8);

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IVrService.Stub.asInterface(binder);
            restoreWindows();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private final Shizuku.OnBinderReceivedListener binderListener = this::connect;
    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (code, result) -> {
                if (result == PackageManager.PERMISSION_GRANTED) connect();
                else message("لازم توافق على إذن Shizuku");
            };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        renderer = new VrRenderer(s -> handler.post(() -> {
            surfaces = s;
            restoreWindows();
        }), this::scenery);
        view = new GLSurfaceView(this) {
            @Override public boolean onCapturedPointerEvent(MotionEvent event) {
                return mouse(event);
            }
        };
        renderer.onCamera = texture -> handler.post(() -> {
            cameraTarget = texture;
            updateCamera();
        });
        camera = new PassCamera(this, this::message);
        walking = new Motion(this, this::message);
        hands = new HandTracker(this, points -> handler.post(() -> onHand(points)), this::message);
        view.setEGLContextClientVersion(2);
        view.setPreserveEGLContextOnPause(true);
        view.setRenderer(renderer);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        setContentView(view);

        sensors = getSystemService(SensorManager.class);
        rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        ambience = new Ambience(getAssets(), () -> renderer.flash(),
                () -> renderer == null ? 0f : renderer.yaw);
        drawLauncher();
        loadSettings();
        loadApps();
        drawMenu();

        Shizuku.addRequestPermissionResultListener(permissionListener);
        Shizuku.addBinderReceivedListenerSticky(binderListener);
        if (!Shizuku.pingBinder()) message("شغّل Shizuku أولاً وبعدين افتح التطبيق");
        handler.post(stickLoop);
    }

    private void connect() {
        if (service != null) return;
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
            return;
        }
        Shizuku.bindUserService(serviceArgs, connection);
    }

    /** Reconnects open windows after the drawing surface was recreated. */
    private void restoreWindows() {
        IVrService s = service;
        Surface[] targets = surfaces;
        if (s == null || targets == null) return;
        for (int slot : order) {
            worker.execute(() -> {
                try {
                    s.createDisplay(slot, targets[slot], slotWidth[slot],
                            slotHeight[slot], slotDpi[slot]);
                } catch (Exception e) {
                    message(e.toString());
                }
            });
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        view.onResume();
        updateCamera();
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) {
            insets.hide(WindowInsets.Type.systemBars());
            insets.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        ambience.start();
        started = true;
        updateCamera();
        if (rotationSensor != null) {
            sensors.registerListener(headListener, rotationSensor,
                    SensorManager.SENSOR_DELAY_GAME);
        }
    }

    @Override protected void onStop() {
        sensors.unregisterListener(headListener);
        ambience.stop();
        started = false;
        updateCamera();
        super.onStop();
    }

    @Override protected void onPause() {
        resumed = false;
        view.onPause();
        walking.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        Shizuku.removeBinderReceivedListener(binderListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        if (service != null) Shizuku.unbindUserService(serviceArgs, connection, true);
        worker.shutdown();
        camera.quit();
        walking.close();
        hands.quit();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) {
            view.requestFocus();
            view.requestPointerCapture();
        } else {
            // An app that just started tends to take the controller with it
            handler.removeCallbacks(reclaim);
            handler.postDelayed(reclaim, 400);
        }
    }

    /** A connected controller, mouse or keyboard only reaches the focused screen. */
    private boolean needsFocus() {
        if (!devicesOn) return false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device == null || device.isVirtual() || !device.isExternal()) continue;
            if ((device.getSources() & (InputDevice.SOURCE_GAMEPAD | InputDevice.SOURCE_JOYSTICK
                    | InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_DPAD
                    | InputDevice.SOURCE_KEYBOARD)
                    & ~InputDevice.SOURCE_CLASS_BUTTON) != 0) return true;
        }
        return false;
    }

    private final Runnable reclaim = () -> {
        if (resumed && !gameMode && !order.isEmpty() && !hasWindowFocus() && service != null
                && needsFocus()) {
            send(s -> { });
        }
    };

    // ---------- Head tracking ----------

    private final SensorEventListener headListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent event) {
            if (!headTracking) return;
            float[] now = new float[9];
            SensorManager.getRotationMatrixFromVector(now, event.values);
            // Direction out of the back of the phone, in world axes (z is up)
            float x = -now[2], y = -now[5], z = -now[8];
            yawNow = (float) Math.atan2(x, y);
            if (needCentre) {
                yawCentre = yawNow;
                needCentre = false;
            }
            float yaw = wrap(yawNow - yawCentre);
            float pitch = (float) Math.asin(Math.max(-1f, Math.min(1f, z)));
            if (pinned) {  // everything keeps its place in front of the eyes
                float turned = wrap(yaw - renderer.yaw), raised = pitch - renderer.pitch;
                for (int i = 0; i < slots.length; i++) {
                    renderer.angle[i] = wrap(renderer.angle[i] + turned);
                    renderer.tilt[i] += raised;
                }
                renderer.menuYaw = wrap(renderer.menuYaw + turned);
                renderer.menuPitch += raised;
            }
            renderer.yaw = yaw;
            renderer.pitch = pitch;
            if (moving >= 0) {
                float[] here = renderer.placed(renderer.yaw, renderer.pitch);
                renderer.angle[moving] = here[0];
                renderer.tilt[moving] = here[1];
            }
            followGaze();
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    private static float wrap(float radians) {
        return (float) Math.atan2(Math.sin(radians), Math.cos(radians));
    }

    // ---------- Windows ----------

    /** The window being looked at gets the cursor. */
    private void followGaze() {
        renderer.single = !headTracking || rotationSensor == null;
        if (renderer.single || pressed || moving >= 0 || renderer.resizing || order.isEmpty()) return;
        float best = Float.MAX_VALUE;
        for (int slot : order) {
            float[] from = renderer.seen(renderer.angle[slot], renderer.tilt[slot]);
            float distance = (float) Math.hypot(wrap(from[0] - renderer.yaw),
                    from[1] - renderer.pitch);
            if (distance < best) {
                best = distance;
                renderer.active = slot;
            }
        }
    }

    private void place(int slot, float turn) {
        float[] here = renderer.placed(wrap(renderer.yaw + turn), renderer.pitch);
        renderer.angle[slot] = here[0];
        renderer.tilt[slot] = here[1];
    }

    /** Puts a window where you are looking and moves others out of its way. */
    private void bringHere(int slot) {
        stopMoving();
        order.remove(Integer.valueOf(slot));
        order.add(0, slot);
        place(slot, 0f);
        float side = 1.25f;
        for (int other : order) {
            if (other == slot) continue;
            if (Math.abs(wrap(renderer.angle[other] - renderer.yaw)) < 1f) {
                place(other, side);
                side = -side;
            }
        }
        refreshWindows();
        renderer.active = slot;
    }

    /** Everything comes back in front of you: the window in use in the middle. */
    private void gather() {
        placeMenu();
        if (order.isEmpty()) return;
        int main = slots[renderer.active] != null ? renderer.active : order.get(0);
        stopMoving();
        place(main, 0f);
        float side = 1.25f;
        for (int other : order) {
            if (other == main) continue;
            place(other, side);
            side = -side;
        }
        renderer.active = main;
    }

    private void refreshWindows() {
        for (int i = 0; i < slots.length; i++) renderer.open[i] = slots[i] != null;
        ambience.duck = !order.isEmpty();
    }

    private void startMoving() {
        if (!headTracking || rotationSensor == null) {
            message("شغّل الجيروسكوب من تبويب التحكم حتى تحرك الشباك");
            return;
        }
        moving = renderer.active;
        drawBar();
    }

    private void placeMenu() {
        float[] here = renderer.placed(renderer.yaw, renderer.pitch);
        renderer.menuYaw = here[0];
        renderer.menuPitch = here[1];
    }

    private void stopMoving() {
        if (moving < 0) return;
        moving = -1;
        drawBar();
    }

    private void closeWindow(int slot) {
        leaveGame();
        stopMoving();
        renderer.resizing = false;
        slots[slot] = null;
        order.remove(Integer.valueOf(slot));
        refreshWindows();
        if (!order.isEmpty()) renderer.active = order.get(0);
        followGaze();
        send(s -> s.close(slot));
        if (order.isEmpty()) showMenu(false);
    }

    // ---------- Menu ----------

    private void loadApps() {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : getPackageManager().queryIntentActivities(intent, 0)) {
            if (!info.activityInfo.packageName.equals(getPackageName())) apps.add(info);
        }
        apps.sort((a, b) -> {
            int ra = rank(a), rb = rank(b);
            if (ra != rb) return ra - rb;
            return label(a).compareToIgnoreCase(label(b));
        });
    }

    private int rank(ResolveInfo info) {
        int i = FAVOURITES.indexOf(info.activityInfo.packageName);
        return i < 0 ? FAVOURITES.size() : i;
    }

    private String label(ResolveInfo info) {
        return info.loadLabel(getPackageManager()).toString();
    }

    private Paint paint(int colour) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(colour);
        return p;
    }

    private void label(Canvas canvas, String text, float x, float y, float size) {
        label(canvas, text, x, y, size, ink);
    }

    private void label(Canvas canvas, String text, float x, float y, float size, int colour) {
        Paint p = paint(colour);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(text, x, y, p);
    }

    private void button(Canvas canvas, String text, float l, float t, float r, float b,
                        boolean selected, Runnable action) {
        float round = (b - t) / 2;
        canvas.drawRoundRect(l, t, r, b, round, round,
                paint(selected ? ACCENT : buttonColour));
        label(canvas, text, (l + r) / 2, (t + b) / 2 + 13, 36, selected ? Color.WHITE : ink);
        hits.add(new Hit(l, t, r, b, action));
    }

    /** A see-through panel with a light edge, like glass. */
    private void glass(Canvas canvas, float l, float t, float r, float b, float round) {
        canvas.drawRoundRect(l, t, r, b, round, round,
                paint((panelColour & 0x00ffffff) | 0x80000000));
        Paint shine = paint(Color.WHITE);
        shine.setShader(new android.graphics.LinearGradient(0, t, 0, b,
                new int[]{0x30ffffff, 0x08ffffff, 0x14ffffff}, new float[]{0f, 0.5f, 1f},
                android.graphics.Shader.TileMode.CLAMP));
        canvas.drawRoundRect(l, t, r, b, round, round, shine);
        Paint edge = paint(0x66ffffff);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2);
        canvas.drawRoundRect(l + 1, t + 1, r - 1, b - 1, round, round, edge);
    }

    private void drawMenu() {
        Bitmap bitmap = Bitmap.createBitmap(VrRenderer.WIDTH, VrRenderer.MENU_HEIGHT,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        hits.clear();
        if (tab == KEYBOARD) {
            drawKeyboard(canvas);
            renderer.menu = bitmap;
            return;
        }
        drawToolbar(canvas);
        if (tab == APPS) drawApps(canvas);
        else drawPanel(canvas);
        if (tab >= SOUND) pill(canvas, "رجوع", 0, 500, 900, 780, 980, () -> show(SETTINGS, 1));
        if (hovered != null && renderer.showMenu) lift(bitmap, canvas, hovered);
        renderer.menu = bitmap;
    }

    private static final int GLASS = 0xcc2b2c31, DARK = 0xff16171b;

    private void pane(Canvas canvas, float l, float t, float r, float b, float round) {
        canvas.drawRoundRect(l, t, r, b, round, round, paint(GLASS));
        Paint edge = paint(0x3cffffff);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2);
        canvas.drawRoundRect(l + 1, t + 1, r - 1, b - 1, round, round, edge);
    }

    /** A rounded button with a small drawing beside its words. */
    private void pill(Canvas canvas, String text, int icon, float l, float t, float r, float b,
                      Runnable action) {
        pane(canvas, l, t, r, b, (b - t) / 2);
        float y = (t + b) / 2;
        label(canvas, text, (l + r) / 2 + (icon == 0 ? 0 : 18), y + 11, 32, Color.WHITE);
        Paint p = outline(Color.WHITE);
        p.setStrokeWidth(4);
        if (icon == 1) {  // leaving
            float x = r - 45;
            canvas.drawLine(x - 4, y, x + 18, y, p);
            canvas.drawLine(x + 10, y - 9, x + 19, y, p);
            canvas.drawLine(x + 10, y + 9, x + 19, y, p);
            canvas.drawLine(x - 14, y - 15, x - 14, y + 15, p);
            canvas.drawLine(x - 14, y - 15, x, y - 15, p);
            canvas.drawLine(x - 14, y + 15, x, y + 15, p);
        } else if (icon == 2) {  // a target
            float x = r - 40;
            canvas.drawCircle(x, y, 13, p);
            canvas.drawCircle(x, y, 3, p);
            for (int i = -1; i <= 1; i += 2) {
                canvas.drawLine(x + i * 13, y, x + i * 19, y, p);
                canvas.drawLine(x, y + i * 13, x, y + i * 19, p);
            }
        }
        hits.add(new Hit(l, t, r, b, action));
    }

    private void drawToolbar(Canvas canvas) {
        pane(canvas, 290, 40, 990, 150, 55);
        // Right to left: apps, places, control, settings, screen
        int[] tabs = {APPS, PLACE, CONTROL, SETTINGS, SCREEN};
        for (int i = 0; i < tabs.length; i++) {
            int id = tabs[i];
            float cx = 920 - i * 108;
            boolean selected = tab == id || (id == SETTINGS && tab >= SOUND)
                    || (id == SCREEN && tab == LENS);
            if (selected) canvas.drawCircle(cx, 95, 43, paint(0x40ffffff));
            canvas.save();
            canvas.scale(0.72f, 0.72f, cx, 95);
            drawSymbol(canvas, id, cx, 95, Color.WHITE);
            canvas.restore();
            hits.add(new Hit(cx - 54, 40, cx + 54, 150, () -> {
                // pressing the lit icon again opens what has no icon of its own
                if (id == CONTROL && tab == CONTROL) show(CONTROL, 1 - sheet);
                else if (id == SETTINGS && tab == SETTINGS) show(SETTINGS, 1 - sheet);
                else if (id == SCREEN && tab == SCREEN) show(LENS, 0);
                else show(id, 0);
            }));
        }
        canvas.drawRect(432, 66, 434, 124, paint(0x50ffffff));
        int level = getSystemService(android.os.BatteryManager.class)
                .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        Paint p = outline(Color.WHITE);
        p.setStrokeWidth(3);
        canvas.drawRoundRect(346, 68, 388, 88, 5, 5, p);
        canvas.drawRect(389, 73, 394, 83, paint(Color.WHITE));
        canvas.drawRect(350, 72, 350 + 34 * level / 100f, 84, paint(Color.WHITE));
        label(canvas, level + "%", 368, 126, 28, Color.WHITE);
    }

    private void show(int id, int page) {
        tab = id;
        sheet = page;
        drawMenu();
    }

    private void drawSymbol(Canvas canvas, int id, float x, float y, int colour) {
        Paint p = paint(colour);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        if (id == APPS) {
            for (int i = 0; i < 4; i++) {
                float l = x - 24 + (i % 2) * 28, top = y - 24 + (i / 2) * 28;
                canvas.drawRoundRect(l, top, l + 20, top + 20, 5, 5, p);
            }
        } else if (id == PLACE) {  // mountains
            android.graphics.Path hills = new android.graphics.Path();
            hills.moveTo(x - 30, y + 20);
            hills.lineTo(x - 8, y - 22);
            hills.lineTo(x + 6, y + 2);
            hills.lineTo(x + 14, y - 8);
            hills.lineTo(x + 30, y + 20);
            hills.close();
            canvas.drawPath(hills, p);
        } else if (id == CONTROL) {
            gamepadIcon(canvas, x, y, p);
        } else if (id == SETTINGS) {  // sliders
            for (int i = 0; i < 3; i++) {
                float line = y - 20 + i * 20, knob = x + (i == 1 ? 10 : -10);
                canvas.drawLine(x - 26, line, x + 26, line, p);
                canvas.drawCircle(knob, line, 7, p);
            }
        } else if (id == SCREEN) {
            android.graphics.Path shape = curvedShape(x, y, 28, 20, 8);
            canvas.drawPath(shape, p);
        } else {  // two lenses
            canvas.drawCircle(x - 18, y + 4, 14, p);
            canvas.drawCircle(x + 18, y + 4, 14, p);
            canvas.drawLine(x - 5, y, x + 5, y, p);
        }
    }

    private android.graphics.Path curvedShape(float x, float y, float w, float h, float dip) {
        android.graphics.Path path = new android.graphics.Path();
        path.moveTo(x - w, y - h);
        path.quadTo(x, y - h + dip * 2, x + w, y - h);
        path.lineTo(x + w, y + h);
        path.quadTo(x, y + h - dip * 2, x - w, y + h);
        path.close();
        return path;
    }

    // ---------- Environments ----------

    /** The panorama of a place. Called on the drawing thread. */
    private Bitmap scenery(String name) {
        if (name.equals("cinema") || name.equals("camera")) {
            Bitmap black = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            black.eraseColor(0xff020203);
            return black;
        }
        Bitmap photo = asset(name, 1);
        return photo != null ? photo : Scenery.forest();
    }

    private Bitmap asset(String name, int sample) {
        android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
        options.inSampleSize = sample;
        try (java.io.InputStream in = getAssets().open("env/" + name + ".jpg")) {
            return android.graphics.BitmapFactory.decodeStream(in, null, options);
        } catch (IOException e) {
            return null;
        }
    }

    private void applyPlace(String name) {
        for (Object[] p : PLACES) {
            if (!p[0].equals(name)) continue;
            place = name;
            renderer.effect = (Integer) p[2];
            renderer.tint = new float[]{(Float) p[3], (Float) p[4], (Float) p[5]};
            renderer.place = name;
            ambience.scene = name;
            updateCamera();
        }
    }

    private void choosePlace(String name) {
        android.content.SharedPreferences.Editor edit = getPreferences(MODE_PRIVATE).edit();
        if (name.equals("camera") && !place.equals("camera")) edit.putString("before", place);
        edit.putString("place", name).apply();
        applyPlace(name);
        if (name.equals("camera") && !cameraAllowed()) {
            message("طلّع التلفون ووافق على إذن الكاميرا");
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 3);
        }
        drawMenu();
    }

    private boolean cameraAllowed() {
        return checkSelfPermission(android.Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** The camera runs only while it is the chosen place and the app is on screen. */
    private void updateCamera() {
        if (camera == null) return;
        boolean hand = started && handOn && cameraAllowed();
        if (!hand) onHand(null);
        if (started && motionOn && cameraAllowed()) {
            // ARCore takes the camera and passes its pictures on
            camera.hands(null);
            camera.show(null);
            torch = false;
            renderer.motion = walking;
            walking.start(hand ? hands : null);
            return;
        }
        renderer.motion = null;
        walking.stop();
        boolean wanted = hand || (started && "camera".equals(place) && cameraAllowed());
        camera.hands(hand ? hands : null);
        camera.show(wanted ? cameraTarget : null);
        if (!wanted) torch = false;
    }

    private boolean handVisible() {
        return handOn && android.os.SystemClock.uptimeMillis() - handSeen < 400;
    }

    /** Pointing with a pinch: thumb and first finger together is a press. */
    private void onHand(float[] p) {
        if (p == null || !handOn || !started) {
            renderer.hand = null;
            renderer.handPoint = null;
            handSmooth = null;
            pinchStart = null;
            if (pinching) {  // the hand left while holding: nothing is clicked
                pinching = false;
                pressed = false;
                swallow = false;
                handler.removeCallbacks(longPress);
            }
            return;
        }
        handSeen = android.os.SystemClock.uptimeMillis();
        if (handSmooth != null) {
            for (int i = 0; i < p.length; i++) p[i] = handSmooth[i] * 0.4f + p[i] * 0.6f;
        }
        handSmooth = p;
        renderer.hand = p;
        // the camera picture is 4 wide for 3 high
        double palm = Math.hypot((p[18] - p[0]) * 4, (p[19] - p[1]) * 3);
        double gap = Math.hypot((p[16] - p[8]) * 4, (p[17] - p[9]) * 3);
        boolean pinch = gap < palm * (pinching ? 0.55 : 0.32);
        float x = (p[8] + p[16]) / 2, y = (p[9] + p[17]) / 2;
        // the point stays still while the fingers close, until the hand really moves
        if (pinch && !pinching) pinchStart = new float[]{x, y};
        if (!pinch) pinchStart = null;
        if (pinchStart != null) {
            if (Math.hypot(x - pinchStart[0], y - pinchStart[1]) < 0.025) {
                x = pinchStart[0];
                y = pinchStart[1];
            } else {
                pinchStart = null;
            }
        }
        if (!handPinch) {
            renderer.handPoint = new float[]{x, y};
            renderer.poke();
        } else {
            renderer.handPoint = null;
        }
        if (pinch != pinching) {
            pinching = pinch;
            // wait for the screen to move the cursor under the hand before pressing
            handler.postDelayed(pinch ? this::press : this::release, 50);
        }
    }

    private void loadHand() {
        android.content.SharedPreferences saved = getPreferences(MODE_PRIVATE);
        handOn = saved.getBoolean("hand", false);
        handPinch = saved.getBoolean("handPinch", false);
        handOver = saved.getBoolean("handOver", true);
        handLook = saved.getInt("handLook", 2);
        handSpeed = saved.getInt("handSpeed", 60);
        motionOn = saved.getBoolean("motion", false);
        renderer.handOver = handOver;
        renderer.handLook = handLook;
    }

    private void handChanged() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("hand", handOn)
                .putBoolean("handPinch", handPinch).putBoolean("handOver", handOver)
                .putInt("handLook", handLook).putBoolean("headPointer", headPointer)
                .putBoolean("motion", motionOn).apply();
        loadHand();
        applyGaze();
        if ((handOn || motionOn) && !cameraAllowed()) {
            message("طلّع التلفون ووافق على إذن الكاميرا");
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 4);
        }
        updateCamera();
        drawMenu();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == 4) {
            if (!cameraAllowed()) {
                message("بدون الكاميرا ما يشتغل التتبّع");
                handOn = handPinch = motionOn = false;
                forgetHand();
            }
            updateCamera();
            return;
        }
        if (code != 3) return;
        if (cameraAllowed()) updateCamera();
        else {
            message("الكاميرا غير مسموح بيها. تگدر تختار بيئة ثانية");
            choosePlace(getPreferences(MODE_PRIVATE).getString("before", "campfire"));
        }
    }

    private void forgetHand() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("hand", false)
                .putBoolean("handPinch", false).putBoolean("motion", false).apply();
        drawMenu();
    }

    private int turned() {
        return getWindowManager().getDefaultDisplay().getRotation() * 90;
    }

    private void cameraIcon(Canvas canvas, float x, float y) {
        Paint p = outline(Color.WHITE);
        canvas.drawRoundRect(x - 30, y - 18, x + 30, y + 24, 10, 10, p);
        canvas.drawLine(x - 12, y - 28, x + 12, y - 28, p);
        canvas.drawCircle(x, y + 3, 12, p);
    }

    private void cameraSetting(String key, int value) {
        getPreferences(MODE_PRIVATE).edit().putInt(key, value).apply();
        loadCamera();
        drawMenu();
    }

    private void loadCamera() {
        android.content.SharedPreferences saved = getPreferences(MODE_PRIVATE);
        camQuality = saved.getInt("camQuality", 1);
        camFps = saved.getInt("camFps", 30);
        camZoom = saved.getInt("camZoom", 10);
        camLight = saved.getInt("camLight", 0);
        camSize = saved.getInt("camSize", 100);
        camTurn = saved.getInt("camTurn", 0);
        renderer.cameraSize = camSize / 100f;
        camera.set(camQuality, camFps, camZoom, camLight);
    }

    private void stepper(Canvas canvas, float top, String name, Runnable less, Runnable more) {
        button(canvas, "−", 200, top, 290, top + 72, false, less);
        button(canvas, "+", 990, top, 1080, top + 72, false, more);
        label(canvas, name, 640, top + 48, 34);
    }

    private void drawCamera(Canvas canvas) {
        boolean on = place.equals("camera");
        choices(canvas, 205, "الكاميرا", new String[]{"طافية", "شغالة"}, on ? 1 : 0, null,
                i -> {
                    if (i == 1) choosePlace("camera");
                    else if (on) {
                        choosePlace(getPreferences(MODE_PRIVATE).getString("before", "campfire"));
                    }
                });
        choices(canvas, 310, "الدقة", new String[]{"واطية", "متوسطة", "عالية"}, camQuality,
                null, i -> cameraSetting("camQuality", i));
        choices(canvas, 415, "السرعة", new String[]{"30", "60"}, camFps == 60 ? 1 : 0, null,
                i -> cameraSetting("camFps", i == 1 ? 60 : 30));
        stepper(canvas, 525, "تقريب: ×" + camZoom / 10f,
                () -> cameraSetting("camZoom", Math.max(5, camZoom - 1)),
                () -> cameraSetting("camZoom", Math.min(40, camZoom + 1)));
        stepper(canvas, 608, "الإضاءة: " + camLight,
                () -> cameraSetting("camLight", Math.max(-12, camLight - 2)),
                () -> cameraSetting("camLight", Math.min(12, camLight + 2)));
        stepper(canvas, 691, "حجم المنظر: " + camSize + "%",
                () -> cameraSetting("camSize", Math.max(50, camSize - 5)),
                () -> cameraSetting("camSize", Math.min(160, camSize + 5)));
        button(canvas, torch ? "طفّي الفلاش" : "الفلاش", 190, 778, 470, 850, false, () -> {
            if (motionOn) {
                message("الفلاش ما يشتغل ويه تتبّع الحركة");
                return;
            }
            if (!on) {
                message("شغّل الكاميرا أولاً");
                return;
            }
            torch = !torch;
            camera.torch(torch);
            drawMenu();
        });
        button(canvas, "دوّر المنظر", 500, 778, 790, 850, false,
                () -> cameraSetting("camTurn", (camTurn + 1) % 4));
        button(canvas, "صوّر", 820, 778, 1090, 850, false, () -> {
            if (motionOn) message("التصوير ما يشتغل ويه تتبّع الحركة");
            else camera.photo(turned());
        });
    }

    private String placeName() {
        for (Object[] p : PLACES) {
            if (p[0].equals(place)) return (String) p[1];
        }
        return "";
    }

    private Bitmap thumbnail(String name) {
        Bitmap small = thumbnails.get(name);
        if (small != null) return small;
        Bitmap source = asset(name, 16);
        if (name.equals("camera")) source = null;
        small = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(small);
        canvas.drawColor(0xff101218);
        if (source != null) {
            int side = source.getHeight() * 3 / 4;
            int left = (source.getWidth() - side) / 2, top = (source.getHeight() - side) / 2;
            canvas.drawBitmap(source, new android.graphics.Rect(left, top, left + side, top + side),
                    new android.graphics.Rect(0, 0, 120, 120), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        if (name.equals("campfire")) canvas.drawCircle(60, 80, 16, paint(0xffff8a1f));
        if (name.equals("camera")) cameraIcon(canvas, 60, 60);
        thumbnails.put(name, small);
        return small;
    }

    private void drawPlaces(Canvas canvas) {
        for (int i = 0; i < PLACES.length; i++) {
            String name = (String) PLACES[i][0];
            float cx = 1000 - (i % 5) * 180, cy = 285 + (i / 5) * 200;
            if (name.equals(place)) canvas.drawCircle(cx, cy, 72, paint(Color.WHITE));
            if (name.equals("camera") || name.equals("cinema")) {
                canvas.drawCircle(cx, cy, 65, paint(DARK));
                Paint p = outline(Color.WHITE);
                p.setStrokeWidth(5);
                if (name.equals("camera")) {  // a scanner's corners
                    for (int a = -1; a <= 1; a += 2) {
                        for (int b = -1; b <= 1; b += 2) {
                            canvas.drawLine(cx + a * 24, cy + b * 24, cx + a * 10, cy + b * 24, p);
                            canvas.drawLine(cx + a * 24, cy + b * 24, cx + a * 24, cy + b * 10, p);
                        }
                    }
                    canvas.drawLine(cx - 14, cy, cx + 14, cy, p);
                } else {  // a strip of film
                    canvas.drawRoundRect(cx - 25, cy - 25, cx + 25, cy + 25, 8, 8, p);
                    canvas.drawLine(cx - 11, cy - 25, cx - 11, cy + 25, p);
                    canvas.drawLine(cx + 11, cy - 25, cx + 11, cy + 25, p);
                    canvas.drawLine(cx - 11, cy, cx + 11, cy, p);
                }
            } else {
                drawRoundIcon(canvas, new android.graphics.drawable.BitmapDrawable(getResources(),
                        thumbnail(name)), (int) cx, (int) cy, 65, false);
            }
            label(canvas, (String) PLACES[i][1], cx, cy + 105, 26, Color.WHITE);
            hits.add(new Hit(cx - 85, cy - 75, cx + 85, cy + 115, () -> choosePlace(name)));
        }
    }

    // ---------- Keyboard and voice ----------

    private static final String[][] LAYOUTS = {
            {"ضصثقفغعهخحجد", "شسيبلاتنمكطذ", "ئءؤرىةوزظأإآ"},
            {"qwertyuiop", "asdfghjkl", "zxcvbnm"},
            {"1234567890", "@#$&-+()/_", ".,?!:'\"%="},
    };

    private void showKeyboard() {
        typingSlot = renderer.active;
        typed = "";
        showMenu(true);
        tab = KEYBOARD;
        drawMenu();
    }

    private void type(String text) {
        typed += text;
        drawMenu();
    }

    private void drawKeyboard(Canvas canvas) {
        canvas.drawRoundRect(40, 190, 1240, 900, 64, 64, paint(panelColour));
        canvas.drawRoundRect(80, 215, 1200, 315, 30, 30, paint(buttonColour));
        String shown = typed.length() > 42 ? "…" + typed.substring(typed.length() - 42) : typed;
        label(canvas, shown.isEmpty() ? "اكتب هنا" : shown, 640, 280, 40,
                shown.isEmpty() ? muted : ink);
        for (int row = 0; row < 3; row++) {
            String letters = LAYOUTS[language][row];
            float width = 1120f / letters.length(), top = 345 + row * 120;
            for (int i = 0; i < letters.length(); i++) {
                String key = letters.substring(i, i + 1);
                // Arabic starts from the right
                float left = language == 0 ? 1200 - (i + 1) * width : 80 + i * width;
                canvas.drawRoundRect(left + 4, top, left + width - 4, top + 105, 18, 18,
                        paint(buttonColour));
                label(canvas, key, left + width / 2, top + 68, 44);
                hits.add(new Hit(left, top, left + width, top + 110, () -> type(key)));
            }
        }
        button(canvas, language == 0 ? "EN" : language == 1 ? "123" : "ع", 80, 715, 260, 805,
                false, () -> {
                    language = (language + 1) % 3;
                    drawMenu();
                });
        button(canvas, "فراغ", 280, 715, 720, 805, false, () -> type(" "));
        button(canvas, "تكلّم", 740, 715, 900, 805, false, this::listen);
        button(canvas, "مسح", 920, 715, 1200, 805, false, () -> {
            if (!typed.isEmpty()) typed = typed.substring(0, typed.length() - 1);
            drawMenu();
        });
        button(canvas, "إغلاق", 80, 820, 340, 885, false, () -> closeKeyboard());
        button(canvas, "اكتب بالتطبيق", 360, 820, 880, 885, true, () -> submit(false));
        button(canvas, "إدخال", 900, 820, 1200, 885, false, () -> submit(true));
    }

    private void closeKeyboard() {
        showMenu(false);
        if (slots[typingSlot] != null) renderer.active = typingSlot;
    }

    private void submit(boolean enter) {
        closeKeyboard();
        paste(typingSlot, typed, enter);
    }

    /** Pasting works for Arabic too, unlike typing key by key. */
    private void paste(int slot, String text, boolean enter) {
        if (slots[slot] == null) return;
        if (!text.isEmpty()) {
            getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("vr", text));
        }
        send(s -> {
            if (!text.isEmpty()) s.key(slot, KeyEvent.KEYCODE_PASTE);
            if (enter) s.key(slot, KeyEvent.KEYCODE_ENTER);
        });
    }

    private void listen() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            message("طلّع التلفون ووافق على إذن المايك، وبعدين اضغط المايك مرة ثانية");
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 2);
            return;
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            message("تلفونك ما بيه خدمة تعرّف على الصوت");
            return;
        }
        int slot = renderer.active;
        if (recognizer != null) recognizer.destroy();
        recognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new android.speech.RecognitionListener() {
            @Override public void onResults(Bundle results) {
                List<String> heard = results.getStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                if (heard != null && !heard.isEmpty()) paste(slot, heard.get(0), false);
            }
            @Override public void onError(int error) {
                message("ما سمعتك (" + error + ")");
            }
            @Override public void onReadyForSpeech(Bundle params) {
                message("تكلّم هسه");
            }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float level) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle partial) { }
            @Override public void onEvent(int type, Bundle params) { }
        });
        recognizer.startListening(new Intent(
                android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar-IQ"));
    }

    private void drawScreenPanel(Canvas canvas) {
        pane(canvas, 170, 175, 1110, 940, 50);
        String[] names = {"مسطّحة", "انحناء خفيف", "انحناء كبير", "تلقائي"};
        float[] dips = {0, 5, 10, 7};
        for (int i = 0; i < names.length; i++) {
            int choice = i;
            float right = 1085 - i * 225, left = right - 205;
            int colour = tile(canvas, left, 200, right, 390, curve == i, () -> {
                curve = choice;
                getPreferences(MODE_PRIVATE).edit().putInt("curve", curve).apply();
                applyCurve();
                drawMenu();
            });
            float cx = (left + right) / 2;
            Paint line = outline(colour);
            line.setStrokeWidth(5);
            canvas.drawPath(curvedShape(cx, 270, 30, 22, dips[i]), line);
            if (i == 3) {
                canvas.drawLine(cx + 36, 238, cx + 52, 238, line);
                canvas.drawLine(cx + 44, 230, cx + 44, 246, line);
            }
            label(canvas, names[i], cx, 355, 30, colour);
        }
        String[] about = {"شاشة عادية مستوية", "انحناء بسيط من الجوانب",
                "تلتف حولك كشاشات السينما المنحنية", "مسطّحة بالقائمة ومنحنية بالتطبيقات"};
        label(canvas, about[curve], 640, 440, 28, 0xffa0a2aa);
        track(canvas, 510, "السطوع", "شاشة الهاتف داخل التطبيق",
                brightness == 0 ? 1f : brightness / 100f,
                brightness == 0 ? "تلقائي" : brightness + "%", v -> {
                    brightness = Math.max(10, Math.round(v * 100));
                    getPreferences(MODE_PRIVATE).edit().putInt("brightness", brightness).apply();
                    applyBrightness();
                });
        toggle(canvas, 625, "رؤية العمق", "في النظارة: لكل عين صورتها، فترى البعد",
                renderer.depth, () -> flip("depth", !renderer.depth));
        toggle(canvas, 730, "إيقاف النوافذ خلفك", "لا تُرسم وهي خلفك، ويبقى صوتها",
                renderer.hideBehind, () -> flip("behind", !renderer.hideBehind));
        toggle(canvas, 835, "ضوء النوافذ على الأرض", "في البيئات: ضوء الشاشة أمامها",
                renderer.floorLight, () -> flip("floor", !renderer.floorLight));
    }

    private void flip(String key, boolean on) {
        getPreferences(MODE_PRIVATE).edit().putBoolean(key, on).apply();
        loadLooks();
        drawMenu();
    }

    private void loadLooks() {
        android.content.SharedPreferences saved = getPreferences(MODE_PRIVATE);
        renderer.depth = saved.getBoolean("depth", true);
        renderer.hideBehind = saved.getBoolean("behind", true);
        renderer.floorLight = saved.getBoolean("floor", true);
        renderer.glassWeather = saved.getBoolean("weather", true);
    }

    /** A square choice: white when chosen. Gives the colour to draw on it with. */
    private int tile(Canvas canvas, float l, float t, float r, float b, boolean on,
                     Runnable action) {
        canvas.drawRoundRect(l, t, r, b, 34, 34, paint(on ? 0xfff2f2f4 : 0x26ffffff));
        hits.add(new Hit(l, t, r, b, action));
        return on ? DARK : Color.WHITE;
    }

    private void words(Canvas canvas, float y, String title, String about) {
        Paint p = paint(Color.WHITE);
        p.setTextAlign(Paint.Align.RIGHT);
        p.setTextSize(33);
        canvas.drawText(title, 1060, y, p);
        p.setTextSize(24);
        p.setColor(0xffa0a2aa);
        canvas.drawText(about, 1060, y + 36, p);
    }

    /** A name on the right and a phone-style switch on the left. */
    private void toggle(Canvas canvas, float y, String title, String about, boolean on,
                        Runnable action) {
        words(canvas, y, title, about);
        canvas.drawRoundRect(215, y - 22, 325, y + 36, 29, 29,
                paint(on ? 0xff0a84ff : 0xff55565e));
        canvas.drawCircle(on ? 296 : 244, y + 7, 24, paint(Color.WHITE));
        hits.add(new Hit(200, y - 40, 1080, y + 55, action));
    }

    /** A slider that fills from the right; press anywhere on it to set it. */
    private void track(Canvas canvas, float y, String title, String about, float part,
                       String value, java.util.function.Consumer<Float> set) {
        words(canvas, y, title, about);
        float x0 = 300, x1 = 640, at = x1 - (x1 - x0) * part;
        canvas.drawRoundRect(x0, y + 4, x1, y + 14, 5, 5, paint(0x40ffffff));
        canvas.drawRoundRect(at, y + 4, x1, y + 14, 5, 5, paint(Color.WHITE));
        canvas.drawCircle(at, y + 9, 20, paint(Color.WHITE));
        label(canvas, value, 235, y + 19, 27, Color.WHITE);
        hits.add(new Hit(x0 - 30, y - 30, x1 + 30, y + 50, () -> {
            float x = renderer.cursorX * VrRenderer.WIDTH;
            set.accept(Math.max(0f, Math.min(1f, (x1 - x) / (x1 - x0))));
            drawMenu();
        }));
    }

    private void applyCurve() {
        float[] menu = {0f, 0.07f, 0.16f, 0f};
        float[] app = {0f, 0.07f, 0.16f, 0.12f};
        renderer.menuCurve = menu[curve];
        renderer.appCurve = app[curve];
    }

    private void brighten(int step) {
        brightness = Math.max(10, Math.min(100, (brightness == 0 ? 50 : brightness) + step));
        getPreferences(MODE_PRIVATE).edit().putInt("brightness", brightness).apply();
        applyBrightness();
        drawMenu();
    }

    private void applyBrightness() {
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = brightness == 0 ? -1f : brightness / 100f;
        getWindow().setAttributes(window);
    }

    private void drawApps(Canvas canvas) {
        int first = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && first + i < apps.size(); i++) {
            ResolveInfo info = apps.get(first + i);
            boolean top = i < 5;
            // First app is on the right
            float cx = top ? 640 + (2 - i) * 180 : 640 + (1.5f - (i - 5)) * 180;
            float cy = top ? 300 : 515;
            drawRoundIcon(canvas, info.loadIcon(getPackageManager()), (int) cx, (int) cy, 68, true);
            String name = label(info);
            if (name.length() > 13) name = name.substring(0, 12) + "…";
            label(canvas, name, cx, cy + 108, 30, Color.WHITE);
            hits.add(new Hit(cx - 85, cy - 80, cx + 85, cy + 125, () -> open(info)));
        }
        int pages = Math.max(1, (apps.size() + PER_PAGE - 1) / PER_PAGE);
        if (page < pages - 1) arrowButton(canvas, 1210, 408, true, () -> turnPage(1));
        if (page > 0) arrowButton(canvas, 70, 408, false, () -> turnPage(-1));
        if (pages <= 15) {
            for (int i = 0; i < pages; i++) {
                canvas.drawCircle(640 + (i - (pages - 1) / 2f) * 32, 680, 8,
                        paint(i == page ? Color.WHITE : 0x60ffffff));
            }
        } else {
            label(canvas, (page + 1) + " / " + pages, 640, 692, 30, Color.WHITE);
        }
        pill(canvas, "خروج", 1, 250, 735, 480, 825, this::finish);
        round(canvas, 545, 780, () -> zoom(-5));
        magnifier(canvas, 545, 780, false);
        round(canvas, 655, 780, () -> zoom(5));
        magnifier(canvas, 655, 780, true);
        pill(canvas, "رتّب أمامي", 2, 720, 735, 1030, 825, this::gather);
    }

    private void round(Canvas canvas, float x, float y, Runnable action) {
        pane(canvas, x - 45, y - 45, x + 45, y + 45, 45);
        hits.add(new Hit(x - 48, y - 48, x + 48, y + 48, action));
    }

    private void magnifier(Canvas canvas, float x, float y, boolean plus) {
        Paint p = outline(Color.WHITE);
        p.setStrokeWidth(4);
        canvas.drawCircle(x - 4, y - 4, 16, p);
        canvas.drawLine(x + 8, y + 8, x + 19, y + 19, p);
        canvas.drawLine(x - 12, y - 4, x + 4, y - 4, p);
        if (plus) canvas.drawLine(x - 4, y - 12, x - 4, y + 4, p);
    }

    private void arrowButton(Canvas canvas, float x, float y, boolean right, Runnable action) {
        round(canvas, x, y, action);
        Paint p = outline(Color.WHITE);
        p.setStrokeWidth(5);
        float way = right ? 9 : -9;
        canvas.drawLine(x - way, y - 17, x + way, y, p);
        canvas.drawLine(x + way, y, x - way, y + 17, p);
    }

    private void drawPanel(Canvas canvas) {
        if (tab == SCREEN) {
            drawScreenPanel(canvas);
        } else if (tab == PLACE) {
            drawPlaces(canvas);
        } else if (tab == CONTROL) {
            drawControlPanel(canvas);
        } else if (tab == SETTINGS) {
            drawSettings(canvas);
        } else {
            pane(canvas, 170, 175, 1110, 870, 50);
            if (tab == CAMERA) {
                drawCamera(canvas);
            } else if (tab >= SOUND) {
                drawDetails(canvas);
            } else {
                for (int i = 0; i < NAMES.length; i++) {
                    int row = i, top = 220 + i * 125;
                    int step = i == 1 || i == 3 ? 5 : 2;
                    button(canvas, "−", 200, top, 300, top + 90, false, () -> change(row, -step));
                    button(canvas, "+", 980, top, 1080, top + 90, false, () -> change(row, step));
                    label(canvas, NAMES[i] + ": " + lens[i], 640, top + 60, 40);
                }
                button(canvas, "إعادة للأصل", 440, 740, 840, 830, false, () -> {
                    System.arraycopy(DEFAULTS, 0, lens, 0, lens.length);
                    saveLens();
                    drawMenu();
                });
            }
        }
    }

    private void gamepadIcon(Canvas canvas, float x, float y, Paint p) {
        canvas.drawRoundRect(x - 30, y - 18, x + 30, y + 18, 16, 16, p);
        canvas.drawLine(x - 20, y, x - 8, y, p);
        canvas.drawLine(x - 14, y - 6, x - 14, y + 6, p);
        canvas.drawPoint(x + 10, y + 5, p);
        canvas.drawPoint(x + 19, y - 4, p);
    }

    private Paint outline(int colour) {
        Paint p = paint(colour);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    /** A square choice with a name; greyed ones are not built yet. */
    private void card(Canvas canvas, String name, float l, float t, float r, float b,
                      boolean on, boolean ready, float size, Runnable action) {
        canvas.drawRoundRect(l, t, r, b, 30, 30, paint(on ? ACCENT : buttonColour));
        label(canvas, name, (l + r) / 2, b - 30, size, on ? Color.WHITE : ready ? ink : muted);
        hits.add(new Hit(l, t, r, b,
                ready ? action : () -> message("هاي الميزة بعدها ما مضافة")));
    }

    private void pager(Canvas canvas, int pages) {
        button(canvas, ">", 1165, 480, 1255, 570, false,
                () -> show(tab, (sheet + pages - 1) % pages));
        button(canvas, "<", 25, 480, 115, 570, false, () -> show(tab, (sheet + 1) % pages));
        label(canvas, (sheet + 1) + " / " + pages, 640, 848, 28, muted);
    }

    private void drawControlPanel(Canvas canvas) {
        if (sheet == 1) {
            pane(canvas, 170, 175, 1110, 900, 50);
            drawSpeeds(canvas);
            return;
        }
        pane(canvas, 170, 175, 1110, handOn ? 990 : 640, 50);
        // Right to left: head, touch, connected devices, hand
        String[] names = {"الرأس", "اللمس", "الأجهزة الموصولة", "اليد"};
        boolean[] on = {headPointer, touchOn, devicesOn, handOn};
        for (int i = 0; i < names.length; i++) {
            float right = 1085 - i * 225, left = right - 205, cx = right - 102;
            int choice = i;
            int colour = tile(canvas, left, 200, right, 390, on[i], () -> toggleInput(choice));
            Paint line = outline(colour);
            line.setStrokeWidth(5);
            if (i == 0) {  // an eye in a frame
                canvas.drawOval(cx - 22, 254, cx + 22, 282, line);
                canvas.drawCircle(cx, 268, 6, line);
                for (int a = -1; a <= 1; a += 2) {
                    for (int b = -1; b <= 1; b += 2) {
                        canvas.drawLine(cx + a * 32, 268 + b * 28, cx + a * 20, 268 + b * 28, line);
                        canvas.drawLine(cx + a * 32, 268 + b * 28, cx + a * 32, 268 + b * 16, line);
                    }
                }
            } else if (i == 1) {  // pointing finger
                canvas.drawRoundRect(cx - 9, 236, cx + 5, 280, 7, 7, line);
                canvas.drawRoundRect(cx - 20, 268, cx + 24, 298, 11, 11, line);
            } else if (i == 2) {
                gamepadIcon(canvas, cx, 268, line);
            } else {  // open hand
                for (int f = 0; f < 4; f++) {
                    canvas.drawLine(cx - 18 + f * 12, 240, cx - 18 + f * 12, 272, line);
                }
                canvas.drawRoundRect(cx - 23, 270, cx + 23, 298, 13, 13, line);
                canvas.drawRoundRect(right - 92, 212, right - 14, 244, 16, 16, paint(0xff0a84ff));
                label(canvas, "تجريبي", right - 53, 236, 22, Color.WHITE);
            }
            label(canvas, names[i], cx, 355, i == 2 ? 25 : 30, colour);
        }
        boolean gyro = headTracking && rotationSensor != null;
        toggle(canvas, 470, "الجيروسكوب", "تلتفت بحركة الهاتف", gyro, () -> {
            headTracking = !headTracking;
            getPreferences(MODE_PRIVATE).edit().putBoolean("head", headTracking).apply();
            applyHead();
            drawMenu();
        });
        toggle(canvas, 575, "تتبّع الحركة (تجريبي)",
                "تتحرك بجسمك، والكاميرا تعمل فيسخن أكثر", motionOn, () -> {
                    motionOn = !motionOn;
                    renderer.resetSpot = true;
                    handChanged();
                });
        if (!handOn) return;
        toggle(canvas, 680, "الرأس يؤشّر واليد تضغط", "المؤشر بالرأس، والضغط بالأصابع",
                handPinch, () -> {
                    handPinch = !handPinch;
                    if (handPinch) headPointer = true;
                    handChanged();
                });
        toggle(canvas, 765, "اليد فوق الشاشات", "ترسم يدك فوق النوافذ", handOver, () -> {
            handOver = !handOver;
            handChanged();
        });
        toggle(canvas, 850, "صورة اليد كاملة", "يدك الحقيقية من الكاميرا", handLook == 1, () -> {
            handLook = handLook == 1 ? 0 : 1;
            handChanged();
        });
        toggle(canvas, 935, "نموذج اليد الخفيف", "خطوط مكان الأصابع", handLook == 2, () -> {
            handLook = handLook == 2 ? 0 : 2;
            handChanged();
        });
    }

    private void option(Canvas canvas, int i, String name, boolean on, boolean ready,
                        Runnable action) {
        float right = 1090 - (i % 3) * 305, top = 525 + (i / 3) * 145;
        card(canvas, name, right - 290, top, right, top + 130, on, ready, 27, action);
    }

    private void drawSpeeds(Canvas canvas) {
        track(canvas, 260, "مدة النظر للضغط", "مع «الرأس»", dwell / 30f,
                dwell == 0 ? "طافية" : (dwell / 10f) + " ث",
                v -> tune("dwell", Math.round(v * 30)));
        track(canvas, 370, "حساسية الفأرة", "", mouseSpeed / 100f, mouseSpeed + "%",
                v -> tune("mouse", Math.round(v * 100)));
        track(canvas, 480, "حساسية يد التحكم", "", padSpeed / 100f, padSpeed + "%",
                v -> tune("pad", Math.round(v * 100)));
        track(canvas, 590, "سرعة السحب باليد", "", handSpeed / 100f, handSpeed + "%",
                v -> tune("handSpeed", Math.max(10, Math.round(v * 100))));
        toggle(canvas, 700, "تثبيت الشاشة", "تبقى كدامك ويه راسك", pinned, () -> {
            pinned = !pinned;
            drawMenu();
        });
        button(canvas, "وضع اللعب", 440, 790, 840, 880, false, () -> {
            if (order.isEmpty()) {
                message("افتح اللعبة أولاً");
                return;
            }
            showMenu(false);
            enterGame();
        });
    }

    private void slider(Canvas canvas, int i, String name, String value, float part,
                        Runnable less, Runnable more) {
        float top = 220 + i * 150;
        label(canvas, name + ": " + value, 640, top + 35, 36);
        button(canvas, "−", 200, top + 30, 290, top + 120, false, less);
        button(canvas, "+", 990, top + 30, 1080, top + 120, false, more);
        canvas.drawRoundRect(330, top + 70, 950, top + 82, 6, 6, paint(buttonColour));
        float x = 950 - 620 * part;  // fills from the right
        canvas.drawRoundRect(x, top + 70, 950, top + 82, 6, 6, paint(ACCENT));
        canvas.drawCircle(x, top + 76, 22, paint(Color.WHITE));
    }

    private void tune(String key, int value) {
        value = key.equals("dwell") ? Math.max(0, Math.min(30, value))
                : Math.max(10, Math.min(100, value));
        getPreferences(MODE_PRIVATE).edit().putInt(key, value).apply();
        if (key.equals("dwell")) dwell = value;
        else if (key.equals("mouse")) mouseSpeed = value;
        else if (key.equals("pad")) padSpeed = value;
        else handSpeed = value;
        drawMenu();
    }

    /** A row of choices with its name on the right. */
    private void choices(Canvas canvas, float top, String title, String[] names,
                         int selected, boolean[] ready, java.util.function.IntConsumer pick) {
        Paint name = paint(ink);
        name.setTextSize(34);
        name.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(title, 1090, top + 62, name);
        float width = 660f / names.length;
        canvas.drawRoundRect(190, top, 850, top + 95, 28, 28, paint(buttonColour));
        for (int i = 0; i < names.length; i++) {
            int choice = i;
            float right = 850 - i * width, left = right - width;
            boolean usable = ready == null || ready[i];
            if (i == selected) {
                canvas.drawRoundRect(left + 6, top + 6, right - 6, top + 89, 24, 24,
                        paint(ACCENT));
            }
            label(canvas, names[i], (left + right) / 2, top + 60, 32,
                    i == selected ? Color.WHITE : usable ? ink : muted);
            hits.add(new Hit(left, top, right, top + 95, usable
                    ? () -> pick.accept(choice)
                    : () -> message("شاشة تلفونك ما تدعم هاي السرعة")));
        }
    }

    private static final int[] RATES = {30, 60, 90, 120, 144};

    private boolean supports(int rate) {
        if (rate <= 60) return true;
        for (android.view.Display.Mode mode : getWindowManager().getDefaultDisplay()
                .getSupportedModes()) {
            if (Math.abs(mode.getRefreshRate() - rate) < 2) return true;
        }
        return false;
    }

    private void drawSettings(Canvas canvas) {
        if (sheet == 1) {
            pane(canvas, 170, 175, 1110, 840, 50);
            drawList(canvas);
            return;
        }
        pane(canvas, 170, 175, 1110, 790, 50);
        String[] presets = {"موفّر", "متوازن", "عالٍ"};
        for (int i = 0; i < presets.length; i++) {
            float right = 1085 - i * 300, left = right - 280, cx = right - 140;
            int choice = i;
            int colour = tile(canvas, left, 200, right, 390, quality == i, () -> preset(choice));
            Paint line = outline(colour);
            line.setStrokeWidth(5);
            android.graphics.Path shape = new android.graphics.Path();
            if (i == 0) {  // leaf
                shape.moveTo(cx - 24, 292);
                shape.quadTo(cx - 22, 242, cx + 26, 244);
                shape.quadTo(cx + 26, 294, cx - 24, 292);
                canvas.drawPath(shape, line);
                canvas.drawLine(cx - 28, 296, cx + 6, 264, line);
            } else if (i == 1) {  // gauge
                canvas.drawArc(cx - 30, 242, cx + 30, 302, 150, 240, false, line);
                canvas.drawLine(cx, 272, cx + 15, 256, line);
            } else {  // diamond
                shape.moveTo(cx - 30, 260);
                shape.lineTo(cx - 17, 242);
                shape.lineTo(cx + 17, 242);
                shape.lineTo(cx + 30, 260);
                shape.lineTo(cx, 296);
                shape.close();
                canvas.drawPath(shape, line);
                canvas.drawLine(cx - 30, 260, cx + 30, 260, line);
            }
            label(canvas, presets[i], cx, 355, 30, colour);
        }
        label(canvas, "وضوح النوافذ: النوافذ أوضح، والهاتف أسخن", 640, 440, 28, 0xffa0a2aa);
        android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
        int stream = android.media.AudioManager.STREAM_MUSIC;
        float now = audio.getStreamVolume(stream) / (float) audio.getStreamMaxVolume(stream);
        track(canvas, 515, "مستوى الصوت", "صوت النوافذ والأماكن والألعاب", now,
                Math.round(now * 100) + "%", v -> audio.setStreamVolume(stream,
                        Math.round(v * audio.getStreamMaxVolume(stream)), 0));
        track(canvas, 620, "صوت المكان", "أصوات الغابة والمطر والريح", ambienceLevel / 100f,
                ambienceLevel + "%", v -> {
                    ambienceLevel = Math.round(v * 100);
                    ambience.volume = v;
                    getPreferences(MODE_PRIVATE).edit().putInt("ambience", ambienceLevel).apply();
                });
        toggle(canvas, 720, "مطر وثلج ورمل على الشاشة", "يضرب الزجاج حسب المكان",
                renderer.glassWeather, () -> flip("weather", !renderer.glassWeather));
    }

    private void preset(int choice) {
        quality = choice;
        fps = choice == 0 ? 30 : choice == 1 ? 60 : supports(120) ? 120 : 90;
        if (!supports(fps)) fps = 60;
        clarity = choice;
        saveQuality();
    }

    private void custom() {
        quality = -1;
        saveQuality();
    }

    private void saveQuality() {
        getPreferences(MODE_PRIVATE).edit().putInt("quality", quality).putInt("fps", fps)
                .putInt("clarity", clarity).apply();
        applyQuality();
        drawMenu();
    }

    private void applyQuality() {
        renderer.scale = quality == 0 ? 0.65f : quality == 2 ? 1.1f : 0.85f;
        renderer.frameMillis = fps <= 30 ? 33 : 0;
        float wanted = fps <= 30 ? 60 : fps;
        android.view.Display display = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode now = display.getMode(), best = null;
        for (android.view.Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() != now.getPhysicalWidth()) continue;
            if (best == null || Math.abs(mode.getRefreshRate() - wanted)
                    < Math.abs(best.getRefreshRate() - wanted)) best = mode;
        }
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.preferredDisplayModeId = best == null ? 0 : best.getModeId();
        getWindow().setAttributes(window);
    }

    private void applyTheme() {
        boolean night = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        boolean light = theme == 1 || (theme == 2 && !night);
        ink = light ? 0xff10141c : Color.WHITE;
        muted = light ? 0xff8a909e : 0xff7d8499;
        panelColour = light ? 0xf2f4f5f8 : 0xe61c2030;
        buttonColour = light ? 0xffdfe2e9 : 0xff2c3246;
    }

    private void drawList(Canvas canvas) {
        String[] curves = {"مسطّحة", "انحناء خفيف", "انحناء كبير", "تلقائي"};
        String[] names = {"البيئات", "التحكم", "النظارة", "الشاشات", "الصوت",
                "الحرارة والبطارية", "الاختصارات", "معلومات الجهاز", "الكاميرا"};
        String[] values = {placeName(), headPointer ? "الرأس" : touchOn ? "اللمس" : "يد التحكم",
                "VR Box", curves[curve], "", "", "", android.os.Build.MODEL,
                place.equals("camera") ? "شغالة" : "طافية"};
        int[] targets = {PLACE, CONTROL, LENS, SCREEN, SOUND, HEAT, SHORTCUTS, DEVICE, CAMERA};
        for (int i = 0; i < names.length; i++) {
            float top = 200 + i * 61;
            int target = targets[i];
            canvas.drawRoundRect(190, top, 1090, top + 55, 20, 20, paint(buttonColour));
            Paint text = paint(ink);
            text.setTextSize(32);
            text.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(names[i], 1060, top + 38, text);
            text.setColor(muted);
            text.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("‹  " + values[i], 220, top + 38, text);
            hits.add(new Hit(190, top, 1090, top + 55, () -> show(target, 0)));
        }
        canvas.drawRoundRect(340, 752, 940, 815, 31, 31, paint(buttonColour));
        label(canvas, "أعد الإعدادات إلى الأصل", 640, 795, 32, 0xffff453a);
        hits.add(new Hit(340, 752, 940, 815, () -> {
            getPreferences(MODE_PRIVATE).edit().clear().apply();
            loadSettings();
            drawMenu();
        }));
    }

    private void drawDetails(Canvas canvas) {
        List<String> lines = new ArrayList<>();
        String title;
        if (tab == SOUND) {
            title = "الصوت";
            android.media.AudioManager audio =
                    getSystemService(android.media.AudioManager.class);
            int stream = android.media.AudioManager.STREAM_MUSIC;
            lines.add("مستوى الصوت: " + audio.getStreamVolume(stream) + " من "
                    + audio.getStreamMaxVolume(stream));
            button(canvas, "−", 340, 500, 560, 620, false, () -> volume(-1));
            button(canvas, "+", 720, 500, 940, 620, false, () -> volume(1));
            button(canvas, "أصحاب التسجيلات", 440, 405, 840, 475, false, () -> show(CREDITS, 0));
            label(canvas, "صوت البيئة: " + ambienceLevel + "%", 640, 700, 36);
            button(canvas, "−", 340, 735, 560, 830, false, () -> ambient(-10));
            button(canvas, "+", 720, 735, 940, 830, false, () -> ambient(10));
        } else if (tab == CREDITS) {
            title = "تسجيلات Wikimedia Commons";
            try (java.io.BufferedReader in = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("sound/credits.txt")))) {
                String line;
                while ((line = in.readLine()) != null) lines.add(line);
            } catch (IOException e) {
                lines.add("كل الأصوات مصنوعة بالتلفون");
            }
        } else if (tab == HEAT) {
            title = "الحرارة والبطارية";
            Intent battery = registerReceiver(null,
                    new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                lines.add("البطارية: " + battery.getIntExtra("level", 0) + "%");
                lines.add("حرارة البطارية: " + battery.getIntExtra("temperature", 0) / 10f
                        + " °C");
                lines.add(battery.getIntExtra("plugged", 0) != 0 ? "على الشحن" : "مو على الشحن");
            }
            int heat = getSystemService(android.os.PowerManager.class).getCurrentThermalStatus();
            lines.add("حالة الجهاز: " + (heat <= 1 ? "طبيعية" : heat == 2 ? "دافي" : "حار، ريّحه"));
            button(canvas, "تحديث", 480, 720, 800, 820, false, this::drawMenu);
        } else if (tab == SHORTCUTS) {
            title = "الاختصارات";
            lines.add("A أو R1: ضغط");
            lines.add("B: رجوع");
            lines.add("X أو Y أو Start: القائمة");
            lines.add("L1: رتّب أمامي");
            lines.add("ضغطة مطوّلة: إخفاء وإظهار القائمة");
        } else {
            title = "معلومات الجهاز";
            lines.add(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            lines.add("Android " + android.os.Build.VERSION.RELEASE);
            lines.add("سرعة الشاشة: " + Math.round(
                    getWindowManager().getDefaultDisplay().getRefreshRate()) + " Hz");
            lines.add("الجيروسكوب: " + (rotationSensor == null ? "غير متوفر" : "متوفر"));
            lines.add("آخر زر وصل: " + lastInput);
            try {
                lines.add("VR Boxes " + getPackageManager()
                        .getPackageInfo(getPackageName(), 0).versionName);
            } catch (PackageManager.NameNotFoundException e) {
                lines.add("VR Boxes");
            }
        }
        label(canvas, title, 640, 275, 46);
        for (int i = 0; i < lines.size(); i++) {
            boolean small = tab == CREDITS;
            label(canvas, lines.get(i), 640, 370 + i * (small ? 56 : 75), small ? 24 : 36);
        }
    }

    private void ambient(int step) {
        ambienceLevel = Math.max(0, Math.min(100, ambienceLevel + step));
        ambience.volume = ambienceLevel / 100f;
        getPreferences(MODE_PRIVATE).edit().putInt("ambience", ambienceLevel).apply();
        drawMenu();
    }

    private void volume(int step) {
        getSystemService(android.media.AudioManager.class).adjustStreamVolume(
                android.media.AudioManager.STREAM_MUSIC, step, 0);
        drawMenu();
    }

    private void loadSettings() {
        android.content.SharedPreferences saved = getPreferences(MODE_PRIVATE);
        for (int i = 0; i < lens.length; i++) lens[i] = saved.getInt(KEYS[i], DEFAULTS[i]);
        loadCamera();
        loadHand();
        applyPlace(saved.getString("place", "campfire"));
        curve = saved.getInt("curve", 0);
        brightness = saved.getInt("brightness", 0);
        loadLooks();
        headTracking = saved.getBoolean("head", true);
        headPointer = saved.getBoolean("headPointer", false);
        touchOn = saved.getBoolean("touch", true);
        devicesOn = saved.getBoolean("devices", true);
        quality = saved.getInt("quality", 1);
        fps = saved.getInt("fps", 60);
        clarity = saved.getInt("clarity", 1);
        theme = saved.getInt("theme", 0);
        dwell = saved.getInt("dwell", 15);
        mouseSpeed = saved.getInt("mouse", 70);
        padSpeed = saved.getInt("pad", 80);
        ambienceLevel = saved.getInt("ambience", 50);
        ambience.volume = ambienceLevel / 100f;
        applyLens();
        applyCurve();
        applyBrightness();
        applyQuality();
        applyTheme();
        applyHead();
        updateCamera();
    }

    private void applyHead() {
        if (!headTracking) {
            stopMoving();
            renderer.yaw = renderer.pitch = 0;
            renderer.menuYaw = renderer.menuPitch = 0;
        }
        followGaze();
        applyGaze();
    }

    /** With head pointing, looking at one spot for a while clicks it. */
    private void dwellStep() {
        if (!renderer.gaze || handVisible() || !renderer.aimed || dwell == 0 || pressed || moving >= 0 || gameMode) {
            if (!renderer.aimed) anchorX = -1;
            return;
        }
        float x = renderer.yaw, y = renderer.pitch;
        long now = android.os.SystemClock.uptimeMillis();
        if (anchorX < 0 || Math.hypot(x - anchorX, y - anchorY) > (dwelled ? 0.06 : 0.03)) {
            anchorX = x;
            anchorY = y;
            anchorTime = now;
            dwelled = false;
        } else if (!dwelled && now - anchorTime >= dwell * 100L) {
            dwelled = true;
            press();
            release();
        }
    }

    private void toggleInput(int which) {
        if (which == 3) {
            handOn = !handOn;
            if (!handOn) handPinch = false;
            handChanged();
            return;
        }
        // Clicking needs the phone screen or a controller, so one of them stays on
        if ((which == 1 && touchOn && !devicesOn) || (which == 2 && devicesOn && !touchOn)) {
            message("لازم يبقى اللمس أو الأجهزة الموصولة شغال");
            return;
        }
        if (which == 0) headPointer = !headPointer;
        else if (which == 1) touchOn = !touchOn;
        else devicesOn = !devicesOn;
        getPreferences(MODE_PRIVATE).edit().putBoolean("headPointer", headPointer)
                .putBoolean("touch", touchOn).putBoolean("devices", devicesOn).apply();
        applyGaze();
        drawMenu();
    }

    private void applyGaze() {
        renderer.gaze = headPointer && headTracking && rotationSensor != null;
    }

    private void change(int row, int amount) {
        lens[row] = Math.max(MIN[row], Math.min(MAX[row], lens[row] + amount));
        saveLens();
        drawMenu();
    }

    private void zoom(int amount) {
        change(1, amount);
    }

    private void drawRoundIcon(Canvas canvas, Drawable icon, int cx, int cy, int radius,
                              boolean app) {
        int size = radius * 2;
        Bitmap square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas inner = new Canvas(square);
        inner.drawColor(Color.WHITE);
        if (icon instanceof android.graphics.drawable.AdaptiveIconDrawable) {
            android.graphics.drawable.AdaptiveIconDrawable layers =
                    (android.graphics.drawable.AdaptiveIconDrawable) icon;
            int extra = size / 4;  // adaptive layers have a hidden border
            for (Drawable layer : new Drawable[]{layers.getBackground(), layers.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(-extra, -extra, size + extra, size + extra);
                layer.draw(inner);
            }
        } else {
            int margin = app ? size / 10 : 0;
            icon.setBounds(margin, margin, size - margin, size - margin);
            icon.draw(inner);
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        android.graphics.BitmapShader shader = new android.graphics.BitmapShader(square,
                android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
        android.graphics.Matrix move = new android.graphics.Matrix();
        move.setTranslate(cx - radius, cy - radius);
        shader.setLocalMatrix(move);
        paint.setShader(shader);
        canvas.drawCircle(cx, cy, radius, paint);
    }

    private void drawLauncher() {
        Bitmap bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint back = paint(Color.WHITE);
        back.setShader(new android.graphics.LinearGradient(0, 16, 0, 176, 0xf0343846, 0xf0101218,
                android.graphics.Shader.TileMode.CLAMP));
        back.setShadowLayer(14, 0, 0, 0xffffc94d);
        canvas.drawCircle(96, 96, 76, back);
        Paint ring = paint(0xffffd36a);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(6);
        canvas.drawCircle(96, 96, 76, ring);
        // a headset with its two lenses and strap
        Paint white = paint(Color.WHITE);
        canvas.drawRoundRect(48, 70, 144, 126, 20, 20, white);
        Paint dark = paint(0xff14161d);
        canvas.drawCircle(73, 96, 15, dark);
        canvas.drawCircle(119, 96, 15, dark);
        canvas.drawArc(84, 112, 108, 140, 180, 180, true, dark);
        Paint strap = paint(Color.WHITE);
        strap.setStyle(Paint.Style.STROKE);
        strap.setStrokeWidth(7);
        strap.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawArc(56, 48, 136, 100, 200, 140, false, strap);
        renderer.launcher = bitmap;
    }

    // ---------- What the cursor rests on grows and glows ----------

    private android.graphics.RectF hovered;

    /** The buttons of the window bar, in the bar picture. */
    private static List<android.graphics.RectF> barButtons() {
        List<android.graphics.RectF> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) all.add(new android.graphics.RectF(345 + i * 100, 8, 435 + i * 100, 86));
        for (int i = 0; i < 9; i++) all.add(new android.graphics.RectF(195 + i * 100, 104, 285 + i * 100, 186));
        float[][] low = {{300, 360}, {400, 460}, {495, 855}, {890, 950}, {976, 1064}};
        for (float[] x : low) all.add(new android.graphics.RectF(x[0], 202, x[1], 258));
        return all;
    }

    private void hoverStep() {
        android.graphics.RectF now = null;
        int slot = renderer.active;
        float x = renderer.cursorX, y = renderer.cursorY;
        if (renderer.showMenu) {
            if (tab != KEYBOARD) {
                for (Hit hit : hits) {
                    if (hit.area.contains(x * VrRenderer.WIDTH, y * VrRenderer.MENU_HEIGHT)) {
                        now = new android.graphics.RectF(hit.area);
                        break;
                    }
                }
            }
        } else if (slots[slot] != null && !renderer.onLauncher && moving < 0 && !gameMode) {
            float high = renderer.high[slot];
            float bx = ((x - 0.5f) * renderer.wide[slot] + 0.5f) * 1280;
            float by = ((y - 1f) * high - VrRenderer.BAR_TOP) / VrRenderer.BAR_HEIGHT * 260;
            for (android.graphics.RectF button : barButtons()) {
                if (button.contains(bx, by)) now = button;
            }
        }
        if (now == null ? hovered == null : now.equals(hovered)) return;
        hovered = now;
        if (renderer.showMenu) drawMenu();
        else if (slots[slot] != null) drawBar();
    }

    /** Draws one part of a picture again, larger, inside a white and gold glow. */
    private void lift(Bitmap bitmap, Canvas canvas, android.graphics.RectF area) {
        android.graphics.Rect from = new android.graphics.Rect();
        area.roundOut(from);
        if (!from.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return;
        Bitmap piece = Bitmap.createBitmap(bitmap, from.left, from.top, from.width(), from.height());
        float grow = from.width() > 500 ? 1.03f : 1.14f;
        float w = from.width() * grow / 2, h = from.height() * grow / 2;
        android.graphics.RectF to = new android.graphics.RectF(from.exactCenterX() - w,
                from.exactCenterY() - h, from.exactCenterX() + w, from.exactCenterY() + h);
        float round = Math.min(w, h) * 0.55f;
        android.graphics.Path shape = new android.graphics.Path();
        shape.addRoundRect(to, round, round, android.graphics.Path.Direction.CW);
        canvas.save();
        canvas.clipPath(shape);
        canvas.drawBitmap(piece, null, to, paint(Color.WHITE));
        canvas.restore();
        Paint gold = paint(0xffffd36a);
        gold.setStyle(Paint.Style.STROKE);
        gold.setStrokeWidth(6);
        gold.setShadowLayer(18, 0, 0, 0xffffc94d);
        canvas.drawRoundRect(to, round, round, gold);
        Paint white = paint(Color.WHITE);
        white.setStyle(Paint.Style.STROKE);
        white.setStrokeWidth(2);
        white.setShadowLayer(8, 0, 0, Color.WHITE);
        canvas.drawRoundRect(to, round, round, white);
    }

    private void arrow(Canvas canvas, float x, float y, boolean down, boolean end, Paint p) {
        float tip = down ? 9 : -9;
        canvas.drawLine(x - 17, y - tip, x, y + tip, p);
        canvas.drawLine(x, y + tip, x + 17, y - tip, p);
        if (end) canvas.drawLine(x - 17, y + tip * 2.4f, x + 17, y + tip * 2.4f, p);
    }

    private void drawBar() {
        Bitmap bitmap = Bitmap.createBitmap(1280, 260, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        barFor = slots[renderer.active];
        if (moving >= 0 || gameMode) {
            glass(canvas, 100, 100, 1180, 190, 45);
            label(canvas, gameMode ? "وضع اللعب: للرجوع زر الوسط أو Select + Start"
                    : "دير راسك للمكان الي تريده، واضغط حتى يثبت", 640, 158, 36);
            renderer.bar = bitmap;
            return;
        }
        Paint p = outline(ink);

        // Top: back ten seconds, play, forward, speed, bigger, mute
        glass(canvas, 340, 4, 940, 90, 43);
        float y = 47;
        for (int i = 0; i < 2; i++) {
            float x = i == 0 ? 390 : 590;
            canvas.drawArc(x - 18, y - 18, x + 18, y + 18, i == 0 ? 230 : -50, i == 0 ? -290 : 290,
                    false, p);
            float head = i == 0 ? x - 11 : x + 11;
            canvas.drawLine(head, y - 15, head, y - 27, p);
            canvas.drawLine(head, y - 15, head + (i == 0 ? 12 : -12), y - 15, p);
        }
        android.graphics.Path play = new android.graphics.Path();
        play.moveTo(478, y - 17);
        play.lineTo(506, y);
        play.lineTo(478, y + 17);
        play.close();
        canvas.drawPath(play, p);
        label(canvas, "×1", 690, y + 12, 34);
        canvas.drawLine(776, y + 14, 804, y - 14, p);
        canvas.drawLine(788, y - 14, 804, y - 14, p);
        canvas.drawLine(804, y - 14, 804, y + 2, p);
        canvas.drawLine(776, y + 14, 776, y - 2, p);
        canvas.drawLine(776, y + 14, 792, y + 14, p);
        canvas.drawRect(868, y - 8, 882, y + 8, p);
        canvas.drawLine(882, y - 8, 896, y - 18, p);
        canvas.drawLine(896, y - 18, 896, y + 18, p);
        canvas.drawLine(896, y + 18, 882, y + 8, p);
        canvas.drawLine(904, y - 9, 918, y + 9, p);
        canvas.drawLine(918, y - 9, 904, y + 9, p);

        // Middle: bottom, down, up, top, settings, rotate, voice, search, back
        glass(canvas, 190, 100, 1090, 190, 45);
        y = 145;
        arrow(canvas, 240, y - 4, true, true, p);
        arrow(canvas, 340, y, true, false, p);
        arrow(canvas, 440, y, false, false, p);
        arrow(canvas, 540, y + 4, false, true, p);
        drawSymbol(canvas, SETTINGS, 640, y, ink);
        canvas.drawRoundRect(727, y - 22, 753, y + 22, 7, 7, p);
        canvas.drawRoundRect(830, y - 26, 850, y + 4, 10, 10, p);
        canvas.drawArc(820, y - 18, 860, y + 14, 0, 180, false, p);
        canvas.drawLine(840, y + 14, 840, y + 26, p);
        canvas.drawCircle(936, y - 4, 17, p);
        canvas.drawLine(948, y + 8, 962, y + 22, p);
        canvas.drawLine(1032, y - 18, 1050, y, p);
        canvas.drawLine(1050, y, 1032, y + 18, p);

        // Bottom: menu, close, move, pin, game
        y = 230;
        glass(canvas, 304, y - 26, 356, y + 26, 26);
        for (int i = 0; i < 4; i++) {
            float l = 318 + (i % 2) * 14, t = y - 12 + (i / 2) * 14;
            canvas.drawRoundRect(l, t, l + 10, t + 10, 3, 3, paint(ink));
        }
        glass(canvas, 404, y - 26, 456, y + 26, 26);
        canvas.drawLine(421, y - 9, 439, y + 9, p);
        canvas.drawLine(439, y - 9, 421, y + 9, p);
        canvas.drawRoundRect(500, y - 6, 850, y + 6, 6, 6, paint(0xa6ffffff));
        glass(canvas, 894, y - 26, 946, y + 26, 26);
        if (pinned) canvas.drawCircle(920, y, 24, paint(ACCENT));
        canvas.drawCircle(920, y - 7, 9, p);
        canvas.drawLine(920, y + 2, 920, y + 18, p);
        glass(canvas, 980, y - 26, 1060, y + 26, 26);
        canvas.drawRoundRect(996, y - 14, 1044, y + 14, 12, 12, p);
        canvas.drawLine(1005, y, 1015, y, p);
        canvas.drawLine(1010, y - 5, 1010, y + 5, p);
        canvas.drawPoint(1032, y, p);
        if (hovered != null && !renderer.showMenu) lift(bitmap, canvas, hovered);
        renderer.bar = bitmap;
    }

    private void mediaKey(int code) {
        int slot = renderer.active;
        send(s -> s.key(slot, code));
    }

    private boolean isSite(int slot) {
        return SITES.containsKey(slots[slot])
                && !getPreferences(MODE_PRIVATE).getBoolean("native_" + slots[slot], false);
    }

    private void enlarge() {
        int slot = renderer.active;
        float by = enlarged[slot] ? 1 / 1.35f : 1.35f;
        enlarged[slot] = !enlarged[slot];
        renderer.wide[slot] *= by;
        renderer.high[slot] *= by;
    }

    private void clickBar(float x, float y) {
        float px = x * 1280, py = y * 260;
        int slot = renderer.active;
        if (moving >= 0 || gameMode || slots[slot] == null) return;
        if (py < 95) {
            if (px < 340 || px >= 940) return;
            switch ((int) ((px - 340) / 100)) {
                case 0: mediaKey(KeyEvent.KEYCODE_MEDIA_REWIND); break;
                case 1: mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); break;
                case 2: mediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); break;
                case 3:
                    if (isSite(slot)) mediaKey(KeyEvent.KEYCODE_MEDIA_STEP_FORWARD);
                    else message("تغيير السرعة يشتغل بنسخ المواقع بس");
                    break;
                case 4: enlarge(); break;
                default: mediaKey(isSite(slot) ? KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD
                        : KeyEvent.KEYCODE_VOLUME_MUTE);
            }
        } else if (py < 195) {
            if (px < 190 || px >= 1090) return;
            switch ((int) ((px - 190) / 100)) {
                case 0: scroll(true, 6); break;
                case 1: scroll(true, 1); break;
                case 2: scroll(false, 1); break;
                case 3: scroll(false, 6); break;
                case 4:
                    showMenu(true);
                    show(SETTINGS, 0);
                    break;
                case 5: rotate(); break;
                case 6: listen(); break;
                case 7: showKeyboard(); break;
                default: appBack();
            }
        } else if (px >= 290 && px < 380) {
            showMenu(true);
        } else if (px >= 390 && px < 480) {
            closeWindow(slot);
        } else if (px >= 490 && px < 870) {
            startMoving();
        } else if (px >= 885 && px < 960) {
            pinned = !pinned;
            drawBar();
        } else if (px >= 970 && px < 1070) {
            enterGame();
        }
    }

    private void scroll(boolean down, int times) {
        int slot = renderer.active;
        int x = slotWidth[slot] / 2;
        int from = slotHeight[slot] * (down ? 3 : 1) / 4;
        int to = slotHeight[slot] * (down ? 1 : 3) / 4;
        send(s -> {
            for (int i = 0; i < times; i++) s.swipe(slot, x, from, x, to, times == 1 ? 350 : 80);
        });
    }

    /** Screen size of a window in pixels, and how it looks in the room. */
    private void setShape(int slot, int w, int h) {
        boolean upright = h > w;
        slotWidth[slot] = w;
        slotHeight[slot] = h;
        enlarged[slot] = false;
        // An upright window is laid out like a phone, a wide one like a tablet
        slotDpi[slot] = upright ? w * 4 / 9 : w / 6;
        renderer.high[slot] = upright ? 1.45f : 1f;
        renderer.wide[slot] = upright ? 1.45f * 81 / 256 : 1f;
        renderer.setBufferSize(slot, w, h);
    }

    private void rotate() {
        int slot = renderer.active;
        if (slots[slot] == null) return;
        String pkg = slots[slot];
        if (SITES.containsKey(pkg)) {  // swap between the wide site and the upright app
            boolean wantApp = !getPreferences(MODE_PRIVATE).getBoolean("native_" + pkg, false);
            getPreferences(MODE_PRIVATE).edit().putBoolean("native_" + pkg, wantApp)
                    .putBoolean("upright_" + pkg, true).apply();
            closeWindow(slot);
            for (ResolveInfo info : apps) {
                if (info.activityInfo.packageName.equals(pkg)) {
                    open(info);
                    break;
                }
            }
            return;
        }
        boolean upright = slotHeight[slot] <= slotWidth[slot];
        int longer = Math.max(slotWidth[slot], slotHeight[slot]);
        int shorter = longer * 9 / 16;
        int w = upright ? shorter : longer, h = upright ? longer : shorter;
        setShape(slot, w, h);
        getPreferences(MODE_PRIVATE).edit().putBoolean("upright_" + slots[slot], upright).apply();
        int dpi = slotDpi[slot];
        send(s -> s.resize(slot, w, h, dpi));
    }

    // ---------- Games ----------

    /** The controller goes to the game only, until the middle button or Select+Start. */
    private void enterGame() {
        int slot = renderer.active;
        if (slots[slot] == null) return;
        gameMode = true;
        renderer.game = true;
        stickX = stickY = rightStick = 0;
        view.releasePointerCapture();
        drawBar();
        send(s -> {
            s.watch(true);
            s.tap(slot, 1, 1);  // moves the controller to that window
        });
        handler.postDelayed(gameWatch, 1000);
    }

    private final Runnable gameWatch = new Runnable() {
        @Override public void run() {
            IVrService s = service;
            if (!gameMode || s == null) return;
            worker.execute(() -> {
                try {
                    if (s.exitRequested()) runOnUiThread(() -> leaveGame());
                } catch (Exception e) {
                    message(e.toString());
                }
            });
            handler.postDelayed(this, 400);
        }
    };

    private void leaveGame() {
        if (!gameMode) return;
        gameMode = false;
        renderer.game = false;
        handler.removeCallbacks(gameWatch);
        drawBar();
        send(s -> s.watch(false));  // and send() takes the controller back
    }

    // ---------- Resizing ----------

    /** A press just outside the window grabs that edge or corner. */
    private boolean grabEdge() {
        int slot = renderer.active;
        if (renderer.showMenu || slots[slot] == null) return false;
        float x = renderer.cursorX, y = renderer.cursorY;
        float below = 1f + VrRenderer.BAR_TOP / renderer.high[slot];
        if (y >= below) return false;  // that is the bar
        resizeX = x < 0f || x > 1f;
        resizeY = y < 0f || y > 1f;
        if (!resizeX && !resizeY) return false;
        // near a corner, either side counts as the corner
        boolean nearX = x < 0.12f || x > 0.88f, nearY = y < 0.14f || y > 0.86f;
        if (resizeX && nearY) resizeY = true;
        if (resizeY && nearX) resizeX = true;
        grabX = Math.abs(x - 0.5f);
        grabY = Math.abs(y - 0.5f);
        startWide = renderer.wide[slot];
        startHigh = renderer.high[slot];
        renderer.resizing = true;
        return true;
    }

    private static float limit(float size) {
        return Math.max(0.3f, Math.min(1.8f, size));
    }

    private void resizeStep() {
        int slot = renderer.active;
        float wide = renderer.wide[slot], high = renderer.high[slot];
        float x = renderer.cursorX - 0.5f, y = renderer.cursorY - 0.5f;
        float newWide = wide, newHigh = high;
        if (resizeX && resizeY) {  // corner: bigger or smaller, same shape
            float k = (Math.abs(x) / grabX + Math.abs(y) / grabY) / 2;
            k = Math.max(k, Math.max(0.3f / wide, 0.3f / high));
            k = Math.min(k, Math.min(1.8f / wide, 1.8f / high));
            newWide = wide * k;
            newHigh = high * k;
        } else if (resizeX) {
            newWide = limit(wide * Math.abs(x) / grabX);
        } else {
            newHigh = limit(high * Math.abs(y) / grabY);
        }
        renderer.wide[slot] = newWide;
        renderer.high[slot] = newHigh;
        // The cursor stays where it was in the room
        renderer.cursorX = 0.5f + x * wide / newWide;
        renderer.cursorY = 0.5f + y * high / newHigh;
    }

    private boolean resized() {
        int slot = renderer.active;
        return Math.abs(renderer.wide[slot] - startWide) > 0.03f
                || Math.abs(renderer.high[slot] - startHigh) > 0.03f;
    }

    private void endResize() {
        if (!renderer.resizing) return;
        renderer.resizing = false;
        int slot = renderer.active;
        renderer.clampCursor(false);
        // A side changes the shape, so the app gets a new screen size to fill it
        if (resizeX == resizeY || slots[slot] == null) return;
        int w = Math.round(slotWidth[slot] * renderer.wide[slot] / startWide / 2) * 2;
        int h = Math.round(slotHeight[slot] * renderer.high[slot] / startHigh / 2) * 2;
        w = Math.max(360, Math.min(2560, w));
        h = Math.max(360, Math.min(2560, h));
        slotWidth[slot] = w;
        slotHeight[slot] = h;
        renderer.setBufferSize(slot, w, h);
        int newWidth = w, newHeight = h, dpi = slotDpi[slot];
        send(s -> s.resize(slot, newWidth, newHeight, dpi));
    }

    private void showMenu(boolean show) {
        renderer.showMenu = show;
        hovered = null;
        renderer.cursorX = Math.max(0f, Math.min(1f, renderer.cursorX));
        renderer.cursorY = Math.max(0f, Math.min(1f, renderer.cursorY));
        if (show) leaveGame();
        stopMoving();
        endResize();
        anchorX = -1;
        if (show) {
            tab = APPS;
            // The menu appears where you are looking; windows stay where they are
            placeMenu();
            drawMenu();
        } else {
            drawBar();
        }
    }

    private void applyLens() {
        renderer.separation = lens[0] / 100f;
        renderer.size = lens[1] / 100f;
        renderer.lift = lens[2] / 100f;
        renderer.distortion = lens[3] / 100f;
    }

    private void saveLens() {
        android.content.SharedPreferences.Editor editor = getPreferences(MODE_PRIVATE).edit();
        for (int i = 0; i < lens.length; i++) editor.putInt(KEYS[i], lens[i]);
        editor.apply();
        applyLens();
    }

    private void turnPage(int step) {
        int pages = Math.max(1, (apps.size() + PER_PAGE - 1) / PER_PAGE);
        page = (page + step + pages) % pages;
        drawMenu();
    }

    // ---------- Actions ----------

    private interface Action {
        void run(IVrService service) throws Exception;
    }

    /** Sends a command, then takes focus back so the controller keeps working. */
    private void send(Action action) {
        IVrService s = service;
        if (s == null) {
            message("Shizuku غير متصل");
            return;
        }
        worker.execute(() -> {
            try {
                action.run(s);
                Thread.sleep(150);
                if (!gameMode && needsFocus()) s.focus();
            } catch (Exception e) {
                message(e.toString());
            }
        });
    }

    /** Holding still hides the menu, or brings it back in front of you. */
    private final Runnable longPress = () -> {
        if (pressed && Math.hypot(renderer.cursorX - pressX, renderer.cursorY - pressY) < (renderer.gaze || handVisible() ? 0.05 : 0.02)) {
            pressed = false;
            showMenu(!renderer.showMenu);
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        }
    };

    private boolean onButton;

    private void press() {
        renderer.poke();
        // A click also puts down a window that is being moved or resized
        if (moving >= 0 || renderer.resizing) {
            stopMoving();
            endResize();
            swallow = true;
            return;
        }
        onButton = !renderer.showMenu && renderer.onLauncher;
        if (!onButton && grabEdge()) return;
        pressed = true;
        pressX = renderer.cursorX;
        pressY = renderer.cursorY;
        handler.removeCallbacks(longPress);
        handler.postDelayed(longPress, 600);
    }

    private void release() {
        handler.removeCallbacks(longPress);
        if (swallow) {
            swallow = false;
            return;
        }
        if (renderer.resizing) {
            // Held and dragged: finished. A short click: keep going until the next one
            if (resized()) endResize();
            return;
        }
        if (!pressed) return;
        pressed = false;
        float x = renderer.cursorX, y = renderer.cursorY;
        if (onButton) {
            if (renderer.onLauncher) showMenu(true);
            return;
        }

        if (renderer.showMenu) {
            float px = x * VrRenderer.WIDTH, py = y * VrRenderer.MENU_HEIGHT;
            for (Hit hit : new ArrayList<>(hits)) {
                if (hit.area.contains(px, py)) {
                    hit.action.run();
                    break;
                }
            }
            return;
        }
        int slot = renderer.active;
        if (slots[slot] == null) {  // the round button
            showMenu(true);
            return;
        }
        float high = renderer.high[slot];
        if (y > 1f + VrRenderer.BAR_TOP / high) {
            clickBar((x - 0.5f) * renderer.wide[slot] + 0.5f,
                    ((y - 1f) * high - VrRenderer.BAR_TOP) / VrRenderer.BAR_HEIGHT);
            return;
        }
        if (y > 1f) return;
        int x1 = (int) (pressX * slotWidth[slot]);
        int y1 = (int) (Math.min(1f, pressY) * slotHeight[slot]);
        int x2 = (int) (x * slotWidth[slot]);
        int y2 = (int) (y * slotHeight[slot]);
        if (Math.hypot(x - pressX, y - pressY) > 0.04) {
            int lasts = handVisible() ? 500 - handSpeed * 4 : 250;
            send(s -> s.swipe(slot, x1, y1, x2, y2, lasts));
        } else {
            send(s -> s.tap(slot, x2, y2));
        }
    }

    private static boolean madeUpright(ResolveInfo info) {
        int o = info.activityInfo.screenOrientation;
        return o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT;
    }

    private void open(ResolveInfo info) {
        String pkg = info.activityInfo.packageName;
        String component = pkg + "/" + info.activityInfo.name;
        if (service == null || surfaces == null) {
            message("Shizuku غير متصل");
            return;
        }
        // Already open: bring it here
        for (int i = 0; i < slots.length; i++) {
            if (pkg.equals(slots[i])) {
                showMenu(false);
                bringHere(i);
                return;
            }
        }
        int free = -1;
        for (int i = 0; i < slots.length && free < 0; i++) {
            if (slots[i] == null) free = i;
        }
        boolean replace = free < 0;
        if (replace) free = order.get(order.size() - 1);  // the oldest window
        int slot = free;
        slots[slot] = pkg;
        showMenu(false);
        bringHere(slot);
        Surface target = surfaces[slot];
        // The site is wide; the rotate button swaps it for the app itself, upright
        boolean site = SITES.containsKey(pkg)
                && !getPreferences(MODE_PRIVATE).getBoolean("native_" + pkg, false);
        boolean upright = !site && getPreferences(MODE_PRIVATE)
                .getBoolean("upright_" + pkg, UPRIGHT.contains(pkg) || madeUpright(info));
        // Sharper windows have more pixels and the same layout
        int[][] sizes = {{960, 540}, {1280, 720}, {1920, 1080}};
        int w = sizes[clarity][upright ? 1 : 0], h = sizes[clarity][upright ? 0 : 1];
        setShape(slot, w, h);
        if (site) slotDpi[slot] = w / 8;  // room for the computer layout
        int dpi = slotDpi[slot];
        send(s -> {
            if (replace) s.close(slot);
            String output = s.createDisplay(slot, target, w, h, dpi);
            if (output.isEmpty()) {
                output = site ? s.launchWeb(slot, SITES.get(pkg)) : s.launch(slot, component);
            } else {
                output = "Error " + output;
            }
            if (output.contains("Error") || output.contains("Exception")) {
                message(output.length() > 200 ? output.substring(0, 200) : output);
            }
        });
        for (int later : new int[]{2000, 5000}) {
            handler.postDelayed(() -> {
                if (!gameMode && slots[slot] != null) send(s -> { });
            }, later);
        }
    }

    /** Back inside the window being looked at; an emptied window is removed. */
    private void appBack() {
        int slot = renderer.active;
        if (slots[slot] == null) return;
        send(s -> {
            String result = s.back(slot);
            if (result.equals("empty")) runOnUiThread(() -> closeWindow(slot));
            else if (!result.isEmpty()) message(result);
        });
    }

    private void back() {
        if (tab == KEYBOARD && renderer.showMenu) {
            closeKeyboard();
        } else if (!renderer.showMenu) {
            if (order.isEmpty()) showMenu(true);
            else appBack();
        } else if (tab >= SOUND) {
            show(SETTINGS, 1);
        } else if (tab != APPS) {
            showMenu(true);
        } else if (!order.isEmpty()) {
            showMenu(false);
        } else {
            finish();
        }
    }

    private void move(float dx, float dy) {
        renderer.cursorX += dx;
        renderer.cursorY += dy;
        renderer.clampCursor(renderer.resizing);
        if (renderer.resizing) resizeStep();
    }

    private void message(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
    }

    // ---------- Input ----------

    private final Runnable stickLoop = new Runnable() {
        @Override public void run() {
            if (Math.abs(stickX) > 0.15f || Math.abs(stickY) > 0.15f) {
                move(stickX * 0.012f * padSpeed / 80, stickY * 0.018f * padSpeed / 80);
            }
            if (renderer.resizing && (renderer.gaze || handVisible())) resizeStep();
            if (Math.abs(rightStick) > 0.6f) wheel(rightStick > 0);
            dwellStep();
            hoverStep();
            // the bar differs between windows
            if (slots[renderer.active] != null && !slots[renderer.active].equals(barFor)) drawBar();
            // 90 and 270 degrees are the two ways of holding the phone sideways
            renderer.cameraTurn = (turned() / 90 + camTurn) % 4;
            walking.upright = camera.sensorTurn(turned() + camTurn * 90);
            handler.postDelayed(this, 16);
        }
    };

    private void wheel(boolean down) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastScroll < 450 || renderer.showMenu || slots[renderer.active] == null) return;
        lastScroll = now;
        scroll(down, 1);
    }

    private boolean mouse(MotionEvent event) {
        if (!devicesOn || gameMode) return true;
        if (event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            wheel(event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0);
            return true;
        }
        if (event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) {
            move(event.getX() / 900f * mouseSpeed / 70, event.getY() / 500f * mouseSpeed / 70);
        }
        if (event.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS) {
            if (event.getActionButton() == MotionEvent.BUTTON_PRIMARY) press();
            else back();
        } else if (event.getActionMasked() == MotionEvent.ACTION_BUTTON_RELEASE
                && event.getActionButton() == MotionEvent.BUTTON_PRIMARY) {
            release();
        }
        return true;
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && !view.hasPointerCapture()) {
            view.requestPointerCapture();
        }
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            if (!devicesOn || gameMode) {
                stickX = stickY = rightStick = 0;
                return true;
            }
            float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            stickX = hatX != 0 ? hatX : event.getAxisValue(MotionEvent.AXIS_X);
            stickY = hatY != 0 ? hatY : event.getAxisValue(MotionEvent.AXIS_Y);
            rightStick = event.getAxisValue(MotionEvent.AXIS_RZ);
            if (Math.abs(stickX) > 0.5f || Math.abs(stickY) > 0.5f) lastInput = "عصا التحكم";
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    /** The phone screen works as a touchpad, for testing without a controller. */
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (gameMode) {  // touching the phone also ends a game
            if (event.getActionMasked() == MotionEvent.ACTION_UP) leaveGame();
            return true;
        }
        if (!touchOn) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchTravel = 0;
                press();
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getX() - lastTouchX, dy = event.getY() - lastTouchY;
                touchTravel += Math.abs(dx) + Math.abs(dy);
                move(dx / 1200f, dy / 700f);
                break;
            case MotionEvent.ACTION_UP:
                // A drag only moves the cursor; a tap clicks
                if (touchTravel < 20) release();
                else {
                    swallow = false;
                    endResize();
                    pressed = false;
                    handler.removeCallbacks(longPress);
                }
                break;
            default:
                break;
        }
        lastTouchX = event.getX();
        lastTouchY = event.getY();
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && event.getRepeatCount() == 0;
        int code = event.getKeyCode();
        if (first) lastInput = KeyEvent.keyCodeToString(code).replace("KEYCODE_", "");
        if (gameMode) return true;
        if (!devicesOn && code != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event);
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (first) press();
                else if (!down) release();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down) move(-0.04f, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) move(0.04f, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) move(0, -0.06f);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) move(0, 0.06f);
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_BUTTON_B:
                if (first) back();
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
                if (first) gather();
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_BUTTON_START:
                if (first) showMenu(true);
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }
}
