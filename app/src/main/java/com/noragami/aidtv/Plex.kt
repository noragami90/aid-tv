package com.noragami.aidtv

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Код для входа: его вводят на plex.tv/link. */
data class PxPin(val id: Long, val code: String, val expiresIn: Int)

/** Сервер Plex из аккаунта: адреса — по порядку предпочтения (локальные, внешние, relay). */
data class PxServer(val id: String, val name: String, val token: String, val owned: Boolean, val conns: List<PxConn>)
data class PxConn(val uri: String, val local: Boolean, val relay: Boolean)

/** Библиотека на сервере: type — movie или show. */
data class PxSection(val key: String, val type: String, val title: String)

class PxError(msg: String) : Exception(msg)

/**
 * Клиент Plex: вход по коду (plex.tv/link), сервер из аккаунта, библиотеки, поиск,
 * «Продолжить», поток и отметки «где остановились». Фильмы и сериалы Plex — те же
 * [KpItem]/[KpVideo], что у kino.pub (source = "plex"), поэтому карточки, каталог
 * и плеер общие. Токен и выбранный сервер — в памяти телевизора.
 */
object Plex {
    private const val TAG = "Plex"
    private const val TV = "https://plex.tv/api/v2"
    private const val PRODUCT = "Aid TV"   // заголовки OkHttp — только ASCII
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val probe = http.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("plex", Context.MODE_PRIVATE)

    fun init(c: Context) { if (!::ctx.isInitialized) ctx = c.applicationContext }

    /** Постоянный идентификатор этого телевизора для Plex. */
    private val clientId: String
        get() = sp.getString("cid", null) ?: UUID.randomUUID().toString().also { sp.edit().putString("cid", it).apply() }

    val loggedIn get() = sp.getString("token", "").orEmpty().isNotBlank()
    /** Вошли и выбран сервер, до которого достучались. */
    val ready get() = loggedIn && base.isNotBlank()
    val serverName get() = sp.getString("name", "").orEmpty()
    /** Сервер в той же сети (а не через интернет или relay). */
    val isLocal get() = sp.getBoolean("local", false)

    private val base get() = sp.getString("url", "").orEmpty()
    private val serverToken get() = sp.getString("stoken", "").orEmpty().ifBlank { sp.getString("token", "").orEmpty() }

    fun logout() {
        val id = clientId
        sp.edit().clear().putString("cid", id).apply()
        sections = null
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun ascii(s: String) = s.filter { it.code in 32..126 }.ifBlank { "Android TV" }

    private fun Request.Builder.plex(token: String?): Request.Builder = apply {
        header("Accept", "application/json")
        header("X-Plex-Product", PRODUCT)
        header("X-Plex-Version", BuildConfig.VERSION_NAME)
        header("X-Plex-Client-Identifier", clientId)
        header("X-Plex-Platform", "Android")
        header("X-Plex-Platform-Version", Build.VERSION.RELEASE)
        header("X-Plex-Device", ascii(Build.MODEL))
        header("X-Plex-Device-Name", PRODUCT)
        header("X-Plex-Language", "ru")
        if (!token.isNullOrBlank()) header("X-Plex-Token", token)
    }

    // ---------- вход и сервер ----------

    /** plex.tv: ответ как текст (JSON-объект или массив). */
    private fun tv(method: String, path: String): String {
        val b = Request.Builder().url("$TV$path").plex(sp.getString("token", null))
        if (method == "POST") b.post(ByteArray(0).toRequestBody()) else b.get()
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401) throw PxError("unauthorized")
            if (!r.isSuccessful) throw PxError("plex.tv: HTTP ${r.code}")
            return text
        }
    }

    suspend fun pin(): PxPin = io {
        val j = JSONObject(tv("POST", "/pins"))   // без strong=true — короткий код для plex.tv/link
        PxPin(j.getLong("id"), j.getString("code"), j.optInt("expiresIn", 900))
    }

    /** true — вошли и нашли сервер; false — ещё ждём подтверждения. */
    suspend fun pollPin(id: Long): Boolean = io {
        val j = JSONObject(tv("GET", "/pins/$id"))
        if (j.isNull("authToken") || j.optString("authToken").isBlank()) return@io false
        sp.edit().putString("token", j.getString("authToken")).apply()
        val list = serversSync()
        if (list.isEmpty()) throw PxError("В аккаунте Plex нет ни одного сервера")
        if (list.none { connectSync(it) }) throw PxError("Сервер «${list.first().name}» не отвечает — он включён?")
        true
    }

    suspend fun servers(): List<PxServer> = io { serversSync() }

    /** Подключиться к серверу: проверяем адреса по порядку, запоминаем первый рабочий. */
    suspend fun connect(s: PxServer): Boolean = io { connectSync(s) }

    private fun serversSync(): List<PxServer> {
        val a = JSONArray(tv("GET", "/resources?includeHttps=1&includeRelay=1"))
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { it.optString("provides").split(',').contains("server") }
            .map { r ->
                val cs = r.optJSONArray("connections") ?: JSONArray()
                val all = (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }
                val list = mutableListOf<PxConn>()
                // локальные: и https-адрес plex.direct, и простой http://ip:порт (если роутер режет plex.direct)
                for (c in all.filter { it.optBoolean("local") && !it.optBoolean("relay") }) {
                    list += PxConn(c.optString("uri"), true, false)
                    val addr = c.optString("address"); val port = c.optInt("port", 32400)
                    if (addr.isNotBlank() && !addr.contains(':')) list += PxConn("http://$addr:$port", true, false)
                }
                for (c in all.filter { !it.optBoolean("local") && !it.optBoolean("relay") }) list += PxConn(c.optString("uri"), false, false)
                for (c in all.filter { it.optBoolean("relay") }) list += PxConn(c.optString("uri"), false, true)
                PxServer(r.optString("clientIdentifier"), r.optString("name"), r.optString("accessToken"),
                    r.optBoolean("owned"), list.filter { it.uri.isNotBlank() }.distinctBy { it.uri })
            }
            .sortedByDescending { it.owned }
    }

    private fun reachable(uri: String, token: String): Boolean = runCatching {
        probe.newCall(Request.Builder().url("$uri/identity").plex(token).get().build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun connectSync(s: PxServer): Boolean {
        val c = s.conns.firstOrNull { reachable(it.uri, s.token) } ?: return false
        sp.edit().putString("server", s.id).putString("name", s.name).putString("stoken", s.token)
            .putString("url", c.uri).putBoolean("local", c.local).apply()
        sections = null
        Log.i(TAG, "сервер ${s.name}: ${c.uri}")
        return true
    }

    /** Адрес сервера перестал отвечать (сменился IP, ушли из дома) — ищем рабочий заново. */
    @Synchronized
    private fun reconnect(): Boolean {
        val id = sp.getString("server", "").orEmpty()
        val s = runCatching { serversSync() }.getOrNull()?.let { l -> l.firstOrNull { it.id == id } ?: l.firstOrNull() } ?: return false
        return connectSync(s)
    }

    // ---------- запросы к серверу ----------

    private fun url(path: String, p: Array<out Pair<String, Any?>>) = "$base$path".toHttpUrl().newBuilder()
        .apply { p.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) } }.build()

    private fun raw(path: String, vararg p: Pair<String, Any?>): String = request("GET", path, *p)

    private fun request(method: String, path: String, vararg p: Pair<String, Any?>): String {
        if (!loggedIn) throw PxError("not_logged_in")
        if (base.isBlank() && !reconnect()) throw PxError("Сервер Plex не отвечает")
        fun once(): String = http.newCall(Request.Builder().url(url(path, p)).plex(serverToken)
            .method(method, if (method == "GET") null else ByteArray(0).toRequestBody()).build()).execute().use { r ->
            if (r.code == 401) throw PxError("unauthorized")
            if (!r.isSuccessful) throw PxError("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        return try { once() } catch (e: IOException) {
            val was = base
            if (reconnect() && base != was) once() else throw PxError("Сервер Plex не отвечает")
        }
    }

    /** MediaContainer ответа сервера. */
    private fun mc(path: String, vararg p: Pair<String, Any?>): JSONObject =
        raw(path, *p).ifBlank { "{}" }.let { JSONObject(it).optJSONObject("MediaContainer") ?: JSONObject() }

    private fun metas(m: JSONObject) = m.optJSONArray("Metadata")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()

    /** Картинка через уменьшалку сервера — телевизору не нужны исходники по 5 МБ. */
    fun img(path: String, w: Int, h: Int): String {
        if (path.isBlank() || base.isBlank()) return ""
        if (path.startsWith("http")) return path
        return "$base/photo/:/transcode".toHttpUrl().newBuilder()
            .addQueryParameter("width", "$w").addQueryParameter("height", "$h")
            .addQueryParameter("minSize", "1").addQueryParameter("upscale", "1")
            .addQueryParameter("url", path).addQueryParameter("X-Plex-Token", serverToken)
            .build().toString()
    }

    @Volatile private var sections: List<PxSection>? = null

    /** Библиотеки фильмов и сериалов. */
    suspend fun sections(): List<PxSection> = sections ?: io {
        val a = mc("/library/sections").optJSONArray("Directory") ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { it.optString("type") == "movie" || it.optString("type") == "show" }
            .map { PxSection(it.optString("key"), it.optString("type"), it.optString("title")) }
    }.also { sections = it }

    /** Библиотека постранично. [sort] — «addedAt:desc», «titleSort», «audienceRating:desc», «year:desc». */
    suspend fun library(section: String, sort: String, genre: Int?, page: Int = 1, size: Int = 30): List<KpItem> = io {
        metas(mc("/library/sections/$section/all", "sort" to sort, "genre" to genre,
            "X-Plex-Container-Start" to (page - 1) * size, "X-Plex-Container-Size" to size)).map { item(it) }
    }

    suspend fun genres(section: String): List<Pair<Int, String>> = io {
        val a = mc("/library/sections/$section/genre").optJSONArray("Directory") ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { d ->
            val k = d.optString("key").substringAfter("genre=").substringAfterLast('/').toIntOrNull()
            if (k == null || d.optString("title").isBlank()) null else k to d.optString("title")
        }.sortedBy { it.second }
    }

    /** Недавно добавленное из всех библиотек этого типа, свежее первым. */
    suspend fun recent(type: String, limit: Int = 30): List<KpItem> {
        val secs = sections().filter { it.type == type }
        return secs.flatMap { s -> runCatching { library(s.key, "addedAt:desc", null, 1, limit) }.getOrDefault(emptyList()) }
            .sortedByDescending { it.added }.take(limit)
    }

    /** «Продолжить просмотр»: начатые фильмы и следующие серии. */
    suspend fun continueWatching(): List<KpItem> = io {
        val list = runCatching { metas(mc("/library/onDeck", "X-Plex-Container-Size" to 20)) }.getOrDefault(emptyList())
            .ifEmpty {
                runCatching {
                    val hubs = mc("/hubs/continueWatching").optJSONArray("Hub") ?: JSONArray()
                    (0 until hubs.length()).mapNotNull { hubs.optJSONObject(it) }.flatMap { metas(it) }
                }.getOrDefault(emptyList())
            }
        list.mapNotNull { m ->
            when (m.optString("type")) {
                "movie" -> {
                    val left = (m.optLong("duration") - m.optLong("viewOffset")) / 1000
                    item(m).copy(note = if (m.optLong("viewOffset") > 0) "Plex · осталось ${fmtDuration(left.toInt().coerceAtLeast(60))}" else "Plex · фильм")
                }
                "episode" -> KpItem(
                    id = m.optString("grandparentRatingKey").toIntOrNull() ?: return@mapNotNull null,
                    title = m.optString("grandparentTitle"), original = "", type = "serial", year = 0, plot = m.optString("summary"),
                    genres = emptyList(), countries = emptyList(),
                    poster = img(m.optString("grandparentThumb"), 300, 450),
                    wide = img(m.optString("thumb").ifBlank { m.optString("grandparentArt") }, 400, 225),
                    imdb = 0.0, kp = 0.0, quality = 0, duration = 0, source = SOURCE,
                    note = "Plex · С${m.optInt("parentIndex")} Э${m.optInt("index")}",
                )
                else -> null
            }
        }.distinctBy { it.id }
    }

    suspend fun search(q: String): List<KpItem> = io {
        val hubs = mc("/hubs/search", "query" to q, "limit" to 20).optJSONArray("Hub") ?: JSONArray()
        (0 until hubs.length()).mapNotNull { hubs.optJSONObject(it) }
            .filter { it.optString("type") == "movie" || it.optString("type") == "show" }
            .flatMap { metas(it) }
            .filter { it.optString("type") == "movie" || it.optString("type") == "show" }
            .map { item(it) }.distinctBy { it.id }
    }

    suspend fun similar(id: Int): List<KpItem> = io {
        val hubs = mc("/hubs/metadata/$id/related").optJSONArray("Hub") ?: JSONArray()
        (0 until hubs.length()).mapNotNull { hubs.optJSONObject(it) }.flatMap { metas(it) }
            .filter { it.optString("type") == "movie" || it.optString("type") == "show" }
            .map { item(it) }.filter { it.id != id }.distinctBy { it.id }.take(30)
    }

    suspend fun details(id: Int): KpDetails = io {
        val m = metas(mc("/library/metadata/$id")).firstOrNull() ?: throw PxError("Нет в библиотеке")
        val itm = item(m)
        val videos = if (itm.isSerial) metas(mc("/library/metadata/$id/allLeaves")).map { e -> video(e) }
            .sortedWith(compareBy({ v -> v.season }, { v -> v.number }))
        else listOf(video(m).copy(season = 0, number = 1))
        KpDetails(itm, videos)
    }

    /**
     * Что проигрывать: первым — исходный файл как есть (быстро, без нагрузки на компьютер),
     * дальше — перекодирование на сервере (если телевизор не потянет звук DTS/TrueHD или кодек).
     */
    suspend fun stream(v: KpVideo): Pair<List<KpFile>, List<Pair<String, String>>> = io {
        val m = metas(mc("/library/metadata/${v.id}")).firstOrNull() ?: throw PxError("Нет в библиотеке")
        val media = m.optJSONArray("Media")?.optJSONObject(0) ?: throw PxError("Нет файла")
        val part = media.optJSONArray("Part")?.optJSONObject(0) ?: throw PxError("Нет файла")
        val h = media.optInt("height")
        val tok = serverToken
        val files = mutableListOf(KpFile("Оригинал" + (qualityLabel(h).takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), h,
            "$base${part.optString("key")}".toHttpUrl().newBuilder().addQueryParameter("X-Plex-Token", tok).build().toString()))
        listOf(Triple("1080p", "1920x1080", 12000), Triple("720p", "1280x720", 4000), Triple("480p", "720x480", 1500))
            .filter { (_, res, _) -> h == 0 || res.substringAfter('x').toInt() <= maxOf(h, 480) }
            .forEach { (label, res, kbps) -> files += KpFile("$label · через сервер", res.substringAfter('x').toInt(), transcode(v.id, res, kbps)) }
        val streams = part.optJSONArray("Stream") ?: JSONArray()
        // при перекодировании сервер берёт выбранную в Plex дорожку — просим русскую, если она есть
        val audios = (0 until streams.length()).mapNotNull { streams.optJSONObject(it) }.filter { it.optInt("streamType") == 2 }
        val ru = audios.firstOrNull { it.optString("languageCode").startsWith("ru") || it.optString("language").startsWith("Рус") }
        if (ru != null && !ru.optBoolean("selected")) runCatching {
            request("PUT", "/library/parts/${part.optInt("id")}", "audioStreamID" to ru.optInt("id"), "allParts" to 1)
        }.onFailure { Log.w(TAG, "audioStreamID: ${it.message}") }
        val subs = (0 until streams.length()).mapNotNull { streams.optJSONObject(it) }
            .filter { it.optInt("streamType") == 3 && it.optString("key").isNotBlank() && it.optString("codec") == "srt" }
            .map { s ->
                (s.optString("languageCode").ifBlank { s.optString("displayTitle") }) to
                    "$base${s.optString("key")}".toHttpUrl().newBuilder().addQueryParameter("X-Plex-Token", tok).build().toString()
            }
        files to subs
    }

    private fun transcode(id: Int, res: String, kbps: Int): String = "$base/video/:/transcode/universal/start.m3u8".toHttpUrl().newBuilder()
        .addQueryParameter("path", "/library/metadata/$id")
        .addQueryParameter("mediaIndex", "0").addQueryParameter("partIndex", "0")
        .addQueryParameter("protocol", "hls").addQueryParameter("fastSeek", "1")
        .addQueryParameter("directPlay", "0").addQueryParameter("directStream", "1").addQueryParameter("directStreamAudio", "0")
        .addQueryParameter("videoResolution", res).addQueryParameter("maxVideoBitrate", "$kbps")
        .addQueryParameter("subtitles", "auto").addQueryParameter("location", if (isLocal) "lan" else "wan")
        .addQueryParameter("session", UUID.randomUUID().toString())
        .addQueryParameter("X-Plex-Token", serverToken).addQueryParameter("X-Plex-Client-Identifier", clientId)
        .addQueryParameter("X-Plex-Product", PRODUCT).addQueryParameter("X-Plex-Platform", "Android")
        .addQueryParameter("X-Plex-Device", ascii(Build.MODEL))
        .build().toString()

    /** Где остановились: сервер покажет это и в других приложениях Plex. [done] — досмотрено. */
    suspend fun markTime(v: KpVideo, seconds: Int, done: Boolean = false, state: String = "playing") = io {
        runCatching {
            if (done) raw("/:/scrobble", "key" to v.id, "identifier" to "com.plexapp.plugins.library")
            else raw("/:/timeline", "ratingKey" to v.id, "key" to "/library/metadata/${v.id}", "state" to state,
                "time" to seconds * 1000L, "duration" to v.duration * 1000L)
        }.onFailure { Log.w(TAG, "timeline: ${it.message}") }
        Unit
    }

    // ---------- разбор ----------

    const val SOURCE = "plex"

    private fun tags(j: JSONObject, k: String) = j.optJSONArray(k)?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("tag")?.takeIf { t -> t.isNotBlank() } }
    } ?: emptyList()

    private fun item(j: JSONObject): KpItem {
        val media = j.optJSONArray("Media")?.optJSONObject(0)
        val q = when (media?.optString("videoResolution").orEmpty().lowercase()) {
            "4k" -> 2160; "1080" -> 1080; "720" -> 720; "" -> media?.optInt("height") ?: 0; else -> 480
        }
        val title = j.optString("title")
        val audience = j.optDouble("audienceRating", 0.0).takeIf { !it.isNaN() } ?: 0.0
        val fromImdb = j.optString("audienceRatingImage").startsWith("imdb")
        return KpItem(
            id = j.optString("ratingKey").toIntOrNull() ?: 0,
            title = title,
            original = j.optString("originalTitle").takeIf { it != title }.orEmpty(),
            type = if (j.optString("type") == "show") "serial" else "movie",
            year = j.optInt("year"),
            plot = j.optString("summary").trim(),
            genres = tags(j, "Genre"),
            countries = tags(j, "Country"),
            poster = img(j.optString("thumb"), 300, 450),
            wide = img(j.optString("art"), 960, 540),
            imdb = if (fromImdb) audience else 0.0,
            kp = 0.0,
            score = if (fromImdb) 0.0 else audience.takeIf { it > 0 } ?: (j.optDouble("rating", 0.0).takeIf { !it.isNaN() } ?: 0.0),
            quality = q,
            duration = (j.optLong("duration") / 1000).toInt(),
            cast = tags(j, "Role").take(8).joinToString(", "),
            people = j.optJSONArray("Role")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { r ->
                    r.optString("tag").takeIf { it.isNotBlank() }?.let { n ->
                        Person(n, r.optString("role"), img(r.optString("thumb"), 300, 300))
                    }
                }
            } ?: emptyList(),
            director = tags(j, "Director").joinToString(", "),
            source = SOURCE,
            added = j.optLong("addedAt"),
        )
    }

    private fun video(j: JSONObject) = KpVideo(
        id = j.optString("ratingKey").toIntOrNull() ?: 0,
        season = j.optInt("parentIndex"),
        number = j.optInt("index"),
        title = j.optString("title"),
        thumb = img(j.optString("thumb"), 352, 198),
        duration = (j.optLong("duration") / 1000).toInt(),
        time = (j.optLong("viewOffset") / 1000).toInt(),
        watched = j.optInt("viewCount", 0) > 0 && j.optLong("viewOffset") == 0L,
    )
}

// ---------- общий доступ к источникам: kino.pub или Plex ----------

suspend fun detailsOf(k: KpItem): KpDetails = if (k.isPlex) Plex.details(k.id) else KinoPub.details(k.id)
suspend fun similarOf(k: KpItem): List<KpItem> = if (k.isPlex) Plex.similar(k.id) else KinoPub.similar(k.id)
fun sourceName(k: KpItem) = if (k.isPlex) "Plex" else "kino.pub"

/** Поиск сразу везде: сначала своя медиатека Plex, потом kino.pub. Ошибка — только если не ответил никто. */
suspend fun searchAll(q: String): List<KpItem> = kotlinx.coroutines.coroutineScope {
    val px = async { if (Plex.loggedIn) runCatching { Plex.search(q) } else Result.success(emptyList()) }
    val kp = async { if (KinoPub.loggedIn) runCatching { KinoPub.search(q) } else Result.success(emptyList()) }
    val a = px.await(); val b = kp.await()
    if (a.isFailure && b.isFailure) throw a.exceptionOrNull()!!
    a.getOrDefault(emptyList()) + b.getOrDefault(emptyList())
}
