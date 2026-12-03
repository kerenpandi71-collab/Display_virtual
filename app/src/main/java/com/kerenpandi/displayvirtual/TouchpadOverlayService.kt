package com.kerenpandi.displayvirtual

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout

class TouchpadOverlayService : Service() {

    companion object {
        var isRunning = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private var cursorView: CursorView? = null
    private var panelView: LinearLayout? = null
    private var cursorX = 0f
    private var cursorY = 0f
    private var screenWidth = 0
    private var screenHeight = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(size)
        screenWidth = size.x
        screenHeight = size.y
        cursorX = screenWidth / 2f
        cursorY = screenHeight / 2f
        addCursor()
        addPanel()
    }

    override fun onDestroy() {
        isRunning = false
        cursorView?.let { windowManager.removeView(it) }
        panelView?.let { windowManager.removeView(it) }
        cursorView = null
        panelView = null
        super.onDestroy()
    }

    private fun addCursor() {
        val density = resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            (26 * density).toInt(),
            (36 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = cursorX.toInt()
        params.y = cursorY.toInt()
        val view = CursorView(this)
        windowManager.addView(view, params)
        cursorView = view
    }

    private fun addPanel() {
        val density = resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (150 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.BOTTOM

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC101216.toInt())
        }

        val trackpad = TrackpadView(
            this,
            object : TrackpadView.Listener {
                override fun onMove(dx: Float, dy: Float) = moveCursor(dx, dy)
                override fun onTap() = click()
                override fun onScroll(dy: Float) = scroll(dy)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val keyboardButton = Button(this).apply {
            text = getString(R.string.btn_keyboard)
            setOnClickListener {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showInputMethodPicker()
            }
        }
        val hideButton = Button(this).apply {
            text = getString(R.string.btn_hide)
            setOnClickListener { stopSelf() }
        }
        controls.addView(keyboardButton)
        controls.addView(hideButton)

        panel.addView(trackpad)
        panel.addView(controls)
        windowManager.addView(panel, params)
        panelView = panel
    }

    private fun moveCursor(dx: Float, dy: Float) {
        val cursor = cursorView ?: return
        val params = cursor.layoutParams as WindowManager.LayoutParams
        cursorX = (cursorX + dx * 1.6f).coerceIn(0f, (screenWidth - 40).toFloat())
        cursorY = (cursorY + dy * 1.6f).coerceIn(0f, (screenHeight - 40).toFloat())
        params.x = cursorX.toInt()
        params.y = cursorY.toInt()
        windowManager.updateViewLayout(cursor, params)
    }

    private fun click() {
        TouchpadAccessibility.instance?.tap(cursorX, cursorY)
    }

    private fun scroll(dy: Float) {
        TouchpadAccessibility.instance?.scroll(cursorX, cursorY, dy * 2f)
    }
}
