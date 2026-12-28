package com.vrboxes.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

import java.util.Random;

/** A night forest that wraps around horizontally. Sizes are powers of two for OpenGL. */
final class Scenery {

    static final int WIDTH = 2048, HEIGHT = 1024;

    static Bitmap forest() {
        Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new LinearGradient(0, 0, 0, HEIGHT,
                new int[]{0xff18213a, 0xff2a3552, 0xff0a0e18, 0xff030406},
                new float[]{0f, 0.45f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, WIDTH, HEIGHT, paint);
        paint.setShader(null);

        Random random = new Random(7);
        int[] colours = {0xff1b2236, 0xff111727, 0xff080b13};
        for (int layer = 0; layer < 3; layer++) {
            paint.setColor(colours[layer]);
            float ground = 700 + layer * 60;
            for (int i = 0; i < 70 - layer * 18; i++) {
                float x = random.nextInt(WIDTH);
                float half = 5 + layer * 6 + random.nextInt(6);
                float lean = random.nextInt(40) - 20;
                // Drawn three times so the two edges of the panorama match
                for (int copy = -1; copy <= 1; copy++) {
                    float cx = x + copy * WIDTH;
                    Path trunk = new Path();
                    trunk.moveTo(cx - half, ground);
                    trunk.lineTo(cx + lean - half / 3, 0);
                    trunk.lineTo(cx + lean + half / 3, 0);
                    trunk.lineTo(cx + half, ground);
                    trunk.close();
                    canvas.drawPath(trunk, paint);
                }
            }
            canvas.drawRect(0, ground - 8, WIDTH, HEIGHT, paint);
        }
        return bitmap;
    }
}
