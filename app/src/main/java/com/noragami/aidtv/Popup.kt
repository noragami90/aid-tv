package com.noragami.aidtv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Маленький список выбора поверх плеера — как в Алиса ТВ: тёмная скруглённая плашка,
 * выбранный пункт с галочкой, пункт в фокусе — белый. Вместо системного AlertDialog.
 */
object TvPicker {
    fun show(act: Activity, title: String, items: List<String>, checked: Int, place: Int = Gravity.TOP or Gravity.END, onPick: (Int) -> Unit) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(12), dp(8), dp(8))
            background = GradientDrawable().apply { setColor(0xF2141416.toInt()); cornerRadius = dp(16).toFloat() }
            addView(TextView(act).apply {
                text = title; textSize = 12f; setTextColor(0xFF8E8E94.toInt())
                setPadding(dp(12), 0, dp(12), dp(8))
            })
            addView(ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(list) },
                LinearLayout.LayoutParams(-1, -2))
        }
        var first: View? = null
        items.forEachIndexed { i, label ->
            val name = TextView(act).apply {
                text = label; textSize = 14f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }
            val mark = TextView(act).apply { text = if (i == checked) "✓" else ""; textSize = 14f; setTextColor(Color.WHITE) }
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isFocusable = true; isClickable = true
                val bg = { c: Int -> GradientDrawable().apply { setColor(c); cornerRadius = dp(10).toFloat() } }
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), bg(Color.WHITE))
                    addState(intArrayOf(), bg(Color.TRANSPARENT))
                }
                addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                addView(mark, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
                setOnFocusChangeListener { _, f ->
                    val c = if (f) 0xFF111114.toInt() else Color.WHITE
                    name.setTextColor(c); mark.setTextColor(c)
                }
                setOnClickListener { dlg.dismiss(); onPick(i) }
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
            if (i == checked || first == null) first = row
        }
        dlg.setContentView(panel, ViewGroup.LayoutParams(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT))
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(place)
            attributes = attributes.apply { x = dp(24); y = dp(56); dimAmount = .25f }
        }
        dlg.show()
        // окно списка не должно вытаскивать строку состояния (на планшете), плеер — во весь экран
        dlg.window?.let { w -> androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
        first?.requestFocus()
    }
}
