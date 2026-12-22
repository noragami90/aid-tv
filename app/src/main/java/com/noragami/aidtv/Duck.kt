package com.noragami.aidtv

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Аид слушает или говорит — звук телевизора тише, как у Алисы: команду слышно поверх фильма,
 * а ответ не приходится перекрикивать.
 */
object Duck {
    const val LOW = .15f            // около −16 дБ
    private const val STEPS = 8

    val talking: Flow<Boolean> = AidEvents.state
        .map { it == "listening" || it == "thinking" || it == "speaking" }
        .distinctUntilChanged()

    /** Свой плеер (фильм, канал): громкость плавно вниз и обратно. Вызывать в главном потоке. */
    suspend fun follow(player: Player) = talking.collectLatest { t ->
        val from = player.volume
        val to = if (t) LOW else 1f
        if (from == to) return@collectLatest
        val step = if (t) 15L else 50L          // вниз быстро, чтобы не пропустить начало фразы
        for (i in 1..STEPS) {
            player.volume = from + (to - from) * i / STEPS
            delay(step)
        }
    }

    /**
     * Чужие приложения (Netflix, YouTube): просим у Android звук «на минутку» — он сам приглушает
     * того, кто играет, и возвращает громкость, когда отпустим.
     */
    suspend fun others(ctx: Context) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { }
            .build()
        var held = false
        try {
            talking.collect { t ->
                if (t && !held && am.isMusicActive && OwnPlayer.current == null && !AidMusic.streaming.value) {
                    held = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                } else if (!t && held) {
                    am.abandonAudioFocusRequest(req)
                    held = false
                }
            }
        } finally {
            if (held) am.abandonAudioFocusRequest(req)
        }
    }
}
