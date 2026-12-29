package com.rareanswers.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.rareanswers.app.App
import com.rareanswers.app.BuildConfig
import com.rareanswers.app.data.Updater
import com.rareanswers.app.live.LiveHub
import com.rareanswers.app.live.RaritySelector
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val rarity by App.prefs.rarity.collectAsState()
    val online by App.prefs.online.collectAsState()
    val region by App.prefs.region.collectAsState()
    val update by Updater.state.collectAsState()
    val bubble by LiveHub.bubbleOn.collectAsState()
    var site by remember { mutableStateOf(App.prefs.site.value) }
    var token by remember { mutableStateOf(App.prefs.githubToken) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("הגדרות", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Section("רמת הנדירות") {
            RaritySelector(rarity) { App.prefs.setRarity(it) }
            Text("${belts[rarity - 1].name}: ${belts[rarity - 1].rarity}")
        }
        Section("אתר המשחק") {
            Text("הבועה קוראת רק דפים מהאתר הזה. שדה ריק: כל אתר בדפדפן שבחרתם.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(site, { site = it; App.prefs.setSite(it) }, Modifier.fillMaxWidth(), singleLine = true)
        }
        Section("אזור השאלה") {
            Text(
                if (region == null) "לא סומן אזור; השאלה מזוהה בכל הדף. אפשר לסמן מתוך הבועה: עוד ‹ סימון אזור השאלה."
                else "סומן אזור, והשאלה נקראת רק ממנו.",
            )
            if (region != null) OutlinedButton({ App.prefs.setRegion(null) }) { Text("ביטול האזור") }
        }
        Section("חיפוש באינטרנט") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "כשאין תשובה במאגר, לחפש בוויקינתונים (עד 4 שניות). נשלח רק שם הנושא, למשל \"מגדלור\".",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                )
                Switch(online, { App.prefs.setOnline(it) })
            }
        }
        Section("עדכון האפליקציה") {
            Text("גרסה ${BuildConfig.VERSION_NAME}")
            when (val u = update) {
                Updater.State.Checking -> Text("בודק...")
                Updater.State.UpToDate -> Text("זו הגרסה האחרונה")
                is Updater.State.Available -> Text("יש גרסה חדשה: 1.0.${u.version}", fontWeight = FontWeight.Bold)
                is Updater.State.Downloading -> Text("מוריד... ${u.percent}%")
                Updater.State.Installing -> Text("מתקין...")
                Updater.State.NoAccess -> Text(
                    "המאגר ב-GitHub פרטי, ולכן האפליקציה לא יכולה לבדוק לבד. פתחו את דף ההורדה בדפדפן שמחובר ל-GitHub, " +
                        "או הזינו למטה מפתח גישה לקריאה בלבד.",
                )
                is Updater.State.Failed -> Text(u.message)
                Updater.State.Idle -> Unit
            }
            if (bubble) Text("אי אפשר לעדכן בזמן משחק. כבו קודם את הבועה.")
            val u = update
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (u is Updater.State.Available) {
                    Button({ scope.launch { Updater.install(c.applicationContext, u) } }, enabled = !bubble) { Text("עדכון עכשיו") }
                } else {
                    Button({ scope.launch { Updater.check() } }, enabled = !bubble) { Text("בדיקת עדכון") }
                }
                OutlinedButton({ Updater.openPage(c) }) { Text("דף ההורדה") }
            }
            if (u is Updater.State.NoAccess || token.isNotEmpty()) {
                OutlinedTextField(
                    token, { token = it; App.prefs.githubToken = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("מפתח גישה ל-GitHub (לא חובה)") }, visualTransformation = PasswordVisualTransformation(),
                )
            }
        }
        Section("על הנתונים") {
            Text(
                "התשובות נבנו מוויקינתונים (CC0) ומוויקיפדיה העברית, והנדירות לפי מספר הצפיות בערכים ב-12 החודשים האחרונים. " +
                    "הכלי מיועד רק למשחקים ששני השחקנים הסכימו עליהם.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            content()
        }
    }
}
