package com.noragami.aidtv

import androidx.compose.foundation.lazy.rememberLazyListState

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.items as gridItems

/** Ряды главного экрана из kino.pub. */
data class KinoRows(
    val watching: List<KpItem>, val hot: List<KpItem>, val movies: List<KpItem>,
    val serials: List<KpItem>, val popular: List<KpItem>,
)

/** Загруженное держим между экранами — чтобы «Назад» не перезагружал главную. */
object KinoStore {
    val rows = MutableStateFlow<KinoRows?>(null)
    val error = MutableStateFlow("")
    private var loadedAt = 0L

    suspend fun load(force: Boolean = false) {
        if (!KinoPub.loggedIn) { rows.value = null; return }
        if (!force && rows.value != null && System.currentTimeMillis() - loadedAt < 10 * 60_000) return
        try {
            KinoPub.syncDevice()   // включить 4K/HEVC/HDR для этого устройства, если ещё не
            val watching = KinoPub.watching()
            val hot = runCatching { KinoPub.hot("movie") }.getOrDefault(emptyList())
            val movies = runCatching { KinoPub.fresh("movie") }.getOrDefault(emptyList())
            val serials = runCatching { KinoPub.fresh("serial") }.getOrDefault(emptyList())
            val popular = runCatching { KinoPub.popular("serial") }.getOrDefault(emptyList())
            rows.value = KinoRows(watching, hot, movies, serials, popular)
            error.value = ""
            loadedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            error.value = e.message.orEmpty()
        }
    }

    /** Вернулись на главную: «Продолжить просмотр» — заново, остальное — если устарело. Пусто — скорее сбой сети, оставляем как было. */
    suspend fun refresh() {
        load()
        if (System.currentTimeMillis() - loadedAt < 5_000) return
        val w = KinoPub.watching()
        if (w.isNotEmpty()) rows.value = rows.value?.copy(watching = w)
    }
}

fun qualityLabel(q: Int) = when { q >= 2160 -> "4K"; q >= 1080 -> "1080p"; q >= 720 -> "720p"; else -> "" }

fun itemMeta(it: KpItem): List<String> = listOfNotNull(
    it.year.takeIf { y -> y > 0 }?.toString(),
    it.genres.take(2).joinToString(", ").ifBlank { null },
    if (it.isSerial) "Сериал" else it.duration.takeIf { d -> d > 0 }?.let { d -> fmtDuration(d) },
    qualityLabel(it.quality).ifBlank { null },
    it.rating.takeIf { r -> r > 0 }?.let { r -> "★ " + "%.1f".format(r).replace('.', ',') },
)

// ---------- карточки ----------

@Composable
fun KpPosterCard(it: KpItem, named: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.width(110.dp)) {
        Tile(onClick, Modifier.width(110.dp).height(165.dp), radius = 10) {
            Box(Modifier.fillMaxSize().background(Surf2)) {
                AsyncImage(it.poster, it.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        // в поиске — ещё и название: по одному постеру фильм не всегда узнать
        if (named) Text(it.title, color = Ink, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, top = 10.dp))
        // под постером — оценка и год, как в Алиса ТВ
        val sub = listOfNotNull(it.rating.takeIf { r -> r > 0 }?.let { r -> "★ " + "%.1f".format(r).replace('.', ',') },
            it.year.takeIf { y -> y > 0 }?.toString()).joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, color = Mute, fontSize = 10.sp, maxLines = 1, modifier = Modifier.padding(start = 2.dp, top = if (named) 2.dp else 7.dp))
    }
}

@Composable
fun KpWideCard(it: KpItem, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 10) {
        Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
            AsyncImage(it.wide.ifBlank { it.poster }, it.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f))))
                    .padding(start = 10.dp, end = 10.dp, top = 22.dp, bottom = 9.dp),
            ) {
                Text(it.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    it.note.isNotBlank() -> it.note
                    it.newEpisodes > 0 -> "Новых серий: ${it.newEpisodes}"
                    it.isSerial -> "Сериал"
                    else -> "Фильм"
                }
                Text(sub, color = if (it.newEpisodes > 0) Accent else Color(0xFFBDB7AF), fontSize = 9.sp)
            }
        }
    }
}

// ---------- вход ----------

@Composable
fun LoginScreen(onDone: () -> Unit) {
    var code by remember { mutableStateOf<KpCode?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = ""
        code = null
        if (!KinoPub.configured) { error = "В этой сборке нет ключа доступа к API kino.pub."; return@LaunchedEffect }
        try {
            val c = KinoPub.deviceCode()
            code = c
            val until = System.currentTimeMillis() + c.expiresIn * 1000L
            while (System.currentTimeMillis() < until) {
                delay(c.interval * 1000L)
                if (KinoPub.pollCode(c.code)) { KinoStore.load(force = true); onDone(); return@LaunchedEffect }
            }
            error = "Код устарел."
        } catch (e: Exception) {
            error = "kino.pub не ответил: ${e.message}"
        }
    }
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 96.dp, vertical = 60.dp), verticalArrangement = Arrangement.Center) {
        Text("KINO.PUB", color = Accent, fontSize = 11.sp, letterSpacing = 1.4.sp)
        Text("Вход по коду", color = Ink, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
        val c = code
        if (c != null) {
            Text("1. Откройте на телефоне или компьютере", color = Mute, fontSize = 15.sp)
            Text(c.url.removePrefix("https://"), color = Ink, fontSize = 24.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("2. Введите код", color = Mute, fontSize = 15.sp)
            Text(c.userCode, color = Accent, fontSize = 56.sp, fontWeight = FontWeight.Medium, letterSpacing = 8.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("Экран сам продолжит, как только вы подтвердите вход.", color = Dim, fontSize = 13.sp)
        } else if (error.isBlank()) {
            Text("Получаю код…", color = Mute, fontSize = 16.sp)
        }
        if (error.isNotBlank()) {
            Text(error, color = Mute, fontSize = 16.sp)
            Spacer(Modifier.height(18.dp))
            HeroButton("Попробовать снова", Modifier) { attempt++ }
        }
    }
}

// ---------- карточка фильма / сериала ----------

@Composable
fun DetailsScreen(item: KpItem, onOpen: (KpItem) -> Unit) {
    val ctx = LocalContext.current
    var details by remember(item.key) { mutableStateOf<KpDetails?>(null) }
    var similar by remember(item.key) { mutableStateOf(emptyList<KpItem>()) }
    var error by remember(item.key) { mutableStateOf("") }
    var season by remember(item.key) { mutableIntStateOf(-1) }
    var reload by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(item.key, reload) {
        try {
            val d = detailsOf(item)
            details = d
            if (season < 0) season = d.resume?.season ?: d.seasons.firstOrNull() ?: 0
            similar = runCatching { similarOf(item) }.getOrDefault(emptyList())
        } catch (e: Exception) { error = e.message.orEmpty() }
    }
    // вернулись из плеера — обновить «где остановились»: сразу и ещё раз, когда плеер успеет отправить место
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.lifecycle.compose.LifecycleResumeEffect(item.key) {
        reload++
        val again = scope.launch { delay(2_500); reload++ }
        onPauseOrDispose { again.cancel() }
    }
    val it = details?.item ?: item
    Box(Modifier.fillMaxSize().background(Bg)) {
        Box(Modifier.fillMaxSize()) {
            AsyncImage(it.wide.ifBlank { it.poster }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = .85f)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Bg.copy(alpha = .96f), .42f to Bg.copy(alpha = .7f), .75f to Bg.copy(alpha = .05f), 1f to Bg.copy(alpha = 0f))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Bg.copy(alpha = 0f), .85f to Bg.copy(alpha = .9f), 1f to Bg)))
        }
        LazyColumn(contentPadding = PaddingValues(top = 56.dp, bottom = 40.dp)) {
            item(key = "info") {
                Column(Modifier.padding(start = 48.dp, end = 48.dp).width(520.dp)) {
                    Text((sourceName(it) + if (it.isSerial) " · сериал" else " · фильм").uppercase(), color = Accent, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Text(it.title, color = Color.White, fontSize = 40.sp, lineHeight = 43.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    if (it.original.isNotBlank()) Text(it.original, color = Mute, fontSize = 14.sp, maxLines = 1)
                    Row(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        (itemMeta(it) + it.countries.take(1)).forEach { m -> Text(m, color = Mute, fontSize = 12.sp) }
                    }
                    Text(it.plot, color = Color(0xFFCFCAC3), fontSize = 12.5.sp, lineHeight = 18.sp, maxLines = 8,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 11.dp))
                    val d = details
                    val voices = d?.videos?.firstOrNull()?.audios.orEmpty()
                        .map { a -> a.substringBefore(" · ") }.filter { a -> !a.startsWith("Дорожка") }.distinct()
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf(
                            "Рейтинг" to listOfNotNull(it.imdb.takeIf { r -> r > 0 }?.let { r -> "IMDb " + "%.1f".format(r) },
                                it.kp.takeIf { r -> r > 0 }?.let { r -> "Кинопоиск " + "%.1f".format(r) },
                                it.score.takeIf { r -> r > 0 }?.let { r -> "Зрители " + "%.1f".format(r) }).joinToString("  ·  "),
                            "Жанр" to it.genres.joinToString(", "),
                            "Страна" to it.countries.joinToString(", "),
                            "Режиссёр" to it.director,
                            "В ролях" to it.cast,
                            "Озвучки" to voices.joinToString(", "),
                        ).filter { (_, v) -> v.isNotBlank() }.forEach { (k, v) ->
                            Row {
                                Text(k, color = Dim, fontSize = 11.5.sp, modifier = Modifier.width(78.dp))
                                Text(v, color = Mute, fontSize = 11.5.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        when {
                            d == null && error.isBlank() -> Text("Загружаю…", color = Mute, fontSize = 13.sp)
                            d == null -> Text("Не загрузилось: $error", color = Mute, fontSize = 13.sp)
                            d.videos.isEmpty() -> Text("Видео пока нет", color = Mute, fontSize = 13.sp)
                            else -> {
                                val r = d.resume ?: d.videos.first()
                                val label = when {
                                    r.time > 0 && it.isSerial -> "▶  Продолжить · С${r.season} Э${r.number} · ${fmtTime(r.time)}"
                                    r.time > 0 -> "▶  Продолжить с ${fmtTime(r.time)}"
                                    it.isSerial && (r.season > 1 || r.number > 1) -> "▶  Смотреть С${r.season} Э${r.number}"
                                    else -> "▶  Смотреть"
                                }
                                HeroButton(label, Modifier.focusRequester(first)) {
                                    PlayerActivity.play(ctx, it, d.videos, d.videos.indexOf(r))
                                }
                                if (r.time > 0) HeroButton("С начала", Modifier) {
                                    PlayerActivity.play(ctx, it, d.videos, d.videos.indexOf(r), start = 0)
                                }
                                LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
                            }
                        }
                    }
                }
            }
            val d = details
            if (d != null && it.isSerial && d.videos.isNotEmpty()) {
                item(key = "seasons") {
                    val pills = rememberLazyListState()
                    LaunchedEffect(item.id, d.seasons.size) {
                        val i = d.seasons.indexOf(season)
                        if (i > 0) pills.scrollToItem(maxOf(0, i - 2))
                    }
                    LazyRow(state = pills, modifier = Modifier.animateItem(fadeInSpec = tween(400, easing = Smooth)),
                        contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 26.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(d.seasons) { s -> Pill("Сезон $s", s == season) { season = s } }
                    }
                }
                item(key = "episodes") {
                    Crossfade(season, Modifier.animateItem(fadeInSpec = tween(400, easing = Smooth)), animationSpec = tween(260, easing = Smooth), label = "season") { sn ->
                        val eps = d.videos.filter { v -> v.season == sn }
                        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                            items(eps, key = { v -> v.id }) { v -> EpisodeCard(v) { PlayerActivity.play(ctx, it, d.videos, d.videos.indexOf(v)) } }
                        }
                    }
                }
            }
            if (similar.isNotEmpty()) item(key = "similar") {
                Box(Modifier.animateItem(fadeInSpec = tween(450, easing = Smooth))) {
                    Shelf("Похожие") { items(similar, key = { s -> s.key }) { s -> KpPosterCard(s) { onOpen(s) } } }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (on) Surf2 else Color.Transparent, contentColor = if (on) Ink else Mute,
            focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) { Text(text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)) }
}

@Composable
fun EpisodeCard(v: KpVideo, onClick: () -> Unit) {
    Column(Modifier.width(176.dp)) {
        Tile(onClick, Modifier.width(176.dp).height(99.dp), radius = 10) {
            Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
                AsyncImage(v.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                val p = when { v.watched -> 1f; v.duration > 0 -> v.time.toFloat() / v.duration; else -> 0f }
                if (p > 0f) Box(Modifier.padding(8.dp).fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .3f))) {
                    Box(Modifier.fillMaxWidth(p.coerceIn(0f, 1f)).height(2.5.dp).background(Accent))
                }
            }
        }
        Text("${v.number}. ${v.title.ifBlank { "Серия ${v.number}" }}", color = if (v.watched) Mute else Ink, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        if (v.duration > 0) Text(fmtDuration(v.duration), color = Dim, fontSize = 9.sp)
    }
}

// ---------- каталог и поиск ----------

private val SORTS = listOf(
    "Популярные" to "popular", "Новые" to "fresh", "Горячие" to "hot",
    "Рейтинг" to "rating-", "IMDb" to "imdb_rating-", "Кинопоиск" to "kinopoisk_rating-", "По году" to "year-",
)

/** Подразделы вкладки: «Фильмы» → фильмы, документальные, 4K, концерты; «Сериалы» → сериалы, ТВ-шоу, документальные. */
private fun kindsFor(type: String) = if (type == "movie")
    listOf("Фильмы" to "movie", "Документальные" to "documovie", "4K" to "4k", "3D" to "3d", "Концерты" to "concert")
else listOf("Сериалы" to "serial", "ТВ-шоу" to "tvshow", "Документальные" to "docuserial")

/** Сортировки библиотеки Plex. */
private val PLEX_SORTS = listOf(
    "Новые" to "addedAt:desc", "Рейтинг" to "audienceRating:desc", "По году" to "year:desc", "По названию" to "titleSort",
)

@Composable
fun CatalogScreen(type: String, onOpen: (KpItem) -> Unit, entry: FocusRequester = remember { FocusRequester() }) {
    // kino.pub (если вошли) и библиотеки Plex этого типа — подразделами одной вкладки
    val pxSections by PlexStore.sections.collectAsState()
    LaunchedEffect(Unit) { PlexStore.load() }
    val kinds = remember(type, pxSections) {
        val px = pxSections.filter { it.type == (if (type == "movie") "movie" else "show") }
        (if (KinoPub.loggedIn) kindsFor(type) else emptyList()) +
            px.map { (if (px.size == 1) "Plex" else "Plex · ${it.title}") to "plex:${it.key}" }
    }
    var kind by remember(type) { mutableIntStateOf(0) }
    var sort by remember(type) { mutableIntStateOf(0) }
    var genre by remember(type) { mutableStateOf<Int?>(null) }
    val t = kinds.getOrNull(kind)?.second.orEmpty()
    val plex = t.startsWith("plex:")
    val section = t.removePrefix("plex:")
    val sorts = if (plex) PLEX_SORTS else SORTS
    val genres by androidx.compose.runtime.produceState(emptyList<Pair<Int, String>>(), t) {
        value = if (t.isBlank()) emptyList()
            else runCatching { if (plex) Plex.genres(section) else KinoPub.genres(t) }.getOrDefault(emptyList())
    }
    val items = remember(t, sort, genre) { mutableStateListOf<KpItem>() }
    var page by remember(t, sort, genre) { mutableIntStateOf(1) }
    var loading by remember(t, sort, genre) { mutableStateOf(false) }
    var end by remember(t, sort, genre) { mutableStateOf(false) }
    var error by remember(t, sort, genre) { mutableStateOf("") }
    val grid = rememberLazyGridState()
    val firstSeen by remember { derivedStateOf { grid.firstVisibleItemIndex } }
    val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 12 } }
    LaunchedEffect(t, sort, genre, page) {
        if (t.isBlank()) return@LaunchedEffect
        loading = true
        try {
            val s = sorts[sort.coerceIn(0, sorts.size - 1)].second
            // «популярные/новые/горячие» без жанра — свои подборки kino.pub; остальное — общий каталог
            val more = when {
                plex -> Plex.library(section, s, genre, page)
                genre == null && s == "fresh" -> KinoPub.fresh(t, page)
                genre == null && s == "hot" -> KinoPub.hot(t, page)
                genre == null && s == "popular" -> KinoPub.popular(t, page)
                else -> KinoPub.items(t, when (s) { "fresh" -> "created-"; "hot" -> "watchers-"; "popular" -> "views-"; else -> s }, genre, page)
            }
            items.addAll(more.filter { m -> items.none { x -> x.id == m.id } })
            if (more.isEmpty()) end = true
            if (more.isEmpty() && page == 1) error = "Ничего нет"
        } catch (e: Exception) { error = e.message.orEmpty() }
        loading = false
    }
    LaunchedEffect(nearEnd, loading) { if (nearEnd && !loading && !end && items.isNotEmpty() && page < 30) page++ }
    if (kinds.isEmpty()) {
        if (Plex.loggedIn) Text("Загружаю библиотеки Plex…", color = Mute, fontSize = 14.sp, modifier = Modifier.padding(start = 48.dp, top = 80.dp))
        else NeedLogin()
        return
    }
    // как «Каталог» в Алиса ТВ: слева колонка фильтров (раздел, порядок, жанры), справа крупные постеры по 4 в ряд
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 36.dp).width(168.dp).fillMaxHeight()) {
            Text(if (type == "movie") "Фильмы" else "Сериалы", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp, top = 26.dp, bottom = 12.dp))
            // выбранный жанр — светлой «таблеткой» над списком (видна, как список ни листай), нажать — сбросить
            genres.firstOrNull { it.first == genre }?.let { (_, name) -> ChosenFilter(name) { genre = null } }
            LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                kinds.forEachIndexed { i, (name, k) -> item(key = "k$i") {
                    FilterItem(name, i == kind) { if (k.startsWith("plex:") != plex) sort = 0; kind = i; genre = null }
                } }
                item(key = "hs") { FilterHeader("Порядок") }
                sorts.forEachIndexed { i, (name, _) -> item(key = "s$i") { FilterItem(name, i == sort) { sort = i } } }
                if (genres.isNotEmpty()) {
                    item(key = "hg") { FilterHeader("Жанры") }
                    item(key = "gall") { FilterItem("Все жанры", genre == null) { genre = null } }
                    for ((id, name) in genres) item(key = "g$id") { FilterItem(name, genre == id) { genre = id } }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (error.isNotBlank() && items.isEmpty()) Text(if (error == "Ничего нет") error else "${if (plex) "Plex" else "kino.pub"} не ответил: $error",
                color = Mute, fontSize = 14.sp, modifier = Modifier.padding(start = 24.dp, top = 72.dp))
            LazyVerticalGrid(
                state = grid,
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(start = 24.dp, end = 64.dp, top = 72.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                itemsIndexedGrid(items) { i, it ->
                    Box(Modifier.then(if (i == firstSeen) Modifier.focusRequester(entry) else Modifier).animateItem(fadeInSpec = tween(380, easing = Smooth), placementSpec = null, fadeOutSpec = tween(160))) {
                        CatalogPoster(it, i + 1) { onOpen(it) }
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.itemsIndexedGrid(list: List<KpItem>, content: @Composable androidx.compose.foundation.lazy.grid.LazyGridItemScope.(Int, KpItem) -> Unit) =
    items(list.size, key = { list[it].key }) { i -> content(i, list[i]) }

/** Постер каталога: номер в углу и оценка поверх картинки, без подписей — как в Алиса ТВ. */
@Composable
fun CatalogPoster(it: KpItem, number: Int, onClick: () -> Unit) {
    Tile(onClick, Modifier.fillMaxWidth().aspectRatio(2f / 3f), radius = 12, scale = 1.07f) {
        Box(Modifier.fillMaxSize().background(Surf2)) {
            if (it.poster.isBlank()) Text(it.title, color = Mute, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(10.dp))
            AsyncImage(it.poster, it.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Text("$number", color = Ink, fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopStart).padding(7.dp).clip(RoundedCornerShape(5.dp))
                    .background(Color.Black.copy(alpha = .55f)).padding(horizontal = 5.dp, vertical = 1.dp))
            if (it.rating > 0) Text("★ " + "%.1f".format(it.rating).replace('.', ','), color = Ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp).clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = .6f)).padding(horizontal = 7.dp, vertical = 2.dp))
        }
    }
}

@Composable
private fun FilterHeader(text: String) =
    Text(text, color = Dim, fontSize = 10.sp, modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp))

/** Строка колонки фильтров: в фокусе — белая плашка, выбранная — цветом акцента. */
@Composable
private fun FilterItem(text: String, on: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = if (on) Accent else Ink.copy(alpha = .82f),
            focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** Выбранный жанр — светлой «таблеткой» с крестиком наверху колонки, как в Алиса ТВ. */
@Composable
private fun ChosenFilter(text: String, onClear: () -> Unit) {
    Surface(
        onClick = onClear,
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).tap(onClear),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Ink.copy(alpha = .9f), contentColor = Bg,
            focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("✕", fontSize = 11.sp)
        }
    }
}

@Composable
fun PosterGrid(items: List<KpItem>, grid: androidx.compose.foundation.lazy.grid.LazyGridState, onOpen: (KpItem) -> Unit, first: FocusRequester) {
    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // постеры проявляются по мере загрузки, при смене выдачи (поиск, фильтр) — мягко
        gridItems(items, key = { it.key }) {
            Box(Modifier.then(if (it.key == items.firstOrNull()?.key) Modifier.focusRequester(first) else Modifier)
                .animateItem(fadeInSpec = tween(380, easing = Smooth), placementSpec = null, fadeOutSpec = tween(160))) { KpPosterCard(it, named = true) { onOpen(it) } }
        }
    }
}

@Composable
fun NeedLogin() {
    Box(Modifier.fillMaxSize().padding(top = 60.dp), contentAlignment = Alignment.Center) {
        Text("Сначала войдите в kino.pub или Plex — в настройках (⚙ справа вверху)", color = Mute, fontSize = 15.sp)
    }
}

fun toastSoon(ctx: android.content.Context) =
    Toast.makeText(ctx, "Это пример — войдите в kino.pub, и здесь будут настоящие фильмы", Toast.LENGTH_SHORT).show()


// ---------- история ----------

fun ago(unix: Long): String {
    if (unix <= 0) return ""
    val days = ((System.currentTimeMillis() / 1000 - unix) / 86400).toInt()
    return when {
        days <= 0 -> "сегодня"
        days == 1 -> "вчера"
        days < 7 -> "$days дн. назад"
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale("ru")).format(java.util.Date(unix * 1000))
    }
}

@Composable
fun HistoryCard(h: KpHistory, onClick: () -> Unit) {
    val v = h.video
    Column(Modifier.width(200.dp)) {
        Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 10) {
            Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
                AsyncImage(v.thumb.ifBlank { h.item.wide.ifBlank { h.item.poster } }, h.item.title,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (v.duration > 0 && v.time > 0) {
                    Box(Modifier.fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = .5f))) {
                        Box(Modifier.fillMaxWidth((v.time.toFloat() / v.duration).coerceIn(.02f, 1f)).height(3.dp).background(Accent))
                    }
                }
            }
        }
        Text(h.item.title, color = Ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp))
        val what = if (h.item.isSerial && v.number > 0) "С${v.season} Э${v.number}" else "Фильм"
        val where = when {
            v.duration > 0 && v.time >= v.duration - 60 -> "досмотрено"
            v.time > 0 -> fmtTime(v.time) + (if (v.duration > 0) " из " + fmtDuration(v.duration) else "")
            else -> ""
        }
        Text(listOf(what, where, ago(h.lastSeen)).filter { it.isNotBlank() }.joinToString(" · "),
            color = Mute, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun HistoryScreen(onOpen: (KpItem) -> Unit) {
    val items = remember { mutableStateListOf<KpHistory>() }
    var page by remember { mutableIntStateOf(1) }
    var more by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val grid = rememberLazyGridState()
    val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 8 } }
    LaunchedEffect(page) {
        if (!KinoPub.loggedIn) return@LaunchedEffect
        loading = true
        try {
            val (list, hasMore) = KinoPub.history(page)
            items.addAll(list.filter { n -> items.none { x -> x.item.id == n.item.id } })
            more = hasMore && list.isNotEmpty()
        } catch (e: Exception) { error = e.message.orEmpty() }
        loading = false
    }
    LaunchedEffect(nearEnd, loading) { if (nearEnd && !loading && more && items.isNotEmpty() && page < 40) page++ }
    if (!KinoPub.loggedIn) { NeedLogin(); return }
    Column(Modifier.fillMaxSize().padding(top = 60.dp)) {
        when {
            error.isNotBlank() && items.isEmpty() -> Text("kino.pub не ответил: $error", color = Mute, fontSize = 14.sp, modifier = Modifier.padding(48.dp))
            loading && items.isEmpty() -> Text("Загружаю…", color = Mute, fontSize = 14.sp, modifier = Modifier.padding(48.dp))
            !loading && items.isEmpty() -> Text("Пока ничего не смотрели", color = Mute, fontSize = 14.sp, modifier = Modifier.padding(48.dp))
        }
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(200.dp),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(13.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) { gridItems(items, key = { it.item.id }) { h -> HistoryCard(h) { onOpen(h.item) } } }
    }
}
