package com.kerenpandi.displayvirtual

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView

data class AppInfo(val label: String, val packageName: String, val icon: Drawable?)

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var grid: GridView
    private lateinit var adapter: AppsAdapter
    private var apps: List<AppInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status = findViewById(R.id.status)
        grid = findViewById(R.id.apps)
        adapter = AppsAdapter()
        grid.adapter = adapter
        grid.onItemClickListener =
            AdapterView.OnItemClickListener { _, _, position, _ -> launchApp(apps[position]) }

        findViewById<Button>(R.id.btn_guide).setOnClickListener {
            startActivity(Intent(this, GuideActivity::class.java))
        }
        findViewById<Button>(R.id.btn_settings).setOnClickListener {
            launchPackage("com.android.settings")
        }
        findViewById<Button>(R.id.btn_refresh).setOnClickListener { refresh() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        apps = loadApps()
        adapter.notifyDataSetChanged()

        val freeform = packageManager.hasSystemFeature(FEATURE_FREEFORM)
        val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val displayCount = dm.displays.size
        val freeformStatus = if (freeform) "AKTIF" else "NONAKTIF (buka Panduan)"
        status.text = "Freeform: $freeformStatus | Display: $displayCount | Apps: ${apps.size}"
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
    }
}
