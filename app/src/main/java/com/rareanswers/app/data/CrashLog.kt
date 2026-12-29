package com.rareanswers.app.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.rareanswers.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Remembers the last crashes on the phone, for the report. Never holds text that was read from the screen. */
object CrashLog {
    private const val KEEP = 5

    fun install(context: Context) {
        val app = context.applicationContext
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { note(app, "crash", e) }
            system?.uncaughtException(thread, e)
        }
    }

    private fun dir(c: Context) = File(c.noBackupFilesDir, "crashes").apply { mkdirs() }

    private fun time(ms: Long) = SimpleDateFormat("dd/MM HH:mm:ss", Locale.ROOT).format(Date(ms))

    @Synchronized
    fun note(c: Context, where: String, e: Throwable) {
        val text = buildString {
            append(time(System.currentTimeMillis())).append(" v").append(BuildConfig.VERSION_CODE).append(' ').append(where).append('\n')
            var t: Throwable? = e
            var depth = 0
            while (t != null && depth++ < 4) {
                // Messages could quote what was on the screen, so Hebrew is taken out.
                append(t.javaClass.name).append(": ").append(t.message.orEmpty().replace(Regex("[\\u0590-\\u05FF]+"), "*").take(200)).append('\n')
                t.stackTrace.take(12).forEach { append("  ").append(it).append('\n') }
                t = t.cause
            }
        }
        val d = dir(c)
        File(d, "${System.currentTimeMillis()}.txt").writeText(text)
        d.listFiles()?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
    }

    fun recent(c: Context): List<String> =
        dir(c).listFiles()?.sortedByDescending { it.name }?.mapNotNull { runCatching { it.readText() }.getOrNull() }.orEmpty()

    fun clear(c: Context) {
        dir(c).listFiles()?.forEach { it.delete() }
    }

    /** Why the system ended this app lately: tells a crash from Samsung's battery manager. */
    fun exits(c: Context): List<String> = runCatching {
        c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 6).map {
            "${time(it.timestamp)} ${reason(it.reason)}${it.description?.let { d -> " ($d)" }.orEmpty().take(120)}"
        }
    }.getOrDefault(emptyList())

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCES"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_SIGNALED -> "KILLED_BY_SIGNAL"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_OTHER -> "KILLED_BY_SYSTEM"
        else -> "REASON_$r"
    }
}
