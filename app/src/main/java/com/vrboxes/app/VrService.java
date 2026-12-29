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
    private VirtualDisplay display;
    private int displayId = -1;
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
    public synchronized String createDisplay(Surface surface, int width, int height, int dpi) {
        try {
            if (display != null) {
                display.setSurface(surface);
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
            display = manager.createVirtualDisplay("vr-boxes", width, height, dpi, surface, flags);
            displayId = display.getDisplay().getDisplayId();

            oldResizable = run("settings get global force_resizable_activities").trim();
            run("settings put global force_resizable_activities 1");
            return "";
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return cause.toString();
        }
    }

    @Override
    public String launch(String component) {
        if (displayId < 0) return "no display";
        String pkg = component.substring(0, component.indexOf('/'));
        run("am force-stop " + quote(pkg));
        return run("am start --display " + displayId
                + " --windowingMode 1 -f 0x18000000"
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
                + " -n " + quote(component));
    }

    @Override
    public void tap(int x, int y) {
        if (displayId >= 0) run("input -d " + displayId + " tap " + x + " " + y);
    }

    @Override
    public void swipe(int x1, int y1, int x2, int y2, int durationMs) {
        if (displayId >= 0) {
            run("input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2
                    + " " + durationMs);
        }
    }

    @Override
    public String back() {
        if (displayId < 0) return "no display";
        String error = run("input -d " + displayId + " keyevent 4").trim();
        if (!error.isEmpty()) return error;
        try {
            Thread.sleep(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // Is anything still open on our display?
        String dump = run("dumpsys activity activities");
        int start = dump.indexOf("Display #" + displayId + " ");
        if (start < 0) return "";
        int end = dump.indexOf("Display #", start + 1);
        String section = dump.substring(start, end < 0 ? dump.length() : end);
        return section.contains("Hist ") ? "" : "empty";
    }

    @Override
    public synchronized void destroy() {
        if (display != null) {
            display.release();
            display = null;
            if (oldResizable != null) {
                if (oldResizable.equals("null")) {
                    run("settings delete global force_resizable_activities");
                } else {
                    run("settings put global force_resizable_activities " + quote(oldResizable));
                }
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
