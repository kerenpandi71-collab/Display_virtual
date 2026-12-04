package com.kerenpandi.displayvirtual;

import android.view.Surface;
import android.view.SurfaceControl;
import android.view.MotionEvent;

interface IDisplayService {
    int createDisplay(in Surface hostSurface, in SurfaceControl hostControl, int width, int height, int densityDpi, int hostWidth, int hostHeight);
    void detachSurface();
    void launchSecondaryHome();
    void releaseDisplay();
    int getDisplayId();
    String getStatus();
    String getQuickSettingsState();
    boolean setQuickSetting(String key, boolean enabled);
    boolean setBrightness(int value);
    void injectTouch(in MotionEvent event);
}