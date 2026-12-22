package com.noragami.aidtv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.draw.drawWithContent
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

// Размеры в dp (ТВ 1080p = 960×540 dp). Меню слева — как в Алиса ТВ: значки, а в фокусе раскрывается с подписями.
val RAIL = 60.dp
private val SIDE = 36.dp
private val HOME_START = RAIL + SIDE
private val GAP = 13.dp
private val HERO_H = 352.dp          // текст героя над первым рядом
private val ROW1_H = 154.dp          // первый ряд: карточка в фокусе растёт до 212 dp
val TABS = listOf("Поиск", "Главная", "Каналы", "Фильмы", "Сериалы", "Музыка", "История", "Игры", "Приложения")
private val ICONS = listOf(Glyph.Search, Glyph.Home, Glyph.Tv, Glyph.Movie, Glyph.Serial, Glyph.Music, Glyph.History, Glyph.Games, Glyph.Apps)
val Smooth = FastOutSlowInEasing
// карточки, уехавшие влево, гаснут под меню, а не торчат из-под значков
private fun Modifier.fadeUnderRail(): Modifier = this
    .graphicsLayer(compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val a = (HOME_START - 16.dp).toPx(); val b = (HOME_START - 6.dp).toPx()
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, a / size.width to Color.Transparent, b / size.width to Color.Black), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }
// прокрутка рядов — пружиной без отскока: цель пересчитывается каждый кадр, tween от этого «ползёт»
private val GLIDE = androidx.compose.animation.core.spring<Float>(dampingRatio = 1f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)

/** Что выбрано на главной — живёт дольше экрана (переживает «Назад» из карточки фильма). */
class HomeState {
    var tab by mutableIntStateOf(1)
    var hero by mutableIntStateOf(0)
    var homeKey by mutableIntStateOf(0)   // растёт на каждое нажатие «Домой» на пульте
    var railOpen by mutableStateOf(false) // фокус в меню слева
    var inHeroRow by mutableStateOf(false) // фокус в первом ряду главной
    var heroReqs: List<FocusRequester> = emptyList() // карточки первого ряда — вернуться из меню на выбранную
    var covered by mutableStateOf(false)   // поверх открыта карточка фильма или другой экран
    val settingsReq = FocusRequester() // «Настройки» в меню — сюда фокус после закрытия панели настроек
    val railReq = List(TABS.size) { FocusRequester() }
    val heroReq = FocusRequester()        // первая карточка первого ряда
    var tabAt = 0L                        // когда сменили вкладку: прежняя ещё гаснет, и фокус мог бы уйти на неё

    /** Открыть вкладку. Номер не из списка («нигде», «Настройки») не принимаем — на нём меню падало. */
    fun go(i: Int) {
        if (i !in TABS.indices || i == tab) return
        LastFocus.req = null
        tabAt = android.os.SystemClock.uptimeMillis()
        tab = i
    }
}

/** Большой фон и первый ряд главной: фильм kino.pub, Netflix, Plex, приглашение войти или пример. */
data class HeroView(
    val source: String, val title: String, val meta: List<String>, val desc: String,
    val tint: Color, val image: String, val buttons: List<Pair<String, () -> Unit>>,
    val open: () -> Unit = buttons.firstOrNull()?.second ?: {},
)

/** Ряды листаются так, что карточка в фокусе стоит на первом месте, — ряд плавно едет под ней. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
class StartScroll(private val startPx: Float) : androidx.compose.foundation.gestures.BringIntoViewSpec {
    @Suppress("OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = GLIDE
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - startPx
}

/** Главная по вертикали: ряд в фокусе встаёт под часы; в первом ряду — наверх, к герою (это делает сам ряд). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private class HomeScroll(private val state: HomeState, private val topPx: Float) : androidx.compose.foundation.gestures.BringIntoViewSpec {
    @Suppress("OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = GLIDE
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        if (state.inHeroRow) 0f else offset - topPx
}

private suspend fun toTop(list: androidx.compose.foundation.lazy.LazyListState) {
    if (list.firstVisibleItemIndex == 0) list.animateScrollBy(-list.firstVisibleItemScrollOffset.toFloat(), tween(420, easing = Smooth))
    else list.animateScrollToItem(0)
}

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
    // Аид ТВ — главный экран и живёт сутками: после фильма и при каждом возврате обновляем «Продолжить просмотр»
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val job = scope.launch { delay(2_500); launch { KinoStore.refresh() }; launch { PlexStore.refresh() } }  // плеер успевает отправить место
        onPauseOrDispose { job.cancel() }
    }
    // Netflix отвечает позже остальных: пока фокус в ряду, его карточки не вставляем — иначе OK попадает не на ту
    var contFocused by remember { mutableStateOf(false) }
    var nfShown by remember { mutableStateOf(nfCont) }
    LaunchedEffect(nfCont, contFocused) { if (!contFocused) nfShown = nfCont }
    val list = rememberLazyListState()
    val heroRow = rememberLazyListState()
    val gridFocus = remember { FocusRequester() }   // первая карточка «Игр» и «Приложений»
    val contentFocus = remember { FocusRequester() } // верхняя карточка на экране «Каналов», «Фильмов», «Сериалов»
    // «Домой» на пульте, когда Аид ТВ уже открыт: наверх «Главной», фокус на первую карточку
    LaunchedEffect(state.homeKey) {
        if (state.homeKey == 0) return@LaunchedEffect
        list.scrollToItem(0); heroRow.scrollToItem(0); state.hero = 0
        delay(300); runCatching { state.heroReq.requestFocus() }
    }
    // фон-герой гаснет, когда ряды поднимаются
    val fade by remember {
        derivedStateOf {
            if (list.firstVisibleItemIndex > 0) 0f
            else (1f - list.firstVisibleItemScrollOffset / 420f).coerceIn(0f, 1f)
        }
    }
    val launch = { app: TvApp -> Apps.launch(ctx, app.pkg) }
    val r = rows
    // свежее в медиатеке Plex — тоже в герои
    val pxHeroes = px?.movies.orEmpty().filter { it.wide.isNotBlank() }.take(3).map { k ->
        HeroView("plex · недавно добавлено", k.title, itemMeta(k), k.plot, Color(0xFF8A6A4A), k.wide,
            listOf("▶  Смотреть" to { scope.launch { playNow(ctx, k) }; Unit }), open = { onOpen(k) })
    }
    val heroes: List<HeroView> = when {
        r != null -> {
            // «горячее» kino.pub иногда приходит пустым — тогда берём новые фильмы, а не висим на «Загружаю…»
            val (label, src) = if (r.hot.isNotEmpty()) "kino.pub · горячее" to r.hot else "kino.pub · новые фильмы" to r.movies
            val kp = src.take(6).map { k ->
                HeroView(label, k.title, itemMeta(k), k.plot, Accent, k.wide.ifBlank { k.poster },
                    listOf("▶  Смотреть" to { scope.launch { playNow(ctx, k) }; Unit }), open = { onOpen(k) })
            }
            val nfh = nf?.heroes.orEmpty().map { x ->
                HeroView("netflix · новинки и популярное", x.item.title, x.meta, x.desc, Color(0xFF7A2A2A), x.image,
                    listOf("▶  Смотреть в Netflix" to { Netflix.open(ctx, x.item) }))
            }
            // вперемешку: kino.pub, Netflix, Plex, kino.pub, …
            mix(kp, nfh, pxHeroes).ifEmpty {
                listOf(HeroView("kino.pub", "Подборка пуста", emptyList(), "kino.pub не прислал новинок — нажмите, чтобы обновить.",
                    Color(0xFF4A6A7A), "", listOf("Обновить" to { scope.launch { KinoStore.load(force = true) }; Unit })))
            }
        }
        pxHeroes.isNotEmpty() && !KinoPub.loggedIn -> pxHeroes + HeroView("kino.pub", "Подключите kino.pub", emptyList(),
            "Войдите по коду — и здесь появятся новинки и «Продолжить просмотр» kino.pub.",
            Color(0xFF4A6A7A), "", listOf("Войти" to onLogin))
        KinoPub.loggedIn && error.isNotBlank() -> listOf(HeroView("kino.pub", "Не удалось загрузить", emptyList(),
            "kino.pub не ответил: $error. Нажмите, чтобы повторить.", Color(0xFF6A3A4A), "", listOf("Повторить" to { scope.launch { KinoStore.load(force = true) }; Unit })))
        KinoPub.loggedIn -> listOf(HeroView("kino.pub", "Загружаю…", emptyList(), "", Color(0xFF4A6A7A), "", emptyList()))
        else -> listOf(HeroView("kino.pub", "Подключите kino.pub", emptyList(),
            "Войдите по коду — и здесь появятся ваши фильмы, сериалы и «Продолжить просмотр».",
            Color(0xFF4A6A7A), "", listOf("Войти" to onLogin))) +
            Demo.heroes.map { d -> HeroView(d.source + " · пример", d.title, d.meta, d.desc, d.tint, "", listOf("▶  Смотреть" to { toastSoon(ctx) })) }
    }
    val hi = state.hero.mod(heroes.size)
    // пока фокус не в первом ряду, фон листается сам каждые 8 с (в первом ряду листает сам ряд — HeroRow)
    LaunchedEffect(hi, heroes.size, state.tab, state.inHeroRow, state.covered) {
        if (state.tab == 1 && !state.inHeroRow && !state.covered && heroes.size > 1) { delay(8_000); state.hero = hi + 1 }
    }
    // «Назад»: из содержимого — в меню слева; из меню — на «Главную».
    // Пока поверх открыта карточка фильма или настройки — «Назад» не наш: главная могла собраться заново
    // (после входа в Netflix и т. п.), и тогда её обработчик перехватывал бы «Назад» у карточки.
    BackHandler(enabled = !state.covered) {
        if (!state.railOpen) runCatching { state.railReq[state.tab].requestFocus() }
        else if (state.tab != 1) { state.go(1); runCatching { state.railReq[1].requestFocus() } }
    }
    // Из меню — на содержимое вкладки. Нужной карточки может не быть на экране (ряд прокручен, вкладка ещё
    // собирается), и тогда фокус молча остаётся в меню — поэтому пробуем, пока он правда не уйдёт.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val leaving = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    LaunchedEffect(state.tab) { LastFocus.req = null }   // карточка с прошлой вкладки
    val leaveRail: (Boolean) -> Unit = { toTop ->
        leaving[0]?.cancel()
        leaving[0] = scope.launch {
            delay((state.tabAt + 260 - android.os.SystemClock.uptimeMillis()).coerceIn(0, 260))
            // к первой карточке, как «Домой» на пульте: ряд, собравшись заново, сам ставит фокус на неё
            suspend fun top() { state.hero = 0; list.scrollToItem(0); heroRow.scrollToItem(0) }
            if (toTop && state.tab == 1) top()
            for (n in 0 until 10) {
                val right = { focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Right) }
                when {
                    // главная наверху — на карточку первого ряда, что выбрана сейчас
                    state.tab == 1 && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 60 -> if (state.heroReqs.isNotEmpty()) {
                        val i = state.hero.mod(state.heroReqs.size)
                        // фон листается сам, и карточка могла уехать за край ряда
                        if (n > 1 || heroRow.layoutInfo.visibleItemsInfo.none { it.index == i }) heroRow.scrollToItem(i)
                        runCatching { state.heroReqs[i].requestFocus() }
                    }
                    // главная прокручена — туда, где были; не вышло — вправо; совсем никак — наверх
                    state.tab == 1 -> when (n) {
                        0 -> runCatching { LastFocus.req?.requestFocus() }
                        1 -> right()
                        else -> top()
                    }
                    // поиск: на найденный фильм, где были, иначе — в строку ввода
                    state.tab == 0 -> if (n == 0 && LastFocus.req != null) runCatching { LastFocus.req?.requestFocus() } else runCatching { contentFocus.requestFocus() }
                    // сразу на карточки, а не на ближайший фильтр
                    n % 2 == 0 && state.tab >= 7 -> runCatching { gridFocus.requestFocus() }
                    n % 2 == 0 && state.tab in 2..5 -> runCatching { contentFocus.requestFocus() }
                    else -> right()
                }
                delay(80)
                if (!state.railOpen) break
            }
        }
    }
    val density = LocalDensity.current
    val colSpec = remember(density) { HomeScroll(state, with(density) { 84.dp.toPx() }) }

    Box(Modifier.fillMaxSize().background(Bg)) {
        androidx.compose.animation.AnimatedContent(state.tab, Modifier.fillMaxSize(), label = "tab",
            transitionSpec = {
                (fadeIn(tween(360, delayMillis = 60, easing = Smooth)) + slideInVertically(tween(420, easing = Smooth)) { it / 40 }) togetherWith
                    fadeOut(tween(180, easing = Smooth))
            }) { tab ->
            when (tab) {
                0 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { SearchScreen(onOpen, autoFocus = !state.railOpen, field = contentFocus) }
                1 -> Box(Modifier.fillMaxSize()) {
                    Backdrop(heroes[hi].tint, heroes[hi].image, Modifier.fillMaxSize().graphicsLayer { alpha = .25f + .75f * fade })
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides colSpec) {
                        val live = remember(tvList) { Iptv.homeRow() }
                        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 60.dp), modifier = Modifier.fadeUnderRail()) {
                            item { HeroInfo(heroes, hi, Modifier.graphicsLayer { alpha = fade }) }
                            item { HeroRow(heroes, state, heroRow) { scope.launch { toTop(list) } } }
                            item(key = "Приложения") { HomeShelf("Приложения") { items(homeApps, key = { it.pkg }) { AppCard(it) { launch(it) } }; item { EditAppsCard(onEditApps) } } }
                            if (live.isNotEmpty()) item(key = "Сейчас в эфире") { HomeShelf("Сейчас в эфире") { items(live, key = { it.key }) { ch -> TvChannelCard(ch, clock) { TvActivity.play(ctx, live, live.indexOf(ch)) } } } }
                            else item(key = "Сейчас в эфире · пример") { HomeShelf("Сейчас в эфире · пример") { items(Demo.channels) { ChannelCard(it) } } }
                            if (r != null) {
                                if (r.watching.isNotEmpty() || nfShown.isNotEmpty() || pxCont.isNotEmpty()) item(key = "Продолжить просмотр") { HomeShelf("Продолжить просмотр", Modifier.onFocusChanged { contFocused = it.hasFocus }) {
                                    // вперемешку: Plex, kino.pub, Netflix, Plex, …
                                    val mixed: List<Any> = mix(pxCont, r.watching, nfShown)
                                    items(mixed, key = { if (it is NfRecent) "nf" + it.id else "kp" + (it as KpItem).key }) { x ->
                                        if (x is NfRecent) NetflixCard(x) { Netflix.open(ctx, x) } else (x as KpItem).let { k -> KpWideCard(k) { onOpen(k) } }
                                    }
                                } }
                            } else if (pxCont.isNotEmpty()) item(key = "Продолжить просмотр") { HomeShelf("Продолжить просмотр") { items(pxCont, key = { it.key }) { k -> KpWideCard(k) { onOpen(k) } } } }
                            else item(key = "Продолжить просмотр · пример") { HomeShelf("Продолжить просмотр · пример") { items(Demo.resume) { WideCard(it) } } }
                            if (youtube.isNotEmpty()) item(key = "YouTube · новое в подписках") { HomeShelf("YouTube · новое в подписках") { item { AppIconCard(ytApp, { if (ytApp != null) launch(ytApp) else YouTube.openHome(ctx) }) { YtLogo() } }; items(youtube, key = { it.id }) { v -> YtCard(v) { YouTube.open(ctx, v) } } } }
                            else if (!ytOn && YouTube.configured) item(key = "YouTube") { HomeShelf("YouTube") { item { YtConnectCard(onYoutube) } } }
                            if (netflix.isNotEmpty()) item(key = "Netflix · ${Netflix.rowTitle}") { HomeShelf("Netflix · ${Netflix.rowTitle}") { nfApp?.let { a -> item { AppIconCard(a, { launch(a) }) } }; items(netflix, key = { it.id }) { r -> NetflixCard(r) { Netflix.open(ctx, r) } } } }
                            else if (!nfOn) item(key = "Netflix") { HomeShelf("Netflix") { item { ConnectCard("Подключить Netflix", "Войдите на netflix.com — и здесь появится подборка для вас", onNetflix) } } }
                            plexShelves(px, onPlex, onOpen)
                            if (r != null) {
                                if (r.movies.isNotEmpty()) item(key = "Новые фильмы") { HomeShelf("Новые фильмы") { items(r.movies, key = { it.id }) { KpPosterCard(it) { onOpen(it) } } } }
                                if (r.serials.isNotEmpty()) item(key = "Новые сериалы") { HomeShelf("Новые сериалы") { items(r.serials, key = { it.id }) { KpPosterCard(it) { onOpen(it) } } } }
                                if (r.popular.isNotEmpty()) item(key = "Популярные сериалы") { HomeShelf("Популярные сериалы") { items(r.popular, key = { it.id }) { KpPosterCard(it) { onOpen(it) } } } }
                            } else item(key = "Новинки kino.pub · пример") { HomeShelf("Новинки kino.pub · пример") { items(Demo.fresh) { PosterCard(it) } } }
                        }
                    }
                }
                2 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { ChannelsScreen(contentFocus) }
                3 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { CatalogScreen("movie", onOpen, contentFocus) }
                4 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { CatalogScreen("serial", onOpen, contentFocus) }
                5 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { MusicScreen(contentFocus) }
                6 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { HistoryScreen(onOpen) }
                7 -> Box(Modifier.fillMaxSize().padding(start = RAIL)) { GamesScreen(gridFocus) }
                // «Приложения и сервисы» — как в Алиса ТВ: заголовок слева сверху и крупные плитки
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(190.dp),
                    modifier = Modifier.padding(start = RAIL),
                    contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 28.dp, bottom = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text("Приложения и сервисы", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    gridItems(apps, key = { it.pkg }) {
                        AppCard(it, Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(if (it == apps.first()) Modifier.focusRequester(gridFocus) else Modifier), big = true) { launch(it) }
                    }
                }
            }
        }
        NavRail(state, onSettings, onStay = { leaving[0]?.cancel() }, onEnter = leaveRail)
        ClockPill(Modifier.align(Alignment.TopEnd))
        AidCard(Modifier.align(Alignment.BottomStart))
    }
}

/** Ряд главной: отступ слева — за меню. */
@Composable
fun androidx.compose.foundation.lazy.LazyItemScope.HomeShelf(title: String, modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) =
    // ряд проявляется, когда подгрузился, а ряды ниже плавно отъезжают, а не прыгают
    Box(modifier.animateItem(fadeInSpec = tween(450, easing = Smooth), placementSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
        fadeOutSpec = tween(200))) { Shelf(title, HOME_START, content) }

// ---------- меню слева ----------

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NavRail(state: HomeState, onSettings: () -> Unit, onStay: () -> Unit, onEnter: (Boolean) -> Unit) {
    var focused by remember { mutableIntStateOf(NONE) }
    val open = focused != NONE
    // сразу, а не со следующим кадром: иначе выход из меню решит, что фокус ещё здесь, и шагнёт дальше нужной карточки
    val onFocus = { i: Int, f: Boolean ->
        if (f) { focused = i; onStay() } else if (focused == i) focused = NONE
        state.railOpen = focused != NONE
    }
    // вкладка меняется, когда фокус задержался на пункте, — как в Алиса ТВ, без нажатия OK
    LaunchedEffect(focused) { 
        val i = focused   // за время паузы фокус мог уйти из меню
        if (i >= 0 && i != state.tab) { delay(260); if (focused == i) state.go(i) }
    }
    // меню само прячется, если в нём ничего не нажимают: фокус уходит на содержимое вкладки
    LaunchedEffect(focused, state.covered) {
        if (focused == NONE || state.covered) return@LaunchedEffect
        while (true) { delay(RAIL_IDLE_MS); onEnter(false) }   // не ушёл (вкладка ещё грузится) — попробуем снова
    }
    val shadeA by animateFloatAsState(if (open) 1f else 0f, tween(300, easing = Smooth), label = "rail-shade")
    Box(Modifier.fillMaxHeight().width(460.dp).graphicsLayer { alpha = shadeA }
        .background(Brush.horizontalGradient(0f to Bg.copy(alpha = .97f), .45f to Bg.copy(alpha = .88f), 1f to Bg.copy(alpha = 0f))))
    Box(Modifier.fillMaxHeight().width(120.dp).background(Brush.horizontalGradient(0f to Bg.copy(alpha = .7f), 1f to Bg.copy(alpha = 0f))))
    Column(
        Modifier.fillMaxHeight().padding(start = 12.dp, bottom = 18.dp)
            .focusProperties { enter = { state.railReq[state.tab] } }
            .focusGroup(),
    ) {
        Spacer(Modifier.weight(1f))
        TABS.forEachIndexed { i, name ->
            RailItem(name, ICONS[i], current = i == state.tab, open = open, req = state.railReq[i],
                onFocus = { f -> onFocus(i, f) },
                onEnter = { val same = state.tab == i; state.go(i); onEnter(!same) }, onClick = { state.go(i); onEnter(true) })   // OK на «Главной» — наверх
        }
        Spacer(Modifier.weight(1.3f))
        RailItem("Настройки", Glyph.Gear, current = false, open = open, req = state.settingsReq,
            onFocus = { f -> onFocus(SETTINGS, f) },
            onEnter = { onEnter(false) }, onClick = onSettings)
        val aid by AidEvents.state.collectAsState()
        val link by AidEvents.link.collectAsState()
        Box(Modifier.padding(start = 9.dp, top = 10.dp)) { Orb(20.dp, listening = aid == "listening", on = link == AidEvents.Link.ONLINE) }
    }
}

private const val NONE = -2
private const val RAIL_IDLE_MS = 5_000L   // через сколько меню прячется само
private const val SETTINGS = -1

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RailItem(name: String, icon: Glyph, current: Boolean, open: Boolean, req: FocusRequester,
                     onFocus: (Boolean) -> Unit, onEnter: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.padding(vertical = 2.dp).focusRequester(req)
            .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
            .onPreviewKeyEvent { e -> (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight).also { if (it) onEnter() } }
            .tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = if (current) Ink else Mute,
            focusedContainerColor = Color.White.copy(alpha = .13f), focusedContentColor = Ink),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            NavGlyph(icon, if (current || focused) Ink else Mute, Modifier.size(18.dp))
            AnimatedVisibility(open,
                enter = fadeIn(tween(220, delayMillis = 60)) + expandHorizontally(tween(280, easing = Smooth)),
                exit = fadeOut(tween(120)) + shrinkHorizontally(tween(240, easing = Smooth))) {
                Text(name, fontSize = 15.sp, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
                    modifier = Modifier.padding(start = 14.dp, end = 10.dp))
            }
        }
    }
}

enum class Glyph { Search, Home, Tv, Movie, Serial, Music, History, Games, Apps, Gear, Wifi, Orb, Chevron, Play, Lines, Info }

/** Значки меню — тонкой линией, рисуются сами (без библиотеки иконок). */
@Composable
fun NavGlyph(g: Glyph, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val sw = 1.6.dp.toPx()
        val st = Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(w * x, h * y)
        fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) = drawRoundRect(color, p(l, t),
            androidx.compose.ui.geometry.Size(w * (r - l), h * (b - t)), androidx.compose.ui.geometry.CornerRadius(w * rad), style = st)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, p(x1, y1), p(x2, y2), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        when (g) {
            Glyph.Search -> { drawCircle(color, w * .31f, p(.43f, .43f), style = st); line(.66f, .66f, .9f, .9f) }
            Glyph.Home -> drawPath(androidx.compose.ui.graphics.Path().apply {
                moveTo(w * .1f, h * .5f); lineTo(w * .5f, h * .13f); lineTo(w * .9f, h * .5f)
                moveTo(w * .22f, h * .4f); lineTo(w * .22f, h * .88f); lineTo(w * .78f, h * .88f); lineTo(w * .78f, h * .4f)
            }, color, style = st)
            Glyph.Tv -> { rr(.07f, .18f, .93f, .74f, .1f); line(.34f, .89f, .66f, .89f) }
            Glyph.Movie -> {
                rr(.08f, .16f, .92f, .84f, .14f)
                drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * .42f, h * .35f); lineTo(w * .66f, h * .5f); lineTo(w * .42f, h * .65f); close() }, color)
            }
            Glyph.Music -> {
                drawCircle(color, w * .14f, p(.3f, .76f), style = st); drawCircle(color, w * .14f, p(.76f, .66f), style = st)
                line(.44f, .76f, .44f, .2f); line(.9f, .66f, .9f, .12f); line(.44f, .2f, .9f, .12f); line(.44f, .34f, .9f, .26f)
            }
            Glyph.Serial -> { rr(.08f, .32f, .92f, .88f, .12f); line(.22f, .17f, .78f, .17f) }
            Glyph.History -> { drawCircle(color, w * .4f, p(.5f, .5f), style = st); line(.5f, .5f, .5f, .28f); line(.5f, .5f, .66f, .6f) }
            Glyph.Games -> {
                rr(.05f, .27f, .95f, .77f, .22f); line(.22f, .52f, .4f, .52f); line(.31f, .43f, .31f, .61f)
                drawCircle(color, w * .045f, p(.66f, .46f)); drawCircle(color, w * .045f, p(.77f, .58f))
            }
            Glyph.Apps -> { rr(.1f, .1f, .44f, .44f, .08f); rr(.56f, .1f, .9f, .44f, .08f); rr(.1f, .56f, .44f, .9f, .08f); rr(.56f, .56f, .9f, .9f, .08f) }
            Glyph.Gear -> {
                drawCircle(color, w * .15f, p(.5f, .5f), style = st)
                drawCircle(color, w * .31f, p(.5f, .5f), style = st)
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
                    line(.5f + .31f * c, .5f + .31f * s, .5f + .45f * c, .5f + .45f * s)
                }
            }
            Glyph.Wifi -> {
                for (r in listOf(.2f, .4f, .6f)) drawArc(color, 225f, 90f, false, p(.5f - r, .8f - r), androidx.compose.ui.geometry.Size(w * 2 * r, h * 2 * r), style = st)
                drawCircle(color, w * .06f, p(.5f, .8f))
            }
            Glyph.Orb -> { drawCircle(color, w * .42f, p(.5f, .5f), style = st); drawCircle(color, w * .15f, p(.5f, .5f)) }
            Glyph.Chevron -> { line(.32f, .12f, .7f, .5f); line(.7f, .5f, .32f, .88f) }
            Glyph.Play -> {
                drawCircle(color, w * .42f, p(.5f, .5f), style = st)
                drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * .42f, h * .34f); lineTo(w * .67f, h * .5f); lineTo(w * .42f, h * .66f); close() }, color)
            }
            Glyph.Lines -> { for (y in listOf(.25f, .5f, .75f)) { drawCircle(color, w * .055f, p(.14f, y)); line(.32f, y, .9f, y) } }
            Glyph.Info -> { drawCircle(color, w * .42f, p(.5f, .5f), style = st); drawCircle(color, w * .055f, p(.5f, .3f)); line(.5f, .45f, .5f, .72f) }
        }
    }
}

/** Часы справа вверху — в тёмной «таблетке»; рядом — если нет связи с сервером Аида (колонка тут ни при чём). */
@Composable
fun ClockPill(modifier: Modifier) {
    val link by AidEvents.link.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(5_000) } }
    val online = link == AidEvents.Link.ONLINE
    Row(
        modifier.padding(top = 16.dp, end = 24.dp).clip(RoundedCornerShape(50)).background(Color(0xD0141416))
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!online) Text("Аид не на связи", color = Dim, fontSize = 11.sp)
        Text(SimpleDateFormat("HH:mm", Locale("ru")).format(Date(now)), color = Ink, fontSize = 14.sp)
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

/** Фон на весь экран: кадр выбранного фильма плавно сменяется, снизу и слева затемнён под ряды и меню. */
@Composable
fun Backdrop(tint: Color, image: String, modifier: Modifier) {
    val c by animateColorAsState(tint, tween(700), label = "backdrop")
    Box(modifier) {
        Crossfade(image, Modifier.fillMaxSize(), animationSpec = tween(700, easing = Smooth), label = "backdrop-image") { url ->
            if (url.isBlank()) Box(Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.radialGradient(
                    listOf(c, lerp(c, Bg, .6f), Bg),
                    center = Offset(size.width * .62f, size.height * .3f), radius = size.width * .6f))
            })
            else AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Bg.copy(alpha = .22f))
            drawRect(Brush.verticalGradient(0f to Bg.copy(alpha = .5f), .2f to Bg.copy(alpha = 0f), .5f to Bg.copy(alpha = .22f), .72f to Bg.copy(alpha = .9f), 1f to Bg))
            drawRect(Brush.horizontalGradient(0f to Bg.copy(alpha = .75f), .24f to Bg.copy(alpha = 0f)))
        })
    }
}

/** Название, оценки и описание того, что выбрано в первом ряду, — по центру, плавной сменой. */
@Composable
fun HeroInfo(heroes: List<HeroView>, index: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(HERO_H).padding(start = RAIL), contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(
            index.coerceIn(0, heroes.lastIndex),
            transitionSpec = {
                (fadeIn(tween(450, delayMillis = 120, easing = Smooth)) + slideInVertically(tween(450, delayMillis = 120, easing = Smooth)) { it / 14 }) togetherWith
                    fadeOut(tween(220, easing = Smooth))
            },
            label = "hero-info",
        ) { i ->
            val h = heroes[i]
            Column(Modifier.padding(top = 34.dp).width(620.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(h.source.uppercase(), color = Color.White.copy(alpha = .7f), fontSize = 10.sp, letterSpacing = 1.6.sp)
                Text(h.title, color = Color.White, fontSize = 40.sp, lineHeight = 43.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp, bottom = 10.dp))
                if (h.meta.isNotEmpty()) Text(h.meta.joinToString("  ·  "), color = Color.White.copy(alpha = .78f), fontSize = 13.sp, maxLines = 1)
                if (h.desc.isNotBlank()) Text(h.desc, color = Color.White.copy(alpha = .86f), fontSize = 14.sp, lineHeight = 20.sp, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp).width(540.dp))
            }
        }
    }
}

/** Первый ряд главной: в фокусе — карточка крупнее, фон и текст сверху — её. Номера — как в Алиса ТВ. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HeroRow(heroes: List<HeroView>, state: HomeState, row: androidx.compose.foundation.lazy.LazyListState, onEnter: () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density) { StartScroll(with(density) { HOME_START.toPx() }) }
    LaunchedEffect(Unit) { if (!state.railOpen) { delay(80); runCatching { state.heroReq.requestFocus() } } }
    val reqs = remember(heroes.size) { List(heroes.size) { if (it == 0) state.heroReq else FocusRequester() } }
    state.heroReqs = reqs
    // фокус в первом ряду и пульт молчит 8 с — сами переходим на следующую карточку, с последней — на первую
    LaunchedEffect(state.hero, state.inHeroRow, heroes.size) {
        if (!state.inHeroRow || heroes.size < 2) return@LaunchedEffect
        delay(8_000)
        val next = (state.hero.mod(heroes.size) + 1) % heroes.size
        if (next == 0) row.animateScrollToItem(0)
        runCatching { reqs[next].requestFocus() }
    }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec) {
        LazyRow(
            state = row,
            modifier = Modifier.fillMaxWidth().height(ROW1_H)
                .onFocusChanged { f -> if (f.hasFocus && !state.inHeroRow) onEnter(); state.inHeroRow = f.hasFocus }
                // «влево» с любой карточки первого ряда — сразу в меню, не перелистывая карточки назад
                .onPreviewKeyEvent { e ->
                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft &&
                        runCatching { state.railReq[state.tab].requestFocus() }.isSuccess
                }
                .focusGroup(),
            contentPadding = PaddingValues(start = HOME_START, end = SIDE, top = 12.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(GAP),
            verticalAlignment = Alignment.Bottom,
        ) {
            itemsIndexed(heroes) { i, h ->
                HeroCard(h, i + 1, Modifier.focusRequester(reqs[i])) { state.hero = i }
            }
        }
    }
}

@Composable
private fun HeroCard(h: HeroView, number: Int, modifier: Modifier, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val w by animateDpAsState(if (focused) 212.dp else 156.dp, tween(300, easing = Smooth), label = "hero-card")
    Tile(h.open, modifier.width(w).height(w * 9 / 16).onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }, radius = 12, scale = 1f) {
        Box(Modifier.fillMaxSize().background(shade(h.tint))) {
            if (h.image.isNotBlank()) AsyncImage(h.image, h.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(h.title, color = Color.White, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp))
            Text("$number", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 6.dp, vertical = 1.dp))
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HeroButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = .13f), contentColor = Ink,
            focusedContainerColor = Color.White, focusedContentColor = Color(0xFF111114)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) { Text(text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) }
}

// ---------- ряды ----------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Shelf(title: String, start: Dp = 48.dp, content: LazyListScope.() -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, start) { StartScroll(with(density) { start.toPx() }) }
    Column(Modifier.padding(bottom = 6.dp)) {
        Text(title, color = Ink.copy(alpha = .92f), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = start, bottom = 2.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec) {
            LazyRow(
                contentPadding = PaddingValues(start = start, end = start, top = 10.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(GAP),
                content = content,
            )
        }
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
    Tile({}, Modifier.width(200.dp).height(112.dp), radius = 10) {
        Box(Modifier.fillMaxSize().background(shade(it.tint)), contentAlignment = Alignment.BottomStart) {
            Caption(it.title, it.sub)
            it.progress?.let { p -> Progress(p, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 5.dp)) }
        }
    }
}

@Composable
fun PosterCard(it: Item) {
    Tile({}, Modifier.width(110.dp).height(165.dp), radius = 10) {
        Box(Modifier.fillMaxSize().background(shade(it.tint)), contentAlignment = Alignment.BottomStart) { Caption(it.title, "") }
    }
}

@Composable
fun ChannelCard(it: Channel) {
    Tile({}, Modifier.width(200.dp).height(112.dp), radius = 10) {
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
fun AppCard(app: TvApp, modifier: Modifier = Modifier, big: Boolean = false, onClick: () -> Unit) {
    val banner = remember(app.pkg) { app.banner?.toBitmap(320, 180)?.asImageBitmap() }
    val icon = remember(app.pkg) { if (banner == null) app.icon?.toBitmap(144, 144)?.asImageBitmap() else null }
    Tile(onClick, modifier.width(150.dp).height(84.dp), radius = if (big) 14 else 10, scale = if (big) 1.06f else 1.1f) {
        when {
            banner != null -> Image(banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            // крупная плитка: значок по центру, название под ним
            big -> Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                icon?.let { Image(it, null, Modifier.size(44.dp)) }
                Spacer(Modifier.height(10.dp))
                Text(app.label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            else -> Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.let { Image(it, null, Modifier.size(32.dp)) }
                Spacer(Modifier.width(10.dp))
                Text(app.label, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Квадратная плитка с большим значком сервиса в начале ряда — открыть приложение целиком. */
@Composable
fun AppIconCard(app: TvApp?, onClick: () -> Unit, fallback: @Composable () -> Unit = {}) {
    val icon = remember(app?.pkg) { app?.icon?.toBitmap(192, 192)?.asImageBitmap() }
    Tile(onClick, Modifier.width(112.dp).height(112.dp), radius = 10) {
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
    // как ответ Алисы на ТВ: карточка слева внизу, над значком Аида в меню; сверху серым — что сказали
    AnimatedVisibility(
        visible, modifier.padding(start = 14.dp, bottom = 50.dp),
        enter = fadeIn(tween(220)) + slideInVertically(tween(320, easing = Smooth)) { it / 4 },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(260, easing = Smooth)) { it / 4 },
    ) {
        Column(
            Modifier.width(440.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF2141416))
                .border(1.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Text(head, color = Mute, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (body.isNotBlank()) Text(body, color = Ink, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 5,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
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
            if (px.movies.isNotEmpty()) item(key = "Plex · новые фильмы") { HomeShelf("Plex · новые фильмы") { items(px.movies, key = { it.key }) { KpPosterCard(it) { onOpen(it) } } } }
            if (px.shows.isNotEmpty()) item(key = "Plex · новые сериалы") { HomeShelf("Plex · новые сериалы") { items(px.shows, key = { it.key }) { KpPosterCard(it) { onOpen(it) } } } }
        }
        !Plex.loggedIn -> item(key = "Plex") { HomeShelf("Plex") { item { ConnectCard("Подключить Plex", "Вход по коду — и здесь появятся фильмы с вашего компьютера", onPlex) } } }
    }
}
