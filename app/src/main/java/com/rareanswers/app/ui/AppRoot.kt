package com.rareanswers.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.rareanswers.app.App
import com.rareanswers.app.R

private val tabs = listOf(
    "ראשי" to R.drawable.ic_home, "תרגול" to R.drawable.ic_timer, "למידה" to R.drawable.ic_check, "בדיקה" to R.drawable.ic_search, "הגדרות" to R.drawable.ic_tune,
)

@Composable
fun AppRoot() {
    var agreed by remember { mutableStateOf(App.prefs.agreed) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i }, label = { Text(label) },
                        icon = { Icon(painterResource(icon), contentDescription = null) },
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                0 -> HomeScreen()
                1 -> PracticeScreen()
                2 -> LearningScreen()
                3 -> CheckScreen()
                else -> SettingsScreen()
            }
        }
    }
    if (agreed) UpdateDialog()
    if (!agreed) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("לפני שמתחילים") },
            text = {
                Text(
                    "הכלי מיועד רק למשחקים שבהם שני השחקנים הסכימו מראש להשתמש בכלי עזר.\n\n" +
                        "האפליקציה קוראת רק את מה שמוצג על המסך שלכם, רק כשהבועה פעילה ורק בדפדפן שתבחרו. " +
                        "היא לא שולחת את תוכן המסך ולא מקלידה במקומכם. " +
                        "רק הנוסח של שאלות שלא הובנו נשמר, בטלפון בלבד, כדי שתוכלו להעתיק אותן ולשלוח בעצמכם.",
                )
            },
            confirmButton = {
                Button({ App.prefs.agreed = true; agreed = true }) { Text("הבנתי, שנינו הסכמנו") }
            },
        )
    }
}
