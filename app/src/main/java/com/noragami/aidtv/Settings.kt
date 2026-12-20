package com.noragami.aidtv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Настройки — как в Алиса ТВ: тёмная панель справа поверх экрана, пункты со значками,
// выбранный — белый; разделы открываются в той же панели, «Назад» — на уровень выше.

private val OnWhite = Color(0xFF111114)
private val PanelBg = Color(0xF5121214)

private enum class SetPage(val title: String) {
    Root("Настройки"), Tv("Телевизор"), Aid("Аид"), Kino("kino.pub"), Plex("Plex"), Yt("YouTube"),
    Nf("Netflix"), Iptv("IPTV"), Launcher("Главный экран"), About("Об Аид ТВ"),
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onLogin: () -> Unit, onYoutube: () -> Unit, onNetflix: () -> Unit, onPlex: () -> Unit, panel: Modifier = Modifier) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf(SetPage.Root) }
    var from by remember { mutableStateOf<SetPage?>(null) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    LaunchedEffect(Unit) { while (true) { overlayOk = Settings.canDrawOverlays(ctx); delay(2_000) } }
    val open = { p: SetPage -> from = null; page = p }
    // фокус заперт в панели, пока она открыта; при закрытии отпускаем — чтобы он вернулся в меню
    val leaving = remember { booleanArrayOf(false) }
    val close = { leaving[0] = true; onBack() }
    BackHandler { if (page == SetPage.Root) close() else { from = page; page = SetPage.Root } }

    Box(Modifier.fillMaxSize()) {
        // экран под панелью виден, но притушен; касание мимо панели — закрыть
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .3f), 1f to Color.Black.copy(alpha = .72f))).tap(close))
        Box(
            Modifier.align(Alignment.CenterEnd).then(panel).padding(14.dp).width(372.dp).fillMaxHeight()
                .clip(RoundedCornerShape(22.dp)).background(PanelBg)
                // фокус не уходит из панели на главную под ней
                .focusProperties { exit = { if (leaving[0]) FocusRequester.Default else FocusRequester.Cancel } }.focusGroup(),
        ) {
            AnimatedContent(
                page, label = "set-page",
                transitionSpec = {
                    val dir = if (targetState == SetPage.Root) -1 else 1
                    (fadeIn(tween(220, delayMillis = 60)) + slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { dir * it / 8 }) togetherWith
                        (fadeOut(tween(140)) + slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { -dir * it / 8 })
                },
            ) { p ->
                Column(Modifier.fillMaxSize()) {
                    Text(p.title, color = Ink, fontSize = 22.sp, modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 26.dp, bottom = 14.dp))
                    val first = remember { FocusRequester() }
                    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        when (p) {
                            SetPage.Root -> rootPage(first, from, open)
                            SetPage.Tv -> {
                                item { SetItem("Настройки телевизора", "Изображение, звук, приложения, о телевизоре", Glyph.Gear, first) { openTvSettings(ctx) } }
                                item { SetItem("Wi-Fi и сеть", glyph = Glyph.Wifi) { openTvSettings(ctx, Settings.ACTION_WIFI_SETTINGS) } }
                            }
                            SetPage.Aid -> aidPage(first, overlayOk)
                            SetPage.Kino -> item { KinoPart(first, onLogin) }
                            SetPage.Plex -> item { PlexPart(first, onPlex) }
                            SetPage.Yt -> item { YtPart(first, onYoutube) }
                            SetPage.Nf -> item { NfPart(first, onNetflix) }
                            SetPage.Iptv -> item { IptvPart(first) }
                            SetPage.Launcher -> {
                                item { SetNote("Чтобы кнопка «Домой» на пульте вела в Аид ТВ, выберите его при первом нажатии «Домой». " +
                                    "Если телевизор не спрашивает — это включается по ADB (подскажет Аид-помощник на компьютере).") }
                                item { SetItem("Понятно", glyph = Glyph.Home, req = first) { from = page; page = SetPage.Root } }
                            }
                            SetPage.About -> {
                                item {
                                    val v = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
                                    SetItem("Аид ТВ", "Версия $v", Glyph.Info, first) {}
                                }
                                item { SetNote("Главный экран телевизора для Аида: kino.pub, Plex, YouTube, Netflix, IPTV и голосовой помощник.") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Корень настроек: разделы со значками и коротким состоянием под названием. */
private fun LazyListScope.rootPage(first: FocusRequester, from: SetPage?, open: (SetPage) -> Unit) {
    item {
        val ctx = LocalContext.current
        val prefs = remember { Prefs(ctx) }
        val link by AidEvents.link.collectAsState()
        val aid by AidEvents.state.collectAsState()
        val chs by Iptv.channels.collectAsState()
        val reqs = remember { SetPage.entries.associateWith { FocusRequester() } }
        // вернулись из раздела — фокус на нём, иначе на первом пункте
        LaunchedEffect(from) { if (from != null) { delay(90); runCatching { reqs.getValue(from).requestFocus() } } }
        fun r(p: SetPage) = if (from == null && p == SetPage.Tv) first else reqs.getValue(p)
        val v = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SetItem("Телевизор", "Системные настройки, Wi-Fi и сеть", Glyph.Tv, r(SetPage.Tv)) { open(SetPage.Tv) }
            SetItem("Аид", prefs.host + when {
                link != AidEvents.Link.ONLINE -> " · не на связи"
                aid == "offline" -> " · на связи, колонка не подключена"
                else -> " · на связи"
            }, Glyph.Orb, r(SetPage.Aid)) { open(SetPage.Aid) }
            SetItem("kino.pub", if (KinoPub.loggedIn) "Вход выполнен" else "Не подключено", Glyph.Movie, r(SetPage.Kino)) { open(SetPage.Kino) }
            SetItem("Plex", if (Plex.loggedIn) "Сервер «${Plex.serverName}»" else "Не подключено", Glyph.Chevron, r(SetPage.Plex)) { open(SetPage.Plex) }
            SetItem("YouTube", if (YouTube.loggedIn) "Вход выполнен" else "Не подключено", Glyph.Play, r(SetPage.Yt)) { open(SetPage.Yt) }
            SetItem("Netflix", if (Netflix.loggedIn) "Вход выполнен" else "Не подключено", Glyph.Serial, r(SetPage.Nf)) { open(SetPage.Nf) }
            SetItem("IPTV", if (chs.isEmpty()) "Плейлист не задан" else "Каналов: ${chs.size}", Glyph.Lines, r(SetPage.Iptv)) { open(SetPage.Iptv) }
            SetItem("Главный экран", "Кнопка «Домой» на пульте", Glyph.Home, r(SetPage.Launcher)) { open(SetPage.Launcher) }
            SetItem("Об Аид ТВ", "Версия $v", Glyph.Info, r(SetPage.About)) { open(SetPage.About) }
        }
    }
}

private fun LazyListScope.aidPage(first: FocusRequester, overlayOk: Boolean) {
    item {
        val ctx = LocalContext.current
        val prefs = remember { Prefs(ctx) }
        var host by remember { mutableStateOf(prefs.host) }
        var note by remember { mutableStateOf("") }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SetField("Адрес Аида (Raspberry Pi)", host, { host = it })
            SetItem("Сохранить", note.ifBlank { "Аид ТВ переподключится к новому адресу" }, Glyph.Orb, first) {
                prefs.host = host.trim(); AidEvents.start(prefs.host); note = "Сохранено: ${prefs.host}"
            }
            SetItem(
                "Поверх других приложений",
                if (overlayOk) "Разрешено — ответы Аида видны и в Netflix, и в YouTube" else "Не разрешено — нажмите, чтобы открыть разрешение",
                Glyph.Apps,
            ) {
                if (!overlayOk) try {
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                } catch (_: ActivityNotFoundException) { note = "На этом телевизоре окна разрешений нет — нужна команда adb ниже" }
            }
            if (!overlayOk) SetNote("Если пункта нет: Настройки телевизора → Приложения → Специальный доступ → Поверх других приложений → Аид ТВ, " +
                "или с компьютера: adb shell appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
        }
    }
}

@Composable
private fun KinoPart(first: FocusRequester, onLogin: () -> Unit) {
    var on by remember { mutableStateOf(KinoPub.loggedIn) }
    if (on) SetItem("Выйти", "Вход выполнен", Glyph.Movie, first) { KinoPub.logout(); KinoStore.rows.value = null; on = false }
    else SetItem("Войти", "По коду — появятся ваши фильмы и «Продолжить просмотр»", Glyph.Movie, first, onClick = onLogin)
}

@Composable
private fun PlexPart(first: FocusRequester, onLogin: () -> Unit) {
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(Plex.loggedIn) }
    var servers by remember { mutableStateOf(emptyList<PxServer>()) }
    var status by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(Plex.serverName) }
    LaunchedEffect(on) { if (on) servers = runCatching { Plex.servers() }.getOrDefault(emptyList()) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!on) {
            SetItem("Войти", "По коду — фильмы и сериалы с вашего сервера появятся на главной, в каталоге и поиске", Glyph.Chevron, first, onClick = onLogin)
            return@Column
        }
        SetNote(status.ifBlank {
            if (Plex.ready) "Сервер «$name»" + if (Plex.isLocal) " в домашней сети." else " через интернет."
            else "Вход выполнен, но сервер не отвечает — он включён?"
        })
        // несколько серверов — можно выбрать; сервер не отвечает — можно проверить снова
        if (servers.size > 1 || !Plex.ready) for (s in servers.take(3)) {
            SetItem(if (s.name == name) "Проверить «${s.name}»" else "Сервер «${s.name}»", glyph = Glyph.Chevron) {
                status = "Подключаюсь к «${s.name}»…"
                scope.launch { status = if (Plex.connect(s)) { name = s.name; PlexStore.load(force = true); "Готово" } else "«${s.name}» не отвечает" }
            }
        }
        SetItem("Выйти", glyph = Glyph.Chevron, req = first) { Plex.logout(); PlexStore.clear(); on = false; servers = emptyList(); status = "" }
    }
}

@Composable
private fun YtPart(first: FocusRequester, onLogin: () -> Unit) {
    var on by remember { mutableStateOf(YouTube.loggedIn) }
    when {
        on -> SetItem("Выйти", "Вход выполнен — на главной ряд «Новое в подписках»", Glyph.Play, first) { YouTube.logout(); on = false }
        YouTube.configured -> SetItem("Войти", "По коду — на главной появится «Новое в подписках»", Glyph.Play, first, onClick = onLogin)
        else -> SetNote("В этой сборке нет ключа доступа к YouTube.")
    }
}

@Composable
private fun NfPart(first: FocusRequester, onLogin: () -> Unit) {
    var on by remember { mutableStateOf(Netflix.loggedIn) }
    if (on) SetItem("Выйти", "Вход выполнен — на главной ряд «Недавно смотрели»", Glyph.Serial, first) { Netflix.logout(); on = false }
    else SetItem("Войти на netflix.com", "На главной появится ваша подборка", Glyph.Serial, first, onClick = onLogin)
}

@Composable
private fun IptvPart(first: FocusRequester) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var pl by remember { mutableStateOf(prefs.playlistUrl) }
    var ep by remember { mutableStateOf(prefs.epgUrl) }
    val chs by Iptv.channels.collectAsState()
    val st by Iptv.status.collectAsState()
    val est by Iptv.epgStatus.collectAsState()
    val epg by Iptv.epg.collectAsState()
    val state = listOf(
        st.ifBlank { if (chs.isEmpty()) "Каналов нет" else "Каналов: ${chs.size}" },
        est.ifBlank { if (epg.isEmpty()) "" else "программа: ${epg.size} каналов" },
    ).filter { it.isNotBlank() }.joinToString(" · ")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SetItem("Сохранить и обновить", state, Glyph.Lines, first) { prefs.playlistUrl = pl; prefs.epgUrl = ep; Iptv.load(force = true) }
        SetField("Ссылка на плейлист M3U", pl, { pl = it })
        SetField("Программа передач XMLTV (пусто — из плейлиста)", ep, { ep = it })
        if (pl.isBlank()) SetNote("Без ссылки берётся файл: ${Iptv.localFile().path}")
    }
}

/** Пункт панели: значок, название, строка состояния; в фокусе — белый, как в Алисе. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SetItem(title: String, sub: String = "", glyph: Glyph? = null, req: FocusRequester? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().then(if (req != null) Modifier.focusRequester(req) else Modifier)
            .onFocusChanged { focused = it.isFocused }.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Ink, focusedContainerColor = Color.White, focusedContentColor = OnWhite),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = if (sub.isBlank()) 13.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (glyph != null) {
                NavGlyph(glyph, if (focused) OnWhite else Ink.copy(alpha = .85f), Modifier.size(18.dp))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, lineHeight = 14.sp, color = if (focused) OnWhite.copy(alpha = .62f) else Mute,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
        }
    }
}

/** Поле ввода в панели: подпись сверху, рамка — когда в фокусе. */
@Composable
private fun SetField(label: String, value: String, onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(label, color = Mute, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = TextStyle(color = Ink, fontSize = 14.sp), cursorBrush = SolidColor(Accent),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .clip(RoundedCornerShape(10.dp)).background(Surf2)
                .border(BorderStroke(1.5.dp, if (focused) Ink else Color.Transparent), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SetNote(text: String) =
    Text(text, color = Mute, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp))
