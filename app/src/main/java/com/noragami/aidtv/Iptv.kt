package com.noragami.aidtv

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import kotlinx.coroutines.sync.withPermit
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Канал из плейлиста M3U. */
data class TvChannel(
    val key: String,        // стабильный ключ: имя + группа
    val name: String,
    val tvgId: String,
    val logo: String,
    val group: String,
    val url: String,
    val archiveDays: Int,
)

/** Передача из программы XMLTV; время — unix, мс. */
data class Prog(val start: Long, val stop: Long, val title: String, val desc: String, val icon: String = "") {
    fun progress(now: Long) = ((now - start).toFloat() / (stop - start).coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * IPTV: плейлист M3U (ссылка из настроек или файл playlist.m3u в папке приложения)
 * и программа передач XMLTV (ссылка из настроек или url-tvg из плейлиста).
 * Программу разбираем потоком, оставляем только наши каналы на ~1,5 суток и кэшируем.
 */
object Iptv {
    val channels = MutableStateFlow<List<TvChannel>>(emptyList())
    val epg = MutableStateFlow<Map<String, List<Prog>>>(emptyMap())
    val status = MutableStateFlow("")
    val epgStatus = MutableStateFlow("")

    const val ADULT = "Для взрослых"
    private const val EPG_TTL = 12 * 3600_000L

    private lateinit var ctx: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private var loading = false
    private var tvgUrl = ""

    fun init(c: Context) { if (!::ctx.isInitialized) ctx = c.applicationContext }

    /** Файл, который можно положить с компьютера: adb push playlist.m3u <этот путь>. */
    fun localFile(): File = File(ctx.getExternalFilesDir(null), "playlist.m3u")

    val configured get() = Prefs(ctx).playlistUrl.isNotBlank() || localFile().exists()

    fun load(force: Boolean = false) {
        if (loading || (!force && channels.value.isNotEmpty())) return
        loading = true
        scope.launch {
            try {
                val prefs = Prefs(ctx)
                val text = when {
                    prefs.playlistUrl.isNotBlank() -> {
                        status.value = "Загружаю плейлист…"
                        val cache = File(ctx.filesDir, "playlist.m3u")
                        try {
                            fetch(prefs.playlistUrl).use { it.readBytes() }.decodeToString().also { cache.writeText(it) }
                        } catch (e: Exception) {
                            if (cache.exists()) cache.readText() else throw e
                        }
                    }
                    localFile().exists() -> localFile().readText()
                    else -> { status.value = ""; channels.value = emptyList(); return@launch }
                }
                val list = parseM3u(text)
                channels.value = list
                status.value = if (list.isEmpty()) "В плейлисте нет каналов" else ""
                loadEpg(prefs.epgUrl.ifBlank { tvgUrl }, list, force)
            } catch (e: Exception) {
                status.value = "Плейлист не загрузился: ${e.message}"
            } finally { loading = false }
        }
    }

    private fun fetch(url: String): InputStream {
        val r = http.newCall(Request.Builder().url(url).header("User-Agent", "AidTV").build()).execute()
        if (!r.isSuccessful) { r.close(); throw IllegalStateException("HTTP ${r.code}") }
        return r.body!!.byteStream()
    }

    // ---------- M3U ----------

    private val attr = Regex("""([\w-]+)="([^"]*)"""")

    private fun parseM3u(text: String): List<TvChannel> {
        val out = ArrayList<TvChannel>()
        var info: String? = null
        var grp = ""
        tvgUrl = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("#EXTM3U") -> tvgUrl = attr.findAll(line)
                    .firstOrNull { it.groupValues[1] == "url-tvg" || it.groupValues[1] == "x-tvg-url" }
                    ?.groupValues?.get(2)?.split(',')?.firstOrNull()?.trim().orEmpty()
                line.startsWith("#EXTINF") -> { info = line; grp = "" }
                line.startsWith("#EXTGRP:") -> grp = line.removePrefix("#EXTGRP:").trim()
                line.startsWith("#") -> {}
                info != null -> {
                    val a = attr.findAll(info!!).associate { it.groupValues[1] to it.groupValues[2] }
                    val i = info!!
                    val name = (if ("\"," in i) i.substringAfterLast("\",") else i.substringAfter(",")).trim()
                        .ifBlank { a["tvg-name"].orEmpty() }
                    val group = a["group-title"]?.takeIf { it.isNotBlank() } ?: grp.ifBlank { "Без группы" }
                    val days = (a["tvg-rec"] ?: a["catchup-days"] ?: a["timeshift"])?.toIntOrNull() ?: 0
                    out += TvChannel("$group|$name", name, a["tvg-id"].orEmpty(), a["tvg-logo"].orEmpty(), group, line, days)
                    info = null
                }
            }
        }
        return out.distinctBy { it.key }
    }

    // ---------- XMLTV ----------

    private fun loadEpg(url: String, list: List<TvChannel>, force: Boolean) {
        if (url.isBlank()) { epgStatus.value = "Программы передач нет"; return }
        val ids = list.map { it.tvgId }.filter { it.isNotBlank() }.toSet()
        val cache = File(ctx.filesDir, "epg.tsv")
        if (cache.exists()) {
            runCatching { epg.value = readCache(cache, ids) }
            val needPast = list.any { it.archiveDays > 0 } &&
                (epg.value.values.flatten().minOfOrNull { it.start } ?: Long.MAX_VALUE) > System.currentTimeMillis() - 86_400_000L
            if (!force && !needPast && System.currentTimeMillis() - cache.lastModified() < EPG_TTL && epg.value.isNotEmpty()) return
        }
        epgStatus.value = "Обновляю программу передач…"
        try {
            val map = fetch(url).use { parseXmltv(it, ids) }
            if (map.isNotEmpty()) {
                epg.value = map
                writeCache(cache, map)
            }
            epgStatus.value = ""
        } catch (e: Exception) {
            epgStatus.value = "Программа передач не загрузилась: ${e.message}"
        }
    }

    private val xmlTime = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)

    private fun time(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        return runCatching {
            val t = s.trim()
            (if (t.length > 14) xmlTime.parse(t) else SimpleDateFormat("yyyyMMddHHmmss", Locale.US).parse(t.take(14)))!!.time
        }.getOrDefault(0)
    }

    private fun parseXmltv(input: InputStream, ids: Set<String>): Map<String, List<Prog>> {
        val buf = BufferedInputStream(input, 1 shl 16)
        buf.mark(2)
        val gz = buf.read() == 0x1f && buf.read() == 0x8b
        buf.reset()
        val stream = if (gz) GZIPInputStream(buf, 1 shl 16) else buf
        val now = System.currentTimeMillis()
        val days = channels.value.maxOfOrNull { it.archiveDays }?.coerceIn(0, 7) ?: 0
        val from = now - maxOf(6 * 3600_000L, days * 86_400_000L)  // для архива — назад на его глубину
        val to = now + 36 * 3600_000L
        val out = HashMap<String, ArrayList<Prog>>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(stream, null)
        var ch: String? = null
        var start = 0L
        var stop = 0L
        var title = ""
        var desc = ""
        var icon = ""
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) when (p.name) {
                "programme" -> {
                    val id = p.getAttributeValue(null, "channel")
                    ch = null
                    if (id != null && id in ids) {
                        start = time(p.getAttributeValue(null, "start"))
                        stop = time(p.getAttributeValue(null, "stop"))
                        if (stop > from && start < to) { ch = id; title = ""; desc = ""; icon = "" }
                    }
                }
                "title" -> if (ch != null && title.isEmpty()) title = p.nextText().trim()
                "desc" -> if (ch != null && desc.isEmpty()) desc = p.nextText().trim().take(400)
                "icon" -> if (ch != null && icon.isEmpty()) icon = p.getAttributeValue(null, "src").orEmpty().trim()
            } else if (ev == XmlPullParser.END_TAG && p.name == "programme") {
                ch?.let { out.getOrPut(it) { ArrayList() } += Prog(start, stop, title, desc, icon) }
                ch = null
            }
            ev = p.next()
        }
        return out.mapValues { (_, v) -> v.sortedBy { it.start } }
    }

    private fun writeCache(f: File, map: Map<String, List<Prog>>) = runCatching {
        f.bufferedWriter().use { w ->
            for ((id, list) in map) for (g in list) {
                w.write(id); w.write("\t"); w.write(g.start.toString()); w.write("\t"); w.write(g.stop.toString()); w.write("\t")
                w.write(g.title.replace('\t', ' ').replace('\n', ' ')); w.write("\t")
                w.write(g.desc.replace('\t', ' ').replace('\n', ' ')); w.write("\t")
                w.write(g.icon); w.write("\n")
            }
        }
    }

    private fun readCache(f: File, ids: Set<String>): Map<String, List<Prog>> {
        val out = HashMap<String, ArrayList<Prog>>()
        f.forEachLine { line ->
            val c = line.split('\t')
            if (c.size >= 5 && c[0] in ids) out.getOrPut(c[0]) { ArrayList() } += Prog(c[1].toLong(), c[2].toLong(), c[3], c[4], c.getOrElse(5) { "" })
        }
        return out
    }

    // ---------- картинки передач ----------

    private val arts = java.util.concurrent.ConcurrentHashMap<String, String>()   // название → картинка ("" — не нашли)
    private val artLock = kotlinx.coroutines.sync.Semaphore(2)

    /** «х/ф Идеальный брат» → «Идеальный брат»: только фильмы, мультфильмы и сериалы. Иначе null. */
    private fun artQuery(title: String): String? {
        val m = Regex("""^\s*(х/ф|м/ф|т/с|м/с|д/ф|д/с|а/ф|фильм|сериал)\s*(.+)$""", RegexOption.IGNORE_CASE).find(title) ?: return null
        // «Симпсоны 30 ┊ 11»: после разделителя — номер серии (в программе встречаются ┊ ┆ ¦ |)
        return m.groupValues[2].split(Regex("""[┊┆¦|│]"""))[0].substringBefore(" (")
            .replace(Regex("""[«»"]"""), "").trim()
            .replace(Regex("""\s+\d+(\s*(сезон|с\.).*)?$""", RegexOption.IGNORE_CASE), "")   // «Симпсоны 10», «Райский 2» — номер сезона
            .replace(Regex("""\.\s*\d+\s*(-я\s*)?серия.*$""", RegexOption.IGNORE_CASE), "")    // «…. 5 серия»
            .trim().takeIf { it.length >= 2 }
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\p{N}]"""), "")

    /** Картинка к передаче: из программы передач, иначе постер с kino.pub — только при точном совпадении названия. */
    suspend fun art(p: Prog): String? {
        if (p.icon.isNotBlank()) return p.icon
        val q = artQuery(p.title) ?: return null
        arts[q]?.let { return it.ifBlank { null } }
        val found = artLock.withPermit {
            arts[q] ?: run {
                val n = norm(q)
                // «В ролях: Николай Наумов, Зоя Бербер…» — фамилии для проверки, что это та самая работа
                val actors = Regex("""В ролях:\s*([^.]+)""").find(p.desc)?.groupValues?.get(1).orEmpty()
                    .split(',').map { it.trim().substringAfterLast(' ').lowercase() }.filter { it.length >= 3 }.take(4)
                // 1) kino.pub — если вошли; 2) каталог JustWatch (русские названия, без входа)
                val serial = Regex("""^\s*(т/с|м/с|д/с|сериал)""", RegexOption.IGNORE_CASE).containsMatchIn(p.title)
                val kp = if (KinoPub.loggedIn) runCatching {
                    KinoPub.search(q)
                        .filter { k -> k.isSerial == serial && (norm(k.title) == n || norm(k.original) == n) }
                        .filter { k -> actors.isEmpty() || actors.any { it in k.cast.lowercase() } }
                        // одно название бывает у разных работ: сначала российская (оригинал по-русски)
                        .sortedByDescending { k -> k.original.isBlank() || k.original.any { it in 'а'..'я' || it in 'А'..'Я' } }
                        .firstOrNull()?.let { it.wide.ifBlank { it.poster } }
                }.getOrNull() else null
                // в JustWatch актёры латиницей — сверить нельзя, поэтому только для передач без списка актёров
                kp ?: (if (actors.isEmpty()) runCatching { JustWatch.image(q) { norm(it) == n } }.getOrNull() else null) ?: ""
            }
        }
        arts[q] = found
        return found.ifBlank { null }
    }

    // ---------- архив ----------

    /** Ссылка на запись передачи (Flussonic: video.m3u8 → video-<начало>-<длительность>.m3u8). */
    fun archiveUrl(ch: TvChannel, p: Prog): String? {
        if (ch.archiveDays <= 0) return null
        val start = p.start / 1000
        val dur = ((p.stop - p.start) / 1000).coerceAtLeast(60)
        val q = ch.url.indexOf('?').let { if (it < 0) ch.url.length else it }
        val base = ch.url.substring(0, q)
        val tail = ch.url.substring(q)
        val name = base.substringAfterLast('/')
        val stem = name.substringBeforeLast('.', name).ifBlank { "index" }.let { if (it == "mpegts") "index" else it }
        val ext = if (name.endsWith(".ts") || name == "mpegts") "ts" else "m3u8"
        return base.substringBeforeLast('/') + "/$stem-$start-$dur.$ext" + tail
    }

    /** Передачи канала, которые можно смотреть из архива, и ближайшие будущие. */
    fun guide(ch: TvChannel, t: Long = System.currentTimeMillis()): List<Prog> {
        val from = t - ch.archiveDays * 86_400_000L
        return epg.value[ch.tvgId].orEmpty().filter { it.stop > from && it.start < t + 12 * 3600_000L }
    }

    // ---------- что сейчас ----------

    fun now(ch: TvChannel, t: Long = System.currentTimeMillis()): Prog? =
        epg.value[ch.tvgId]?.firstOrNull { it.start <= t && t < it.stop }

    fun next(ch: TvChannel, t: Long = System.currentTimeMillis()): Prog? =
        epg.value[ch.tvgId]?.firstOrNull { it.start >= t }

    /** Недавние каналы — сначала, потом по порядку плейлиста (без «для взрослых»). */
    fun homeRow(limit: Int = 14): List<TvChannel> {
        val all = channels.value
        val recent = Prefs(ctx).recentChannels.mapNotNull { k -> all.firstOrNull { it.key == k } }
        return (recent + all).filter { it.group != ADULT }.distinctBy { it.key }.take(limit)
    }

    fun remember(ch: TvChannel) {
        val p = Prefs(ctx)
        p.recentChannels = (listOf(ch.key) + p.recentChannels.filter { it != ch.key }).take(20)
    }
}

private val hm = SimpleDateFormat("HH:mm", Locale("ru"))
fun hhmm(t: Long): String = hm.format(java.util.Date(t))
