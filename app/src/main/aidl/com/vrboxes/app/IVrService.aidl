package com.vrboxes.app;

import android.view.Surface;

interface IVrService {
    // Reserved transaction code used by Shizuku to stop the service
    void destroy() = 16777114;

    String createDisplay(in Surface surface, int width, int height, int dpi) = 1;
    String launch(String component) = 2;
    void tap(int x, int y) = 3;
    void swipe(int x1, int y1, int x2, int y2, int durationMs) = 4;
    String back() = 5;
}
