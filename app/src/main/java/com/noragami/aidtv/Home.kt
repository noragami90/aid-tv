package com.noragami.aidtv

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.lazy.grid.items as gridItems

// Размеры — из макета 1920×1080 (design/home.html), поделённые на 2: на ТВ 1080p это 960×540 dp.
private val SIDE = 48.dp
private val GAP = 13.dp
private val TABS = listOf("Поиск", "Главная", "Каналы", "Фильмы", "Сериалы", "История", "Игры", "Приложения")

/** Что выбрано на главной — живёт дольше экрана (переживает «Назад» из карточки фильма). */
class HomeState {
    var tab by mutableIntStateOf(1)
    var hero by mutableIntStateOf(0)
    var homeKey by mutableIntStateOf(0)   // растёт на каждое нажатие «Домой» на пульте
}

/** Большой баннер сверху: фильм kino.pub, приглашение войти или пример. */
data class HeroView(
    val source: String, val title: String, val meta: List<String>, val desc: String,
    val tint: Color, val image: String, val buttons: List<Pair<String, () -> Unit>>,
)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(state: HomeState, onSettings: () -> Unit, onLogin: () -> Unit, onYoutube: () -> Unit, onNetflix: () -> Unit, onPlex: () -> Unit, onEditApps: () -> Unit, onOpen: (KpItem) -> Unit) {
    val ctx = LocalContext.current
    val tvList by Iptv.channels.collectAsState()
    val nfOn = Netflix.loggedIn
    val nf by androidx.compose.runtime.produceState<NfHome?>(null, nfOn) {
        if (nfOn) value = runCatching { Netflix.home(ctx) }.onFailure { android.util.Log.w("AidNetflix", "home", it) }.getOrNull()
    }
    val netflix = nf?.picks.orEmpty()
    val nfCont = nf?.cont.orEmpty()
    val ytOn = YouTube.loggedIn
    val youtube by androidx.compose.runtime.produceState(emptyList<YtVideo>(), ytOn) {
        if (ytOn) value = runCatching { YouTube.subscriptionsFeed() }.getOrDefault(emptyList())
    }
    val clock by rememberClock()
    LaunchedEffect(Unit) { Iptv.load() }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    LaunchedEffect(Unit) { apps = Apps.list(ctx) }
    val homeApps = remember(apps) { HomeApps.forHome(ctx, apps) }
    val ytApp = remember(apps) { apps.firstOrNull { it.pkg == "com.google.android.youtube.tv" } ?: apps.firstOrNull { it.pkg == "com.google.android.youtube" } }
    val nfApp = remember(apps) { apps.firstOrNull { it.pkg == "com.netflix.ninja" } ?: apps.firstOrNull { it.pkg == "com.netflix.mediaclient" } }
    val rows by KinoStore.rows.collectAsState()
    val error by KinoStore.error.collectAsState()
    LaunchedEffect(Unit) { KinoStore.load() }
    val px by PlexStore.rows.collectAsState()
    LaunchedEffect(Unit) { PlexStore.load() }
    val pxCont = px?.cont.orEmpty()
    val list = rememberLazyListState()
    val heroFocus = remember { FocusRequester() }
    val gridFocus = remember { FocusRequester() }   // первая карточка «Игр» и «Приложений»
    // «Домой» на пульте, когда Аид ТВ уже открыт: наверх «Главной», фокус на баннер
    LaunchedEffect(state.homeKey) {
        if (state.homeKey == 0) return@LaunchedEffect
        list.scrollToItem(0); delay(150); runCatching { heroFocus.requestFocus() }
    }
    // фон-герой гаснет, когда ряды поднимаются
    val fade by remember {
        derivedStateOf {
            if (list.firstVisibleItemIndex > 0) 0f
            else (1f - list.firstVisibleItemScrollOffset / 500f).coerceIn(0f, 1f)
        }
    }
    val launch = { app: TvApp -> Apps.launch(ctx, app.pkg) }
    val r = rows
    // свежее в медиатеке Plex — тоже в баннер
    val pxHeroes = px?.movies.orEmpty().filter { it.wide.isNotBlank() }.take(3).map { k ->
        HeroView("plex · недавно добавлено", k.title, itemMeta(k), k.plot, Color(0xFF8A6A4A), k.wide,
            listOf("▶  Смотреть" to { scope.launch { playNow(ctx, k) }; Unit }, "Подробнее" to { onOpen(k) }))
    }
    val heroes: List<HeroView> = when {
        r != null -> {
            // «горячее» kino.pub иногда приходит пустым — тогда берём новые фильмы, а не висим на «Загружаю…»
            val (label, src) = if (r.hot.isNotEmpty()) "kino.pub · горячее" to r.hot else "kino.pub · новые фильмы" to r.movies
            val kp = src.take(4).map { k ->
                HeroView(label, k.title, itemMeta(k), k.plot, Accent, k.wide.ifBlank { k.poster },
                    listOf("▶  Смотреть" to { scope.launch { playNow(ctx, k) }; Unit }, "Подробнее" to { onOpen(k) }))
            }
            val nfh = nf?.heroes.orEmpty().map { x ->
                HeroView("netflix · новинки и популярное", x.item.title, x.meta, x.desc, Color(0xFF7A2A2A), x.image,
                    listOf("▶  Смотреть в Netflix" to { Netflix.open(ctx, x.item) }))
            }
            // вперемешку: kino.pub, Netflix, Plex, kino.pub, …
            mix(kp, nfh, pxHeroes).ifEmpty {
                listOf(HeroView("kino.pub", "Подборка пуста", emptyList(), "kino.pub не прислал новинок — попробуйте обновить.",
                    Color(0xFF4A6A7A), "", listOf("Обновить" to { scope.launch { KinoStore.load(force = true) }; Unit })))
            }
        }
        pxHeroes.isNotEmpty() && !KinoPub.loggedIn -> pxHeroes + HeroView("kino.pub", "Подключите kino.pub", emptyList(),
            "Войдите по коду — и здесь появятся новинки и «Продолжить просмотр» kino.pub.",
            Color(0xFF4A6A7A), "", listOf("Войти" to onLogin))
        KinoPub.loggedIn && error.isNotBlank() -> listOf(HeroView("kino.pub", "Не удалось загрузить", emptyList(),
            "kino.pub не ответил: $error", Color(0xFF6A3A4A), "", listOf("Повторить" to { scope.launch { KinoStore.load(force = true) }; Unit })))
        KinoPub.loggedIn -> listOf(HeroView("kino.pub", "Загружаю…", emptyList(), "", Color(0xFF4A6A7A), "", emptyList()))
        else -> listOf(HeroView("kino.pub", "Подключите kino.pub", emptyList(),
            "Войдите по коду — и здесь появятся ваши фильмы, сериалы и «Продолжить просмотр».",
            Color(0xFF4A6A7A), "", listOf("Войти" to onLogin))) +
            Demo.heroes.map { d -> HeroView(d.source + " · пример", d.title, d.meta, d.desc, d.tint, "", listOf("▶  Смотреть" to { toastSoon(ctx) })) }
    }
    val hi = state.hero.mod(heroes.size)
    // баннер листается сам каждые 8 с; нажатие влево/вправо сбрасывает отсчёт
    LaunchedEffect(hi, heroes.size, state.tab) {
        if (state.tab == 1 && heroes.size > 1) { delay(8_000); state.hero = hi + 1 }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        when (state.tab) {
            0 -> SearchScreen(onOpen)
            1 -> androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides PlainScroll) {
                Backdrop(heroes[hi].tint, heroes[hi].image, Modifier.fillMaxWidth().height(380.dp).graphicsLayer { alpha = fade })
                val live = remember(tvList) { Iptv.homeRow() }
                LazyColumn(state = list, contentPadding = PaddingValues(top = 60.dp, bottom = 48.dp)) {
                    item { HeroBlock(heroes[hi], hi, heroes.size, heroFocus, onFocus = { scope.launch { list.animateScrollToItem(0) } }) { state.hero = it } }
                    if (r != null) {
                        item { Shelf("Приложения") { items(homeApps, key = { it.pkg }) { AppCard(it) { launch(it) } }; item { EditAppsCard(onEditApps) } } }
                        if (live.isNotEmpty()) item { Shelf("Сейчас в эфире") { items(live, key = { it.key }) { ch -> TvChannelCard(ch, clock) { TvActivity.play(ctx, live, live.indexOf(ch)) } } } }
                        else item { Shelf("Сейчас в эфире · пример") { items(Demo.channels) { ChannelCard(it) } } }
                        if (r.watching.isNotEmpty() || nfCont.isNotEmpty() || pxCont.isNotEmpty()) item { Shelf("Продолжить просмотр") {
                            // вперемешку: Plex, kino.pub, Netflix, Plex, …
                            val mixed: List<Any> = mix(pxCont, r.watching, nfCont)
                            items(mixed, key = { if (it is NfRecent) "nf" + it.id else "kp" + (it as KpItem).key }) { x ->
                                if (x is NfRecent) NetflixCard(x) { Netflix.open(ctx, x) } else (x as KpItem).let { k -> KpWideCard(k) { onOpen(k) } }
                            }
                        } }
                        if (youtube.isNotEmpty()) item { Shelf("YouTube · новое в подписках") { item { AppIconCard(ytApp, { if (ytApp != null) launch(ytApp) else YouTube.openHome(ctx) }) { YtLogo() } }; items(youtube, key = { it.id }) { v -> YtCard(v) { YouTube.open(ctx, v) } } } }
                        else if (!ytOn && YouTube.configured) item { Shelf("YouTube") { item { YtConnectCard(onYoutube) } } }
                        if (netflix.isNotEmpty()) item { Shelf("Netflix · ${Netflix.rowTitle}") { nfApp?.let { a -> item { AppIconCard(a, { launch(a) }) } }; items(netflix, key = { it.id }) { r -> NetflixCard(r) { Netflix.open(ctx, r) } } } }
                        else if (!nfOn) item { Shelf("Netflix") { item { ConnectCard("Подключить Netflix", "Войдите на netflix.com — и здесь появится подборка для вас", onNetflix) } } }
                        plexShelves(px, onPlex, onOpen)
                        if (r.movies.isNotEmpty()) item { Shelf("Новые фильмы") { items(r.movies, key = { it.id }) { KpPosterCard(it) { onOpen(it) } } } }
                        if (r.serials.isNotEmpty()) item { Shelf("Новые сериалы") { items(r.serials, key = { it.id }) { KpPosterCard(it) { onOpen(it) } } } }
                        if (r.popular.isNotEmpty()) item { Shelf("Популярные сериалы") { items(r.popular, key = { it.id }) { KpPosterCard(it) { onOpen(it) } } } }
                    } else {
                        item { Shelf("Приложения") { items(homeApps, key = { it.pkg }) { AppCard(it) { launch(it) } }; item { EditAppsCard(onEditApps) } } }
                        if (live.isNotEmpty()) item { Shelf("Сейчас в эфире") { items(live, key = { it.key }) { ch -> TvChannelCard(ch, clock) { TvActivity.play(ctx, live, live.indexOf(ch)) } } } }
                        else item { Shelf("Сейчас в эфире · пример") { items(Demo.channels) { ChannelCard(it) } } }
                        if (pxCont.isNotEmpty()) item { Shelf("Продолжить просмотр") { items(pxCont, key = { it.key }) { k -> KpWideCard(k) { onOpen(k) } } } }
                        else item { Shelf("Продолжить просмотр · пример") { items(Demo.resume) { WideCard(it) } } }
                        if (youtube.isNotEmpty()) item { Shelf("YouTube · новое в подписках") { item { AppIconCard(ytApp, { if (ytApp != null) launch(ytApp) else YouTube.openHome(ctx) }) { YtLogo() } }; items(youtube, key = { it.id }) { v -> YtCard(v) { YouTube.open(ctx, v) } } } }
                        else if (!ytOn && YouTube.configured) item { Shelf("YouTube") { item { YtConnectCard(onYoutube) } } }
                        if (netflix.isNotEmpty()) item { Shelf("Netflix · ${Netflix.rowTitle}") { nfApp?.let { a -> item { AppIconCard(a, { launch(a) }) } }; items(netflix, key = { it.id }) { r -> NetflixCard(r) { Netflix.open(ctx, r) } } } }
                        else if (!nfOn) item { Shelf("Netflix") { item { ConnectCard("Подключить Netflix", "Войдите на netflix.com — и здесь появится подборка для вас", onNetflix) } } }
                        plexShelves(px, onPlex, onOpen)
                        item { Shelf("Новинки kino.pub · пример") { items(Demo.fresh) { PosterCard(it) } } }
                    }
                }
            }
            2 -> ChannelsScreen()
            3 -> CatalogScreen("movie", onOpen)
            4 -> CatalogScreen("serial", onOpen)
            5 -> HistoryScreen(onOpen)
            6 -> GamesScreen(gridFocus)
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 80.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(GAP),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) { gridItems(apps, key = { it.pkg }) { AppCard(it, if (it == apps.first()) Modifier.focusRequester(gridFocus) else Modifier) { launch(it) } } }
        }
        TopBar(state.tab, onTab = { state.tab = it }, onSettings = onSettings, solid = state.tab != 1 || list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 420,
            onFocus = { if (state.tab == 1) scope.launch { list.animateScrollToItem(0) } },
            onDown = {
                // у баннера без кнопок («Загружаю…») фокусу некуда встать — отдаём «вниз» обычной навигации, к рядам
                if (state.tab == 1 && heroes[hi].buttons.isNotEmpty()) { scope.launch { list.scrollToItem(0); delay(60); runCatching { heroFocus.requestFocus() } }; true }
                // сетки «Игр» и «Приложений» обычная навигация из шапки не находит — ведём фокус сами
                else if (state.tab >= 6) runCatching { gridFocus.requestFocus() }.isSuccess
                else false
            })
        AidCard(Modifier.align(Alignment.BottomCenter))
    }
}

// ---------- верхняя панель ----------

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TopBar(tab: Int, onTab: (Int) -> Unit, onSettings: () -> Unit, solid: Boolean = false, onDown: () -> Boolean = { false }, onFocus: () -> Unit = {}) {
    val state by AidEvents.state.collectAsState()
    val link by AidEvents.link.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(5_000) } }
    val online = link == AidEvents.Link.ONLINE && state != "offline"
    Box(Modifier.fillMaxWidth().height(if (solid) 84.dp else 60.dp).background(
        if (solid) Brush.verticalGradient(0f to Bg, .62f to Bg.copy(alpha = .97f), 1f to Bg.copy(alpha = 0f))
        else Brush.verticalGradient(listOf(Bg.copy(alpha = .92f), Bg.copy(alpha = 0f)))))
    Row(
        Modifier.fillMaxWidth().height(60.dp)
            .padding(horizontal = SIDE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Orb(26.dp, listening = state == "listening", on = online)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TABS.forEachIndexed { i, name ->
                Surface(
                    onClick = { onTab(i) },
                    modifier = Modifier.tap { onTab(i) }.onFocusChanged { if (it.isFocused) onFocus() }.onPreviewKeyEvent { e ->
                        e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && onDown()
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent, contentColor = if (i == tab) Ink else Mute,
                        focusedContainerColor = Ink, focusedContentColor = Bg),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                ) { Text(name, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)) }
            }
        }
        Spacer(Modifier.weight(1f))
        if (!online) Text("Аид не на связи", color = Dim, fontSize = 12.sp)
        Text(SimpleDateFormat("HH:mm", Locale("ru")).format(Date(now)), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Light)
        Surface(
            onClick = onSettings,
            modifier = Modifier.size(26.dp).tap(onSettings).onFocusChanged { if (it.isFocused) onFocus() },
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Surf2, contentColor = Mute, focusedContainerColor = Ink, focusedContentColor = Bg),
        ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("⚙", fontSize = 13.sp) } }
    }
}

/** Значок Аида: кольцо с точкой; «дышит», когда слушает. */
@Composable
fun Orb(size: Dp, listening: Boolean, on: Boolean = true) {
    val t = rememberInfiniteTransition(label = "orb")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "breath")
    val c = if (on) Accent else Dim
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        if (listening) drawCircle(Accent.copy(alpha = .22f * (1f - p)), radius = r + r * .45f * p)
        drawCircle(c, radius = r - 1.5.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        drawCircle(c, radius = r * .36f)
    }
}

// ---------- герой ----------

@Composable
fun Backdrop(tint: Color, image: String, modifier: Modifier) {
    val c by animateColorAsState(tint, tween(600), label = "backdrop")
    Box(modifier) {
        if (image.isBlank()) Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(
                listOf(c, lerp(c, Bg, .55f), Bg),
                center = Offset(size.width * .75f, size.height * .4f), radius = size.width * .55f))
        })
        else Crossfade(image, Modifier.fillMaxSize(), label = "backdrop-image") { url ->
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = .8f)
        }
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.horizontalGradient(0f to Bg, .32f to Bg.copy(alpha = .85f), .7f to Bg.copy(alpha = .1f), 1f to Bg.copy(alpha = 0f)))
            drawRect(Brush.verticalGradient(.55f to Bg.copy(alpha = 0f), 1f to Bg))
        })
    }
}

@Composable
fun HeroBlock(h: HeroView, index: Int, count: Int, first: FocusRequester = remember { FocusRequester() }, onFocus: () -> Unit = {}, onHero: (Int) -> Unit) {
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Column(Modifier.padding(start = SIDE, top = 45.dp).width(440.dp).height(290.dp)) {
        Text(h.source.uppercase(), color = Accent, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Text(h.title, color = Ink, fontSize = 42.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp, bottom = 9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            for (m in h.meta) {
                if (m.endsWith("+")) Text(m, color = Mute, fontSize = 9.5.sp,
                    modifier = Modifier.border(BorderStroke(1.dp, Dim), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp))
                else Text(m, color = Mute, fontSize = 12.sp)
            }
        }
        Text(h.desc, color = Color(0xFFCFCAC3), fontSize = 12.5.sp, lineHeight = 18.sp, maxLines = 3,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 11.dp))
        val labels = h.buttons
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            labels.forEachIndexed { i, (label, action) ->
                val edge = Modifier.onPreviewKeyEvent { e ->
                    when {
                        e.type != KeyEventType.KeyDown -> false
                        i == 0 && e.key == Key.DirectionLeft -> { onHero(index - 1); true }
                        i == labels.lastIndex && e.key == Key.DirectionRight -> { onHero(index + 1); true }
                        else -> false
                    }
                }
                val f = edge.onFocusChanged { if (it.isFocused) onFocus() }
                HeroButton(label, if (i == 0) f.focusRequester(first) else f) { action() }
            }
        }
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (count > 1) (0 until count).forEach { i ->
                Box(Modifier.size(width = if (i == index) 17.dp else 5.dp, height = 5.dp).clip(RoundedCornerShape(3.dp))
                    .background(if (i == index) Ink else Dim))
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HeroButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(7.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = .12f), contentColor = Ink,
            focusedContainerColor = Ink, focusedContentColor = Bg),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) { Text(text, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 17.dp, vertical = 9.dp)) }
}

// ---------- ряды ----------

@Composable
fun Shelf(title: String, content: LazyListScope.() -> Unit) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(title, color = Mute, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = SIDE, bottom = 4.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = SIDE, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(GAP),
            content = content,
        )
    }
}

private fun shade(c: Color) = Brush.linearGradient(listOf(c, lerp(c, Color.Black, .6f)))

@Composable
private fun Caption(title: String, sub: String) {
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .8f))))
            .padding(start = 10.dp, end = 10.dp, top = 20.dp, bottom = 12.dp),
    ) {
        Text(title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotBlank()) Text(sub, color = Color(0xFFBDB7AF), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Progress(p: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .25f))) {
        Box(Modifier.fillMaxWidth(p).height(2.5.dp).background(Accent))
    }
}

@Composable
fun WideCard(it: Item) {
    Tile({}, Modifier.width(200.dp).height(112.dp), radius = 8) {
        Box(Modifier.fillMaxSize().background(shade(it.tint)), contentAlignment = Alignment.BottomStart) {
            Caption(it.title, it.sub)
            it.progress?.let { p -> Progress(p, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 5.dp)) }
        }
    }
}

@Composable
fun PosterCard(it: Item) {
    Tile({}, Modifier.width(110.dp).height(165.dp), radius = 8) {
        Box(Modifier.fillMaxSize().background(shade(it.tint)), contentAlignment = Alignment.BottomStart) { Caption(it.title, "") }
    }
}

@Composable
fun ChannelCard(it: Channel) {
    Tile({}, Modifier.width(200.dp).height(112.dp), radius = 8) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 11.dp)) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(7.dp)).background(Surf2), contentAlignment = Alignment.Center) {
                Text(it.logo, color = Mute, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text(it.now, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(it.time, color = Mute, fontSize = 9.sp)
            Progress(it.progress, Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
fun AppCard(app: TvApp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val banner = remember(app.pkg) { app.banner?.toBitmap(320, 180)?.asImageBitmap() }
    val icon = remember(app.pkg) { if (banner == null) app.icon?.toBitmap(96, 96)?.asImageBitmap() else null }
    Tile(onClick, modifier.width(150.dp).height(84.dp), radius = 8) {
        if (banner != null) {
            Image(banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.let { Image(it, null, Modifier.size(32.dp)) }
                Spacer(Modifier.width(10.dp))
                Text(app.label, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Прокрутка без «опорной точки» Android TV: список двигается, только если элемент в фокусе не виден целиком. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val PlainScroll = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        return when {
            offset >= 0f && end <= containerSize -> 0f
            offset < 0f || size > containerSize -> offset
            else -> end - containerSize
        }
    }
}

/** Квадратная плитка с большим значком сервиса в начале ряда — открыть приложение целиком. */
@Composable
fun AppIconCard(app: TvApp?, onClick: () -> Unit, fallback: @Composable () -> Unit = {}) {
    val icon = remember(app?.pkg) { app?.icon?.toBitmap(192, 192)?.asImageBitmap() }
    Tile(onClick, Modifier.width(112.dp).height(112.dp), radius = 8) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, app?.label, Modifier.size(76.dp)) else fallback()
        }
    }
}

/** Значок YouTube, если приложения нет: красная плашка с белым треугольником. */
@Composable
fun YtLogo() {
    Canvas(Modifier.width(76.dp).height(54.dp)) {
        drawRoundRect(Color(0xFFFF0033), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height * .28f))
        val w = size.width; val hh = size.height
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * .40f, hh * .28f); lineTo(w * .66f, hh * .50f); lineTo(w * .40f, hh * .72f); close()
        }
        drawPath(p, Color.White)
    }
}

// ---------- Аид на экране ----------

/** Ответ Аида карточкой внизу (внутри Аид ТВ; поверх других приложений — AidOverlayService). */
@Composable
fun AidCard(modifier: Modifier) {
    val state by AidEvents.state.collectAsState()
    val turn by AidEvents.turn.collectAsState()
    var seen by remember { mutableLongStateOf(AidEvents.turn.value?.id ?: 0L) }
    var visible by remember { mutableStateOf(false) }
    val active = state == "listening" || state == "thinking" || state == "speaking"
    LaunchedEffect(active, turn) {
        val t = turn
        if (active) {
            visible = true
        } else if (t != null && t.id != seen && (t.assistant.isNotBlank() || t.alert)) {
            visible = true
            delay(9_000)
            seen = t.id
            visible = false
        } else {
            delay(1_500)
            visible = false
        }
    }
    val t = turn
    val head = when {
        state == "listening" -> "Слушаю…"
        t?.alert == true -> "Напоминание"
        !t?.user.isNullOrBlank() -> "«${t?.user}»"
        else -> "Аид"
    }
    val body = when {
        state == "listening" -> ""
        state == "thinking" && t?.assistant.isNullOrBlank() -> "Думаю…"
        else -> t?.assistant.orEmpty()
    }
    AnimatedVisibility(
        visible, modifier.padding(bottom = 32.dp),
        enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 },
    ) {
        Row(
            Modifier.width(550.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xF01C1B19))
                .padding(horizontal = 20.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(15.dp),
        ) {
            Orb(26.dp, listening = state == "listening")
            Column {
                Text(head, color = Accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (body.isNotBlank()) Text(body, color = Ink, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 4,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** «Смотреть» с баннера: сразу в плеер — с того места, где остановились (или с первой серии). */
suspend fun playNow(ctx: android.content.Context, k: KpItem) {
    try {
        val d = detailsOf(k)
        if (d.videos.isEmpty()) { android.widget.Toast.makeText(ctx, "Видео пока нет", android.widget.Toast.LENGTH_SHORT).show(); return }
        val r = d.resume ?: d.videos.first()
        PlayerActivity.play(ctx, d.item, d.videos, d.videos.indexOf(r))
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "${sourceName(k)}: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Списки вперемешку: первый из каждого, второй из каждого, … */
fun <T> mix(vararg lists: List<T>): List<T> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }

/** Ряды Plex на главной: недавно добавленные фильмы и сериалы или приглашение войти. */
fun LazyListScope.plexShelves(px: PlexRows?, onPlex: () -> Unit, onOpen: (KpItem) -> Unit) {
    when {
        px != null -> {
            if (px.movies.isNotEmpty()) item { Shelf("Plex · новые фильмы") { items(px.movies, key = { it.key }) { KpPosterCard(it) { onOpen(it) } } } }
            if (px.shows.isNotEmpty()) item { Shelf("Plex · новые сериалы") { items(px.shows, key = { it.key }) { KpPosterCard(it) { onOpen(it) } } } }
        }
        !Plex.loggedIn -> item { Shelf("Plex") { item { ConnectCard("Подключить Plex", "Вход по коду — и здесь появятся фильмы с вашего компьютера", onPlex) } } }
    }
}
