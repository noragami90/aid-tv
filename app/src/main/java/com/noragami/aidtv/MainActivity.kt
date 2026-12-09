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
val Bg = Color(0xFF141312)
val Surf = Color(0xFF1C1B19)
val Surf2 = Color(0xFF242320)
val Ink = Color(0xFFEBE8E3)
val Mute = Color(0xFF8F8A83)
val Accent = Color(0xFFD49A76)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AidOverlayService.start(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Surf, primary = Accent, onSurface = Ink)) {
                var screen by remember { mutableStateOf("home") }
                Box(Modifier.fillMaxSize().background(Bg)) {
                    when (screen) {
                        "settings" -> SettingsScreen(onBack = { screen = "home" })
                        else -> HomeScreen(onSettings = { screen = "settings" })
                    }
                }
                // Главный экран: «Назад» с него никуда не ведёт
                BackHandler(enabled = screen != "home") { screen = "home" }
                BackHandler(enabled = screen == "home") { }
            }
        }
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
fun HomeScreen(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    LaunchedEffect(Unit) { apps = Apps.list(ctx) }
    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp)) {
        TopBar()
        Spacer(Modifier.height(28.dp))
        AidPanel()
        Spacer(Modifier.height(36.dp))
        RowTitle("Приложения")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            items(apps, key = { it.pkg }) { app -> AppTile(app) { Apps.launch(ctx, app.pkg) } }
        }
        Spacer(Modifier.height(20.dp))
        RowTitle("Аид ТВ")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            item { TextTile("Настройки", onSettings) }
        }
    }
}

@Composable
fun TopBar() {
    val state by AidEvents.state.collectAsState()
    val link by AidEvents.link.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(5_000) } }
    val status = when {
        link != AidEvents.Link.ONLINE -> "Нет связи с Аидом"
        state == "listening" -> "Слушает"
        state == "thinking" -> "Думает"
        state == "speaking" -> "Говорит"
        state == "offline" -> "Колонка не на связи"
        else -> "Ждёт имени"
    }
    val on = link == AidEvents.Link.ONLINE && state != "offline"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (on) Accent else Mute))
        Spacer(Modifier.width(12.dp))
        Text("Аид", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(14.dp))
        Text(status, color = Mute, fontSize = 18.sp)
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(SimpleDateFormat("HH:mm", Locale("ru")).format(Date(now)), color = Ink, fontSize = 40.sp, fontWeight = FontWeight.Light)
            Text(SimpleDateFormat("EEEE, d MMMM", Locale("ru")).format(Date(now)), color = Mute, fontSize = 16.sp)
        }
    }
}

@Composable
fun AidPanel() {
    val turn by AidEvents.turn.collectAsState()
    val media by AidEvents.media.collectAsState()
    val timers by AidEvents.timers.collectAsState()
    val missed by AidEvents.missed.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timers) { while (timers.isNotEmpty()) { now = System.currentTimeMillis(); delay(1_000) } }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Panel(Modifier.weight(2f)) {
            val t = turn
            if (t == null || (t.user.isBlank() && t.assistant.isBlank())) {
                Label("Аид")
                Text("Скажите колонке: «Аид, включи на телевизоре…»", color = Mute, fontSize = 20.sp)
            } else {
                Label(if (t.alert) "Напоминание" else if (t.user.isNotBlank()) "«${t.user}»" else "Аид")
                Text(t.assistant.ifBlank { "…" }, color = Ink, fontSize = 22.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (missed > 0) {
                Spacer(Modifier.height(10.dp))
                Text("Есть новое: $missed — спросите «что нового»", color = Accent, fontSize = 16.sp)
            }
        }
        Panel(Modifier.weight(1f)) {
            Label("Сейчас")
            if (media.playing) Text(media.title, color = Ink, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            else Text("Ничего не играет", color = Mute, fontSize = 18.sp)
            for (tm in timers.take(3)) {
                val left = ((tm.at * 1000 - now) / 1000).toLong().coerceAtLeast(0)
                val txt = if (tm.kind == "timer") "%d:%02d".format(left / 60, left % 60)
                else SimpleDateFormat("HH:mm", Locale("ru")).format(Date((tm.at * 1000).toLong()))
                Spacer(Modifier.height(8.dp))
                Text("${tm.label.ifBlank { if (tm.kind == "timer") "Таймер" else "Будильник" }} · $txt", color = Ink, fontSize = 17.sp)
            }
        }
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
fun Tile(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Surf, contentColor = Ink, focusedContainerColor = Surf2, focusedContentColor = Ink),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Accent), shape = RoundedCornerShape(12.dp))),
    ) { content() }
}

@Composable
fun AppTile(app: TvApp, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(240.dp).height(135.dp)) {
        val banner = app.banner
        if (banner != null) {
            Image(banner.toBitmap(320, 180).asImageBitmap(), app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                app.icon?.let { Image(it.toBitmap(96, 96).asImageBitmap(), null, Modifier.size(56.dp)) }
                Spacer(Modifier.height(10.dp))
                Text(app.label, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun TextTile(text: String, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(240.dp).height(80.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, fontSize = 18.sp) }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var host by remember { mutableStateOf(prefs.host) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { overlayOk = Settings.canDrawOverlays(ctx); delay(2_000) } }
    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Настройки", color = Ink, fontSize = 30.sp)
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
            Label("Главный экран")
            Text("Чтобы кнопка Home вела в Аид ТВ, выберите его при первом нажатии Home. Если телевизор не спрашивает — " +
                 "это включается по ADB (подскажет Аид-помощник на компьютере).", color = Mute, fontSize = 17.sp)
        }
        Text("Версия ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}", color = Mute, fontSize = 14.sp)
        TextTile("Назад", onBack)
    }
}
