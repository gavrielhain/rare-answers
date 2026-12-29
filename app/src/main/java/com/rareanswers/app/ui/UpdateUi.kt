package com.rareanswers.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.rareanswers.app.BuildConfig
import com.rareanswers.app.data.Updater
import com.rareanswers.app.live.LiveHub

const val MAKE_PUBLIC =
    "המאגר ב-GitHub פרטי, ולכן האפליקציה לא רואה את העדכונים. כדי לפתוח אותו:\n" +
        "1. פתחו בדפדפן, מחוברים ל-GitHub: github.com/gavrielhain/rare-answers/settings\n" +
        "2. גללו עד סוף הדף, אל Danger Zone\n" +
        "3. לחצו Change visibility ‹ Change to public ואשרו"

/** The update conversation: what's new, permission, download and problems. Hidden during a match. */
@Composable
fun UpdateDialog() {
    val c = LocalContext.current
    val state by Updater.state.collectAsState()
    val match by LiveHub.bubbleOn.collectAsState()
    if (match) return

    // Back from the settings with the permission given: go on without another tap.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val s = Updater.state.value
        if (s is Updater.State.NeedsPermission && c.packageManager.canRequestPackageInstalls()) Updater.install(c, s.release)
    }

    when (val s = state) {
        is Updater.State.Available -> Ask(
            "יש גרסה חדשה: 1.0.${s.release.version}",
            "מותקנת אצלכם גרסה ${BuildConfig.VERSION_NAME}.\n\n" + s.release.notes.ifEmpty { "תיקונים ושיפורים." },
            "עדכן עכשיו", { Updater.install(c, s.release) }, "אחר כך",
        )
        is Updater.State.NeedsPermission -> Ask(
            "צריך אישור להתקנה",
            "במסך שייפתח הפעילו את \"אפשר ממקור זה\" ליד תשובה נדירה, וחזרו לכאן. ההורדה תתחיל לבד.\n\n" +
                "אם המתג אפור, כבו קודם: הגדרות ‹ אבטחה ופרטיות ‹ חוסם אוטומטי.",
            "פתיחת ההגדרה", { Updater.openInstallPermission(c) }, "אחר כך",
        )
        is Updater.State.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("מוריד את גרסה 1.0.${s.release.version}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator({ s.percent / 100f }, Modifier.fillMaxWidth())
                    Text("${s.percent}%")
                }
            },
            confirmButton = { TextButton(Updater::dismiss) { Text("ביטול") } },
        )
        is Updater.State.Installing -> AlertDialog(
            onDismissRequest = Updater::dismiss,
            title = { Text("מתקין...") },
            text = { Text("אשרו את ההתקנה בחלון של אנדרואיד. האפליקציה תיסגר, ואפשר לפתוח אותה שוב מיד.") },
            confirmButton = { TextButton(Updater::dismiss) { Text("סגירה") } },
        )
        is Updater.State.Failed -> Ask(
            "העדכון לא הושלם", s.message,
            if (s.release != null) "ניסיון נוסף" else "בדיקה נוספת",
            { if (s.release != null) Updater.install(c, s.release) else Updater.check(silent = false) }, "סגירה",
        )
        Updater.State.NoAccess -> Ask("אי אפשר לבדוק עדכונים", MAKE_PUBLIC, "דף ההורדה", { Updater.openPage(c) }, "סגירה")
        Updater.State.Idle, Updater.State.Checking, Updater.State.UpToDate -> Unit
    }
}

@Composable
private fun Ask(title: String, text: String, yes: String, onYes: () -> Unit, no: String) = AlertDialog(
    onDismissRequest = Updater::dismiss,
    title = { Text(title, fontWeight = FontWeight.Bold) },
    text = { Text(text, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) },
    confirmButton = { Button(onYes) { Text(yes) } },
    dismissButton = { TextButton(Updater::dismiss) { Text(no) } },
)
