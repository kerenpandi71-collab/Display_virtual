package com.kerenpandi.displayvirtual

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.TextView

class DisplayAccessibilityService : AccessibilityService(), SurfaceHolder.Callback {

    companion object {
        private const val TAG = "DisplayVirtualA11y"
        const val PREFS = "display_virtual_accessibility"
        const val KEY_ENABLED = "enabled"
        const val KEY_CONNECTED_AT = "connected_at"
        const val KEY_LAST_EVENT = "last_event"
        const val KEY_LAST_EVENT_AT = "last_event_at"

        @Volatile private var instance: DisplayAccessibilityService? = null

        /** Invoked on the main thread whenever a fresh service instance reconnects. */
        @Volatile var reconnectListener: (() -> Unit)? = null

        private val lifecycleLog = java.util.ArrayDeque<String>()

        fun isConnected(): Boolean = instance != null

        fun showMirrorHost(callback: HostCallback): Boolean =
            instance?.showMirrorHost(callback) ?: false

        fun hideMirrorHost() {
            instance?.hideMirrorHost()
        }

        fun lifecycleSnapshot(): String =
            instance?.lifecycleSnapshot() ?: lifecycleLog.joinToString("\n")
    }

    interface HostCallback {
        fun onSurfaceChanged(surface: Surface, control: SurfaceControl, width: Int, height: Int)
        fun onSurfaceUnavailable()
        fun onTouch(event: MotionEvent)
        fun onStopRequested()
    }

    private var hostCallback: HostCallback? = null
    private var windowManager: WindowManager? = null
    private var hostRoot: FrameLayout? = null
    private var hostSurface: SurfaceView? = null
    private var stopControl: TextView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        val previous = instance
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        logLifecycle("connected (previous instance present=" + (previous != null) + ")")
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, true)
            .putLong(KEY_CONNECTED_AT, System.currentTimeMillis())
            .putString(KEY_LAST_EVENT, "Accessibility connected")
            .apply()
        reconnectListener?.invoke()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        logLifecycle("system unbind requested; host visible=" + (hostRoot != null))
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "Accessibility unbind (system)")
            .apply()
        return super.onUnbind(intent)
    }

    override fun onTimeout(code: Int) {
        logLifecycle("system timeout code=$code; system is about to unbind the service")
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "Accessibility timeout code=$code")
            .apply()
        super.onTimeout(code)
    }

    private fun logLifecycle(message: String) {
        android.util.Log.i(TAG, message)
        lifecycleLog.addFirst("[" + java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date()) + "] " + message)
        while (lifecycleLog.size > 50) lifecycleLog.removeLast()
    }

    fun lifecycleSnapshot(): String = lifecycleLog.joinToString("\n")

    fun showMirrorHost(callback: HostCallback): Boolean {
        hostCallback = callback
        if (hostRoot != null) return true
        val manager = windowManager ?: return false

        val surface = SurfaceView(this).apply {
            setBackgroundColor(Color.BLACK)
            // SurfaceView buffers are otherwise composed behind the opaque
            // accessibility window, which makes a successful mirror look black.
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.OPAQUE)
            holder.addCallback(this@DisplayAccessibilityService)
            setOnTouchListener { _, event ->
                hostCallback?.onTouch(event)
                true
            }
        }
        val stop = TextView(this).apply {
            text = "STOP DISPLAY"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                setColor(0xCC20262D.toInt())
                setStroke(dp(1), 0xFF80CBC4.toInt())
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                hostCallback?.onStopRequested()
                hideMirrorHost()
            }
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(-1, -1))
        }
        val params = WindowManager.LayoutParams(
            -1,
            -1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                fitInsetsTypes = 0
                setFitInsetsIgnoringVisibility(true)
            }
            title = "Display Virtual Fullscreen Mirror"
        }

        logLifecycle("showMirrorHost requested")
        return try {
            manager.addView(root, params)
            val stopParams = WindowManager.LayoutParams(
                -2, dp(48),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(14)
                y = dp(18)
                title = "Display Virtual Stop Control"
            }
            manager.addView(stop, stopParams)
            hostRoot = root
            hostSurface = surface
            stopControl = stop
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_EVENT, "Fullscreen accessibility mirror host shown")
                .apply()
            true
        } catch (error: Throwable) {
            runCatching { manager.removeViewImmediate(stop) }
            hostRoot = null
            hostSurface = null
            stopControl = null
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_EVENT, "Mirror host failed: ${error.javaClass.simpleName}: ${error.message}")
                .apply()
            false
        }
    }

    fun hideMirrorHost() {
        logLifecycle("hideMirrorHost (host visible=" + (hostRoot != null) + ")")
        hostSurface?.holder?.removeCallback(this)
        hostCallback?.onSurfaceUnavailable()
        hostSurface = null
        stopControl?.let { control -> runCatching { windowManager?.removeViewImmediate(control) } }
        stopControl = null
        hostRoot?.let { root ->
            runCatching { windowManager?.removeViewImmediate(root) }
        }
        hostRoot = null
        hostCallback = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "Fullscreen accessibility mirror host hidden")
            .apply()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = reportSurface(holder)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        reportSurface(holder)

    private fun reportSurface(holder: SurfaceHolder) {
        val surface = holder.surface
        val view = hostSurface ?: return
        if (!surface.isValid || view.width <= 0 || view.height <= 0) return
        try {
            val control = SurfaceView::class.java.getMethod("getSurfaceControl")
                .invoke(view) as SurfaceControl
            hostCallback?.onSurfaceChanged(surface, control, view.width, view.height)
        } catch (error: Throwable) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_EVENT, "Surface host error: ${error.javaClass.simpleName}: ${error.message}")
                .apply()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        logLifecycle("SurfaceView destroyed (host window still visible=" + (hostRoot != null) + ")")
        hostCallback?.onSurfaceUnavailable()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        val packageName = event.packageName?.toString().orEmpty()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "event=${event.eventType}, package=$packageName")
            .putLong(KEY_LAST_EVENT_AT, System.currentTimeMillis())
            .apply()
    }

    override fun onInterrupt() {
        logLifecycle("interrupted")
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "Accessibility interrupted")
            .apply()
    }

    override fun onDestroy() {
        logLifecycle("service destroyed; host was visible=" + (hostRoot != null))
        hideMirrorHost()
        if (instance === this) instance = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, false)
            .putString(KEY_LAST_EVENT, "Accessibility disconnected (destroyed)")
            .apply()
        super.onDestroy()
    }
}