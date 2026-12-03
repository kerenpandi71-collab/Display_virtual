package com.kerenpandi.displayvirtual

import android.os.Build
import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

object DiagLog {

    private const val MAX_LINES = 400
    private val lines = ArrayDeque<String>()
    private val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var headerWritten = false

    @Synchronized
    fun log(tag: String, message: String) {
        ensureHeader()
        append(format.format(Date()) + " [" + tag + "] " + message)
        Log.i("DiagLog", "[$tag] $message")
    }

    @Synchronized
    fun logError(tag: String, message: String, error: Throwable? = null) {
        val detail = error?.let { ": ${it.javaClass.simpleName}: ${it.message}" }.orEmpty()
        log(tag, message + detail)
    }

    private fun ensureHeader() {
        if (headerWritten) return
        headerWritten = true
        append("=== Display Virtual Log Diagnostik ===")
        append("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL}")
        append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        append("MIUI: ${miuiVersion()}")
        append("Versi app: ${BuildConfig.VERSION_NAME}")
    }

    private fun miuiVersion(): String = try {
        val sp = Class.forName("android.os.SystemProperties")
        val get = sp.getMethod("get", String::class.java)
        (get.invoke(null, "ro.miui.ui.version.name") as? String)?.ifEmpty { "bukan MIUI" }
            ?: "bukan MIUI"
    } catch (ignored: Throwable) {
        "bukan MIUI"
    }

    private fun append(line: String) {
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun dump(): String {
        ensureHeader()
        return lines.joinToString(separator = "\n")
    }

    @Synchronized
    fun clear() {
        lines.clear()
        headerWritten = false
    }
}
