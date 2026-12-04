package com.kerenpandi.displayvirtual;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.view.Display;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceControl;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


public final class DisplayUserService extends IDisplayService.Stub {
    private final Context context;
    private final DisplayManager displayManager;
    private final String identityStatus;
    private int displayId = -1;
    private String previousOverlaySpec;
    private boolean previousOverlayCaptured;
    private String activeLauncherComponent;
    private SurfaceControl mirrorLayer;
    private Object recordingCallback;
    private Object displayManagerService;
    private Method releaseVirtualDisplay;
    private String status = "Mirror service ready";
    private int width, height, density;
    private long lastDownTime;
    private Object inputManagerService;
    private Method setDisplayIdMethod;
    private Method injectInputEventMethod;
    private final ExecutorService inputExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "DisplayVirtual-Input");
        thread.setDaemon(true);
        return thread;
    });
    private volatile long touchInjectedCount;
    private volatile long touchRejectedCount;
    private volatile String lastTouchError = "";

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
        try {
            // Match Dextop's direct privileged path: talk to IInputManager's
            // system-service binder, not the app-facing InputManager singleton.
            inputManagerService = getSystemServiceInterface(
                    "input", "android.hardware.input.IInputManager");
            Class<?> inputManagerInterface = Class.forName("android.hardware.input.IInputManager");
            injectInputEventMethod = inputManagerInterface.getMethod(
                    "injectInputEvent", InputEvent.class, int.class);
            setDisplayIdMethod = InputEvent.class.getMethod("setDisplayId", int.class);
        } catch (Throwable error) {
            lastTouchError = "IInputManager init failed: " + describe(error);
        }
        status = "Ready | " + identity;
    }

    @Override
    public synchronized int createDisplay(Surface hostSurface, SurfaceControl hostControl,
                                           int width, int height, int densityDpi,
                                           int hostWidth, int hostHeight, String launcherComponent) {
        if (hostSurface == null || !hostSurface.isValid() || hostControl == null
                || width < 320 || height < 320 || densityDpi < 120
                || hostWidth < 1 || hostHeight < 1) {
            status = "Invalid SurfaceView Surface or display dimensions";
            return -1;
        }
        try {
            if (displayManager == null) throw new IllegalStateException("DisplayManager unavailable");
            if (displayId >= 0 && displayManager.getDisplay(displayId) != null) {
                attachMirror(hostSurface, hostControl, hostWidth, hostHeight);
                return displayId;
            }

            if (!previousOverlayCaptured) {
                previousOverlaySpec = runShell("settings get global overlay_display_devices");
                if ("null".equals(previousOverlaySpec)) previousOverlaySpec = null;
                previousOverlayCaptured = true;
            }
            int beforeMax = -1;
            for (Display d : displayManager.getDisplays()) {
                beforeMax = Math.max(beforeMax, d.getDisplayId());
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

            Display found = null;
            StringBuilder observed = new StringBuilder();
            for (int attempt = 0; attempt < 50; attempt++) {
                Thread.sleep(120);
                for (Display d : displayManager.getDisplays()) {
                    if (d.getDisplayId() <= beforeMax || d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
                    int type = getDisplayType(d);
                    if (observed.length() > 0) observed.append(", ");
                    observed.append("id=").append(d.getDisplayId()).append("/type=").append(type);
                    if (type == 4) {
                        found = d;
                        break;
                    }
                }
                if (found != null) break;
            }
            if (found == null) {
                throw new IllegalStateException("New overlay display not found; observed=" + observed);
            }
            displayId = found.getDisplayId();
            this.width = width;
            this.height = height;
            this.density = densityDpi;
            attachMirror(hostSurface, hostControl, hostWidth, hostHeight);
            status = "Overlay source ID " + displayId + " mirrored to SurfaceView";
            activeLauncherComponent = launcherComponent;
            launchSelectedLauncher(launcherComponent);
            return displayId;
        } catch (Throwable e) {
            status = "Display creation/mirror failed: " + describe(e) + " | " + identityStatus;
            return -1;
        }
    }

    private static int getDisplayType(Display display) {
        try {
            Method method = Display.class.getMethod("getType");
            return ((Number) method.invoke(display)).intValue();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void attachMirror(Surface destination, SurfaceControl host,
                              int hostWidth, int hostHeight) throws Exception {
        releaseMirror();
        Throwable windowManagerFailure = null;
        try {
            SurfaceControl layer = SurfaceControl.class.getConstructor().newInstance();
            Object windowManager = getSystemServiceInterface("window", "android.view.IWindowManager");
            Method mirror = Class.forName("android.view.IWindowManager").getMethod(
                    "mirrorDisplay", int.class, SurfaceControl.class);
            Object result = mirror.invoke(windowManager, displayId, layer);
            if (result instanceof Boolean && !((Boolean) result)) {
                throw new IllegalStateException("IWindowManager.mirrorDisplay returned false");
            }
            SurfaceControl.Transaction tx = new SurfaceControl.Transaction();
            tx.reparent(layer, host);
            tx.setLayer(layer, 1);
            // Match Dextop's layer mirror: constrain the mirrored display to
            // the logical content bounds before scaling it into the host.
            Method setWindowCrop = SurfaceControl.Transaction.class.getMethod(
                    "setWindowCrop", SurfaceControl.class, int.class, int.class);
            setWindowCrop.invoke(tx, layer, width, height);
            float scale = Math.min(hostWidth / (float) width, hostHeight / (float) height);
            Method setMatrix = SurfaceControl.Transaction.class.getMethod(
                    "setMatrix", SurfaceControl.class, float.class, float.class, float.class, float.class);
            setMatrix.invoke(tx, layer, scale, 0f, 0f, scale);
            tx.setPosition(layer, (hostWidth - width * scale) / 2f,
                    (hostHeight - height * scale) / 2f);
            invokeTransactionSurfaceMethod(tx, "show", layer);
            tx.apply();
            mirrorLayer = layer;
            status = "Mirror attached: IWindowManager.mirrorDisplay";
            return;
        } catch (Throwable error) {
            windowManagerFailure = error;
            status = "IWindowManager mirror unavailable; trying recording mirror: " + describe(error);
        }

        try {
            attachRecordingMirror(destination, hostWidth, hostHeight, true);
            status = "Mirror attached: VirtualDisplayConfig setDisplayIdToMirror (trusted)";
            return;
        } catch (Throwable trustedFailure) {
            try {
                attachRecordingMirror(destination, hostWidth, hostHeight, false);
                status = "Mirror attached: VirtualDisplayConfig setDisplayIdToMirror (untrusted)";
                return;
            } catch (Throwable untrustedFailure) {
                if (windowManagerFailure != null) untrustedFailure.addSuppressed(windowManagerFailure);
                untrustedFailure.addSuppressed(trustedFailure);
                throw new IllegalStateException("All mirror backends failed: " + describe(untrustedFailure),
                        untrustedFailure);
            }
        }
    }

    private void attachRecordingMirror(Surface destination, int hostWidth, int hostHeight,
                                       boolean trusted) throws Exception {
        final String managerName = "android.hardware.display.IDisplayManager";
        Class<?> managerClass = Class.forName(managerName);
        Class<?> configClass = Class.forName("android.hardware.display.VirtualDisplayConfig");
        Class<?> builderClass = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
        Class<?> callbackClass = Class.forName("android.hardware.display.IVirtualDisplayCallback");
        Object builder = builderClass.getConstructor(String.class, int.class, int.class, int.class)
                .newInstance("DisplayVirtual-Mirror-" + displayId,
                        Math.max(1, hostWidth), Math.max(1, hostHeight), density);
        builderClass.getMethod("setSurface", Surface.class).invoke(builder, destination);
        builderClass.getMethod("setDisplayIdToMirror", int.class).invoke(builder, displayId);
        int flags = 1 | 16 | (trusted ? 1024 : 0); // PUBLIC | AUTO_MIRROR | optional TRUSTED
        builderClass.getMethod("setFlags", int.class).invoke(builder, flags);
        Object config = builderClass.getMethod("build").invoke(builder);

        Binder callbackBinder = new Binder();
        InvocationHandler handler = (proxy, method, args) -> {
            if ("asBinder".equals(method.getName())) return callbackBinder;
            if ("toString".equals(method.getName())) return "DisplayVirtualMirrorCallback";
            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
            if ("equals".equals(method.getName())) return proxy == (args == null ? null : args[0]);
            Class<?> result = method.getReturnType();
            if (result == boolean.class) return false;
            if (result == int.class) return 0;
            if (result == long.class) return 0L;
            return null;
        };
        Object callback = Proxy.newProxyInstance(callbackClass.getClassLoader(),
                new Class<?>[]{callbackClass}, handler);

        Object service = getSystemServiceInterface("display", managerName);
        Method create = null;
        for (Method method : managerClass.getMethods()) {
            if (!"createVirtualDisplay".equals(method.getName())
                    || method.getReturnType() != int.class) continue;
            boolean hasConfig = false, hasCallback = false;
            for (Class<?> type : method.getParameterTypes()) {
                if (type.isAssignableFrom(configClass)) hasConfig = true;
                if (type.isAssignableFrom(callbackClass)) hasCallback = true;
            }
            if (hasConfig && hasCallback) { create = method; break; }
        }
        if (create == null) throw new NoSuchMethodException("IDisplayManager.createVirtualDisplay(config, callback)");
        final Object finalConfig = config;
        final Object finalCallback = callback;
        Object[] args = new Object[create.getParameterCount()];
        Class<?>[] types = create.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i];
            if (type.isAssignableFrom(configClass)) args[i] = finalConfig;
            else if (type.isAssignableFrom(callbackClass)) args[i] = finalCallback;
            else if (type == String.class) args[i] = "com.android.shell";
            else if (type == boolean.class) args[i] = false;
            else if (type == int.class) args[i] = 0;
            else if (type == long.class) args[i] = 0L;
            else args[i] = null;
        }
        int mirrorDisplayId = ((Number) create.invoke(service, args)).intValue();
        if (mirrorDisplayId < 0) throw new IllegalStateException("createVirtualDisplay returned " + mirrorDisplayId);

        Method release = null;
        for (Method method : managerClass.getMethods()) {
            if ("releaseVirtualDisplay".equals(method.getName())
                    && method.getParameterCount() == 1
                    && method.getParameterTypes()[0].isAssignableFrom(callbackClass)) {
                release = method;
                break;
            }
        }
        if (release == null) {
            throw new NoSuchMethodException("IDisplayManager.releaseVirtualDisplay(callback)");
        }
        recordingCallback = callback;
        displayManagerService = service;
        releaseVirtualDisplay = release;
        status = "Recording mirror created id=" + mirrorDisplayId + " flags=0x"
                + Integer.toHexString(flags) + " source=" + displayId;
    }

    private static void invokeTransactionSurfaceMethod(SurfaceControl.Transaction transaction,
                                                         String methodName, SurfaceControl surface)
            throws Exception {
        Method method = null;
        Class<?> type = transaction.getClass();
        while (type != null && method == null) {
            try {
                method = type.getDeclaredMethod(methodName, SurfaceControl.class);
            } catch (NoSuchMethodException ignored) {
                type = type.getSuperclass();
            }
        }
        if (method == null) {
            throw new NoSuchMethodException("SurfaceControl.Transaction." + methodName
                    + "(SurfaceControl) unavailable on this Android build");
        }
        method.setAccessible(true);
        method.invoke(transaction, surface);
    }

    /** UserService already runs as the Shizuku shell UID. Do not wrap this binder
     * with ShizukuBinderWrapper: that wrapper belongs to the app-side process and
     * requires the Shizuku binder handshake, which is absent in this service. */
    private static Object getSystemServiceInterface(String serviceName, String interfaceName)
            throws Exception {
        Class<?> manager = Class.forName("android.os.ServiceManager");
        Method getService = manager.getDeclaredMethod("getService", String.class);
        getService.setAccessible(true);
        IBinder binder = (IBinder) getService.invoke(null, serviceName);
        if (binder == null || !binder.isBinderAlive()) {
            throw new IllegalStateException("System service binder unavailable: " + serviceName);
        }
        Class<?> stub = Class.forName(interfaceName + "$Stub");
        return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private void releaseMirror() {
        if (mirrorLayer != null) {
            try {
                SurfaceControl.Transaction tx = new SurfaceControl.Transaction();
                invokeTransactionSurfaceMethod(tx, "remove", mirrorLayer);
                tx.apply();
            } catch (Throwable ignored) {}
            try { mirrorLayer.release(); } catch (Throwable ignored) {}
            mirrorLayer = null;
        }
        if (recordingCallback != null && displayManagerService != null && releaseVirtualDisplay != null) {
            try { releaseVirtualDisplay.invoke(displayManagerService, recordingCallback); }
            catch (Throwable ignored) {}
        }
        recordingCallback = null;
        displayManagerService = null;
        releaseVirtualDisplay = null;
    }

    @Override
    public synchronized void detachSurface() {
        releaseMirror();
        status = "SurfaceView mirror detached; overlay display retained";
    }

    private void launchSelectedLauncher(String component) {
        if (component == null || !component.matches("[A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+")) {
            status = "Display created, but selected launcher component is invalid";
            return;
        }
        try {
            String result = runShell("am start --display " + displayId + " -n '"
                    + component.replace("'", "") + "'");
            String lower = result.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("error") || lower.contains("exception")) {
                status = "Display mirrored, launcher failed: " + component + " | " + result;
            } else {
                status = "Workspace ready | displayId=" + displayId
                        + " | launcher=" + component + " | " + result;
            }
        } catch (Throwable error) {
            status = "Display mirrored, launcher start failed: " + describe(error);
        }
    }

    @Override
    public synchronized void releaseDisplay() {
        final int stoppedDisplayId = displayId;
        releaseMirror();

        try {
            // Remove only the launcher task hosted on our simulated display.
            // Never force-stop its package: Infinity-X may also be the phone's
            // primary launcher and must remain alive on display 0.
            try {
                removeLauncherTask(stoppedDisplayId, activeLauncherComponent);
            } catch (Throwable taskError) {
                // Task parsing/removal must never prevent restoring the system
                // overlay setting and destroying the simulated display.
                status = "Launcher task cleanup warning: " + describe(taskError);
            }

            // A null original value means the global setting did not exist.
            // Writing an empty string is not an exact restore and can leave
            // Developer Options' simulated display state behind.
            if (previousOverlayCaptured) {
                if (previousOverlaySpec == null) {
                    runShell("settings delete global overlay_display_devices");
                } else {
                    runShell("settings put global overlay_display_devices '"
                            + previousOverlaySpec.replace("'", "'\\''") + "'");
                }
                String actual = runShell("settings get global overlay_display_devices");
                String expected = previousOverlaySpec == null ? "null" : previousOverlaySpec;
                if (!expected.equals(actual)) {
                    throw new IllegalStateException("overlay setting restore mismatch; expected="
                            + expected + ", actual=" + actual);
                }
            }

            boolean removed = stoppedDisplayId < 0;
            if (stoppedDisplayId >= 0 && displayManager != null) {
                for (int attempt = 0; attempt < 60; attempt++) {
                    if (displayManager.getDisplay(stoppedDisplayId) == null) {
                        removed = true;
                        break;
                    }
                    Thread.sleep(100);
                }
            }

            if (removed) {
                displayId = -1;
                width = height = density = 0;
                previousOverlaySpec = null;
                previousOverlayCaptured = false;
                activeLauncherComponent = null;
                status = "STOP complete; launcher task removed and overlay display "
                        + stoppedDisplayId + " released";
            } else {
                status = "STOP incomplete: overlay display ID " + stoppedDisplayId
                        + " still registered after settings restore; retry STOP";
            }
        } catch (Throwable e) {
            status = "STOP cleanup incomplete for display " + stoppedDisplayId + ": " + describe(e);
        }
    }

    private void removeLauncherTask(int targetDisplayId, String component) throws Exception {
        if (targetDisplayId < 0 || component == null || component.trim().isEmpty()) return;
        String packageName = component.contains("/")
                ? component.substring(0, component.indexOf('/')) : component;
        String dump = runShell("dumpsys activity activities");
        String[] lines = dump.split("\\r?\\n");
        StringBuilder taskBlock = new StringBuilder();
        int removed = 0;
        for (String line : lines) {
            if (line.trim().startsWith("* Task{") || line.trim().startsWith("Task{")) {
                removed += removeTaskBlock(taskBlock.toString(), targetDisplayId, packageName);
                taskBlock.setLength(0);
            }
            taskBlock.append(line).append('\\n');
        }
        removed += removeTaskBlock(taskBlock.toString(), targetDisplayId, packageName);
        status = "Launcher task cleanup: removed=" + removed + " displayId=" + targetDisplayId;
    }

    private int removeTaskBlock(String block, int targetDisplayId, String packageName)
            throws Exception {
        if (block.isEmpty()) return 0;
        if (!block.contains("mDisplayId=" + targetDisplayId)
                && !block.contains("displayId=" + targetDisplayId)) return 0;
        if (!block.contains(packageName)) return 0;
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("Task\\{[^}]*?#(\\d+)").matcher(block);
        if (!matcher.find()) return 0;
        String taskId = matcher.group(1);
        runShell("am task remove " + taskId);
        return 1;
    }

    @Override public synchronized int getDisplayId() { return displayId; }

    @Override
    public synchronized String getStatus() {
        return status + " | displayId=" + displayId + " | uid=" + android.os.Process.myUid()
                + " | api=" + Build.VERSION.SDK_INT + " | touchAccepted=" + touchInjectedCount
                + " | touchRejected=" + touchRejectedCount
                + (lastTouchError.isEmpty() ? "" : " | touchError=" + lastTouchError)
                + " | " + identityStatus;
    }

    @Override
    public void injectTouch(MotionEvent event) {
        final int targetDisplay = displayId;
        if (targetDisplay < 0 || event == null) {
            if (event != null) event.recycle();
            return;
        }
        final MotionEvent queuedEvent;
        try {
            if (inputManagerService == null || setDisplayIdMethod == null
                    || injectInputEventMethod == null) {
                throw new IllegalStateException(lastTouchError.isEmpty()
                        ? "IInputManager binder is not initialized" : lastTouchError);
            }
            // Copy before returning from Binder. The dedicated serial executor
            // preserves DOWN/MOVE/POINTER/UP ordering without blocking the UI.
            queuedEvent = MotionEvent.obtain(event);
        } catch (Throwable error) {
            touchRejectedCount++;
            lastTouchError = "Touch queue failed: " + describe(error);
            try { event.recycle(); } catch (Throwable ignored) {}
            return;
        }
        try { event.recycle(); } catch (Throwable ignored) {}
        try {
            inputExecutor.execute(() -> {
                try {
                    setDisplayIdMethod.invoke(queuedEvent, targetDisplay);
                    queuedEvent.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                    // Dextop uses IInputManager.injectInputEvent with MODE_ASYNC (0).
                    Object accepted = injectInputEventMethod.invoke(
                            inputManagerService, queuedEvent, 0);
                    if (Boolean.FALSE.equals(accepted)) {
                        touchRejectedCount++;
                        lastTouchError = "IInputManager rejected action="
                                + queuedEvent.getAction() + " display=" + targetDisplay;
                    } else {
                        touchInjectedCount++;
                    }
                } catch (Throwable error) {
                    touchRejectedCount++;
                    lastTouchError = "Touch injection failed: " + describe(error);
                } finally {
                    queuedEvent.recycle();
                }
            });
        } catch (Throwable error) {
            queuedEvent.recycle();
            touchRejectedCount++;
            lastTouchError = "Touch executor rejected event: " + describe(error);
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

    private static String describe(Throwable error) {
        StringBuilder out = new StringBuilder();
        Throwable current = error;
        while (current != null) {
            if (out.length() > 0) out.append(" <- ");
            out.append(current.getClass().getSimpleName()).append(": ").append(current.getMessage());
            for (Throwable suppressed : current.getSuppressed()) {
                out.append(" [suppressed: ").append(suppressed.getClass().getSimpleName())
                        .append(": ").append(suppressed.getMessage()).append("]");
            }
            Throwable cause = current.getCause();
            if (cause == current) break;
            current = cause;
        }
        return out.toString();
    }
}