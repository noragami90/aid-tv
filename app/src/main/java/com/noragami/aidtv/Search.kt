package com.noragami.aidtv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

// Поиск — как «Найдётся всё» в Алиса ТВ: строка запроса по центру сверху, под ней
// подсказки и экранная клавиатура (ЙЦУКЕН, QWERTY, цифры), ниже — найденное. Системная клавиатура не нужна.

private val RU = listOf("ЙЦУКЕНГШЩЗХЪ", "ФЫВАПРОЛДЖЭ", "ЯЧСМИТЬБЮ")
private val EN = listOf("QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM")
private val NUM = listOf("1234567890", "-:.,!?'&")
private val OnWhiteKey = Color(0xFF111114)

@Composable
fun SearchScreen(onOpen: (KpItem) -> Unit, autoFocus: Boolean = true, field: FocusRequester = remember { FocusRequester() }) {
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<KpItem>()) }
    var status by remember { mutableStateOf("") }
    var now by remember { mutableIntStateOf(0) } // «Найти» — искать сразу, без паузы
    val firstFound = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    val asked = remember { intArrayOf(0) }              // какое нажатие «Найти» уже выполнено
    var toResults by remember { mutableStateOf(false) } // «Найти» или подсказка — фокус на найденное
    val home by KinoStore.rows.collectAsState()
    val plex by PlexStore.rows.collectAsState()
    val hints = remember(q, found, home, plex) {
        // недосмотренное — первым, потом найденное и то, что уже загружено для главной
        val known = home?.watching.orEmpty() + plex?.cont.orEmpty() + found +
            home?.run { hot + movies + serials + popular }.orEmpty() + plex?.run { movies + shows }.orEmpty()
        hintsFor(q, known.map { it.title } + known.map { it.original })
    }
    LaunchedEffect(q, now) {
        val atOnce = now != asked[0]
        asked[0] = now
        if (q.trim().length < 2) { found = emptyList(); status = ""; return@LaunchedEffect }
        if (!atOnce) delay(400)
        status = "Ищу…"
        try {
            found = searchAll(q.trim())
            grid.scrollToItem(0)
            status = if (found.isEmpty()) "Ничего не нашлось" else ""
        } catch (e: kotlinx.coroutines.CancellationException) { throw e   // набирают дальше
        } catch (e: Exception) { status = "Поиск не удался: ${e.message}" }
        if (toResults) { toResults = false; if (found.isNotEmpty()) { delay(150); runCatching { firstFound.requestFocus() } } }
    }
    if (!KinoPub.loggedIn && !Plex.loggedIn) { NeedLogin(); return }
    Column(Modifier.fillMaxSize().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SearchInput(q, "Найдётся всё", status.ifBlank { if (q.isEmpty()) "фильмы и сериалы kino.pub и Plex" else " " }, hints, field,
            onQ = { q = it; toResults = false }, onFind = { q = it; now++; toResults = true })
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (q.isEmpty()) Text("Наберите название — результаты появятся ниже", color = Dim, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp))
            PosterGrid(found, grid, onOpen, firstFound)
        }
    }
    // из меню слева вкладка открывается без фокуса — он остаётся в меню
    LaunchedEffect(Unit) { if (autoFocus) { delay(60); runCatching { field.requestFocus() } } }
}

/**
 * Ввод запроса: строка, под ней — подсказки и клавиатура. Клавиатура открыта, только пока фокус здесь:
 * встали на строку — открылась, ушли к найденному или в меню — свернулась, и найденному больше места.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SearchInput(q: String, placeholder: String, note: String, hints: List<String>, field: FocusRequester,
                onQ: (String) -> Unit, onFind: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var onField by remember { mutableStateOf(false) }
    val firstKey = remember { FocusRequester() }
    val findKey = remember { FocusRequester() }
    // открылась — сразу на буквы; «вверх» с букв на строку потом не перехватываем
    LaunchedEffect(open) {
        for (n in 0 until 8) { if (!open || !onField) break; delay(60); runCatching { firstKey.requestFocus() } }
    }
    Column(Modifier.onFocusChanged { open = it.hasFocus }, horizontalAlignment = Alignment.CenterHorizontally) {
        val toKeys = { runCatching { firstKey.requestFocus() }; Unit }
        Surface(
            onClick = toKeys,
            modifier = Modifier.widthIn(min = 340.dp, max = 560.dp).height(40.dp).focusRequester(field)
                .onFocusChanged { onField = it.isFocused }.tap { runCatching { field.requestFocus() } },
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Surf, contentColor = Ink, focusedContainerColor = Color.White, focusedContentColor = OnWhiteKey),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        ) {
            val color = if (onField) OnWhiteKey else if (q.isEmpty()) Mute else Ink
            Box(Modifier.widthIn(min = 340.dp).height(40.dp).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NavGlyph(Glyph.Search, color, Modifier.size(17.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(q.ifEmpty { placeholder }, color = color, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(note, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        AnimatedVisibility(open,
            enter = fadeIn(tween(220, easing = Smooth)) + expandVertically(tween(260, easing = Smooth)),
            exit = fadeOut(tween(140, easing = Smooth)) + shrinkVertically(tween(240, easing = Smooth))) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SearchHints(hints, findKey, onFind)
                SearchKeyboard(q, onQ, { onFind(q) }, firstKey, findKey)
            }
        }
    }
}

private fun hintNorm(s: String) = s.lowercase().replace('ё', 'е').trim()

/** Подсказки к набранному: сначала названия, что так начинаются, потом те, где так начинается одно из слов. */
internal fun hintsFor(q: String, known: List<String>, limit: Int = 5): List<String> {
    val n = hintNorm(q)
    if (n.isEmpty()) return emptyList()
    return known.map { it.trim() }.distinctBy { hintNorm(it) }.mapNotNull { t ->
        val x = hintNorm(t)
        val word = x.indices.any { i -> i > 0 && !x[i - 1].isLetterOrDigit() && x.startsWith(n, i) }
        when { x == n -> null; x.startsWith(n) -> 0 to t; word -> 1 to t; else -> null }
    }.sortedBy { it.first }.take(limit).map { it.second }
}

/** Ряд подсказок над клавиатурой: «вверх» с верхнего ряда букв, OK — подставить и сразу искать. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SearchHints(hints: List<String>, findKey: FocusRequester, onPick: (String) -> Unit) {
    var inside by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(hints) }
    // пока выбирают подсказку, ряд не меняем — иначе она исчезнет из-под фокуса
    LaunchedEffect(hints, inside) { if (!inside) shown = hints }
    // высота постоянная: клавиатура не прыгает, когда подсказки появляются
    Row(Modifier.fillMaxWidth().height(46.dp).onFocusChanged { inside = it.hasFocus },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        shown.forEach { t ->
            androidx.compose.runtime.key(t) {
                val pick = { runCatching { findKey.requestFocus() }; onPick(t) }
                Surface(
                    onClick = pick, modifier = Modifier.height(30.dp).tap(pick),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Surf, contentColor = Mute, focusedContainerColor = Color.White, focusedContentColor = OnWhiteKey),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                ) {
                    Box(Modifier.height(30.dp).widthIn(max = 160.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                        Text(t, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Экранная клавиатура как в Алисе: ЙЦУКЕН, QWERTY, цифры; «Найти» — искать сразу. */
@Composable
fun SearchKeyboard(q: String, onQ: (String) -> Unit, onFind: () -> Unit, firstKey: FocusRequester, findKey: FocusRequester) {
    var layout by remember { mutableIntStateOf(0) } // 0 — русские, 1 — латиница, 2 — цифры
    val rows = when (layout) { 1 -> EN; 2 -> NUM; else -> RU }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEachIndexed { r, letters ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                letters.forEachIndexed { i, c ->
                    Key(c.toString(), req = if (r == 0 && i == 0) firstKey else null) { if (q.length < 60) onQ(q + c.lowercaseChar()) }
                }
            }
        }
        // служебные — отдельным рядом: рядом с буквами они сдвигали бы раскладку
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(if (layout == 2) "АБВ" else "&123", 60.dp) { layout = if (layout == 2) 0 else 2 }
            Key(if (layout == 1) "RU" else "EN", 52.dp) { layout = if (layout == 1) 0 else 1 }
            Key("пробел", 120.dp) { if (q.isNotEmpty() && !q.endsWith(" ")) onQ("$q ") }
            Key("", 52.dp, erase = true) { onQ(q.dropLast(1)) }
            Key("НАЙТИ", 72.dp, req = findKey) { if (q.trim().length >= 2) onFind() }
        }
    }
}

/** Клавиша: прозрачная, в фокусе — белая «таблетка» с тёмной буквой, как в Алисе. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Key(label: String, w: Dp = 34.dp, erase: Boolean = false, req: FocusRequester? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.width(w).height(34.dp).then(if (req != null) Modifier.focusRequester(req) else Modifier)
            .onFocusChanged { focused = it.isFocused }.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Ink, focusedContainerColor = Color.White, focusedContentColor = OnWhiteKey),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (erase) EraseGlyph(if (focused) OnWhiteKey else Ink, Modifier.size(width = 20.dp, height = 14.dp))
            else Text(label, fontSize = if (label.length > 1) 12.sp else 16.sp, maxLines = 1)
        }
    }
}

/** ⌫ — рисуем сами: в шрифте телевизора такого знака может не быть. */
@Composable
private fun EraseGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val st = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(Path().apply {
            moveTo(w * .3f, 0f); lineTo(w, 0f); lineTo(w, h); lineTo(w * .3f, h); lineTo(0f, h / 2); close()
        }, color, style = st)
        drawLine(color, Offset(w * .5f, h * .3f), Offset(w * .78f, h * .7f), st.width, StrokeCap.Round)
        drawLine(color, Offset(w * .78f, h * .3f), Offset(w * .5f, h * .7f), st.width, StrokeCap.Round)
    }
}
