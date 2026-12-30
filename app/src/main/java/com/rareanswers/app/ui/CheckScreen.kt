package com.rareanswers.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.rareanswers.app.App
import com.rareanswers.app.data.ImageCheck
import com.rareanswers.app.data.Report
import com.rareanswers.app.data.Setup
import com.rareanswers.app.live.LiveHub
import com.rareanswers.app.live.bubbleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows what the app really sees and does, so that a problem on the phone can be found. */
@Composable
fun CheckScreen() {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++; copied = false }
    val connected by LiveHub.serviceConnected.collectAsState()
    val reading by LiveHub.reading.collectAsState()
    val panel by App.session.state.collectAsState()
    val database by App.database.collectAsState()
    val engine by App.engine.collectAsState()
    val traces by LiveHub.traces.collectAsState()
    val model by App.model.collectAsState()
    val imageCheck by LiveHub.imageCheck.collectAsState()
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            LiveHub.imageCheck.value = "קורא את התמונה..."
            LiveHub.imageCheck.value = withContext(Dispatchers.Default) {
                runCatching { ImageCheck.run(c, uri) }.getOrElse { "הבדיקה נכשלה: ${it.javaClass.simpleName}" }
            }
        }
    }
    val report by produceState("אוסף נתונים...", tick, connected, database, traces, imageCheck) {
        value = withContext(Dispatchers.Default) { Report.build(c) }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("בדיקה", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val counts = engine?.let { "${it.parser.categories.size} קטגוריות, ${"%,d".format(it.itemCount)} תשובות" }
                Check("מאגר התשובות", database == true, counts ?: if (database == false) "לא נפתח" else "נטען...")
                Check("מודל ההבנה", model == true, if (model == false) "לא נטען, ההבנה חלקית" else if (model == null) "נטען..." else null)
                Check("שירות הנגישות", connected, if (connected) "מחובר" else if (Setup.accessibilityOn(c)) "מופעל אבל לא מחובר" else "כבוי")
                Check("הצגה מעל אפליקציות", Setup.canOverlay(c), null)
                Check("ללא הגבלת סוללה", Setup.batteryFree(c), null)
                val last = traces.firstOrNull()
                Check("דף אחרון שנקרא", last != null, last?.let { "${it.page.size} קטעי טקסט" } ?: "עוד לא נקרא דף")
                Check("שאלה אחרונה", last?.question != null, last?.question ?: "לא נמצאה")
                Text("מצב הבועה: ${bubbleState(reading, panel, database).text}")
            }
        }
        Text(
            "איך בודקים: הפעילו את הבועה, פתחו שאלה במשחק, חזרו לכאן ולחצו \"העתק דוח\". " +
                "הדוח כולל את הטקסט שהופיע בדף, והוא נשאר בטלפון עד שתדביקו אותו במקום אחר.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(
            {
                c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("report", report))
                copied = true
            },
            Modifier.fillMaxWidth(),
        ) { Text(if (copied) "הדוח הועתק" else "העתק דוח") }
        OutlinedButton(
            { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth(),
        ) { Text("בדיקה על צילום מסך") }
        Text("בחרו צילום מסך של שאלה מהמשחק, והאפליקציה תראה מה היא קוראת ומה היא עונה.", style = MaterialTheme.typography.bodyMedium)
        imageCheck?.let { Card(Modifier.fillMaxWidth()) { SelectionContainer { Text(it, Modifier.padding(12.dp)) } } }
        Card(Modifier.fillMaxWidth()) {
            SelectionContainer { Text(report, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun Check(name: String, ok: Boolean, detail: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (ok) "✓" else "✗", color = if (ok) Color(0xFF2E7D32) else Color(0xFFC62828), fontWeight = FontWeight.Bold)
        Text(if (detail == null) name else "$name: $detail")
    }
}
