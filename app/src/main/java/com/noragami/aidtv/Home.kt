package com.noragami.aidtv

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.lazy.grid.items as gridItems

// Размеры — из макета 1920×1080 (design/home.html), поделённые на 2: на ТВ 1080p это 960×540 dp.
private val SIDE = 48.dp
private val GAP = 13.dp
private val TABS = listOf("Главная", "Фильмы", "Сериалы", "Каналы", "Приложения")

@Composable
fun HomeScreen(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var hero by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    LaunchedEffect(Unit) { apps = Apps.list(ctx) }
    val list = rememberLazyListState()
    // фон-герой гаснет, когда ряды поднимаются
    val fade by remember {
        derivedStateOf {
            if (list.firstVisibleItemIndex > 0) 0f
            else (1f - list.firstVisibleItemScrollOffset / 500f).coerceIn(0f, 1f)
        }
    }
    val launch = { app: TvApp -> Apps.launch(ctx, app.pkg) }

    Box(Modifier.fillMaxSize().background(Bg)) {
        if (tab == 0) {
            Backdrop(Demo.heroes[hero].tint, Modifier.fillMaxWidth().height(380.dp).graphicsLayer { alpha = fade })
            LazyColumn(state = list, contentPadding = PaddingValues(top = 60.dp, bottom = 48.dp)) {
                item { HeroBlock(hero) { hero = (it + Demo.heroes.size) % Demo.heroes.size } }
                item { Shelf("Продолжить просмотр") { items(Demo.resume) { WideCard(it) } } }
                item { Shelf("Приложения") { items(apps, key = { it.pkg }) { AppCard(it) { launch(it) } } } }
                item { Shelf("Сейчас в эфире") { items(Demo.channels) { ChannelCard(it) } } }
                item { Shelf("Новинки kino.pub") { items(Demo.fresh) { PosterCard(it) } } }
            }
        } else if (tab == 4) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 80.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(GAP),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) { gridItems(apps, key = { it.pkg }) { AppCard(it) { launch(it) } } }
        } else {
            Box(Modifier.fillMaxSize().padding(top = 60.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (tab == 3) "Каналы появятся, когда подключим IPTV-плейлист"
                    else "Фильмы и сериалы появятся, когда подключим kino.pub и Plex",
                    color = Mute, fontSize = 15.sp,
                )
            }
        }
        TopBar(tab, onTab = { tab = it }, onSettings = onSettings, solid = tab != 0 || fade < .98f)
        AidCard(Modifier.align(Alignment.BottomCenter))
    }
}

// ---------- верхняя панель ----------

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TopBar(tab: Int, onTab: (Int) -> Unit, onSettings: () -> Unit, solid: Boolean = false) {
    val state by AidEvents.state.collectAsState()
    val link by AidEvents.link.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(5_000) } }
    val online = link == AidEvents.Link.ONLINE && state != "offline"
    Row(
        Modifier.fillMaxWidth().height(60.dp)
            .background(if (solid) Brush.verticalGradient(listOf(Bg, Bg)) else Brush.verticalGradient(listOf(Bg.copy(alpha = .92f), Bg.copy(alpha = 0f))))
            .padding(horizontal = SIDE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Orb(26.dp, listening = state == "listening", on = online)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TABS.forEachIndexed { i, name ->
                Surface(
                    onClick = { onTab(i) },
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
            modifier = Modifier.size(26.dp),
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
fun Backdrop(tint: Color, modifier: Modifier) {
    val c by animateColorAsState(tint, tween(600), label = "backdrop")
    Box(modifier.drawBehind {
        drawRect(Brush.radialGradient(
            listOf(c, lerp(c, Bg, .55f), Bg),
            center = Offset(size.width * .75f, size.height * .4f), radius = size.width * .55f))
        drawRect(Brush.horizontalGradient(0f to Bg, .32f to Bg.copy(alpha = .85f), .7f to Bg.copy(alpha = .1f), 1f to Bg.copy(alpha = 0f)))
        drawRect(Brush.verticalGradient(.55f to Bg.copy(alpha = 0f), 1f to Bg))
    })
}

@Composable
fun HeroBlock(index: Int, onHero: (Int) -> Unit) {
    val ctx = LocalContext.current
    val h = Demo.heroes[index]
    val first = remember { FocusRequester() }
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
        val labels = listOf("▶  Смотреть", "Трейлер", "＋  В закладки")
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            labels.forEachIndexed { i, label ->
                val edge = Modifier.onPreviewKeyEvent { e ->
                    when {
                        e.type != KeyEventType.KeyDown -> false
                        i == 0 && e.key == Key.DirectionLeft -> { onHero(index - 1); true }
                        i == labels.lastIndex && e.key == Key.DirectionRight -> { onHero(index + 1); true }
                        else -> false
                    }
                }
                HeroButton(label, if (i == 0) edge.focusRequester(first) else edge) {
                    Toast.makeText(ctx, "Это пример — kino.pub подключим на следующем этапе", Toast.LENGTH_SHORT).show()
                }
            }
        }
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Demo.heroes.indices.forEach { i ->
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
        modifier = modifier,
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
fun AppCard(app: TvApp, onClick: () -> Unit) {
    val banner = remember(app.pkg) { app.banner?.toBitmap(320, 180)?.asImageBitmap() }
    val icon = remember(app.pkg) { if (banner == null) app.icon?.toBitmap(96, 96)?.asImageBitmap() else null }
    Tile(onClick, Modifier.width(150.dp).height(84.dp), radius = 8) {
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
