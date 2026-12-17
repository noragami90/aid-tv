package com.noragami.aidtv

import android.content.Context
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.tv.material3.Text

/** Какие приложения и в каком порядке стоят в ряду «Приложения» на главной. */
object HomeApps {
    private fun sp(c: Context) = c.getSharedPreferences("home_apps", Context.MODE_PRIVATE)
    private const val SEP = ","

    /** Все приложения в сохранённом порядке; новые — в конце, в обычной сортировке. */
    fun ordered(c: Context, all: List<TvApp>): List<TvApp> {
        val order = sp(c).getString("order", "").orEmpty().split(SEP).filter { it.isNotBlank() }
        if (order.isEmpty()) return all
        val byPkg = all.associateBy { it.pkg }
        return order.mapNotNull { byPkg[it] } + all.filter { it.pkg !in order }
    }

    fun hidden(c: Context): Set<String> = sp(c).getString("hidden", "").orEmpty().split(SEP).filter { it.isNotBlank() }.toSet()

    /** Ряд на главной: порядок пользователя, без скрытых. */
    fun forHome(c: Context, all: List<TvApp>): List<TvApp> { val h = hidden(c); return ordered(c, all).filter { it.pkg !in h } }

    fun save(c: Context, order: List<String>, hidden: Set<String>) =
        sp(c).edit().putString("order", order.joinToString(SEP)).putString("hidden", hidden.joinToString(SEP)).apply()
}

/** Плитка в конце ряда «Приложения»: открывает редактор. */
@Composable
fun EditAppsCard(onClick: () -> Unit) {
    Tile(onClick, Modifier.width(150.dp).height(84.dp), radius = 10) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Изменить", color = Mute, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SmallTile(text: String, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(120.dp).height(36.dp), radius = 6) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = 12.sp) }
    }
}

@Composable
fun AppsEditScreen() {
    val ctx = LocalContext.current
    var order by remember { mutableStateOf(emptyList<TvApp>()) }
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(Unit) { order = HomeApps.ordered(ctx, Apps.list(ctx)); hidden = HomeApps.hidden(ctx) }
    fun commit() = HomeApps.save(ctx, order.map { it.pkg }, hidden)
    fun move(i: Int, d: Int) {
        val j = i + d
        if (j !in order.indices) return
        order = order.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
        commit()
    }

    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 48.dp)) {
        Text("ПРИЛОЖЕНИЯ НА ГЛАВНОЙ", color = Accent, fontSize = 11.sp, modifier = Modifier.padding(top = 28.dp))
        Text("Скройте лишние и расставьте по порядку. Назад — готово.", color = Mute, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(order, key = { _, a -> a.pkg }) { i, app ->
                val off = app.pkg in hidden
                val icon = remember(app.pkg) { app.icon?.toBitmap(64, 64)?.asImageBitmap() }
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).alpha(if (off) .4f else 1f), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", color = Mute, fontSize = 12.sp, modifier = Modifier.width(28.dp))
                        icon?.let { Image(it, null, Modifier.size(28.dp)) }
                        Spacer(Modifier.width(12.dp))
                        Text(app.label, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SmallTile(if (off) "Скрыто" else "Показано") { hidden = if (off) hidden - app.pkg else hidden + app.pkg; commit() }
                        SmallTile("▲ Выше") { move(i, -1) }
                        SmallTile("▼ Ниже") { move(i, 1) }
                    }
                }
            }
        }
    }
}
