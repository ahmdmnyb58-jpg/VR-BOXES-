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

    private boolean pressed;
    private float pressX, pressY;
    private float stickX, stickY;
    private float lastTouchX, lastTouchY, touchTravel;

    private final Shizuku.UserServiceArgs serviceArgs = new Shizuku.UserServiceArgs(
            new ComponentName("com.vrboxes.app", VrService.class.getName()))
            .daemon(false).processNameSuffix("vr").version(1);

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
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) {
            insets.hide(WindowInsets.Type.systemBars());
            insets.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override protected void onPause() {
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
        canvas.drawColor(Color.rgb(18, 22, 34));
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(30);
        text.setTextAlign(Paint.Align.CENTER);

        int cellW = VrRenderer.WIDTH / COLUMNS, cellH = VrRenderer.HEIGHT / ROWS;
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < apps.size(); i++) {
            ResolveInfo info = apps.get(page * PER_PAGE + i);
            int cx = (i % COLUMNS) * cellW + cellW / 2;
            int top = (i / COLUMNS) * cellH;
            Drawable icon = info.loadIcon(getPackageManager());
            icon.setBounds(cx - 65, top + 40, cx + 65, top + 170);
            icon.draw(canvas);
            String name = label(info);
            if (name.length() > 14) name = name.substring(0, 13) + "…";
            canvas.drawText(name, cx, top + 212, text);
        }
        renderer.menu = bitmap;
        drawBar();
    }

    private void drawBar() {
        Bitmap bitmap = Bitmap.createBitmap(1280, 120, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(40, 44, 58));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTextSize(52);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(renderer.showMenu ? "الصفحة التالية" : "رجوع", 320, 78, paint);
        canvas.drawText(renderer.showMenu ? "الصفحة السابقة" : "القائمة", 960, 78, paint);
        canvas.drawRect(638, 15, 642, 105, paint);
        renderer.bar = bitmap;
    }

    private void showMenu(boolean show) {
        renderer.showMenu = show;
        drawBar();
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

    private void press() {
        pressed = true;
        pressX = renderer.cursorX;
        pressY = renderer.cursorY;
    }

    private void release() {
        if (!pressed) return;
        pressed = false;
        float x = renderer.cursorX, y = renderer.cursorY;

        if (y > 1f) {
            boolean leftHalf = x < 0.5f;
            if (renderer.showMenu) turnPage(leftHalf ? 1 : -1);
            else if (leftHalf) send(IVrService::back);
            else showMenu(true);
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
        if (renderer.showMenu) finish();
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
                else pressed = false;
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
