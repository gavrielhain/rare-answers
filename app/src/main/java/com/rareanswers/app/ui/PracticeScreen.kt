package com.rareanswers.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.rareanswers.app.App
import com.rareanswers.app.engine.Answer
import com.rareanswers.app.engine.Practice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SECONDS = 30

@Composable
fun PracticeScreen() {
    val practice by App.practice.collectAsState()
    val p = practice
    if (p == null) {
        Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator()
            Text("מכין את מאגר התשובות...")
        }
        return
    }
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf<Practice.Question?>(null) }
    var left by remember { mutableIntStateOf(SECONDS) }
    var typed by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Answer?>(null) }
    var over by remember { mutableStateOf(false) }
    var points by remember { mutableIntStateOf(0) }
    var asked by remember { mutableIntStateOf(0) }

    fun next() = scope.launch {
        question = withContext(Dispatchers.Default) { p.next() }
        asked++
        left = SECONDS
        typed = ""
        wrong = null
        result = null
        over = false
    }

    fun submit() = scope.launch {
        val q = question ?: return@launch
        if (over || typed.isBlank()) return@launch
        val hit = withContext(Dispatchers.Default) { p.check(q, typed) }
        if (hit == null) {
            wrong = typed
            typed = ""
        } else {
            result = hit
            points += hit.level
            over = true
        }
    }

    LaunchedEffect(question) {
        while (question != null && left > 0 && !over) {
            delay(1000)
            if (!over) left--
        }
        if (question != null) over = true
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("תרגול", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        val q = question
        if (q == null) {
            Text("שאלה אקראית, 30 שניות. ככל שהתשובה נכונה ונדירה יותר, כך מקבלים יותר נקודות: מ-1 עד 7.")
            Button({ next() }) { Text("התחלה") }
            return@Column
        }
        Text("שאלה $asked · $points נקודות", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(q.text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (!over) {
            LinearProgressIndicator({ left / SECONDS.toFloat() }, Modifier.fillMaxWidth())
            Text("$left שניות", fontWeight = FontWeight.Bold, color = if (left <= 5) Color(0xFFC62828) else Color.Unspecified)
            OutlinedTextField(
                typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("התשובה שלכם") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            wrong?.let { Text("\"$it\" לא נמצאה במאגר. אפשר לנסות שוב.", color = Color(0xFFC62828)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ submit() }) { Text("בדיקה") }
                OutlinedButton({ over = true }) { Text("ויתור") }
            }
        } else {
            val r = result
            if (r == null) Text("הזמן נגמר או שוויתרתם.", fontWeight = FontWeight.Bold)
            else Text("נכון! ${r.name}: חגורה ${belts[r.level - 1].name}, ${r.level} נקודות", fontWeight = FontWeight.Bold)
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("תשובות אפשריות לפי נדירות", fontWeight = FontWeight.Bold)
                    for (level in 1..7) {
                        val some = q.set.all.filter { it.level == level && it.views >= 150 }.shuffled().take(3)
                        if (some.isNotEmpty()) BeltLine(level, some.joinToString(", ") { it.name })
                    }
                }
            }
            Button({ next() }) { Text("השאלה הבאה") }
        }
    }
}

@Composable
fun BeltLine(level: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(18.dp).background(belts[level - 1].color, CircleShape).border(1.dp, Color(0xFF777777), CircleShape))
        Text(text)
    }
}
