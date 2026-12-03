package com.kerenpandi.displayvirtual;

import android.view.Surface;
import android.view.SurfaceControl;

interface IDisplayService {
    int createDisplay(in Surface hostSurface, in SurfaceControl hostControl, int width, int height, int densityDpi, int hostWidth, int hostHeight);
    void detachSurface();
    void launchSecondaryHome();
    void releaseDisplay();
    int getDisplayId();
    String getStatus();
    void injectTouch(int action, float x, float y, long downTime, long eventTime);
}