package com.noragami.aidtv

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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

// Поиск — как «Найдётся всё» в Алиса ТВ: строка запроса по центру сверху, под ней экранная
// клавиатура (кириллица, латиница, цифры), ниже — найденное. Системная клавиатура не нужна.

private val RU = listOf("АБВГДЕЖЗИЙКЛ", "МНОПРСТУФХЦЧ", "ШЩЪЫЬЭЮЯ")
private val EN = listOf("ABCDEFGHIJKL", "MNOPQRSTUVWX", "YZ")
private val NUM = listOf("1234567890", "-:.,!?'&", "")
private val OnWhiteKey = Color(0xFF111114)

@Composable
fun SearchScreen(onOpen: (KpItem) -> Unit, autoFocus: Boolean = true) {
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<KpItem>()) }
    var status by remember { mutableStateOf("") }
    var now by remember { mutableIntStateOf(0) } // «Найти» — искать сразу, без паузы
    val firstKey = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    LaunchedEffect(q, now) {
        if (q.trim().length < 2) { found = emptyList(); status = ""; return@LaunchedEffect }
        if (now == 0) delay(600)
        status = "Ищу…"
        try {
            found = searchAll(q.trim())
            status = if (found.isEmpty()) "Ничего не нашлось" else ""
        } catch (e: Exception) { status = "Поиск не удался: ${e.message}" }
        now = 0
    }
    if (!KinoPub.loggedIn && !Plex.loggedIn) { NeedLogin(); return }
    Column(Modifier.fillMaxSize().padding(top = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NavGlyph(Glyph.Search, if (q.isEmpty()) Mute else Ink, Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(q.ifEmpty { "Найдётся всё" }, color = if (q.isEmpty()) Mute else Ink, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(status.ifBlank { if (q.isEmpty()) "фильмы и сериалы kino.pub и Plex" else " " }, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(12.dp))
        SearchKeyboard(q, { q = it }, { now++ }, firstKey)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (q.isEmpty()) Text("Наберите название — результаты появятся ниже", color = Dim, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp))
            PosterGrid(found, grid, onOpen)
        }
    }
    // из меню слева вкладка открывается без фокуса — он остаётся в меню
    LaunchedEffect(Unit) { if (autoFocus) { delay(60); runCatching { firstKey.requestFocus() } } }
}

/** Экранная клавиатура как в Алисе: русские буквы, латиница, цифры; «Найти» — искать сразу. */
@Composable
fun SearchKeyboard(q: String, onQ: (String) -> Unit, onFind: () -> Unit, firstKey: FocusRequester) {
    var layout by remember { mutableIntStateOf(0) } // 0 — русские, 1 — латиница, 2 — цифры
    val rows = when (layout) { 1 -> EN; 2 -> NUM; else -> RU }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEachIndexed { r, letters ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                letters.forEachIndexed { i, c ->
                    Key(c.toString(), req = if (r == 0 && i == 0) firstKey else null) { if (q.length < 60) onQ(q + c.lowercaseChar()) }
                }
                when (r) {
                    0 -> Key("", 52.dp, erase = true) { onQ(q.dropLast(1)) }
                    1 -> Key(if (layout == 1) "RU" else "EN", 52.dp) { layout = if (layout == 1) 0 else 1 }
                    else -> {
                        Key("пробел", 96.dp) { if (q.isNotEmpty() && !q.endsWith(" ")) onQ("$q ") }
                        Key("НАЙТИ", 72.dp) { if (q.trim().length >= 2) onFind() }
                        Key(if (layout == 2) "АБВ" else "&123", 60.dp) { layout = if (layout == 2) 0 else 2 }
                    }
                }
            }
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
