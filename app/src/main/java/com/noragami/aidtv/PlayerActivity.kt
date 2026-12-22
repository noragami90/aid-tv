package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.TrackSelectionOverride
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import android.view.SurfaceView
import androidx.compose.ui.platform.ComposeView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Плеер kino.pub и Plex: HLS со всеми озвучками и субтитрами (кнопки выбора — в панели плеера),
 * продолжение с места, отметка прогресса на kino.pub / сервере Plex, следующая серия сама.
 * Plex: сначала исходный файл; если телевизор его не тянет — перекодирование на сервере.
 */
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private var itemId = 0
    private var plex = false
    private var title = ""
    private var videos: List<KpVideo> = emptyList()
    private var index = 0
    private var ticker: Job? = null
    private var files: List<KpFile> = emptyList()
    private var subs: List<Pair<String, String>> = emptyList()
    private var quality = 0
    private var netBps = 0L                         // оценка скорости сети плеером — для журнала
    private lateinit var bar: LinearLayout          // кнопки под названием
    private lateinit var topPanel: LinearLayout          // верх панели: название + кнопки (как у kino.pub)
    private lateinit var heading: TextView
    private lateinit var qualityBtn: TextView
    private lateinit var audioBtn: TextView
    private var item: KpItem? = null

    private fun hideBars() = WindowInsetsControllerCompat(window, window.decorView).run {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        KinoPub.init(this)
        Plex.init(this)
        itemId = intent.getIntExtra("item", 0)
        plex = intent.getBooleanExtra("plex", false)
        title = intent.getStringExtra("title").orEmpty()
        videos = Pending.videos
        item = Pending.item
        index = intent.getIntExtra("index", 0).coerceIn(0, (videos.size - 1).coerceAtLeast(0))
        if (videos.isEmpty()) { finish(); return }

        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(30_000)
            // буфер лежит в памяти приложения; по умолчанию он до 138 МБ — на 4K память кончалась и всё закрывалось
            .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(BUFFER_BYTES).build())
            // kino.pub отдаёт ~45 Мбит/с, а 4K нужно ~27–35. По умолчанию плеер считает доступными 70 % скорости
            // и скачет между 4K и 1080p. Берём 90 %, а вниз — только когда запас меньше 15 с
            .setTrackSelector(DefaultTrackSelector(this, AdaptiveTrackSelection.Factory(10_000, 15_000, 25_000, 0.9f)))
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage("ru").setPreferredTextLanguage("ru")
            .setSelectUndeterminedTextLanguage(false)
            .build()
        lifecycleScope.launch { Duck.follow(player) }
        // своя панель (res/layout/aid_player_controls.xml): время — полоска — длительность, кнопки ниже
        view = (layoutInflater.inflate(R.layout.aid_player_view, null) as PlayerView).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            setControllerAnimationEnabled(false)   // без сдвигов: полоска стоит в одной строке со временем
            this.player = this@PlayerActivity.player
            setShowSubtitleButton(true)
            setShowNextButton(false)   // следующая серия — сама или кнопкой Next на пульте
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 4000
            keepScreenOn = true
        }
        // перемотка по полоске: по 10 с за нажатие (по умолчанию — 1/20 фильма, это минуты)
        view.findViewById<androidx.media3.ui.DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)
            ?.setKeyTimeIncrement(10_000)
        styleSubtitles()
        qualityBtn = barButton("Качество") { chooseQuality() }
        audioBtn = barButton("Озвучка") { chooseAudio() }
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(qualityBtn)
            addView(audioBtn)
            addView(barButton("Кто в кадре") { whoInFrame() })
        }
        heading = TextView(this).apply {
            setTextColor(0xFFEBE8E3.toInt())
            textSize = 16f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(24), 0)
        }
        // крайние кнопки не отдают фокус вбок — иначе «вправо» с последней уводит вниз на «+30»
        val buttons = (0 until bar.childCount).map { bar.getChildAt(it) }
        buttons.forEach { it.id = View.generateViewId() }
        buttons.first().nextFocusLeftId = buttons.first().id
        buttons.last().nextFocusRightId = buttons.last().id
        // одна строка: название слева, кнопки справа
        topPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), dp(28), dp(40), dp(48))
            // мягкое затемнение сверху — чтобы название читалось на любом кадре
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xCC000000.toInt(), 0x00000000))
            addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            addView(bar)
            visibility = View.GONE
        }
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> topPanel.visibility = v })
        setContentView(FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(topPanel, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            // экран «Кто в кадре»: фокус ему не нужен (кнопки ловит dispatchKeyEvent) — не отбираем его у плеера
            addView(ComposeView(this@PlayerActivity).apply {
                isFocusable = false
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setContent { FacesOverlay() }
            }, FrameLayout.LayoutParams(-1, -1))
        })
        hideBars()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    mark(done = true)
                    if (index + 1 < videos.size) open(index + 1, 0) else finish()
                }
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0) Log.i(TAG, "картинка: ${size.width}×${size.height}, выбрано: ${files.getOrNull(quality)?.label}, скорость сети: ${netBps / 1_000_000} Мбит/с")
            }

            override fun onPlayerError(error: PlaybackException) {
                // Plex: исходный файл не играет (редкий кодек) — просим сервер перекодировать
                if (plexFallback("Телевизор не тянет этот файл")) return
                Toast.makeText(this@PlayerActivity, "Не удалось воспроизвести: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
            }
        })
        // тормозит картинка — видно в журнале: сколько кадров пропущено и сколько памяти занято
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
                netBps = bitrateEstimate
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                val rt = Runtime.getRuntime()
                Log.w(TAG, "пропущено кадров: $droppedFrames за $elapsedMs мс, память: ${(rt.totalMemory() - rt.freeMemory()) shr 20} из ${rt.maxMemory() shr 20} МБ")
            }
        })
        // Plex: звук TrueHD/DTS/Atmos ExoPlayer молча выключает и играет без звука — ловим это сами
        player.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                updateLabels()
                if (!plex) return
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (audio.isEmpty()) return
                Log.i(TAG, "звук: " + audio.joinToString { g ->
                    (0 until g.length).joinToString { i -> g.getTrackFormat(i).let { f -> "${f.language}/${f.sampleMimeType}" } + if (g.isTrackSupported(i)) "" else " ✗" }
                })
                val ru = audio.filter { g -> (0 until g.length).any { g.getTrackFormat(it).language?.startsWith("ru") == true } }
                when {
                    audio.none { it.isSupported } -> plexFallback("Телевизор не играет звук этого файла")
                    ru.isNotEmpty() && ru.none { it.isSupported } -> plexFallback("Телевизор не играет русскую дорожку")
                }
            }
        })
        val start = intent.getIntExtra("start", -1)
        open(index, if (start >= 0) start else videos[index].time.takeIf { !videos[index].watched } ?: 0)
    }

    private fun open(i: Int, startSec: Int) {
        index = i
        val v = videos[i]
        lifecycleScope.launch {
            try {
                val (f, s) = if (plex) Plex.stream(v) else KinoPub.stream(v.id)
                files = f; subs = s
                quality = quality.coerceIn(0, files.size - 1)
                load(startSec * 1000L)
                startTicker()
            } catch (e: Exception) {
                Toast.makeText(this@PlayerActivity, "${if (plex) "Plex" else "kino.pub"}: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    /** Plex: переходим на следующий вариант (перекодирование сервером). false — вариантов больше нет. */
    private fun plexFallback(why: String): Boolean {
        if (!plex || quality + 1 >= files.size) return false
        quality++
        Log.i(TAG, "$why — ${files[quality].label}")
        Toast.makeText(this, "$why — включаю ${files[quality].label}", Toast.LENGTH_LONG).show()
        load(player.currentPosition.coerceAtLeast(0))
        return true
    }

    /** Запускает текущее качество с позиции [posMs]. */
    private fun load(posMs: Long) {
        val v = videos[index]
        val url = files[quality].url
        val name = if (v.season > 0) "$title · С${v.season} Э${v.number}" else title
        val item = MediaItem.Builder()
            .setUri(url)
            .setMimeType(MimeTypes.APPLICATION_M3U8.takeIf { url.contains(".m3u8") })
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(name).build())
            .setSubtitleConfigurations(subs.map { (lang, u) ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(u))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage(lang).setLabel(lang)
                    .setSelectionFlags(0).build()
            })
            .build()
        heading.text = headingText()
        updateLabels()
        player.setMediaItem(item, posMs)
        limitQuality(files[quality])
        player.prepare()
        player.playWhenReady = true
    }

    /**
     * Поток kino.pub (hls4) собран из всех качеств сразу, и плеер сам берёт лучшее — хоть 4K при выбранном 1080p.
     * Выбранное качество — потолок; ниже плеер опускается сам, если сеть не успевает. Сверяем по ширине:
     * высота у широкоэкранных фильмов бывает 800 вместо 1080.
     */
    private fun limitQuality(f: KpFile) {
        val w = when { plex -> 0; f.w > 0 -> f.w; else -> f.h * 16 / 9 }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(if (w > 0) w else Int.MAX_VALUE, Int.MAX_VALUE)
            .build()
    }

    /** «Рождественская заварушка (2026)» или «Сериал · С1 Э3 · Название серии». */
    private fun headingText(): String {
        val v = videos[index]
        val year = item?.year?.takeIf { it > 0 }?.let { " ($it)" } ?: ""
        if (v.season <= 0) return "$title$year"
        val ep = v.title.takeIf { it.isNotBlank() && !it.matches(Regex("(?i)(серия|эпизод|episode)?\\s*\\d+")) }
        return listOfNotNull(title, "С${v.season} Э${v.number}", ep).joinToString(" · ")
    }

    /** На кнопках — что выбрано сейчас: «1080p», «LostFilm». */
    private fun updateLabels() {
        if (!::qualityBtn.isInitialized) return
        qualityBtn.text = files.getOrNull(quality)?.label?.let { "Качество · $it" } ?: "Качество"
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val cur = groups.indexOfFirst { it.isSelected }
        val name = videos.getOrNull(index)?.audios?.getOrNull(cur)
            ?: groups.getOrNull(cur)?.getTrackFormat(0)?.let { it.label ?: it.language?.uppercase() }
        audioBtn.text = name?.let { "Озвучка · ${it.substringBefore(" · ")}" } ?: "Озвучка"
    }

    private fun chooseQuality() {
        if (files.size < 2) { Toast.makeText(this, "Есть только ${files.firstOrNull()?.label ?: "одно качество"}", Toast.LENGTH_SHORT).show(); return }
        dialog("Качество", files.map { it.label }, quality) { q ->
            if (q != quality) { quality = q; load(player.currentPosition) }
        }
    }

    private fun chooseAudio() {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (groups.isEmpty()) return
        val names = videos[index].audios
        val labels = groups.mapIndexed { i, g ->
            names.getOrNull(i) ?: g.getTrackFormat(0).label ?: g.getTrackFormat(0).language?.uppercase() ?: "Дорожка ${i + 1}"
        }
        val cur = groups.indexOfFirst { it.isSelected }.coerceAtLeast(0)
        dialog("Озвучка", labels, cur) { i ->
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(groups[i].mediaTrackGroup, 0))
                .build()
        }
    }

    /** «Кто в кадре» с пульта: пауза, кадр — Аиду, рамки с именами поверх. */
    private fun whoInFrame() {
        view.hideController()
        lifecycleScope.launch { askFaces() }
    }

    private suspend fun askFaces(): String =
        Faces.ask(this, player, view.videoSurfaceView as? SurfaceView, item)

    private fun dialog(title: String, items: List<String>, checked: Int, onPick: (Int) -> Unit) {
        // кнопки — справа вверху, список выпадает под ними
        TvPicker.show(this, title, items, checked, onPick = onPick)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Субтитры без чёрной рамки: белый текст с мягкой тенью (системный стиль ТВ рисует плашку). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun styleSubtitles() {
        view.subtitleView?.apply {
            setApplyEmbeddedStyles(false)
            setStyle(androidx.media3.ui.CaptionStyleCompat(
                android.graphics.Color.WHITE, android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT,
                androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, 0xCC000000.toInt(), null))
        }
    }

    private fun barButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(android.graphics.Color.WHITE)
        textSize = 13f
        setPadding(dp(12), dp(6), dp(12), dp(6))
        isFocusable = true
        isClickable = true
        val shape = { c: Int -> android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(c) } }
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(0xFFEBE8E3.toInt()))
            addState(intArrayOf(), shape(0x99000000.toInt()))
        }
        setOnFocusChangeListener { _, f -> setTextColor(if (f) 0xFF0F0E0D.toInt() else android.graphics.Color.WHITE) }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = lifecycleScope.launch { while (true) { delay(30_000); if (player.isPlaying) mark() } }
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    private fun mark(done: Boolean = false, state: String = "playing") {
        val v = videos.getOrNull(index) ?: return
        val sec = if (done) v.duration.coerceAtLeast((player.duration / 1000).toInt()) else (player.currentPosition / 1000).toInt()
        if (sec <= 0) return
        // onStop: lifecycleScope вот-вот отменится — отправляем в фоне приложения
        if (plex) {
            val pv = if (v.duration > 0) v else v.copy(duration = (player.duration / 1000).toInt().coerceAtLeast(0))
            kotlinx.coroutines.GlobalScope.launch { Plex.markTime(pv, sec, done, state) }
        } else kotlinx.coroutines.GlobalScope.launch { KinoPub.markTime(itemId, v, sec) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // экран «Кто в кадре»: стрелки листают лица, «Назад» и OK — к фильму (он на паузе)
        if (Faces.open) {
            if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> Faces.move(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> Faces.move(1)
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> Faces.close()
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> { Faces.close(); player.play() }
            }
            return true
        }
        // «Следующая серия» с пульта и кнопка Next в панели
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT && index + 1 < videos.size) {
            mark(); open(index + 1, 0); return true
        }
        val f = currentFocus
        if (f != null && f.parent === bar) {
            if (event.action == KeyEvent.ACTION_DOWN) view.showController()  // пока выбираем — панель не прячется
            return super.dispatchKeyEvent(event)
        }
        return view.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        if (::player.isInitialized) { OwnPlayer.current = player; OwnPlayer.describe = ::describe; OwnPlayer.faces = ::askFaces }
    }

    /** Что идёт — для Аида: название, сезон и серия, минута. */
    private fun describe(): String {
        val v = videos.getOrNull(index)
        val name = if (v != null && v.season > 0) "«$title», сезон ${v.season}, серия ${v.number}" else "«$title»"
        val dur = player.duration.takeIf { it > 0 }?.let { " из ${clock(it)}" } ?: ""
        val st = if (player.isPlaying) "" else " (на паузе)"
        return "Смотрим $name — ${clock(player.currentPosition)}$dur$st. Источник: ${if (plex) "Plex" else "kino.pub"}."
    }

    override fun onStop() {
        if (::player.isInitialized) { mark(state = "stopped"); player.pause(); if (OwnPlayer.current === player) { OwnPlayer.current = null; OwnPlayer.describe = null; OwnPlayer.faces = null }; Faces.close() }
        super.onStop()
    }

    override fun onDestroy() {
        ticker?.cancel()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    /** Список серий передаём в памяти: в Intent он может не влезть. */
    object Pending { var videos: List<KpVideo> = emptyList(); var item: KpItem? = null }

    companion object {
        private const val TAG = "AidPlayer"
        private const val BUFFER_BYTES = 112 * 1024 * 1024   // 4K (~27 Мбит/с) — около 35 с

        fun play(context: Context, item: KpItem, videos: List<KpVideo>, index: Int, start: Int = -1) {
            Pending.videos = videos
            Pending.item = item
            context.startActivity(Intent(context, PlayerActivity::class.java)
                .apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                .putExtra("item", item.id).putExtra("title", item.title).putExtra("plex", item.isPlex)
                .putExtra("index", index).putExtra("start", start))
        }
    }
}
