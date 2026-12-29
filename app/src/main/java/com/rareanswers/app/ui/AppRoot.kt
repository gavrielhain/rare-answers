package com.rareanswers.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.rareanswers.app.App

@Composable
fun AppRoot() {
    var agreed by remember { mutableStateOf(App.prefs.agreed) }
    Scaffold { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) { HomeScreen() }
    }
    if (!agreed) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("לפני שמתחילים") },
            text = {
                Text(
                    "הכלי מיועד רק למשחקים שבהם שני השחקנים הסכימו מראש להשתמש בכלי עזר.\n\n" +
                        "האפליקציה קוראת רק את מה שמוצג על המסך שלכם, רק כשהבועה פעילה ורק בדפדפן שתבחרו. " +
                        "היא לא שומרת ולא שולחת את תוכן המסך, ולא מקלידה במקומכם.",
                )
            },
            confirmButton = {
                Button({ App.prefs.agreed = true; agreed = true }) { Text("הבנתי, שנינו הסכמנו") }
            },
        )
    }
}
