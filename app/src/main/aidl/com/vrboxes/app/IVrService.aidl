package com.vrboxes.app;

import android.view.Surface;

interface IVrService {
    // Reserved transaction code used by Shizuku to stop the service
    void destroy() = 16777114;

    String createDisplay(int slot, in Surface surface, int width, int height, int dpi) = 1;
    String launch(int slot, String component) = 2;
    void tap(int slot, int x, int y) = 3;
    void swipe(int slot, int x1, int y1, int x2, int y2, int durationMs) = 4;
    String back(int slot) = 5;
    void close(int slot) = 6;
}
