package com.kerenpandi.displayvirtual

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView

class MonitorHomeActivity : Activity() {

    private data class Entry(
        val label: String,
        val packageName: String,
        val icon: android.graphics.drawable.Drawable
    )

    private var entries: List<Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor_home)

        val grid = findViewById<GridView>(R.id.monitor_home_apps)
        grid.adapter = HomeAdapter()
        grid.onItemClickListener =
            AdapterView.OnItemClickListener { _, _, position, _ -> launch(entries[position]) }

        findViewById<Button>(R.id.btn_home_close).setOnClickListener { moveTaskToBack(true) }
        loadApps()
    }

    private fun launch(entry: Entry) {
        val intent = packageManager.getLaunchIntentForPackage(entry.packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val display = display?.displayId ?: return
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(display)
        try {
            ActivityOptions::class.java.getMethod(
                "setLaunchWindowingMode",
                Int::class.javaPrimitiveType
            ).invoke(options, 5)
        } catch (ignored: Throwable) {
        }
        val bounds = Rect(0, 0, displayWidth(), displayHeight())
        options.launchBounds = bounds
        DiagLog.log("HomeMonitor", "buka ${entry.packageName} di display $display")
        try {
            startActivity(intent, options.toBundle())
        } catch (e: Exception) {
            DiagLog.logError("HomeMonitor", "gagal buka ${entry.packageName}", e)
        }
    }

    private fun displayWidth(): Int = display?.mode?.physicalWidth ?: 1280
    private fun displayHeight(): Int = display?.mode?.physicalHeight ?: 720

    private fun loadApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        entries = pm.queryIntentActivities(intent, 0)
            .map { Entry(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
        (gridAdapter() as HomeAdapter).notifyDataSetChanged()
    }

    private fun gridAdapter(): BaseAdapter =
        findViewById<GridView>(R.id.monitor_home_apps).adapter as BaseAdapter

    private inner class HomeAdapter : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): Entry = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_app, parent, false)
            val entry = entries[position]
            view.findViewById<ImageView>(R.id.icon).setImageDrawable(entry.icon)
            view.findViewById<TextView>(R.id.label).text = entry.label
            return view
        }
    }
}
