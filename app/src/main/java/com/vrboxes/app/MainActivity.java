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

    private static final int COLUMNS = 5, ROWS = 3, PER_PAGE = COLUMNS * ROWS;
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
    private Surface surface;
    private int page;
    private boolean lensPage;

    private boolean headTracking;
    private SensorManager sensors;
    private Sensor rotationSensor;
    private float[] centre;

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
            .daemon(false).processNameSuffix("vr").version(2);

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IVrService.Stub.asInterface(binder);
            createDisplay();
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
            surface = s;
            createDisplay();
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

    private void createDisplay() {
        IVrService s = service;
        Surface target = surface;
        if (s == null || target == null) return;
        worker.execute(() -> {
            try {
                String error = s.createDisplay(target, VrRenderer.WIDTH, VrRenderer.HEIGHT, 213);
                if (!error.isEmpty()) message("خطأ الشاشة الوهمية: " + error);
            } catch (Exception e) {
                message(e.toString());
            }
        });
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
            if (centre == null) centre = now;

            // Viewing direction (back of the phone) seen from the centre position
            float[] forward = new float[3];
            for (int i = 0; i < 3; i++) {
                for (int world = 0; world < 3; world++) {
                    forward[i] -= centre[world * 3 + i] * now[world * 3 + 2];
                }
            }
            boolean flipped = getDisplay().getRotation() == Surface.ROTATION_270;
            float right = flipped ? -forward[1] : forward[1];
            float up = flipped ? forward[0] : -forward[0];
            renderer.yaw = (float) Math.atan2(right, -forward[2]);
            renderer.pitch = (float) Math.atan2(up, -forward[2]);
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    /** The current head direction becomes the middle of the screen. */
    private void recentre() {
        centre = null;
        renderer.yaw = 0;
        renderer.pitch = 0;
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

    private void drawMenu() {
        Bitmap bitmap = Bitmap.createBitmap(VrRenderer.WIDTH, VrRenderer.HEIGHT,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(30);
        text.setTextAlign(Paint.Align.CENTER);
        text.setShadowLayer(6, 0, 2, Color.BLACK);

        int cellW = VrRenderer.WIDTH / COLUMNS, cellH = VrRenderer.HEIGHT / ROWS;
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < apps.size(); i++) {
            ResolveInfo info = apps.get(page * PER_PAGE + i);
            int cx = (i % COLUMNS) * cellW + cellW / 2;
            int top = (i / COLUMNS) * cellH;
            drawRoundIcon(canvas, info.loadIcon(getPackageManager()), cx, top + 105, 68);
            String name = label(info);
            if (name.length() > 14) name = name.substring(0, 13) + "…";
            canvas.drawText(name, cx, top + 212, text);
        }
        renderer.menu = bitmap;
        drawBar();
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

    private void drawBar() {
        Bitmap bitmap = Bitmap.createBitmap(1280, 120, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.argb(225, 40, 44, 58));
        canvas.drawRoundRect(0, 0, 1280, 120, 60, 60, paint);
        paint.setColor(Color.WHITE);
        paint.setTextSize(52);
        paint.setTextAlign(Paint.Align.CENTER);
        String[] buttons = barButtons();
        float w = 1280f / buttons.length;
        paint.setTextSize(46);
        for (int i = 0; i < buttons.length; i++) {
            canvas.drawText(buttons[i], w * i + w / 2, 78, paint);
            if (i > 0) canvas.drawRect(w * i - 2, 15, w * i + 2, 105, paint);
        }
        renderer.bar = bitmap;
    }

    private String[] barButtons() {
        if (lensPage) return new String[]{"إعادة للأصل", "توسيط", "تم"};
        if (renderer.showMenu) return new String[]{"التالية", "توسيط", "الإعدادات", "السابقة"};
        return new String[]{"رجوع", "توسيط", "القائمة"};
    }

    private void clickBar(float x) {
        String[] buttons = barButtons();
        switch (buttons[Math.min(buttons.length - 1, (int) (x * buttons.length))]) {
            case "التالية": turnPage(1); break;
            case "السابقة": turnPage(-1); break;
            case "توسيط": recentre(); break;
            case "الإعدادات": drawLensPage(); break;
            case "رجوع": send(IVrService::back); break;
            case "القائمة":
            case "تم": showMenu(true); break;
            default:
                System.arraycopy(DEFAULTS, 0, lens, 0, lens.length);
                saveLens();
        }
    }

    private void showMenu(boolean show) {
        lensPage = false;
        renderer.showMenu = show;
        if (show) drawMenu();
        else drawBar();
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
        drawLensPage();
    }

    private void drawLensPage() {
        lensPage = true;
        Bitmap bitmap = Bitmap.createBitmap(VrRenderer.WIDTH, VrRenderer.HEIGHT,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.argb(215, 22, 24, 32));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(Color.WHITE);
        paint.setTextSize(48);
        canvas.drawText("حركة الرأس: " + (rotationSensor == null ? "غير متوفرة"
                : headTracking ? "شغالة" : "طافية"), 640, 4 * 144 + 90, paint);
        for (int i = 0; i < NAMES.length; i++) {
            int top = i * 144;
            paint.setColor(Color.rgb(50, 56, 76));
            canvas.drawRoundRect(40, top + 12, 280, top + 132, 30, 30, paint);
            canvas.drawRoundRect(1000, top + 12, 1240, top + 132, 30, 30, paint);
            paint.setColor(Color.WHITE);
            paint.setTextSize(80);
            canvas.drawText("−", 160, top + 100, paint);
            canvas.drawText("+", 1120, top + 100, paint);
            paint.setTextSize(48);
            canvas.drawText(NAMES[i] + ": " + lens[i], 640, top + 90, paint);
        }
        renderer.menu = bitmap;
        drawBar();
    }

    private void clickLensPage(float x, float y) {
        int row = Math.min(4, (int) (y * 5));
        if (row == 4) {
            headTracking = !headTracking;
            getPreferences(MODE_PRIVATE).edit().putBoolean("head", headTracking).apply();
            recentre();
            drawLensPage();
            return;
        }
        int step = x < 0.3f ? -1 : x > 0.7f ? 1 : 0;
        if (step == 0) return;
        int amount = row == 3 || row == 1 ? 5 : 2;
        lens[row] = Math.max(MIN[row], Math.min(MAX[row], lens[row] + step * amount));
        saveLens();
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

    /** Holding still brings the screen in front of the current head direction. */
    private final Runnable longPress = () -> {
        if (pressed && Math.hypot(renderer.cursorX - pressX, renderer.cursorY - pressY) < 0.02) {
            pressed = false;
            recentre();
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

        if (y > 1f) {
            clickBar(x);
            return;
        }
        if (lensPage) {
            clickLensPage(x, y);
            return;
        }
        if (renderer.showMenu) {
            int index = page * PER_PAGE
                    + Math.min(ROWS - 1, (int) (y * ROWS)) * COLUMNS
                    + Math.min(COLUMNS - 1, (int) (x * COLUMNS));
            if (index < apps.size()) open(apps.get(index));
            return;
        }
        int x1 = (int) (pressX * VrRenderer.WIDTH);
        int y1 = (int) (Math.min(1f, pressY) * VrRenderer.HEIGHT);
        int x2 = (int) (x * VrRenderer.WIDTH);
        int y2 = (int) (y * VrRenderer.HEIGHT);
        if (Math.hypot(x - pressX, y - pressY) > 0.04) {
            send(s -> s.swipe(x1, y1, x2, y2, 250));
        } else {
            send(s -> s.tap(x2, y2));
        }
    }

    private void open(ResolveInfo info) {
        String component = info.activityInfo.packageName + "/" + info.activityInfo.name;
        showMenu(false);
        send(s -> {
            String output = s.launch(component);
            if (output.contains("Error") || output.contains("Exception")) {
                message(output.length() > 200 ? output.substring(0, 200) : output);
            }
        });
    }

    private void back() {
        if (lensPage) showMenu(true);
        else if (renderer.showMenu) finish();
        else send(IVrService::back);
    }

    private void move(float dx, float dy) {
        renderer.cursorX = Math.max(0f, Math.min(1f, renderer.cursorX + dx));
        renderer.cursorY = Math.max(0f, Math.min(1.15f, renderer.cursorY + dy));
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
