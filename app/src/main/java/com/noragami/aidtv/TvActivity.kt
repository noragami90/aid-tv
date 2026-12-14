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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.focusRequester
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
    private var archive by mutableStateOf<Prog?>(null)   // что смотрим из архива; null — прямой эфир
    private var guide by mutableStateOf(false)            // панель «Программа»
    private var pv: PlayerView? = null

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
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) error = ""
                if (state == Player.STATE_ENDED) archive?.let { a ->
                    val nxt = Iptv.guide(list[index]).firstOrNull { it.start >= a.stop }
                    if (nxt != null && nxt.stop < System.currentTimeMillis()) playArchive(nxt) else tune(index)
                }
            }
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
                            setShowNextButton(false); setShowPreviousButton(false)
                            pv = this
                        }
                    }, Modifier.fillMaxSize())
                    LaunchedEffect(shownAt) { if (overlay) { delay(6_000); overlay = false } }
                    AnimatedVisibility(overlay && !guide, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
                        Info()
                    }
                    AnimatedVisibility(guide, Modifier.align(Alignment.CenterEnd), enter = fadeIn(), exit = fadeOut()) {
                        Guide()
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
        val a = archive
        val cur = a ?: remember2(epg, now, index) { Iptv.now(ch, now) }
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
                    Text(if (a != null) "Архив  ·  ${day(a.start)}" else "${index + 1}  ·  ${ch.group}", color = Accent, fontSize = 11.sp)
                    Text(ch.name, color = Ink, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (archive != null) SmallButton("●  В эфир") { tune(index) }
                    if (ch.archiveDays > 0 || epg[ch.tvgId] != null) SmallButton("Программа") { guide = true }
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
                    Box(Modifier.fillMaxWidth(if (a != null) 1f else cur.progress(now)).height(3.dp).background(Accent))
                }
                if (cur.desc.isNotBlank()) Text(cur.desc, color = Mute, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth(.7f))
            } else Text("Программы передач для этого канала нет", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            if (a == null && nxt != null) Text("Далее  ${hhmm(nxt.start)}  ${nxt.title}", color = Mute, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        }
    }

    private fun show() { overlay = true; shownAt = System.currentTimeMillis() }

    private fun tune(i: Int) {
        index = (i + list.size) % list.size
        val ch = list[index]
        error = ""
        archive = null
        guide = false
        pv?.useController = false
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

    private fun playArchive(p: Prog) {
        val ch = list[index]
        val url = Iptv.archiveUrl(ch, p) ?: return
        error = ""
        archive = p
        guide = false
        pv?.useController = true
        player.setMediaItem(MediaItem.Builder().setUri(url)
            .setMimeType(MimeTypes.APPLICATION_M3U8.takeIf { url.contains(".m3u8") }).build())
        player.prepare()
        player.playWhenReady = true
        show()
    }

    @androidx.compose.runtime.Composable
    private fun Guide() {
        val ch = list[index]
        val now = System.currentTimeMillis()
        val epg by Iptv.epg.collectAsState()
        val progs = remember2(epg, index, archive) { Iptv.guide(ch, now) }
        val curIdx = progs.indexOfFirst { archive?.start == it.start || (archive == null && it.start <= now && now < it.stop) }.coerceAtLeast(0)
        val state = androidx.compose.foundation.lazy.rememberLazyListState((curIdx - 3).coerceAtLeast(0))
        val focus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
        Column(
            Modifier.fillMaxHeight().width(440.dp).background(Color(0xF20F0E0D)).padding(top = 28.dp, start = 20.dp, end = 20.dp),
        ) {
            Text("Программа · ${ch.name}", color = Ink, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (ch.archiveDays > 0) "Прошедшие передачи — из архива, ${ch.archiveDays} дн." else "Архива у этого канала нет",
                color = Mute, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
            if (progs.isEmpty()) Text("Программы передач нет", color = Dim, fontSize = 13.sp)
            androidx.compose.foundation.lazy.LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
                progs.forEachIndexed { i, p ->
                    if (i == 0 || day(progs[i - 1].start) != day(p.start)) item(key = "d${p.start}") {
                        Text(day(p.start), color = Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                    }
                    item(key = p.start) {
                        val live = p.start <= now && now < p.stop
                        val past = p.stop <= now
                        val can = live || (past && ch.archiveDays > 0)
                        val mod = if (i == curIdx) Modifier.focusRequester(focus) else Modifier
                        Tile({ if (live) tune(index) else if (can) playArchive(p) }, mod.fillMaxWidth(), radius = 8) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(hhmm(p.start), color = if (can) Mute else Dim, fontSize = 12.sp, modifier = Modifier.width(48.dp))
                                Text(p.title, color = if (can) Ink else Dim, fontSize = 13.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (live) Text("  ● эфир", color = Accent, fontSize = 11.sp)
                                else if (archive?.start == p.start) Text("  ▶", color = Accent, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (guide) {
            if (e.action == KeyEvent.ACTION_DOWN && (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                guide = false; return true
            }
            return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN && !overlay && e.keyCode == KeyEvent.KEYCODE_GUIDE) { guide = true; return true }
        if (archive != null && !overlay) {
            // в архиве стрелки и OK — перемотка и пауза в панели плеера
            if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_BACK && pv?.isControllerFullyVisible == true) {
                pv?.hideController(); return true
            }
            if (e.keyCode != KeyEvent.KEYCODE_BACK && pv?.dispatchKeyEvent(e) == true) return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && !overlay && archive == null && e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { guide = true; return true }
        if (e.action == KeyEvent.ACTION_DOWN) when (e.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { tune(index - 1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { tune(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_UP -> if (!overlay && archive == null) { tune(index - 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!overlay && archive == null) { tune(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO ->
                if (!overlay) { show(); return true }
            KeyEvent.KEYCODE_BACK -> if (overlay) { overlay = false; return true }
        }
        if (overlay) shownAt = System.currentTimeMillis()  // пока жмут кнопки — плашку не прячем
        return super.dispatchKeyEvent(e)
    }

    override fun onResume() {
        super.onResume()
        if (::player.isInitialized) { OwnPlayer.current = player; OwnPlayer.describe = ::describe }
    }

    /** Что идёт — для Аида: канал, передача по программе, сколько от неё прошло. */
    private fun describe(): String {
        val ch = list.getOrNull(index) ?: return "Телеканал без названия"
        val now = System.currentTimeMillis()
        fun about(p: Prog) = if (p.desc.isBlank()) "" else " Описание из программы: " + p.desc.take(400)
        archive?.let { a ->
            return "Канал «${ch.name}», из архива — «${a.title}» (${hhmm(a.start)}–${hhmm(a.stop)}), " +
                "смотрим ${clock(player.currentPosition)} от начала.${about(a)}"
        }
        val p = Iptv.now(ch, now) ?: return "Канал «${ch.name}», прямой эфир; программы передач для него нет."
        return "Канал «${ch.name}», прямой эфир: «${p.title}» (${hhmm(p.start)}–${hhmm(p.stop)}), " +
            "идёт ${(now - p.start) / 60_000} мин из ${(p.stop - p.start) / 60_000}.${about(p)}"
    }

    override fun onStop() {
        super.onStop()
        if (::player.isInitialized) { player.pause(); if (OwnPlayer.current === player) { OwnPlayer.current = null; OwnPlayer.describe = null } }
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
            context.startActivity(Intent(context, TvActivity::class.java).putExtra("index", index.coerceAtLeast(0))
                .apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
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

private val dayFmt = java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale("ru"))
private fun day(t: Long): String {
    val tz = java.util.TimeZone.getDefault()
    val local = { x: Long -> (x + tz.getOffset(x)) / 86_400_000L }
    val d = (local(t) - local(System.currentTimeMillis())).toInt()
    return when (d) { 0 -> "Сегодня"; -1 -> "Вчера"; 1 -> "Завтра"; else -> dayFmt.format(java.util.Date(t)).replaceFirstChar { it.uppercase() } }
}
