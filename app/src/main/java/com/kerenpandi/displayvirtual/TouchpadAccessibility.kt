package com.kerenpandi.displayvirtual

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class TouchpadAccessibility : AccessibilityService() {

    companion object {
        var instance: TouchpadAccessibility? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        dispatch(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                .build()
        )
    }

    fun scroll(x: Float, y: Float, amount: Float) {
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x, y + amount)
        }
        dispatch(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 150L))
                .build()
        )
    }

    private fun dispatch(gesture: GestureDescription) {
        dispatchGesture(gesture, null, null)
    }
}
