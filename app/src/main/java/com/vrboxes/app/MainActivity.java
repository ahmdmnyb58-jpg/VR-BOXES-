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
            "com.whatsapp", "com.facebook.katana", "com.android.chrome");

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
    private static final int APPS = 0, PLACE = 1, CONTROL = 2, LENS = 3, SCREEN = 4;
    private static final int ACCENT = 0xff2ec4a6, PANEL = 0xe61c2030, BUTTON = 0xff2c3246;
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
    private float yawNow, pitchNow, yawCentre, pitchCentre;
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
            .daemon(false).processNameSuffix("vr").version(4);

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
        }));
        view = new GLSurfaceView(this) {
            @Override public boolean onCapturedPointerEvent(MotionEvent event) {
                return mouse(event);
            }
        };
        view.setEGLContextClientVersion(2);
        view.setPreserveEGLContextOnPause(true);
        view.setRenderer(renderer);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        setContentView(view);

        for (int i = 0; i < lens.length; i++) {
            lens[i] = getPreferences(MODE_PRIVATE).getInt(KEYS[i], DEFAULTS[i]);
        }
        applyLens();
        renderer.rain = getPreferences(MODE_PRIVATE).getBoolean("rain", true);
        curve = getPreferences(MODE_PRIVATE).getInt("curve", 0);
        brightness = getPreferences(MODE_PRIVATE).getInt("brightness", 0);
        applyCurve();
        applyBrightness();
        renderer.depth = getPreferences(MODE_PRIVATE).getBoolean("depth", true);
        headTracking = getPreferences(MODE_PRIVATE).getBoolean("head", true);
        sensors = getSystemService(SensorManager.class);
        rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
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
                    s.createDisplay(slot, targets[slot], VrRenderer.WIDTH,
                            VrRenderer.HEIGHT, 213);
                } catch (Exception e) {
                    message(e.toString());
                }
            });
        }
    }

    @Override protected void onResume() {
        super.onResume();
        view.onResume();
        if (rotationSensor != null) {
            sensors.registerListener(headListener, rotationSensor,
                    SensorManager.SENSOR_DELAY_GAME);
        }
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) {
            insets.hide(WindowInsets.Type.systemBars());
            insets.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override protected void onPause() {
        sensors.unregisterListener(headListener);
        view.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        Shizuku.removeBinderReceivedListener(binderListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        if (service != null) Shizuku.unbindUserService(serviceArgs, connection, true);
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) {
            view.requestFocus();
            view.requestPointerCapture();
        }
    }

    // ---------- Head tracking ----------

    private final SensorEventListener headListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent event) {
            if (!headTracking) return;
            float[] now = new float[9];
            SensorManager.getRotationMatrixFromVector(now, event.values);
            // Direction out of the back of the phone, in world axes (z is up)
            float x = -now[2], y = -now[5], z = -now[8];
            yawNow = (float) Math.atan2(x, y);
            pitchNow = (float) Math.asin(Math.max(-1f, Math.min(1f, z)));
            if (needCentre) {
                yawCentre = yawNow;
                pitchCentre = pitchNow;
                needCentre = false;
            }
            float turn = yawNow - yawCentre;
            renderer.yaw = (float) Math.atan2(Math.sin(turn), Math.cos(turn));
            renderer.pitch = pitchNow - pitchCentre;
            followGaze();
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    /** The current head direction becomes the middle of the screen. */
    private void recentre() {
        needCentre = true;
        renderer.yaw = 0;
        renderer.pitch = 0;
        followGaze();
    }

    // ---------- Windows ----------

    /** The window being looked at gets the cursor. */
    private void followGaze() {
        renderer.single = !headTracking || rotationSensor == null;
        if (renderer.single || pressed || order.isEmpty()) return;
        float best = Float.MAX_VALUE;
        for (int slot : order) {
            float turn = renderer.angle[slot] - renderer.yaw;
            float distance = (float) Math.abs(Math.atan2(Math.sin(turn), Math.cos(turn)));
            if (distance < best) {
                best = distance;
                renderer.active = slot;
            }
        }
    }

    /** Newest window in front, the one before on the right, the oldest on the left. */
    private void arrange() {
        float[] places = {0f, 1.25f, -1.25f};
        for (int i = 0; i < order.size(); i++) renderer.angle[order.get(i)] = places[i];
        for (int i = 0; i < slots.length; i++) renderer.open[i] = slots[i] != null;
        if (!order.isEmpty()) renderer.active = order.get(0);
    }

    private void closeWindow(int slot) {
        slots[slot] = null;
        order.remove(Integer.valueOf(slot));
        arrange();
        send(s -> s.close(slot));
        if (order.isEmpty()) showMenu(true);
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
        Paint p = paint(Color.WHITE);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        p.setShadowLayer(5, 0, 2, Color.BLACK);
        canvas.drawText(text, x, y, p);
    }

    private void button(Canvas canvas, String text, float l, float t, float r, float b,
                        boolean selected, Runnable action) {
        float round = (b - t) / 2;
        canvas.drawRoundRect(l, t, r, b, round, round, paint(selected ? ACCENT : BUTTON));
        label(canvas, text, (l + r) / 2, (t + b) / 2 + 13, 36);
        hits.add(new Hit(l, t, r, b, action));
    }

    private void drawMenu() {
        Bitmap bitmap = Bitmap.createBitmap(VrRenderer.WIDTH, VrRenderer.MENU_HEIGHT,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        hits.clear();
        drawToolbar(canvas);
        if (tab == APPS) drawApps(canvas);
        else drawPanel(canvas);

        button(canvas, tab == APPS ? "خروج" : "رجوع", 180, 900, 420, 990, false,
                tab == APPS ? this::finish : () -> showMenu(true));
        button(canvas, "−", 450, 900, 540, 990, false, () -> zoom(-5));
        button(canvas, "+", 570, 900, 660, 990, false, () -> zoom(5));
        button(canvas, "رتّب أمامي", 690, 900, 1100, 990, false, this::recentre);
        renderer.menu = bitmap;
    }

    private void drawToolbar(Canvas canvas) {
        canvas.drawRoundRect(190, 30, 1090, 150, 60, 60, paint(PANEL));
        // Right to left: apps, place, control, screen, lens
        int[] tabs = {APPS, PLACE, CONTROL, SCREEN, LENS};
        for (int i = 0; i < tabs.length; i++) {
            int id = tabs[i];
            float cx = 1010 - i * 150;
            if (tab == id) canvas.drawCircle(cx, 90, 50, paint(ACCENT));
            drawSymbol(canvas, id, cx, 90);
            hits.add(new Hit(cx - 75, 30, cx + 75, 150, () -> {
                tab = id;
                drawMenu();
            }));
        }
        int level = getSystemService(android.os.BatteryManager.class)
                .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        label(canvas, level + "%", 280, 104, 38);
    }

    private void drawSymbol(Canvas canvas, int id, float x, float y) {
        Paint p = paint(Color.WHITE);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        if (id == APPS) {
            for (int i = 0; i < 4; i++) {
                float l = x - 24 + (i % 2) * 28, top = y - 24 + (i / 2) * 28;
                canvas.drawRoundRect(l, top, l + 20, top + 20, 5, 5, p);
            }
        } else if (id == PLACE) {  // tree
            canvas.drawLine(x, y - 26, x - 20, y + 10, p);
            canvas.drawLine(x, y - 26, x + 20, y + 10, p);
            canvas.drawLine(x - 20, y + 10, x + 20, y + 10, p);
            canvas.drawLine(x, y + 10, x, y + 26, p);
        } else if (id == CONTROL) {  // target
            canvas.drawCircle(x, y, 24, p);
            canvas.drawCircle(x, y, 7, p);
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

    private void drawScreenPanel(Canvas canvas) {
        String[] names = {"مسطّحة", "انحناء خفيف", "انحناء كبير", "تلقائي"};
        float[] dips = {0, 5, 10, 7};
        for (int i = 0; i < names.length; i++) {
            int choice = i;
            float right = 1090 - i * 228, left = right - 210;
            boolean selected = curve == i;
            canvas.drawRoundRect(left, 220, right, 420, 34, 34,
                    paint(selected ? 0xfff0f0f0 : BUTTON));
            Paint line = paint(selected ? Color.BLACK : Color.WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(6);
            line.setStrokeJoin(Paint.Join.ROUND);
            float cx = (left + right) / 2;
            canvas.drawPath(curvedShape(cx, 295, 36, 26, dips[i]), line);
            if (i == 3) {  // small plus for automatic
                canvas.drawLine(cx + 46, 260, cx + 66, 260, line);
                canvas.drawLine(cx + 56, 250, cx + 56, 270, line);
            }
            Paint name = paint(selected ? Color.BLACK : Color.WHITE);
            name.setTextSize(32);
            name.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(names[i], cx, 390, name);
            hits.add(new Hit(left, 220, right, 420, () -> {
                curve = choice;
                getPreferences(MODE_PRIVATE).edit().putInt("curve", curve).apply();
                applyCurve();
                drawMenu();
            }));
        }
        String[] about = {"شاشة عادية مستوية", "انحناء بسيط من الجوانب",
                "تلتف حولك مثل شاشة السينما", "مسطّحة بالقائمة، ومنحنية بالتطبيقات"};
        label(canvas, about[curve], 640, 490, 34);

        label(canvas, "السطوع: " + (brightness == 0 ? "تلقائي" : brightness + "%"), 640, 640, 42);
        button(canvas, "−", 200, 580, 300, 670, false, () -> brighten(-10));
        button(canvas, "+", 980, 580, 1080, 670, false, () -> brighten(10));
        button(canvas, renderer.depth ? "رؤية العمق: شغالة" : "رؤية العمق: طافية",
                340, 720, 940, 820, renderer.depth, () -> {
                    renderer.depth = !renderer.depth;
                    getPreferences(MODE_PRIVATE).edit()
                            .putBoolean("depth", renderer.depth).apply();
                    drawMenu();
                });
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
            float cy = top ? 330 : 560;
            drawRoundIcon(canvas, info.loadIcon(getPackageManager()), (int) cx, (int) cy, 68);
            String name = label(info);
            if (name.length() > 13) name = name.substring(0, 12) + "…";
            label(canvas, name, cx, cy + 112, 30);
            hits.add(new Hit(cx - 85, cy - 80, cx + 85, cy + 130, () -> open(info)));
        }
        int pages = Math.max(1, (apps.size() + PER_PAGE - 1) / PER_PAGE);
        button(canvas, ">", 1165, 400, 1255, 490, false, () -> turnPage(-1));
        button(canvas, "<", 25, 400, 115, 490, false, () -> turnPage(1));
        if (pages <= 15) {
            for (int i = 0; i < pages; i++) {
                canvas.drawCircle(640 + ((pages - 1) / 2f - i) * 34, 760, 9,
                        paint(i == page ? ACCENT : 0x80ffffff));
            }
        } else {
            label(canvas, (page + 1) + " / " + pages, 640, 772, 34);
        }
    }

    private void drawPanel(Canvas canvas) {
        canvas.drawRoundRect(160, 190, 1120, 860, 50, 50, paint(PANEL));
        if (tab == SCREEN) {
            drawScreenPanel(canvas);
        } else if (tab == PLACE) {
            label(canvas, "المكان: غابة ليلية", 640, 290, 46);
            button(canvas, renderer.rain ? "المطر: شغال" : "المطر: طافي",
                    380, 360, 900, 460, renderer.rain, () -> {
                        renderer.rain = !renderer.rain;
                        getPreferences(MODE_PRIVATE).edit()
                                .putBoolean("rain", renderer.rain).apply();
                        drawMenu();
                    });
        } else if (tab == CONTROL) {
            String state = rotationSensor == null ? "غير متوفرة"
                    : headTracking ? "شغالة" : "طافية";
            button(canvas, "حركة الرأس: " + state, 340, 260, 940, 370, headTracking, () -> {
                headTracking = !headTracking;
                getPreferences(MODE_PRIVATE).edit().putBoolean("head", headTracking).apply();
                recentre();
                drawMenu();
            });
            label(canvas, "ضغطة مطوّلة: إخفاء وإظهار القائمة", 640, 480, 38);
            label(canvas, "زر A للاختيار، وزر B للرجوع", 640, 550, 38);
            label(canvas, "اسحب على الشاشة لتحريك المؤشر", 640, 620, 38);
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

    private void change(int row, int amount) {
        lens[row] = Math.max(MIN[row], Math.min(MAX[row], lens[row] + amount));
        saveLens();
        drawMenu();
    }

    private void zoom(int amount) {
        change(1, amount);
    }

    private void drawRoundIcon(Canvas canvas, Drawable icon, int cx, int cy, int radius) {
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
            int margin = size / 10;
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

    /** The strip under a running app. */
    private static final String[] BAR = {"رجوع", "−", "+", "رتّب أمامي", "إغلاق", "القائمة"};

    private void drawBar() {
        Bitmap bitmap = Bitmap.createBitmap(1280, 120, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawRoundRect(0, 0, 1280, 120, 60, 60, paint(PANEL));
        float w = 1280f / BAR.length;
        for (int i = 0; i < BAR.length; i++) label(canvas, BAR[i], w * i + w / 2, 76, 36);
        renderer.bar = bitmap;
    }

    private void clickBar(float x) {
        switch (Math.min(5, (int) (x * 6))) {
            case 0: appBack(); break;
            case 1: zoom(-5); break;
            case 2: zoom(5); break;
            case 3: recentre(); break;
            case 4: closeWindow(renderer.active); break;
            default: showMenu(true);
        }
    }

    private void showMenu(boolean show) {
        renderer.showMenu = show;
        renderer.cursorY = Math.min(1f, renderer.cursorY);
        if (show) {
            tab = APPS;
            recentre();  // the menu appears where you are looking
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
                startActivity(new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            } catch (Exception e) {
                message(e.toString());
            }
        });
    }

    /** Holding still hides the menu, or brings it back in front of you. */
    private final Runnable longPress = () -> {
        if (pressed && Math.hypot(renderer.cursorX - pressX, renderer.cursorY - pressY) < 0.02) {
            pressed = false;
            showMenu(!renderer.showMenu);
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        }
    };

    private void press() {
        pressed = true;
        pressX = renderer.cursorX;
        pressY = renderer.cursorY;
        handler.removeCallbacks(longPress);
        handler.postDelayed(longPress, 600);
    }

    private void release() {
        handler.removeCallbacks(longPress);
        if (!pressed) return;
        pressed = false;
        float x = renderer.cursorX, y = renderer.cursorY;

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
        if (slots[slot] == null) return;
        if (y > 1f) {
            clickBar(x);
            return;
        }
        int x1 = (int) (pressX * VrRenderer.WIDTH);
        int y1 = (int) (Math.min(1f, pressY) * VrRenderer.HEIGHT);
        int x2 = (int) (x * VrRenderer.WIDTH);
        int y2 = (int) (y * VrRenderer.HEIGHT);
        if (Math.hypot(x - pressX, y - pressY) > 0.04) {
            send(s -> s.swipe(slot, x1, y1, x2, y2, 250));
        } else {
            send(s -> s.tap(slot, x2, y2));
        }
    }

    private void open(ResolveInfo info) {
        String pkg = info.activityInfo.packageName;
        String component = pkg + "/" + info.activityInfo.name;
        if (service == null || surfaces == null) {
            message("Shizuku غير متصل");
            return;
        }
        // Already open: just bring it to the front
        for (int i = 0; i < slots.length; i++) {
            if (pkg.equals(slots[i])) {
                order.remove(Integer.valueOf(i));
                order.add(0, i);
                arrange();
                showMenu(false);
                recentre();
                arrange();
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
        order.remove(Integer.valueOf(slot));
        order.add(0, slot);
        slots[slot] = pkg;
        arrange();
        showMenu(false);
        recentre();
        arrange();
        Surface target = surfaces[slot];
        send(s -> {
            if (replace) s.close(slot);
            String output = s.createDisplay(slot, target, VrRenderer.WIDTH,
                    VrRenderer.HEIGHT, 213);
            if (output.isEmpty()) output = s.launch(slot, component);
            else output = "Error " + output;
            if (output.contains("Error") || output.contains("Exception")) {
                message(output.length() > 200 ? output.substring(0, 200) : output);
            }
        });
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
        if (!renderer.showMenu) {
            if (order.isEmpty()) showMenu(true);
            else appBack();
        } else if (tab != APPS) {
            showMenu(true);
        } else if (!order.isEmpty()) {
            showMenu(false);
        } else {
            finish();
        }
    }

    private void move(float dx, float dy) {
        renderer.cursorX = Math.max(0f, Math.min(1f, renderer.cursorX + dx));
        renderer.cursorY = Math.max(0f, Math.min(renderer.showMenu ? 1f : 1.15f, renderer.cursorY + dy));
    }

    private void message(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
    }

    // ---------- Input ----------

    private final Runnable stickLoop = new Runnable() {
        @Override public void run() {
            if (Math.abs(stickX) > 0.15f || Math.abs(stickY) > 0.15f) {
                move(stickX * 0.012f, stickY * 0.018f);
            }
            handler.postDelayed(this, 16);
        }
    };

    private boolean mouse(MotionEvent event) {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) {
            move(event.getX() / 900f, event.getY() / 500f);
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
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            stickX = hatX != 0 ? hatX : event.getAxisValue(MotionEvent.AXIS_X);
            stickY = hatY != 0 ? hatY : event.getAxisValue(MotionEvent.AXIS_Y);
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    /** The phone screen works as a touchpad, for testing without a controller. */
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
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
                if (first) recentre();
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
