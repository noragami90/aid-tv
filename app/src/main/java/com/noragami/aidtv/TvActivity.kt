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
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.tween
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
    private var panelFocused: TvChannel? = null           // канал в фокусе в панели каналов — «вправо» откроет его программу
    private var panelList: List<TvChannel> = emptyList()  // и раздел, из которого он
    private var panelGroupOf = ""
    private var guideFor by mutableStateOf<Triple<List<TvChannel>, Int, String>?>(null) // программа другого канала (из панели); null — текущего
    private var guideFromChannels = false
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
        lifecycleScope.launch { Duck.follow(player) }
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
                    AnimatedVisibility(overlay && !guide && !channels, Modifier.fillMaxSize(), enter = fadeIn(tween(260)), exit = fadeOut(tween(220))) {
                        Info()
                    }
                    AnimatedVisibility(guide, Modifier.fillMaxSize(), enter = fadeIn(tween(260)), exit = fadeOut(tween(200))) {
                        Guide()
                    }
                    AnimatedVisibility(channels, Modifier.align(Alignment.CenterEnd),
                        enter = fadeIn(tween(260)) + androidx.compose.animation.slideInHorizontally(tween(320, easing = Smooth)) { it / 6 },
                        exit = fadeOut(tween(200)) + androidx.compose.animation.slideOutHorizontally(tween(240, easing = Smooth)) { it / 6 }) {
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

    /**
     * Плашка поверх эфира — как в Алиса ТВ: сверху по центру канал и передача, сколько ещё идёт;
     * внизу кнопки «Каналы» и «Программа» (в архиве ещё «В эфир»).
     */
    @androidx.compose.runtime.Composable
    private fun Info() {
        val ch = list[index]
        val now by rememberClock()
        val epg by Iptv.epg.collectAsState()
        val a = archive
        val cur = a ?: remember2(epg, now, index) { Iptv.now(ch, now) }
        val first = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .78f), Color.Transparent)))
                    .padding(top = 26.dp, bottom = 56.dp, start = 120.dp, end = 120.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TvRoundLogo(ch, 24)
                    Spacer(Modifier.width(8.dp))
                    Text(if (a != null) "${ch.name}  ·  архив, ${day(a.start).lowercase()}" else ch.name,
                        color = Ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(cur?.title ?: ch.name, color = Ink, fontSize = 26.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 30.sp, modifier = Modifier.padding(top = 6.dp))
                if (cur != null) Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(64.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .25f))) {
                        Box(Modifier.fillMaxWidth(if (a != null) 1f else cur.progress(now)).height(3.dp).background(Ink))
                    }
                    Spacer(Modifier.width(9.dp))
                    Text(if (a != null) "${hhmm(cur.start)} – ${hhmm(cur.stop)}" else remainText(cur, now).replaceFirstChar { it.lowercase() },
                        color = Ink.copy(alpha = .8f), fontSize = 11.sp)
                } else Text("Программы передач для этого канала нет", color = Mute, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                if (error.isNotBlank()) Text(error, color = Accent, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            }
            Row(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .7f))))
                    .padding(start = 40.dp, end = 40.dp, top = 60.dp, bottom = 26.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (a != null) OverlayButton("В эфир", Glyph.Play, Modifier.focusRequester(first)) { tune(index) }
                OverlayButton("Каналы", Glyph.Tv, if (a == null) Modifier.focusRequester(first) else Modifier) { openChannels() }
                OverlayButton("Программа", Glyph.Lines) { openGuide() }
            }
        }
    }

    private fun openChannels() { panelFocused = null; panelGroup = origin; catsFocused = false; channels = true; guide = false; overlay = false }
    private fun openGuide(target: Triple<List<TvChannel>, Int, String>? = null, fromChannels: Boolean = false) {
        guideFor = target; guideFromChannels = fromChannels; guide = true; channels = false; overlay = false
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

    /**
     * Программа передач — как в Алиса ТВ: на весь экран поверх притушенного эфира, слева канал,
     * в центре крупно время и название, у передачи в фокусе — описание, справа кадр и длительность.
     * Прошедшие — из архива (если он есть у канала), текущая — прямой эфир.
     */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @androidx.compose.runtime.Composable
    private fun Guide() {
        val target = guideFor
        val ch = target?.let { it.first[it.second] } ?: list[index]
        val mine = target == null || ch.key == list[index].key
        val now = System.currentTimeMillis()
        val epg by Iptv.epg.collectAsState()
        val progs = remember2(epg, ch.key, archive) { Iptv.guide(ch, now) }
        val curIdx = progs.indexOfFirst { (mine && archive?.start == it.start) || ((!mine || archive == null) && it.start <= now && now < it.stop) }.coerceAtLeast(0)
        // строки списка: заголовки дней и передачи
        val rows = androidx.compose.runtime.remember(progs) {
            buildList { progs.forEachIndexed { i, p -> if (i == 0 || day(progs[i - 1].start) != day(p.start)) add(-1 - i); add(i) } }
        }
        val start = rows.indexOf(curIdx).coerceAtLeast(0)
        val state = androidx.compose.foundation.lazy.rememberLazyListState((start - 2).coerceAtLeast(0))
        val focus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() } }
        fun play(p: Prog, live: Boolean) {
            if (target != null && !mine) { list = target.first; origin = target.third; index = target.second }
            if (live) tune(index) else playArchive(p)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .82f), .6f to Color.Black.copy(alpha = .72f), 1f to Color.Black.copy(alpha = .55f)))) {
            Column(Modifier.padding(start = 40.dp, top = 30.dp).width(200.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TvRoundLogo(ch, 30)
                    Spacer(Modifier.width(10.dp))
                    Text(ch.name, color = Ink, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(if (ch.archiveDays > 0) "Прошедшие передачи — из архива, ${ch.archiveDays} дн." else "Архива у этого канала нет",
                    color = Mute, fontSize = 10.sp, modifier = Modifier.padding(top = 10.dp))
            }
            if (progs.isEmpty()) Text("Программы передач нет", color = Mute, fontSize = 15.sp, modifier = Modifier.align(Alignment.Center))
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides KeepVisible) {
                androidx.compose.foundation.lazy.LazyColumn(state = state,
                    modifier = Modifier.fillMaxHeight().padding(start = 250.dp, end = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 24.dp, bottom = 40.dp)) {
                    items(rows.size, key = { rows[it] }) { r ->
                        val i = rows[r]
                        if (i < 0) {
                            Text(day(progs[-1 - i].start), color = Ink, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 14.dp, top = 14.dp, bottom = 6.dp))
                            return@items
                        }
                        val p = progs[i]
                        val live = p.start <= now && now < p.stop
                        val past = p.stop <= now
                        val can = live || (past && ch.archiveDays > 0)
                        var f by androidx.compose.runtime.remember { mutableStateOf(false) }
                        PanelRow({ if (can) play(p, live) }, (if (i == curIdx) Modifier.focusRequester(focus) else Modifier).onFocusChanged { f = it.hasFocus }) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(hhmm(p.start), color = if (can) Ink else Mute, fontSize = 19.sp)
                                    Text(p.title, color = if (can) Ink else Mute, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp))
                                    when {
                                        mine && archive?.start == p.start -> Text("▶ смотрим из архива", color = Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                                        live -> Text("● в эфире", color = Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                                    }
                                    if (f && p.desc.isNotBlank()) Text(p.desc, color = Ink.copy(alpha = .72f), fontSize = 11.sp, maxLines = 3,
                                        overflow = TextOverflow.Ellipsis, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp))
                                }
                                Spacer(Modifier.width(16.dp))
                                ProgThumb(ch, p, if (live) remainText(p, now) else duration(p))
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Каналы поверх эфира — справа, эфир остаётся виден. Слева в панели — категории: наведение сразу
     * показывает каналы категории; «вправо» — к каналам. В строке канала номер, круглое лого, что идёт,
     * кадр и «Ещё N мин». «Вправо» на канале — его программа, OK — переключиться, «влево» — к категориям.
     */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @androidx.compose.runtime.Composable
    private fun Channels() {
        val now by rememberClock()
        val epg by Iptv.epg.collectAsState()
        val all by Iptv.channels.collectAsState()
        val numbers = androidx.compose.runtime.remember(all) { channelsIn(this, all, "Все").withIndex().associate { it.value.key to it.index + 1 } }
        val groups = androidx.compose.runtime.remember(all) { (if (origin == HERE) listOf(HERE) else emptyList()) + channelGroups(all) }
        val shown = androidx.compose.runtime.remember(all, panelGroup) {
            if (panelGroup == origin) list else channelsIn(this@TvActivity, all, panelGroup)
        }
        val cur = list.getOrNull(index)
        // вернулись из программы канала — фокус на том же канале, иначе на том, что идёт
        val aim = panelFocused ?: cur
        val target = shown.indexOfFirst { it.key == aim?.key }.coerceAtLeast(0)
        // список сразу стоит на месте: канал в фокусе — вторым-третьим сверху, ничего не едет
        val state = androidx.compose.foundation.lazy.rememberLazyListState((target - 2).coerceAtLeast(0))
        LaunchedEffect(panelGroup) { state.scrollToItem((target - 2).coerceAtLeast(0)) }
        val focus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        val firstCh = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        val groupFocus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var focusedCh by androidx.compose.runtime.remember { mutableIntStateOf(-1) }
        LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() }.onFailure { runCatching { groupFocus.requestFocus() } } }
        val gs = androidx.compose.runtime.remember(groups) { androidx.compose.foundation.lazy.LazyListState((groups.indexOf(panelGroup) - 2).coerceAtLeast(0)) }
        Box(Modifier.fillMaxHeight().width(780.dp)
            .background(Brush.horizontalGradient(0f to Color.Transparent, .22f to Color.Black.copy(alpha = .66f), 1f to Color.Black.copy(alpha = .9f)))) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides KeepVisible) {
                Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 26.dp, top = 26.dp)) {
                    // категории
                    Column(Modifier.width(170.dp).onFocusChanged { catsFocused = it.hasFocus }
                        .onPreviewKeyEvent { e ->
                            val right = e.key == androidx.compose.ui.input.key.Key.DirectionRight && e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown
                            if (right) runCatching { focus.requestFocus() }.onFailure { runCatching { firstCh.requestFocus() } }
                            right
                        }) {
                        Text("Категории", color = Mute, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp))
                        androidx.compose.foundation.lazy.LazyColumn(state = gs, verticalArrangement = Arrangement.spacedBy(1.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 30.dp)) {
                            items(groups.size, key = { groups[it] }) { i ->
                                val g = groups[i]
                                CatRow(g, g == panelGroup, (if (g == panelGroup) Modifier.focusRequester(groupFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) panelGroup = g }) { panelGroup = g; runCatching { focus.requestFocus() } }
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    // каналы категории
                    Column(Modifier.width(450.dp)) {
                        Row(Modifier.padding(start = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                            Text(panelGroup, color = Ink, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Text("  ${shown.size}", color = Mute, fontSize = 11.sp)
                        }
                        if (shown.isEmpty()) Text(if (panelGroup == "Недавние") "Здесь появятся каналы, которые вы включали" else "Здесь пусто",
                            color = Mute, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp, top = 8.dp))
                        androidx.compose.foundation.lazy.LazyColumn(state = state,
                            modifier = Modifier.onPreviewKeyEvent { e ->
                                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (e.key) {
                                    // «влево» — к категориям, на выбранную
                                    androidx.compose.ui.input.key.Key.DirectionLeft -> runCatching { groupFocus.requestFocus() }.isSuccess
                                    // «вниз» с последнего канала — по кругу к первому
                                    androidx.compose.ui.input.key.Key.DirectionDown -> {
                                        val wrap = shown.size > 1 && focusedCh == shown.lastIndex
                                        if (wrap) scope.launch { state.scrollToItem(0); delay(60); runCatching { firstCh.requestFocus() } }
                                        wrap
                                    }
                                    else -> false
                                }
                            },
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 30.dp)) {
                            items(shown.size, key = { shown[it].key }) { i ->
                                val ch = shown[i]
                                val prog = remember2(epg, now, ch.key) { Iptv.now(ch, now) }
                                val playing = ch.key == cur?.key
                                var f by androidx.compose.runtime.remember { mutableStateOf(false) }
                                val mod = (if (i == target) Modifier.focusRequester(focus) else Modifier)
                                    .then(if (i == 0) Modifier.focusRequester(firstCh) else Modifier)
                                    .onFocusChanged { if (it.hasFocus) { focusedCh = i; panelFocused = ch; panelList = shown; panelGroupOf = panelGroup }; f = it.hasFocus }
                                PanelRow({ if (shown !== list) { list = shown; origin = panelGroup }; tune(i) }, mod) {
                                    Row(Modifier.padding(start = 8.dp, end = 6.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("${numbers[ch.key] ?: (i + 1)}", color = Mute, fontSize = 9.sp, modifier = Modifier.width(26.dp))
                                        TvRoundLogo(ch, 34)
                                        Spacer(Modifier.width(11.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(ch.name, color = if (playing) Accent else Mute, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(prog?.title ?: "Нет программы", color = Ink, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                lineHeight = 16.sp)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        if (prog != null) ProgThumb(ch, prog, remainText(prog, now)) else Spacer(Modifier.width(96.dp))
                                        Text("›", color = if (f) Ink else Color.Transparent, fontSize = 20.sp, modifier = Modifier.padding(start = 6.dp))
                                    }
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
            // программа, открытая из панели каналов: «Назад» и «влево» — обратно к каналам
            if (guide && (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT)) {
                if (down) { guide = false; if (guideFromChannels) channels = true }
                return true
            }
            // «Назад» или «влево» с колонки категорий — закрыть
            if (channels && (e.keyCode == KeyEvent.KEYCODE_BACK || (catsFocused && e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT))) {
                if (down) channels = false
                return true
            }
            // «вправо» на канале в панели — его программа
            if (channels && !catsFocused && e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) panelFocused?.let { c ->
                    val i = panelList.indexOfFirst { it.key == c.key }
                    if (i >= 0) openGuide(Triple(panelList, i, panelGroupOf), fromChannels = true)
                }
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        if (down && e.keyCode == KeyEvent.KEYCODE_GUIDE) { openGuide(); return true }
        // плашка спрятана, прямой эфир: вправо — каналы (выезжают справа), влево — программа, OK/вверх/вниз — плашка с кнопками
        if (down && archive == null && !overlay) when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> { openChannels(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { openGuide(); return true }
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

/** Кнопка плашки: прозрачная, в фокусе — белая «таблетка», как в Алиса ТВ. */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun OverlayButton(text: String, icon: Glyph, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var f by androidx.compose.runtime.remember { mutableStateOf(false) }
    androidx.tv.material3.Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { f = it.isFocused }.tap(onClick),
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Ink, focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            NavGlyph(icon, if (f) Bg else Ink, Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, fontSize = 13.sp)
        }
    }
}

/** Строка панели: без фона, в фокусе — светлая полупрозрачная плашка. */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun PanelRow(onClick: () -> Unit, modifier: Modifier, content: @androidx.compose.runtime.Composable () -> Unit) {
    androidx.tv.material3.Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().tap(onClick),
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Ink, focusedContainerColor = Color.White.copy(alpha = .14f), focusedContentColor = Ink),
        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) { content() }
}

/** Кадр передачи (или лого канала) с подписью внизу: «Ещё 20 мин», «1 ч 30 мин». */
@androidx.compose.runtime.Composable
private fun ProgThumb(ch: TvChannel, p: Prog, label: String) {
    val art by androidx.compose.runtime.produceState<String?>(null, p.title) { value = Iptv.art(p) }
    Box(Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(9.dp)).background(Surf2)) {
        val a = art
        if (a != null) androidx.compose.foundation.Image(coil.compose.rememberAsyncImagePainter(a), null, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Box(Modifier.fillMaxSize().padding(bottom = 12.dp), contentAlignment = Alignment.Center) { TvRoundLogo(ch, 24) }
        Text(label, color = Ink, fontSize = 7.5.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(5.dp))
                .background(Color.Black.copy(alpha = .6f)).padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

/** Длительность передачи: «45 мин», «1 ч 30 мин». */
private fun duration(p: Prog): String {
    val m = ((p.stop - p.start) / 60_000).coerceAtLeast(1)
    return when { m < 60 -> "$m мин"; m % 60 == 0L -> "${m / 60} ч"; else -> "${m / 60} ч ${m % 60} мин" }
}

/**
 * Списки в панелях листаются только когда строка в фокусе подходит к краю (с запасом в пару строк),
 * а при открытии стоят на месте — ничего не едет вверх.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private object KeepVisible : androidx.compose.foundation.gestures.BringIntoViewSpec {
    @Suppress("OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = (size * 1.2f).coerceAtMost(containerSize / 4)
        return when {
            offset < margin -> offset - margin
            offset + size > containerSize - margin -> offset + size - (containerSize - margin)
            else -> 0f
        }.let { d -> if (offset >= 0 && offset + size <= containerSize && kotlin.math.abs(d) < 1f) 0f else d }
    }
}

/** Категория в панели каналов: выбранная — цветом акцента, в фокусе — белая плашка. */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun CatRow(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    androidx.tv.material3.Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().tap(onClick),
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = if (on) Accent else Ink.copy(alpha = .85f),
            focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Text(text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

private val dayFmt = java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale("ru"))
private fun day(t: Long): String {
    val tz = java.util.TimeZone.getDefault()
    val local = { x: Long -> (x + tz.getOffset(x)) / 86_400_000L }
    val d = (local(t) - local(System.currentTimeMillis())).toInt()
    return when (d) { 0 -> "Сегодня"; -1 -> "Вчера"; 1 -> "Завтра"; else -> dayFmt.format(java.util.Date(t)).replaceFirstChar { it.uppercase() } }
}
