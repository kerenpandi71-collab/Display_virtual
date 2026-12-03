package com.kerenpandi.displayvirtual

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class LogActivity : Activity() {

    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private val handler = Handler(Looper.getMainLooper())
    private var lastLength = -1

    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)

        logView = findViewById(R.id.log_text)
        scroll = findViewById(R.id.log_scroll)
        refresh()

        findViewById<Button>(R.id.btn_copy).setOnClickListener { copyLog() }
        findViewById<Button>(R.id.btn_clear).setOnClickListener {
            DiagLog.clear()
            refresh()
        }
        findViewById<Button>(R.id.btn_close).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresher)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresher)
    }

    private fun refresh() {
        val text = DiagLog.dump()
        if (text.length != lastLength) {
            lastLength = text.length
            logView.text = text
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun copyLog() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Display Virtual Log", DiagLog.dump()))
        Toast.makeText(this, "Log disalin ke clipboard", Toast.LENGTH_SHORT).show()
    }
}
