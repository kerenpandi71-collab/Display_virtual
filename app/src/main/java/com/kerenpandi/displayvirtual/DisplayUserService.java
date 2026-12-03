package com.kerenpandi.displayvirtual;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.view.Display;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.SurfaceControl;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

public final class DisplayUserService extends IDisplayService.Stub {
    private final Context context;
    private final DisplayManager displayManager;
    private final String identityStatus;
    private int displayId = -1;
    private String previousOverlaySpec;
    private boolean previousOverlayCaptured;
    private SurfaceControl mirrorLayer;
    private String status = "Mirror service ready";
    private int width, height, density;
    private long lastDownTime;

    public DisplayUserService(Context incoming) {
        Context shell = incoming;
        String identity;
        try {
            shell = incoming.createPackageContext("com.android.shell", Context.CONTEXT_RESTRICTED);
            identity = "callerUid=" + android.os.Process.myUid()
                    + ", opPackage=" + shell.getOpPackageName();
        } catch (Throwable e) {
            identity = "shell package context unavailable: " + e;
        }
        context = shell;
        displayManager = (DisplayManager) shell.getSystemService(Context.DISPLAY_SERVICE);
        identityStatus = identity;
        status = "Ready | " + identity;
    }

    @Override
    public synchronized int createDisplay(SurfaceControl hostControl, int width, int height,
                                           int densityDpi, int hostWidth, int hostHeight) {
        if (hostControl == null || width < 320 || height < 320 || densityDpi < 120
                || hostWidth < 1 || hostHeight < 1) {
            status = "Invalid mirror host or display dimensions";
            return -1;
        }
        try {
            if (displayManager == null) throw new IllegalStateException("DisplayManager unavailable");
            if (displayId >= 0 && displayManager.getDisplay(displayId) != null) {
                attachMirror(hostControl, hostWidth, hostHeight);
                return displayId;
            }

            if (!previousOverlayCaptured) {
                previousOverlaySpec = runShell("settings get global overlay_display_devices");
                if ("null".equals(previousOverlaySpec)) previousOverlaySpec = null;
                previousOverlayCaptured = true;
            }
            String spec = width + "x" + height + "/" + densityDpi;
            String requestedSpec = previousOverlaySpec == null || previousOverlaySpec.trim().isEmpty()
                    ? spec : previousOverlaySpec + ";" + spec;
            runShell("settings put global overlay_display_devices '" + requestedSpec + "'");
            String appliedSpec = runShell("settings get global overlay_display_devices");
            if (!requestedSpec.equals(appliedSpec)) {
                throw new IllegalStateException("Overlay setting not applied; expected="
                        + requestedSpec + ", actual=" + appliedSpec);
            }
            status = "Requested Android overlay display " + spec + "; waiting for DisplayManager";

            int before = -1;
            for (Display d : displayManager.getDisplays()) {
                if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                    before = Math.max(before, d.getDisplayId());
                }
            }
            Display found = null;
            for (int attempt = 0; attempt < 40; attempt++) {
                Thread.sleep(150);
                for (Display d : displayManager.getDisplays()) {
                    if (d.getDisplayId() != Display.DEFAULT_DISPLAY
                            && (before < 0 || d.getDisplayId() > before)) {
                        found = d;
                        break;
                    }
                }
                if (found != null) break;
            }
            if (found == null) {
                throw new IllegalStateException("Android did not publish a new TYPE_OVERLAY display");
            }
            displayId = found.getDisplayId();
            this.width = width;
            this.height = height;
            this.density = densityDpi;
            attachMirror(hostControl, hostWidth, hostHeight);
            status = "Overlay display active and mirrored: ID " + displayId + " ("
                    + width + "x" + height + " @ " + densityDpi + "dpi)";
            return displayId;
        } catch (Throwable e) {
            status = "Mirror display creation failed: " + rootMessage(e) + " | " + identityStatus;
            return -1;
        }
    }

    private void attachMirror(SurfaceControl host, int hostWidth, int hostHeight) throws Exception {
        releaseMirror();
        SurfaceControl layer = null;
        Throwable firstFailure = null;

        try {
            Class<?> builderClass = Class.forName("android.view.SurfaceControl$Builder");
            Object builder = builderClass.getDeclaredConstructor().newInstance();
            Method setName = builderClass.getMethod("setName", String.class);
            setName.invoke(builder, "DisplayVirtual-Mirror-" + displayId);
            layer = (SurfaceControl) builderClass.getMethod("build").invoke(builder);
            IBinder raw = SystemServiceHelper.getSystemService("window");
            IBinder wrapped = new ShizukuBinderWrapper(raw);
            Class<?> stub = Class.forName("android.view.IWindowManager$Stub");
            Object windowManager = stub.getMethod("asInterface", IBinder.class).invoke(null, wrapped);
            Method mirror = Class.forName("android.view.IWindowManager").getMethod(
                    "mirrorDisplay", int.class, SurfaceControl.class);
            Object result = mirror.invoke(windowManager, displayId, layer);
            if (result instanceof Boolean && !((Boolean) result)) {
                throw new IllegalStateException("IWindowManager rejected mirrorDisplay");
            }
        } catch (Throwable e) {
            firstFailure = e;
            if (layer != null) {
                try { layer.release(); } catch (Throwable ignored) {}
                layer = null;
            }
        }

        if (layer == null) {
            try {
                Method mirror = SurfaceControl.class.getDeclaredMethod("mirrorDisplay", int.class);
                mirror.setAccessible(true);
                layer = (SurfaceControl) mirror.invoke(null, displayId);
            } catch (Throwable fallback) {
                if (firstFailure != null) fallback.addSuppressed(firstFailure);
                throw new IllegalStateException("No compositor mirror backend: " + rootMessage(fallback), fallback);
            }
        }

        try {
            SurfaceControl.Transaction transaction = new SurfaceControl.Transaction();
            invokeTransaction(transaction, "reparent", new Class<?>[]{SurfaceControl.class, SurfaceControl.class}, layer, host);
            invokeTransaction(transaction, "setLayer", new Class<?>[]{SurfaceControl.class, int.class}, layer, 1);
            float scale = Math.min(
                    hostWidth / (float) Math.max(1, width),
                    hostHeight / (float) Math.max(1, height));
            float x = (hostWidth - width * scale) / 2f;
            float y = (hostHeight - height * scale) / 2f;
            invokeTransaction(transaction, "setMatrix", new Class<?>[]{SurfaceControl.class, float.class, float.class, float.class, float.class}, layer, scale, 0f, 0f, scale);
            invokeTransaction(transaction, "setPosition", new Class<?>[]{SurfaceControl.class, float.class, float.class}, layer, x, y);
            try {
                SurfaceControl.Transaction.class.getMethod(
                        "setWindowCrop", SurfaceControl.class, int.class, int.class)
                        .invoke(transaction, layer, width, height);
            } catch (Throwable ignored) {}
            invokeTransaction(transaction, "show", new Class<?>[]{SurfaceControl.class}, layer);
            transaction.apply();
            mirrorLayer = layer;
            status = "Compositor mirror attached using SurfaceControl";
        } catch (Throwable e) {
            try { layer.release(); } catch (Throwable ignored) {}
            throw e;
        }
    }

    private static Object invokeTransaction(SurfaceControl.Transaction transaction, String name,
                                             Class<?>[] parameterTypes, Object... args) throws Exception {
        Method method = SurfaceControl.Transaction.class.getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(transaction, args);
    }

    private void releaseMirror() {
        SurfaceControl layer = mirrorLayer;
        mirrorLayer = null;
        if (layer == null) return;
        try {
            SurfaceControl.Transaction transaction = new SurfaceControl.Transaction();
            invokeTransaction(transaction, "remove", new Class<?>[]{SurfaceControl.class}, layer);
            transaction.apply();
        } catch (Throwable ignored) {}
        try { layer.release(); } catch (Throwable ignored) {}
    }

    @Override
    public synchronized void detachSurface() {
        releaseMirror();
        status = "SurfaceView mirror detached; overlay display retained";
    }

    @Override
    public synchronized void launchSecondaryHome() {
        if (displayId < 0) {
            status = "Create overlay display first";
            return;
        }
        try {
            String command = "am start --display " + displayId
                    + " -a android.intent.action.MAIN"
                    + " -c android.intent.category.SECONDARY_HOME"
                    + " -n com.android.launcher3/com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher";
            status = "Secondary Home: " + runShell(command);
        } catch (Throwable e) {
            status = "Secondary Home launch failed: " + e;
        }
    }

    @Override
    public synchronized void releaseDisplay() {
        releaseMirror();
        try {
            String restore = previousOverlaySpec == null ? "" : previousOverlaySpec;
            runShell("settings put global overlay_display_devices '" + restore + "'");
        } catch (Throwable e) {
            status = "Mirror detached; overlay setting restore failed: " + e;
            return;
        }
        displayId = -1;
        width = height = density = 0;
        previousOverlaySpec = null;
        previousOverlayCaptured = false;
        status = "Mirror and overlay display stopped";
    }

    @Override public synchronized int getDisplayId() { return displayId; }

    @Override
    public synchronized String getStatus() {
        return status + " | displayId=" + displayId + " | uid=" + android.os.Process.myUid()
                + " | api=" + Build.VERSION.SDK_INT + " | " + identityStatus;
    }

    @Override
    public synchronized void injectTouch(int action, float x, float y, long downTime, long eventTime) {
        if (displayId < 0) return;
        try {
            if (action == MotionEvent.ACTION_DOWN) lastDownTime = downTime;
            long effectiveDownTime = lastDownTime == 0 ? downTime : lastDownTime;
            MotionEvent event = MotionEvent.obtain(effectiveDownTime, eventTime, action, x, y, 0);
            try {
                Method setDisplayId = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
                setDisplayId.setAccessible(true);
                setDisplayId.invoke(event, displayId);
                Class<?> managerClass = Class.forName("android.hardware.input.InputManager");
                Method getInstance = managerClass.getDeclaredMethod("getInstance");
                getInstance.setAccessible(true);
                Object manager = getInstance.invoke(null);
                Method inject = managerClass.getDeclaredMethod(
                        "injectInputEvent", InputEvent.class, int.class);
                inject.setAccessible(true);
                inject.invoke(manager, event, 0);
            } finally {
                event.recycle();
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) lastDownTime = 0;
        } catch (Throwable e) {
            status = "Touch injection failed: " + rootMessage(e);
        }
    }

    private String runShell(String command) throws Exception {
        Process process = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", command});
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) output.append(line).append(' ');
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
            String line;
            while ((line = reader.readLine()) != null) output.append(line).append(' ');
        }
        int exit = process.waitFor();
        if (exit != 0) throw new IllegalStateException("shell exit=" + exit + ": " + output);
        return output.toString().trim();
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) current = current.getCause();
        return current.toString();
    }
}