package com.noragami.aidtv

import android.content.Context
import android.media.MediaCodecList
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Фильм или сериал kino.pub. */
data class KpItem(
    val id: Int,
    val title: String,          // русское название
    val original: String,       // оригинальное, если есть
    val type: String,           // movie, serial, docuserial, tvshow, 3d, concert, documovie
    val year: Int,
    val plot: String,
    val genres: List<String>,
    val countries: List<String>,
    val poster: String,
    val wide: String,           // широкий кадр для фона; бывает пустым
    val imdb: Double,
    val kp: Double,
    val quality: Int,
    val duration: Int,          // секунды (у сериала — средняя серия)
    val newEpisodes: Int = 0,   // «Продолжить»: новых серий
    val cast: String = "",      // актёры через запятую
    val director: String = "",
    val source: String = "",    // "" — kino.pub, "plex" — Plex
    val score: Double = 0.0,    // Plex: оценка зрителей (TMDB, Rotten Tomatoes), если не IMDb
    val note: String = "",      // подпись в «Продолжить»: «Plex · С2 Э6»
    val added: Long = 0,        // Plex: когда добавлено в библиотеку (unix)
    val people: List<Person> = emptyList(),   // Plex: актёры с ролями и портретами — для «Кто в кадре»
    val imdbId: Int = 0,        // kino.pub: номер на IMDb (tt0133093 → 133093) — Аид найдёт состав в TMDB
) {
    val isSerial get() = type.contains("serial") || type == "tvshow"
    val isPlex get() = source == Plex.SOURCE
    /** Уникальный ключ для списков: id kino.pub и Plex могут совпасть. */
    val key get() = source + id
    val rating get() = if (kp > 0) kp else if (imdb > 0) imdb else score
}

/** Серия или фильм — то, что проигрывается. */
data class KpVideo(
    val id: Int,                // mid для media-links
    val season: Int,            // 0 у фильма
    val number: Int,
    val title: String,
    val thumb: String,
    val duration: Int,
    val time: Int,              // где остановились, с
    val watched: Boolean,
    val audios: List<String> = emptyList(),   // «LostFilm · RUS», по порядку дорожек в потоке
)

/** Файл одного качества: «1080p» и ссылка; [w] — ширина кадра, 0 — не знаем. */
data class KpFile(val label: String, val h: Int, val url: String, val w: Int = 0)

/** Запись истории: что и когда смотрели последним в этом фильме/сериале. */
data class KpHistory(val item: KpItem, val video: KpVideo, val lastSeen: Long)

data class KpDetails(val item: KpItem, val videos: List<KpVideo>) {
    val seasons get() = videos.map { it.season }.distinct()
    /** С чего продолжить: первая недосмотренная (или начатая) серия. */
    val resume: KpVideo? get() = videos.firstOrNull { it.time > 0 && !it.watched } ?: videos.firstOrNull { !it.watched }
}

data class KpCode(val code: String, val userCode: String, val url: String, val interval: Int, val expiresIn: Int)

class KpError(msg: String) : Exception(msg)

/**
 * Клиент API kino.pub (https://api.service-kp.com, документация — kinoapi.com).
 * Вход — OAuth device flow: на экране код, его вводят на kino.pub/device.
 * Токены лежат в памяти телевизора.
 */
object KinoPub {
    private const val TAG = "KinoPub"
    private const val API = "https://api.service-kp.com"
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("kinopub", Context.MODE_PRIVATE)

    fun init(c: Context) { if (!::ctx.isInitialized) ctx = c.applicationContext }

    val configured get() = BuildConfig.KINOPUB_CLIENT_ID.isNotBlank() && BuildConfig.KINOPUB_CLIENT_SECRET.isNotBlank()
    val loggedIn get() = sp.getString("refresh", "").orEmpty().isNotBlank()

    fun logout() = sp.edit().clear().apply()

    // ---------- вход ----------

    suspend fun deviceCode(): KpCode = io {
        val j = oauth("device", "grant_type" to "device_code")
        KpCode(j.getString("code"), j.getString("user_code"), j.optString("verification_uri", "https://kino.pub/device"),
            j.optInt("interval", 5), j.optInt("expires_in", 600))
    }

    /** true — вошли; false — ещё ждём подтверждения на сайте. */
    suspend fun pollCode(code: String): Boolean = io {
        val j = try {
            oauth("device", "grant_type" to "device_token", "code" to code)
        } catch (e: KpError) {
            if (e.message == "authorization_pending" || e.message == "slow_down") return@io false
            throw e
        }
        saveTokens(j)
        runCatching { post("/v1/device/notify", "title" to "Аид ТВ", "hardware" to android.os.Build.MODEL, "software" to "Android ${android.os.Build.VERSION.RELEASE}") }
        deviceSynced = false
        true
    }

    private fun saveTokens(j: JSONObject) {
        sp.edit()
            .putString("access", j.getString("access_token"))
            .putString("refresh", j.optString("refresh_token", sp.getString("refresh", "")))
            .putLong("expires", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000 - 60_000)
            .apply()
    }

    private fun oauth(path: String, vararg p: Pair<String, String>): JSONObject {
        val url = "$API/oauth2/$path".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", BuildConfig.KINOPUB_CLIENT_ID)
            .addQueryParameter("client_secret", BuildConfig.KINOPUB_CLIENT_SECRET)
            .apply { p.forEach { addQueryParameter(it.first, it.second) } }.build()
        http.newCall(Request.Builder().url(url).post(FormBody.Builder().build()).build()).execute().use { r ->
            val body = JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
            if (!r.isSuccessful || body.has("error")) throw KpError(body.optString("error", "HTTP ${r.code}"))
            return body
        }
    }

    @Synchronized
    private fun token(): String {
        if (System.currentTimeMillis() < sp.getLong("expires", 0)) return sp.getString("access", "").orEmpty()
        val refresh = sp.getString("refresh", "").orEmpty()
        if (refresh.isBlank()) throw KpError("not_logged_in")
        try {
            saveTokens(oauth("token", "grant_type" to "refresh_token", "refresh_token" to refresh))
        } catch (e: KpError) {
            if (e.message == "invalid_grant" || e.message == "invalid_client") logout()
            throw e
        }
        return sp.getString("access", "").orEmpty()
    }

    // ---------- запросы ----------

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun get(path: String, vararg p: Pair<String, Any?>): JSONObject {
        val url = "$API$path".toHttpUrl().newBuilder()
            .apply { p.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) } }.build()
        return call(Request.Builder().url(url).get())
    }

    private fun post(path: String, vararg p: Pair<String, String>): JSONObject {
        val form = FormBody.Builder().apply { p.forEach { add(it.first, it.second) } }.build()
        return call(Request.Builder().url("$API$path").post(form))
    }

    private fun call(b: Request.Builder): JSONObject {
        val r = http.newCall(b.header("Authorization", "Bearer ${token()}").build()).execute()
        r.use {
            if (it.code == 401) { sp.edit().putLong("expires", 0).apply(); throw KpError("unauthorized") }
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw KpError("HTTP ${it.code}")
            return JSONObject(text)
        }
    }

    private fun list(j: JSONObject) = j.optJSONArray("items")?.let { a -> (0 until a.length()).map { item(a.getJSONObject(it)) }.distinctBy { it.id } } ?: emptyList()

    suspend fun fresh(type: String, page: Int = 1) =
        if (type == UHD) items(type, "created-", null, page) else io { list(get("/v1/items/fresh", "type" to type, "page" to page, "perpage" to 30)) }
    suspend fun hot(type: String, page: Int = 1) =
        if (type == UHD) items(type, "watchers-", null, page) else io { list(get("/v1/items/hot", "type" to type, "page" to page, "perpage" to 30)) }
    suspend fun popular(type: String, page: Int = 1) =
        if (type == UHD) items(type, "views-", null, page) else io { list(get("/v1/items/popular", "type" to type, "page" to page, "perpage" to 30)) }
    /** Каталог с фильтрами: [sort] — «views-», «created-», «rating-», «imdb_rating-», «kinopoisk_rating-», «year-». */
    suspend fun items(type: String, sort: String, genre: Int?, page: Int = 1) = io {
        if (type == UHD) {
            // «4K» в kino.pub — не тип видео, а фильтр по качеству: фильмы, у которых есть 2160p
            val q = uhdQualityId
            val r = list(get("/v1/items", "type" to "movie", "quality[]" to q, "sort" to sort, "genre" to genre, "page" to page, "perpage" to 30))
            Log.i(TAG, "4K: качество id=$q, пришло ${r.size}, качества: ${r.take(5).map { it.quality }}")
            r
        } else list(get("/v1/items", "type" to type, "sort" to sort, "genre" to genre, "page" to page, "perpage" to 30))
    }

    private const val UHD = "4k"

    /** id качества 2160p из справочника kino.pub (обычно 4). */
    private val uhdQualityId: Int by lazy {
        runCatching {
            val a = get("/v1/references/video-quality").optJSONArray("items") ?: JSONArray()
            (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optInt("quality") >= 2160 }?.optInt("id")
        }.getOrNull() ?: 4
    }

    private val genreCache = HashMap<String, List<Pair<Int, String>>>()

    /** Жанры для типа: id и название. */
    suspend fun genres(type: String): List<Pair<Int, String>> = genreCache[type] ?: io {
        val a = get("/v1/genres", "type" to if (type == UHD) "movie" else type).optJSONArray("items") ?: JSONArray()
        (0 until a.length()).map { a.getJSONObject(it) }.map { it.optInt("id") to it.optString("title") }
            .filter { it.second.isNotBlank() }.sortedBy { it.second }
    }.also { genreCache[type] = it }

    suspend fun search(q: String) = io { list(get("/v1/items/search", "q" to q, "perpage" to 40)) }
    suspend fun similar(id: Int) = io { list(get("/v1/items/similar", "id" to id)) }

    /** «Продолжить просмотр»: сериалы с новыми сериями и недосмотренные фильмы. */
    /** История просмотров, по одной записи на фильм/сериал — самая свежая. */
    suspend fun history(page: Int = 1): Pair<List<KpHistory>, Boolean> = io {
        val j = get("/v1/history", "page" to page, "perpage" to 50)
        val a = j.optJSONArray("history") ?: JSONArray()
        val list = (0 until a.length()).mapNotNull { i ->
            val h = a.optJSONObject(i) ?: return@mapNotNull null
            val it = h.optJSONObject("item") ?: return@mapNotNull null
            val m = h.optJSONObject("media") ?: JSONObject()
            val v = video(m, m.optInt("snumber", 0)).copy(time = h.optInt("time", 0))
            KpHistory(item(it), v, h.optLong("last_seen", 0))
        }.sortedByDescending { it.lastSeen }.distinctBy { it.item.id }
        val pg = j.optJSONObject("pagination")
        list to (pg != null && pg.optInt("current", page) < pg.optInt("total", 0))
    }

    suspend fun watching(): List<KpItem> = io {
        val serials = runCatching { list(get("/v1/watching/serials", "subscribed" to 1)) }.getOrDefault(emptyList())
        val movies = runCatching { list(get("/v1/watching/movies")) }.getOrDefault(emptyList())
        (serials.filter { it.newEpisodes > 0 } + movies + serials.filter { it.newEpisodes == 0 }).distinctBy { it.id }
    }

    suspend fun details(id: Int): KpDetails = io {
        val it = get("/v1/items/$id", "nolinks" to 1).getJSONObject("item")
        val videos = mutableListOf<KpVideo>()
        it.optJSONArray("seasons")?.let { seasons ->
            for (i in 0 until seasons.length()) {
                val s = seasons.getJSONObject(i)
                val eps = s.optJSONArray("episodes") ?: continue
                for (k in 0 until eps.length()) videos += video(eps.getJSONObject(k), s.optInt("number", i + 1))
            }
        }
        it.optJSONArray("videos")?.let { v -> for (k in 0 until v.length()) videos += video(v.getJSONObject(k), 0) }
        KpDetails(item(it), videos)
    }

    /** Ссылка на поток: HLS со всеми озвучками; качество — лучшее, что телевизор декодирует. */
    /** Все качества (лучшее первым) и субтитры. */
    suspend fun stream(mid: Int): Pair<List<KpFile>, List<Pair<String, String>>> = io {
        val j = get("/v1/items/media-links", "mid" to mid)
        val files = j.optJSONArray("files") ?: JSONArray()
        val hevc = hevcSupported
        val all = (0 until files.length()).map { files.getJSONObject(it) }
        val ok = all.filter { hevc || it.optString("codec") != "h265" }.ifEmpty { all }
        val list = ok.mapNotNull { f ->
            val urls = f.optJSONObject("url") ?: f.optJSONObject("urls") ?: JSONObject()
            val url = listOf("hls4", "hls2", "hls", "http").firstNotNullOfOrNull { k -> urls.optString(k).takeIf { it.isNotBlank() } }
                ?: return@mapNotNull null
            val h = f.optInt("h")
            val q = f.optString("quality").ifBlank { "${h}p" }
            KpFile(q + if (f.optString("codec") == "h265") " · HEVC" else "", h, url, f.optInt("w"))
        }.sortedByDescending { it.h }.distinctBy { it.label }
        if (list.isEmpty()) throw KpError("Нет ссылки на видео")
        val subs = j.optJSONArray("subtitles")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.optBoolean("embed") }
                .map { it.optString("lang") to it.optString("url") }.filter { it.second.isNotBlank() }
        } ?: emptyList()
        list to subs
    }

    /** Отметка, где остановились (как делает приложение kino.pub — раз в ~30 с). */
    suspend fun markTime(item: Int, video: KpVideo, seconds: Int) = io {
        runCatching {
            if (video.season > 0) get("/v1/watching/marktime", "id" to item, "video" to video.number, "season" to video.season, "time" to seconds)
            else get("/v1/watching/marktime", "id" to item, "video" to video.number, "time" to seconds)
        }.onFailure { Log.w(TAG, "marktime: ${it.message}") }
        Unit
    }

    @Volatile private var deviceSynced = false

    /**
     * kino.pub отдаёт 4K, HEVC и HDR только устройствам, у которых это включено в настройках
     * (kinoapi.com/api_device.html). Включаем то, что телевизор действительно тянет, — раз за запуск.
     */
    suspend fun syncDevice() = io {
        if (deviceSynced || !loggedIn) return@io
        runCatching {
            val dev = get("/v1/device/info").getJSONObject("device")
            val id = dev.getInt("id")
            val cur = dev.optJSONObject("settings") ?: JSONObject()
            fun on(k: String): Boolean {
                val v = cur.optJSONObject(k)?.opt("value") ?: cur.opt(k)
                return v == true || v == 1 || v == "1" || v == "true"
            }
            val want = linkedMapOf("supportHevc" to hevcSupported, "support4k" to uhdSupported, "supportHdr" to hdrSupported)
            Log.i(TAG, "устройство $id: " + want.entries.joinToString { (k, can) -> "$k=${on(k)} (тянет: $can)" })
            val change = want.filter { (k, can) -> can && !on(k) }.keys
            if (change.isNotEmpty()) {
                post("/v1/device/$id/settings", *change.map { it to "1" }.toTypedArray())
                Log.i(TAG, "включил в kino.pub: $change")
            }
            deviceSynced = true
        }.onFailure { Log.w(TAG, "настройки устройства: ${it.message}") }
        Unit
    }

    /** Декодер HEVC тянет 3840×2160 и экран умеет 4K. */
    private val uhdSupported by lazy {
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            !c.isEncoder && c.supportedTypes.any { it.equals("video/hevc", true) } && runCatching {
                c.getCapabilitiesForType("video/hevc").videoCapabilities.isSizeSupported(3840, 2160)
            }.getOrDefault(false)
        }
        decoder && display()?.supportedModes?.any { maxOf(it.physicalWidth, it.physicalHeight) >= 3840 } == true
    }

    /** Экран показывает HDR, а декодер — HEVC (10 бит). */
    @Suppress("DEPRECATION")
    private val hdrSupported by lazy { hevcSupported && display()?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true }

    private fun display() = runCatching {
        (ctx.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(android.view.Display.DEFAULT_DISPLAY)
    }.getOrNull()

    private val hevcSupported by lazy {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            !c.isEncoder && c.supportedTypes.any { it.equals("video/hevc", true) }
        }
    }

    // ---------- разбор ----------

    private fun names(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i)?.optString("title")?.takeIf { t -> t.isNotBlank() } } } ?: emptyList()

    private fun item(j: JSONObject): KpItem {
        val full = j.optString("title")
        val parts = full.split(" / ", limit = 2)
        val posters = j.optJSONObject("posters") ?: JSONObject()
        val dur = j.optJSONObject("duration")
        return KpItem(
            id = j.optInt("id"),
            title = parts[0].trim(),
            original = parts.getOrNull(1)?.trim().orEmpty(),
            type = j.optString("type"),
            year = j.optInt("year"),
            plot = j.optString("plot").trim(),
            genres = names(j.optJSONArray("genres")),
            countries = names(j.optJSONArray("countries")),
            poster = posters.optString("big").ifBlank { posters.optString("medium") },
            wide = posters.optString("wide"),
            imdb = j.optDouble("imdb_rating", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            kp = j.optDouble("kinopoisk_rating", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            quality = j.optInt("quality"),
            duration = dur?.optDouble("average", 0.0)?.toInt() ?: 0,
            newEpisodes = j.optInt("new", 0),
            cast = j.optString("cast").trim(),
            director = j.optString("director").trim(),
            imdbId = j.optInt("imdb", 0),
        )
    }

    private fun video(j: JSONObject, season: Int): KpVideo {
        val w = j.optJSONObject("watching")
        return KpVideo(
            id = j.optInt("id"), season = season, number = j.optInt("number"),
            title = j.optString("title"), thumb = j.optString("thumbnail"), duration = j.optInt("duration"),
            time = w?.optInt("time", 0) ?: 0,
            watched = (w?.optInt("status", -1) ?: -1) == 1 || j.optInt("watched", 0) == 1,
            audios = j.optJSONArray("audios")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .sortedBy { it.optInt("index", 0) }.map { audioLabel(it) } } ?: emptyList(),
        )
    }

    private fun audioLabel(a: JSONObject): String {
        val who = a.optJSONObject("author")?.optString("title")?.takeIf { it.isNotBlank() }
            ?: a.optJSONObject("type")?.optString("title")?.takeIf { it.isNotBlank() }
        val lang = a.optString("lang").uppercase().takeIf { it.isNotBlank() }
        val ch = if (a.optInt("channels") >= 6) "5.1" else null
        return listOfNotNull(who, lang, ch).joinToString(" · ").ifBlank { "Дорожка ${a.optInt("index", 0)}" }
    }
}

fun fmtDuration(s: Int): String = if (s >= 3600) "${s / 3600} ч ${s % 3600 / 60} мин" else "${s / 60} мин"
fun fmtTime(s: Int): String = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
