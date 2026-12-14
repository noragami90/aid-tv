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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Квиз на экране: вопросы и счёт рисует телевизор, ведёт игру Аид голосом.
 * Команда {"cmd": "quiz", "action": "start|question|reveal|end", …} приходит
 * тем же путём, что и «включи фильм»; экран живёт, пока квиз не закончен.
 */
object Quiz {
    data class State(
        val topic: String = "",
        val n: Int = 0,
        val total: Int = 0,
        val question: String = "",
        val options: List<String> = emptyList(),
        val correct: Int = -1,          // ≥ 0 — ответ открыт
        val note: String = "",          // пояснение к ответу
        val scores: List<Pair<String, Int>> = emptyList(),
        val over: Boolean = false,
    )

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state

    fun update(ctx: Context, m: JSONObject): String {
        val cur = _state.value ?: State()
        val scores = m.optJSONObject("scores")?.let { o -> o.keys().asSequence().map { it to o.optInt(it) }.toList() }
            ?: cur.scores
        val s = when (m.optString("action")) {
            "start" -> State(topic = m.optString("topic"), total = m.optInt("total", 0), scores = scores)
            "question" -> cur.copy(
                n = m.optInt("n", cur.n + 1), total = m.optInt("total", cur.total),
                question = m.optString("question"),
                options = m.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                correct = -1, note = "", scores = scores, over = false)
            "reveal" -> cur.copy(correct = m.optInt("correct", -1), note = m.optString("note"), scores = scores)
            "end" -> cur.copy(over = true, question = "", options = emptyList(), correct = -1, note = "", scores = scores)
            "close" -> null
            else -> throw TvRemote.Fail("Квиз: неизвестное действие")
        }
        _state.value = s
        if (s != null && !QuizActivity.visible) {
            OwnPlayer.current?.pause()
            ctx.startActivity(Intent(ctx, QuizActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return when {
            s == null -> "Квиз убран с экрана"
            s.over -> "Итоги на экране"
            else -> "На экране"
        }
    }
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

    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { visible = false; super.onStop() }

    @Composable
    private fun Screen(s: Quiz.State) {
        Row(Modifier.fillMaxSize().background(Bg).padding(horizontal = 56.dp, vertical = 40.dp)) {
            Column(Modifier.weight(1f).padding(end = 40.dp)) {
                val head = buildString {
                    append(s.topic.ifBlank { "Квиз" })
                    if (s.n > 0 && !s.over) append("  ·  вопрос ${s.n}" + if (s.total > 0) " из ${s.total}" else "")
                }
                Text(head, color = Mute, fontSize = 18.sp)
                Spacer(Modifier.height(28.dp))
                when {
                    s.over -> Final(s)
                    s.question.isBlank() -> Text("Аид готовит первый вопрос…", color = Ink, fontSize = 34.sp)
                    else -> Question(s)
                }
            }
            Scores(s)
        }
    }

    @Composable
    private fun Question(s: Quiz.State) {
        Text(s.question, color = Ink, fontSize = 34.sp, fontWeight = FontWeight.Medium, lineHeight = 42.sp)
        Spacer(Modifier.height(32.dp))
        s.options.forEachIndexed { i, o ->
            val open = s.correct >= 0
            val right = open && i == s.correct
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    .background(if (right) Accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f), shape)
                    .border(1.dp, if (right) Accent else Color.Transparent, shape)
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ABCDEF".getOrElse(i) { '•' }.toString(), color = if (right) Accent else Mute,
                    fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(40.dp))
                Text(o, color = if (open && !right) Dim else Ink, fontSize = 24.sp)
            }
        }
        if (s.note.isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            Text(s.note, color = Mute, fontSize = 20.sp, lineHeight = 28.sp)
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
                    Box { Text("$pts", color = Accent, fontSize = 24.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}
