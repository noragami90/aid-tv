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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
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
 * Плеер IPTV: прямой эфир во весь экран. Кнопки каналов на пульте — соседний канал.
 * Колесо пульта: вправо — программа передач, влево — список каналов, вверх/вниз и OK — плашка внизу.
 * Поток завис или оборвался — пишем, что случилось, и сами переподключаемся (через 2 с, дальше каждые 10 с).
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
    private var guide by mutableStateOf(false)            // панель «Программа» (справа)
    private var channels by mutableStateOf(false)         // панель «Каналы» (слева)
    private var origin = ""                               // категория, из которой включили канал
    private var panelGroup by mutableStateOf("")          // категория, открытая в панели каналов
    private var catsFocused = false                       // фокус в колонке категорий (а не в каналах)
    private var attempts = 0                              // попыток переподключиться подряд
    private var retry: kotlinx.coroutines.Job? = null
    private var stuckSince = 0L                           // с какого момента картинка не идёт
    private var lastPos = -1L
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
        origin = Pending.group.ifBlank { HERE }
        if (list.isEmpty()) { finish(); return }
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                // отстали от эфира — просто встаём на «сейчас», без ошибки на экране
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { player.seekToDefaultPosition(); player.prepare(); return }
                val why = when {
                    e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "У провайдера нет потока"
                    e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Нет связи с сервером канала"
                    e.errorCode / 1000 == 4 -> "Ошибка декодера"
                    else -> "Ошибка потока"
                } + " (" + e.errorCodeName.removePrefix("ERROR_CODE_") + ")"
                if (archive != null) { error = why; show(); return }
                reconnect(why)
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { error = ""; attempts = 0 }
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
                    AnimatedVisibility(overlay && !guide && !channels, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
                        Info()
                    }
                    AnimatedVisibility(guide, Modifier.align(Alignment.CenterEnd), enter = fadeIn(), exit = fadeOut()) {
                        Guide()
                    }
                    AnimatedVisibility(channels, Modifier.align(Alignment.CenterStart), enter = fadeIn(), exit = fadeOut()) {
                        Channels()
                    }
                    // поток оборвался, а плашка спрятана — коротко сверху, что происходит
                    if (error.isNotBlank() && !overlay) Text(error, color = Ink, fontSize = 13.sp,
                        modifier = Modifier.align(Alignment.TopEnd).padding(28.dp)
                            .background(Color(0xCC0F0E0D), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
        hideBars()
        tune(intent.getIntExtra("index", 0).coerceIn(0, list.size - 1))
        watch()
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
                if (archive != null) SmallButton("●  В эфир") { tune(index) }
                else Text("◀  каналы      программа  ▶", color = Dim, fontSize = 12.sp)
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
        channels = false
        pv?.useController = false
        retry?.cancel(); attempts = 0; stuckSince = 0
        keep?.cancel()
        keep = lifecycleScope.launch { delay(10_000); Iptv.remember(ch) }  // в «недавние» — если смотрели, а не пролистали
        load(ch)
        show()
    }

    /** Поток прервался или завис: пишем почему и перезапускаем канал — сначала через 2 с, дальше каждые 10 с. */
    private fun reconnect(why: String) {
        if (archive != null) return
        retry?.cancel()
        attempts++
        stuckSince = 0
        error = "$why · переподключаюсь" + if (attempts > 1) ", попытка $attempts" else ""
        val i = index
        retry = lifecycleScope.launch {
            delay(if (attempts == 1) 2_000 else 10_000)
            if (index == i && archive == null) load(list[i])
        }
    }

    /** Сторож эфира: картинка не идёт дольше 10 с без всякой ошибки (поток подвис) — переподключаемся. */
    private fun watch() = lifecycleScope.launch {
        while (true) {
            delay(2_000)
            if (archive != null || !player.playWhenReady || retry?.isActive == true) { stuckSince = 0; continue }
            val pos = player.currentPosition
            val moving = player.playbackState == Player.STATE_READY && pos != lastPos
            lastPos = pos
            val now = System.currentTimeMillis()
            when {
                moving -> stuckSince = 0
                stuckSince == 0L -> stuckSince = now
                now - stuckSince > 10_000 -> reconnect(if (player.playbackState == Player.STATE_BUFFERING) "Поток завис" else "Поток остановился")
            }
        }
    }

    private fun load(ch: TvChannel) {
        player.setMediaItem(
            MediaItem.Builder().setUri(ch.url)
                .setMimeType(MimeTypes.APPLICATION_M3U8.takeIf { ch.url.contains(".m3u8") })
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(8_000).build())
                .build()
        )
        player.prepare()
        player.playWhenReady = true
    }

    private fun playArchive(p: Prog) {
        val ch = list[index]
        val url = Iptv.archiveUrl(ch, p) ?: return
        error = ""
        retry?.cancel()
        archive = p
        guide = false
        channels = false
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
            Modifier.fillMaxHeight().width(440.dp).background(PANEL).padding(top = 28.dp, start = 20.dp, end = 20.dp),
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

    /**
     * Каналы поверх эфира (слева): колонка категорий и каналы выбранной — переключиться, не выходя на главную.
     * Наведение на категорию сразу показывает её каналы, «вправо» — к каналам, ещё «вправо» — закрыть.
     */
    @androidx.compose.runtime.Composable
    private fun Channels() {
        val now by rememberClock()
        val epg by Iptv.epg.collectAsState()
        val all by Iptv.channels.collectAsState()
        val groups = androidx.compose.runtime.remember(all) { (if (origin == HERE) listOf(HERE) else emptyList()) + channelGroups(all) }
        val shown = androidx.compose.runtime.remember(all, panelGroup) {
            if (panelGroup == origin) list else channelsIn(this@TvActivity, all, panelGroup)
        }
        val cur = list.getOrNull(index)?.key
        val start = shown.indexOfFirst { it.key == cur }
        val state = androidx.compose.foundation.lazy.rememberLazyListState((start - 3).coerceAtLeast(0))
        LaunchedEffect(panelGroup) { if (state.firstVisibleItemIndex > 0 || start > 3) state.scrollToItem((start - 3).coerceAtLeast(0)) }
        val focus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        val groupFocus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        val firstCh = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var focusedCh by androidx.compose.runtime.remember { mutableIntStateOf(-1) }
        LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() }.onFailure { runCatching { groupFocus.requestFocus() } } }
        Row(Modifier.fillMaxHeight().background(PANEL).padding(top = 28.dp, start = 20.dp, end = 20.dp)) {
            Column(Modifier.width(190.dp).onFocusChanged { catsFocused = it.hasFocus }) {
                Text("Каналы", color = Ink, fontSize = 18.sp)
                Text("категории", color = Mute, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
                    items(groups.size, key = { groups[it] }) { i ->
                        val g = groups[i]
                        val mod = if (g == panelGroup) Modifier.focusRequester(groupFocus) else Modifier
                        Tile({ panelGroup = g }, mod.fillMaxWidth().onFocusChanged { if (it.isFocused || it.hasFocus) panelGroup = g }, radius = 8) {
                            Text(g, color = if (g == panelGroup) Accent else Ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.width(400.dp)) {
                Text(panelGroup, color = Ink, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${shown.size} в списке", color = Mute, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                if (shown.isEmpty()) Text("Здесь пусто", color = Dim, fontSize = 13.sp)
                // «вниз» с последнего канала — по кругу к первому
                androidx.compose.foundation.lazy.LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.onPreviewKeyEvent { e ->
                        val wrap = e.key == androidx.compose.ui.input.key.Key.DirectionDown &&
                            e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && shown.size > 1 && focusedCh == shown.lastIndex
                        if (wrap) scope.launch { state.scrollToItem(0); delay(60); runCatching { firstCh.requestFocus() } }
                        wrap
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
                    items(shown.size, key = { shown[it].key }) { i ->
                        val ch = shown[i]
                        val prog = remember2(epg, now, ch.key) { Iptv.now(ch, now) }
                        val playing = ch.key == cur
                        val mod = (if (playing) Modifier.focusRequester(focus) else Modifier)
                            .then(if (i == 0) Modifier.focusRequester(firstCh) else Modifier)
                            .onFocusChanged { if (it.hasFocus) focusedCh = i }
                        Tile({ if (shown !== list) { list = shown; origin = panelGroup }; tune(i) }, mod.fillMaxWidth(), radius = 8) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}", color = Dim, fontSize = 12.sp, modifier = Modifier.width(34.dp))
                                TvLogo(ch, 28)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(ch.name, color = if (playing) Accent else Ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (prog != null) Text(prog.title, color = Mute, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (guide || channels) {
            // закрыть: «Назад» или стрелка в сторону, откуда панель пришла
            val close = e.keyCode == KeyEvent.KEYCODE_BACK ||
                (guide && e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) || (channels && !catsFocused && e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
            if (close) { if (down) { guide = false; channels = false }; return true }
            return super.dispatchKeyEvent(e)
        }
        if (down && e.keyCode == KeyEvent.KEYCODE_GUIDE) { guide = true; overlay = false; return true }
        // прямой эфир, колесо пульта: вправо — программа, влево — каналы, вверх/вниз — плашка внизу
        if (down && archive == null) when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> { guide = true; overlay = false; return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { panelGroup = origin; catsFocused = false; channels = true; overlay = false; return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { show(); return true }
        }
        if (archive != null && !overlay) {
            // в архиве стрелки и OK — перемотка и пауза в панели плеера
            if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_BACK && pv?.isControllerFullyVisible == true) {
                pv?.hideController(); return true
            }
            if (e.keyCode != KeyEvent.KEYCODE_BACK && pv?.dispatchKeyEvent(e) == true) return true
        }
        if (e.action == KeyEvent.ACTION_DOWN) when (e.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { tune(index - 1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { tune(index + 1); return true }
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

    object Pending { var channels: List<TvChannel> = emptyList(); var group = "" }

    companion object {
        /** Категория для списка, пришедшего не из вкладки «Каналы» (ряд на главной, голос). */
        const val HERE = "Сейчас в эфире"

        fun play(context: Context, channels: List<TvChannel>, index: Int, group: String = "") {
            Pending.channels = channels
            Pending.group = group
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

/** Панели поверх эфира — полупрозрачные, чтобы видеть картинку. */
private val PANEL = Color(0xD90F0E0D)

private val dayFmt = java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale("ru"))
private fun day(t: Long): String {
    val tz = java.util.TimeZone.getDefault()
    val local = { x: Long -> (x + tz.getOffset(x)) / 86_400_000L }
    val d = (local(t) - local(System.currentTimeMillis())).toInt()
    return when (d) { 0 -> "Сегодня"; -1 -> "Вчера"; 1 -> "Завтра"; else -> dayFmt.format(java.util.Date(t)).replaceFirstChar { it.uppercase() } }
}
