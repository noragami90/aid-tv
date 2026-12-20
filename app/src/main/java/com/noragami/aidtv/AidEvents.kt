package com.noragami.aidtv

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Что происходит у Аида — по тому же каналу, что и веб-интерфейс (/api/events):
 * состояние колонки, реплики, музыка, таймеры. ТВ только смотрит и показывает.
 */
object AidEvents {
    private const val TAG = "AidEvents"

    enum class Link { OFF, CONNECTING, ONLINE, ERROR }

    data class Turn(val id: Long, val user: String, val assistant: String, val alert: Boolean)
    data class Media(val playing: Boolean, val kind: String, val title: String)
    data class Timer(val id: String, val kind: String, val at: Double, val label: String)

    private val _link = MutableStateFlow(Link.OFF)
    val link: StateFlow<Link> = _link
    /** Состояние колонки: offline (не подключена) | idle | listening | thinking | speaking. Связь с сервером — [link]. */
    private val _state = MutableStateFlow("offline")
    val state: StateFlow<String> = _state
    private val _turn = MutableStateFlow<Turn?>(null)
    val turn: StateFlow<Turn?> = _turn
    private val _media = MutableStateFlow(Media(false, "", ""))
    val media: StateFlow<Media> = _media
    private val _timers = MutableStateFlow<List<Timer>>(emptyList())
    val timers: StateFlow<List<Timer>> = _timers
    private val _missed = MutableStateFlow(0)
    val missed: StateFlow<Int> = _missed

    private val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var host = ""
    @Volatile private var running = false
    private var retryMs = 1000L
    private val lock = Object()

    fun start(h: String) {
        synchronized(lock) {
            if (running && h == host) return
            host = h
            running = true
        }
        ws?.close(1000, "restart")
        connect()
    }

    fun stop() {
        running = false
        ws?.close(1000, "bye")
        ws = null
        _link.value = Link.OFF
    }

    private fun connect() {
        if (!running) return
        _link.value = Link.CONNECTING
        // tv=1 — приложение на самом телевизоре (не планшет): Аиду так виднее, включён ли телевизор
        val isTv = android.content.res.Resources.getSystem().configuration.uiMode and
            android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        val req = Request.Builder().url("ws://$host/api/events?client=tv&name=" + java.net.URLEncoder.encode(android.os.Build.MODEL, "UTF-8") +
            (if (isTv) "&tv=1" else "")).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                retryMs = 1000L
                _link.value = Link.ONLINE
                sentState = null
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val m = JSONObject(text)
                    if (m.optString("type") == "tv") command(webSocket, m) else handle(m)
                } catch (e: Exception) {
                    Log.w(TAG, "Не разобрал событие: ${e.message}")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = retry(webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Связь с Аидом: ${t.message}")
                _link.value = Link.ERROR
                retry(webSocket)
            }
        })
    }

    private fun retry(socket: WebSocket) {
        if (socket !== ws || !running) return
        _link.value = Link.ERROR
        _state.value = "offline"
        Thread {
            Thread.sleep(retryMs)
            retryMs = (retryMs * 2).coerceAtMost(15_000L)
            if (socket === ws) connect()
        }.start()
    }

    /** Когда пришла последняя команда телевизору: оверлей показывает только такие разговоры. */
    @Volatile var lastCommandAt = 0L
    @Volatile private var sentState: String? = null
    @Volatile private var wasScreenOn = true
    private val cmdScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    init {
        // раз в секунду сообщаем Аиду: идёт ли кино (его звук не должен перебивать Аида)
        // и включён ли экран (в режиме ожидания связь живёт ещё ~минуту — Аид не должен думать, что телевизор включён)
        cmdScope.launch {
            while (true) {
                kotlinx.coroutines.delay(1000)
                val screen = runCatching { TvRemote.screenOn() }.getOrDefault(true)
                if (screen && !wasScreenOn && running && _link.value != Link.ONLINE) {
                    // проснулись — переподключаемся сразу, не дожидаясь паузы между попытками
                    retryMs = 1000L
                    val old = ws
                    connect()
                    old?.cancel()
                }
                wasScreenOn = screen
                val s = ws ?: continue
                if (_link.value != Link.ONLINE) continue
                val p = screen && runCatching { TvRemote.playing() }.getOrDefault(false)
                val st = JSONObject().put("playing", p).put("screen", screen).toString()
                if (st != sentState && s.send(JSONObject().put("tv_state", JSONObject(st)).toString())) sentState = st
            }
        }
    }


    /** Команда для телевизора («включи на телевизоре…»): выполняем и отвечаем Аиду, что вышло. */
    private fun command(socket: WebSocket, m: JSONObject) {
        val id = m.optLong("id")
        lastCommandAt = System.currentTimeMillis()
        cmdScope.launch {
            val r = JSONObject().put("id", id)
            try { r.put("ok", true).put("text", TvRemote.run(m)) }
            catch (e: TvRemote.Fail) { r.put("ok", false).put("text", e.message) }
            catch (e: Exception) { Log.w(TAG, "Команда ${m.optString("cmd")}", e); r.put("ok", false).put("text", "Ошибка на телевизоре: ${e.message}") }
            socket.send(JSONObject().put("tv_result", r).toString())
        }
    }

    private fun handle(m: JSONObject) {
        when (m.optString("type")) {
            "hello" -> {
                _state.value = m.optString("state", "offline")
                // в приветствии — история разговора; последнюю реплику показываем, только если она свежая
                // (id — время реплики в мс). Иначе после перезагрузки ТВ всплывал давний ответ Аида.
                m.optJSONArray("dialog")?.let { d ->
                    if (d.length() > 0) {
                        val t = turn(d.getJSONObject(d.length() - 1))
                        if (kotlin.math.abs(System.currentTimeMillis() - t.id) < 60_000) _turn.value = t
                    }
                }
                m.optJSONObject("media")?.let { _media.value = media(it) }
                m.optJSONArray("timers")?.let { _timers.value = timers(it) }
                _missed.value = m.optInt("missed", 0)
            }
            "state", "station" -> _state.value = m.optString("state", _state.value)
            "turn" -> m.optJSONObject("turn")?.let { _turn.value = turn(it) }
            "media" -> _media.value = media(m)
            "timers" -> _timers.value = timers(m.optJSONArray("items") ?: JSONArray())
            "missed" -> _missed.value = m.optInt("count", 0)
            "alarm" -> _turn.value = Turn(System.currentTimeMillis(), "", m.optString("text"), true)
        }
    }

    private fun turn(t: JSONObject) = Turn(
        t.optLong("id"), t.optString("user"), t.optString("assistant"), t.has("alert"))

    private fun media(m: JSONObject) = Media(m.optBoolean("playing"), m.optString("kind"), m.optString("title"))

    private fun timers(a: JSONArray) = (0 until a.length()).map {
        val t = a.getJSONObject(it)
        Timer(t.optString("id"), t.optString("kind"), t.optDouble("at"), t.optString("label"))
    }
}
