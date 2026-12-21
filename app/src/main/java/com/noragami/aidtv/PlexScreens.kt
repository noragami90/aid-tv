package com.noragami.aidtv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Ряды главного экрана из Plex. */
data class PlexRows(val cont: List<KpItem>, val movies: List<KpItem>, val shows: List<KpItem>)

/** Загруженное из Plex держим между экранами, как [KinoStore]. */
object PlexStore {
    val rows = MutableStateFlow<PlexRows?>(null)
    val sections = MutableStateFlow<List<PxSection>>(emptyList())
    val error = MutableStateFlow("")
    private var loadedAt = 0L

    suspend fun load(force: Boolean = false) {
        if (!Plex.loggedIn) { rows.value = null; sections.value = emptyList(); return }
        if (!force && rows.value != null && System.currentTimeMillis() - loadedAt < 5 * 60_000) return
        try {
            sections.value = Plex.sections()
            val cont = runCatching { Plex.continueWatching() }.getOrDefault(emptyList())
            val movies = runCatching { Plex.recent("movie") }.getOrDefault(emptyList())
            val shows = runCatching { Plex.recent("show") }.getOrDefault(emptyList())
            rows.value = PlexRows(cont, movies, shows)
            error.value = ""
            loadedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            error.value = e.message.orEmpty()
        }
    }

    /** Вернулись на главную: «Продолжить просмотр» — заново, остальное — если устарело. */
    suspend fun refresh() {
        load()
        if (!Plex.loggedIn || rows.value == null || System.currentTimeMillis() - loadedAt < 5_000) return
        val c = runCatching { Plex.continueWatching() }.getOrDefault(emptyList())
        if (c.isNotEmpty()) rows.value = rows.value?.copy(cont = c)
    }

    fun clear() { rows.value = null; sections.value = emptyList(); loadedAt = 0 }
}

/** Вход в Plex: короткий код на экране, его вводят на plex.tv/link. */
@Composable
fun PlexLoginScreen(onDone: () -> Unit) {
    var code by remember { mutableStateOf<PxPin?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = ""
        code = null
        try {
            val p = Plex.pin()
            code = p
            val until = System.currentTimeMillis() + p.expiresIn * 1000L
            while (System.currentTimeMillis() < until) {
                delay(3_000)
                if (Plex.pollPin(p.id)) { PlexStore.load(force = true); onDone(); return@LaunchedEffect }
            }
            error = "Код устарел."
        } catch (e: Exception) {
            error = "Plex: ${e.message}"
        }
    }
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 96.dp, vertical = 60.dp), verticalArrangement = Arrangement.Center) {
        Text("PLEX", color = Accent, fontSize = 11.sp, letterSpacing = 1.4.sp)
        Text("Вход по коду", color = Ink, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
        val c = code
        if (c != null) {
            Text("1. Откройте на телефоне или компьютере", color = Mute, fontSize = 15.sp)
            Text("plex.tv/link", color = Ink, fontSize = 24.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("2. Войдите в Plex и введите код", color = Mute, fontSize = 15.sp)
            Text(c.code, color = Accent, fontSize = 56.sp, fontWeight = FontWeight.Medium, letterSpacing = 8.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("Экран сам продолжит, как только вы подтвердите вход. Сервер Plex на компьютере должен быть включён.", color = Dim, fontSize = 13.sp)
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
