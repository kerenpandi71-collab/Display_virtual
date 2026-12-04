package com.kerenpandi.displayvirtual

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.IBinder
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var launcherList: LinearLayout
    private lateinit var createButton: Button
    private lateinit var widthInput: EditText
    private lateinit var heightInput: EditText
    private lateinit var densityInput: EditText
    private lateinit var logView: TextView

    private val diagnosticLog = StringBuilder()
    private val launchers = mutableListOf<LauncherOption>()
    private var selectedLauncher: LauncherOption? = null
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

    private data class LauncherOption(
        val label: String,
        val packageName: String,
        val component: String,
        val secondaryHome: Boolean
    )

    private val accessibilityHostCallback = object : DisplayAccessibilityService.HostCallback {
        override fun onSurfaceChanged(surface: Surface, control: SurfaceControl, width: Int, height: Int) {
            mirrorHostSurface = surface
            mirrorHostControl = control
            mirrorHostWidth = width
            mirrorHostHeight = height
            updateTouchTransform()
            appendDiagnostic("Fullscreen mirror host ready: " + width + "x" + height)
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
            appendDiagnostic("Mirror host surface unavailable")
        }

        override fun onTouch(event: MotionEvent) {
            forwardTouch(event, mirrorHostWidth, mirrorHostHeight)
        }

        override fun onStopRequested() {
            stopDisplay()
        }
    }

    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, DisplayUserService::class.java.name))
            .processNameSuffix("display")
            .debuggable(BuildConfig.DEBUG)
            .version(3)
            .daemon(false)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            remote = IDisplayService.Stub.asInterface(binder)
            binding = false
            setStatus("Shizuku terhubung. Siap membuat workspace.")
            if (pendingStart) showAccessibilityMirrorHost()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            binding = false
            displayId = -1
            mirrorAttached = false
            setStatus("UserService terputus. Periksa Shizuku.")
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) bindDisplayService()
            else {
                pendingStart = false
                setStatus("Izin Shizuku ditolak.")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(11, 16, 22)
        window.navigationBarColor = Color.rgb(11, 16, 22)
        window.decorView.systemUiVisibility = 0
        Shizuku.addRequestPermissionResultListener(permissionListener)
        buildUi()
        discoverLaunchers()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(11, 16, 22))
            setPadding(dp(18), dp(14), dp(18), dp(12))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(14))
        }
        header.addView(TextView(this).apply {
            text = "DISPLAY VIRTUAL"
            textSize = 25f
            letterSpacing = 0.035f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        })
        header.addView(TextView(this).apply {
            text = "VIRTUAL WORKSPACE  •  SHIZUKU"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(0xFFB8C6D2.toInt())
        })
        root.addView(header)

        val connectRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        connectRow.addView(glassButton("CONNECT SHIZUKU") { connectShizuku() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        connectRow.addView(glassButton("ACCESSIBILITY") { openAccessibilitySettings() },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(connectRow)

        val configCard = glassCard()
        configCard.addView(sectionTitle("DISPLAY CONFIGURATION"))
        val configRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        widthInput = numberField("720", "WIDTH")
        heightInput = numberField("1551", "HEIGHT")
        densityInput = numberField("240", "DPI")
        configRow.addView(widthInput, fieldParams())
        configRow.addView(heightInput, fieldParams())
        configRow.addView(densityInput, fieldParams())
        configCard.addView(configRow)
        root.addView(configCard, cardParams())

        val launcherCard = glassCard()
        val launcherHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        launcherHeader.addView(sectionTitle("CHOOSE WORKSPACE LAUNCHER"),
            LinearLayout.LayoutParams(0, dp(32), 1f))
        launcherHeader.addView(textAction("REFRESH") { discoverLaunchers() })
        launcherCard.addView(launcherHeader)
        launcherCard.addView(TextView(this).apply {
            text = "Daftar berasal dari aktivitas yang cocok dengan MAIN + SECONDARY_HOME, termasuk Infinity-X jika didukung."
            textSize = 11f
            setTextColor(0xFFB5C2CC.toInt())
            setPadding(0, 0, 0, dp(8))
        })
        launcherList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        launcherCard.addView(launcherList)
        root.addView(launcherCard, cardParams())

        createButton = glassButton("CREATE VIRTUAL WORKSPACE") { startDisplayFlow() }
        createButton.isEnabled = false
        root.addView(createButton, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(2)
            bottomMargin = dp(8)
        })

        statusView = TextView(this).apply {
            text = "Status: pilih launcher, lalu hubungkan Shizuku."
            textSize = 12f
            setTextColor(0xFF9ADBD3.toInt())
            setPadding(dp(4), dp(6), dp(4), dp(8))
        }
        root.addView(statusView)

        val logCard = glassCard()
        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        logHeader.addView(sectionTitle("DIAGNOSTIC LOG"),
            LinearLayout.LayoutParams(0, dp(34), 1f))
        logHeader.addView(textAction("COPY") { copyDiagnosticLog() })
        logHeader.addView(textAction("CLEAR") { clearDiagnosticLog() })
        logCard.addView(logHeader)
        val logScroll = ScrollView(this).apply {
            isFillViewport = false
            background = roundedBackground(0x99060A10.toInt(), 0x33FFFFFF, 14)
        }
        logView = TextView(this).apply {
            text = "Belum ada log."
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFB7D5D0.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        logScroll.addView(logView)
        logCard.addView(logScroll, LinearLayout.LayoutParams(-1, dp(116)))
        root.addView(logCard, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(2)
        })

        setContentView(root)
        appendDiagnostic("Display Virtual workspace selector ready | Android API " +
            android.os.Build.VERSION.SDK_INT + " | " + android.os.Build.MODEL)
    }

    private fun discoverLaunchers() {
        val found = LinkedHashMap<String, LauncherOption>()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME)

        val results: List<ResolveInfo> = try {
            // Do not use MATCH_DEFAULT_ONLY: SECONDARY_HOME filters are not
            // required to declare CATEGORY_DEFAULT.
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, 0)
            }
        } catch (error: Throwable) {
            appendDiagnostic("SECONDARY_HOME query failed: " + error.javaClass.simpleName +
                ": " + error.message)
            emptyList()
        }

        for (resolve in results) {
            val info = resolve.activityInfo ?: continue
            val pkg = info.packageName ?: continue
            val activityName = info.name ?: continue
            val component = ComponentName(pkg, activityName).flattenToString()

            // queryIntentActivities() already matched the requested MAIN +
            // SECONDARY_HOME intent. On some Android builds ResolveInfo.filter
            // is null or incomplete even for valid matches, so do not reject
            // resolver results by re-checking that optional field.
            val appLabel = try { info.applicationInfo.loadLabel(packageManager).toString() }
                catch (_: Throwable) { pkg }
            val activityLabel = try { resolve.loadLabel(packageManager).toString() }
                catch (_: Throwable) { appLabel }

            // Do not exclude Infinity-X or any launcher by branding/package name.
            // Eligibility is determined only by the actual SECONDARY_HOME filter.
            val displayLabel = if (activityLabel.isNotBlank() &&
                !activityLabel.equals(appLabel, true)) activityLabel else appLabel
            found[component] = LauncherOption(displayLabel, pkg, component, true)
            appendDiagnostic("Accepted SECONDARY_HOME: " + component +
                " | appLabel=" + appLabel + " | activityLabel=" + activityLabel)
        }

        launchers.clear()
        launchers.addAll(found.values.sortedBy { it.label.lowercase(Locale.ROOT) })
        selectedLauncher = launchers.firstOrNull {
            it.component == selectedLauncher?.component
        }
        renderLauncherList()
        appendDiagnostic("SECONDARY_HOME scan complete: " + launchers.size +
            " eligible launcher(s) from " + results.size + " resolved activity(ies)")
        updateCreateButton()
        if (launchers.isEmpty()) {
            setStatus("Tidak ditemukan aktivitas yang cocok dengan SECONDARY_HOME.")
        } else {
            setStatus(launchers.size.toString() +
                " launcher SECONDARY_HOME valid ditemukan. Pilih satu untuk workspace.")
        }
    }

    private fun renderLauncherList() {
        launcherList.removeAllViews()
        if (launchers.isEmpty()) {
            launcherList.addView(TextView(this).apply {
                text = "Android tidak mengembalikan launcher untuk SECONDARY_HOME. Periksa dukungan secondary display pada launcher."
                textSize = 12f
                setTextColor(0xFFFFC4A8.toInt())
                setPadding(dp(4), dp(10), dp(4), dp(10))
            })
            return
        }
        launchers.forEach { option ->
            val selected = option.component == selectedLauncher?.component
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = roundedBackground(
                    if (selected) 0x443EC8B8 else 0x1FFFFFFF,
                    if (selected) 0xAA7FE5D7.toInt() else 0x33FFFFFF,
                    16
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedLauncher = option
                    renderLauncherList()
                    updateCreateButton()
                    appendDiagnostic("Selected launcher: " + option.component)
                }
            }
            val mark = TextView(this).apply {
                text = if (selected) "●" else "○"
                textSize = 19f
                setTextColor(if (selected) 0xFF8FE7D8.toInt() else 0xFFB7C2CC.toInt())
                gravity = Gravity.CENTER
            }
            row.addView(mark, LinearLayout.LayoutParams(dp(30), dp(38)))
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(TextView(this).apply {
                text = option.label
                textSize = 14f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            })
            details.addView(TextView(this).apply {
                text = "SECONDARY HOME  •  " + option.packageName
                textSize = 9f
                setTextColor(0xFFB4C2CC.toInt())
            })
            row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            launcherList.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(7)
            })
        }
    }

    private fun updateCreateButton() {
        val ready = selectedLauncher != null
        createButton.isEnabled = ready
        createButton.alpha = if (ready) 1f else 0.42f
        if (::statusView.isInitialized && ready) {
            statusView.text = "Status: launcher dipilih — " + selectedLauncher!!.label
        }
    }

    private fun glassCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = roundedBackground(0x1FFFFFFF, 0x44FFFFFF, 22)
        elevation = dp(2).toFloat()
    }

    private fun roundedBackground(fill: Int, stroke: Int, radius: Int) =
        GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1), stroke)
            cornerRadius = dp(radius).toFloat()
        }

    private fun sectionTitle(label: String) = TextView(this).apply {
        text = label
        textSize = 10f
        letterSpacing = 0.09f
        setTextColor(0xFFB9C8D2.toInt())
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun glassButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 11f
        letterSpacing = 0.025f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = roundedBackground(0x4439BFB1, 0x997FE7DB.toInt(), 18)
        stateListAnimator = null
        setOnClickListener { action() }
    }

    private fun textAction(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 10f
        setTextColor(0xFF9BE2D8.toInt())
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener { action() }
    }

    private fun numberField(value: String, hint: String) = EditText(this).apply {
        setText(value)
        this.hint = hint
        textSize = 13f
        setTextColor(Color.WHITE)
        setHintTextColor(0xFF8D9AA5.toInt())
        inputType = InputType.TYPE_CLASS_NUMBER
        setSingleLine(true)
        setPadding(dp(8), 0, dp(8), 0)
        background = roundedBackground(0x33000000, 0x44FFFFFF, 12)
    }

    private fun fieldParams() = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
        marginEnd = dp(6)
    }

    private fun cardParams() = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = dp(10)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun setStatus(message: String) {
        if (::statusView.isInitialized) statusView.text = "Status: " + message
        appendDiagnostic(message)
    }

    private fun appendDiagnostic(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        diagnosticLog.append("[").append(stamp).append("] ").append(message).append('\n')
        if (diagnosticLog.length > 24000) diagnosticLog.delete(0, diagnosticLog.length - 18000)
        if (::logView.isInitialized) logView.text = diagnosticLog.toString()
    }

    private fun copyDiagnosticLog() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(
            "Display Virtual diagnostics",
            if (diagnosticLog.isEmpty()) "No diagnostic logs" else diagnosticLog.toString()
        ))
        Toast.makeText(this, "Log diagnostik disalin", Toast.LENGTH_SHORT).show()
    }

    private fun clearDiagnosticLog() {
        diagnosticLog.setLength(0)
        if (::logView.isInitialized) logView.text = "Log dihapus."
        Toast.makeText(this, "Log diagnostik dihapus", Toast.LENGTH_SHORT).show()
    }

    private fun startDisplayFlow() {
        val launcher = selectedLauncher
        if (launcher == null) {
            setStatus("Pilih launcher sebelum membuat Virtual Display.")
            return
        }
        if (!DisplayAccessibilityService.isConnected()) {
            pendingStart = false
            setStatus("Aktifkan Accessibility Display Virtual terlebih dahulu.")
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
            setStatus("Gagal membuka fullscreen mirror. Periksa izin Accessibility.")
            return
        }
        setStatus("Membuka mirror host; menunggu Surface...")
        if (mirrorHostSurface?.isValid == true && mirrorHostControl != null) createVirtualDisplay()
    }

    private fun connectShizuku() {
        if (!Shizuku.pingBinder()) {
            setStatus("Shizuku belum aktif. Jalankan Shizuku terlebih dahulu.")
            Toast.makeText(this, "Shizuku belum aktif", Toast.LENGTH_SHORT).show()
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            setStatus("Meminta izin Shizuku...")
            Shizuku.requestPermission(REQUEST_CODE)
            return
        }
        bindDisplayService()
    }

    private fun bindDisplayService() {
        if (remote != null || binding) {
            if (remote != null && pendingStart) showAccessibilityMirrorHost()
            return
        }
        try {
            binding = true
            Shizuku.bindUserService(serviceArgs, serviceConnection)
            setStatus("Menghubungkan Shizuku UserService...")
        } catch (error: Throwable) {
            binding = false
            pendingStart = false
            setStatus("Gagal bind UserService: " + error.message)
        }
    }

    private fun readConfig(): IntArray {
        fun parse(field: EditText, fallback: Int): Int =
            field.text.toString().toIntOrNull()?.coerceIn(320, 4096) ?: fallback
        return intArrayOf(parse(widthInput, 720), parse(heightInput, 1551),
            (densityInput.text.toString().toIntOrNull() ?: 240).coerceIn(120, 640))
    }

    private fun createVirtualDisplay() {
        val service = remote ?: run {
            setStatus("UserService belum terhubung.")
            return
        }
        val launcher = selectedLauncher ?: run {
            setStatus("Launcher belum dipilih.")
            return
        }
        if (mirrorAttached || mirrorAttachInProgress) return
        mirrorAttachInProgress = true
        val surface = mirrorHostSurface
        val control = mirrorHostControl
        if (surface == null || !surface.isValid || control == null ||
            mirrorHostWidth <= 0 || mirrorHostHeight <= 0) {
            mirrorAttachInProgress = false
            setStatus("Fullscreen mirror Surface belum siap.")
            return
        }
        try {
            val config = readConfig()
            displayId = service.createDisplay(
                surface, control, config[0], config[1], config[2],
                mirrorHostWidth, mirrorHostHeight, launcher.component
            )
            if (displayId >= 0) {
                mirrorAttached = true
                pendingStart = false
                appendDiagnostic("Workspace created: displayId=" + displayId +
                    " launcher=" + launcher.component)
                setStatus("Workspace aktif pada display " + displayId +
                    " menggunakan " + launcher.label)
                Toast.makeText(this, "Virtual workspace berhasil dibuat", Toast.LENGTH_SHORT).show()
            } else {
                mirrorAttached = false
                setStatus(service.status)
            }
        } catch (error: Throwable) {
            mirrorAttached = false
            setStatus("Create workspace gagal: " + error.message)
        } finally {
            mirrorAttachInProgress = false
        }
    }

    private fun openAccessibilitySettings() {
        appendDiagnostic("Opening Android Accessibility settings")
        try {
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (error: Throwable) {
            setStatus("Tidak bisa membuka Accessibility settings: " + error.message)
        }
    }

    private fun stopDisplay() {
        try {
            pendingStart = false
            remote?.releaseDisplay()
            // Keep the service's real display ID when cleanup is incomplete;
            // this allows STOP to be retried instead of hiding a leaked display.
            displayId = try { remote?.getDisplayId() ?: -1 } catch (_: Throwable) { -1 }
            mirrorAttached = false
            mirrorAttachInProgress = false
            DisplayAccessibilityService.hideMirrorHost()
            mirrorHostSurface = null
            mirrorHostControl = null
            mirrorHostWidth = 0
            mirrorHostHeight = 0
            touchTransformReady = false

            val cleanupStatus = try { remote?.status.orEmpty() } catch (_: Throwable) { "" }
            if (displayId >= 0 || cleanupStatus.contains("STOP cleanup incomplete") ||
                cleanupStatus.contains("STOP incomplete")) {
                setStatus(cleanupStatus.ifBlank { "STOP belum tuntas; display masih aktif. Tekan STOP lagi." })
            } else {
                setStatus("Virtual Display dihentikan; konfigurasi simulated display dipulihkan.")
            }

            // Bring Display Virtual back to the foreground after Android removes
            // the secondary display, avoiding a return to the last app in that task.
            startActivity(Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            ))
        } catch (error: Throwable) {
            setStatus("Stop gagal: " + error.message)
        }
    }

    private fun updateTouchTransform() {
        val config = readConfig()
        val hostW = mirrorHostWidth
        val hostH = mirrorHostHeight
        if (hostW <= 0 || hostH <= 0) {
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

    private fun forwardTouch(event: MotionEvent, sourceWidth: Int, sourceHeight: Int) {
        val service = remote ?: return
        if (displayId < 0 || sourceWidth <= 0 || sourceHeight <= 0) return
        if (!touchTransformReady) updateTouchTransform()
        if (!touchTransformReady) return
        val transformed = MotionEvent.obtain(event)
        try {
            transformed.transform(touchTransform)
            service.injectTouch(transformed)
        } catch (error: Throwable) {
            appendDiagnostic("Touch forwarding failed: " + error.message)
        } finally {
            transformed.recycle()
        }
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
        } catch (_: Throwable) {}
        remote = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_CODE = 7301
    }
}