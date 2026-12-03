package com.kerenpandi.displayvirtual;

import android.view.Surface;

interface IDisplayService {
    int createDisplay(in Surface surface, int width, int height, int densityDpi);
    void detachSurface();
    void launchSecondaryHome();
    void releaseDisplay();
    int getDisplayId();
    String getStatus();
    void injectTouch(int action, float x, float y, long downTime, long eventTime);
}
