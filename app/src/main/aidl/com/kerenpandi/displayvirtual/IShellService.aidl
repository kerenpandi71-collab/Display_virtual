package com.kerenpandi.displayvirtual;

interface IShellService {
    String createTrustedDisplay(String name, int width, int height, int density, in android.view.Surface surface);
    String releaseDisplay(int displayId);
}
