package com.kerenpandi.displayvirtual

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

class MonitorActivity : Activity(), SurfaceHolder.Callback {

    private lateinit var surfaceView: SurfaceView
    private lateinit var drawer: GridView
    private var virtualDisplay: VirtualDisplay? = null
    private var displayId = -1
    private var usingTrustedDisplay = false
    private var createdViaService = false
    private var shellService: IShellService? = null
    private var connecting = false
    private var lastSurface: android.view.Surface? = null
    private var creating = false
    private var displayWidth = 0
    private var displayHeight = 0
    private var apps: List<AppInfo> = emptyList()
    private val shellExecutor = Executors.newSingleThreadExecutor()
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var moved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor)

        surfaceView = findViewById(R.id.monitor_surface)
        surfaceView.holder.addCallback(this)
        surfaceView.setOnTouchListener { _, event -> handleTouch(event) }

        drawer = findViewById(R.id.drawer)
        drawer.adapter = DrawerAdapter()
        drawer.onItemClickListener =
            AdapterView.OnItemClickListener { _, _, position, _ -> launchOnMonitor(apps[position]) }

        findViewById<Button>(R.id.btn_desktop).setOnClickListener { launchDesktop() }
        findViewById<Button>(R.id.btn_system).setOnClickListener { launchSecondaryHome() }
        findViewById<Button>(R.id.btn_apps).setOnClickListener {
            loadApps()
            drawer.visibility = if (drawer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.btn_close).setOnClickListener { finish() }

        if (shizukuBinderAlive() && !shizukuGranted()) {
            try {
                Shizuku.requestPermission(REQUEST_SHIZUKU)
            } catch (ignored: Exception) {
            }
        }
        bindShellService()
        logSecondaryHomeSupport()
    }

    private fun logSecondaryHomeSupport() {
        val handlers = try {
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME),
                0
            )
        } catch (e: Exception) {
            DiagLog.logError("Launcher", "query SECONDARY_HOME gagal", e)
            emptyList()
        }
        if (handlers.isEmpty()) {
            DiagLog.log(
                "Launcher",
                "tidak ada launcher sistem dengan SECONDARY_HOME; DESKTOP memakai launcher app"
            )
        } else {
            handlers.forEach {
                DiagLog.log(
                    "Launcher",
                    "SECONDARY_HOME tersedia: ${it.activityInfo.packageName}/${it.activityInfo.name}"
                )
            }
        }
    }

    private fun findSecondaryHomeComponent(): String? {
        return try {
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME),
                0
            ).firstOrNull()?.let {
                ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString()
            }
        } catch (ignored: Exception) {
            null
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            connecting = false
            shellService = binder?.let { IShellService.Stub.asInterface(it) }
            ensureDisplay()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
        }
    }

    private fun userServiceArgs() = Shizuku.UserServiceArgs(
        ComponentName(this, ShellUserService::class.java)
    )
        .processNameSuffix("shell")
        .version(1)

    private fun bindShellService() {
        if (shellService != null || connecting || !shizukuBinderAlive() || !shizukuGranted()) return
        connecting = true
        try {
            Shizuku.bindUserService(userServiceArgs(), serviceConnection)
        } catch (e: Exception) {
            connecting = false
        }
    }

    private fun ensureDisplay() {
        if (displayId != -1 || creating) return
        val surface = lastSurface ?: return
        val service = shellService
        if (service != null) {
            creating = true
            val width = displayWidth
            val height = displayHeight
            shellExecutor.execute {
                var result = "ERR:layanan shell tidak merespons"
                try {
                    result = service.createTrustedDisplay(
                        "dex-monitor",
                        width,
                        height,
                        resources.displayMetrics.densityDpi,
                        surface
                    )
                } catch (e: Exception) {
                    result = "ERR:${e.message ?: e.javaClass.simpleName}"
                }
                val report = result
                DiagLog.log("Monitor", "createTrustedDisplay ${width}x$height -> $report")
                runOnUiThread {
                    creating = false
                    if (displayId == -1 && lastSurface === surface) {
                        if (report.startsWith("OK:")) {
                            val head = report.substringBefore(";").split(":")
                            displayId = head.getOrNull(1)?.toIntOrNull() ?: -1
                            createdViaService = displayId != -1
                            val flagText = head.getOrNull(2)?.lowercase().orEmpty()
                            val flagValue = flagText.removePrefix("0x").toIntOrNull(16) ?: 0
                            usingTrustedDisplay = displayId != -1 && (flagValue and 0x400) != 0
                            if (!usingTrustedDisplay) {
                                toast(
                                    "Monitor dibuat tanpa flag trusted ($flagText): " +
                                        "app dibuka via Shizuku"
                                )
                            }
                            setupFreeformOnDisplay(displayId)
                        } else {
                            toast("Gagal membuat monitor: ${report.removePrefix("ERR:")}")
                            fallbackCreateDisplay(surface)
                        }
                    }
                }
            }
        } else if (!shizukuBinderAlive() || !shizukuGranted()) {
            fallbackCreateDisplay(surface)
        }
    }

    private fun fallbackCreateDisplay(surface: android.view.Surface) {
        if (displayId != -1 || creating) return
        creating = true
        try {
            val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
            val display = dm.createVirtualDisplay(
                "dex-monitor",
                displayWidth,
                displayHeight,
                resources.displayMetrics.densityDpi,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            virtualDisplay = display
            displayId = display.display.displayId
            usingTrustedDisplay = false
            DiagLog.log("Monitor", "fallback display publik id=$displayId (Shizuku tidak aktif)")
            toast("Shizuku tidak aktif: monitor mode terbatas, aplikasi mungkin tidak bisa masuk.")
        } catch (e: Exception) {
            DiagLog.logError("Monitor", "fallback display gagal", e)
            toast("Gagal membuat monitor: ${e.message}")
        }
        creating = false
    }

    private fun releaseDisplay() {
        if (createdViaService && displayId != -1) {
            val service = shellService
            val id = displayId
            if (service != null) {
                shellExecutor.execute {
                    try {
                        service.releaseDisplay(id)
                    } catch (ignored: Exception) {
                    }
                }
            }
        }
        virtualDisplay?.release()
        virtualDisplay = null
        displayId = -1
        usingTrustedDisplay = false
        createdViaService = false
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        releaseDisplay()
        displayWidth = width
        displayHeight = height
        lastSurface = holder.surface
        bindShellService()
        ensureDisplay()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        releaseDisplay()
        lastSurface = null
    }

    override fun onDestroy() {
        releaseDisplay()
        try {
            Shizuku.unbindUserService(userServiceArgs(), serviceConnection, true)
        } catch (ignored: Exception) {
        }
        shellExecutor.shutdownNow()
        try {
            shellExecutor.awaitTermination(1, TimeUnit.SECONDS)
        } catch (ignored: InterruptedException) {
        }
        super.onDestroy()
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        if (displayId == -1 || surfaceView.width == 0) return true
        val scaleX = displayWidth.toFloat() / surfaceView.width
        val scaleY = displayHeight.toFloat() / surfaceView.height
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downTime = System.currentTimeMillis()
                moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (dx * dx + dy * dy > 64f) moved = true
            }
            MotionEvent.ACTION_UP -> {
                val x = (event.x * scaleX).toInt()
                val y = (event.y * scaleY).toInt()
                if (!moved && System.currentTimeMillis() - downTime < 300) {
                    runShell("input --display $displayId tap $x $y", silent = true)
                } else if (moved) {
                    val startX = (downX * scaleX).toInt()
                    val startY = (downY * scaleY).toInt()
                    val duration = (System.currentTimeMillis() - downTime).coerceIn(100, 1000)
                    runShell(
                        "input --display $displayId swipe $startX $startY $x $y $duration",
                        silent = true
                    )
                }
            }
        }
        return true
    }

    private fun setupFreeformOnDisplay(displayId: Int) {
        if (displayId == -1) return
        val commands = listOf(
            "cmd window set-display-windowing-mode -d $displayId 5",
            "wm set-display-windowing-mode -d $displayId 5"
        )
        listOf(0L, 250L, 750L).forEach { delay ->
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (displayId != -1 && usingTrustedDisplay) {
                    runShellChain(commands, "FreeformDisplay-$delay")
                }
            }, delay)
        }
    }

    private fun launchDesktop() {
        if (displayId == -1) {
            toast("Monitor belum siap, coba lagi.")
            return
        }
        val component = "$packageName/${MonitorHomeActivity::class.java.name}"
        DiagLog.log("Monitor", "taruh launcher wallpaper di display $displayId (trusted=$usingTrustedDisplay)")
        if (usingTrustedDisplay) {
            val intent = Intent(this, MonitorHomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            try {
                startActivity(intent, options.toBundle())
                return
            } catch (e: Exception) {
                DiagLog.logError("Monitor", "startActivity launcher gagal, coba shell", e)
            }
        }
        runShell(
            "am start-activity --display $displayId -n $component --activity-clear-task",
            silent = false
        )
    }

    private fun launchSecondaryHome() {
        if (displayId == -1) {
            toast("Monitor belum siap, coba lagi.")
            return
        }
        val secondaryHome = findSecondaryHomeComponent()
        if (secondaryHome == null) {
            toast("Launcher sistem tidak mendukung SECONDARY_HOME.")
            return
        }
        DiagLog.log("Monitor", "pakai launcher sistem SECONDARY_HOME di display $displayId")
        runShell(
            "am start-activity --display $displayId -n $secondaryHome --activity-clear-task",
            silent = false
        )
    }

    private fun launchOnMonitor(app: AppInfo) {
        if (displayId == -1) return
        val intent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (intent == null) {
            DiagLog.log("Monitor", "tidak ada launch intent untuk ${app.packageName}")
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        DiagLog.log("Monitor", "buka ${app.packageName} di display $displayId (trusted=$usingTrustedDisplay)")
        if (usingTrustedDisplay) {
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            try {
                ActivityOptions::class.java.getMethod(
                    "setLaunchWindowingMode",
                    Int::class.javaPrimitiveType
                ).invoke(options, 5)
            } catch (ignored: Throwable) {
            }
            options.launchBounds = android.graphics.Rect(0, 0, displayWidth, displayHeight)
            try {
                startActivity(intent, options.toBundle())
                drawer.visibility = View.GONE
                return
            } catch (e: Exception) {
                DiagLog.logError("Monitor", "startActivity gagal, coba via shell", e)
            }
        }
        val component = intent.component?.flattenToString()
        if (component != null) {
            runShell("am start-activity --display $displayId -n $component", silent = false)
        }
        drawer.visibility = View.GONE
    }

    private fun loadApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = pm.queryIntentActivities(intent, 0)
            .map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
        (drawer.adapter as DrawerAdapter).notifyDataSetChanged()
    }

    private fun shizukuBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    private fun shizukuGranted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    private fun runShell(command: String, silent: Boolean) {
        if (!shizukuBinderAlive()) {
            if (!silent) toast("Shizuku tidak berjalan. Jalankan Shizuku dulu.")
            return
        }
        if (!shizukuGranted()) {
            if (!silent) toast("Beri izin Shizuku dulu (tap Aktifkan di launcher).")
            return
        }
        shellExecutor.execute {
            try {
                val binder = Shizuku.getBinder()
                    ?: throw IllegalStateException("Shizuku binder tidak tersedia")
                val service = IShizukuService.Stub.asInterface(binder)
                val remote = service.newProcess(arrayOf("sh", "-c", command), null, null)
                val error = ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream)
                    .bufferedReader().readText().trim()
                val exitCode = remote.waitFor()
                DiagLog.log("Shell", "'$command' exit=$exitCode err=${error.ifEmpty { "-" }}")
                if (exitCode != 0 && !silent) {
                    runOnUiThread { toast("Gagal: ${error.ifEmpty { "exit code $exitCode" }}") }
                }
            } catch (e: Exception) {
                DiagLog.logError("Shell", "'$command' gagal", e)
                if (!silent) runOnUiThread { toast("Gagal: ${e.message}") }
            }
        }
    }

    private fun runShellChain(commands: List<String>, tag: String) {
        shellExecutor.execute {
            for (command in commands) {
                try {
                    val binder = Shizuku.getBinder() ?: return@execute
                    val service = IShizukuService.Stub.asInterface(binder)
                    val remote = service.newProcess(arrayOf("sh", "-c", command), null, null)
                    val error = ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream)
                        .bufferedReader().readText().trim()
                    val exitCode = remote.waitFor()
                    DiagLog.log(tag, "'$command' exit=$exitCode err=${error.ifEmpty { "-" }}")
                    if (exitCode == 0) return@execute
                } catch (e: Exception) {
                    DiagLog.logError(tag, "'$command' gagal", e)
                }
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private inner class DrawerAdapter : BaseAdapter() {
        override fun getCount(): Int = apps.size
        override fun getItem(position: Int): AppInfo = apps[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_app, parent, false)
            val app = apps[position]
            view.findViewById<ImageView>(R.id.icon).setImageDrawable(app.icon)
            view.findViewById<TextView>(R.id.label).text = app.label
            return view
        }
    }

    companion object {
        private const val REQUEST_SHIZUKU = 2
    }
}
