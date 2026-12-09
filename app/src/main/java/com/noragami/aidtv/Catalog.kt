package com.noragami.aidtv

import androidx.compose.ui.graphics.Color

/** Фильм в большом баннере сверху. */
data class Hero(val source: String, val title: String, val meta: List<String>, val desc: String, val tint: Color)
/** Карточка в ряду: «Продолжить», новинки. progress — доля просмотренного (0..1). */
data class Item(val title: String, val sub: String, val tint: Color, val progress: Float? = null)
data class Channel(val logo: String, val now: String, val time: String, val progress: Float)

/**
 * Пример каталога — как в макете (design/home.html). Названия выдуманные;
 * на этапах 2–4 их заменят настоящие ряды из kino.pub, Plex и IPTV.
 */
object Demo {
    val heroes = listOf(
        Hero("kino.pub · новинка", "Северный ветер", listOf("2026", "Драма, приключения", "2 ч 14 мин", "16+", "★ 8,1"),
            "Смотритель маяка на далёком острове находит в шторм лодку без экипажа — и бортовой журнал, который заканчивается завтрашним днём.",
            Color(0xFF4A6A7A)),
        Hero("Plex · ваша медиатека", "Тихая гавань", listOf("2025", "Сериал · 2 сезона", "Серия 6 из 8", "12+", "★ 7,8"),
            "Маленький приморский город, одна пекарня и три поколения семьи, которые так и не научились разговаривать друг с другом.",
            Color(0xFF8A6A4A)),
        Hero("kino.pub · популярное", "Последний рейс", listOf("2024", "Триллер", "1 ч 52 мин", "18+", "★ 7,4"),
            "Ночной поезд, двенадцать пассажиров и проводник, который знает о каждом чуть больше, чем следовало бы.",
            Color(0xFF6A3A4A)),
    )

    val resume = listOf(
        Item("Тихая гавань", "С2 · Серия 6 · осталось 24 мин", Color(0xFF8A6A4A), .62f),
        Item("Горы молчат", "Осталось 51 мин", Color(0xFF4A5A7A), .30f),
        Item("Кухня на троих", "С1 · Серия 3", Color(0xFF6A7A4A), .80f),
        Item("Архипелаг", "Документальный · 2/5", Color(0xFF3A6A6A), .45f),
        Item("Белый шум", "Осталось 12 мин", Color(0xFF7A4A6A), .90f),
    )

    val channels = listOf(
        Channel("1", "Утренние новости", "10:30 – 11:15", .48f),
        Channel("РТ", "Документальный цикл «Океаны»", "10:00 – 11:00", .86f),
        Channel("ТНТ", "Комедийный сериал", "10:40 – 11:10", .40f),
        Channel("Спорт", "Футбол. Обзор тура", "10:15 – 11:30", .30f),
        Channel("Кино", "«Долгая дорога»", "09:20 – 11:05", .88f),
    )

    val fresh = listOf(
        Item("Северный ветер", "", Color(0xFF4A6A7A)), Item("Последний рейс", "", Color(0xFF6A3A4A)),
        Item("Соль", "", Color(0xFF7A7A6A)), Item("Город N", "", Color(0xFF4A4A7A)),
        Item("Пятый этаж", "", Color(0xFF7A5A3A)), Item("Лёд", "", Color(0xFF5A7A8A)),
        Item("Сад", "", Color(0xFF4A7A5A)), Item("Нить", "", Color(0xFF8A4A4A)),
    )
}
