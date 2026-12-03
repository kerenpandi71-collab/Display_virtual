package com.kerenpandi.displayvirtual

import android.content.Context
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class TrackpadView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onMove(dx: Float, dy: Float)
        fun onTap()
        fun onScroll(dy: Float)
    }

    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var twoFinger = false
    private var scrollAccum = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                downTime = System.currentTimeMillis()
                moved = false
                twoFinger = false
                scrollAccum = 0f
                alpha = 0.5f
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) twoFinger = true
                lastX = event.x
                lastY = event.y
                scrollAccum = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                if (twoFinger) {
                    scrollAccum += dy
                    if (abs(scrollAccum) > 40f) {
                        listener.onScroll(scrollAccum)
                        scrollAccum = 0f
                    }
                } else {
                    if (abs(dx) > 2f || abs(dy) > 2f) moved = true
                    listener.onMove(dx, dy)
                }
            }
            MotionEvent.ACTION_UP -> {
                alpha = 0.85f
                if (!twoFinger && !moved && System.currentTimeMillis() - downTime < 250) {
                    listener.onTap()
                }
                twoFinger = false
            }
            MotionEvent.ACTION_CANCEL -> {
                alpha = 0.85f
                twoFinger = false
            }
        }
        return true
    }
}
