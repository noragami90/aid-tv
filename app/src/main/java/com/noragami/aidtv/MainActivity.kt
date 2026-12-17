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
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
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

// Палитра: почти чёрный фон, как в Алиса ТВ; спокойно, один приглушённый акцент
val Bg = Color(0xFF000000)   // чистый чёрный: на ЖК-телевизоре почти чёрный (0B0B0D) выглядел серым
val Surf = Color(0xFF18181B)
val Surf2 = Color(0xFF27272B)
val Ink = Color(0xFFEDEDEF)
val Mute = Color(0xFF8E8E94)
val Accent = Color(0xFFD49A76)
val Dim = Color(0xFF606066)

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

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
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
                // плитка главной, с которой открыли карточку фильма, — на неё вернёмся по «Назад»
                val backTo = remember { arrayOfNulls<FocusRequester>(1) }
                LaunchedEffect(homePresses) {
                    if (homePresses == 0) return@LaunchedEffect
                    backTo[0] = null; stack.clear(); home.tab = 1; home.homeKey++
                }
                val top = stack.lastOrNull()
                SideEffect { home.covered = top != null }
                LaunchedEffect(top) {
                    val b = backTo[0]
                    if (top == null && b != null) { backTo[0] = null; delay(60); runCatching { b.requestFocus() } }
                }
                Box(Modifier.fillMaxSize().background(Bg)) {
                    when (top) {
                        // настройки — панелью справа поверх главной, как в Алиса ТВ; карточка фильма — поверх неё же:
                        // главная остаётся под ней целиком, и после «Назад» ряды, прокрутка и фокус на месте
                        null, Screen.Settings, is Screen.Details -> {
                            HomeScreen(home, onSettings = { stack += Screen.Settings }, onLogin = { stack += Screen.Login }, onYoutube = { stack += Screen.YtLogin }, onNetflix = { stack += Screen.NfLogin },
                                onPlex = { stack += Screen.PlexLogin }, onEditApps = { stack += Screen.AppsEdit },
                                onOpen = { backTo[0] = LastFocus.req; stack += Screen.Details(it) })
                            if (top is Screen.Details) Box(
                                Modifier.fillMaxSize().background(Bg).tap {}
                                    // фокус не проваливается на спрятанную главную
                                    .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(),
                            ) { key(top.item.key, stack.size) { DetailsScreen(top.item) { stack += Screen.Details(it) } } }
                            if (top == Screen.Settings) SettingsScreen(
                                onBack = { runCatching { home.settingsReq.requestFocus() }; stack.removeLastOrNull() },
                                onLogin = { stack += Screen.Login }, onYoutube = { stack += Screen.YtLogin }, onNetflix = { stack += Screen.NfLogin },
                                onPlex = { stack += Screen.PlexLogin })
                        }
                        Screen.Login -> LoginScreen(onDone = { stack.clear() })
                        Screen.PlexLogin -> PlexLoginScreen(onDone = { stack.clear() })
                        Screen.YtLogin -> YtLoginScreen(onDone = { stack.clear() })
                        Screen.NfLogin -> NetflixLoginScreen(onDone = { stack.clear() })
                        Screen.AppsEdit -> AppsEditScreen()
                    }
                }
                BackHandler(enabled = top != null) { stack.removeLastOrNull() }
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

/** Последняя плитка в фокусе — чтобы после «Назад» из карточки фильма вернуться именно на неё. */
object LastFocus { var req: FocusRequester? = null }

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
fun Tile(onClick: () -> Unit, modifier: Modifier = Modifier, radius: Int = 12, scale: Float = 1.1f, content: @Composable () -> Unit) {
    val me = remember { FocusRequester() }
    Surface(
        onClick = onClick,
        modifier = modifier.focusRequester(me).onFocusChanged { if (it.isFocused) LastFocus.req = me }.tap(onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(radius.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Surf, contentColor = Ink, focusedContainerColor = Surf2, focusedContentColor = Ink),
        scale = ClickableSurfaceDefaults.scale(focusedScale = scale),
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
