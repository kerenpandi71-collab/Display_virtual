package com.kerenpandi.displayvirtual

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

data class AppInfo(val label: String, val packageName: String, val icon: Drawable?)

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var grid: GridView
    private lateinit var adapter: AppsAdapter
    private var apps: List<AppInfo> = emptyList()

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_SHIZUKU) {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    runEnableCommands()
                } else {
                    toast("Izin Shizuku ditolak. Beri izin lalu tap Aktifkan lagi.")
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status = findViewById(R.id.status)
        grid = findViewById(R.id.apps)
        adapter = AppsAdapter()
        grid.adapter = adapter
        grid.onItemClickListener =
            AdapterView.OnItemClickListener { _, _, position, _ -> launchApp(apps[position]) }

        findViewById<Button>(R.id.btn_enable).setOnClickListener { enableFreeformViaShizuku() }
        findViewById<Button>(R.id.btn_touchpad).setOnClickListener { toggleTouchpad() }
        findViewById<Button>(R.id.btn_monitor).setOnClickListener {
            startActivity(Intent(this, MonitorActivity::class.java))
        }
        findViewById<Button>(R.id.btn_keyboard).setOnClickListener {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showInputMethodPicker()
        }
        findViewById<Button>(R.id.btn_guide).setOnClickListener {
            startActivity(Intent(this, GuideActivity::class.java))
        }
        findViewById<Button>(R.id.btn_settings).setOnClickListener {
            launchPackage("com.android.settings")
        }
        findViewById<Button>(R.id.btn_log).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }
        findViewById<Button>(R.id.btn_refresh).setOnClickListener { refresh() }

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        apps = loadApps()
        adapter.notifyDataSetChanged()

        val freeform = packageManager.hasSystemFeature(FEATURE_FREEFORM)
        val freeformStatus = if (freeform) "AKTIF" else "NONAKTIF (tap Aktifkan)"
        val touchpadStatus = if (TouchpadOverlayService.isRunning) "ON" else "OFF"
        val a11yStatus = if (TouchpadAccessibility.instance != null) "OK" else "nonaktif"
        status.text =
            "Freeform: $freeformStatus | Touchpad: $touchpadStatus | Klik/scroll: $a11yStatus"
    }

    private fun toggleTouchpad() {
        when {
            TouchpadOverlayService.isRunning ->
                stopService(Intent(this, TouchpadOverlayService::class.java))
            !Settings.canDrawOverlays(this) -> {
                toast("Izinkan 'Tampilkan di atas aplikasi lain' lalu tap Touchpad lagi.")
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            TouchpadAccessibility.instance == null -> {
                toast("Aktifkan dulu aksesibilitas 'Display Virtual Touchpad' (lihat Panduan).")
                startActivity(Intent(this, GuideActivity::class.java))
            }
            else -> startService(Intent(this, TouchpadOverlayService::class.java))
        }
        refresh()
    }

    private fun loadApps(): List<AppInfo> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun launchApp(app: AppInfo) = launchPackage(app.packageName)

    private fun launchPackage(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = freeformOptions()
        try {
            startActivity(intent, options)
        } catch (e: Exception) {
            startActivity(intent)
        }
    }

    private fun freeformOptions(): Bundle? {
        return try {
            val options = ActivityOptions.makeBasic()
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(options, WINDOWING_MODE_FREEFORM)
            options.toBundle()
        } catch (e: Exception) {
            null
        }
    }

    private fun enableFreeformViaShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                toast("Shizuku tidak berjalan. Install Shizuku, Start via Wireless debugging, lalu coba lagi.")
                startActivity(Intent(this, GuideActivity::class.java))
                return
            }
            if (Shizuku.isPreV11()) {
                toast("Versi Shizuku terlalu lama. Update aplikasi Shizuku dulu.")
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                runEnableCommands()
            } else {
                Shizuku.requestPermission(REQUEST_SHIZUKU)
            }
        } catch (e: RemoteException) {
            toast("Gagal menghubungi Shizuku: ${e.message}")
        }
    }

    private fun runEnableCommands() {
        Thread {
            try {
                val command =
                    "settings put global force_desktop_mode_on_external_displays 1" +
                        " && settings put global force_freeform_window_management 1" +
                        " && settings put global enable_freeform_support 1" +
                        " && settings put global force_resizable_activities 1"
                DiagLog.log("Enable", "terapkan pengaturan freeform via Shizuku")
                shizukuShell(command)
                runOnUiThread { askReboot() }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal: ${e.message}") }
            }
        }.start()
    }

    private fun shizukuShell(command: String) {
        val binder = Shizuku.getBinder()
            ?: throw IllegalStateException("Shizuku binder tidak tersedia")
        val service = IShizukuService.Stub.asInterface(binder)
        val remote = service.newProcess(arrayOf("sh", "-c", command), null, null)
        val output = ParcelFileDescriptor.AutoCloseInputStream(remote.inputStream)
            .bufferedReader().readText().trim()
        val error = ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream)
            .bufferedReader().readText().trim()
        val exitCode = remote.waitFor()
        if (exitCode != 0) {
            throw IllegalStateException(
                error.ifEmpty { output }.ifEmpty { "exit code $exitCode" }
            )
        }
    }

    private fun askReboot() {
        AlertDialog.Builder(this)
            .setTitle("Berhasil")
            .setMessage("Freeform diaktifkan. Restart HP sekarang agar berlaku?")
            .setPositiveButton("Restart") { _, _ ->
                Thread {
                    try {
                        shizukuShell("svc power reboot")
                    } catch (ignored: Exception) {
                    }
                }.start()
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private inner class AppsAdapter : BaseAdapter() {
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
        private const val FEATURE_FREEFORM = "android.software.freeform_window_management"
        private const val WINDOWING_MODE_FREEFORM = 5
        private const val REQUEST_SHIZUKU = 1
    }
}
