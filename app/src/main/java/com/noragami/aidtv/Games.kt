package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Игра во вкладке «Игры»: с Аидом — просьба ему голосом, с пультом — своя активность. */
data class GameCard(val icon: String, val title: String, val sub: String, val ask: String = "", val arcade: String = "")

private val WITH_AID = listOf(
    GameCard("❓", "Квиз · кино", "Вопросы с вариантами, счёт на экране",
        ask = "Давай сыграем в квиз на экране телевизора, тема — кино и сериалы. Спроси, кто играет."),
    GameCard("❓", "Квиз · Грузия", "История, кухня, города, язык",
        ask = "Давай сыграем в квиз на экране телевизора, тема — Грузия. Спроси, кто играет."),
    GameCard("❓", "Квиз · обо всём", "Смешанные темы, растущая сложность",
        ask = "Давай сыграем в квиз на экране телевизора на разные темы. Спроси, кто играет."),
    GameCard("🎬", "Эмодзи-кино", "Угадайте фильм по цепочке эмодзи",
        ask = "Давай сыграем в эмодзи-кино на экране телевизора. Спроси, кто играет."),
    GameCard("🔗", "Найди связь", "Четыре слова — что их объединяет?",
        ask = "Давай сыграем в «найди связь» на экране телевизора. Спроси, кто играет."),
    GameCard("🕯", "Данетки", "Загадочная история и вопросы «да или нет»",
        ask = "Давай сыграем в данетки на экране телевизора. Спроси, кто играет."),
    GameCard("🎭", "Спектакль", "История по ролям, вы решаете за героя",
        ask = "Давай аудиоспектакль с выбором, показывай главы и варианты на экране телевизора. Спроси, в каком жанре."),
)

private val WITH_REMOTE = listOf(
    GameCard("🃏", "Пары", "Найдите одинаковые карточки", arcade = "pairs"),
    GameCard("🐍", "Змейка", "Классика на крестовине пульта", arcade = "snake"),
    GameCard("🔢", "Пятнашки", "Плитки по порядку от 1 до 15", arcade = "fifteen"),
)

/** Просьба Аиду, как будто её сказали вслух: ответ — голосом на колонке. */
object AidAsk {
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    suspend fun ask(ctx: Context, text: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("text", text).toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("http://${Prefs(ctx).host}/api/ask").post(body).build()
        runCatching {
            http.newCall(req).execute().use { r ->
                when {
                    r.isSuccessful -> "Аид начинает игру"
                    r.code == 409 -> "Аид сейчас занят — попробуйте через минуту"
                    else -> "Аид не ответил (${r.code})"
                }
            }
        }.getOrElse { "Аид не на связи" }
    }
}

@Composable
fun GamesScreen(first: FocusRequester = remember { FocusRequester() }) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val open = { g: GameCard ->
        if (g.arcade.isNotEmpty()) ctx.startActivity(Intent(ctx, ArcadeActivity::class.java).putExtra("game", g.arcade))
        else scope.launch { Toast.makeText(ctx, AidAsk.ask(ctx, g.ask), Toast.LENGTH_SHORT).show() }
        Unit
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 80.dp, bottom = 48.dp)) {
        item { Shelf("С Аидом — голосом, задания на экране") {
            items(WITH_AID) { g -> GameTile(g, if (g === WITH_AID.first()) Modifier.focusRequester(first) else Modifier) { open(g) } }
        } }
        item { Shelf("С пультом") { items(WITH_REMOTE) { g -> GameTile(g) { open(g) } } } }
    }
}

@Composable
private fun GameTile(g: GameCard, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Tile(onClick, modifier.width(200.dp).height(112.dp), radius = 10) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.Top) {
            Text(g.icon, fontSize = 24.sp)
            Spacer(Modifier.height(8.dp))
            Text(g.title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(g.sub, color = Mute, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
