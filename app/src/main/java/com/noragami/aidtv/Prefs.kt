package com.noragami.aidtv

import android.content.Context

/** Настройки Аид ТВ (в памяти телевизора, не в коде). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("aidtv", Context.MODE_PRIVATE)

    /** Адрес веб-интерфейса Аида на Pi: «192.168.88.54:8081». */
    var host: String
        get() = sp.getString("host", DEFAULT_HOST) ?: DEFAULT_HOST
        set(v) = sp.edit().putString("host", v.trim().removePrefix("http://").removeSuffix("/")).apply()

    companion object {
        const val DEFAULT_HOST = "192.168.88.54:8081"
    }
}
