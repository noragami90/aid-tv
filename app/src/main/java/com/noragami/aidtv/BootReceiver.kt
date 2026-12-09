package com.noragami.aidtv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Телевизор включился — поднимаем связь с Аидом и карточки поверх экрана. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) AidOverlayService.start(context)
    }
}
