package com.noragami.aidtv

import android.content.Context

/** Настройки Аид ТВ (в памяти телевизора, не в коде). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("aidtv", Context.MODE_PRIVATE)

    /** Адрес веб-интерфейса Аида на Pi: «192.168.88.54:8081». */
    var host: String
        get() = sp.getString("host", DEFAULT_HOST) ?: DEFAULT_HOST
        set(v) = sp.edit().putString("host", v.trim().removePrefix("http://").removeSuffix("/")).apply()

    /** Страна каталога Netflix (две буквы: US, DE, TR…) — где оформлена подписка. */
    var netflixCountry: String
        get() = sp.getString("netflix", "US") ?: "US"
        set(v) = sp.edit().putString("netflix", v.trim().uppercase().take(2)).apply()

    /** Ссылка на плейлист IPTV (M3U). Пусто — берём файл playlist.m3u из папки приложения. */
    var playlistUrl: String
        get() = sp.getString("playlist", "") ?: ""
        set(v) = sp.edit().putString("playlist", v.trim()).apply()

    /** Ссылка на программу передач (XMLTV). Пусто — url-tvg из плейлиста. */
    var epgUrl: String
        get() = sp.getString("epg", "") ?: ""
        set(v) = sp.edit().putString("epg", v.trim()).apply()

    /** Недавние каналы, свежие первыми. */
    var recentChannels: List<String>
        get() = (sp.getString("recent", "") ?: "").split('\u001F').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recent", v.joinToString("\u001F")).apply()

    companion object {
        const val DEFAULT_HOST = "192.168.88.54:8081"
    }
}
