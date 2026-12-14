package com.noragami.aidtv

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Игры с пультом, без Аида: «Пары», «Змейка», «Пятнашки». OK — ход или заново, «Назад» — выход. */
class ArcadeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val game = intent.getStringExtra("game").orEmpty()
        setContent {
            when (game) {
                "snake" -> Snake()
                "fifteen" -> Fifteen()
                else -> Pairs()
            }
        }
    }
}

private enum class Pad { UP, DOWN, LEFT, RIGHT, OK }

private fun pad(k: Key): Pad? = when (k) {
    Key.DirectionUp -> Pad.UP
    Key.DirectionDown -> Pad.DOWN
    Key.DirectionLeft -> Pad.LEFT
    Key.DirectionRight -> Pad.RIGHT
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> Pad.OK
    else -> null
}

/** Экран игры: заголовок, счёт, подсказка; кнопки пульта — в onPad. */
@Composable
private fun ArcadeFrame(title: String, stats: String, hint: String, onPad: (Pad) -> Unit, content: @Composable () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(
        Modifier.fillMaxSize().background(Bg).padding(horizontal = 48.dp, vertical = 28.dp)
            .focusRequester(focus).focusable()
            .onKeyEvent { e -> if (e.type != KeyEventType.KeyDown) false else pad(e.key)?.let { onPad(it); true } ?: false },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.size(20.dp))
            Text(stats, color = Accent, fontSize = 18.sp)
        }
        Spacer(Modifier.height(16.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { content() }
        Spacer(Modifier.height(12.dp))
        Text(hint, color = Dim, fontSize = 13.sp)
    }
}

private fun best(ctx: Context, key: String) = ctx.getSharedPreferences("arcade", Context.MODE_PRIVATE).getInt(key, 0)
private fun saveBest(ctx: Context, key: String, v: Int) =
    ctx.getSharedPreferences("arcade", Context.MODE_PRIVATE).edit().putInt(key, v).apply()

// ---------------------------------------------------------------- Пары

private val FACES = listOf("🍎", "🍇", "🍋", "🍒", "🥝", "🍑", "🍍", "🥥", "🍉", "🍓")

@Composable
private fun Pairs() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var deck by remember { mutableStateOf((FACES.shuffled().take(8) * 2).shuffled()) }
    val open = remember { mutableStateListOf<Int>() }
    val done = remember { mutableStateListOf<Int>() }
    var cur by remember { mutableIntStateOf(0) }
    var moves by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var record by remember { mutableIntStateOf(best(ctx, "pairs")) }
    val won = done.size == deck.size

    fun restart() {
        deck = (FACES.shuffled().take(8) * 2).shuffled(); open.clear(); done.clear(); moves = 0; cur = 0
    }

    fun flip() {
        if (busy || cur in done || cur in open) return
        open.add(cur)
        if (open.size < 2) return
        moves++
        if (deck[open[0]] == deck[open[1]]) {
            done.addAll(open); open.clear()
            if (done.size == deck.size && (record == 0 || moves < record)) { record = moves; saveBest(ctx, "pairs", moves) }
        } else {
            busy = true
            scope.launch { delay(800); open.clear(); busy = false }
        }
    }

    ArcadeFrame(
        "Пары", "ходов: $moves" + if (record > 0) "  ·  рекорд: $record" else "",
        if (won) "Все пары найдены! OK — новая игра" else "Стрелки — выбрать карточку, OK — открыть",
        onPad = { p ->
            when (p) {
                Pad.OK -> if (won) restart() else flip()
                Pad.LEFT -> cur = if (cur % 4 == 0) cur + 3 else cur - 1
                Pad.RIGHT -> cur = if (cur % 4 == 3) cur - 3 else cur + 1
                Pad.UP -> cur = (cur + 12) % 16
                Pad.DOWN -> cur = (cur + 4) % 16
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (r in 0 until 4) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (c in 0 until 4) {
                    val i = r * 4 + c
                    val shown = i in open || i in done
                    val shape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier.size(80.dp)
                            .background(if (shown) Surf2 else Surf, shape)
                            .border(2.dp, if (i == cur) Ink else if (i in done) Accent.copy(alpha = .5f) else Color.Transparent, shape),
                        contentAlignment = Alignment.Center,
                    ) { if (shown) Text(deck[i], fontSize = 38.sp) }
                }
            }
        }
    }
}

private operator fun <T> List<T>.times(n: Int): List<T> = (1..n).flatMap { this }

// ---------------------------------------------------------------- Змейка

private const val SW = 28
private const val SH = 15

@Composable
private fun Snake() {
    val ctx = LocalContext.current
    var body by remember { mutableStateOf(listOf(Pair(6, 7), Pair(5, 7), Pair(4, 7))) }
    var dir by remember { mutableStateOf(Pad.RIGHT) }
    var next by remember { mutableStateOf(Pad.RIGHT) }
    var food by remember { mutableStateOf(Pair(16, 7)) }
    var alive by remember { mutableStateOf(true) }
    var round by remember { mutableIntStateOf(0) }
    var record by remember { mutableIntStateOf(best(ctx, "snake")) }
    val score = body.size - 3

    fun place(b: List<Pair<Int, Int>>): Pair<Int, Int> {
        val free = (0 until SW).flatMap { x -> (0 until SH).map { y -> Pair(x, y) } }.filter { it !in b }
        return free.random()
    }

    fun restart() {
        body = listOf(Pair(6, 7), Pair(5, 7), Pair(4, 7)); dir = Pad.RIGHT; next = Pad.RIGHT
        food = Pair(16, 7); alive = true; round++
    }

    LaunchedEffect(round) {
        while (alive) {
            delay((170 - score * 4).coerceAtLeast(70).toLong())
            dir = next
            val (hx, hy) = body.first()
            val head = when (dir) {
                Pad.UP -> Pair(hx, hy - 1)
                Pad.DOWN -> Pair(hx, hy + 1)
                Pad.LEFT -> Pair(hx - 1, hy)
                else -> Pair(hx + 1, hy)
            }
            val grow = head == food
            val rest = if (grow) body else body.dropLast(1)
            if (head.first !in 0 until SW || head.second !in 0 until SH || head in rest) {
                alive = false
                if (score > record) { record = score; saveBest(ctx, "snake", score) }
                break
            }
            body = listOf(head) + rest
            if (grow) food = place(body)
        }
    }

    ArcadeFrame(
        "Змейка", "очки: $score" + if (record > 0) "  ·  рекорд: $record" else "",
        if (alive) "Стрелки — поворот" else "Врезались! OK — заново",
        onPad = { p ->
            val opposite = mapOf(Pad.UP to Pad.DOWN, Pad.DOWN to Pad.UP, Pad.LEFT to Pad.RIGHT, Pad.RIGHT to Pad.LEFT)
            when {
                p == Pad.OK -> if (!alive) restart()
                opposite[p] != dir -> next = p
            }
        },
    ) {
        Canvas(Modifier.size(width = (SW * 24).dp, height = (SH * 24).dp)) {
            val c = size.width / SW
            drawRoundRect(Surf, size = size, cornerRadius = CornerRadius(12f, 12f))
            drawRoundRect(Accent, Offset(food.first * c + c * .2f, food.second * c + c * .2f), Size(c * .6f, c * .6f),
                cornerRadius = CornerRadius(c * .3f, c * .3f))
            body.forEachIndexed { i, (x, y) ->
                drawRoundRect(if (i == 0) Ink else Ink.copy(alpha = .7f), Offset(x * c + 1.5f, y * c + 1.5f),
                    Size(c - 3f, c - 3f), cornerRadius = CornerRadius(6f, 6f))
            }
        }
    }
}

// ---------------------------------------------------------------- Пятнашки

private fun shuffled15(): List<Int> {
    // перемешиваем честными ходами из собранного положения — расклад всегда решаем
    val t = (1..15).toMutableList().apply { add(0) }
    var gap = 15
    var last = -1
    repeat(300) {
        val r = gap / 4
        val c = gap % 4
        val moves = listOfNotNull(
            if (r > 0) gap - 4 else null, if (r < 3) gap + 4 else null,
            if (c > 0) gap - 1 else null, if (c < 3) gap + 1 else null,
        ).filter { it != last }
        val m = moves.random()
        t[gap] = t[m]; t[m] = 0; last = gap; gap = m
    }
    return t
}

@Composable
private fun Fifteen() {
    val ctx = LocalContext.current
    var tiles by remember { mutableStateOf(shuffled15()) }
    var moves by remember { mutableIntStateOf(0) }
    var record by remember { mutableIntStateOf(best(ctx, "fifteen")) }
    val solved = tiles == (1..15).toList() + 0

    fun push(p: Pad) {
        val gap = tiles.indexOf(0)
        val r = gap / 4
        val c = gap % 4
        // стрелка двигает плитку в её сторону: «влево» — плитка справа от пустого места едет влево
        val from = when (p) {
            Pad.LEFT -> if (c < 3) gap + 1 else -1
            Pad.RIGHT -> if (c > 0) gap - 1 else -1
            Pad.UP -> if (r < 3) gap + 4 else -1
            Pad.DOWN -> if (r > 0) gap - 4 else -1
            Pad.OK -> -1
        }
        if (from < 0) return
        tiles = tiles.toMutableList().apply { this[gap] = this[from]; this[from] = 0 }
        moves++
        if (tiles == (1..15).toList() + 0 && (record == 0 || moves < record)) { record = moves; saveBest(ctx, "fifteen", moves) }
    }

    ArcadeFrame(
        "Пятнашки", "ходов: $moves" + if (record > 0) "  ·  рекорд: $record" else "",
        if (solved) "Собрано! OK — новая игра" else "Стрелки двигают плитку к пустому месту, OK — перемешать заново",
        onPad = { p -> if (p == Pad.OK) { tiles = shuffled15(); moves = 0 } else if (!solved) push(p) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in 0 until 4) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in 0 until 4) {
                    val v = tiles[r * 4 + c]
                    val shape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier.size(80.dp).background(if (v == 0) Color.Transparent else if (solved) Accent.copy(alpha = .25f) else Surf2, shape),
                        contentAlignment = Alignment.Center,
                    ) { if (v != 0) Text("$v", color = Ink, fontSize = 34.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}
