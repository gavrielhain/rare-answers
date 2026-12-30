package com.rareanswers.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rareanswers.app.App
import com.rareanswers.app.data.UnclearStore
import com.rareanswers.app.live.BeltPicker

@Composable
fun LearningScreen() {
    val c = LocalContext.current
    val learning by App.learning.learning.collectAsState()
    val played by App.session.played.collectAsState()
    val engine by App.engine.collectAsState()
    val unclear by App.unclear.questions.collectAsState()
    val phrases by App.learning.phrases.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    fun say(text: String) = Toast.makeText(c, text, Toast.LENGTH_LONG).show()

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val ok = runCatching { c.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(App.learning.export().toByteArray()) } }.isSuccess
            say(if (ok) "הקובץ נשמר" else "השמירה נכשלה")
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val count = runCatching { App.learning.import(c.contentResolver.openInputStream(uri)!!.use { it.reader().readText() }) }.getOrNull()
            say(if (count == null) "זה לא קובץ של תשובה נדירה" else "נוספו $count סימונים וניסוחים")
        }
    }
    val names = remember(engine) { engine?.parser?.categories?.associate { it.key to it.name }.orEmpty() }

    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("למידה", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("סמנו מה התקבל ואיזו חגורה הופיעה. תשובות שנדחו לא יוצעו שוב, והדירוג מתקן את עצמו.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ export.launch("rare-answers.json") }, enabled = learning.marks.isNotEmpty() || phrases.isNotEmpty()) { Text("ייצוא") }
                    OutlinedButton({ import.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("ייבוא") }
                    if (learning.marks.isNotEmpty()) TextButton({ confirmClear = true }) { Text("מחיקת הכול") }
                }
            }
        }
        item {
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("שאלות שלא הובנו (${unclear.size})", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (unclear.isEmpty()) "כשהאפליקציה לא תבין שאלה, היא תופיע כאן." else
                            "הרשימה נשמרת רק בטלפון. העתיקו אותה ושלחו כדי שהשאלות האלה יתווספו.",
                    )
                    if (unclear.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({
                                c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("questions", UnclearStore.asText(unclear)))
                                say("כל השאלות הועתקו")
                            }) { Text("העתקת כולן") }
                            TextButton({ App.unclear.clear() }) { Text("ניקוי הרשימה") }
                        }
                    }
                }
            }
        }
        items(unclear.reversed()) { u ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(u.question, fontWeight = FontWeight.Bold)
                    val detail = listOfNotNull(
                        if (u.missing) "הקטגוריה חסרה במאגר" else u.unknown.takeIf { it.isNotEmpty() }?.let { "לא הובן: $it" }, u.picked?.let { "בחרת: $it" },
                    ).joinToString(" · ")
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ App.unclear.remove(u) }) { Text("מחיקה") }
            }
        }
        if (phrases.isNotEmpty()) {
            item { Text("ניסוחים שלימדתם (${phrases.size})", style = MaterialTheme.typography.titleLarge) }
            items(phrases.entries.toList().reversed()) { (phrase, key) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(phrase, fontWeight = FontWeight.Bold)
                        Text(names[key] ?: key, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({ App.learning.forget(phrase) }) { Text("מחיקה") }
                }
            }
        }
        if (played.isNotEmpty()) {
            item { Text("מהמשחק הנוכחי", style = MaterialTheme.typography.titleLarge) }
            items(played.reversed()) { p ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(p.title, style = MaterialTheme.typography.bodySmall)
                        Text(p.answer.name, fontWeight = FontWeight.Bold)
                        if (p.mark?.accepted == false) Text("נדחתה") else {
                            Text("התקבלה? בחרו את החגורה שהופיעה:", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                BeltPicker(p.mark?.belt) { App.session.markPlayed(p, true, it) }
                            }
                            if (p.mark == null) OutlinedButton({ App.session.markPlayed(p, false, null) }) { Text("✗ נדחתה") }
                        }
                    }
                }
            }
        }
        item {
            Text(if (learning.marks.isEmpty()) "עוד אין סימונים" else "כל הסימונים (${learning.marks.size})", style = MaterialTheme.typography.titleLarge)
        }
        items(learning.marks.reversed()) { m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.answer, fontWeight = FontWeight.Bold)
                    Text(
                        (names[m.category] ?: m.category) + " · " +
                            if (!m.accepted) "נדחתה" else "התקבלה" + (m.belt?.let { ", חגורה ${belts[it - 1].name}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton({ App.learning.remove(m) }) { Text("מחיקה") }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false }, title = { Text("למחוק את כל הסימונים?") },
            text = { Text("כדאי לייצא קודם לקובץ. אי אפשר לשחזר אחרי המחיקה.") },
            confirmButton = { Button({ App.learning.clear(); confirmClear = false }) { Text("מחיקה") } },
            dismissButton = { TextButton({ confirmClear = false }) { Text("ביטול") } },
        )
    }
}
