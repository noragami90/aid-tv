package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

/**
 * Плеер IPTV: прямой эфир во весь экран. Вверх/вниз и кнопки каналов на пульте — соседний канал,
 * OK — плашка с названием и программой. Касание по экрану — плашка с кнопками.
 */
class TvActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private var list: List<TvChannel> = emptyList()
    private var index by mutableIntStateOf(0)
    private var overlay by mutableStateOf(true)
    private var shownAt by mutableStateOf(0L)
    private var error by mutableStateOf("")
    private var keep: kotlinx.coroutines.Job? = null

    private fun hideBars() = WindowInsetsControllerCompat(window, window.decorView).run {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        Iptv.init(this)
        list = Pending.channels
        if (list.isEmpty()) { finish(); return }
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = if (e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
                "Канал сейчас не показывает — у провайдера нет потока. Переключите на соседний."
                else "Канал не отвечает — проверьте интернет или переключите на соседний."; show() }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) error = "" }
        })
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Surf, primary = Accent, onSurface = Ink)) {
                Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
                    detectTapGestures(onTap = { if (overlay) overlay = false else show() })
                }) {
                    AndroidView({ c ->
                        PlayerView(c).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            player = this@TvActivity.player
                            keepScreenOn = true
                        }
                    }, Modifier.fillMaxSize())
                    LaunchedEffect(shownAt) { if (overlay) { delay(6_000); overlay = false } }
                    AnimatedVisibility(overlay, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
                        Info()
                    }
                }
            }
        }
        hideBars()
        tune(intent.getIntExtra("index", 0).coerceIn(0, list.size - 1))
    }

    @androidx.compose.runtime.Composable
    private fun Info() {
        val ch = list[index]
        val now by rememberClock()
        val epg by Iptv.epg.collectAsState()
        val cur = remember2(epg, now, index) { Iptv.now(ch, now) }
        val nxt = remember2(epg, now, index) { Iptv.next(ch, now) }
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .9f))))
                .padding(start = 48.dp, end = 48.dp, top = 60.dp, bottom = 30.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvLogo(ch, 44)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("${index + 1}  ·  ${ch.group}", color = Accent, fontSize = 11.sp)
                    Text(ch.name, color = Ink, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("▲  Пред.") { tune(index - 1) }
                    SmallButton("▼  След.") { tune(index + 1) }
                }
            }
            if (error.isNotBlank()) Text(error, color = Accent, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            if (cur != null) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${hhmm(cur.start)} – ${hhmm(cur.stop)}", color = Mute, fontSize = 13.sp)
                    Spacer(Modifier.width(12.dp))
                    Text(cur.title, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.padding(top = 8.dp).width(360.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .25f))) {
                    Box(Modifier.fillMaxWidth(cur.progress(now)).height(3.dp).background(Accent))
                }
                if (cur.desc.isNotBlank()) Text(cur.desc, color = Mute, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth(.7f))
            } else Text("Программы передач для этого канала нет", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            if (nxt != null) Text("Далее  ${hhmm(nxt.start)}  ${nxt.title}", color = Mute, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        }
    }

    private fun show() { overlay = true; shownAt = System.currentTimeMillis() }

    private fun tune(i: Int) {
        index = (i + list.size) % list.size
        val ch = list[index]
        error = ""
        keep?.cancel()
        keep = lifecycleScope.launch { delay(10_000); Iptv.remember(ch) }  // в «недавние» — если смотрели, а не пролистали
        player.setMediaItem(
            MediaItem.Builder().setUri(ch.url)
                .setMimeType(MimeTypes.APPLICATION_M3U8.takeIf { ch.url.contains(".m3u8") })
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(8_000).build())
                .build()
        )
        player.prepare()
        player.playWhenReady = true
        show()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) when (e.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { tune(index - 1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { tune(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_UP -> if (!overlay) { tune(index - 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!overlay) { tune(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO ->
                if (!overlay) { show(); return true }
            KeyEvent.KEYCODE_BACK -> if (overlay) { overlay = false; return true }
        }
        if (overlay) shownAt = System.currentTimeMillis()  // пока жмут кнопки — плашку не прячем
        return super.dispatchKeyEvent(e)
    }

    override fun onStop() {
        super.onStop()
        if (::player.isInitialized) player.pause()
    }

    override fun onStart() {
        super.onStart()
        if (::player.isInitialized) { player.prepare(); player.play() }
    }

    override fun onDestroy() {
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    object Pending { var channels: List<TvChannel> = emptyList() }

    companion object {
        fun play(context: Context, channels: List<TvChannel>, index: Int) {
            Pending.channels = channels
            context.startActivity(Intent(context, TvActivity::class.java).putExtra("index", index.coerceAtLeast(0)))
        }
    }
}

@androidx.compose.runtime.Composable
private fun <T> remember2(a: Any?, b: Any?, c: Any?, calc: () -> T): T = androidx.compose.runtime.remember(a, b, c) { calc() }

@androidx.compose.runtime.Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Tile(onClick, radius = 8) {
        Text(text, color = Ink, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
    }
}
