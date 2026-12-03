package com.kerenpandi.displayvirtual

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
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

class MainActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var preview: SurfaceView
    private lateinit var statusView: TextView
    private lateinit var widthInput: EditText
    private lateinit var heightInput: EditText
    private lateinit var densityInput: EditText
    private lateinit var logView: TextView
    private val diagnosticLog = StringBuilder()

    private var surfaceReady = false
    private var pendingStart = false
    private var displayId = -1
    private var remote: IDisplayService? = null
    private var binding = false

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
            if (pendingStart && surfaceReady) createVirtualDisplay()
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
            text = "SurfaceView • Shizuku • Secondary Home"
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
        actionRow.addView(actionButton("OPEN HOME") { launchSecondaryHome() }, buttonParams())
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
            setOnTouchListener { _, event -> forwardTouch(event) }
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
            text = "Mirror memakai SurfaceControl atau VirtualDisplayConfig (trusted lalu untrusted). Accessibility dipakai untuk input/gesture, bukan untuk menangkap layar."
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
        pendingStart = true
        if (remote != null) {
            if (surfaceReady) createVirtualDisplay() else setStatus("Menunggu SurfaceView siap...")
            return
        }
        connectShizuku()
    }

    private fun connectShizuku() {
        if (!Shizuku.pingBinder()) {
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
        if (!surfaceReady || !preview.holder.surface.isValid || preview.width <= 0 || preview.height <= 0) {
            setStatus("SurfaceView belum siap.")
            return
        }
        try {
            val config = readConfig()
            val hostControl = SurfaceView::class.java
                .getMethod("getSurfaceControl")
                .invoke(preview) as android.view.SurfaceControl
            displayId = service.createDisplay(
                preview.holder.surface,
                hostControl,
                config[0],
                config[1],
                config[2],
                preview.width,
                preview.height
            )
            setStatus(service.status)
            if (displayId >= 0) {
                pendingStart = false
                appendDiagnostic("Mirror pipeline attached; source overlay display ID=$displayId")
                service.launchSecondaryHome()
                appendDiagnostic("Secondary Home: ${service.status}")
                setStatus(service.status)
                Toast.makeText(this, "Display $displayId berhasil dibuat dan dimirror", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Throwable) {
            setStatus("Create mirror gagal: ${e.message}")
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
            remote?.releaseDisplay()
            displayId = -1
            pendingStart = false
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

    private fun forwardTouch(event: MotionEvent): Boolean {
        val service = remote ?: return false
        if (displayId < 0 || preview.width <= 0 || preview.height <= 0) return false
        val config = readConfig()
        val x = event.x * config[0] / preview.width
        val y = event.y * config[1] / preview.height
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> MotionEvent.ACTION_DOWN
            MotionEvent.ACTION_MOVE -> MotionEvent.ACTION_MOVE
            MotionEvent.ACTION_UP -> MotionEvent.ACTION_UP
            MotionEvent.ACTION_CANCEL -> MotionEvent.ACTION_CANCEL
            else -> return true
        }
        try {
            service.injectTouch(action, x, y, event.downTime, SystemClock.uptimeMillis())
        } catch (_: Throwable) {
        }
        return true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        appendDiagnostic("SurfaceView created; valid=" + holder.surface.isValid)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        appendDiagnostic("SurfaceView changed: ${width}x${height}, valid=${holder.surface.isValid}")
        if (surfaceReady && pendingStart && remote != null) createVirtualDisplay()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        appendDiagnostic("SurfaceView destroyed")
        try {
            remote?.detachSurface()
            setStatus("SurfaceView dilepas sementara; sesi display dipertahankan.")
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        try {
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
