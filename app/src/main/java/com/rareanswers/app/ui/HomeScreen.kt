package com.rareanswers.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.rareanswers.app.App
import com.rareanswers.app.data.Setup
import com.rareanswers.app.data.Updater
import com.rareanswers.app.live.LiveHub

@Composable
fun HomeScreen() {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val accessibility = remember(tick) { Setup.accessibilityOn(c) }
    val overlay = remember(tick) { Setup.canOverlay(c) }
    val battery = remember(tick) { Setup.batteryFree(c) }
    val browsers = remember(tick) { Setup.browsers(c) }
    val browser by App.prefs.browser.collectAsState()
    val site by App.prefs.site.collectAsState()
    val connected by LiveHub.serviceConnected.collectAsState()
    val on by LiveHub.bubbleOn.collectAsState()
    val problem by LiveHub.problem.collectAsState()
    val ready = accessibility && overlay && browser != null

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("תשובה נדירה", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        on -> "הבועה פעילה"
                        ready -> "הכול מוכן למשחק"
                        else -> "השלימו את השלבים המסומנים למטה"
                    },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
                problem?.let { Text(it, color = Color(0xFFC62828), fontWeight = FontWeight.Bold) }
                if (ready && !connected) {
                    Text("שירות הנגישות מופעל אבל לא מחובר. כבו והדליקו אותו מחדש בהגדרות הנגישות.")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (on) {
                        Button({ LiveHub.bubbleOn.value = false }) { Text("כיבוי הבועה") }
                    } else {
                        Button({ LiveHub.bubbleOn.value = true }, enabled = ready && connected) { Text("הפעלת הבועה") }
                    }
                    OutlinedButton({ Setup.openSite(c, browser, site) }, enabled = browser != null && site.isNotEmpty()) {
                        Text("פתיחת המשחק")
                    }
                }
            }
        }

        val hidden by Updater.repoHidden.collectAsState()
        if (hidden) {
            Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("העדכון האוטומטי לא פועל", fontWeight = FontWeight.Bold)
                    Text(MAKE_PUBLIC, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        Step(
            1, "שירות נגישות: קריאת השאלה", accessibility,
            "הגדרות ‹ נגישות ‹ אפליקציות מותקנות ‹ תשובה נדירה ‹ הפעלה.\n\n" +
                "אם מופיעה ההודעה \"הגדרה מוגבלת\": סגרו אותה, לחצו כאן על \"פרטי האפליקציה\", " +
                "בחרו בתפריט שלוש הנקודות למעלה \"אישור הגדרות מוגבלות\", אשרו עם הקוד או טביעת האצבע, וחזרו להפעיל. " +
                "האפשרות מופיעה בתפריט רק אחרי שניסיתם פעם אחת ונחסמתם.",
        ) {
            Button({ Setup.openAccessibility(c) }) { Text("הגדרות נגישות") }
            OutlinedButton({ Setup.openAppInfo(c) }) { Text("פרטי האפליקציה") }
        }
        Step(
            2, "הצגה מעל אפליקציות אחרות: הבועה", overlay,
            "במסך שנפתח הפעילו את המתג ליד \"תשובה נדירה\". אם המתג אפור, אשרו קודם הגדרות מוגבלות כמו בשלב 1.",
        ) { Button({ Setup.openOverlay(c) }) { Text("פתיחת ההרשאה") } }
        Step(
            3, "סוללה: שסמסונג לא תכבה את הבועה", battery,
            "אשרו את ההודעה שתופיע. בנוסף, בסמסונג: הגדרות ‹ סוללה ‹ מגבלות שימוש ברקע ‹ " +
                "אפליקציות שלעולם לא יועברו למצב שינה ‹ הוספת \"תשובה נדירה\".",
        ) { Button({ Setup.askBattery(c) }) { Text("אישור") } }

        Step(4, "באיזה דפדפן אתם משחקים?", browser != null, null) {
            Column {
                browsers.forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().clickable { App.prefs.setBrowser(b.pkg) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(browser == b.pkg, { App.prefs.setBrowser(b.pkg) })
                        Text(b.label)
                    }
                }
            }
        }
    }
}

@Composable
private fun Step(number: Int, title: String, done: Boolean, help: String?, actions: @Composable () -> Unit) {
    var show by remember(done) { mutableStateOf(!done) }
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { show = !show }, verticalAlignment = Alignment.CenterVertically) {
                Text("$number. $title", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(
                    if (done) "✓ מוכן" else "נדרש", fontWeight = FontWeight.Bold,
                    color = if (done) Color(0xFF2E7D32) else Color(0xFFC62828),
                )
            }
            if (show) {
                if (help != null) Text(help, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
            }
        }
    }
}
