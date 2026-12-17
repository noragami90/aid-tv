package com.noragami.aidtv

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.items as gridItems

/** Текущее время, обновляется раз в 30 с — для «что сейчас в эфире». */
@Composable
fun rememberClock(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) { delay(30_000); value = System.currentTimeMillis() }
}

@Composable
fun TvLogo(ch: TvChannel, size: Int = 32) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(7.dp)).background(Surf2), contentAlignment = Alignment.Center) {
        if (ch.logo.isNotBlank()) AsyncImage(ch.logo, ch.name, Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit)
        else Text(ch.name.take(3), color = Mute, fontSize = (size / 3.2).sp, fontWeight = FontWeight.Bold)
    }
}

/** Круглое лого канала — как в Алиса ТВ. */
@Composable
fun TvRoundLogo(ch: TvChannel, size: Int = 34) {
    Box(Modifier.size(size.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Surf2), contentAlignment = Alignment.Center) {
        if (ch.logo.isNotBlank()) AsyncImage(ch.logo, ch.name, Modifier.fillMaxSize().padding((size * .17f).dp), contentScale = ContentScale.Fit)
        else Text(ch.name.take(2), color = Mute, fontSize = (size / 3.1).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun TvChannelCard(ch: TvChannel, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val epg by Iptv.epg.collectAsState()
    val prog = remember(epg, now, ch.key) { Iptv.now(ch, now) }
    val art by produceState<String?>(null, prog?.title) { value = prog?.let { Iptv.art(it) } }
    Tile(onClick, modifier.width(200.dp).height(112.dp), radius = 10) {
        art?.let {
            AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = .35f), Color.Black.copy(alpha = .88f)))))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvLogo(ch)
                Spacer(Modifier.width(9.dp))
                Text(ch.name, color = Mute, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            Text(prog?.title ?: ch.name, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (prog != null) {
                Text("${hhmm(prog.start)} – ${hhmm(prog.stop)}", color = Mute, fontSize = 9.sp)
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .25f))) {
                    Box(Modifier.fillMaxWidth(prog.progress(now)).height(2.5.dp).background(Accent))
                }
            } else Text(ch.group, color = Dim, fontSize = 9.sp)
        }
    }
}

/** Сколько осталось до конца передачи: «Ещё 50 мин», «Ещё 1 ч 23 мин». */
fun remainText(p: Prog, now: Long): String {
    val left = ((p.stop - now) / 60_000).coerceAtLeast(0)
    val h = left / 60; val m = left % 60
    return when { left == 0L -> "Заканчивается"; h == 0L -> "Ещё $m мин"; m == 0L -> "Ещё $h ч"; else -> "Ещё $h ч $m мин" }
}

/** Приглушённый цвет канала (по имени) — для верха карточки, если нет кадра передачи. */
private fun channelTint(ch: TvChannel): Color =
    Color.hsv(((ch.name.hashCode() and 0x7fffffff) % 360).toFloat(), .38f, .40f)

/**
 * Карточка сетки «Каналы» — как в Алиса ТВ: сверху кадр передачи (или цвет канала), по центру круглое лого
 * и крупное название, внизу «Ещё N мин», что идёт и полоска прогресса; номер канала в углу.
 */
@Composable
fun TvChannelTile(ch: TvChannel, number: Int, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val epg by Iptv.epg.collectAsState()
    val prog = remember(epg, now, ch.key) { Iptv.now(ch, now) }
    val art by produceState<String?>(null, prog?.title) { value = prog?.let { Iptv.art(it) } }
    Tile(onClick, modifier.fillMaxWidth().height(182.dp), radius = 12, scale = 1.06f) {
        Box(Modifier.fillMaxSize()) {
            // верх карточки: кадр передачи плавно уходит в тёмный низ
            Box(Modifier.fillMaxWidth().height(80.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(channelTint(ch), Surf)))) {
                art?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Transparent, .55f to Color.Transparent, 1f to Surf)))
            }
            Text("$number", color = Ink, fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(5.dp))
                    .background(Color.Black.copy(alpha = .5f)).padding(horizontal = 5.dp, vertical = 1.dp))
            Column(Modifier.fillMaxSize().padding(top = 58.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TvRoundLogo(ch, 40)
                Text(ch.name, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 11.dp, end = 11.dp, bottom = 10.dp)) {
                if (prog != null) {
                    Text(remainText(prog, now), color = Mute, fontSize = 8.5.sp, maxLines = 1)
                    Text(prog.title, color = Ink, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .22f))) {
                        Box(Modifier.fillMaxWidth(prog.progress(now)).height(2.5.dp).background(Accent))
                    }
                } else Text(ch.group, color = Dim, fontSize = 9.sp, maxLines = 1)
            }
        }
    }
}

/** Категории каналов — те же, что во вкладке «Каналы» и в панели каналов плеера. */
fun channelGroups(all: List<TvChannel>) = listOf("Недавние", "Все") + all.map { it.group }.distinct()

fun channelsIn(ctx: android.content.Context, all: List<TvChannel>, group: String) = when (group) {
    "Все" -> all.filter { it.group != Iptv.ADULT }
    "Недавние" -> Iptv.homeRow(40).filter { it.key in Prefs(ctx).recentChannels }
    else -> all.filter { it.group == group }
}

@Composable
fun ChannelsScreen(entry: androidx.compose.ui.focus.FocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }) {
    val ctx = LocalContext.current
    val all by Iptv.channels.collectAsState()
    val status by Iptv.status.collectAsState()
    val epgStatus by Iptv.epgStatus.collectAsState()
    val now by rememberClock()
    LaunchedEffect(Unit) { Iptv.load() }
    val groups = remember(all) { channelGroups(all) }
    var group by rememberSaveable { mutableStateOf(if (Prefs(ctx).recentChannels.isNotEmpty()) "Недавние" else "Все") }
    val shown = remember(all, group) { channelsIn(ctx, all, group) }
    // номер канала — его место в общем списке, как кнопки на пульте
    val numbers = remember(all) { channelsIn(ctx, all, "Все").withIndex().associate { it.value.key to it.index + 1 } }
    if (!Iptv.configured) {
        Box(Modifier.fillMaxSize().padding(top = 60.dp, start = 48.dp, end = 48.dp), contentAlignment = Alignment.Center) {
            Text("Плейлист не задан. Вставьте ссылку на плейлист M3U в Настройках → IPTV.", color = Mute, fontSize = 15.sp)
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(top = 60.dp)) {
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(groups) { g -> Pill(g, g == group) { group = g } }
        }
        val note = status.ifBlank { epgStatus }
        when {
            note.isNotBlank() -> Text(note, color = Mute, fontSize = 12.sp, modifier = Modifier.padding(start = 48.dp, top = 8.dp))
            shown.isEmpty() && group == "Недавние" -> Text("Здесь появятся каналы, которые вы включали", color = Mute, fontSize = 13.sp, modifier = Modifier.padding(48.dp))
        }
        val grid = rememberLazyGridState()
        LaunchedEffect(group) { grid.scrollToItem(0) }
        // «вниз» с последнего ряда — по кругу к первому каналу (а не листать весь список вверх)
        val first = remember { androidx.compose.ui.focus.FocusRequester() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var focused by remember { mutableStateOf(-1) }
        val firstSeen by remember { androidx.compose.runtime.derivedStateOf { grid.firstVisibleItemIndex } }
        LazyVerticalGrid(
            state = grid,
            modifier = Modifier.onPreviewKeyEvent { e ->
                if (e.key != androidx.compose.ui.input.key.Key.DirectionDown || e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown)
                    return@onPreviewKeyEvent false
                val seen = grid.layoutInfo.visibleItemsInfo
                val lastRow = seen.firstOrNull { it.index == shown.lastIndex }?.row
                val atBottom = lastRow != null && seen.firstOrNull { it.index == focused }?.row == lastRow
                if (atBottom) scope.launch { grid.scrollToItem(0); delay(60); runCatching { first.requestFocus() } }
                atBottom
            },
            columns = GridCells.Fixed(4),   // как в Алиса ТВ: четыре почти квадратные карточки в ряд
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 14.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            gridItems(shown, key = { it.key }) { ch ->
                val i = shown.indexOf(ch)
                TvChannelTile(ch, numbers[ch.key] ?: (i + 1), now, Modifier.onFocusChanged { if (it.hasFocus) focused = i }
                    .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                    .then(if (i == firstSeen) Modifier.focusRequester(entry) else Modifier)) { TvActivity.play(ctx, shown, i, group) }
            }
        }
    }
}
