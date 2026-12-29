package com.rareanswers.app.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import com.rareanswers.app.App
import com.rareanswers.app.BuildConfig
import com.rareanswers.app.live.LiveHub
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Installs new versions from the "latest" release of this app's own repository. */
object Updater {
    private const val REPO = "gavrielhain/rare-answers"
    const val PAGE = "https://github.com/$REPO/releases/latest"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val version: Int, val url: String) : State
        data class Downloading(val percent: Int) : State
        data object Installing : State
        /** The repository is private and no access token was entered. */
        data object NoAccess : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Idle)

    private fun open(url: String, accept: String, token: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "RareAnswersApp")
            if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
        }

    suspend fun check() = withContext(Dispatchers.IO) {
        if (LiveHub.bubbleOn.value) return@withContext // Never during a match.
        state.value = State.Checking
        state.value = try {
            val c = open("https://api.github.com/repos/$REPO/releases/tags/latest", "application/vnd.github+json", App.prefs.githubToken)
            when (c.responseCode) {
                200 -> {
                    val json = JSONObject(c.inputStream.use { it.reader().readText() })
                    val version = Regex("versionCode=(\\d+)").find(json.getString("body"))?.groupValues?.get(1)?.toInt() ?: 0
                    val assets = json.getJSONArray("assets")
                    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") }
                    if (version > BuildConfig.VERSION_CODE && apk != null) State.Available(version, apk.getString("url")) else State.UpToDate
                }
                401, 403, 404 -> State.NoAccess
                else -> State.Failed("שגיאה ${c.responseCode} מ-GitHub")
            }
        } catch (_: IOException) {
            State.Failed("אין חיבור לאינטרנט")
        }
    }

    suspend fun install(context: Context, update: State.Available) = withContext(Dispatchers.IO) {
        if (LiveHub.bubbleOn.value) return@withContext
        try {
            state.value = State.Downloading(0)
            val file = File(context.cacheDir, "update.apk")
            val first = open(update.url, "application/octet-stream", App.prefs.githubToken).apply { instanceFollowRedirects = false }
            // The storage server refuses a request that also carries the GitHub token.
            val c = if (first.responseCode in 300..399) open(first.getHeaderField("Location"), "*/*", "") else first
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val size = c.contentLengthLong
            c.inputStream.use { from ->
                file.outputStream().use { to ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        val n = from.read(buf)
                        if (n < 0) break
                        to.write(buf, 0, n)
                        done += n
                        if (size > 0) state.value = State.Downloading((done * 100 / size).toInt())
                    }
                }
            }
            if (LiveHub.bubbleOn.value) { state.value = update; return@withContext }
            state.value = State.Installing
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            installer.openSession(installer.createSession(params)).use { s ->
                s.openWrite("app", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val intent = Intent(context, InstallReceiver::class.java)
                s.commit(PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
            }
            file.delete()
        } catch (e: IOException) {
            state.value = State.Failed("ההורדה נכשלה, נסו שוב")
        }
    }

    fun openPage(context: Context) =
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Shows the system's install confirmation and reports the result. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.state.value = Updater.State.UpToDate
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.state.value = Updater.State.Idle
            else -> Updater.state.value = Updater.State.Failed("ההתקנה נכשלה")
        }
    }
}
