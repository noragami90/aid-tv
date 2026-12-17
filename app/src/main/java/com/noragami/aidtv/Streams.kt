package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

private fun Request.Builder.text(): String = http.newCall(build()).execute().use { r ->
    if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code}")
    r.body?.string().orEmpty()
}

private fun Request.Builder.json(): JSONObject = http.newCall(build()).execute().use { r ->
    val body = r.body?.string().orEmpty()
    val j = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
    if (!r.isSuccessful && !j.has("error")) throw RuntimeException("HTTP ${r.code}")
    j
}

/** Открыть ссылку в первом установленном приложении из [targets] (пакет → ссылка), иначе как есть. */
private fun openIn(ctx: Context, targets: List<Pair<String, String>>, fallback: String) {
    for ((pkg, uri) in targets) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg == "com.netflix.ninja") i.putExtra("source", "30")
        if (runCatching { ctx.startActivity(i) }.isSuccess) return
    }
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallback)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { android.widget.Toast.makeText(ctx, "Приложение не установлено", android.widget.Toast.LENGTH_SHORT).show() }
}

// ======================= Netflix («Недавно смотрели») =======================

data class NfRecent(val id: String, val title: String, val sub: String, val date: Long, val progress: Float, val image: String)
data class NfHero(val item: NfRecent, val image: String, val desc: String, val meta: List<String>)
data class NfHome(val picks: List<NfRecent>, val cont: List<NfRecent>, val heroes: List<NfHero>)

/**
 * У Netflix нет открытого API. Пользователь сам входит на netflix.com внутри Аид ТВ (WebView, пароль мы не видим),
 * а историю просмотров читаем тем же способом, что и сайт: /api/shakti/<сборка>/viewingactivity.
 * Неофициально — может сломаться при обновлении сайта Netflix.
 */
object Netflix {
    private const val HOME = "https://www.netflix.com"
    private var cache: Pair<Long, NfHome>? = null
    /** Название ряда, как его называет Netflix («Подборка для вас»). */
    var rowTitle = "Подборка для вас"

    /** Netflix отказывает встроенному браузеру Android («; wv» в строке браузера) — представляемся обычным Chrome. */
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("netflix", Context.MODE_PRIVATE)
    fun init(c: Context) { if (!::ctx.isInitialized) ctx = c.applicationContext }

    /** Вошёл ли пользователь: отмечаем сами по кнопке «Готово» (куки NetflixId есть и у гостя). */
    val loggedIn get() = ::ctx.isInitialized && sp.getBoolean("in", false)
    fun markLoggedIn() { android.webkit.CookieManager.getInstance().flush(); sp.edit().putBoolean("in", true).apply(); cache = null }

    fun logout() {
        if (::ctx.isInitialized) sp.edit().clear().apply()
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        android.webkit.CookieManager.getInstance().flush()
        cache = null
    }

    /** Открывает главную netflix.com в невидимом WebView (с куками входа) и снимает ряд «Подборка для вас». */
    @android.annotation.SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private suspend fun rawActivity(ctx: Context): String = withContext(Dispatchers.Main) {
        kotlinx.coroutines.withTimeout(45_000) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                val web = android.webkit.WebView(ctx)
                var done = false
                fun finish(s: String) { if (!done) { done = true; web.post { (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() }; cont.resumeWith(Result.success(s)) } }
                web.settings.javaScriptEnabled = true
                web.settings.domStorageEnabled = true
                web.settings.userAgentString = UA
                // невидимому окну нужен размер, иначе Netflix не рисует ряды
                // Netflix рисует ряды, только когда страница на экране: прикрепляем окно к экрану Аид ТВ, невидимым и за краем
                val host = (ctx as? android.app.Activity)?.window?.decorView as? android.view.ViewGroup
                if (host != null) {
                    web.alpha = 0f
                    web.translationX = -5000f
                    host.addView(web, android.view.ViewGroup.LayoutParams(1600, 2400))
                } else {
                    web.measure(android.view.View.MeasureSpec.makeMeasureSpec(1600, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(2400, android.view.View.MeasureSpec.EXACTLY))
                    web.layout(0, 0, 1600, 2400)
                }
                web.addJavascriptInterface(object {
                    @android.webkit.JavascriptInterface fun result(s: String) = finish(s)
                }, "Aid")
                web.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: android.webkit.WebView, url: String) {
                        if ("/login" in url) { finish("LOGIN"); return }
                        android.util.Log.i("AidNetflix", "page $url")
                        view.evaluateJavascript("""
                            (function(){
                              var n = 0;
                              function prog(a) {
                                var box = a.parentElement || a;
                                var p = box.querySelector('[role="progressbar"], progress, [data-uia*="progress"]');
                                if (!p) return 0;
                                var v = p.getAttribute('aria-valuenow'); if (v) return +v / 100;
                                var f = p.querySelector('[style*="width"]') || p;
                                var m = (f.getAttribute('style') || '').match(/width:\s*([\d.]+)%/);
                                return m ? +m[1] / 100 : 0;
                              }
                              function items(row) {
                                var as = Array.prototype.slice.call(row.querySelectorAll('a[href*="/watch/"], a[href*="/title/"], a[href*="jbv="]'));
                                if (!as.length) return Array.prototype.slice.call(row.querySelectorAll('img')).map(function(img){
                                  var box = img.closest('[data-id], [data-video-id], [data-title-id], [id]') || img;
                                  var raw = box.getAttribute('data-id') || box.getAttribute('data-video-id') || box.getAttribute('data-title-id') || box.id || '';
                                  var m = raw.match(/(\d{5,})/);
                                  return { id: m ? m[1] : '', title: img.getAttribute('alt') || '', image: img.currentSrc || img.src || '' };
                                }).filter(function(x){ return x.title; });
                                return as.map(function(a){
                                  var hm = (a.getAttribute('href') || '').match(/(?:watch|title)\/(\d+)|jbv=(\d+)/); var m = hm ? [hm[0], hm[1] || hm[2]] : null;
                                  var img = a.querySelector('img') || (a.closest('.slider-item') || a).querySelector('img');
                                  var t = a.getAttribute('aria-label') || (img && img.getAttribute('alt')) || (a.innerText || '').trim();
                                  return { id: m ? m[1] : '', title: t || '', image: img ? (img.currentSrc || img.src || '') : '', progress: prog(a) };
                                }).filter(function(x){ return x.id && x.title; });
                              }
                              function go() {
                                var rej = document.querySelector('#onetrust-reject-all-handler'); if (rej && n === 0) rej.click();
                                if (n % 4 === 0) window.scrollBy(0, 400);
                                var rows = Array.prototype.slice.call(document.querySelectorAll('.lolomoRow, [data-list-context], [class*="carousel-row"]'));
                                if (!rows.length && n === 6 && window.netflix && netflix.falcorCache && netflix.falcorCache.profilesList ) {
                                  // «Кто смотрит?»: заходим в первый взрослый профиль (обычно хозяина аккаунта)
                                  var fc = netflix.falcorCache, ids = [];
                                  Object.keys(fc.profilesList).filter(function(k){ return /^\d+$/.test(k); }).sort(function(a, b){ return a - b; }).forEach(function(k){
                                    var v = fc.profilesList[k]; var ref = v && (v.value || v); if (ref && ref[1]) ids.push(ref[1]);
                                  });
                                  if (!ids.length) ids = Object.keys(fc.profiles || {});
                                  var adult = ids.filter(function(g){ try { return !fc.profiles[g].summary.value.isKids; } catch (e) { return true; } });
                                  var g = (adult[0] || ids[0]);
                                  var name = ''; try { name = fc.profiles[g].summary.value.profileName; } catch (e) {}
                                  // нажимаем на профиль на странице — так же, как человек
                                  var el = Array.prototype.slice.call(document.querySelectorAll('a, button, [role=button], li, span, div'))
                                    .filter(function(e){ return name && (e.innerText || '').trim() === name; })
                                    .map(function(e){ return e.closest('a, button, [role=button], li') || e; })[0];
                                  if (el) { window.aidClicked = el.tagName + '.' + String(el.className).slice(0, 60); el.click(); n = 7; setTimeout(go, 1500); return; }
                                  window.aidClicked = 'нет элемента для ' + (name ? 'имени' : 'профиля');
                                }
                                if (!rows.length) { if (++n < 40) { setTimeout(go, 500); return; } var cls = {}; Array.prototype.slice.call(document.querySelectorAll('[class]')).forEach(function(e){ String(e.className).split(/\s+/).forEach(function(c){ if (/row|lolomo|profile|slider|title|gate|billboard/i.test(c)) cls[c] = 1; }); }); var fc = (window.netflix && netflix.falcorCache) ? Object.keys(netflix.falcorCache).join(',') : 'none'; Aid.result('ERR нет рядов: ' + location.pathname + ' | falcor=' + fc + ' | clicked=' + (window.aidClicked || '-') + ' | text=' + (document.body ? document.body.innerText.replace(/\s+/g, ' ').slice(0, 160) : -1) + ' | ' + document.title + ' | links=' + document.querySelectorAll('a[href*="/watch/"], a[href*="/title/"]').length + ' | ' + Object.keys(cls).slice(0, 60).join(' ')); return; }
                                var named = rows.map(function(r){
                                  var h = r.querySelector('.row-header-title, h2, [class*="rowHeader"]');
                                  return { title: h ? h.innerText.trim() : '', el: r };
                                });
                                // ждём, пока подгрузятся карточки первых рядов (сайт рисует их по мере прокрутки)
                                var top = named.slice(0, 14).map(function(r){ return { title: r.title, items: items(r.el) }; });
                                var empty = top.filter(function(r){ return !r.items.length; });
                                if (empty.length && ++n < 40) { named[top.indexOf(empty[0])].el.scrollIntoView(); setTimeout(go, 500); return; }
                                Aid.result(JSON.stringify({ rows: top.filter(function(r){ return r.items.length; }) }));
                              }
                              go();
                            })();""".trimIndent(), null)
                    }
                }
                cont.invokeOnCancellation { web.post { (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() } }
                web.loadUrl("$HOME/browse")
            }
        }
    }

    /** Открытая страница фильма на netflix.com: большой кадр 1280×720 и описание. */
    private suspend fun titlePage(id: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext null
        val html = Request.Builder().url("$HOME/ru/title/$id").header("User-Agent", UA).header("Accept-Language", "ru-RU,ru;q=0.9").text()
        fun meta(prop: String) = Regex("""<meta[^>]+(?:property|name)="$prop"[^>]+content="([^"]*)"""").find(html)?.groupValues?.get(1)
            ?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString() }.orEmpty()
        meta("og:image") to meta("og:description").ifBlank { meta("description") }
    }

    /** Ряды главной netflix.com: подборка для вас, «Продолжить просмотр», новинки и популярное (для баннера). */
    suspend fun home(ctx: Context): NfHome {
        cache?.let { (t, h) -> if (System.currentTimeMillis() - t < 20 * 60_000L && h.picks.isNotEmpty()) return h }
        val raw = rawActivity(ctx)
        android.util.Log.i("AidNetflix", "raw ${raw.length}: ${raw.take(600)}")
        if (raw == "LOGIN") { logout(); throw RuntimeException("Вход в Netflix устарел — войдите снова") }
        if (raw.startsWith("ERR")) throw RuntimeException(raw.removePrefix("ERR "))
        val rows = JSONObject(raw).optJSONArray("rows") ?: JSONArray()
        val all = (0 until rows.length()).map { rows.getJSONObject(it) }.map { r ->
            val arr = r.optJSONArray("items") ?: JSONArray()
            r.optString("title").trim() to (0 until arr.length()).map { arr.getJSONObject(it) }.map { v ->
                NfRecent(id = v.optString("id"), title = v.optString("title"), sub = "", date = 0L,
                    progress = v.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f), image = v.optString("image"))
            }.distinctBy { it.id.ifBlank { it.title } }
        }
        android.util.Log.i("AidNetflix", "rows: " + all.joinToString(" | ") { "${it.first} (${it.second.size}, prog ${it.second.count { r -> r.progress > 0f }})" })
        val cont = all.firstOrNull { Regex("продолж|continue", RegexOption.IGNORE_CASE).containsMatchIn(it.first) }
        val picks = all.firstOrNull { Regex("для вас|for you|подборк", RegexOption.IGNORE_CASE).containsMatchIn(it.first) }
            ?: all.firstOrNull { it !== cont && !Regex("мой список|my list", RegexOption.IGNORE_CASE).containsMatchIn(it.first) }
        val freshRows = all.filter { Regex("новинк|новое|new|популярн|в тренде|trending|топ|top", RegexOption.IGNORE_CASE).containsMatchIn(it.first) }
        val fresh = (freshRows.ifEmpty { listOfNotNull(picks) }).flatMap { it.second }.distinctBy { it.title }.take(3)
        picks?.first?.takeIf { it.isNotBlank() }?.let { rowTitle = it }

        val gate = Semaphore(4)
        suspend fun art(list: List<NfRecent>) = coroutineScope {
            list.map { r -> async { gate.withPermit {
                if (r.image.isNotBlank()) return@withPermit r
                r.copy(image = runCatching { JustWatch.info(r.title)?.image }.getOrNull().orEmpty())
            } } }.awaitAll()
        }
        // для баннера — большой кадр и описание из каталога JustWatch
        val heroes = coroutineScope {
            fresh.map { r -> async { gate.withPermit {
                val page = runCatching { titlePage(r.id) }.getOrNull()
                val jw = if (page?.first.isNullOrBlank()) runCatching { JustWatch.info(r.title) }.getOrNull() else null
                NfHero(r, page?.first?.takeIf { it.isNotBlank() } ?: jw?.image ?: r.image, page?.second?.takeIf { it.isNotBlank() } ?: jw?.desc.orEmpty(), listOfNotNull(jw?.year?.takeIf { it > 0 }?.toString(), jw?.genres).filter { it.isNotBlank() })
            } } }.awaitAll()
        }
        val h = NfHome(
            picks = art(picks?.second.orEmpty().take(20)),
            cont = art(cont?.second.orEmpty().take(12)).map { it.copy(sub = "Netflix") },
            heroes = heroes,
        )
        cache = System.currentTimeMillis() to h
        return h
    }

    fun open(ctx: Context, r: NfRecent) = if (r.id.isBlank()) openIn(ctx, listOf(
        "com.netflix.ninja" to "https://www.netflix.com/search?q=${Uri.encode(r.title)}",
        "com.netflix.mediaclient" to "https://www.netflix.com/search?q=${Uri.encode(r.title)}",
    ), "https://www.netflix.com/search?q=${Uri.encode(r.title)}") else openIn(ctx, listOf(
        "com.netflix.ninja" to "netflix://title/${r.id}",                       // Netflix для Android TV
        "com.netflix.mediaclient" to "https://www.netflix.com/title/${r.id}",   // телефоны и планшеты
    ), "https://www.netflix.com/title/${r.id}")
}

@Composable
fun NetflixCard(r: NfRecent, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 10) {
        Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
            if (r.image.isNotBlank()) AsyncImage(r.image, r.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Column(
                Modifier.fillMaxWidth()
                    .background(if (Perf.off(16)) SolidColor(Color.Transparent) else Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f))))
                    .padding(start = 10.dp, end = 10.dp, top = 22.dp, bottom = 9.dp),
            ) {
                Text(r.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(r.sub, color = Color(0xFFBDB7AF), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (r.progress > 0f) Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(2.5.dp).background(Color.White.copy(alpha = .25f))) {
                    Box(Modifier.fillMaxWidth(r.progress).height(2.5.dp).background(Accent))
                }
            }
        }
    }
}

/** Карточка «Подключить …» в ряду на главной. */
@Composable
fun ConnectCard(title: String, hint: String, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 10) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
            Text(title, color = Ink, fontSize = 13.sp)
            Text(hint, color = Mute, fontSize = 9.5.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Вход на netflix.com: обычная страница Netflix во весь экран; как только вошли — назад. */
/** Пульт на сайте: подсвечиваем поля, кнопки и ссылки по очереди, OK — нажать (на поле — открыть клавиатуру). */
/** Пульт на странице входа: экран Аид ТВ перехватывает стрелки и OK и передаёт их странице. */
object WebRemote {
    var web: android.webkit.WebView? = null
    /** Стрелка вверх с самого верха страницы — уходим на кнопки Аид ТВ («Готово»). */
    var onTop: (() -> Unit)? = null
    var paused = false
    private val KEYS = setOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
        android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
        android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER)

    fun handle(e: android.view.KeyEvent): Boolean {
        val w = web ?: return false
        if (e.keyCode !in KEYS) return false
        if (paused) {
            if (e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && e.action == android.view.KeyEvent.ACTION_DOWN) { paused = false; w.requestFocus() ; return true }
            return false
        }
        if (e.action != android.view.KeyEvent.ACTION_DOWN) return true
        when (e.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> w.evaluateJavascript("window.aidMove && aidMove(1)", null)
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_LEFT -> w.evaluateJavascript("window.aidMove && aidMove(-1)") { r ->
                val top = onTop
                if (r?.contains("top") == true && top != null) { paused = true; top() }
            }
            else -> w.evaluateJavascript("window.aidPress && aidPress()") { r ->
                val kind = r.orEmpty().trim('"')
                if (kind.startsWith("input")) askText(w, kind.removePrefix("input:"))
            }
        }
        return true
    }

    /** Клавиатура внутри веб-страницы на ТВ сразу закрывается — спрашиваем текст своим окном и вписываем в поле. */
    private fun askText(w: android.webkit.WebView, type: String) {
        val secret = type == "password"
        val edit = android.widget.EditText(w.context).apply {
            inputType = if (secret) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                        else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        fun put() {
            val v = JSONObject.quote(edit.text.toString())
            w.evaluateJavascript("window.aidPut && aidPut($v)", null)
        }
        val dlg = android.app.AlertDialog.Builder(w.context)
            .setTitle(if (secret) "Пароль Netflix" else "Почта или телефон")
            .setView(android.widget.FrameLayout(w.context).apply { setPadding(48, 16, 48, 0); addView(edit) })
            .setPositiveButton("Готово") { _, _ -> put() }
            .setNegativeButton("Отмена", null)
            .create()
        edit.setOnEditorActionListener { _, _, _ -> put(); dlg.dismiss(); true }
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dlg.show()
        edit.requestFocus()
    }
}

private const val REMOTE_JS = """
(function(){
  if (window.aidMove) return;
  var st = document.createElement('style');
  st.textContent = '.aid-f{outline:3px solid #D49A76 !important;outline-offset:3px !important;}';
  document.head.appendChild(st);
  var i = -1;
  function list(){
    return Array.prototype.slice.call(document.querySelectorAll('input:not([type=hidden]),button,a[href],[role=button],[tabindex]:not([tabindex="-1"])'))
      .filter(function(e){ var r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && !e.disabled; });
  }
  window.aidMove = function(d){
    var l = list(); if (!l.length) return;
    var cur = document.querySelector('.aid-f'); if (cur) { cur.classList.remove('aid-f'); i = l.indexOf(cur); }
    if (d < 0 && i <= 0) { i = -1; return 'top'; }
    i = Math.max(0, Math.min(l.length - 1, i + d));
    var e = l[i]; e.classList.add('aid-f'); e.scrollIntoView({block:'center'});
    if (e.tagName !== 'INPUT') e.focus();
  };
  window.aidPress = function(){
    var e = document.querySelector('.aid-f'); if (!e) { aidMove(1); return 'none'; }
    if (e.tagName === 'INPUT' && e.type !== 'checkbox' && e.type !== 'submit') { return 'input:' + (e.type || 'text'); }
    e.click(); return 'click';
  };
  // вписать текст в подсвеченное поле так, чтобы сайт (React) его увидел, и перейти дальше
  window.aidPut = function(v){
    var e = document.querySelector('.aid-f'); if (!e) return;
    var set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    e.focus(); set.call(e, v);
    e.dispatchEvent(new Event('input', {bubbles: true})); e.dispatchEvent(new Event('change', {bubbles: true}));
    e.blur(); aidMove(1);
  };
})();
"""

@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
fun NetflixLoginScreen(onDone: () -> Unit) {
    var inside by remember { mutableStateOf(false) }   // дошли до /browse — вход выполнен
    val doneFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.DisposableEffect(inside) {
        WebRemote.onTop = if (inside) ({ runCatching { doneFocus.requestFocus() } ; Unit }) else null
        onDispose { WebRemote.web = null; WebRemote.onTop = null; WebRemote.paused = false }
    }
    Column(Modifier.fillMaxSize().background(Bg)) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (inside) "Выберите свой профиль, затем стрелкой вверх перейдите на «Готово»."
                 else "Войдите в Netflix — Аид ТВ покажет подборку для вас и «Продолжить просмотр». Пароль вводится на сайте Netflix и в Аид ТВ не сохраняется.",
                color = Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (inside) Box(Modifier.focusRequester(doneFocus)) { TextTile("Готово") { Netflix.markLoggedIn(); onDone() } }
        }
        androidx.compose.ui.viewinterop.AndroidView({ c ->
            android.webkit.WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = Netflix.UA
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: android.webkit.WebView, url: String) {
                        if ("/browse" in url || "/profiles" in url) inside = true
                        view.evaluateJavascript(REMOTE_JS, null)
                    }
                }
                WebRemote.web = this
                loadUrl("https://www.netflix.com/login")
                requestFocus()
            }
        }, Modifier.fillMaxSize())
    }
}

/** Поиск картинки по названию в каталоге JustWatch (для передач в «Каналах»). */
data class JwInfo(val image: String, val desc: String, val year: Int, val genres: String)

object JustWatch {
    private fun norm(t: String) = t.lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\p{N}]"""), "")

    /** Совпадение по названию (русскому или оригинальному): большой кадр, описание, год. */
    suspend fun info(query: String): JwInfo? = withContext(Dispatchers.IO) {
        val n = norm(query)
        val q = """query S(${'$'}c: Country!, ${'$'}f: TitleFilter) { popularTitles(country: ${'$'}c, filter: ${'$'}f, first: 8) {
            edges { node { content(country: ${'$'}c, language: "ru") { title originalTitle originalReleaseYear shortDescription posterUrl
            backdrops { backdropUrl } genres { translation(language: "ru") } } } } } }"""
        val body = JSONObject().put("query", q).put("variables", JSONObject().put("c", "RU")
            .put("f", JSONObject().put("searchQuery", query))).toString()
        val j = Request.Builder().url("https://apis.justwatch.com/graphql")
            .post(body.toRequestBody("application/json".toMediaType())).json()
        val edges = j.optJSONObject("data")?.optJSONObject("popularTitles")?.optJSONArray("edges") ?: return@withContext null
        for (k in 0 until edges.length()) {
            val c = edges.getJSONObject(k).optJSONObject("node")?.optJSONObject("content") ?: continue
            if (norm(c.optString("title")) != n && norm(c.optString("originalTitle")) != n) continue
            val path = c.optJSONArray("backdrops")?.optJSONObject(0)?.optString("backdropUrl")?.takeIf { it.isNotBlank() }
                ?.replace("{profile}", "s1440") ?: c.optString("posterUrl").takeIf { it.isNotBlank() }?.replace("{profile}", "s332") ?: continue
            val g = c.optJSONArray("genres")
            val genres = (0 until (g?.length() ?: 0)).mapNotNull { g!!.optJSONObject(it)?.optString("translation")?.takeIf { s -> s.isNotBlank() } }
                .take(2).joinToString(", ")
            return@withContext JwInfo("https://images.justwatch.com" + path.replace("{format}", "webp"),
                c.optString("shortDescription"), c.optInt("originalReleaseYear"), genres)
        }
        null
    }

    suspend fun image(query: String, same: (String) -> Boolean): String? = info(query)?.image
}

// ======================= YouTube =======================

data class YtCode(val device: String, val user: String, val url: String, val expiresIn: Int, val interval: Int)
data class YtVideo(val id: String, val title: String, val channel: String, val thumb: String, val published: Long)

/**
 * YouTube: вход по коду (OAuth для телевизоров), ряд «Новое в подписках».
 * Смотреть — в приложении YouTube: свой плеер правила YouTube не разрешают.
 */
object YouTube {
    private const val SCOPE = "https://www.googleapis.com/auth/youtube.readonly"
    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("youtube", Context.MODE_PRIVATE)
    private var feed: Pair<Long, List<YtVideo>>? = null

    fun init(c: Context) { if (!::ctx.isInitialized) ctx = c.applicationContext }
    val configured get() = BuildConfig.YOUTUBE_CLIENT_ID.isNotBlank()
    val loggedIn get() = ::ctx.isInitialized && sp.getString("refresh", "").orEmpty().isNotBlank()
    fun logout() { sp.edit().clear().apply(); feed = null }

    private fun form(vararg p: Pair<String, String>) = FormBody.Builder().apply { p.forEach { add(it.first, it.second) } }.build()

    suspend fun deviceCode(): YtCode = withContext(Dispatchers.IO) {
        val j = Request.Builder().url("https://oauth2.googleapis.com/device/code")
            .post(form("client_id" to BuildConfig.YOUTUBE_CLIENT_ID, "scope" to SCOPE)).json()
        if (j.has("error")) throw RuntimeException(j.optString("error_description").ifBlank { j.optString("error") })
        YtCode(j.getString("device_code"), j.getString("user_code"), j.optString("verification_url", "https://www.google.com/device"),
            j.optInt("expires_in", 1800), j.optInt("interval", 5))
    }

    /** true — вошли; false — ещё ждём подтверждения. */
    suspend fun poll(device: String): Boolean = withContext(Dispatchers.IO) {
        val j = Request.Builder().url("https://oauth2.googleapis.com/token").post(form(
            "client_id" to BuildConfig.YOUTUBE_CLIENT_ID, "client_secret" to BuildConfig.YOUTUBE_CLIENT_SECRET,
            "device_code" to device, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")).json()
        when (j.optString("error")) {
            "" -> { save(j); true }
            "authorization_pending", "slow_down" -> false
            else -> throw RuntimeException(j.optString("error_description").ifBlank { j.optString("error") })
        }
    }

    private fun save(j: JSONObject) = sp.edit().apply {
        putString("access", j.getString("access_token"))
        putLong("until", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000 - 60_000)
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { putString("refresh", it) }
    }.apply()

    private fun token(): String {
        if (System.currentTimeMillis() < sp.getLong("until", 0)) return sp.getString("access", "").orEmpty()
        val j = Request.Builder().url("https://oauth2.googleapis.com/token").post(form(
            "client_id" to BuildConfig.YOUTUBE_CLIENT_ID, "client_secret" to BuildConfig.YOUTUBE_CLIENT_SECRET,
            "refresh_token" to sp.getString("refresh", "").orEmpty(), "grant_type" to "refresh_token")).json()
        if (j.optString("error") == "invalid_grant") { logout(); throw RuntimeException("Вход в YouTube устарел — войдите снова") }
        if (j.has("error")) throw RuntimeException(j.optString("error"))
        save(j)
        return j.getString("access_token")
    }

    private fun api(path: String, vararg p: Pair<String, Any>): JSONObject {
        val url = "https://www.googleapis.com/youtube/v3/$path".toHttpUrl().newBuilder()
            .apply { p.forEach { (k, v) -> addQueryParameter(k, v.toString()) } }.build()
        val j = Request.Builder().url(url).header("Authorization", "Bearer ${token()}").get().json()
        j.optJSONObject("error")?.let { throw RuntimeException(it.optString("message")) }
        return j
    }

    private fun thumb(s: JSONObject?) = s?.optJSONObject("thumbnails")?.let { t ->
        listOf("maxres", "standard", "high", "medium", "default").firstNotNullOfOrNull { t.optJSONObject(it)?.optString("url") }
    }.orEmpty()

    /** Свежие видео с каналов, на которые подписан (по 4 последних с канала, новые сверху). */
    suspend fun subscriptionsFeed(): List<YtVideo> = withContext(Dispatchers.IO) {
        feed?.let { (t, list) -> if (System.currentTimeMillis() - t < 30 * 60_000L && list.isNotEmpty()) return@withContext list }
        val channels = mutableListOf<String>()
        var page = ""
        for (round in 0 until 4) {
            val j = api("subscriptions", "part" to "snippet", "mine" to true, "maxResults" to 50, "order" to "relevance",
                *(if (page.isNotBlank()) arrayOf<Pair<String, Any>>("pageToken" to page) else emptyArray()))
            val a = j.optJSONArray("items") ?: JSONArray()
            for (i in 0 until a.length()) a.getJSONObject(i).optJSONObject("snippet")?.optJSONObject("resourceId")
                ?.optString("channelId")?.takeIf { it.startsWith("UC") }?.let { channels += it }
            page = j.optString("nextPageToken")
            if (page.isBlank()) break
        }
        val gate = Semaphore(6)
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val videos = coroutineScope {
            channels.take(120).map { ch ->
                async {
                    gate.withPermit {
                        runCatching {
                            val a = api("playlistItems", "part" to "snippet,contentDetails", "playlistId" to "UU" + ch.substring(2), "maxResults" to 4)
                                .optJSONArray("items") ?: JSONArray()
                            (0 until a.length()).mapNotNull { i ->
                                val it = a.getJSONObject(i)
                                val s = it.optJSONObject("snippet") ?: return@mapNotNull null
                                val id = it.optJSONObject("contentDetails")?.optString("videoId").orEmpty()
                                val date = it.optJSONObject("contentDetails")?.optString("videoPublishedAt").orEmpty().ifBlank { s.optString("publishedAt") }
                                if (id.isBlank() || s.optString("title") in setOf("Private video", "Deleted video")) null
                                else YtVideo(id, s.optString("title"), s.optString("videoOwnerChannelTitle").ifBlank { s.optString("channelTitle") },
                                    thumb(s), runCatching { iso.parse(date.take(19))!!.time }.getOrDefault(0L))
                            }
                        }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll().flatten()
        }
        val out = videos.sortedByDescending { it.published }.distinctBy { it.id }.take(40)
        feed = System.currentTimeMillis() to out
        out
    }

    fun openHome(ctx: Context) = openIn(ctx, listOf(
        "com.google.android.youtube.tv" to "https://www.youtube.com/",
        "com.google.android.youtube" to "https://www.youtube.com/",
    ), "https://www.youtube.com/")

    fun open(ctx: Context, v: YtVideo) = openIn(ctx, listOf(
        "com.google.android.youtube.tv" to "https://www.youtube.com/watch?v=${v.id}",
        "com.google.android.youtube" to "https://www.youtube.com/watch?v=${v.id}",
    ), "https://www.youtube.com/watch?v=${v.id}")
}

@Composable
fun YtCard(v: YtVideo, onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 10) {
        Box(Modifier.fillMaxSize().background(Surf2), contentAlignment = Alignment.BottomStart) {
            AsyncImage(v.thumb, v.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Column(
                Modifier.fillMaxWidth()
                    .background(if (Perf.off(16)) SolidColor(Color.Transparent) else Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f))))
                    .padding(start = 10.dp, end = 10.dp, top = 22.dp, bottom = 9.dp),
            ) {
                Text(v.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${v.channel} · ${ago(v.published / 1000)}", color = Color(0xFFBDB7AF), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Карточка-приглашение «Подключить YouTube» в ряду на главной. */
@Composable
fun YtConnectCard(onClick: () -> Unit) {
    Tile(onClick, Modifier.width(200.dp).height(112.dp), radius = 10) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Center) {
            Text("Подключить YouTube", color = Ink, fontSize = 13.sp)
            Text("Вход по коду — и здесь появится новое из ваших подписок", color = Mute, fontSize = 9.5.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun YtLoginScreen(onDone: () -> Unit) {
    var code by remember { mutableStateOf<YtCode?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = ""; code = null
        if (!YouTube.configured) { error = "В этой сборке нет ключа доступа к YouTube."; return@LaunchedEffect }
        try {
            val c = YouTube.deviceCode()
            code = c
            val until = System.currentTimeMillis() + c.expiresIn * 1000L
            while (System.currentTimeMillis() < until) {
                delay(c.interval * 1000L)
                if (YouTube.poll(c.device)) { onDone(); return@LaunchedEffect }
            }
            error = "Код устарел."
        } catch (e: Exception) {
            error = "Google не ответил: ${e.message}"
        }
    }
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 96.dp, vertical = 60.dp), verticalArrangement = Arrangement.Center) {
        Text("YOUTUBE", color = Accent, fontSize = 11.sp, letterSpacing = 1.4.sp)
        Text("Вход по коду", color = Ink, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp, bottom = 22.dp))
        val c = code
        if (c != null) {
            Text("1. Откройте на телефоне или компьютере", color = Mute, fontSize = 15.sp)
            Text(c.url.removePrefix("https://"), color = Ink, fontSize = 24.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("2. Введите код", color = Mute, fontSize = 15.sp)
            Text(c.user, color = Accent, fontSize = 56.sp, fontWeight = FontWeight.Medium, letterSpacing = 8.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("Аид ТВ попросит только просмотр подписок. Экран сам продолжит после подтверждения.", color = Dim, fontSize = 13.sp)
        } else if (error.isBlank()) Text("Получаю код…", color = Mute, fontSize = 16.sp)
        if (error.isNotBlank()) {
            Text(error, color = Mute, fontSize = 16.sp)
            Spacer(Modifier.height(18.dp))
            HeroButton("Попробовать снова", Modifier) { attempt++ }
        }
    }
}
