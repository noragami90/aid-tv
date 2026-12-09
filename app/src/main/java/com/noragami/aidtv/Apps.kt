package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

/** Установленные приложения для плиток: Netflix, YouTube, Plex, kino.pub… */
data class TvApp(val pkg: String, val label: String, val banner: Drawable?, val icon: Drawable?)

object Apps {
    /** Сначала то, что смотрят чаще всего. */
    private val FIRST = listOf("com.netflix.ninja", "com.netflix.mediaclient", "com.google.android.youtube.tv",
        "com.google.android.youtube", "com.plexapp.android",
        "com.kinopub", "com.teamsmart.videomanager.tv", "ru.iptvremote.android.iptv")

    fun list(context: Context): List<TvApp> {
        val pm = context.packageManager
        val seen = mutableSetOf(context.packageName)
        val out = mutableListOf<TvApp>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val q = Intent(Intent.ACTION_MAIN).addCategory(cat)
            for (ri in pm.queryIntentActivities(q, PackageManager.MATCH_ALL)) {
                val pkg = ri.activityInfo.packageName
                if (!seen.add(pkg)) continue
                val banner = ri.activityInfo.loadBanner(pm) ?: ri.activityInfo.applicationInfo.loadBanner(pm)
                out += TvApp(pkg, ri.loadLabel(pm).toString(), banner, ri.loadIcon(pm))
            }
        }
        return out.sortedWith(compareBy({ FIRST.indexOf(it.pkg).let { i -> if (i < 0) 99 else i } }, { it.label.lowercase() }))
    }

    fun launch(context: Context, pkg: String) {
        val pm = context.packageManager
        val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
