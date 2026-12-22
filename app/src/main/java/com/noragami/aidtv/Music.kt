package com.noragami.aidtv

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import coil.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Музыка: твой Spotify через Аида — как музыка в Алиса ТВ. Играет колонка Spotify на Pi
 * (Soloist), а звук Аид отдаёт сюда потоком WAV (/api/tv/music/stream) — приложение Spotify
 * на телевизоре не нужно. Подборки, «что играет» и кнопки — тоже через Аида: ключи Spotify
 * остаются на Pi.
 */
object AidMusic {
    data class Card(
        val kind: String, val uri: String, val title: String, val subtitle: String,
        val image: String, val images: List<String> = emptyList(), val special: String = "",
    )
    data class Section(val title: String, val items: List<Card>)
    data class Home(val hero: List<Card>, val sections: List<Section>, val error: String = "")
    data class Now(
        val playing: Boolean, val uri: String, val title: String, val artists: String, val album: String,
        val image: String, val duration: Long, val progress: Long, val shuffle: Boolean, val context: String,
        val device: String, val here: Boolean, val liked: Boolean?, val queue: List<Card>, val at: Long,
        val smart: Boolean = false, val smartBusy: Boolean = false, val smartError: String = "",
    ) {
        /** Позиция сейчас: от последнего ответа Аида досчитываем сами. */
        fun position(t: Long = SystemClock.elapsedRealtime()): Long =
            (if (playing) progress + (t - at) else progress).coerceIn(0, duration.coerceAtLeast(0))
    }

    private val _home = MutableStateFlow<Home?>(null)
    val home: StateFlow<Home?> = _home
    private val _now = MutableStateFlow<Now?>(null)
    val now: StateFlow<Now?> = _now
    private val _starting = MutableStateFlow<Card?>(null)
    /** Что сейчас включаем (Spotify отвечает пару секунд) — плеер уже открыт и пишет «Включаю…». */
    val starting: StateFlow<Card?> = _starting
    private val _streaming = MutableStateFlow(false)
    /** Звук Spotify сейчас идёт на телевизор. */
    val streaming: StateFlow<Boolean> = _streaming

    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var app: Context
    private var player: ExoPlayer? = null
    private val visible = mutableSetOf<Activity>()   // наши экраны, что сейчас на виду

    private val host get() = Prefs(app).host

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        (ctx as? ComponentActivity)?.takeIf { it.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }?.let { visible.add(it) }
        // ушли из Аид ТВ или включили кино/канал — музыку на паузу
        (app as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                visible.add(a)
                if (a is PlayerActivity || a is TvActivity) stop()
            }
            override fun onActivityStopped(a: Activity) {
                visible.remove(a)
                if (visible.isEmpty()) stop()
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        // Аид слушает или говорит — музыку приглушаем, как Алиса
        main.launch {
            AidEvents.state.collect { s -> player?.volume = if (s == "listening" || s == "thinking" || s == "speaking") .15f else 1f }
        }
    }

    // ---------- запросы к Аиду

    private suspend fun get(path: String): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url("http://$host$path").build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            val j = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
            if (!r.isSuccessful && !j.has("error")) j.put("error", "Аид ответил ${r.code}")
            j
        }
    }

    private suspend fun post(path: String, body: JSONObject): String? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url("http://$host$path")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()).execute().use { r ->
                if (r.isSuccessful) null
                else runCatching { JSONObject(r.body?.string().orEmpty()).optString("error") }.getOrNull()?.ifBlank { null } ?: "Аид ответил ${r.code}"
            }
        }.getOrElse { "Нет связи с Аидом" }
    }

    private fun cards(a: JSONArray?): List<Card> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val imgs = o.optJSONArray("images")
        Card(o.optString("kind"), o.optString("uri"), o.optString("title"), o.optString("subtitle"),
            o.optString("image"), (0 until (imgs?.length() ?: 0)).map { imgs!!.optString(it) }.filter { it.isNotBlank() },
            o.optString("special"))
    }

    suspend fun load(fresh: Boolean = false) {
        val j = runCatching { get("/api/tv/music" + if (fresh) "?fresh=1" else "") }
            .getOrElse { _home.value = Home(emptyList(), emptyList(), "Нет связи с Аидом"); return }
        val secs = j.optJSONArray("sections")
        _home.value = Home(cards(j.optJSONArray("hero")),
            (0 until (secs?.length() ?: 0)).mapNotNull { i -> secs!!.optJSONObject(i)?.let { Section(it.optString("title"), cards(it.optJSONArray("items"))) } }
                .filter { it.items.isNotEmpty() },
            j.optString("error"))
    }

    /** Поиск по каталогу Spotify: ряды «Треки», «Исполнители», «Альбомы», «Плейлисты». */
    suspend fun search(q: String): Pair<List<Section>, String> {
        val j = runCatching { get("/api/tv/music/search?q=" + java.net.URLEncoder.encode(q, "UTF-8")) }
            .getOrElse { return emptyList<Section>() to "Нет связи с Аидом" }
        val secs = j.optJSONArray("sections")
        return (0 until (secs?.length() ?: 0)).mapNotNull { i -> secs!!.optJSONObject(i)?.let { Section(it.optString("title"), cards(it.optJSONArray("items"))) } }
            .filter { it.items.isNotEmpty() } to j.optString("error")
    }

    suspend fun refreshNow() {
        val j = runCatching { get("/api/tv/music/now") }.getOrNull() ?: return
        if (j.has("error") && !j.has("title")) { _now.value = null; return }
        _now.value = Now(j.optBoolean("playing"), j.optString("uri"), j.optString("title"), j.optString("artists"),
            j.optString("album"), j.optString("image"), j.optLong("duration"), j.optLong("progress"), j.optBoolean("shuffle"),
            j.optString("context"), j.optString("device"), j.optBoolean("here"),
            if (j.isNull("liked") || !j.has("liked")) null else j.optBoolean("liked"),
            cards(j.optJSONArray("queue")), SystemClock.elapsedRealtime(),
            j.optBoolean("smart"), j.optBoolean("smart_busy"), j.optString("smart_error"))
    }

    /** Включить карточку; трек — вместе с остальными треками ряда, начиная с него. → текст ошибки или null. */
    suspend fun play(card: Card, row: List<Card> = emptyList(), shuffle: Boolean = false): String? {
        startStream()
        val body = JSONObject().put("shuffle", shuffle)
        when {
            card.special.isNotBlank() -> body.put("special", card.special)
            card.kind == "track" -> {
                val tracks = row.filter { it.kind == "track" }.ifEmpty { listOf(card) }
                val i = tracks.indexOfFirst { it.uri == card.uri }.coerceAtLeast(0)
                body.put("uris", JSONArray(tracks.drop(i).map { it.uri }))
            }
            else -> body.put("context", card.uri)
        }
        val err = post("/api/tv/music/play", body)
        if (err != null) stop(pauseRemote = false)
        delay(700); refreshNow()
        return err
    }

    suspend fun control(action: String): String? {
        if (action == "resume") startStream()
        // сразу показать нажатое, не дожидаясь Spotify
        _now.value?.let { n ->
            _now.value = when (action) {
                "pause" -> n.copy(playing = false, progress = n.position(), at = SystemClock.elapsedRealtime())
                "resume" -> n.copy(playing = true, progress = n.position(), at = SystemClock.elapsedRealtime())
                "like" -> n.copy(liked = true)
                "dislike" -> n.copy(liked = false)
                "shuffle_on" -> n.copy(shuffle = true, smart = false)
                "shuffle_off" -> n.copy(shuffle = false)
                "smart_on" -> n.copy(shuffle = false, smartBusy = true)
                "smart_off" -> n.copy(shuffle = false, smart = false)
                else -> n
            }
        }
        val err = post("/api/tv/music/control", JSONObject().put("action", action))
        delay(600); refreshNow()
        return err
    }

    /** Включить и сразу открыть плеер; пока включается, повторные нажатия не считаются. */
    fun start(ctx: Context, card: Card, row: List<Card> = emptyList()) {
        if (_starting.value != null) return
        _starting.value = card
        ctx.startActivity(Intent(ctx, MusicActivity::class.java))
        main.launch {
            val err = try { play(card, row) } finally { _starting.value = null }
            if (err != null) Toast.makeText(app, err, Toast.LENGTH_LONG).show()
        }
    }

    // ---------- звук

    fun startStream() {
        if (player != null) return
        val p = ExoPlayer.Builder(app)
            // поток живой: начинаем играть, как набралось полсекунды, — кнопки отзываются быстро
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1500, 4000, 600, 1200).build())
            .build()
        p.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { reopen(1500) }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) reopen(0) }
        })
        player = p
        _streaming.value = true
        open(p)
    }

    private fun open(p: ExoPlayer) {
        p.setMediaItem(MediaItem.Builder().setUri("http://$host/api/tv/music/stream").setMimeType(MimeTypes.AUDIO_WAV).build())
        p.prepare()
        p.playWhenReady = true
    }

    /** Связь с потоком оборвалась (Wi-Fi, перезапуск Аида) — переподключаемся. */
    private fun reopen(after: Long) {
        main.launch {
            delay(after)
            player?.let { open(it) }
        }
    }

    /** Выключить звук на телевизоре; pauseRemote — и поставить Spotify на паузу. */
    fun stop(pauseRemote: Boolean = true) {
        val p = player ?: return
        player = null
        _streaming.value = false
        p.release()
        if (pauseRemote) main.launch { post("/api/tv/music/control", JSONObject().put("action", "pause")) }
    }
}

// ---------------------------------------------------------------- экран «Музыка»

/** Раздел «Музыка» — как в Алиса ТВ: крупные подборки сверху, ниже ряды обложек. */
@Composable
fun MusicScreen(entry: FocusRequester) {
    val ctx = LocalContext.current
    val home by AidMusic.home.collectAsState()
    val now by AidMusic.now.collectAsState()
    val streaming by AidMusic.streaming.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        AidMusic.init(ctx)
        AidMusic.load()
        while (true) { AidMusic.refreshNow(); delay(5_000) }
    }
    fun play(c: AidMusic.Card, row: List<AidMusic.Card> = emptyList()) = AidMusic.start(ctx, c, row)
    var searching by remember { mutableStateOf(false) }
    var fromSearch by remember { mutableStateOf(false) }
    val pillFocus = remember { FocusRequester() }
    // вернулись из поиска — фокус обратно на «Найти», а не в меню
    LaunchedEffect(searching) { if (!searching && fromSearch) { delay(120); runCatching { pillFocus.requestFocus() } } }
    if (searching) {
        androidx.activity.compose.BackHandler { fromSearch = true; searching = false }
        MusicSearch { c, row -> play(c, row) }
        return
    }
    val h = home
    LazyColumn(contentPadding = PaddingValues(top = 28.dp, bottom = 50.dp)) {
        item {
            Column(Modifier.padding(start = 36.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Музыка", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(18.dp))
                    SearchPill(Modifier.focusRequester(pillFocus)) { searching = true }
                }
                Text("Ваш Spotify · звук на телевизоре", color = Mute, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        when {
            h == null -> item { Text("Загружаю вашу музыку…", color = Mute, fontSize = 15.sp, modifier = Modifier.padding(start = 36.dp, top = 30.dp)) }
            h.hero.isEmpty() && h.sections.isEmpty() -> item {
                Column(Modifier.padding(start = 36.dp, top = 24.dp)) {
                    Text(h.error.ifBlank { "В Spotify пока пусто" }, color = Ink, fontSize = 15.sp)
                    Spacer(Modifier.height(14.dp))
                    Tile({ scope.launch { AidMusic.load(fresh = true) } }, Modifier.focusRequester(entry), radius = 50, scale = 1.04f) {
                        Text("Повторить", fontSize = 14.sp, modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp))
                    }
                }
            }
            else -> {
                val n = now
                item {
                    val showNow = streaming && n != null && n.title.isNotBlank()
                    val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
                    // появилось «Сейчас играет» — ряд к началу, чтобы карточку было видно
                    LaunchedEffect(showNow) { if (showNow) rowState.animateScrollToItem(0) }
                    LazyRow(state = rowState, contentPadding = PaddingValues(start = 36.dp, end = 36.dp, top = 10.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (showNow && n != null) item(key = "now") {
                            NowCard(n, Modifier.focusRequester(entry)) { ctx.startActivity(Intent(ctx, MusicActivity::class.java)) }
                        }
                        itemsIndexed(h.hero, key = { _, c -> "hero" + c.special + c.title }) { i, c ->
                            HeroMusicCard(c, if (i == 0 && !showNow) Modifier.focusRequester(entry) else Modifier) { play(c) }
                        }
                    }
                }
                h.sections.forEach { s ->
                    item(key = s.title) {
                        Shelf(s.title, 36.dp) {
                            itemsIndexed(s.items, key = { i, c -> c.uri + i }) { _, c -> CoverCard(c) { play(c, s.items) } }
                        }
                    }
                }
            }
        }
    }
}

/** Поиск в разделе «Музыка»: та же клавиатура, что в общем поиске, результаты — рядами. */
@Composable
private fun MusicSearch(onPlay: (AidMusic.Card, List<AidMusic.Card>) -> Unit) {
    var q by remember { mutableStateOf("") }
    var now by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var found by remember { mutableStateOf(emptyList<AidMusic.Section>()) }
    var status by remember { mutableStateOf("") }
    val firstKey = remember { FocusRequester() }
    val findKey = remember { FocusRequester() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val asked = remember { intArrayOf(0) }              // какое нажатие «Найти» уже выполнено
    var toResults by remember { mutableStateOf(false) } // выбрали подсказку — фокус на найденное
    val home by AidMusic.home.collectAsState()
    val hints = remember(q, found, home) {
        val known = found.flatMap { it.items }.sortedBy { it.kind != "artist" } + home?.run { hero + sections.flatMap { it.items } }.orEmpty()
        hintsFor(q, known.map { it.title })
    }
    LaunchedEffect(q, now) {
        val atOnce = now != asked[0]
        asked[0] = now
        if (q.trim().length < 2) { found = emptyList(); status = ""; return@LaunchedEffect }
        if (!atOnce) delay(500)
        status = "Ищу…"
        val (secs, err) = AidMusic.search(q.trim())
        ensureActive()   // набирают дальше — этот ответ уже не нужен
        found = secs
        status = when { err.isNotBlank() -> err; secs.isEmpty() -> "Ничего не нашлось"; else -> "" }
        if (toResults) { toResults = false; if (secs.isNotEmpty()) { delay(150); focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) } }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { firstKey.requestFocus() } }
    // во всю ширину сразу: иначе список шириной с клавиатуру и стоит слева, пока нет результатов
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 24.dp, bottom = 50.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NavGlyph(Glyph.Search, if (q.isEmpty()) Mute else Ink, Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(q.ifEmpty { "Песня, исполнитель, альбом" }, color = if (q.isEmpty()) Mute else Ink, fontSize = 21.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(status.ifBlank { if (q.isEmpty()) "поиск по всему Spotify" else " " }, color = Dim, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp))
                SearchHints(hints, findKey) { q = it; now++; toResults = true }
                SearchKeyboard(q, { q = it; toResults = false }, { now++ }, firstKey, findKey)
                Spacer(Modifier.height(14.dp))
            }
        }
        found.forEach { s ->
            item(key = "found-" + s.title) {
                Box(Modifier.fillMaxWidth()) {
                    Shelf(s.title, 36.dp) {
                        itemsIndexed(s.items, key = { i, c -> c.uri + i }) { _, c -> CoverCard(c) { onPlay(c, s.items) } }
                    }
                }
            }
        }
    }
}

/** «Поиск» — таблетка рядом с заголовком, как в Алиса ТВ: тёмная, в фокусе белая. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchPill(modifier: Modifier = Modifier, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { f = it.isFocused }.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Surf, contentColor = Ink, focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 16.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            NavGlyph(Glyph.Search, if (f) Bg else Ink, Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Text("Найти песню или исполнителя", fontSize = 13.sp, color = if (f) Bg else Mute)
        }
    }
}

/** Коллаж из обложек (или одна обложка). */
@Composable
private fun Collage(images: List<String>, modifier: Modifier) {
    Box(modifier.background(Surf2)) {
        when {
            images.size >= 4 -> Column(Modifier.fillMaxSize()) {
                for (r in 0..1) Row(Modifier.weight(1f)) {
                    for (c in 0..1) AsyncImage(images[r * 2 + c], null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                }
            }
            images.isNotEmpty() -> AsyncImage(images[0], null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> NavGlyph(Glyph.Music, Mute, Modifier.size(40.dp).align(Alignment.Center))
        }
    }
}

@Composable
private fun HeroMusicCard(c: AidMusic.Card, modifier: Modifier, onClick: () -> Unit) {
    Tile(onClick, modifier.width(330.dp).height(150.dp), radius = 16, scale = 1.05f) {
        Row(Modifier.fillMaxSize()) {
            Collage(c.images.ifEmpty { listOfNotNull(c.image.ifBlank { null }) }, Modifier.size(150.dp).clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)))
            Column(Modifier.fillMaxHeight().padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(c.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(c.subtitle, color = Mute, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp,
                        modifier = Modifier.padding(top = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NavGlyph(Glyph.Play, Accent, Modifier.size(16.dp))
                    Text("  Слушать", color = Accent, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun NowCard(n: AidMusic.Now, modifier: Modifier, onClick: () -> Unit) {
    Tile(onClick, modifier.width(330.dp).height(150.dp), radius = 16, scale = 1.05f) {
        Box(Modifier.fillMaxSize()) {
            if (n.image.isNotBlank()) AsyncImage(n.image, null, Modifier.fillMaxSize().blur(24.dp), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)))
            Row(Modifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(n.image, null, Modifier.size(122.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(if (n.playing) "Сейчас играет" else "На паузе", color = Accent, fontSize = 11.sp)
                    Text(n.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp))
                    Text(n.artists, color = Ink.copy(alpha = .75f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun CoverCard(c: AidMusic.Card, onClick: () -> Unit) {
    val round = c.kind == "artist"
    Column(Modifier.width(132.dp)) {
        Tile(onClick, Modifier.size(132.dp), radius = if (round) 66 else 12, scale = 1.07f) {
            Collage(listOfNotNull(c.image.ifBlank { null }), Modifier.fillMaxSize())
        }
        Text(c.title, color = Ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, start = 2.dp).fillMaxWidth())
        if (c.subtitle.isNotBlank()) Text(c.subtitle, color = Mute, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp).fillMaxWidth())
    }
}

// ---------------------------------------------------------------- плеер

/** Плеер — как в Алиса ТВ: большая обложка на размытом фоне, название, полоска и кнопки. */
class MusicActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        AidMusic.init(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Surf, primary = Accent, onSurface = Ink)) {
                MusicPlayer()
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            val act = when (e.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (AidMusic.now.value?.playing == true) "pause" else "resume"
                KeyEvent.KEYCODE_MEDIA_PLAY -> "resume"
                KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "next"
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> "previous"
                else -> null
            }
            if (act != null) { lifecycleScope.launch { AidMusic.control(act) }; return true }
        }
        return super.dispatchKeyEvent(e)
    }
}

private fun mmss(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

@Composable
private fun MusicPlayer() {
    val ctx = LocalContext.current
    val now by AidMusic.now.collectAsState()
    val streaming by AidMusic.streaming.collectAsState()
    val starting by AidMusic.starting.collectAsState()
    val scope = rememberCoroutineScope()
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        while (true) { AidMusic.refreshNow(); delay(2_000) }
    }
    LaunchedEffect(Unit) { delay(150); runCatching { playFocus.requestFocus() } }
    val t by produceState(SystemClock.elapsedRealtime()) { while (true) { value = SystemClock.elapsedRealtime(); delay(500) } }
    fun act(a: String) = scope.launch {
        val err = AidMusic.control(a)
        if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
    }
    val n = now
    // ошибка умного перемешивания — один раз
    var shownErr by remember { mutableStateOf("") }
    LaunchedEffect(n?.smartError) {
        val e = n?.smartError.orEmpty()
        if (e.isNotBlank() && e != shownErr) Toast.makeText(ctx, e, Toast.LENGTH_LONG).show()
        shownErr = e
    }
    Box(Modifier.fillMaxSize().background(Bg)) {
        // фон — та же обложка, размытая и притушенная
        Crossfade(n?.image.orEmpty(), Modifier.fillMaxSize(), animationSpec = tween(800), label = "music-bg") { url ->
            if (url.isNotBlank()) AsyncImage(url, null, Modifier.fillMaxSize().blur(70.dp), contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .62f), 1f to Color.Black.copy(alpha = .82f))))
        if (n == null || n.title.isBlank()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                val st = starting
                Text(if (st != null) "Включаю «${st.title}»…" else "Сейчас ничего не играет", color = Ink, fontSize = 20.sp)
                if (st == null) Text("Выберите подборку в разделе «Музыка»", color = Mute, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(18.dp))
                RoundButton(56, Modifier.focusRequester(playFocus), big = true, onClick = {
                    scope.launch { AidMusic.play(AidMusic.Card("mix", "", "Мой микс", "", "", special = "top")) }
                }) { c -> PlayerIcon("play", c) }
            }
            return@Box
        }
        Row(Modifier.fillMaxSize().padding(start = 56.dp, end = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Crossfade(n.image, label = "cover", animationSpec = tween(500)) { url ->
                Box(Modifier.size(300.dp).clip(RoundedCornerShape(16.dp)).background(Surf2)) {
                    if (url.isNotBlank()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Column(Modifier.padding(start = 40.dp).weight(1f)) {
                val from = listOfNotNull(n.context.ifBlank { null }, if (!n.here && n.device.isNotBlank()) "на устройстве «${n.device}»" else null)
                val st = starting
                if (st != null) Text("Включаю «${st.title}»…", color = Accent, fontSize = 12.sp)
                else if (n.smartBusy) Text("Умное перемешивание · подбираю похожие…", color = Accent, fontSize = 12.sp)
                else if (n.smart) Text(listOfNotNull("Умное перемешивание", n.context.ifBlank { null }).joinToString("  ·  "),
                    color = Accent, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else if (from.isNotEmpty()) Text(from.joinToString("  ·  "), color = Mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(n.title, color = Ink, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    lineHeight = 36.sp, modifier = Modifier.padding(top = 6.dp))
                Text(n.artists, color = Ink.copy(alpha = .78f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp))
                if (n.album.isNotBlank()) Text(n.album, color = Mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp))
                // полоска времени
                val pos = n.position(t)
                Box(Modifier.padding(top = 26.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .2f))) {
                    Box(Modifier.fillMaxWidth(if (n.duration > 0) pos.toFloat() / n.duration else 0f).height(4.dp).background(Ink))
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(mmss(pos), color = Mute, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text(mmss(n.duration), color = Mute, fontSize = 11.sp)
                }
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // как в Spotify: выкл → перемешать → умное перемешивание → выкл
                    RoundButton(44, on = n.shuffle || n.smart || n.smartBusy, onClick = {
                        act(when { n.smart || n.smartBusy -> "smart_off"; n.shuffle -> "smart_on"; else -> "shuffle_on" })
                    }) { c -> PlayerIcon(if (n.smart || n.smartBusy) "smart" else "shuffle", c) }
                    RoundButton(48, onClick = { act("previous") }) { c -> PlayerIcon("prev", c) }
                    RoundButton(64, Modifier.focusRequester(playFocus), big = true,
                        onClick = { if (!streaming) AidMusic.startStream(); act(if (n.playing) "pause" else "resume") }) { c -> PlayerIcon(if (n.playing) "pause" else "play", c) }
                    RoundButton(48, onClick = { act("next") }) { c -> PlayerIcon("next", c) }
                    RoundButton(44, on = n.liked == true, onClick = { act(if (n.liked == true) "dislike" else "like") }) { c -> PlayerIcon(if (n.liked == true) "heart_on" else "heart", c) }
                }
                if (!streaming && n.here) Text("Звук сейчас на станции — нажмите ▶, чтобы слушать здесь", color = Mute, fontSize = 11.sp,
                    modifier = Modifier.padding(top = 12.dp))
            }
            if (n.queue.isNotEmpty()) Column(Modifier.width(214.dp).padding(start = 22.dp)) {
                Text("Далее", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 10.dp))
                n.queue.take(6).forEach { q ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(q.image, null, Modifier.size(38.dp).clip(RoundedCornerShape(6.dp)).background(Surf2), contentScale = ContentScale.Crop)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(q.title, color = Ink.copy(alpha = .9f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(q.subtitle, color = Mute, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Круглая кнопка плеера: прозрачная, в фокусе — белая; big — всегда заметная. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RoundButton(size: Int, modifier: Modifier = Modifier, big: Boolean = false, on: Boolean = false,
                        onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    var f by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.size(size.dp).onFocusChanged { f = it.isFocused }.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (big) Color.White.copy(alpha = .16f) else Color.Transparent, contentColor = Ink,
            focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            icon(if (f) Bg else if (on) Accent else Ink)
        }
    }
}

/** Значки плеера — рисуем сами, тонкой линией, как значки меню. */
@Composable
private fun PlayerIcon(kind: String, color: Color) {
    Canvas(Modifier.size(if (kind == "play" || kind == "pause") 24.dp else 20.dp)) {
        val w = size.width; val h = size.height
        val sw = 1.8.dp.toPx()
        fun p(x: Float, y: Float) = Offset(w * x, h * y)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, p(x1, y1), p(x2, y2), sw, StrokeCap.Round)
        fun tri(x1: Float, x2: Float) = drawPath(Path().apply { moveTo(w * x1, h * .2f); lineTo(w * x2, h * .5f); lineTo(w * x1, h * .8f); close() }, color)
        when (kind) {
            "play" -> tri(.28f, .84f)
            "pause" -> { drawRoundRect(color, p(.24f, .18f), androidx.compose.ui.geometry.Size(w * .17f, h * .64f), androidx.compose.ui.geometry.CornerRadius(w * .04f))
                drawRoundRect(color, p(.59f, .18f), androidx.compose.ui.geometry.Size(w * .17f, h * .64f), androidx.compose.ui.geometry.CornerRadius(w * .04f)) }
            "next" -> { tri(.16f, .72f); line(.82f, .22f, .82f, .78f) }
            "prev" -> { drawPath(Path().apply { moveTo(w * .84f, h * .2f); lineTo(w * .28f, h * .5f); lineTo(w * .84f, h * .8f); close() }, color); line(.18f, .22f, .18f, .78f) }
            "smart" -> {
                // перемешать + искорка сверху слева
                line(.22f, .44f, .38f, .44f); line(.38f, .44f, .64f, .76f); line(.64f, .76f, .88f, .76f)
                line(.22f, .76f, .38f, .76f); line(.38f, .76f, .64f, .44f); line(.64f, .44f, .88f, .44f)
                line(.8f, .36f, .88f, .44f); line(.8f, .52f, .88f, .44f); line(.8f, .68f, .88f, .76f); line(.8f, .84f, .88f, .76f)
                drawPath(Path().apply {
                    moveTo(w * .2f, h * .04f); quadraticBezierTo(w * .22f, h * .2f, w * .36f, h * .22f)
                    quadraticBezierTo(w * .22f, h * .24f, w * .2f, h * .4f); quadraticBezierTo(w * .18f, h * .24f, w * .04f, h * .22f)
                    quadraticBezierTo(w * .18f, h * .2f, w * .2f, h * .04f); close()
                }, color)
            }
            "shuffle" -> {
                line(.1f, .28f, .32f, .28f); line(.32f, .28f, .68f, .72f); line(.68f, .72f, .88f, .72f)
                line(.1f, .72f, .32f, .72f); line(.32f, .72f, .68f, .28f); line(.68f, .28f, .88f, .28f)
                line(.78f, .18f, .88f, .28f); line(.78f, .38f, .88f, .28f); line(.78f, .62f, .88f, .72f); line(.78f, .82f, .88f, .72f)
            }
            "heart", "heart_on" -> {
                val path = Path().apply {
                    moveTo(w * .5f, h * .86f)
                    cubicTo(w * .1f, h * .58f, w * .02f, h * .3f, w * .26f, h * .18f)
                    cubicTo(w * .4f, h * .12f, w * .48f, h * .22f, w * .5f, h * .3f)
                    cubicTo(w * .52f, h * .22f, w * .6f, h * .12f, w * .74f, h * .18f)
                    cubicTo(w * .98f, h * .3f, w * .9f, h * .58f, w * .5f, h * .86f)
                    close()
                }
                if (kind == "heart_on") drawPath(path, color) else drawPath(path, color, style = Stroke(sw))
            }
        }
    }
}
