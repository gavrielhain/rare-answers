package com.rareanswers.app.data

import android.content.Context
import android.os.Build
import com.rareanswers.app.App
import com.rareanswers.app.BuildConfig
import com.rareanswers.app.core.Box
import com.rareanswers.app.live.LiveHub
import com.rareanswers.app.live.LiveService
import com.rareanswers.app.live.Trace
import com.rareanswers.app.live.bubbleState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The text behind "העתק דוח". Built only when the user asks; it leaves the phone only if the user pastes it somewhere. */
object Report {
    fun build(c: Context): String = buildString {
        val p = App.prefs
        line("דוח תשובה נדירה", BuildConfig.VERSION_NAME)
        line("טלפון", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
        val m = c.resources.displayMetrics
        line("מסך", "${m.widthPixels}x${m.heightPixels} density=${m.density} font=${c.resources.configuration.fontScale}")
        section("הרשאות ושירותים")
        line("שירות נגישות מופעל", Setup.accessibilityOn(c))
        line("שירות מחובר", LiveHub.serviceConnected.value)
        line("הצגה מעל אפליקציות", Setup.canOverlay(c))
        line("ללא הגבלת סוללה", Setup.batteryFree(c))
        line("התקנת עדכונים", c.packageManager.canRequestPackageInstalls())
        line("בועה", if (LiveHub.bubbleOn.value) "פעילה" else "כבויה")
        LiveHub.problem.value?.let { line("תקלה", it) }
        line("אירועים מבוקשים", LiveService.info)
        section("דפדפן")
        val pkg = p.browser.value
        line("נבחר", pkg?.let { "$it ${version(c, it)}" } ?: "לא נבחר")
        line("אתר", p.site.value.ifEmpty { "כל אתר" })
        line("אזור מסומן", p.region.value?.let { "${text(it)} (אלפיות)" } ?: "אין")
        section("מאגר התשובות")
        line("מצב", when (App.database.value) { true -> "פתוח"; false -> "לא נפתח"; null -> "נטען" })
        App.engine.value?.let { line("תוכן", "${it.parser.categories.size} קטגוריות, ${it.itemCount} תשובות, גרסה ${it.dataVersion}") }
        section("עכשיו")
        val st = App.session.state.value
        line("מצב הבועה", bubbleState(LiveHub.reading.value, st, App.database.value).text)
        understanding(st.question)
        LiveHub.traces.value.forEachIndexed { i, t -> trace(i + 1, t) }
        if (LiveHub.traces.value.isEmpty()) section("עוד לא נקרא דף. הפעילו את הבועה, פתחו את המשחק וחזרו לכאן.")
        LiveHub.imageCheck.value?.let {
            section("בדיקה על צילום מסך")
            append(it).append('\n')
        }
        section("סיבות סגירה אחרונות")
        CrashLog.exits(c).forEach { append(it).append('\n') }
        section("קריסות אחרונות")
        CrashLog.recent(c).forEach { append(it).append('\n') }
    }

    private fun StringBuilder.line(name: String, value: Any?) {
        val v = when (value) { true -> "כן"; false -> "לא"; else -> value }
        append(name).append(": ").append(v).append('\n')
    }

    private fun StringBuilder.section(name: String) {
        append("\n== ").append(name).append(" ==\n")
    }

    private fun StringBuilder.understanding(question: String?) {
        val e = App.engine.value ?: return
        val q = question ?: return
        val start = System.nanoTime()
        val set = e.ask(q)
        val ms = (System.nanoTime() - start) / 1_000_000
        val u = set.understanding
        line("שאלה", q)
        line("קטגוריה", u.category?.let { "${it.name} (${it.key})" } ?: u.base?.text ?: "לא זוהתה")
        line("מסננים", u.filters.joinToString { it.label }.ifEmpty { "אין" })
        if (u.unknown.isNotEmpty()) line("לא הובן", u.unknown.joinToString(" "))
        line("תשובות מתאימות", "${set.all.size}, $ms אלפיות שנייה")
    }

    private fun StringBuilder.trace(n: Int, t: Trace) {
        section("קריאה $n, ${SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(t.at))}")
        line("כתובת", t.address ?: "לא ידועה")
        line("מקור", t.source ?: "לא נמצאה שאלה")
        if (t.raw != t.question) line("לפני תיקון", t.raw)
        understanding(t.question)
        line("זמנים", "טקסט הדף ${t.pageMillis}, תמונה ${t.ocrMillis} אלפיות שנייה")
        t.screen?.let { line("מסך", text(it)) }
        line("אזור", t.region?.let(::text) ?: "אין")
        line("מקלדת", t.keyboardTop ?: "סגורה")
        t.ocrProblem?.let { line("צילום מסך", it) }
        append("חלונות:\n")
        t.windows.forEach { append("  ").append(it).append('\n') }
        append("טקסט הדף (נגישות), ${t.page.size} קטעים:\n")
        t.page.take(MAX_TEXTS).forEach {
            append("  ").append(if (it.editable) "[תיבת טקסט]" else it.text.take(120))
            append(" ").append(text(it.box)).append(if (it.clickable) " לחיץ" else "").append(if (it.heading) " כותרת" else "").append('\n')
        }
        t.ocr.forEach {
            append("טקסט מתמונה, ${it.name} ${text(it.area)} ביטחון ${it.confidence}, ${it.millis} אלפיות:\n")
            it.text.lines().forEach { l -> append("  ").append(l.take(120)).append('\n') }
        }
    }

    private fun text(b: Box) = "[${b.left},${b.top},${b.right},${b.bottom}]"

    private fun version(c: Context, pkg: String) = runCatching { c.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull() ?: "לא מותקן"

    private const val MAX_TEXTS = 80
}
