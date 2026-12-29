package com.rareanswers.app.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import com.rareanswers.app.App
import com.rareanswers.app.BuildConfig
import com.rareanswers.app.live.LiveHub
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Installs new versions from the "latest" release of this app's own repository. Never works while the bubble is on. */
object Updater {
    private const val REPO = "gavrielhain/rare-answers"
    const val PAGE = "https://github.com/$REPO/releases/latest"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State

        /** The system does not let this app install packages yet. */
        data class NeedsPermission(val release: Release) : State
        data class Installing(val release: Release) : State

        /** GitHub hides the repository: it is private and no access token was entered. */
        data object NoAccess : State
        data class Failed(val message: String, val release: Release? = null) : State
    }

    val state = MutableStateFlow<State>(State.Idle)

    /** Shown on the home screen, because the check at start stays silent. */
    val repoHidden = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private fun open(url: String, accept: String, token: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "RareAnswersApp")
            if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
        }

    /** @param silent the check at app start: only a new version is worth telling about. */
    fun check(silent: Boolean) {
        if (LiveHub.bubbleOn.value || job?.isActive == true) return
        job = scope.launch {
            if (!silent) state.value = State.Checking
            val found = withContext(Dispatchers.IO) {
                runCatching(::ask).getOrElse { if (it is IOException) State.Failed("אין חיבור לאינטרנט") else State.Failed("הבדיקה נכשלה") }
            }
            if (found is State.NoAccess) repoHidden.value = true
            if (found is State.Available || found is State.UpToDate) repoHidden.value = false
            state.value = when {
                LiveHub.bubbleOn.value -> State.Idle
                silent && found !is State.Available -> State.Idle
                else -> found
            }
        }
    }

    private fun ask(): State {
        val c = open("https://api.github.com/repos/$REPO/releases/tags/latest", "application/vnd.github+json", App.prefs.githubToken)
        return when (val code = c.responseCode) {
            200 -> {
                val r = Release.parse(c.inputStream.use { it.reader().readText() })
                when {
                    r == null -> State.Failed("גרסה חדשה מתפרסמת ברגע זה. נסו שוב בעוד כמה דקות.")
                    r.version > BuildConfig.VERSION_CODE -> State.Available(r)
                    else -> State.UpToDate
                }
            }
            401, 404 -> State.NoAccess
            403, 429 -> State.Failed("GitHub מגביל כרגע את מספר הבדיקות. נסו שוב בעוד שעה.")
            else -> State.Failed("שגיאה $code מ-GitHub")
        }
    }

    fun dismiss() {
        if (state.value !is State.Installing) job?.cancel()
        state.value = State.Idle
    }

    fun install(context: Context, release: Release) {
        val app = context.applicationContext
        if (LiveHub.bubbleOn.value || job?.isActive == true) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            state.value = State.NeedsPermission(release)
            return
        }
        job = scope.launch {
            state.value = State.Downloading(release, 0)
            val problem = withContext(Dispatchers.IO) {
                try {
                    val file = File(app.cacheDir, "update.apk")
                    if (!ready(app, file, release)) download(file, release) { ensureActive() }
                    when {
                        !ready(app, file, release) -> "הקובץ שהורד לא תקין. נסו שוב."
                        LiveHub.bubbleOn.value -> "העדכון נעצר כי הבועה פעילה"
                        else -> {
                            state.value = State.Installing(release)
                            commit(app, file)
                            null
                        }
                    }
                } catch (_: IOException) {
                    "ההורדה נכשלה. בדקו את החיבור ונסו שוב."
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    CrashLog.note(app, "update", e)
                    "ההתקנה לא התחילה. אפשר להוריד ידנית מדף ההורדה."
                }
            }
            if (problem != null) state.value = State.Failed(problem, release)
        }
    }

    /** True when the whole file is here and really is the promised version of this app. */
    private fun ready(app: Context, file: File, release: Release): Boolean {
        if (!file.exists() || (release.size > 0 && file.length() != release.size)) return false
        val info = app.packageManager.getPackageArchiveInfo(file.path, 0) ?: return false
        return info.packageName == app.packageName && info.longVersionCode == release.version.toLong()
    }

    private fun download(file: File, release: Release, check: () -> Unit) {
        val token = App.prefs.githubToken
        val c = if (token.isEmpty() && release.publicUrl.isNotEmpty()) {
            open(release.publicUrl, "*/*", "")
        } else {
            val first = open(release.apiUrl, "application/octet-stream", token).apply { instanceFollowRedirects = false }
            // The storage server refuses a request that also carries the GitHub token.
            if (first.responseCode in 300..399) open(first.getHeaderField("Location"), "*/*", "") else first
        }
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        val size = c.contentLengthLong.takeIf { it > 0 } ?: release.size
        c.inputStream.use { from ->
            file.outputStream().use { to ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                while (true) {
                    check()
                    val n = from.read(buf)
                    if (n < 0) break
                    to.write(buf, 0, n)
                    done += n
                    if (size > 0) state.value = State.Downloading(release, (done * 100 / size).toInt().coerceAtMost(100))
                }
            }
        }
    }

    private fun commit(app: Context, file: File) {
        val installer = app.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        params.setSize(file.length())
        installer.openSession(installer.createSession(params)).use { s ->
            s.openWrite("app", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val intent = Intent(app, InstallReceiver::class.java)
            s.commit(PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
    }

    /** Called by [InstallReceiver]. */
    fun installResult(status: Int) {
        val release = (state.value as? State.Installing)?.release
        state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> State.UpToDate
            PackageInstaller.STATUS_FAILURE_ABORTED -> release?.let(State::Available) ?: State.Idle
            PackageInstaller.STATUS_FAILURE_BLOCKED -> State.Failed(BLOCKED, release)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                State.Failed("הגרסה המותקנת נחתמה במפתח אחר. הסירו את האפליקציה והתקינו מדף ההורדה.", release)
            PackageInstaller.STATUS_FAILURE_STORAGE -> State.Failed("אין מספיק מקום פנוי בטלפון.", release)
            else -> State.Failed(BLOCKED, release)
        }
    }

    fun openInstallPermission(context: Context) = Setup.open(
        context, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
    )

    fun openPage(context: Context) = Setup.open(context, Intent(Intent.ACTION_VIEW, Uri.parse(PAGE)))

    private const val BLOCKED = "ההתקנה נחסמה. בסמסונג: הגדרות ‹ אבטחה ופרטיות ‹ חוסם אוטומטי ‹ כיבוי, ואז נסו שוב."
}

/** Shows the system's install confirmation and reports the result. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Updater.installResult(PackageInstaller.STATUS_FAILURE_ABORTED) }
        } else {
            Updater.installResult(status)
        }
    }
}
