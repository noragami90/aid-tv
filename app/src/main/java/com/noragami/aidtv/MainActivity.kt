package com.noragami.aidtv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Палитра веб-интерфейса Аида (тёмная тема): спокойно, один приглушённый акцент
val Bg = Color(0xFF0F0E0D)
val Surf = Color(0xFF1C1B19)
val Surf2 = Color(0xFF2A2825)
val Ink = Color(0xFFEBE8E3)
val Mute = Color(0xFF8F8A83)
val Accent = Color(0xFFD49A76)
val Dim = Color(0xFF6B665F)

/** ТВ-кнопки слушают только пульт; на планшете нужно и касание пальцем. */
fun Modifier.tap(onClick: () -> Unit): Modifier = pointerInput(onClick) { detectTapGestures(onTap = { onClick() }) }

sealed interface Screen {
    data object Settings : Screen
    data object Login : Screen
    data object PlexLogin : Screen
    data object YtLogin : Screen
    data object NfLogin : Screen
    data object AppsEdit : Screen
    data class Details(val item: KpItem) : Screen
}

class MainActivity : ComponentActivity() {
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // кнопка настроек на пульте: стандартный лаунчер Google TV отключён — открываем настройки телевизора сами
        if (event.keyCode == android.view.KeyEvent.KEYCODE_SETTINGS) {
            if (event.action == android.view.KeyEvent.ACTION_UP) openTvSettings(this)
            return true
        }
        return WebRemote.handle(event) || super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AidOverlayService.start(this)
        KinoPub.init(this)
        Plex.init(this)
        Iptv.init(this)
        YouTube.init(this)
        Netflix.init(this)
        TvRemote.init(this)
        // во весь экран: на ТВ строки состояния нет, на планшете прячем её
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Surf, primary = Accent, onSurface = Ink)) {
                val home = remember { HomeState() }
                // стек экранов поверх главной: карточка фильма → похожий → …
                val stack = remember { mutableStateListOf<Screen>() }
                // «Домой» на пульте: закрыть всё поверх главной и встать на вкладку «Главная»
                LaunchedEffect(homePresses) {
                    if (homePresses == 0) return@LaunchedEffect
                    stack.clear(); home.tab = 1; home.homeKey++
                }
                val top = stack.lastOrNull()
                Box(Modifier.fillMaxSize().background(Bg)) {
                    when (top) {
                        null -> HomeScreen(home, onSettings = { stack += Screen.Settings }, onLogin = { stack += Screen.Login }, onYoutube = { stack += Screen.YtLogin }, onNetflix = { stack += Screen.NfLogin },
                            onPlex = { stack += Screen.PlexLogin }, onEditApps = { stack += Screen.AppsEdit }, onOpen = { stack += Screen.Details(it) })
                        Screen.Settings -> SettingsScreen(onBack = { stack.removeLastOrNull() }, onLogin = { stack += Screen.Login }, onYoutube = { stack += Screen.YtLogin }, onNetflix = { stack += Screen.NfLogin },
                            onPlex = { stack += Screen.PlexLogin })
                        Screen.Login -> LoginScreen(onDone = { stack.clear() })
                        Screen.PlexLogin -> PlexLoginScreen(onDone = { stack.clear() })
                        Screen.YtLogin -> YtLoginScreen(onDone = { stack.clear() })
                        Screen.NfLogin -> NetflixLoginScreen(onDone = { stack.clear() })
                        Screen.AppsEdit -> AppsEditScreen()
                        is Screen.Details -> key(top.item.key, stack.size) { DetailsScreen(top.item) { stack += Screen.Details(it) } }
                    }
                }
                BackHandler(enabled = top != null) { stack.removeLastOrNull() }
                // Главный экран: «Назад» с него никуда не ведёт
                BackHandler(enabled = top == null) { home.tab = 1 }
            }
        }
    }

    private var homePresses by androidx.compose.runtime.mutableIntStateOf(0)

    /** Аид ТВ — главный экран телевизора: «Домой», пока он открыт, приходит сюда новым интентом. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses++
    }

    override fun onResume() {
        super.onResume()
        visible = true
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    companion object {
        @Volatile var visible = false
    }
}

@Composable
fun Panel(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Surf).padding(horizontal = 26.dp, vertical = 22.dp)) { content() }
}

@Composable
fun Label(text: String) {
    Text(text, color = Accent, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(8.dp))
}

@Composable
fun RowTitle(text: String) = Text(text, color = Mute, fontSize = 16.sp)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun Tile(onClick: () -> Unit, modifier: Modifier = Modifier, radius: Int = 12, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(radius.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Surf, contentColor = Ink, focusedContainerColor = Surf2, focusedContentColor = Ink),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Ink), shape = RoundedCornerShape(radius.dp))),
    ) { content() }
}

@Composable
fun TextTile(text: String, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(240.dp).height(80.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = 18.sp) }
    }
}

/** Настройки самого телевизора (или отдельный раздел, например Wi-Fi). */
fun openTvSettings(ctx: android.content.Context, action: String = Settings.ACTION_SETTINGS) {
    val tries = listOf(Intent(action), Intent(Settings.ACTION_SETTINGS),
        Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings"))
    for (i in tries) {
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onLogin: () -> Unit, onYoutube: () -> Unit, onNetflix: () -> Unit, onPlex: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var host by remember { mutableStateOf(prefs.host) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { overlayOk = Settings.canDrawOverlays(ctx); delay(2_000) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Настройки", color = Ink, fontSize = 30.sp)
        Panel(Modifier.fillMaxWidth()) {
            Label("Телевизор")
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextTile("Настройки телевизора") { openTvSettings(ctx) }
                TextTile("Wi-Fi и сеть") { openTvSettings(ctx, Settings.ACTION_WIFI_SETTINGS) }
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Label("Адрес Аида (Pi)")
            BasicTextField(
                value = host, onValueChange = { host = it }, singleLine = true,
                textStyle = TextStyle(color = Ink, fontSize = 22.sp), cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surf2).padding(14.dp),
            )
            Spacer(Modifier.height(12.dp))
            TextTile("Сохранить") {
                prefs.host = host
                AidEvents.start(prefs.host)
                note = "Сохранено: ${prefs.host}"
            }
            if (note.isNotBlank()) Text(note, color = Mute, fontSize = 16.sp)
        }
        Panel(Modifier.fillMaxWidth()) {
            Label("Аид поверх других приложений")
            Text(if (overlayOk) "Разрешено — ответы Аида видны и в Netflix, и в YouTube."
                 else "Не разрешено. На телевизоре: Настройки → Приложения → Специальный доступ → Поверх других приложений → Аид ТВ. " +
                      "Если такого пункта нет — с компьютера: adb shell appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow",
                color = if (overlayOk) Ink else Mute, fontSize = 17.sp)
            if (!overlayOk) {
                Spacer(Modifier.height(12.dp))
                TextTile("Открыть разрешение") {
                    try {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                    } catch (_: ActivityNotFoundException) {
                        note = "На этом телевизоре окна разрешений нет — нужна команда adb выше."
                    }
                }
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Label("kino.pub")
            var inKp by remember { mutableStateOf(KinoPub.loggedIn) }
            Text(if (inKp) "Вход выполнен." else "Не подключено.", color = Ink, fontSize = 17.sp)
            Spacer(Modifier.height(12.dp))
            if (inKp) TextTile("Выйти") { KinoPub.logout(); KinoStore.rows.value = null; inKp = false }
            else TextTile("Войти", onLogin)
        }
        PlexSettings(onPlex)
        Panel(Modifier.fillMaxWidth()) {
            Label("YouTube")
            var inYt by remember { mutableStateOf(YouTube.loggedIn) }
            Text(when { inYt -> "Вход выполнен — на главной ряд «Новое в подписках»."; YouTube.configured -> "Не подключено."
                else -> "В этой сборке нет ключа доступа к YouTube." }, color = Ink, fontSize = 17.sp)
            Spacer(Modifier.height(12.dp))
            if (inYt) TextTile("Выйти") { YouTube.logout(); inYt = false }
            else if (YouTube.configured) TextTile("Войти", onYoutube)
        }
        Panel(Modifier.fillMaxWidth()) {
            Label("Netflix")
            var inNf by remember { mutableStateOf(Netflix.loggedIn) }
            Text(if (inNf) "Вход выполнен — на главной ряд «Недавно смотрели»." else "Не подключено.", color = Ink, fontSize = 17.sp)
            Spacer(Modifier.height(12.dp))
            if (inNf) TextTile("Выйти") { Netflix.logout(); inNf = false } else TextTile("Войти на netflix.com", onNetflix)
        }
        Panel(Modifier.fillMaxWidth()) {
            Label("IPTV")
            var pl by remember { mutableStateOf(prefs.playlistUrl) }
            var ep by remember { mutableStateOf(prefs.epgUrl) }
            val chs by Iptv.channels.collectAsState()
            val st by Iptv.status.collectAsState()
            val est by Iptv.epgStatus.collectAsState()
            val epg by Iptv.epg.collectAsState()
            Text("Ссылка на плейлист M3U", color = Mute, fontSize = 14.sp)
            BasicTextField(
                value = pl, onValueChange = { pl = it }, singleLine = true,
                textStyle = TextStyle(color = Ink, fontSize = 16.sp), cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surf2).padding(12.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text("Программа передач XMLTV (пусто — из плейлиста)", color = Mute, fontSize = 14.sp)
            BasicTextField(
                value = ep, onValueChange = { ep = it }, singleLine = true,
                textStyle = TextStyle(color = Ink, fontSize = 16.sp), cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surf2).padding(12.dp),
            )
            Spacer(Modifier.height(12.dp))
            TextTile("Сохранить и обновить") { prefs.playlistUrl = pl; prefs.epgUrl = ep; Iptv.load(force = true) }
            Spacer(Modifier.height(8.dp))
            Text(listOf(
                st.ifBlank { if (chs.isEmpty()) "Каналов нет" else "Каналов: ${chs.size}" },
                est.ifBlank { if (epg.isEmpty()) "" else "программа передач: ${epg.size} каналов" },
            ).filter { it.isNotBlank() }.joinToString(" · "), color = Ink, fontSize = 15.sp)
            if (pl.isBlank()) Text("Без ссылки берётся файл: ${Iptv.localFile().path}", color = Dim, fontSize = 12.sp)
        }
        Panel(Modifier.fillMaxWidth()) {
            Label("Главный экран")
            Text("Чтобы кнопка Home вела в Аид ТВ, выберите его при первом нажатии Home. Если телевизор не спрашивает — " +
                 "это включается по ADB (подскажет Аид-помощник на компьютере).", color = Mute, fontSize = 17.sp)
        }
        Text("Версия ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}", color = Mute, fontSize = 14.sp)
        TextTile("Назад", onBack)
    }
}
