package com.kerenpandi.displayvirtual

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class DisplayAccessibilityService : AccessibilityService(), SurfaceHolder.Callback {
    interface HostCallback {
        fun onSurfaceChanged(surface: Surface, control: SurfaceControl, width: Int, height: Int)
        fun onSurfaceUnavailable()
        fun onTouch(event: MotionEvent)
        fun onStopRequested()
        fun onQuickSettingsRequested()
        fun onQuickSettingChanged(key: String, enabled: Boolean)
        fun onBrightnessChanged(value: Int)
    }

    private var hostCallback: HostCallback? = null
    private var windowManager: WindowManager? = null
    private var hostRoot: FrameLayout? = null
    private var hostSurface: SurfaceView? = null
    private var stopControl: TextView? = null
    private var quickSettingsControl: TextView? = null
    private var quickSettingsPanel: LinearLayout? = null
    private var brightnessSeekBar: SeekBar? = null
    private var brightnessLabel: TextView? = null
    private val quickButtons = mutableMapOf<String, Button>()
    private val quickState = mutableMapOf<String, Boolean>()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, true)
            .putLong(KEY_CONNECTED_AT, System.currentTimeMillis())
            .putString(KEY_LAST_EVENT, "Accessibility connected")
            .apply()
    }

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
        val quick = TextView(this).apply {
            text = "QS"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(17), dp(10), dp(17), dp(10))
            background = GradientDrawable().apply {
                setColor(0xDD202A33.toInt())
                setStroke(dp(1), 0xFF80CBC4.toInt())
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener { toggleQuickSettings() }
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

        return try {
            manager.addView(root, params)
            val quickParams = WindowManager.LayoutParams(
                -2, dp(44),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(14)
                y = dp(18)
                title = "Display Virtual Quick Settings Control"
            }
            manager.addView(quick, quickParams)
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
            quickSettingsControl = quick
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_EVENT, "Fullscreen accessibility mirror host shown")
                .apply()
            true
        } catch (error: Throwable) {
            runCatching { manager.removeViewImmediate(stop) }
            runCatching { manager.removeViewImmediate(quick) }
            hostRoot = null
            hostSurface = null
            stopControl = null
            quickSettingsControl = null
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_EVENT, "Mirror host failed: ${error.javaClass.simpleName}: ${error.message}")
                .apply()
            false
        }
    }

    fun hideMirrorHost() {
        hostSurface?.holder?.removeCallback(this)
        hostCallback?.onSurfaceUnavailable()
        hostSurface = null
        stopControl?.let { control -> runCatching { windowManager?.removeViewImmediate(control) } }
        stopControl = null
        quickSettingsControl?.let { control -> runCatching { windowManager?.removeViewImmediate(control) } }
        quickSettingsControl = null
        quickSettingsPanel?.let { panel -> runCatching { windowManager?.removeViewImmediate(panel) } }
        quickSettingsPanel = null
        quickButtons.clear()
        brightnessSeekBar = null
        brightnessLabel = null
        hostRoot?.let { root ->
            runCatching { windowManager?.removeViewImmediate(root) }
        }
        hostRoot = null
        hostCallback = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "Fullscreen accessibility mirror host hidden")
            .apply()
    }

    private fun toggleQuickSettings() {
        val current = quickSettingsPanel
        if (current != null) {
            runCatching { windowManager?.removeViewImmediate(current) }
            quickSettingsPanel = null
            quickButtons.clear()
            brightnessSeekBar = null
            brightnessLabel = null
            return
        }
        val manager = windowManager ?: return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(0xF01B242C.toInt())
                setStroke(dp(1), 0xFF53636D.toInt())
                cornerRadius = dp(26).toFloat()
            }
            elevation = dp(12).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Quick Settings"
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(40), 1f))
        val close = TextView(this).apply {
            text = "×"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { toggleQuickSettings() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(40), dp(40)))
        panel.addView(header)

        fun makeButton(key: String, label: String): Button {
            val button = Button(this).apply {
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                minHeight = dp(52)
                background = GradientDrawable().apply {
                    setColor(0xFF34434D.toInt())
                    cornerRadius = dp(16).toFloat()
                }
                setOnClickListener {
                    val enabled = quickState[key] != true
                    quickState[key] = enabled
                    updateQuickButton(key, label)
                    hostCallback?.onQuickSettingChanged(key, enabled)
                }
            }
            quickButtons[key] = button
            updateQuickButton(key, label)
            return button
        }
        fun addButtonRow(first: Pair<String, String>, second: Pair<String, String>? = null) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(makeButton(first.first, first.second),
                LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(6) })
            if (second != null) {
                row.addView(makeButton(second.first, second.second),
                    LinearLayout.LayoutParams(0, dp(58), 1f))
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, dp(58)).apply {
                topMargin = dp(6)
            })
        }
        addButtonRow("wifi" to "Wi-Fi", "bluetooth" to "Bluetooth")
        addButtonRow("airplane" to "Airplane mode", "dnd" to "Do Not Disturb")
        addButtonRow("saver" to "Battery Saver")

        val brightnessTitle = TextView(this).apply {
            text = "Brightness"
            textSize = 13f
            setTextColor(0xFFE2E8EC.toInt())
            setPadding(dp(2), dp(12), dp(2), 0)
        }
        panel.addView(brightnessTitle)
        val seek = SeekBar(this).apply {
            max = 255
            progress = 128
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    brightnessLabel?.text = "Brightness  " + progress + "%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    hostCallback?.onBrightnessChanged((seekBar?.progress ?: 128).coerceIn(1, 255))
                }
            })
        }
        brightnessSeekBar = seek
        panel.addView(seek, LinearLayout.LayoutParams(-1, dp(44)))
        brightnessLabel = TextView(this).apply {
            text = "Brightness"
            textSize = 11f
            setTextColor(0xFFB7C5CC.toInt())
        }
        panel.addView(brightnessLabel)

        val params = WindowManager.LayoutParams(
            dp(336), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(14)
            y = dp(70)
            this.title = "Display Virtual Quick Settings Panel"
        }
        try {
            manager.addView(panel, params)
            quickSettingsPanel = panel
            hostCallback?.onQuickSettingsRequested()
        } catch (error: Throwable) {
            quickSettingsPanel = null
            quickButtons.clear()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_EVENT, "Quick Settings panel failed: " + error.javaClass.simpleName + ": " + error.message)
                .apply()
        }
    }

    private fun updateQuickButton(key: String, label: String) {
        val enabled = quickState[key] == true
        quickButtons[key]?.apply {
            text = label + "  " + if (enabled) "ON" else "OFF"
            background = GradientDrawable().apply {
                setColor(if (enabled) 0xFF315C58.toInt() else 0xFF34434D.toInt())
                setStroke(dp(1), if (enabled) 0xFF80CBC4.toInt() else 0xFF53636D.toInt())
                cornerRadius = dp(16).toFloat()
            }
        }
    }

    fun updateQuickSettings(state: String) {
        mainHandler.post {
            val values = state.split(';').mapNotNull { part ->
                val pair = part.split('=', limit = 2)
                if (pair.size == 2) pair[0] to pair[1].toIntOrNull() else null
            }.toMap()
            listOf("wifi", "bluetooth", "airplane", "dnd", "saver").forEach { key ->
                quickState[key] = (values[key] ?: 0) != 0
            }
            updateQuickButton("wifi", "Wi-Fi")
            updateQuickButton("bluetooth", "Bluetooth")
            updateQuickButton("airplane", "Airplane mode")
            updateQuickButton("dnd", "Do Not Disturb")
            updateQuickButton("saver", "Battery Saver")
            val brightness = (values["brightness"] ?: 128).coerceIn(1, 255)
            brightnessSeekBar?.progress = brightness
            brightnessLabel?.text = "Brightness  " + brightness + "/255"
        }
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
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_EVENT, "Accessibility interrupted")
            .apply()
    }

    override fun onDestroy() {
        hideMirrorHost()
        if (instance === this) instance = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, false)
            .putString(KEY_LAST_EVENT, "Accessibility disconnected")
            .apply()
        super.onDestroy()
    }

    companion object {
        const val PREFS = "display_virtual_accessibility"
        const val KEY_ENABLED = "enabled"
        const val KEY_CONNECTED_AT = "connected_at"
        const val KEY_LAST_EVENT = "last_event"
        const val KEY_LAST_EVENT_AT = "last_event_at"

        @Volatile private var instance: DisplayAccessibilityService? = null

        fun isConnected(): Boolean = instance != null

        fun showMirrorHost(callback: HostCallback): Boolean =
            instance?.showMirrorHost(callback) ?: false

        fun hideMirrorHost() {
            instance?.hideMirrorHost()
        }

        fun updateQuickSettings(state: String) {
            instance?.updateQuickSettings(state)
        }
    }
}