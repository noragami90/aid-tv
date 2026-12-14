package com.noragami.aidtv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Игры с Аидом на экране: квиз, эмодзи-кино, найди связь, данетки и глава
 * аудиоспектакля. Ведёт игру Аид голосом, экран показывает задание и счёт.
 * Команда {"cmd": "quiz", "action": "start|question|fact|reveal|end|close", "style", …}
 * приходит тем же путём, что и «включи фильм»; экран живёт до close.
 */
object Quiz {
    data class State(
        val style: String = "quiz",     // quiz | emoji | link | mystery | drama
        val topic: String = "",
        val n: Int = 0,
        val total: Int = 0,
        val question: String = "",
        val options: List<String> = emptyList(),
        val correct: Int = -1,          // ≥ 0 — верный вариант подсвечен
        val answer: String = "",        // ответ (эмодзи-кино, связь, данетки)
        val note: String = "",
        val facts: List<String> = emptyList(),
        val scores: List<Pair<String, Int>> = emptyList(),
        val over: Boolean = false,
    ) {
        val revealed get() = correct >= 0 || answer.isNotBlank()
    }

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state

    fun update(ctx: Context, m: JSONObject): String {
        val cur = _state.value ?: State()
        val scores = m.optJSONObject("scores")?.let { o -> o.keys().asSequence().map { it to o.optInt(it) }.toList() }
            ?: cur.scores
        val style = m.optString("style").ifBlank { cur.style }
        val s = when (m.optString("action")) {
            "start" -> State(style = style, topic = m.optString("topic"), total = m.optInt("total", 0), scores = scores)
            "question" -> cur.copy(
                style = style, topic = m.optString("topic").ifBlank { cur.topic },
                n = m.optInt("n", cur.n + 1), total = m.optInt("total", cur.total),
                question = m.optString("question"),
                options = m.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                correct = -1, answer = "", note = "", facts = emptyList(), scores = scores, over = false)
            "fact" -> cur.copy(facts = cur.facts + m.optString("text"))
            "reveal" -> cur.copy(correct = m.optInt("correct", -1), answer = m.optString("answer"),
                note = m.optString("note"), scores = scores)
            "end" -> cur.copy(over = true, question = "", options = emptyList(), correct = -1, answer = "",
                note = "", facts = emptyList(), scores = scores)
            "close" -> null
            else -> throw TvRemote.Fail("Игра: неизвестное действие")
        }
        _state.value = s
        if (s != null && !QuizActivity.visible) {
            if (s.style != "drama") OwnPlayer.current?.pause()
            ctx.startActivity(Intent(ctx, QuizActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return when {
            s == null -> "Экран игры закрыт"
            s.over -> "Итоги на экране"
            m.optString("action") == "fact" -> "Факт на экране"
            else -> "На экране"
        }
    }

    /** «Назад» с пульта: убрать экран, игра у Аида при этом не прерывается. */
    fun dismiss() { _state.value = null }

    val TITLES = mapOf("quiz" to "Квиз", "emoji" to "Эмодзи-кино", "link" to "Найди связь",
        "mystery" to "Данетки", "drama" to "Спектакль")
}

class QuizActivity : ComponentActivity() {
    companion object { @Volatile var visible = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val s by Quiz.state.collectAsState()
            LaunchedEffect(s == null) { if (s == null) finish() }
            s?.let { Screen(it) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { Quiz.dismiss(); super.onBackPressed() }

    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { visible = false; super.onStop() }

    @Composable
    private fun Screen(s: Quiz.State) {
        Row(Modifier.fillMaxSize().background(Bg).padding(horizontal = 56.dp, vertical = 40.dp)) {
            Column(Modifier.weight(1f).padding(end = 40.dp)) {
                val name = Quiz.TITLES[s.style] ?: "Игра"
                val head = buildString {
                    append(if (s.style == "drama") s.topic.ifBlank { name } else listOf(name, s.topic).filter { it.isNotBlank() }.joinToString(" · "))
                    if (s.n > 0 && !s.over && s.style != "drama") append("  ·  раунд ${s.n}" + if (s.total > 0) " из ${s.total}" else "")
                }
                Text(head, color = Mute, fontSize = 18.sp)
                Spacer(Modifier.height(28.dp))
                when {
                    s.over -> Final(s)
                    s.question.isBlank() -> Text("Аид готовит первое задание…", color = Ink, fontSize = 34.sp)
                    s.style == "emoji" -> Emoji(s)
                    s.style == "link" -> Link(s)
                    s.style == "mystery" -> Mystery(s)
                    s.style == "drama" -> Drama(s)
                    else -> Question(s)
                }
            }
            Scores(s)
        }
    }

    @Composable
    private fun Answer(s: Quiz.State) {
        if (s.answer.isNotBlank()) {
            Spacer(Modifier.height(24.dp))
            Text(s.answer, color = Accent, fontSize = 32.sp, fontWeight = FontWeight.Medium)
        }
        if (s.note.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(s.note, color = Mute, fontSize = 20.sp, lineHeight = 28.sp)
        }
    }

    @Composable
    private fun Option(letter: String, text: String, right: Boolean, dim: Boolean, big: Boolean = false) {
        val shape = RoundedCornerShape(12.dp)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp)
                .background(if (right) Accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f), shape)
                .border(1.dp, if (right) Accent else Color.Transparent, shape)
                .padding(horizontal = 22.dp, vertical = if (big) 20.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (letter.isNotEmpty()) Text(letter, color = if (right) Accent else Mute,
                fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(40.dp))
            Text(text, color = if (dim) Dim else Ink, fontSize = if (big) 28.sp else 24.sp)
        }
    }

    @Composable
    private fun Question(s: Quiz.State) {
        Text(s.question, color = Ink, fontSize = 34.sp, fontWeight = FontWeight.Medium, lineHeight = 42.sp)
        Spacer(Modifier.height(32.dp))
        s.options.forEachIndexed { i, o ->
            Option("ABCD".getOrElse(i) { '•' }.toString(), o, s.correct == i, s.correct >= 0 && s.correct != i)
        }
        Answer(s.copy(answer = ""))
    }

    @Composable
    private fun Emoji(s: Quiz.State) {
        Spacer(Modifier.height(20.dp))
        Text(s.question, fontSize = 96.sp, lineHeight = 110.sp, textAlign = TextAlign.Start)
        Spacer(Modifier.height(16.dp))
        if (!s.revealed) Text("Что это за фильм, сериал или песня?", color = Mute, fontSize = 22.sp)
        Answer(s)
    }

    @Composable
    private fun Link(s: Quiz.State) {
        Text(s.question, color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(24.dp))
        s.options.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { w -> Box(Modifier.weight(1f)) { Option("", w, s.revealed, false, big = true) } }
            }
        }
        Answer(s)
    }

    @Composable
    private fun Mystery(s: Quiz.State) {
        Text(s.question, color = Ink, fontSize = 28.sp, lineHeight = 38.sp)
        if (s.facts.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text("Что уже выяснили", color = Mute, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            s.facts.takeLast(6).forEach { f -> Text("·  $f", color = Ink, fontSize = 22.sp, lineHeight = 30.sp) }
        }
        Answer(s)
    }

    @Composable
    private fun Drama(s: Quiz.State) {
        Text(s.question, color = Ink, fontSize = 40.sp, fontWeight = FontWeight.Medium)
        if (s.options.isNotEmpty()) {
            Spacer(Modifier.height(28.dp))
            Text("Что делать дальше? Скажите вслух", color = Mute, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            s.options.forEachIndexed { i, o -> Option("${i + 1}", o, false, false) }
        }
    }

    @Composable
    private fun Final(s: Quiz.State) {
        val top = s.scores.maxOfOrNull { it.second }
        val win = s.scores.filter { it.second == top }.map { it.first }
        Text("Итоги", color = Ink, fontSize = 40.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(16.dp))
        if (win.isNotEmpty() && (top ?: 0) > 0)
            Text(if (win.size == 1) "Победил ${win[0]}" else "Ничья: ${win.joinToString(", ")}", color = Accent, fontSize = 28.sp)
    }

    @Composable
    private fun Scores(s: Quiz.State) {
        if (s.scores.isEmpty()) return
        Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Счёт", color = Mute, fontSize = 18.sp)
            s.scores.sortedByDescending { it.second }.forEach { (name, pts) ->
                Row(Modifier.fillMaxWidth()) {
                    Text(name, color = Ink, fontSize = 24.sp, modifier = Modifier.weight(1f))
                    Text("$pts", color = Accent, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
