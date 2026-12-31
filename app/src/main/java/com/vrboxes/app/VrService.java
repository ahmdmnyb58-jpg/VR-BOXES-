package com.vrboxes.app;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;

/** Runs in Shizuku's process with shell permissions. */
public class VrService extends IVrService.Stub {

    private final Context context;
    // One virtual display for each floating window
    private final VirtualDisplay[] displays = new VirtualDisplay[3];
    private final String[] packages = new String[3];
    private String oldResizable;

    public VrService(Context base) {
        context = new ShellContext(base);
    }

    /** The system checks that the package name matches the shell user. */
    private static class ShellContext extends ContextWrapper {
        ShellContext(Context base) { super(base); }
        @Override public String getPackageName() { return "com.android.shell"; }
        @Override public String getOpPackageName() { return "com.android.shell"; }
        @Override public Context getApplicationContext() { return this; }
        @Override public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(2000).setPackageName("com.android.shell").build();
        }
    }

    @Override
    public synchronized String createDisplay(int slot, Surface surface, int width, int height, int dpi) {
        try {
            if (displays[slot] != null) {
                displays[slot].setSurface(surface);
                return "";
            }
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                    | (1 << 6)   // supports touch
                    | (1 << 8);  // destroy content on removal
            if (Build.VERSION.SDK_INT >= 33) {
                flags |= (1 << 10)  // trusted
                        | (1 << 11) // own display group
                        | (1 << 12); // always unlocked
            }
            Constructor<DisplayManager> constructor =
                    DisplayManager.class.getDeclaredConstructor(Context.class);
            constructor.setAccessible(true);
            DisplayManager manager = constructor.newInstance(context);
            displays[slot] = manager.createVirtualDisplay("vr-boxes-" + slot,
                    width, height, dpi, surface, flags);
            // The window keeps the shape we give it, whatever the app asks for
            int made = displays[slot].getDisplay().getDisplayId();
            run("wm set-ignore-orientation-request -d " + made + " true");
            run("wm fixed-to-user-rotation -d " + made + " enabled");

            if (oldResizable == null) {
                oldResizable = run("settings get global force_resizable_activities").trim();
                run("settings put global force_resizable_activities 1");
            }
            return "";
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return cause.toString();
        }
    }

    private int id(int slot) {
        VirtualDisplay d = displays[slot];
        return d == null ? -1 : d.getDisplay().getDisplayId();
    }

    @Override
    public String launch(int slot, String component) {
        if (id(slot) < 0) return "Error: no display";
        String pkg = component.substring(0, component.indexOf('/'));
        packages[slot] = pkg;
        run("am force-stop " + quote(pkg));
        return run("am start --display " + id(slot)
                + " --windowingMode 1 -f 0x18000000"
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
                + " -n " + quote(component));
    }

    @Override
    public void tap(int slot, int x, int y) {
        if (id(slot) >= 0) run("input -d " + id(slot) + " tap " + x + " " + y);
    }

    @Override
    public void swipe(int slot, int x1, int y1, int x2, int y2, int durationMs) {
        if (id(slot) >= 0) {
            run("input -d " + id(slot) + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2
                    + " " + durationMs);
        }
    }

    private final long[] downAt = new long[3];

    /** One finger event, put straight into the window's display. */
    @Override
    public boolean touch(int slot, int action, float x, float y) {
        int display = id(slot);
        if (display < 0) return false;
        long now = android.os.SystemClock.uptimeMillis();
        if (action == android.view.MotionEvent.ACTION_DOWN) downAt[slot] = now;
        android.view.MotionEvent.PointerProperties finger =
                new android.view.MotionEvent.PointerProperties();
        finger.id = 0;
        finger.toolType = android.view.MotionEvent.TOOL_TYPE_FINGER;
        android.view.MotionEvent.PointerCoords at = new android.view.MotionEvent.PointerCoords();
        at.x = x;
        at.y = y;
        at.pressure = action == android.view.MotionEvent.ACTION_UP ? 0f : 1f;
        at.size = 1f;
        android.view.MotionEvent event = android.view.MotionEvent.obtain(downAt[slot], now, action,
                1, new android.view.MotionEvent.PointerProperties[]{finger},
                new android.view.MotionEvent.PointerCoords[]{at}, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            android.view.MotionEvent.class.getMethod("setDisplayId", int.class)
                    .invoke(event, display);
            Class<?> manager;
            try {
                manager = Class.forName("android.hardware.input.InputManagerGlobal");
            } catch (ClassNotFoundException older) {
                manager = Class.forName("android.hardware.input.InputManager");
            }
            Object input = manager.getMethod("getInstance").invoke(null);
            return (Boolean) manager.getMethod("injectInputEvent",
                    android.view.InputEvent.class, int.class).invoke(input, event, 0);
        } catch (Throwable t) {
            return false;  // the app falls back to the input command
        } finally {
            event.recycle();
        }
    }

    /** Gives the controller back to the VR app on the phone's own screen. */
    @Override
    public void focus() {
        run("am start --display 0 --activity-reorder-to-front"
                + " -n com.vrboxes.app/.MainActivity");
    }

    private Process watcher;
    private volatile boolean exit;

    /** While a game has the controller, listens for the buttons that leave it. */
    @Override
    public synchronized void watch(boolean on) {
        if (watcher != null) watcher.destroy();
        watcher = null;
        exit = false;
        if (!on) return;
        try {
            Process process = Runtime.getRuntime().exec(new String[]{"getevent", "-lq"});
            watcher = process;
            new Thread(() -> {
                boolean select = false, start = false;
                try (java.io.BufferedReader lines = new java.io.BufferedReader(
                        new java.io.InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = lines.readLine()) != null) {
                        boolean down = line.trim().endsWith("DOWN");
                        if (line.contains("BTN_SELECT")) select = down;
                        if (line.contains("BTN_START")) start = down;
                        if ((select && start) || (down && line.contains("BTN_MODE"))) exit = true;
                    }
                } catch (java.io.IOException ignored) {
                    // the watcher was stopped
                }
            }).start();
        } catch (java.io.IOException ignored) {
            // without it the phone screen still leaves game mode
        }
    }

    @Override
    public boolean exitRequested() {
        return exit;
    }

    @Override
    public void key(int slot, int code) {
        if (id(slot) >= 0) run("input -d " + id(slot) + " keyevent " + code);
    }

    @Override
    public synchronized void resize(int slot, int width, int height, int dpi) {
        if (displays[slot] != null) displays[slot].resize(width, height, dpi);
    }

    @Override
    public String back(int slot) {
        int display = id(slot);
        if (display < 0) return "empty";
        String error = run("input -d " + display + " keyevent 4").trim();
        if (!error.isEmpty()) return error;
        try {
            Thread.sleep(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // Is anything still open on that display?
        String dump = run("dumpsys activity activities");
        int start = dump.indexOf("Display #" + display + " ");
        if (start < 0) return "";
        int end = dump.indexOf("Display #", start + 1);
        String section = dump.substring(start, end < 0 ? dump.length() : end);
        return section.contains("Hist ") ? "" : "empty";
    }

    @Override
    public synchronized void close(int slot) {
        if (packages[slot] != null) run("am force-stop " + quote(packages[slot]));
        if (displays[slot] != null) displays[slot].release();
        packages[slot] = null;
        displays[slot] = null;
    }

    @Override
    public synchronized void destroy() {
        watch(false);
        for (VirtualDisplay d : displays) {
            if (d != null) d.release();
        }
        if (oldResizable != null) {
            if (oldResizable.equals("null")) {
                run("settings delete global force_resizable_activities");
            } else {
                run("settings put global force_resizable_activities " + quote(oldResizable));
            }
        }
        System.exit(0);
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String run(String command) {
        StringBuilder out = new StringBuilder();
        try {
            Process process = new ProcessBuilder("sh", "-c", command)
                    .redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) out.append(line).append('\n');
            }
            process.waitFor();
        } catch (Exception e) {
            out.append(e);
        }
        return out.toString();
    }
}
