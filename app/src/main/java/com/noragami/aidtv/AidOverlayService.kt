package com.noragami.aidtv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Аид поверх любого приложения (Netflix, YouTube…): «Слушаю», потом ответ
 * карточкой внизу экрана. Когда открыт сам Аид ТВ — карточку рисует он.
 * Нужно разрешение «поверх других окон» (см. настройки в приложении).
 */
class AidOverlayService : LifecycleService() {
    private var card: View? = null
    private var title: TextView? = null
    private var body: TextView? = null
    private var hideJob: Job? = null
    private var shownTurn = 0L

    override fun onCreate() {
        super.onCreate()
        startForegroundCompat()
        TvRemote.init(this)
        AidEvents.start(Prefs(this).host)
        lifecycleScope.launch {
            combine(AidEvents.state, AidEvents.turn) { s, t -> s to t }.collect { (s, t) -> update(s, t) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        AidEvents.start(Prefs(this).host)
        return START_STICKY
    }

    private fun update(state: String, turn: AidEvents.Turn?) {
        if (MainActivity.visible || !Settings.canDrawOverlays(this)) {
            hide()
            return
        }
        val active = state == "listening" || state == "thinking" || state == "speaking"
        val fresh = turn != null && turn.id != shownTurn && (turn.assistant.isNotBlank() || turn.user.isNotBlank())
        if (!active && !fresh) {
            scheduleHide(6000)
            return
        }
        val head = when (state) {
            "listening" -> "Слушаю…"
            "thinking" -> turn?.user?.takeIf { it.isNotBlank() }?.let { "«$it»" } ?: "Думаю…"
            else -> turn?.user?.takeIf { it.isNotBlank() }?.let { "«$it»" } ?: "Аид"
        }
        val text = if (state == "listening") "" else turn?.assistant.orEmpty()
        show(head, text)
        if (turn != null) shownTurn = turn.id
        if (!active) scheduleHide(9000) else hideJob?.cancel()
    }

    private fun show(head: String, text: String) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (card == null) {
            val dp = { v: Float -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt() }
            title = TextView(this).apply {
                setTextColor(getColor(R.color.accent)); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }
            body = TextView(this).apply {
                setTextColor(getColor(R.color.ink)); textSize = 20f; maxLines = 4; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(6f), 0, 0)
            }
            card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(28f), dp(18f), dp(28f), dp(20f))
                background = GradientDrawable().apply {
                    setColor(0xEE1C1B19.toInt()); cornerRadius = dp(18f).toFloat()
                }
                addView(title); addView(body)
            }
            val lp = WindowManager.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.62).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(48f) }
            try {
                wm.addView(card, lp)
            } catch (e: Exception) {
                card = null
                return
            }
        }
        title?.text = head
        body?.text = text
        body?.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private fun scheduleHide(ms: Long) {
        if (card == null) return
        hideJob?.cancel()
        hideJob = lifecycleScope.launch { delay(ms); hide() }
    }

    private fun hide() {
        hideJob?.cancel()
        val c = card ?: return
        card = null
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(c)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        hide()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Аид", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Аид на связи")
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    companion object {
        private const val CHANNEL = "aid"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, AidOverlayService::class.java))
        }
    }
}
