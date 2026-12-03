package com.kerenpandi.displayvirtual

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

class DisplayAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, true)
            .putLong(KEY_CONNECTED_AT, System.currentTimeMillis())
            .putString(KEY_LAST_EVENT, "Accessibility connected")
            .apply()
    }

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
    }
}