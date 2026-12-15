package com.noragami.aidtv

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Свой плеер на экране (kino.pub или канал): Аид ставит его на паузу напрямую — медиа-сессии у него нет.
 *  describe — что именно идёт и на какой минуте (для «кто это?», «что было в прошлой серии?»). */
object OwnPlayer {
    @Volatile var current: androidx.media3.exoplayer.ExoPlayer? = null
    @Volatile var describe: (() -> String)? = null
    @Volatile var faces: (suspend () -> String)? = null    // «кто в кадре» — только в нашем плеере
}

/** «12:30» или «1:02:05». */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * Команды от Аида («включи на телевизоре…»): приходят по тому же каналу событий,
 * ответ («Включаю „Дюну“» или почему не вышло) уходит обратно Аиду — он скажет его вслух.
 */
object TvRemote {
    private lateinit var ctx: Context
    fun init(c: Context) {
        if (::ctx.isInitialized) return
        ctx = c.applicationContext
        KinoPub.init(ctx); Plex.init(ctx); Iptv.init(ctx); Netflix.init(ctx)
    }

    class Fail(msg: String) : Exception(msg)

    /** Играет ли что-то со звуком (наш плеер, Netflix, YouTube…): Аиду — чтобы звук кино не перебивал его ответы. */
    /** Экран включён (телевизор не в режиме ожидания). */
    fun screenOn(): Boolean = !::ctx.isInitialized ||
        (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive

    fun playing(): Boolean = ::ctx.isInitialized &&
        (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive

    suspend fun run(m: JSONObject): String = withContext(Dispatchers.Main) {
        if (!::ctx.isInitialized) throw Fail("Аид ТВ ещё запускается")
        when (m.optString("cmd")) {
            "open" -> open(m.optString("app"), m.optString("query"))
            "play" -> play(m.optString("query"), m.optInt("season", 0), m.optInt("episode", 0))
            "channel" -> channel(m.optString("name"))
            "key" -> key(m.optString("action"), m.optInt("times", 1).coerceIn(1, 20))
            "sleep" -> sleep()
            "now" -> OwnPlayer.describe?.invoke()
                ?: "На экране не плеер Аид ТВ (другое приложение или главный экран) — что именно идёт, телевизор не знает."
            "quiz" -> Quiz.update(ctx, m)
            "faces" -> (OwnPlayer.faces ?: throw Fail("Кто в кадре узнаю только в плеере Аида (kino.pub, Plex) — сейчас там ничего не идёт")).invoke()
            else -> throw Fail("Такой команды Аид ТВ не знает")
        }
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\p{N}]"""), "")

    private fun start(i: Intent) = ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun home() = start(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))

    // ---------- приложения
    private val ALIASES = mapOf(
        "netflix" to listOf("com.netflix.ninja", "com.netflix.mediaclient"), "нетфликс" to listOf("com.netflix.ninja", "com.netflix.mediaclient"),
        "youtube" to listOf("com.google.android.youtube.tv", "com.google.android.youtube"), "ютуб" to listOf("com.google.android.youtube.tv", "com.google.android.youtube"),
        "кинопоиск" to listOf("ru.kinopoisk.tv", "ru.kinopoisk"), "plex" to listOf("com.plexapp.android"), "плекс" to listOf("com.plexapp.android"),
    )

    private fun open(app: String, query: String): String {
        val n = norm(app)
        if (n.isEmpty() || n in setOf("аид", "аидтв", "главная", "домой", "home")) { home(); return "Открыл главную Аид ТВ" }
        val apps = Apps.list(ctx)
        val byAlias = ALIASES.entries.firstOrNull { norm(it.key) == n || n.contains(norm(it.key)) }?.value
            ?.firstNotNullOfOrNull { p -> apps.firstOrNull { it.pkg == p } }
        val a = byAlias ?: apps.firstOrNull { norm(it.label) == n } ?: apps.firstOrNull { norm(it.label).contains(n) || n.contains(norm(it.label)) }
            ?: throw Fail("Приложения «$app» на телевизоре нет")
        if (query.isNotBlank()) {
            when {
                a.pkg.startsWith("com.netflix") -> { Netflix.open(ctx, NfRecent("", query, "", 0, 0f, "")); return "Ищу «$query» в Netflix" }
                a.pkg.contains("youtube") -> { youtube(a.pkg, query); return "Ищу «$query» в YouTube" }
            }
        }
        Apps.launch(ctx, a.pkg)
        return "Открыл ${a.label}"
    }

    private fun youtube(pkg: String, q: String) {
        try { start(Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, q)) }
        catch (_: Exception) { start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))).setPackage(pkg)) }
    }

    // ---------- kino.pub и Plex
    private suspend fun play(query: String, season: Int, episode: Int): String {
        if (query.isBlank()) throw Fail("Не сказали, что включить")
        if (!KinoPub.loggedIn && !Plex.loggedIn) throw Fail("На телевизоре не выполнен вход ни в kino.pub, ни в Plex")
        val found = try { searchAll(query) } catch (e: Exception) { throw Fail("Поиск не удался: ${e.message}") }
        if (found.isEmpty()) throw Fail("Не нашёл «$query» ни в ${listOfNotNull("Plex".takeIf { Plex.loggedIn }, "kino.pub".takeIf { KinoPub.loggedIn }).joinToString(", ни в ")}")
        val n = norm(query)
        // точное название: своя медиатека Plex первой (в searchAll она и так впереди), потом kino.pub
        val k = found.firstOrNull { norm(it.title) == n || norm(it.original) == n } ?: found.firstOrNull { !it.isPlex } ?: found.first()
        val d = detailsOf(k)
        if (d.videos.isEmpty()) throw Fail("У «${k.title}» пока нет видео")
        val v = when {
            episode > 0 -> d.videos.firstOrNull { it.season == season.coerceAtLeast(1) && it.number == episode }
                ?: d.videos.firstOrNull { (season == 0 || it.season == season) && it.number == episode }
                ?: throw Fail("У «${k.title}» нет ${if (season > 0) "$season сезона " else ""}$episode серии")
            season > 0 -> d.videos.firstOrNull { it.season == season && !it.watched } ?: d.videos.firstOrNull { it.season == season }
                ?: throw Fail("У «${k.title}» нет $season сезона")
            else -> d.resume ?: d.videos.first()
        }
        PlayerActivity.play(ctx, d.item, d.videos, d.videos.indexOf(v))
        val what = if (k.isSerial) " — ${v.season} сезон, ${v.number} серия" else ""
        return "Включаю «${k.title}»${if (k.year > 0) " (${k.year})" else ""}$what"
    }

    // ---------- каналы
    private suspend fun channel(name: String): String {
        if (!Iptv.configured) throw Fail("На телевизоре не задан плейлист каналов")
        Iptv.load()
        repeat(40) { if (Iptv.channels.value.isEmpty()) delay(250) }
        val list = Iptv.channels.value.filter { it.group != Iptv.ADULT }
        if (list.isEmpty()) throw Fail("Каналы ещё не загрузились")
        val n = norm(name).removeSuffix("hd")
        val i = list.indexOfFirst { norm(it.name).removeSuffix("hd") == n }.takeIf { it >= 0 }
            ?: list.indexOfFirst { norm(it.name).startsWith(n) }.takeIf { it >= 0 }
            ?: list.indexOfFirst { norm(it.name).contains(n) }.takeIf { it >= 0 }
            ?: byWords(list.map { it.name }, name)
            ?: throw Fail("Канала «$name» нет в плейлисте")
        TvActivity.play(ctx, list, i)
        return "Включаю ${list[i].name}"
    }

    private val skipWords = setOf("канал", "канала", "каналы", "телеканал", "with", "channel", "the", "hd", "тв", "tv")

    /** По словам с учётом окончаний: «канал с симпсонами», «Cinema Симпсоны» → «CineMan Симпсоны».
     *  Больше совпавших слов — лучше; при равенстве — короче название. */
    internal fun byWords(names: List<String>, query: String): Int? {
        val words = query.lowercase().replace('ё', 'е').split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && it !in skipWords }
            .map { it.take(maxOf(3, (it.length * 0.6).toInt())) }
        if (words.isEmpty()) return null
        return names.indices
            .map { i -> i to words.count { w -> names[i].lowercase().replace('ё', 'е').contains(w) } }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy<Pair<Int, Int>> { it.second }.thenByDescending { names[it.first].length })
            ?.first
    }

    // ---------- выключение
    private fun sleep(): String {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        val admin = android.content.ComponentName(ctx, SleepAdmin::class.java)
        if (!dpm.isAdminActive(admin)) throw Fail("Выключать телевизор Аид ТВ пока не может: ему не выдано право гасить экран")
        OwnPlayer.current?.pause()
        dpm.lockNow()
        return "Выключаю телевизор"
    }

    // ---------- пульт
    private fun media(code: Int) {
        OwnPlayer.current?.let { p ->
            when (code) {
                KeyEvent.KEYCODE_MEDIA_PAUSE -> p.pause()
                KeyEvent.KEYCODE_MEDIA_PLAY -> p.play()
                KeyEvent.KEYCODE_MEDIA_STOP -> p.pause()
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p.seekTo(p.currentPosition + 30_000)
                KeyEvent.KEYCODE_MEDIA_REWIND -> p.seekTo((p.currentPosition - 30_000).coerceAtLeast(0))
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (p.hasNextMediaItem()) p.seekToNextMediaItem()
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem()
            }
            return
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun key(action: String, times: Int): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun vol(dir: Int) = repeat(times) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI) }
        return when (action) {
            "pause" -> { media(KeyEvent.KEYCODE_MEDIA_PAUSE); "Пауза" }
            "play" -> { media(KeyEvent.KEYCODE_MEDIA_PLAY); "Продолжаю" }
            "stop" -> { media(KeyEvent.KEYCODE_MEDIA_STOP); home(); "Остановил" }
            "next" -> { media(KeyEvent.KEYCODE_MEDIA_NEXT); "Дальше" }
            "previous" -> { media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); "Назад" }
            "forward" -> { repeat(times) { media(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) }; "Перемотал вперёд" }
            "rewind" -> { repeat(times) { media(KeyEvent.KEYCODE_MEDIA_REWIND) }; "Перемотал назад" }
            "volume_up" -> { vol(AudioManager.ADJUST_RAISE); "Громче" }
            "volume_down" -> { vol(AudioManager.ADJUST_LOWER); "Тише" }
            "mute" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI); "Звук переключил" }
            "home" -> { home(); "Открыл главную" }
            else -> throw Fail("Такой кнопки нет")
        }
    }
}
