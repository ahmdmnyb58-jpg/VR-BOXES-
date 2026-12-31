package com.vrboxes.app;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Random;

/**
 * The surroundings: a 360 photo on a sphere, and things that move inside it at real
 * distances, so each eye sees them a little differently.
 */
final class World {

    private static final int AROUND = 64, DOWN = 32, DROPS = 1200;

    /** Turns a point of the room into the picture of one eye. */
    private static final String VIEW =
            "uniform vec2 head; uniform float tall; uniform float eye;"
            + "vec4 view(vec3 w){"
            + "float x = w.x * cos(head.x) + w.z * sin(head.x);"
            + "float f = w.x * sin(head.x) - w.z * cos(head.x);"
            + "float ahead = f * cos(head.y) + w.y * sin(head.y);"
            + "float up = w.y * cos(head.y) - f * sin(head.y);"
            + "return vec4((x + eye) / 0.7, up / (0.7 * tall), 0.0, ahead); }";

    private int sky, air, hearth, texture;
    private final FloatBuffer quad = floats(new float[]{-1, 0, 1, 0, -1, 1, 1, 1});
    private final FloatBuffer sphere;
    private final ShortBuffer triangles;
    private final FloatBuffer seeds;

    World() {
        float[] points = new float[(AROUND + 1) * (DOWN + 1) * 5];
        int n = 0;
        for (int row = 0; row <= DOWN; row++) {
            double v = row / (double) DOWN, lat = (0.5 - v) * Math.PI;
            for (int column = 0; column <= AROUND; column++) {
                double u = column / (double) AROUND, lon = (u - 0.5) * 2 * Math.PI;
                points[n++] = (float) (Math.sin(lon) * Math.cos(lat)) * 10;
                points[n++] = (float) Math.sin(lat) * 10;
                points[n++] = (float) (-Math.cos(lon) * Math.cos(lat)) * 10;
                points[n++] = (float) u;
                points[n++] = (float) v;
            }
        }
        sphere = floats(points);
        triangles = ByteBuffer.allocateDirect(AROUND * DOWN * 12)
                .order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int row = 0; row < DOWN; row++) {
            for (int column = 0; column < AROUND; column++) {
                short a = (short) (row * (AROUND + 1) + column), b = (short) (a + AROUND + 1);
                triangles.put(new short[]{a, b, (short) (a + 1), (short) (a + 1), b,
                        (short) (b + 1)});
            }
        }
        triangles.position(0);
        // Two points for each drop, so that rain can be drawn as short lines
        Random random = new Random(5);
        float[] drops = new float[DROPS * 2 * 5];
        for (int i = 0; i < DROPS; i++) {
            float x = random.nextFloat(), y = random.nextFloat(), z = random.nextFloat();
            float r = random.nextFloat();
            for (int end = 0; end < 2; end++) {
                int at = (i * 2 + end) * 5;
                drops[at] = x;
                drops[at + 1] = y;
                drops[at + 2] = z;
                drops[at + 3] = r;
                drops[at + 4] = end;
            }
        }
        seeds = floats(drops);
    }

    private static FloatBuffer floats(float[] data) {
        FloatBuffer b = ByteBuffer.allocateDirect(data.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(data).position(0);
        return b;
    }

    void create() {
        sky = program("attribute vec3 p; attribute vec2 t; varying highp vec2 uv;" + VIEW
                + "void main(){ uv = t; gl_Position = view(p); }",
                "precision highp float; uniform sampler2D s; varying highp vec2 uv;"
                + "uniform float time; uniform vec3 tint; uniform float flash;"
                + "uniform float water; uniform float sway; uniform float twinkle;"
                + "uniform float fire; uniform float sand;"
                + "void main(){ vec2 at = uv;"
                // ripples on far water and leaves stirring in the wind
                + "float far = water * smoothstep(0.5, 0.52, at.y) * (1.0 - smoothstep(0.6, 0.68, at.y));"
                + "at.x += far * 0.0016 * sin(at.y * 900.0 - time * 2.2 + sin(at.x * 70.0));"
                + "at.y += far * 0.0009 * sin(at.x * 420.0 + time * 1.7);"
                + "at.x += sway * 0.0011 * (1.0 - smoothstep(0.3, 0.5, at.y))"
                + "* sin(time * 1.4 + at.x * 55.0 + at.y * 30.0);"
                + "vec3 c = texture2D(s, at).rgb;"
                + "float light = max(c.r, max(c.g, c.b));"
                + "c *= 1.0 + twinkle * step(at.y, 0.48) * smoothstep(0.35, 0.8, light)"
                + "* 0.7 * sin(time * 3.0 + at.x * 2900.0 + at.y * 1700.0);"
                + "c *= tint;"
                + "c = mix(c, vec3(0.78, 0.55, 0.3), sand * 0.45);"
                + "vec2 f = vec2((uv.x - 0.5) * 2.0, uv.y - 0.68);"
                + "c += fire * vec3(1.0, 0.42, 0.08) * exp(-11.0 * dot(f, f)) * 0.26"
                + "* (0.85 + 0.15 * sin(time * 11.0) * sin(time * 7.3));"
                + "c += flash * vec3(0.5, 0.55, 0.7) * (1.0 - smoothstep(0.45, 0.75, uv.y));"
                + "gl_FragColor = vec4(c, 1.0); }");

        // 1 rain, 2 snow, 3 sand, 4 embers, 5 fireflies, 6 leaves, 7 dust
        air = program("attribute vec4 seed; attribute float end; varying vec4 colour;"
                + "uniform float time; uniform float kind; uniform float focal;" + VIEW
                + "void main(){ vec3 w = (seed.xyz - 0.5) * vec3(12.0, 8.0, 12.0);"
                + "float r = seed.w; float size = 0.02; colour = vec4(0.0);"
                + "if (kind == 1.0) { if (r < 0.45) w.xz *= 0.4;"
                + "w.y = mod(seed.y * 8.0 - time * (8.0 + r * 4.0), 8.0) - 4.0 + end * 0.45;"
                + "w.x += w.y * 0.14; colour = vec4(0.68, 0.76, 0.92, 1.0) * 0.55; }"
                + "else if (kind == 2.0) { w.y = mod(seed.y * 8.0 - time * (0.45 + r * 0.4), 8.0) - 4.0;"
                + "w.x += sin(time * 0.8 + r * 30.0) * 0.35; size = 0.035 + r * 0.035; colour = vec4(0.9); }"
                + "else if (kind == 3.0) { w.x = mod(seed.x * 12.0 + time * (4.0 + r * 4.0), 12.0) - 6.0;"
                + "w.y = w.y * 0.5 - 0.6 + sin(time * 3.0 + r * 20.0) * 0.1; colour = vec4(0.8, 0.62, 0.4, 1.0) * 0.6; }"
                + "else if (kind == 4.0) { float life = fract(time * (0.18 + r * 0.25) + seed.y);"
                + "w = vec3((seed.x - 0.5) * 0.45 + sin(time * 2.0 + r * 40.0) * 0.35 * life,"
                + "-1.25 + life * 2.6, -2.6 + (seed.z - 0.5) * 0.45); size = 0.03;"
                + "colour = vec4(1.0, 0.5, 0.12, 0.0) * (1.0 - life); }"
                + "else if (kind == 5.0) { w = vec3(w.x * 0.7, -1.2 + seed.y * 1.8, w.z * 0.7);"
                + "w += vec3(sin(time * 0.5 + r * 40.0), sin(time * 0.7 + r * 23.0) * 0.4,"
                + "cos(time * 0.4 + r * 31.0)) * 0.5; size = 0.035;"
                + "float glow = step(0.82, r) * max(0.0, sin(time * 1.6 + r * 90.0));"
                + "colour = vec4(0.75, 1.0, 0.3, 0.0) * glow; }"
                + "else if (kind == 6.0) { w.y = mod(seed.y * 8.0 - time * (0.35 + r * 0.3), 8.0) - 4.0;"
                + "w.x += sin(time * 1.1 + r * 30.0) * 0.6; size = 0.045;"
                + "colour = vec4(0.6, 0.55, 0.18, 1.0) * step(0.85, r) * 0.85; }"
                + "else if (kind == 8.0) { float life = fract(time * 0.11 + seed.y);"
                + "w = vec3((seed.x - 0.5) * 0.3 + life * life * 0.9 + sin(time + r * 20.0) * 0.18 * life,"
                + "-0.7 + life * 3.0, -2.65 + (seed.z - 0.5) * 0.3); size = 0.16 + life * 0.5;"
                + "colour = vec4(0.32, 0.3, 0.3, 1.0) * 0.16 * sin(life * 3.14159); }"
                + "else if (kind == 9.0) { float life = fract(time * 1.9 + seed.y * 7.0);"
                + "w = vec3((seed.x - 0.5) * 7.0, -1.5, (seed.z - 0.5) * 7.0); size = 0.02 + life * 0.08;"
                + "colour = vec4(0.65, 0.75, 0.9, 1.0) * 0.5 * (1.0 - life); }"
                + "else { w *= 0.45; w += vec3(sin(time * 0.2 + r * 20.0), sin(time * 0.15 + r * 50.0),"
                + "cos(time * 0.17 + r * 30.0)) * 0.3; size = 0.009;"
                + "colour = vec4(1.0, 0.92, 0.75, 0.0) * step(0.6, r) * 0.45; }"
                // fade what would come right up to the face
                + "colour *= smoothstep(0.5, 1.2, length(w));"
                + "gl_Position = view(w);"
                + "gl_PointSize = clamp(size * focal / max(0.3, gl_Position.w), 1.0, 64.0); }",
                "precision mediump float; uniform highp float kind; varying vec4 colour;"
                + "void main(){ float soft = 1.0;"
                + "float d = length(gl_PointCoord - 0.5) * 2.0;"
                + "if (kind == 9.0) soft = smoothstep(0.45, 0.7, d) * (1.0 - smoothstep(0.75, 1.0, d));"
                + "else if (kind != 1.0) soft = 1.0 - smoothstep(0.4, 1.0, d);"
                + "gl_FragColor = colour * soft; }");

        // part: 0 flame, 1 light on the ground, 2 log, 3 stone, 4 mist, 5 fern frond
        // face turns a piece around the viewer, so it can stand in any direction
        hearth = program("attribute vec2 corner; varying highp vec2 at;"
                + "uniform vec3 centre; uniform vec2 size; uniform float part; uniform float turn; uniform float face;" + VIEW
                + "void main(){ at = corner; vec3 w = centre;"
                + "if (part == 1.0) w += vec3(corner.x * size.x, 0.0, (corner.y * 2.0 - 1.0) * size.y);"
                + "else { vec2 q = vec2(corner.x * size.x, part == 2.0 ? (corner.y - 0.5) * size.y : corner.y * size.y);"
                + "w.x += q.x * cos(turn) - q.y * sin(turn); w.y += q.x * sin(turn) + q.y * cos(turn); }"
                + "w.xz = vec2(w.x * cos(face) - w.z * sin(face), w.x * sin(face) + w.z * cos(face));"
                + "gl_Position = view(w); }",
                "precision highp float; varying highp vec2 at;"
                + "uniform float part; uniform float time; uniform float seed;"
                + "float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }"
                + "float noise(vec2 p){ vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);"
                + "return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),"
                + "mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y); }"
                + "void main(){ float t = mod(time, 600.0);"
                + "float flicker = 0.85 + 0.15 * sin(t * 11.0) * sin(t * 7.3);"
                + "if (part == 0.0) {"
                + "vec2 p = vec2(at.x * 2.2 + seed, at.y * 3.0 - t * 2.6);"
                + "float n = noise(p) * 0.65 + noise(p * 2.3 - vec2(0.0, t * 1.7)) * 0.35;"
                + "float x = at.x + (n - 0.5) * 1.5 * at.y;"
                + "float width = pow(1.0 - at.y, 0.8) * smoothstep(0.0, 0.2, at.y) + 0.001;"
                + "float body = (1.0 - smoothstep(0.25, 1.0, abs(x) / width))"
                + "* (1.0 - smoothstep(0.25, 1.0, at.y + (n - 0.5) * 1.1));"
                + "vec3 c = mix(vec3(0.85, 0.12, 0.0), vec3(1.0, 0.55, 0.05), smoothstep(0.15, 0.55, body));"
                + "c = mix(c, vec3(1.0, 0.93, 0.6), smoothstep(0.6, 0.95, body));"
                + "gl_FragColor = vec4(c * body, body * 0.35); }"
                + "else if (part == 1.0) { vec2 q = vec2(at.x, at.y * 2.0 - 1.0);"
                + "float glow = max(0.0, 1.0 - dot(q, q)); glow *= glow;"
                + "gl_FragColor = vec4(vec3(0.44, 0.2, 0.045) * glow * flicker, 0.0); }"
                + "else if (part == 2.0) {"
                + "float edge = 1.0 - smoothstep(0.85, 1.0, max(abs(at.x), abs(at.y * 2.0 - 1.0)));"
                + "float crack = smoothstep(0.62, 0.85, noise(vec2(at.x * 9.0 + seed, at.y * 4.0 + t * 0.4)));"
                + "vec3 c = vec3(0.16, 0.08, 0.04) * (0.6 + 0.6 * noise(vec2(at.x * 3.0, at.y * 14.0)));"
                + "c += vec3(1.0, 0.36, 0.04) * crack * flicker * (1.0 - abs(at.x));"
                + "gl_FragColor = vec4(c * edge, edge); }"
                + "else if (part == 4.0) { vec2 q = vec2(at.x, at.y * 2.0 - 1.0);"
                + "float n = noise(vec2(at.x * 2.5 - t * 0.22 + seed, at.y * 3.0)) * 0.65"
                + "+ noise(vec2(at.x * 6.0 - t * 0.4, at.y * 7.0 + seed)) * 0.35;"
                + "float a = max(0.0, 1.0 - q.x * q.x) * max(0.0, 1.0 - q.y * q.y) * smoothstep(0.3, 0.8, n) * 0.42;"
                + "gl_FragColor = vec4(vec3(0.55, 0.66, 0.68) * a, a); }"
                + "else if (part == 5.0) {"
                + "float leaf = fract(at.y * 13.0 - abs(at.x) * 2.6);"
                + "float wide = (1.0 - at.y) * smoothstep(0.0, 0.25, at.y) * 1.25;"
                + "float blade = smoothstep(0.0, 0.2, leaf) * (1.0 - smoothstep(0.55, 0.8, leaf));"
                + "float a = blade * (1.0 - smoothstep(wide * 0.8, wide + 0.02, abs(at.x)));"
                + "a = max(a, 1.0 - smoothstep(0.02, 0.05, abs(at.x)));"
                + "a *= 1.0 - smoothstep(0.93, 1.0, at.y);"
                + "vec3 c = mix(vec3(0.02, 0.09, 0.04), vec3(0.11, 0.32, 0.12), at.y * 0.7 + 0.3 * noise(at * 7.0 + seed));"
                + "c += vec3(0.25, 0.35, 0.38) * step(0.93, noise(at * 38.0 + seed)) * (0.6 + 0.4 * sin(t * 2.0 + seed));"
                + "gl_FragColor = vec4(c * a, a); }"
                + "else { vec2 q = vec2(at.x, at.y * 2.0 - 1.0);"
                + "float edge = 1.0 - smoothstep(0.75, 1.0, length(q) + (noise(q * 3.0 + seed) - 0.5) * 0.4);"
                + "vec3 c = vec3(0.26, 0.23, 0.21) * (0.6 + noise(q * 5.0 + seed));"
                + "c += vec3(0.5, 0.2, 0.04) * smoothstep(0.0, 1.0, q.y * seed) * flicker;"
                + "gl_FragColor = vec4(c * edge, edge); } }");

        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        texture = ids[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR_MIPMAP_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_REPEAT);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE);
    }

    void load(Bitmap picture) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0);
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
    }

    private static boolean is(String place, String... names) {
        for (String name : names) {
            if (name.equals(place)) return true;
        }
        return false;
    }

    private static void set(int program, String name, float value) {
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, name), value);
    }

    private void camera(int program, float yaw, float pitch, float tall, float eye) {
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "head"), yaw, pitch);
        set(program, "tall", tall);
        set(program, "eye", eye);
    }

    /** The far photo, which looks the same to both eyes. */
    void drawSky(String place, float[] tint, float yaw, float pitch, float tall, float time,
                 float flash) {
        GLES20.glUseProgram(sky);
        camera(sky, yaw, pitch, tall, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(sky, "tint"), tint[0], tint[1], tint[2]);
        set(sky, "time", time);
        set(sky, "flash", flash);
        set(sky, "water", is(place, "beach", "sunrise", "lake") ? 1 : 0);
        set(sky, "sway", is(place, "forest", "rainforest") ? 1 : 0);
        set(sky, "twinkle", is(place, "stars", "desertnight") ? 1 : 0);
        set(sky, "fire", is(place, "campfire") ? 1 : 0);
        set(sky, "sand", is(place, "sandstorm") ? 1 : 0);
        int p = GLES20.glGetAttribLocation(sky, "p"), t = GLES20.glGetAttribLocation(sky, "t");
        GLES20.glEnableVertexAttribArray(p);
        GLES20.glEnableVertexAttribArray(t);
        sphere.position(0);
        GLES20.glVertexAttribPointer(p, 3, GLES20.GL_FLOAT, false, 20, sphere);
        sphere.position(3);
        GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 20, sphere);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, AROUND * DOWN * 6, GLES20.GL_UNSIGNED_SHORT,
                triangles);
        GLES20.glDisableVertexAttribArray(t);
    }

    private void piece(float part, float x, float y, float z, float wide, float high, float turn,
                       float seed) {
        GLES20.glUniform3f(GLES20.glGetUniformLocation(hearth, "centre"), x, y, z);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(hearth, "size"), wide, high);
        set(hearth, "part", part);
        set(hearth, "turn", turn);
        set(hearth, "seed", seed);
        set(hearth, "face", face);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** Which way the next pieces stand, in radians to the right of straight ahead. */
    private float face;

    /** Drifting mist behind, then clumps of fern close by that sway, for a sense of depth. */
    private void drawJungle(float yaw, float pitch, float tall, float time, float eye) {
        GLES20.glUseProgram(hearth);
        camera(hearth, yaw, pitch, tall, eye);
        set(hearth, "time", time);
        int corner = GLES20.glGetAttribLocation(hearth, "corner");
        GLES20.glEnableVertexAttribArray(corner);
        quad.position(0);
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 8, quad);
        for (int ring = 0; ring < 2; ring++) {
            float far = ring == 0 ? 7f : 4.2f;
            for (int i = 0; i < 5; i++) {
                face = i * 1.2566f + ring * 0.63f;
                float drift = (float) Math.sin(time * 0.11 + i * 2 + ring) * 0.9f;
                piece(4, drift, -1.7f + ring * 0.2f, -far, far * 0.75f, 2.4f - ring * 0.7f, 0,
                        i * 3.7f + ring * 11);
            }
        }
        // none straight ahead, so the view and the windows stay clear
        float[] places = {-0.75f, 0.8f, -1.55f, 1.6f, -2.4f, 2.5f, 3.14f, -0.42f, 0.48f};
        for (int i = 0; i < places.length; i++) {
            face = places[i];
            float far = 1.9f + 0.35f * (i % 3);
            for (int k = 0; k < 7; k++) {
                float lean = (k - 3) * 0.36f;
                float sway = (float) Math.sin(time * 1.5 + i * 1.7 + k * 0.9) * 0.07f
                        + (float) Math.sin(time * 4.3 + k * 2.1 + i) * 0.018f;
                piece(5, 0, -1.55f, -far - 0.03f * k, 0.22f, 0.95f - 0.09f * Math.abs(k - 3),
                        lean + sway, i * 5 + k);
            }
        }
        face = 0;
        GLES20.glDisableVertexAttribArray(corner);
    }

    /** A ring of stones; only the half behind or in front of the fire. */
    private void stones(boolean behind) {
        for (int i = 0; i < 12; i++) {
            double a = i * Math.PI / 6 + 0.26;
            float x = (float) Math.cos(a) * 0.68f, z = (float) Math.sin(a) * 0.55f;
            if ((z < 0) != behind) continue;
            // the far ones face the fire and are lit, the near ones are dark
            piece(3, x, -1.52f, -2.6f + z, 0.15f + 0.03f * (i % 3), 0.17f, 0, behind ? -1f : 0.5f);
        }
    }

    /** A fire on the ground a few steps ahead, drawn from back to front. */
    private void drawFire(float yaw, float pitch, float tall, float time, float eye) {
        GLES20.glUseProgram(hearth);
        camera(hearth, yaw, pitch, tall, eye);
        set(hearth, "time", time);
        int corner = GLES20.glGetAttribLocation(hearth, "corner");
        GLES20.glEnableVertexAttribArray(corner);
        quad.position(0);
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 8, quad);
        piece(1, 0, -1.52f, -2.6f, 2.4f, 1.9f, 0, 0);
        stones(true);
        piece(2, 0, -1.4f, -2.75f, 0.5f, 0.15f, 0.08f, 3);
        piece(0, 0.04f, -1.45f, -2.72f, 0.34f, 1.0f, 0, 7.3f);
        piece(0, 0, -1.45f, -2.6f, 0.46f, 1.25f, 0, 1.1f);
        piece(0, -0.2f, -1.46f, -2.48f, 0.24f, 0.72f, 0, 4.6f);
        piece(0, 0.22f, -1.46f, -2.5f, 0.26f, 0.82f, 0, 9.2f);
        piece(2, -0.12f, -1.39f, -2.43f, 0.46f, 0.14f, 0.3f, 11);
        piece(2, 0.14f, -1.4f, -2.4f, 0.46f, 0.14f, -0.32f, 17);
        stones(false);
        GLES20.glDisableVertexAttribArray(corner);
    }

    /** Rain, snow and other near things. Blending must be on. */
    void drawAir(String place, float yaw, float pitch, float tall, float time, float eye,
                 float focal) {
        int[] kinds;
        switch (place) {
            case "campfire": drawFire(yaw, pitch, tall, time, eye); kinds = new int[]{8, 4, 9, 1}; break;
            case "rainforest": drawJungle(yaw, pitch, tall, time, eye); kinds = new int[]{9, 1}; break;
            case "storm": kinds = new int[]{9, 1}; break;
            case "snownight": kinds = new int[]{2}; break;
            case "sandstorm": kinds = new int[]{3}; break;
            case "forest": kinds = new int[]{6, 7}; break;
            case "lake":
            case "stars":
            case "desertnight": kinds = new int[]{5}; break;
            case "beach":
            case "sunrise":
            case "lounge": kinds = new int[]{7}; break;
            default: return;
        }
        GLES20.glUseProgram(air);
        camera(air, yaw, pitch, tall, eye);
        set(air, "time", time);
        set(air, "focal", focal);
        int seed = GLES20.glGetAttribLocation(air, "seed");
        int end = GLES20.glGetAttribLocation(air, "end");
        GLES20.glEnableVertexAttribArray(seed);
        GLES20.glEnableVertexAttribArray(end);
        GLES20.glLineWidth(2f);
        for (int kind : kinds) {
            set(air, "kind", kind);
            // Points use one vertex of each pair, rain uses both
            int stride = kind == 1 ? 20 : 40;
            seeds.position(0);
            GLES20.glVertexAttribPointer(seed, 4, GLES20.GL_FLOAT, false, stride, seeds);
            seeds.position(4);
            GLES20.glVertexAttribPointer(end, 1, GLES20.GL_FLOAT, false, stride, seeds);
            if (kind == 1) GLES20.glDrawArrays(GLES20.GL_LINES, 0, DROPS * 2);
            else {
                int count = kind == 2 ? DROPS : kind == 8 ? 45 : kind == 4 ? 220 : 400;
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count);
            }
        }
        GLES20.glDisableVertexAttribArray(end);
        GLES20.glDisableVertexAttribArray(seed);
    }

    private static int program(String vertex, String fragment) {
        int program = GLES20.glCreateProgram();
        for (int i = 0; i < 2; i++) {
            int shader = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER
                    : GLES20.GL_FRAGMENT_SHADER);
            GLES20.glShaderSource(shader, i == 0 ? vertex : fragment);
            GLES20.glCompileShader(shader);
            GLES20.glAttachShader(program, shader);
        }
        GLES20.glLinkProgram(program);
        return program;
    }
}
