package com.kerenpandi.displayvirtual

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout

class VirtualKeyboard : InputMethodService() {

    private var shifted = false
    private var symbolMode = false
    private lateinit var container: LinearLayout

    private val letterRows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("⇧", "z", "x", "c", "v", "b", "n", "m", "⌫"),
        listOf("123", ",", " ", ".", "⏎")
    )

    private val symbolRows = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("@", "#", "$", "_", "&", "-", "+", "(", ")"),
        listOf("!", "\"", "'", ";", ":", "/", "?", "*", "⌫"),
        listOf("ABC", ",", " ", ".", "⏎")
    )

    override fun onCreateInputView(): View {
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF0101216.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        rebuild()
        return container
    }

    private fun rebuild() {
        container.removeAllViews()
        (if (symbolMode) symbolRows else letterRows).forEach { row ->
            container.addView(buildRow(row))
        }
    }

    private fun buildRow(keys: List<String>): LinearLayout {
        val row = LinearLayout(this)
        keys.forEach { key ->
            val label = if (shifted && !symbolMode && key.length == 1) key.uppercase() else key
            val button = Button(this).apply {
                text = label
                setBackgroundColor(0xFF2A2F3A.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener { onKey(key) }
            }
            row.addView(
                button,
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
            )
        }
        return row
    }

    private fun onKey(key: String) {
        when (key) {
            "⇧" -> {
                shifted = !shifted
                rebuild()
            }
            "⌫" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            "⏎" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            " " -> currentInputConnection?.commitText(" ", 1)
            "123" -> {
                symbolMode = true
                rebuild()
            }
            "ABC" -> {
                symbolMode = false
                rebuild()
            }
            else -> {
                val text = if (shifted && !symbolMode) key.uppercase() else key
                currentInputConnection?.commitText(text, 1)
                if (shifted) {
                    shifted = false
                    rebuild()
                }
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
