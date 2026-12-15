package com.noragami.aidtv

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Актёр фильма: имя, кого играет, портрет (у Plex есть, для kino.pub найдёт Аид). */
data class Person(val name: String, val role: String = "", val photo: String = "")

/**
 * «Кто в кадре»: на паузе снимаем кадр с экрана плеера, Аид находит лица и сравнивает
 * их с фото актёров этого фильма. Поверх кадра — рамки с именами, пультом листаем лица.
 */
object Faces {
    data class Hit(
        val x: Float, val y: Float, val w: Float, val h: Float,
        val name: String, val role: String, val photo: String, val about: String, val sure: Boolean,
    )

    data class State(
        val frame: Bitmap,
        val loading: Boolean = true,
        val hits: List<Hit> = emptyList(),
        val error: String = "",
        val pick: Int = 0,
        val note: String = "",
    )

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state
    val open get() = _state.value != null

    private val http = OkHttpClient.Builder().callTimeout(70, TimeUnit.SECONDS).build()

    /** Кадр с экрана: видео рисуется на SurfaceView, его содержимое снимает PixelCopy. */
    suspend fun grab(surface: SurfaceView, videoW: Int, videoH: Int): Bitmap? {
        val vw = if (videoW > 0) videoW else 1280
        val vh = if (videoH > 0) videoH else 720
        val k = minOf(1f, 1280f / vw)
        val bmp = Bitmap.createBitmap((vw * k).toInt().coerceAtLeast(2), (vh * k).toInt().coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        return suspendCancellableCoroutine { c ->
            try {
                PixelCopy.request(surface, bmp, { r -> c.resume(if (r == PixelCopy.SUCCESS) bmp else null) },
                    Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) {
                c.resume(null)   // поверхность ещё не готова
            }
        }
    }

    /** Полный цикл: пауза → кадр → Аид → экран. Возвращает фразу для голоса. */
    suspend fun ask(ctx: Context, player: Player, surface: SurfaceView?, item: KpItem?): String {
        if (surface == null) return "Не получилось снять кадр"
        player.pause()
        val size = player.videoSize
        val frame = grab(surface, size.width, size.height) ?: return "Не получилось снять кадр с экрана"
        _state.value = State(frame)
        return try {
            val res = request(ctx, frame, item)
            val hits = parse(res)
            if (_state.value?.frame === frame) {
                _state.value = State(frame, loading = false, hits = hits,
                    note = if (hits.isEmpty()) "Лиц в кадре не нашёл"
                    else if (hits.none { it.name.isNotBlank() }) "Никого из актёров не узнал" else "")
            }
            res.optString("text").ifBlank { "Готово" }
        } catch (e: Exception) {
            if (_state.value?.frame === frame) _state.value = State(frame, loading = false, error = "Аид не ответил: ${e.message}")
            "Аид не ответил"
        }
    }

    private suspend fun request(ctx: Context, frame: Bitmap, item: KpItem?): JSONObject = withContext(Dispatchers.IO) {
        val jpg = ByteArrayOutputStream().also { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val body = JSONObject()
            .put("image", Base64.encodeToString(jpg, Base64.NO_WRAP))
            .put("cast", JSONArray().apply {
                castOf(item).forEach { p -> put(JSONObject().put("name", p.name).put("role", p.role).put("photo", p.photo)) }
            })
        // по фильму Аид найдёт полный состав с портретами в TMDB
        if (item != null) body.put("film", JSONObject()
            .put("imdb", if (item.imdbId > 0) item.imdbId else "")
            .put("title", item.title).put("original", item.original).put("year", item.year)
            .put("type", item.type))
        val req = Request.Builder().url("http://${Prefs(ctx).host}/api/faces")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            val j = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (!r.isSuccessful) throw Exception(j.optString("error").ifBlank { "HTTP ${r.code}" })
            j
        }
    }

    private fun parse(j: JSONObject): List<Hit> {
        val a = j.optJSONArray("faces") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val f = a.optJSONObject(i) ?: return@mapNotNull null
            val b = f.optJSONArray("box") ?: return@mapNotNull null
            Hit(b.optDouble(0).toFloat(), b.optDouble(1).toFloat(), b.optDouble(2).toFloat(), b.optDouble(3).toFloat(),
                f.optString("name"), f.optString("role"), f.optString("photo"), f.optString("about"), f.optBoolean("sure"))
        }
    }

    fun move(d: Int) {
        val s = _state.value ?: return
        if (s.hits.isEmpty()) return
        _state.value = s.copy(pick = (s.pick + d).mod(s.hits.size))
    }

    fun close() { _state.value = null }

    /** Состав фильма: у Plex — с ролями и портретами, у kino.pub — имена через запятую. */
    fun castOf(item: KpItem?): List<Person> {
        if (item == null) return emptyList()
        if (item.people.isNotEmpty()) return item.people
        return item.cast.split(",").map { it.trim() }.filter { it.isNotEmpty() }.map { Person(it) }
    }
}

/** Экран поверх плеера. */
@Composable
fun FacesOverlay() {
    val s by Faces.state.collectAsState()
    val st = s ?: return
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val ratio = st.frame.width.toFloat() / st.frame.height
                BoxWithConstraints(Modifier.aspectRatio(ratio)) {
                    Image(st.frame.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    if (st.loading) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f)))
                    st.hits.forEachIndexed { i, h ->
                        val on = i == st.pick
                        val known = h.name.isNotBlank()
                        Box(
                            Modifier.offset(maxWidth * h.x, maxHeight * h.y).size(maxWidth * h.w, maxHeight * h.h)
                                .border(if (on) 3.dp else 1.5.dp,
                                    if (on) Accent else if (known) Ink.copy(alpha = .8f) else Ink.copy(alpha = .35f),
                                    RoundedCornerShape(6.dp)),
                        )
                        if (known) Text(h.name, color = if (on) Bg else Ink, fontSize = 12.sp, maxLines = 1,
                            modifier = Modifier.offset(maxWidth * h.x, maxHeight * (h.y + h.h) + 4.dp)
                                .background(if (on) Accent else Bg.copy(alpha = .75f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
            Card(st, Modifier.width(320.dp).fillMaxHeight())
        }
    }
}

@Composable
private fun Card(st: Faces.State, modifier: Modifier) {
    Column(modifier.background(Bg).padding(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Кто в кадре", color = Mute, fontSize = 14.sp)
        when {
            st.loading -> Text("Смотрю, кто в кадре…", color = Ink, fontSize = 20.sp)
            st.error.isNotBlank() -> Text(st.error, color = Ink, fontSize = 18.sp)
            st.hits.isEmpty() -> Text(st.note, color = Ink, fontSize = 20.sp)
            else -> {
                val h = st.hits[st.pick.coerceIn(0, st.hits.size - 1)]
                if (h.name.isBlank()) {
                    Text("Не узнал", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    Text("Возможно, эпизодическая роль, лицо в профиль или фото актёра не нашлось.",
                        color = Mute, fontSize = 14.sp, lineHeight = 20.sp)
                } else {
                    if (h.photo.isNotBlank()) AsyncImage(h.photo, h.name, Modifier.size(150.dp, 190.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop)
                    Spacer(Modifier.height(4.dp))
                    Text(h.name, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    if (h.role.isNotBlank()) Text("в роли: ${h.role}", color = Accent, fontSize = 16.sp)
                    if (h.about.isNotBlank()) Text(h.about, color = Mute, fontSize = 14.sp, lineHeight = 20.sp,
                        maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (!h.sure) Text("Не уверен — похоже на него", color = Dim, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (st.hits.size > 1) Text("◀ ▶  другое лицо  ·  ${st.pick + 1} из ${st.hits.size}", color = Dim, fontSize = 13.sp)
        Text("Назад — к фильму", color = Dim, fontSize = 13.sp)
    }
}
