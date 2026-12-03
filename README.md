# Display Virtual

Android virtual-display preview for devices without wired video output.

## Current architecture

- A native Android `SurfaceView` is the render target for the virtual display.
- A Shizuku UserService runs display operations as shell/root identity.
- The service creates a public, own-content-only virtual display and attaches the SurfaceView surface.
- The app launches the device's native secondary home component when available:
  `com.android.launcher3/com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher`.
- Touch events on the preview are mapped to virtual-display coordinates and injected with the target display ID.
- Display size and density can be changed from the app UI.

No MediaProjection, external PC, scrcpy, or replacement launcher is used.

## Requirements

- Android 8.0+ (API 26+).
- Shizuku installed and running (ADB or root backend).
- Shizuku permission granted to Display Virtual.
- A system that permits the Shizuku process to create a public virtual display.
- For the Infinity X secondary home shortcut, the device must contain the component
  `com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher`.

## Build

GitHub Actions builds the debug APK on every push to `main`, pull request, or manual dispatch.

Artifact name: `DisplayVirtual-debug`.

Local build requirements: JDK 17 and Gradle 8.9.

```bash
gradle --no-daemon assembleDebug
```

## First run

1. Start Shizuku.
2. Open Display Virtual and grant Shizuku permission.
3. Set the target resolution and density.
4. Tap **CREATE**.
5. Tap **OPEN HOME** to launch the native secondary home on the created display.
6. Tap **STOP DISPLAY** before changing display dimensions.

The preview is rendered directly into the app's SurfaceView. If Android rejects the public virtual-display flags, the app reports the permission failure rather than silently creating a private display that cannot host another package's launcher.

## Diagnostics

Use **REFRESH** to read the UserService UID, API level, display ID, and last operation result. The virtual display is released when **STOP DISPLAY** is pressed or the app is destroyed.
