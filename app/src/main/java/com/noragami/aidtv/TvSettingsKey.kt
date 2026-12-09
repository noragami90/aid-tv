package com.noragami.aidtv

import android.app.Activity
import android.os.Bundle

/** Открывается кнопкой настроек на пульте (вместо панели отключённого лаунчера Google TV). */
class TvSettingsKey : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openTvSettings(this)
        finish()
    }
}
