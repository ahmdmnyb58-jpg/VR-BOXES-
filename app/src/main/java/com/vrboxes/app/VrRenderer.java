package com.vrboxes.app;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Draws the same picture once for each eye. */
class VrRenderer implements GLSurfaceView.Renderer {

    static final int WIDTH = 1280;
    static final int HEIGHT = 720;
    // The menu is taller than the app screen: toolbar, apps and buttons
    static final int MENU_HEIGHT = 1024;

    // Changed from the UI thread
    volatile boolean showMenu = true;
    volatile float cursorX = 0.5f, cursorY = 0.5f;
    volatile Bitmap menu, bar;
    volatile Bitmap launcher;  // the round button shown when the menu is put away
    private int launcherTexture;
    private Bitmap uploadedLauncher;
    static final int WINDOWS = 3;
    // Floating app windows: which exist, where they hang (radians), which has the cursor
    final boolean[] open = new boolean[WINDOWS];
    final float[] angle = new float[WINDOWS];
    final float[] tilt = new float[WINDOWS];
    volatile float menuYaw, menuPitch;
    volatile boolean gaze;  // the cursor follows the head
    volatile boolean aimed;  // and the head is really pointing at the panel
    volatile float scale = 1f;  // drawing resolution
    volatile int frameMillis;  // minimum time between frames, 0 for no limit
    private final int[] bufferWidth = {WIDTH, WIDTH, WIDTH};
    private final int[] bufferHeight = {HEIGHT, HEIGHT, HEIGHT};
    private float drawnScale;
    private long lastFrame;

    /** Picture size of one window, used by the next app opened in it. */
    void setBufferSize(int slot, int w, int h) {
        bufferWidth[slot] = w;
        bufferHeight[slot] = h;
        if (streams[slot] != null) streams[slot].setDefaultBufferSize(w, h);
    }

    private void viewport(int x, int y, int w, int h) {
        GLES20.glViewport(Math.round(x * drawnScale), Math.round(y * drawnScale),
                Math.round(w * drawnScale), Math.round(h * drawnScale));
    }
    volatile int active;
    // The real world from the camera, used instead of a panorama
    volatile Consumer<SurfaceTexture> onCamera;
    volatile float cameraSize = 1f;
    volatile int cameraTurn = 1;  // quarter turns
    private int cameraProgram, cameraTexture;
    private SurfaceTexture cameraStream;
    private final float[] cameraMatrix = new float[16];
    // Walking about: windows hang at this distance, in metres, around the first spot
    private static final float FAR = 1.5f;
    volatile Motion motion;
    volatile boolean resetSpot = true;
    private volatile float headX, headAhead, headUp;
    private final float[] spot = new float[3];
    private float twist;  // between the head sensor's directions and ARCore's
    private int motionTexture;
    volatile boolean glassWeather = true, floorLight = true, hideBehind = true;
    private int glowProgram;
    private boolean moved;  // the camera picture comes from ARCore

    /** Where something hanging at these angles is seen from here: angle, tilt, size. */
    float[] seen(float angle, float tilt) {
        float x = (float) (FAR * Math.sin(angle)) - headX;
        float ahead = (float) (FAR * Math.cos(angle)) - headAhead;
        float away = Math.max(0.3f, (float) Math.hypot(x, ahead));
        if (headX == 0 && headAhead == 0 && headUp == 0) return new float[]{angle, tilt, 1f};
        return new float[]{(float) Math.atan2(x, ahead), (FAR * tilt - headUp) / away,
                Math.max(0.4f, Math.min(3f, FAR / away))};
    }

    /** The opposite: the angles to store so a thing is seen in this direction. */
    float[] placed(float angle, float tilt) {
        float x = (float) Math.sin(angle), ahead = (float) Math.cos(angle);
        float along = headX * x + headAhead * ahead;
        float k = -along + (float) Math.sqrt(Math.max(0f,
                along * along - headX * headX - headAhead * headAhead + FAR * FAR));
        return new float[]{(float) Math.atan2(headX + k * x, headAhead + k * ahead),
                (tilt * k + headUp) / FAR};
    }

    private void walk() {
        Motion m = motion;
        moved = m != null && m.update(motionTexture);
        if (m == null || !moved) {
            headX = headAhead = headUp = 0;
            resetSpot = true;
            return;
        }
        if (!m.tracked) return;  // keep the last place while ARCore is lost
        float wanted = wrap(yaw - m.heading);
        if (resetSpot) {
            resetSpot = false;
            System.arraycopy(m.position, 0, spot, 0, 3);
            twist = wanted;
        }
        float change = wrap(wanted - twist);
        twist = wrap(twist + (Math.abs(change) > 0.3f ? change : change * 0.05f));
        float dx = m.position[0] - spot[0], dz = m.position[2] - spot[2];
        float far = Math.min(1.2f, (float) Math.hypot(dx, dz));
        double way = Math.atan2(dx, -dz) + twist;
        headX = (float) (far * Math.sin(way));
        headAhead = (float) (far * Math.cos(way));
        headUp = Math.max(-0.8f, Math.min(0.8f, m.position[1] - spot[1]));
    }
    // The tracked hand, in parts of the camera picture
    volatile float[] hand;       // 21 points
    volatile float[] handPoint;  // where the cursor should be, or null
    volatile int handLook = 2;   // 0 nothing, 1 the real hand, 2 a light model
    volatile boolean handOver = true;
    private int handProgram;
    private static final int[][] BONES = {
            {0, 1}, {1, 2}, {2, 3}, {3, 4}, {0, 5}, {5, 6}, {6, 7}, {7, 8},
            {5, 9}, {9, 10}, {10, 11}, {11, 12}, {9, 13}, {13, 14}, {14, 15}, {15, 16},
            {13, 17}, {17, 18}, {18, 19}, {19, 20}, {0, 17}, {0, 9}, {0, 13}};
    volatile boolean depth = true;
    volatile boolean single;  // without head tracking only the active window shows
    // Environment: which panorama, its weather effect and its colour
    volatile String place = "campfire";
    volatile int effect;
    volatile float[] tint = {1f, 1f, 1f};
    // Size of each window compared with the normal one
    final float[] wide = {1f, 1f, 1f};
    final float[] high = {1f, 1f, 1f};
    volatile boolean resizing;
    volatile boolean onLauncher;  // the cursor is on the floating button
    private float buttonYaw, buttonPitch;
    volatile boolean game;  // the controller belongs to the game
    private float seenX, seenY;
    private volatile long movedAt;

    /** Brings the cursor back, for a click that did not move it. */
    void poke() {
        movedAt = android.os.SystemClock.uptimeMillis();
    }

    /** 1 while the cursor moves, fading to nothing when it rests. */
    private float cursorAlpha() {
        // the head is never perfectly still, so it needs a bigger step
        float step = gaze ? 0.012f : 0.002f;
        if (Math.abs(cursorX - seenX) > step || Math.abs(cursorY - seenY) > step) {
            seenX = cursorX;
            seenY = cursorY;
            poke();
        }
        long rest = android.os.SystemClock.uptimeMillis() - movedAt;
        return Math.max(0f, Math.min(1f, (2400 - rest) / 500f));
    }
    private int handleProgram;
    // Distances around a window, as parts of the normal window size
    static final float MARGIN = 0.07f, BAR_TOP = 0.07f, BAR_HEIGHT = 0.36f;
    private String drawnPlace;
    private final Function<String, Bitmap> scenery;

    /** Keeps the cursor on the panel; a window also has resize edges and a bar. */
    void clampCursor(boolean free) {
        float x0 = 0, x1 = 1, y0 = 0, y1 = 1;
        if (free) {
            x0 = y0 = -1f;
            x1 = y1 = 2f;
        } else if (!showMenu) {
            float w = wide[active], h = high[active];
            float half = Math.max(w / 2 + MARGIN, 0.5f) / w;
            x0 = 0.5f - half;
            x1 = 0.5f + half;
            y0 = -MARGIN / h;
            y1 = 1f + (BAR_TOP + BAR_HEIGHT) / h;
        }
        cursorX = Math.max(x0, Math.min(x1, cursorX));
        cursorY = Math.max(y0, Math.min(y1, cursorY));
    }
    // Where the head is pointing, in radians from the centre
    volatile float yaw, pitch;
    // Lens settings
    volatile float separation = 0f, size = 1f, lift = 0f, distortion = 0.2f;

    private final Consumer<Surface[]> onSurfaces;
    private final float[] matrix = new float[16];
    private static final int COLUMNS = 32;
    private final FloatBuffer quad = buffer(columns());
    // 0 = flat; larger values make the sides of the screen come forward
    volatile float menuCurve, appCurve;

    private static float[] columns() {
        float[] points = new float[(COLUMNS + 1) * 4];
        for (int i = 0; i <= COLUMNS; i++) {
            float x = -1f + 2f * i / COLUMNS;
            points[i * 4] = x;
            points[i * 4 + 1] = -1;
            points[i * 4 + 2] = x;
            points[i * 4 + 3] = 1;
        }
        return points;
    }

    private final SurfaceTexture[] streams = new SurfaceTexture[WINDOWS];
    private final int[] videoTextures = new int[WINDOWS];
    private int menuTexture, barTexture;
    private int videoProgram, imageProgram, dotProgram;
    private Bitmap uploadedMenu, uploadedBar;
    private int width, height;
    private int lensProgram, frameBuffer, frameTexture;
    private final World world = new World();
    // A small soft copy of what is behind the panels, for the frosted glass
    private static final int SOFT = 6;
    private int glassProgram, softBuffer, softTexture, softWidth, softHeight;
    private volatile long flashAt;

    /** Lightning. */
    void flash() {
        flashAt = android.os.SystemClock.uptimeMillis();
    }
    private final long started = System.nanoTime();

    VrRenderer(Consumer<Surface[]> onSurfaces, Function<String, Bitmap> scenery) {
        this.onSurfaces = onSurfaces;
        this.scenery = scenery;
    }

    private static final String VERTEX =
            "attribute vec2 p; uniform mat4 m; uniform float flip; uniform float curve; varying vec2 uv; varying vec2 pos;"
            + "void main(){ pos = p; vec2 t = p * 0.5 + 0.5;"
            + "if (flip > 0.5) t.y = 1.0 - t.y;"
            + "uv = (m * vec4(t, 0.0, 1.0)).xy; gl_Position = vec4(p.x, p.y * (1.0 + curve * p.x * p.x) / (1.0 + curve), 0.0, 1.0); }";

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        videoProgram = program(
                "#extension GL_OES_EGL_image_external : require\n"
                + "precision highp float; uniform samplerExternalOES s; varying vec2 uv;"
                + "varying vec2 pos; uniform vec2 box; uniform float dim; uniform float fx;"
                + "uniform float time;"
                + "float rnd(vec2 c){ return fract(sin(dot(c, vec2(12.99, 78.23))) * 4375.85); }"
                + "void main(){ float r = min(box.x, box.y) * 0.09;"
                + "vec2 q = abs(pos) * box * 0.5 - (box * 0.5 - r);"
                + "float a = 1.0 - smoothstep(-1.5, 0.0, length(max(q, 0.0)) - r);"
                + "vec3 c = texture2D(s, uv).rgb;"
                // rain runs down, snow drifts, sand blows across
                + "if (fx > 0.5) { vec2 g = pos * vec2(box.x / box.y, 1.0) * (fx > 2.5 ? 28.0 : 11.0);"
                + "if (fx < 1.5) g.y += time * 1.6; else if (fx < 2.5) g.y += time * 0.6;"
                + "else g.x -= time * 9.0;"
                + "vec2 cell = floor(g); float h = rnd(cell);"
                + "if (h > 0.9) { vec2 d = fract(g) - vec2(0.3 + 0.4 * rnd(cell + 3.0), 0.5);"
                + "if (fx < 1.5) d.y *= 0.65;"
                + "float drop = 1.0 - smoothstep(0.1, 0.24, length(d));"
                + "if (fx < 1.5) c = mix(c, c * 0.75 + vec3(0.3) * smoothstep(-0.2, 0.2, d.y - d.x), drop);"
                + "else if (fx < 2.5) c = mix(c, vec3(0.93), drop * 0.8);"
                + "else c = mix(c, vec3(0.75, 0.6, 0.4), drop * 0.6); } }"
                + "gl_FragColor = vec4(c * dim * a, a); }");
        glowProgram = program(
                "precision mediump float; varying vec2 pos;"
                + "void main(){ float k = max(0.0, 1.0 - length(pos)); k = k * k * 0.16;"
                + "gl_FragColor = vec4(k * 0.85, k * 0.9, k, 0.0); }");
        imageProgram = program(
                "precision mediump float; uniform sampler2D s; varying vec2 uv;"
                + "void main(){ gl_FragColor = texture2D(s, uv); }");
        dotProgram = program(
                "precision mediump float; uniform float alpha; varying vec2 pos;"
                + "void main(){ float d = length(pos); if (d > 1.0) discard;"
                + "float soft = 1.0 - smoothstep(0.85, 1.0, d);"
                + "vec4 c = d > 0.62 ? vec4(0.0, 0.0, 0.0, 0.35) : vec4(0.9, 0.9, 0.9, 0.9);"
                + "gl_FragColor = c * soft * alpha; }");

        // A rounded line, for the resize handles
        handleProgram = program(
                "precision mediump float; uniform vec2 box; uniform float alpha; varying vec2 pos;"
                + "uniform vec3 arc;"
                + "void main(){ if (arc.z > 0.0) { float l = length((pos * arc.xy + 1.0) * 0.5);"
                + "float k = alpha * smoothstep(1.0 - arc.z - 0.04, 1.0 - arc.z, l) * (1.0 - smoothstep(0.96, 1.0, l));"
                + "gl_FragColor = vec4(k, k, k, k); return; }"
                + "float r = min(box.x, box.y) * 0.5;"
                + "vec2 q = abs(pos) * box * 0.5 - (box * 0.5 - r);"
                + "float d = length(max(q, 0.0)) - r;"
                + "float inside = 1.0 - smoothstep(-1.0, 0.0, d);"
                + "float rim = smoothstep(-2.5, -1.0, d);"
                + "float a = alpha * inside * mix(0.42, 0.85, rim);"
                + "gl_FragColor = vec4(a, a, a, a); }");

        // Bends the picture the opposite way to the headset lens
        lensProgram = program(
                "precision mediump float; uniform sampler2D s; varying vec2 pos;"
                + "uniform vec2 offset; uniform float size; uniform float k; uniform float aspect;"
                + "void main(){ vec2 c = pos - offset; vec2 a = vec2(c.x * aspect, c.y);"
                + "vec2 src = c * (1.0 + k * dot(a, a)) / size;"
                + "if (abs(src.x) > 1.0 || abs(src.y) > 1.0) gl_FragColor = vec4(0.0,0.0,0.0,1.0);"
                + "else gl_FragColor = texture2D(s, src * 0.5 + 0.5); }");

        // Panels look like frosted glass wherever their picture is see-through
        glassProgram = program(
                "precision mediump float; uniform sampler2D s; uniform sampler2D soft;"
                + "uniform vec2 area; varying vec2 uv;"
                + "void main(){ vec4 top = texture2D(s, uv);"
                + "float mask = smoothstep(0.03, 0.3, top.a);"
                + "if (mask <= 0.0) { gl_FragColor = top; return; }"
                + "highp vec2 at = gl_FragCoord.xy / area; vec2 px = 1.0 / area * 6.0;"
                + "vec3 b = texture2D(soft, at).rgb * 2.0;"
                + "for (int i = 0; i < 6; i++) { float a = float(i) * 1.0472;"
                + "vec2 d = vec2(cos(a), sin(a));"
                + "b += texture2D(soft, at + d * px * 1.6).rgb;"
                + "b += texture2D(soft, at + vec2(d.y, -d.x) * px * 3.4 + d * px * 0.9).rgb; }"
                + "b /= 14.0;"
                + "float grey = dot(b, vec3(0.299, 0.587, 0.114));"
                + "b = clamp(mix(vec3(grey), b, 1.5) * 1.05 + 0.03, 0.0, 1.0);"
                + "gl_FragColor = vec4(top.rgb + b * (1.0 - top.a) * mask, max(top.a, mask)); }");
        world.create();
        drawnPlace = null;

        cameraProgram = program(
                "#extension GL_OES_EGL_image_external : require\n"
                + "precision mediump float; uniform samplerExternalOES s; uniform mat4 tex;"
                + "uniform vec2 fit; uniform float turn; varying vec2 uv;"
                + "void main(){ vec2 p = (uv - 0.5) * fit;"
                + "if (abs(p.x) > 0.5 || abs(p.y) > 0.5) { gl_FragColor = vec4(0.0,0.0,0.0,1.0); return; }"
                + "p += 0.5; vec2 q = p;"
                + "if (turn > 2.5) q = vec2(1.0 - p.y, p.x);"
                + "else if (turn > 1.5) q = 1.0 - p;"
                + "else if (turn > 0.5) q = vec2(p.y, 1.0 - p.x);"
                + "gl_FragColor = texture2D(s, (tex * vec4(q, 0.0, 1.0)).xy); }");
        handProgram = program(
                "#extension GL_OES_EGL_image_external : require\n"
                + "precision highp float; uniform samplerExternalOES s; uniform mat4 tex;"
                + "uniform vec2 fit; uniform float turn; uniform vec2 area; uniform float real;"
                + "uniform vec4 bone[23]; uniform float thick[23];"
                + "void main(){ vec2 at = gl_FragCoord.xy; float d = 100000.0;"
                + "for (int i = 0; i < 23; i++) { vec2 a = at - bone[i].xy;"
                + "vec2 b = bone[i].zw - bone[i].xy;"
                + "float h = clamp(dot(a, b) / max(dot(b, b), 1.0), 0.0, 1.0);"
                + "d = min(d, length(a - b * h) - thick[i]); }"
                + "if (real < 0.5) { float k = (1.0 - smoothstep(-1.0, 1.5, d)) * 0.85;"
                + "gl_FragColor = vec4(vec3(0.75, 1.0, 0.95) * k, k); return; }"
                + "float k = 1.0 - smoothstep(-4.0, 3.0, d); if (k <= 0.0) discard;"
                + "vec2 p = (at / area - 0.5) * fit;"
                + "if (abs(p.x) > 0.5 || abs(p.y) > 0.5) discard;"
                + "p += 0.5; vec2 q = p;"
                + "if (turn > 2.5) q = vec2(1.0 - p.y, p.x);"
                + "else if (turn > 1.5) q = 1.0 - p;"
                + "else if (turn > 0.5) q = vec2(p.y, 1.0 - p.x);"
                + "gl_FragColor = vec4(texture2D(s, (tex * vec4(q, 0.0, 1.0)).xy).rgb * k, k); }");
        int[] room = new int[1];
        GLES20.glGenTextures(1, room, 0);
        motionTexture = room[0];
        setup(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, motionTexture);
        int[] eyeOn = new int[1];
        GLES20.glGenTextures(1, eyeOn, 0);
        cameraTexture = eyeOn[0];
        setup(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture);
        cameraStream = new SurfaceTexture(cameraTexture);
        Consumer<SurfaceTexture> ready = onCamera;
        if (ready != null) ready.accept(cameraStream);

        int[] ids = new int[2];
        GLES20.glGenTextures(2, ids, 0);
        menuTexture = ids[0];
        barTexture = ids[1];
        GLES20.glGenTextures(WINDOWS, videoTextures, 0);
        setup(GLES20.GL_TEXTURE_2D, menuTexture);
        setup(GLES20.GL_TEXTURE_2D, barTexture);
        uploadedMenu = null;
        uploadedBar = null;
        int[] extra = new int[1];
        GLES20.glGenTextures(1, extra, 0);
        launcherTexture = extra[0];
        setup(GLES20.GL_TEXTURE_2D, launcherTexture);
        uploadedLauncher = null;

        Surface[] surfaces = new Surface[WINDOWS];
        for (int i = 0; i < WINDOWS; i++) {
            setup(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTextures[i]);
            streams[i] = new SurfaceTexture(videoTextures[i]);
            streams[i].setDefaultBufferSize(bufferWidth[i], bufferHeight[i]);
            surfaces[i] = new Surface(streams[i]);
        }
        onSurfaces.accept(surfaces);
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = w;
        height = h;

        // One picture, the size of one eye, shown twice
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        frameTexture = ids[0];
        setup(GLES20.GL_TEXTURE_2D, frameTexture);
        drawnScale = scale;
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                Math.round(w / 2 * drawnScale), Math.round(h * drawnScale), 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, ids, 0);
        frameBuffer = ids[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, frameTexture, 0);

        softWidth = Math.max(16, w / 2 / SOFT);
        softHeight = Math.max(16, h / SOFT);
        GLES20.glGenTextures(1, ids, 0);
        softTexture = ids[0];
        setup(GLES20.GL_TEXTURE_2D, softTexture);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, softWidth, softHeight, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, ids, 0);
        softBuffer = ids[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, softBuffer);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, softTexture, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        int limit = frameMillis;
        long wait = lastFrame + limit - android.os.SystemClock.uptimeMillis();
        if (limit > 0 && wait > 0) android.os.SystemClock.sleep(wait);
        lastFrame = android.os.SystemClock.uptimeMillis();
        if (drawnScale != scale) {
            drawnScale = scale;
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexture);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                    Math.round(width / 2 * drawnScale), Math.round(height * drawnScale), 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        }
        float[][] videoMatrix = new float[WINDOWS][16];
        for (int i = 0; i < WINDOWS; i++) {
            streams[i].updateTexImage();
            streams[i].getTransformMatrix(videoMatrix[i]);
        }
        cameraStream.updateTexImage();
        cameraStream.getTransformMatrix(cameraMatrix);
        walk();
        android.opengl.Matrix.setIdentityM(matrix, 0);
        String wanted = place;
        if (!wanted.equals(drawnPlace)) {
            Bitmap picture = scenery.apply(wanted);
            world.load(picture);
            picture.recycle();
            drawnPlace = wanted;
        }

        Bitmap m = menu;
        if (m != null && m != uploadedMenu) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, menuTexture);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, m, 0);
            uploadedMenu = m;
        }
        Bitmap round = launcher;
        if (round != null && round != uploadedLauncher) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, launcherTexture);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, round, 0);
            uploadedLauncher = round;
        }
        Bitmap b = bar;
        if (b != null && b != uploadedBar) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, barTexture);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
            uploadedBar = b;
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        // Each eye gets its own picture: nearer things are shifted more
        for (int i = 0; i < 2; i++) {
            drawScene(i == 0 ? 1 : -1, videoMatrix);
            drawLens(i);
        }
    }

    private void drawScene(int side, float[][] videoMatrix) {
        int eye = width / 2;
        int screenW = (int) (eye * 0.84f);
        int screenH = screenW * HEIGHT / WIDTH;
        if (screenH > height * 0.7f) {
            screenH = (int) (height * 0.7f);
            screenW = screenH * WIDTH / HEIGHT;
        }
        float pixelsPerRadian = eye / 1.4f;
        int centre = (eye - screenW) / 2;
        int bottom = (height - screenH) / 2 + screenH / 12;
        int windowShift = depth ? side * (int) (eye * 0.010f) : 0;
        int menuShift = depth ? side * (int) (eye * 0.022f) : 0;

        float time = (System.nanoTime() - started) / 1000000L % 1000000L / 1000f;
        long since = android.os.SystemClock.uptimeMillis() - flashAt;
        // two quick blinks, like real lightning
        float flash = since < 500 ? (since < 90 || (since > 160 && since < 230) ? 1f
                : 0.35f * (500 - since) / 500f) : 0f;
        String here = drawnPlace;
        float tall = (float) height / eye;
        float[] colour = tint;

        int current = active;
        int activeLeft = 0, activeBottom = bottom, activeWidth = screenW, activeHeight = screenH;
        int activeMiddle = centre + screenW / 2;
        float activeSize = 1f;
        float full = drawnScale;
        for (int target = 0; target < 2; target++) {
            boolean soft = target == 0;
            // Without a panel on screen there is nothing to blur
            drawnScale = soft ? (float) softWidth / eye : full;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, soft ? softBuffer : frameBuffer);
            viewport(0, 0, eye, height);
            if ("camera".equals(here)) drawCamera(eye);
            else world.drawSky(here, colour, yaw, pitch, tall, time, flash);

            // Android bitmaps have premultiplied alpha
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            world.drawAir(here, yaw, pitch, tall, time, depth ? side * 0.032f : 0f,
                    eye * drawnScale / 1.4f);
            if (!handOver) drawHand(eye);

            // The window in use is drawn last so it stays on top
            for (int pass = 0; pass < WINDOWS; pass++) {
                int i = (current + 1 + pass) % WINDOWS;
                if (!open[i] || (single && i != current)) continue;
                float[] from = single ? new float[]{0, 0, 1f} : seen(angle[i], tilt[i]);
                float turn = single ? 0f : wrap(from[0] - yaw);
                float rise = single ? 0f : from[1] - pitch;
                int w = (int) (screenW * wide[i] * from[2]);
                int h = (int) (screenH * high[i] * from[2]);
                int middle = centre + screenW / 2 + (int) (turn * pixelsPerRadian) + windowShift;
                int left = middle - w / 2;
                int low = bottom + screenH / 2 + (int) (rise * pixelsPerRadian) - h / 2;
                if (i == current) {
                    activeLeft = left;
                    activeBottom = low;
                    activeWidth = w;
                    activeHeight = h;
                    activeMiddle = middle;
                    activeSize = from[2];
                }
                if (hideBehind && Math.abs(turn) > 1.8f) continue;  // behind the viewer
                if (floorLight && !"camera".equals(here)) {
                    viewport(left - w / 6, low - h * 3 / 4, w * 4 / 3, h / 2);
                    GLES20.glUseProgram(glowProgram);
                    draw(glowProgram, 0, 0, matrix, false);
                }
                viewport(left, low, w, h);
                GLES20.glUseProgram(videoProgram);
                int weather = effect;
                float fx = !glassWeather ? 0f : weather == 1 || weather == 4 || weather == 5 ? 1f
                        : weather == 2 ? 2f : weather == 3 ? 3f : 0f;
                GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "box"), w, h);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "dim"),
                        showMenu ? 0.4f : 1f);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "fx"), fx);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "time"), time);
                bend = appCurve;
                draw(videoProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTextures[i],
                        videoMatrix[i], false);
                bend = 0;
            }
        }
        drawnScale = full;

        int boxLeft = activeLeft, boxBottom = activeBottom;
        int boxWidth = activeWidth, boxHeight = activeHeight;
        boolean cursor = open[current] && !(game && !showMenu);
        if (showMenu) {
            float[] from = seen(menuYaw, menuPitch);
            boxWidth = (int) (screenW * from[2]);
            boxHeight = (int) (screenW * MENU_HEIGHT / WIDTH * from[2]);
            boxLeft = centre + screenW / 2 - boxWidth / 2
                    + (int) (wrap(from[0] - yaw) * pixelsPerRadian) + menuShift;
            boxBottom = (height - boxHeight) / 2
                    + (int) ((from[1] - pitch) * pixelsPerRadian);
            viewport(boxLeft, boxBottom, boxWidth, boxHeight);
            bend = menuCurve;
            drawGlass(menuTexture);
            bend = 0;
            cursor = true;
        } else if (open[current]) {
            viewport(activeMiddle - (int) (screenW * activeSize) / 2,
                    activeBottom - (int) (screenH * activeSize * (BAR_TOP + BAR_HEIGHT)),
                    (int) (screenW * activeSize), (int) (screenH * activeSize * BAR_HEIGHT));
            drawGlass(barTexture);
        }

        // The floating button follows the head round, but holds still enough to be aimed at
        int[] button = null;
        if (!showMenu && !game) {
            float turned = wrap(yaw - buttonYaw), raised = pitch - buttonPitch;
            if (Math.abs(turned) > 0.35f) {
                buttonYaw = wrap(buttonYaw + (turned - Math.signum(turned) * 0.35f) * 0.08f);
            }
            if (raised > 0.3f) buttonPitch += (raised - 0.3f) * 0.08f;
            else if (raised < -0.9f) buttonPitch += (raised + 0.9f) * 0.08f;
            int size = screenW / 7;
            int left = centre + screenW / 2 - size / 2
                    + (int) (wrap(buttonYaw - yaw) * pixelsPerRadian) + menuShift;
            int drop = open[current] ? screenH : screenH / 3;
            int low = height / 2 - drop + (int) ((buttonPitch - pitch) * pixelsPerRadian);
            button = new int[]{left, low, size};
            viewport(left, low, size, size);
            drawGlass(launcherTexture);
            if (!open[current]) {
                boxLeft = left;
                boxBottom = low;
                boxWidth = boxHeight = size;
                cursor = true;
            }
        }

        if (handOver) drawHand(eye);

        float[] point = handPoint;
        if (cursor && (gaze || point != null)) {
            // The cursor is wherever the hand, or the middle of the view, meets the panel
            int shift = showMenu ? menuShift : windowShift;
            float atX = eye / 2f, atY = height / 2f;
            if (point != null) {
                float[] fit = fit(eye);
                atX = ((point[0] - 0.5f) / fit[0] + 0.5f) * eye;
                atY = ((0.5f - point[1]) / fit[1] + 0.5f) * height;
            }
            boolean there = button != null && !resizing
                    && Math.abs(atX + menuShift - button[0] - button[2] / 2f) < button[2] / 2f
                    && Math.abs(atY - button[1] - button[2] / 2f) < button[2] / 2f;
            if (there) {
                boxLeft = button[0];
                boxBottom = button[1];
                boxWidth = boxHeight = button[2];
                shift = menuShift;
            }
            float x = (atX + shift - boxLeft) / boxWidth;
            float y = 1f - (atY - boxBottom) / boxHeight;
            cursorX = x;
            cursorY = y;
            if (!there) clampCursor(resizing);
            aimed = Math.abs(cursorX - x) < 0.001f && Math.abs(cursorY - y) < 0.001f;
            onLauncher = there;
        } else {
            onLauncher = false;
        }

        if (cursor) {
            int dot = Math.max(10, screenW / 62);
            // Handles appear when the cursor is on an edge of the window
            boolean outside = cursorX < 0f || cursorX > 1f || cursorY < 0f
                    || (cursorY > 1f && cursorY < 1f + BAR_TOP / high[current]);
            if (!showMenu && !onLauncher && open[current] && (resizing || outside)) {
                drawHandles(boxLeft, boxBottom, boxWidth, boxHeight, screenW);
            }
            float alpha = resizing ? 1f : cursorAlpha();
            if (alpha > 0f) {
                viewport(boxLeft + (int) (cursorX * boxWidth) - dot / 2,
                        boxBottom + (int) ((bentY() + 1f) / 2f * boxHeight) - dot / 2, dot, dot);
                GLES20.glUseProgram(dotProgram);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(dotProgram, "alpha"), alpha);
                draw(dotProgram, 0, 0, matrix, false);
            }
        }
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    /** How much of the camera picture one eye shows, across and down. */
    private float[] fit(int eye) {
        float view = (float) eye / height;
        float picture = moved ? motion.aspect : 4f / 3f;
        float x = view < picture ? view / picture : 1f;
        float y = view < picture ? 1f : picture / view;
        return new float[]{x / cameraSize, y / cameraSize};
    }

    private int turnNow() {
        // ARCore's picture starts from the sensor, the other is already turned once
        return moved ? (cameraTurn + 3) % 4 : cameraTurn;
    }

    /** The same picture for both eyes, since there is only one camera. */
    private void drawCamera(int eye) {
        float[] fit = fit(eye);
        GLES20.glUseProgram(cameraProgram);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(cameraProgram, "tex"), 1, false,
                moved ? motion.matrix : cameraMatrix, 0);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(cameraProgram, "fit"), fit[0], fit[1]);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(cameraProgram, "turn"), turnNow());
        draw(cameraProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                moved ? motionTexture : cameraTexture, matrix, false);
    }

    private void drawHand(int eye) {
        float[] points = hand;
        int look = handLook;
        if (points == null || look == 0) return;
        float[] fit = fit(eye);
        float w = eye * drawnScale, h = height * drawnScale;
        float[] at = new float[42];
        for (int i = 0; i < 21; i++) {
            at[i * 2] = ((points[i * 2] - 0.5f) / fit[0] + 0.5f) * w;
            at[i * 2 + 1] = ((0.5f - points[i * 2 + 1]) / fit[1] + 0.5f) * h;
        }
        float palm = (float) Math.hypot(at[18] - at[0], at[19] - at[1]);
        float[] bones = new float[BONES.length * 4];
        float[] thick = new float[BONES.length];
        for (int i = 0; i < BONES.length; i++) {
            int from = BONES[i][0], to = BONES[i][1];
            bones[i * 4] = at[from * 2];
            bones[i * 4 + 1] = at[from * 2 + 1];
            bones[i * 4 + 2] = at[to * 2];
            bones[i * 4 + 3] = at[to * 2 + 1];
            boolean palmBone = i == 0 || i == 4 || i == 8 || i == 12 || i == 16 || i >= 20;
            thick[i] = look == 2 ? Math.max(2f, palm * 0.03f)
                    : palm * (palmBone ? 0.25f : i < 4 ? 0.17f : 0.13f);
        }
        float left = w, right = 0, low = h, high = 0;
        for (int i = 0; i < 21; i++) {
            left = Math.min(left, at[i * 2]);
            right = Math.max(right, at[i * 2]);
            low = Math.min(low, at[i * 2 + 1]);
            high = Math.max(high, at[i * 2 + 1]);
        }
        float edge = palm * 0.3f + 6;
        left = Math.max(0, left - edge);
        low = Math.max(0, low - edge);
        right = Math.min(w, right + edge);
        high = Math.min(h, high + edge);
        if (right <= left || high <= low) return;
        GLES20.glViewport((int) left, (int) low, (int) (right - left), (int) (high - low));
        GLES20.glUseProgram(handProgram);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(handProgram, "tex"), 1, false,
                moved ? motion.matrix : cameraMatrix, 0);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(handProgram, "fit"), fit[0], fit[1]);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(handProgram, "turn"), turnNow());
        GLES20.glUniform2f(GLES20.glGetUniformLocation(handProgram, "area"), w, h);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(handProgram, "real"), look == 1 ? 1f : 0f);
        GLES20.glUniform4fv(GLES20.glGetUniformLocation(handProgram, "bone"), BONES.length,
                bones, 0);
        GLES20.glUniform1fv(GLES20.glGetUniformLocation(handProgram, "thick"), BONES.length,
                thick, 0);
        draw(handProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                moved ? motionTexture : cameraTexture, matrix, false);
    }

    private void drawGlass(int picture) {
        GLES20.glUseProgram(glassProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, softTexture);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(glassProgram, "soft"), 1);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(glassProgram, "area"),
                Math.round(width / 2 * drawnScale), Math.round(height * drawnScale));
        draw(glassProgram, GLES20.GL_TEXTURE_2D, picture, matrix, true);
    }

    private void line(int x, int y, int w, int h) {
        viewport(x, y, w, h);
        GLES20.glUseProgram(handleProgram);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(handleProgram, "box"), w, h);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(handleProgram, "alpha"),
                resizing ? 1.15f : 0.85f);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(handleProgram, "arc"), 0f, 0f, 0f);
        draw(handleProgram, 0, 0, matrix, false);
    }

    /** A quarter ring whose centre is at x, y; sx and sy say which corner it is. */
    private void corner(int x, int y, int radius, int thick, int sx, int sy) {
        viewport(sx < 0 ? x - radius : x, sy < 0 ? y - radius : y, radius, radius);
        GLES20.glUseProgram(handleProgram);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(handleProgram, "alpha"),
                resizing ? 1f : 0.85f);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(handleProgram, "arc"), sx, sy,
                (float) thick / radius);
        draw(handleProgram, 0, 0, matrix, false);
    }

    /** Corner brackets and side bars just outside the window. */
    private void drawHandles(int left, int bottom, int w, int h, int screenW) {
        int t = Math.max(8, screenW / 85), length = screenW / 13;
        int x0 = left - 2 * t, x1 = left + w + t, y0 = bottom - 2 * t, y1 = bottom + h + t;
        // curved corners that follow the window's own rounding
        int round = (int) (Math.min(w, h) * 0.09f);
        int radius = Math.max(round + 2 * t, screenW / 14);
        int inset = Math.max(round, radius - 2 * t);
        corner(left + inset, bottom + inset, radius, t, -1, -1);
        corner(left + w - inset, bottom + inset, radius, t, 1, -1);
        corner(left + inset, bottom + h - inset, radius, t, -1, 1);
        corner(left + w - inset, bottom + h - inset, radius, t, 1, 1);
        // sides
        line(left + (w - length) / 2, y0, length, t);
        line(left + (w - length) / 2, y1, length, t);
        line(x0, bottom + (h - length) / 2, t, length);
        line(x1, bottom + (h - length) / 2, t, length);
    }

    private static float wrap(float radians) {
        return (float) Math.atan2(Math.sin(radians), Math.cos(radians));
    }

    private void drawLens(int i) {
        int eye = width / 2;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(i * eye, 0, eye, height);
        GLES20.glUseProgram(lensProgram);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(lensProgram, "offset"),
                i == 0 ? -separation : separation, lift);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(lensProgram, "size"), size);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(lensProgram, "k"), distortion);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(lensProgram, "aspect"),
                (float) eye / height);
        draw(lensProgram, GLES20.GL_TEXTURE_2D, frameTexture, matrix, false);
    }

    private float bend;

    private float bentY() {
        float x = cursorX * 2f - 1f, y = 1f - cursorY * 2f;
        if (cursorY > 1f) return y;  // the bar below is flat
        float c = showMenu ? menuCurve : appCurve;
        return y * (1f + c * x * x) / (1f + c);
    }

    private void draw(int program, int target, int texture, float[] m, boolean flip) {
        GLES20.glUseProgram(program);
        if (target != 0) GLES20.glBindTexture(target, texture);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, m, 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "flip"), flip ? 1f : 0f);
        int p = GLES20.glGetAttribLocation(program, "p");
        GLES20.glEnableVertexAttribArray(p);
        GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "curve"), bend);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, (COLUMNS + 1) * 2);
    }

    private static void setup(int target, int texture) {
        GLES20.glBindTexture(target, texture);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }

    private static int program(String fragment) {
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment));
        GLES20.glLinkProgram(program);
        return program;
    }

    private static int shader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        return shader;
    }

    private static FloatBuffer buffer(float[] data) {
        FloatBuffer b = ByteBuffer.allocateDirect(data.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(data).position(0);
        return b;
    }
}
