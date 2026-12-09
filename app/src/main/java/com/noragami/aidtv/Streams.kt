package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

private fun Request.Builder.json(): JSONObject = http.newCall(build()).execute().use { r ->
    val body = r.body?.string().orEmpty()
    val j = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
    if (!r.isSuccessful && !j.has("error")) throw RuntimeException("HTTP ${r.code}")
    j
}

/** Открыть ссылку в первом установленном приложении из [targets] (пакет → ссылка), иначе как есть. */
private fun openIn(ctx: Context, targets: List<Pair<String, String>>, fallback: String) {
    for ((pkg, uri) in targets) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg == "com.netflix.ninja") i.putExtra("source", "30")
        if (runCatching { ctx.startActivity(i) }.isSuccess) return
    }
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallback)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { android.widget.Toast.makeText(ctx, "Приложение не установлено", android.widget.Toast.LENGTH_SHORT).show() }
}

// ======================= Netflix (каталог JustWatch) =======================

data class NfTitle(val id: String, val title: String, val year: Int, val serial: Boolean, val desc: String,
                   val image: String, val poster: String, val imdb: Double)

/**
 * Что популярно на Netflix — из открытого каталога JustWatch (без ключа).
 * Смотреть — в приложении Netflix: открываем сразу страницу фильма.
 */
object Netflix {
    private var cache: Pair<Long, List<NfTitle>>? = null

    private fun img(path: String?, profile: String) = path?.takeIf { it.isNotBlank() }
        ?.let { "https://images.justwatch.com" + it.replace("{profile}", profile).replace("{format}", "webp") }.orEmpty()

    suspend fun trending(country: String): List<NfTitle> = withContext(Dispatchers.IO) {
        cache?.let { (t, list) -> if (System.currentTimeMillis() - t < 3 * 3600_000L && list.isNotEmpty()) return@withContext list }
        val q = """query P(${'$'}c: Country!, ${'$'}f: TitleFilter, ${'$'}first: Int!) { popularTitles(country: ${'$'}c, filter: ${'$'}f, first: ${'$'}first, sortBy: TRENDING) {
            edges { node { objectType content(country: ${'$'}c, language: "ru") { title originalReleaseYear shortDescription posterUrl backdrops { backdropUrl } scoring { imdbScore } }
            offers(country: ${'$'}c, platform: WEB, filter: {packages: ["nfx"]}) { standardWebURL } } } } }"""
        val body = JSONObject().put("query", q).put("variables", JSONObject()
            .put("c", country.uppercase().ifBlank { "US" }).put("first", 40)
            .put("f", JSONObject().put("packages", JSONArray().put("nfx")))).toString()
        val j = Request.Builder().url("https://apis.justwatch.com/graphql")
            .post(body.toRequestBody("application/json".toMediaType())).json()
        val edges = j.optJSONObject("data")?.optJSONObject("popularTitles")?.optJSONArray("edges") ?: JSONArray()
        val out = (0 until edges.length()).mapNotNull { k ->
            val n = edges.getJSONObject(k).optJSONObject("node") ?: return@mapNotNull null
            val c = n.optJSONObject("content") ?: return@mapNotNull null
            val offers = n.optJSONArray("offers") ?: JSONArray()
            val url = (0 until offers.length()).map { offers.getJSONObject(it).optString("standardWebURL") }.firstOrNull { "netflix.com/title/" in it }
                ?: return@mapNotNull null
            NfTitle(
                id = url.substringAfter("/title/").takeWhile { it.isDigit() },
                title = c.optString("title"),
                year = c.optInt("originalReleaseYear"),
                serial = n.optString("objectType") == "SHOW",
                desc = c.optString("shortDescription"),
                image = img(c.optJSONArray("backdrops")?.optJSONObject(0)?.optString("backdropUrl"), "s1440"),
                poster = img(c.optString("posterUrl"), "s332"),
                imdb = c.optJSONObject("scoring")?.optDouble("imdbScore", 0.0)?.takeIf { !it.isNaN() } ?: 0.0,
            )
        }.filter { it.id.isNotBlank() }.distinctBy { it.id }
        cache = System.currentTimeMillis() to out
        out
    }

    fun open(ctx: Context, t: NfTitle) = openIn(ctx, listOf(
        "com.netflix.ninja" to "netflix://title/${t.id}",                       // Netflix для Android TV
        "com.netflix.mediaclient" to "https://www.netflix.com/title/${t.id}",   // телефоны и планшеты
    ), "https://www.netflix.com/title/${t.id}")
}

@Composable
fun NetflixCard(t: NfTitle, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 8) {
        Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
            AsyncImage(t.image.ifBlank { t.poster }, t.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f))))
                    .padding(start = 10.dp, end = 10.dp, top = 22.dp, bottom = 9.dp),
            ) {
                Text(t.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(if (t.serial) "Сериал" else "Фильм", t.year.takeIf { it > 0 }?.toString(),
                    t.imdb.takeIf { it > 0 }?.let { "IMDb %.1f".format(it) }).joinToString(" · "),
                    color = Color(0xFFBDB7AF), fontSize = 9.sp)
            }
        }
    }
}

/** Поиск картинки по названию в каталоге JustWatch (для передач в «Каналах»). */
object JustWatch {
    suspend fun image(query: String, same: (String) -> Boolean): String? = withContext(Dispatchers.IO) {
        val q = """query S(${'$'}c: Country!, ${'$'}f: TitleFilter) { popularTitles(country: ${'$'}c, filter: ${'$'}f, first: 8) {
            edges { node { content(country: ${'$'}c, language: "ru") { title originalTitle posterUrl backdrops { backdropUrl } } } } } }"""
        val body = JSONObject().put("query", q).put("variables", JSONObject().put("c", "RU")
            .put("f", JSONObject().put("searchQuery", query))).toString()
        val j = Request.Builder().url("https://apis.justwatch.com/graphql")
            .post(body.toRequestBody("application/json".toMediaType())).json()
        val edges = j.optJSONObject("data")?.optJSONObject("popularTitles")?.optJSONArray("edges") ?: return@withContext null
        for (k in 0 until edges.length()) {
            val c = edges.getJSONObject(k).optJSONObject("node")?.optJSONObject("content") ?: continue
            if (!same(c.optString("title")) && !same(c.optString("originalTitle"))) continue
            val path = c.optJSONArray("backdrops")?.optJSONObject(0)?.optString("backdropUrl")?.takeIf { it.isNotBlank() }
                ?.replace("{profile}", "s1440") ?: c.optString("posterUrl").takeIf { it.isNotBlank() }?.replace("{profile}", "s332") ?: continue
            return@withContext "https://images.justwatch.com" + path.replace("{format}", "webp")
        }
        null
    }
}

// ======================= YouTube =======================

data class YtCode(val device: String, val user: String, val url: String, val expiresIn: Int, val interval: Int)
data class YtVideo(val id: String, val title: String, val channel: String, val thumb: String, val published: Long)

/**
 * YouTube: вход по коду (OAuth для телевизоров), ряд «Новое в подписках».
 * Смотреть — в приложении YouTube: свой плеер правила YouTube не разрешают.
 */
object YouTube {
    private const val SCOPE = "https://www.googleapis.com/auth/youtube.readonly"
    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("youtube", Context.MODE_PRIVATE)
    private var feed: Pair<Long, List<YtVideo>>? = null

    fun init(c: Context) { if (!::ctx.isInitialized) ctx = c.applicationContext }
    val configured get() = BuildConfig.YOUTUBE_CLIENT_ID.isNotBlank()
    val loggedIn get() = ::ctx.isInitialized && sp.getString("refresh", "").orEmpty().isNotBlank()
    fun logout() { sp.edit().clear().apply(); feed = null }

    private fun form(vararg p: Pair<String, String>) = FormBody.Builder().apply { p.forEach { add(it.first, it.second) } }.build()

    suspend fun deviceCode(): YtCode = withContext(Dispatchers.IO) {
        val j = Request.Builder().url("https://oauth2.googleapis.com/device/code")
            .post(form("client_id" to BuildConfig.YOUTUBE_CLIENT_ID, "scope" to SCOPE)).json()
        if (j.has("error")) throw RuntimeException(j.optString("error_description").ifBlank { j.optString("error") })
        YtCode(j.getString("device_code"), j.getString("user_code"), j.optString("verification_url", "https://www.google.com/device"),
            j.optInt("expires_in", 1800), j.optInt("interval", 5))
    }

    /** true — вошли; false — ещё ждём подтверждения. */
    suspend fun poll(device: String): Boolean = withContext(Dispatchers.IO) {
        val j = Request.Builder().url("https://oauth2.googleapis.com/token").post(form(
            "client_id" to BuildConfig.YOUTUBE_CLIENT_ID, "client_secret" to BuildConfig.YOUTUBE_CLIENT_SECRET,
            "device_code" to device, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")).json()
        when (j.optString("error")) {
            "" -> { save(j); true }
            "authorization_pending", "slow_down" -> false
            else -> throw RuntimeException(j.optString("error_description").ifBlank { j.optString("error") })
        }
    }

    private fun save(j: JSONObject) = sp.edit().apply {
        putString("access", j.getString("access_token"))
        putLong("until", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000 - 60_000)
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { putString("refresh", it) }
    }.apply()

    private fun token(): String {
        if (System.currentTimeMillis() < sp.getLong("until", 0)) return sp.getString("access", "").orEmpty()
        val j = Request.Builder().url("https://oauth2.googleapis.com/token").post(form(
            "client_id" to BuildConfig.YOUTUBE_CLIENT_ID, "client_secret" to BuildConfig.YOUTUBE_CLIENT_SECRET,
            "refresh_token" to sp.getString("refresh", "").orEmpty(), "grant_type" to "refresh_token")).json()
        if (j.optString("error") == "invalid_grant") { logout(); throw RuntimeException("Вход в YouTube устарел — войдите снова") }
        if (j.has("error")) throw RuntimeException(j.optString("error"))
        save(j)
        return j.getString("access_token")
    }

    private fun api(path: String, vararg p: Pair<String, Any>): JSONObject {
        val url = "https://www.googleapis.com/youtube/v3/$path".toHttpUrl().newBuilder()
            .apply { p.forEach { (k, v) -> addQueryParameter(k, v.toString()) } }.build()
        val j = Request.Builder().url(url).header("Authorization", "Bearer ${token()}").get().json()
        j.optJSONObject("error")?.let { throw RuntimeException(it.optString("message")) }
        return j
    }

    private fun thumb(s: JSONObject?) = s?.optJSONObject("thumbnails")?.let { t ->
        listOf("maxres", "standard", "high", "medium", "default").firstNotNullOfOrNull { t.optJSONObject(it)?.optString("url") }
    }.orEmpty()

    /** Свежие видео с каналов, на которые подписан (по 4 последних с канала, новые сверху). */
    suspend fun subscriptionsFeed(): List<YtVideo> = withContext(Dispatchers.IO) {
        feed?.let { (t, list) -> if (System.currentTimeMillis() - t < 30 * 60_000L && list.isNotEmpty()) return@withContext list }
        val channels = mutableListOf<String>()
        var page = ""
        for (round in 0 until 4) {
            val j = api("subscriptions", "part" to "snippet", "mine" to true, "maxResults" to 50, "order" to "relevance",
                *(if (page.isNotBlank()) arrayOf<Pair<String, Any>>("pageToken" to page) else emptyArray()))
            val a = j.optJSONArray("items") ?: JSONArray()
            for (i in 0 until a.length()) a.getJSONObject(i).optJSONObject("snippet")?.optJSONObject("resourceId")
                ?.optString("channelId")?.takeIf { it.startsWith("UC") }?.let { channels += it }
            page = j.optString("nextPageToken")
            if (page.isBlank()) break
        }
        val gate = Semaphore(6)
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val videos = coroutineScope {
            channels.take(120).map { ch ->
                async {
                    gate.withPermit {
                        runCatching {
                            val a = api("playlistItems", "part" to "snippet,contentDetails", "playlistId" to "UU" + ch.substring(2), "maxResults" to 4)
                                .optJSONArray("items") ?: JSONArray()
                            (0 until a.length()).mapNotNull { i ->
                                val it = a.getJSONObject(i)
                                val s = it.optJSONObject("snippet") ?: return@mapNotNull null
                                val id = it.optJSONObject("contentDetails")?.optString("videoId").orEmpty()
                                val date = it.optJSONObject("contentDetails")?.optString("videoPublishedAt").orEmpty().ifBlank { s.optString("publishedAt") }
                                if (id.isBlank() || s.optString("title") in setOf("Private video", "Deleted video")) null
                                else YtVideo(id, s.optString("title"), s.optString("videoOwnerChannelTitle").ifBlank { s.optString("channelTitle") },
                                    thumb(s), runCatching { iso.parse(date.take(19))!!.time }.getOrDefault(0L))
                            }
                        }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll().flatten()
        }
        val out = videos.sortedByDescending { it.published }.distinctBy { it.id }.take(40)
        feed = System.currentTimeMillis() to out
        out
    }

    fun open(ctx: Context, v: YtVideo) = openIn(ctx, listOf(
        "com.google.android.youtube.tv" to "https://www.youtube.com/watch?v=${v.id}",
        "com.google.android.youtube" to "https://www.youtube.com/watch?v=${v.id}",
    ), "https://www.youtube.com/watch?v=${v.id}")
}

@Composable
fun YtCard(v: YtVideo, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 8) {
        Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
            AsyncImage(v.thumb, v.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f))))
                    .padding(start = 10.dp, end = 10.dp, top = 22.dp, bottom = 9.dp),
            ) {
                Text(v.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${v.channel} · ${ago(v.published / 1000)}", color = Color(0xFFBDB7AF), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Карточка-приглашение «Подключить YouTube» в ряду на главной. */
@Composable
fun YtConnectCard(onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 8) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
            Text("Подключить YouTube", color = Ink, fontSize = 13.sp)
            Text("Вход по коду — и здесь появится новое из ваших подписок", color = Mute, fontSize = 9.5.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun YtLoginScreen(onDone: () -> Unit) {
    var code by remember { mutableStateOf<YtCode?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = ""; code = null
        if (!YouTube.configured) { error = "В этой сборке нет ключа доступа к YouTube."; return@LaunchedEffect }
        try {
            val c = YouTube.deviceCode()
            code = c
            val until = System.currentTimeMillis() + c.expiresIn * 1000L
            while (System.currentTimeMillis() < until) {
                delay(c.interval * 1000L)
                if (YouTube.poll(c.device)) { onDone(); return@LaunchedEffect }
            }
            error = "Код устарел."
        } catch (e: Exception) {
            error = "Google не ответил: ${e.message}"
        }
    }
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 96.dp, vertical = 60.dp), verticalArrangement = Arrangement.Center) {
        Text("YOUTUBE", color = Accent, fontSize = 11.sp, letterSpacing = 1.4.sp)
        Text("Вход по коду", color = Ink, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
        val c = code
        if (c != null) {
            Text("1. Откройте на телефоне или компьютере", color = Mute, fontSize = 15.sp)
            Text(c.url.removePrefix("https://"), color = Ink, fontSize = 24.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("2. Введите код", color = Mute, fontSize = 15.sp)
            Text(c.user, color = Accent, fontSize = 56.sp, fontWeight = FontWeight.Medium, letterSpacing = 8.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("Аид ТВ попросит только просмотр подписок. Экран сам продолжит после подтверждения.", color = Dim, fontSize = 13.sp)
        } else if (error.isBlank()) Text("Получаю код…", color = Mute, fontSize = 16.sp)
        if (error.isNotBlank()) {
            Text(error, color = Mute, fontSize = 16.sp)
            Spacer(Modifier.height(18.dp))
            HeroButton("Попробовать снова", Modifier) { attempt++ }
        }
    }
}
