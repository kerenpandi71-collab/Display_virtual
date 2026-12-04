package com.kerenpandi.displayvirtual

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class MainActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var preview: SurfaceView
    private lateinit var statusView: TextView
    private lateinit var widthInput: EditText
    private lateinit var heightInput: EditText
    private lateinit var densityInput: EditText
    private lateinit var logView: TextView
    private val diagnosticLog = StringBuilder()
    private val quickSettingsExecutor = Executors.newSingleThreadExecutor()

    private var surfaceReady = false
    private var pendingStart = false
    private var displayId = -1
    private var remote: IDisplayService? = null
    private var binding = false
    private var mirrorHostSurface: Surface? = null
    private var mirrorHostControl: SurfaceControl? = null
    private var mirrorHostWidth = 0
    private var mirrorHostHeight = 0
    private val touchTransform = Matrix()
    private var touchTransformReady = false
    @Volatile private var mirrorAttachInProgress = false
    @Volatile private var mirrorAttached = false

    private val accessibilityHostCallback = object : DisplayAccessibilityService.HostCallback {
        override fun onSurfaceChanged(surface: Surface, control: SurfaceControl, width: Int, height: Int) {
            mirrorHostSurface = surface
            mirrorHostControl = control
            mirrorHostWidth = width
            mirrorHostHeight = height
            updateTouchTransform()
            appendDiagnostic("Fullscreen accessibility SurfaceView ready: ${width}x${height}")
            if (remote != null && (pendingStart || displayId >= 0)) createVirtualDisplay()
        }

        override fun onSurfaceUnavailable() {
            mirrorHostSurface = null
            mirrorHostControl = null
            mirrorHostWidth = 0
            mirrorHostHeight = 0
            touchTransformReady = false
            mirrorAttached = false
            try { remote?.detachSurface() } catch (_: Throwable) {}
            appendDiagnostic("Fullscreen accessibility SurfaceView unavailable; mirror will reattach when Surface returns")
        }

        override fun onTouch(event: MotionEvent) {
            forwardTouch(event, mirrorHostWidth, mirrorHostHeight)
        }

        override fun onStopRequested() {
            stopDisplay()
        }

        override fun onQuickSettingsRequested() {
            refreshQuickSettings()
        }

        override fun onQuickSettingChanged(key: String, enabled: Boolean) {
            quickSettingsExecutor.execute {
                try {
                    val service = remote ?: return@execute
                    val success = service.setQuickSetting(key, enabled)
                    val state = service.quickSettingsState
                    runOnUiThread {
                        DisplayAccessibilityService.updateQuickSettings(state)
                        appendDiagnostic("Quick Setting $key=$enabled success=$success")
                    }
                } catch (error: Throwable) {
                    runOnUiThread { appendDiagnostic("Quick Setting $key failed: " + error.message) }
                }
            }
        }

        override fun onBrightnessChanged(value: Int) {
            quickSettingsExecutor.execute {
                try {
                    val service = remote ?: return@execute
                    val success = service.setBrightness(value)
                    val state = service.quickSettingsState
                    runOnUiThread {
                        DisplayAccessibilityService.updateQuickSettings(state)
                        appendDiagnostic("Brightness=$value success=$success")
                    }
                } catch (error: Throwable) {
                    runOnUiThread { appendDiagnostic("Brightness update failed: " + error.message) }
                }
            }
        }
    }

    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, DisplayUserService::class.java.name))
            .processNameSuffix("display")
            .debuggable(BuildConfig.DEBUG)
            .version(2)
            .daemon(false)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            remote = IDisplayService.Stub.asInterface(binder)
            binding = false
            setStatus("Shizuku UserService connected. UID service aktif.")
            if (pendingStart) showAccessibilityMirrorHost()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            binding = false
            displayId = -1
            setStatus("UserService terputus. Periksa Shizuku.")
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE) {
            if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                bindDisplayService()
            } else {
                pendingStart = false
                setStatus("Izin Shizuku ditolak.")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(16, 20, 24)
        window.navigationBarColor = Color.rgb(16, 20, 24)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 20, 24))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val title = TextView(this).apply {
            text = "DISPLAY VIRTUAL"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "SurfaceView • Shizuku • Launcher independen"
            textSize = 12f
            setTextColor(Color.LTGRAY)
        }
        root.addView(subtitle)

        val configRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        widthInput = numberField("720")
        heightInput = numberField("1551")
        densityInput = numberField("240")
        configRow.addView(widthInput, weightedParams())
        configRow.addView(heightInput, weightedParams())
        configRow.addView(densityInput, weightedParams())
        root.addView(configRow)

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(actionButton("CONNECT") { connectShizuku() }, buttonParams())
        actionRow.addView(actionButton("CREATE") { startDisplayFlow() }, buttonParams())
        actionRow.addView(actionButton("OPEN ALT HOME") { launchSecondaryHome() }, buttonParams())
        root.addView(actionRow)

        val secondRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        secondRow.addView(actionButton("STOP DISPLAY") { stopDisplay() }, buttonParams())
        secondRow.addView(actionButton("REFRESH") { refreshStatus() }, buttonParams())
        secondRow.addView(actionButton("ACCESSIBILITY") { openAccessibilitySettings() }, buttonParams())
        root.addView(secondRow)

        preview = SurfaceView(this).apply {
            setBackgroundColor(Color.BLACK)
            holder.addCallback(this@MainActivity)
            isFocusable = true
            isFocusableInTouchMode = true
            setOnTouchListener { _, event -> forwardTouch(event, preview.width, preview.height) }
        }
        root.addView(preview, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })

        statusView = TextView(this).apply {
            text = "Status: menunggu koneksi Shizuku"
            textSize = 12f
            setTextColor(Color.rgb(128, 203, 196))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        root.addView(statusView)

        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logTitle = TextView(this).apply {
            text = "DIAGNOSTIC LOG"
            textSize = 11f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        logHeader.addView(logTitle, LinearLayout.LayoutParams(0, dp(36), 1f))
        logHeader.addView(actionButton("COPY LOG") { copyDiagnosticLog() },
            LinearLayout.LayoutParams(dp(104), dp(36)))
        logHeader.addView(actionButton("CLEAR LOG") { clearDiagnosticLog() },
            LinearLayout.LayoutParams(dp(104), dp(36)))
        root.addView(logHeader)

        val logScroll = ScrollView(this).apply {
            isFillViewport = false
            setBackgroundColor(Color.rgb(8, 11, 14))
        }
        logView = TextView(this).apply {
            text = "Belum ada log."
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(176, 210, 205))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        logScroll.addView(logView)
        root.addView(logScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(116)
        ))

        val note = TextView(this).apply {
            text = "Sesi aktif memakai fullscreen Accessibility SurfaceView sebagai host mirror. Sentuhan diteruskan ke display sumber."
            textSize = 10f
            setTextColor(Color.GRAY)
        }
        root.addView(note)

        setContentView(root)
        appendDiagnostic("Display Virtual started | Android API " + android.os.Build.VERSION.SDK_INT
            + " | device=" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
    }

    private fun numberField(value: String): EditText = EditText(this).apply {
        setText(value)
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(Color.GRAY)
        inputType = InputType.TYPE_CLASS_NUMBER
        setSingleLine(true)
        setPadding(dp(8), 0, dp(8), 0)
        backgroundTintList = android.content.res.ColorStateList.valueOf(Color.DKGRAY)
    }

    private fun actionButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 10f
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
        marginEnd = dp(4)
    }

    private fun buttonParams() = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
        marginEnd = dp(3)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setStatus(message: String) {
        if (::statusView.isInitialized) statusView.text = "Status: $message"
        appendDiagnostic(message)
    }

    private fun appendDiagnostic(message: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date())
        diagnosticLog.append("[").append(stamp).append("] ").append(message).append('\n')
        if (diagnosticLog.length > 24000) {
            diagnosticLog.delete(0, diagnosticLog.length - 18000)
        }
        if (::logView.isInitialized) {
            logView.text = diagnosticLog.toString()
        }
    }

    private fun copyDiagnosticLog() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = if (diagnosticLog.isEmpty()) "No diagnostic logs" else diagnosticLog.toString()
        clipboard.setPrimaryClip(ClipData.newPlainText("Display Virtual diagnostics", text))
        Toast.makeText(this, "Log diagnostik disalin", Toast.LENGTH_SHORT).show()
        appendDiagnostic("Diagnostic log copied to clipboard")
    }

    private fun clearDiagnosticLog() {
        diagnosticLog.setLength(0)
        if (::logView.isInitialized) logView.text = "Log dihapus."
        Toast.makeText(this, "Log diagnostik dihapus", Toast.LENGTH_SHORT).show()
    }

    private fun startDisplayFlow() {
        if (!DisplayAccessibilityService.isConnected()) {
            pendingStart = false
            setStatus("Aktifkan layanan Accessibility Display Virtual terlebih dahulu.")
            Toast.makeText(this, "Aktifkan Accessibility dahulu", Toast.LENGTH_LONG).show()
            return
        }
        pendingStart = true
        if (remote != null) {
            showAccessibilityMirrorHost()
            return
        }
        connectShizuku()
    }

    private fun showAccessibilityMirrorHost() {
        if (!DisplayAccessibilityService.showMirrorHost(accessibilityHostCallback)) {
            pendingStart = false
            setStatus("Gagal membuka fullscreen Accessibility SurfaceView. Periksa izin Accessibility.")
            return
        }
        setStatus("Fullscreen Accessibility SurfaceView aktif; menunggu buffer...")
        if (mirrorHostSurface?.isValid == true && mirrorHostControl != null) createVirtualDisplay()
    }

    private fun connectShizuku() {
        if (!Shizuku.pingBinder()) {
            pendingStart = false
            setStatus("Shizuku belum aktif. Jalankan Shizuku terlebih dahulu.")
            Toast.makeText(this, "Shizuku belum aktif", Toast.LENGTH_SHORT).show()
            return
        }
        if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            setStatus("Meminta izin Shizuku...")
            Shizuku.requestPermission(REQUEST_CODE)
            return
        }
        bindDisplayService()
    }

    private fun bindDisplayService() {
        if (remote != null || binding) return
        try {
            binding = true
            Shizuku.bindUserService(serviceArgs, serviceConnection)
            setStatus("Menghubungkan Shizuku UserService...")
        } catch (e: Throwable) {
            binding = false
            setStatus("Gagal bind UserService: ${e.message}")
        }
    }

    private fun readConfig(): IntArray {
        fun parse(field: EditText, fallback: Int): Int =
            field.text.toString().toIntOrNull()?.coerceIn(120, 4096) ?: fallback
        return intArrayOf(parse(widthInput, 720), parse(heightInput, 1551), parse(densityInput, 240))
    }

    private fun createVirtualDisplay() {
        val service = remote ?: run {
            setStatus("UserService belum terhubung.")
            return
        }
        if (mirrorAttached || mirrorAttachInProgress) {
            appendDiagnostic("Mirror attach skipped: already attached or attaching")
            return
        }
        mirrorAttachInProgress = true
        val previousDisplayId = displayId
        val surface = mirrorHostSurface
        val hostControl = mirrorHostControl
        if (surface == null || !surface.isValid || hostControl == null ||
            mirrorHostWidth <= 0 || mirrorHostHeight <= 0) {
            mirrorAttachInProgress = false
            setStatus("Fullscreen Accessibility SurfaceView belum siap.")
            return
        }
        try {
            val config = readConfig()
            displayId = service.createDisplay(
                surface,
                hostControl,
                config[0],
                config[1],
                config[2],
                mirrorHostWidth,
                mirrorHostHeight
            )
            setStatus(service.status)
            if (displayId >= 0) {
                mirrorAttached = true
                pendingStart = false
                appendDiagnostic("Mirror pipeline attached; source overlay display ID=$displayId")
                if (previousDisplayId < 0) {
                    appendDiagnostic("Resolving secondary launcher; Infinity X is explicitly excluded")
                    try {
                        service.launchSecondaryHome()
                        appendDiagnostic(service.status)
                    } catch (launcherError: Throwable) {
                        appendDiagnostic("Secondary launcher start failed: ${launcherError.message}")
                    }
                } else {
                    appendDiagnostic("Mirror surface restored for existing display ID=$displayId")
                }
                setStatus("Display $displayId aktif; launcher alternatif diproses")
                Toast.makeText(this, "Display $displayId berhasil dibuat dan dimirror", Toast.LENGTH_SHORT).show()
            } else {
                mirrorAttached = false
                setStatus(service.status)
            }
        } catch (e: Throwable) {
            mirrorAttached = false
            setStatus("Create mirror gagal: ${e.message}")
        } finally {
            mirrorAttachInProgress = false
        }
    }

    private fun refreshQuickSettings() {
        quickSettingsExecutor.execute {
            try {
                val state = remote?.quickSettingsState ?: return@execute
                DisplayAccessibilityService.updateQuickSettings(state)
            } catch (error: Throwable) {
                runOnUiThread { appendDiagnostic("Quick Settings refresh failed: " + error.message) }
            }
        }
    }

    private fun launchSecondaryHome() {
        try {
            val service = remote ?: run {
                setStatus("Hubungkan Shizuku dan buat display terlebih dahulu.")
                return
            }
            service.launchSecondaryHome()
            setStatus(service.status)
        } catch (e: Throwable) {
            setStatus("Gagal membuka Secondary Home: ${e.message}")
        }
    }

    private fun openAccessibilitySettings() {
        appendDiagnostic("Opening Android Accessibility settings")
        try {
            startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Throwable) {
            setStatus("Tidak bisa membuka Accessibility settings: ${e.message}")
        }
    }

    private fun stopDisplay() {
        try {
            pendingStart = false
            remote?.releaseDisplay()
            displayId = -1
            mirrorAttached = false
            mirrorAttachInProgress = false
            DisplayAccessibilityService.hideMirrorHost()
            mirrorHostSurface = null
            mirrorHostControl = null
            mirrorHostWidth = 0
            mirrorHostHeight = 0
            touchTransformReady = false
            refreshStatus()
        } catch (e: Throwable) {
            setStatus("Stop gagal: ${e.message}")
        }
    }

    private fun refreshStatus() {
        try {
            val service = remote
            if (service == null) {
                setStatus("UserService belum terhubung. Shizuku: ${Shizuku.pingBinder()}")
            } else {
                displayId = service.displayId
                setStatus(service.status + " | displayId=" + displayId)
            }
        } catch (e: Throwable) {
            setStatus("Status gagal dibaca: ${e.message}")
        }
    }

    // Keep the input map identical to the mirror's uniform scale + centered crop.
    private fun updateTouchTransform() {
        val config = readConfig()
        val hostW = mirrorHostWidth
        val hostH = mirrorHostHeight
        if (hostW <= 0 || hostH <= 0 || config[0] <= 0 || config[1] <= 0) {
            touchTransformReady = false
            return
        }
        val scale = minOf(hostW.toFloat() / config[0], hostH.toFloat() / config[1])
        val offsetX = (hostW - config[0] * scale) / 2f
        val offsetY = (hostH - config[1] * scale) / 2f
        val inverse = 1f / scale
        touchTransform.setValues(floatArrayOf(
            inverse, 0f, -offsetX * inverse,
            0f, inverse, -offsetY * inverse,
            0f, 0f, 1f
        ))
        touchTransformReady = true
    }

    private fun forwardTouch(event: MotionEvent, sourceWidth: Int, sourceHeight: Int): Boolean {
        val service = remote ?: return false
        if (displayId < 0 || sourceWidth <= 0 || sourceHeight <= 0) return false
        if (!touchTransformReady) updateTouchTransform()
        if (!touchTransformReady) return false
        val transformed = MotionEvent.obtain(event)
        return try {
            transformed.transform(touchTransform)
            service.injectTouch(transformed)
            true
        } catch (e: Throwable) {
            appendDiagnostic("Touch forwarding failed action=${event.actionMasked}: ${e.message}")
            true
        } finally {
            transformed.recycle()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        appendDiagnostic("SurfaceView created; valid=" + holder.surface.isValid)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        appendDiagnostic("SurfaceView changed: ${width}x${height}, valid=${holder.surface.isValid}")
        // Active mirroring uses the dedicated fullscreen accessibility SurfaceView.
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        appendDiagnostic("SurfaceView destroyed")
        // The active mirror uses the dedicated fullscreen accessibility SurfaceView.
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        try {
            pendingStart = false
            mirrorAttached = false
            mirrorAttachInProgress = false
            DisplayAccessibilityService.hideMirrorHost()
            remote?.releaseDisplay()
            if (binding || remote != null) {
                Shizuku.unbindUserService(serviceArgs, serviceConnection, true)
            }
        } catch (_: Throwable) {
        }
        remote = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_CODE = 7301
    }
}
