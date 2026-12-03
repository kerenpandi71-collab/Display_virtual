package com.kerenpandi.displayvirtual;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.IBinder;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

public final class DisplayUserService extends IDisplayService.Stub {
    private final Context context;
    private final DisplayManager displayManager;
    private final String identityStatus;
    private VirtualDisplay virtualDisplay;
    private String status = "Service ready";
    private int width;
    private int height;
    private int density;
    private long lastDownTime;

    public DisplayUserService(Context context) {
        this.context = context;
        DisplayManager manager = null;
        String identity;
        try {
            // Shizuku UserService runs as shell UID (2000). The incoming app Context
            // carries the app package name, which Android 15 rejects for UID 2000.
            // Use the installed shell package context so opPackageName matches UID 2000.
            Context shellContext = context.createPackageContext(
                    "com.android.shell", Context.CONTEXT_RESTRICTED);
            manager = (DisplayManager) shellContext.getSystemService(Context.DISPLAY_SERVICE);
            identity = "callerUid=" + android.os.Process.myUid()
                    + ", opPackage=" + shellContext.getOpPackageName();
        } catch (Throwable error) {
            identity = "shellContext unavailable: " + error;
        }
        this.displayManager = manager;
        this.identityStatus = identity;
        this.status = "Service ready | " + identity;
    }

    @Override
    public synchronized int createDisplay(Surface surface, int width, int height, int densityDpi) {
        if (surface == null || !surface.isValid()) {
            status = "SurfaceView surface is not valid";
            return -1;
        }
        if (width < 320 || height < 320 || densityDpi < 120) {
            status = "Invalid display dimensions or density";
            return -1;
        }

        try {
            if (displayManager == null) {
                status = "DisplayManager unavailable; " + identityStatus;
                return -1;
            }
            if (virtualDisplay != null) {
                if (this.width == width && this.height == height && this.density == densityDpi) {
                    virtualDisplay.setSurface(surface);
                    status = "Surface attached to display " + virtualDisplay.getDisplay().getDisplayId();
                    return virtualDisplay.getDisplay().getDisplayId();
                }
                virtualDisplay.release();
                virtualDisplay = null;
            }

            // Try the most capable public display first. Some ROMs reject TRUSTED
            // for shell callers, so fall back without losing PUBLIC/OWN_CONTENT_ONLY.
            int[] flagLadder = new int[] {
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                            | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | 0x40 | 0x400,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                            | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | 0x40,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                            | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
            };
            Throwable lastFailure = null;
            for (int flags : flagLadder) {
                try {
                    VirtualDisplay candidate = displayManager.createVirtualDisplay(
                            "DisplayVirtual-SurfaceView",
                            width,
                            height,
                            densityDpi,
                            surface,
                            flags
                    );
                    if (candidate == null) {
                        lastFailure = new IllegalStateException("DisplayManager returned null for flags 0x"
                                + Integer.toHexString(flags));
                        continue;
                    }
                    virtualDisplay = candidate;
                    this.width = width;
                    this.height = height;
                    this.density = densityDpi;
                    int id = virtualDisplay.getDisplay().getDisplayId();
                    status = "Virtual display active: ID " + id + " (" + width + "x" + height
                            + " @ " + densityDpi + "dpi, flags=0x" + Integer.toHexString(flags) + ")";
                    return id;
                } catch (Throwable failure) {
                    lastFailure = failure;
                }
            }
            status = "All PUBLIC display flag combinations rejected: "
                    + (lastFailure == null ? "unknown error" : lastFailure.toString())
                    + " | " + identityStatus;
            return -1;
        } catch (SecurityException e) {
            status = "Permission denied creating PUBLIC virtual display: " + e;
            return -1;
        } catch (Throwable e) {
            status = "Create display failed: " + e;
            return -1;
        }
    }

    @Override
    public synchronized void detachSurface() {
        try {
            if (virtualDisplay != null) {
                virtualDisplay.setSurface(null);
                status = "Surface detached; virtual display retained";
            }
        } catch (Throwable e) {
            status = "Detach failed: " + e;
        }
    }

    @Override
    public synchronized void launchSecondaryHome() {
        if (virtualDisplay == null) {
            status = "Create the virtual display first";
            return;
        }
        int id = virtualDisplay.getDisplay().getDisplayId();
        String[] command = new String[] {
                "/system/bin/sh", "-c",
                "am start --display " + id
                        + " -a android.intent.action.MAIN"
                        + " -c android.intent.category.SECONDARY_HOME"
                        + " -n com.android.launcher3/com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher"
        };
        try {
            Process process = Runtime.getRuntime().exec(command);
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) output.append(line).append('\n');
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                while ((line = reader.readLine()) != null) output.append(line).append('\n');
            }
            int exit = process.waitFor();
            status = "Secondary Home launch exit=" + exit + (output.length() == 0 ? "" : ": " + output.toString().trim());
        } catch (Throwable e) {
            status = "Launch failed: " + e;
        }
    }

    @Override
    public synchronized void releaseDisplay() {
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }
            width = height = density = 0;
            status = "Virtual display stopped";
        } catch (Throwable e) {
            status = "Release failed: " + e;
        }
    }

    @Override
    public synchronized int getDisplayId() {
        return virtualDisplay == null ? -1 : virtualDisplay.getDisplay().getDisplayId();
    }

    @Override
    public synchronized String getStatus() {
        return status + " | uid=" + android.os.Process.myUid()
                + " | api=" + Build.VERSION.SDK_INT + " | " + identityStatus;
    }

    @Override
    public synchronized void injectTouch(int action, float x, float y, long downTime, long eventTime) {
        if (virtualDisplay == null) return;
        try {
            int displayId = virtualDisplay.getDisplay().getDisplayId();
            if (action == MotionEvent.ACTION_DOWN) lastDownTime = downTime;
            long effectiveDownTime = lastDownTime == 0 ? downTime : lastDownTime;
            MotionEvent event = MotionEvent.obtain(
                    effectiveDownTime,
                    eventTime,
                    action,
                    x,
                    y,
                    0
            );
            try {
                Method setDisplayId = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
                setDisplayId.setAccessible(true);
                setDisplayId.invoke(event, displayId);

                Class<?> inputManagerClass = Class.forName("android.hardware.input.InputManager");
                Method getInstance = inputManagerClass.getDeclaredMethod("getInstance");
                getInstance.setAccessible(true);
                Object inputManager = getInstance.invoke(null);
                Method inject = inputManagerClass.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class);
                inject.setAccessible(true);
                inject.invoke(inputManager, event, 0);
            } finally {
                event.recycle();
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) lastDownTime = 0;
        } catch (Throwable e) {
            status = "Touch injection unavailable: " + e;
        }
    }

    @Override
    public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags)
            throws android.os.RemoteException {
        if (code == 16777114) {
            releaseDisplay();
            android.os.Process.killProcess(android.os.Process.myPid());
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }
}
