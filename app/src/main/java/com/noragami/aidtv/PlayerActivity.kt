package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Плеер kino.pub: HLS со всеми озвучками и субтитрами (кнопки выбора — в панели плеера),
 * продолжение с места, отметка прогресса на kino.pub, следующая серия сама.
 */
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private var itemId = 0
    private var title = ""
    private var videos: List<KpVideo> = emptyList()
    private var index = 0
    private var ticker: Job? = null

    private fun hideBars() = WindowInsetsControllerCompat(window, window.decorView).run {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        KinoPub.init(this)
        itemId = intent.getIntExtra("item", 0)
        title = intent.getStringExtra("title").orEmpty()
        videos = Pending.videos
        index = intent.getIntExtra("index", 0).coerceIn(0, (videos.size - 1).coerceAtLeast(0))
        if (videos.isEmpty()) { finish(); return }

        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(30_000)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage("ru").setPreferredTextLanguage("ru")
            .setSelectUndeterminedTextLanguage(false)
            .build()
        view = PlayerView(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            this.player = this@PlayerActivity.player
            setShowSubtitleButton(true)
            setShowNextButton(false)   // следующая серия — сама или кнопкой Next на пульте
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 4000
            keepScreenOn = true
        }
        setContentView(view)
        hideBars()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    mark(done = true)
                    if (index + 1 < videos.size) open(index + 1, 0) else finish()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@PlayerActivity, "Не удалось воспроизвести: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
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
                val (url, subs) = KinoPub.stream(v.id)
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
                player.setMediaItem(item, startSec * 1000L)
                player.prepare()
                player.playWhenReady = true
                startTicker()
            } catch (e: Exception) {
                Toast.makeText(this@PlayerActivity, "kino.pub: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = lifecycleScope.launch { while (true) { delay(30_000); if (player.isPlaying) mark() } }
    }

    private fun mark(done: Boolean = false) {
        val v = videos.getOrNull(index) ?: return
        val sec = if (done) v.duration.coerceAtLeast((player.duration / 1000).toInt()) else (player.currentPosition / 1000).toInt()
        if (sec <= 0) return
        lifecycleScope.launch { KinoPub.markTime(itemId, v, sec) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // «Следующая серия» с пульта и кнопка Next в панели
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT && index + 1 < videos.size) {
            mark(); open(index + 1, 0); return true
        }
        return view.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        if (::player.isInitialized) { mark(); player.pause() }
        super.onStop()
    }

    override fun onDestroy() {
        ticker?.cancel()
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    /** Список серий передаём в памяти: в Intent он может не влезть. */
    object Pending { var videos: List<KpVideo> = emptyList() }

    companion object {
        fun play(context: Context, item: KpItem, videos: List<KpVideo>, index: Int, start: Int = -1) {
            Pending.videos = videos
            context.startActivity(Intent(context, PlayerActivity::class.java)
                .putExtra("item", item.id).putExtra("title", item.title)
                .putExtra("index", index).putExtra("start", start))
        }
    }
}
