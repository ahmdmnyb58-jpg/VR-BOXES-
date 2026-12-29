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

    private static final int AROUND = 64, DOWN = 32, DROPS = 450;

    /** Turns a point of the room into the picture of one eye. */
    private static final String VIEW =
            "uniform vec2 head; uniform float tall; uniform float eye;"
            + "vec4 view(vec3 w){"
            + "float x = w.x * cos(head.x) + w.z * sin(head.x);"
            + "float f = w.x * sin(head.x) - w.z * cos(head.x);"
            + "float ahead = f * cos(head.y) + w.y * sin(head.y);"
            + "float up = w.y * cos(head.y) - f * sin(head.y);"
            + "return vec4((x + eye) / 0.7, up / (0.7 * tall), 0.0, ahead); }";

    private int sky, air, texture;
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
                + "c += fire * vec3(1.0, 0.42, 0.08) * exp(-38.0 * dot(f, f))"
                + "* (0.85 + 0.15 * sin(time * 11.0) * sin(time * 7.3));"
                + "c += flash * vec3(0.5, 0.55, 0.7) * (1.0 - smoothstep(0.45, 0.75, uv.y));"
                + "gl_FragColor = vec4(c, 1.0); }");

        // 1 rain, 2 snow, 3 sand, 4 embers, 5 fireflies, 6 leaves, 7 dust
        air = program("attribute vec4 seed; attribute float end; varying vec4 colour;"
                + "uniform float time; uniform float kind; uniform float focal;" + VIEW
                + "void main(){ vec3 w = (seed.xyz - 0.5) * vec3(12.0, 8.0, 12.0);"
                + "float r = seed.w; float size = 0.02; colour = vec4(0.0);"
                + "if (kind == 1.0) { w.y = mod(seed.y * 8.0 - time * (7.0 + r * 3.0), 8.0) - 4.0 + end * 0.28;"
                + "colour = vec4(0.62, 0.7, 0.85, 1.0) * 0.42; }"
                + "else if (kind == 2.0) { w.y = mod(seed.y * 8.0 - time * (0.45 + r * 0.4), 8.0) - 4.0;"
                + "w.x += sin(time * 0.8 + r * 30.0) * 0.35; size = 0.025 + r * 0.02; colour = vec4(0.85); }"
                + "else if (kind == 3.0) { w.x = mod(seed.x * 12.0 + time * (4.0 + r * 4.0), 12.0) - 6.0;"
                + "w.y = w.y * 0.5 - 0.6 + sin(time * 3.0 + r * 20.0) * 0.1; colour = vec4(0.8, 0.62, 0.4, 1.0) * 0.6; }"
                + "else if (kind == 4.0) { float life = fract(time * (0.18 + r * 0.25) + seed.y);"
                + "w = vec3((seed.x - 0.5) * 0.5 + sin(time * 2.0 + r * 40.0) * 0.2 * life,"
                + "-1.5 + life * 2.4, -3.2 + (seed.z - 0.5) * 0.5); size = 0.028;"
                + "colour = vec4(1.0, 0.5, 0.12, 0.0) * (1.0 - life); }"
                + "else if (kind == 5.0) { w = vec3(w.x * 0.7, -1.2 + seed.y * 1.8, w.z * 0.7);"
                + "w += vec3(sin(time * 0.5 + r * 40.0), sin(time * 0.7 + r * 23.0) * 0.4,"
                + "cos(time * 0.4 + r * 31.0)) * 0.5; size = 0.035;"
                + "float glow = step(0.82, r) * max(0.0, sin(time * 1.6 + r * 90.0));"
                + "colour = vec4(0.75, 1.0, 0.3, 0.0) * glow; }"
                + "else if (kind == 6.0) { w.y = mod(seed.y * 8.0 - time * (0.35 + r * 0.3), 8.0) - 4.0;"
                + "w.x += sin(time * 1.1 + r * 30.0) * 0.6; size = 0.045;"
                + "colour = vec4(0.6, 0.55, 0.18, 1.0) * step(0.85, r) * 0.85; }"
                + "else { w *= 0.45; w += vec3(sin(time * 0.2 + r * 20.0), sin(time * 0.15 + r * 50.0),"
                + "cos(time * 0.17 + r * 30.0)) * 0.3; size = 0.009;"
                + "colour = vec4(1.0, 0.92, 0.75, 0.0) * step(0.6, r) * 0.45; }"
                // fade what would come right up to the face
                + "colour *= smoothstep(0.5, 1.2, length(w));"
                + "gl_Position = view(w);"
                + "gl_PointSize = clamp(size * focal / max(0.3, gl_Position.w), 1.0, 28.0); }",
                "precision mediump float; uniform float kind; varying vec4 colour;"
                + "void main(){ float soft = 1.0;"
                + "if (kind != 1.0) soft = 1.0 - smoothstep(0.4, 1.0, length(gl_PointCoord - 0.5) * 2.0);"
                + "gl_FragColor = colour * soft; }");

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

    /** Rain, snow and other near things. Blending must be on. */
    void drawAir(String place, float yaw, float pitch, float tall, float time, float eye,
                 float focal) {
        int[] kinds;
        switch (place) {
            case "campfire": kinds = new int[]{4, 1}; break;
            case "rainforest":
            case "storm": kinds = new int[]{1}; break;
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
            else GLES20.glDrawArrays(GLES20.GL_POINTS, 0, DROPS);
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
