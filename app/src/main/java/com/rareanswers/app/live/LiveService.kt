package com.rareanswers.app.live

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.rareanswers.app.App
import com.rareanswers.app.core.Box
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.QuestionDetector
import com.rareanswers.app.core.ScreenText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Watches the chosen browser while the bubble is on. When the bubble is off the service asks the
 * system for no events at all and reads nothing.
 */
class LiveService : AccessibilityService() {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private val reader = ScreenReader(this)
    private val ocr = OcrReader(this)
    private val detector = QuestionDetector { App.engine.value?.parser?.coverage(it) ?: 0f }
    private var overlay: OverlayController? = null
    private var loop: Job? = null
    private var loader: Job? = null

    @Volatile
    private var forced = false
    private var lastSeen = 0L
    private var lastQuestionAt = 0L
    private var lastOcrAt = 0L
    private var ocrQuestion: OcrHit? = null
    private var lastRead: String? = null

    private class OcrHit(val text: String, val box: Box)

    override fun onServiceConnected() {
        LiveHub.serviceConnected.value = true
        listen(null)
        // The system closed the app in the middle of a match: come back without being asked.
        val lost = System.currentTimeMillis() - App.prefs.bubbleOnAt
        if (App.prefs.bubbleOnAt > 0 && lost < COME_BACK_MS && Settings.canDrawOverlays(this)) LiveHub.bubbleOn.value = true
        main.launch {
            combine(LiveHub.bubbleOn, App.prefs.browser) { on, browser -> if (on) browser else null }
                .distinctUntilChanged()
                .collectLatest { browser ->
                    if (browser != null) start(browser) else {
                        App.prefs.bubbleOnAt = 0
                        stop()
                    }
                }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (loop != null) trigger.trySend(Unit)
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.screenChanged()
        reread()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        if (!LiveHub.serviceConnected.value) return
        if (LiveHub.bubbleOn.value) LiveHub.problem.value = "שירות הנגישות כבה באמצע, ולכן הבועה נסגרה. הדליקו אותו שוב בשלב 1."
        stop()
        main.cancel() // Before the bubble is marked off, so that the match can come back by itself.
        LiveHub.serviceConnected.value = false
        LiveHub.bubbleOn.value = false
    }

    /** Limits events to one browser; null turns events off. */
    private fun listen(browser: String?) {
        serviceInfo = (serviceInfo ?: return).apply {
            eventTypes = if (browser == null) 0 else {
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
            }
            packageNames = arrayOf(browser ?: packageName)
            flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            notificationTimeout = 50
        }
        info = serviceInfo?.let { "events=${it.eventTypes} flags=${it.flags} capabilities=${it.capabilities}" }.orEmpty()
    }

    private fun start(browser: String) {
        stop()
        listen(browser)
        LiveHub.reading.value = Reading()
        App.session.clear()
        LiveHub.traces.value = emptyList()
        val o = OverlayController(this, main, onReread = ::reread, onTurnOff = { LiveHub.bubbleOn.value = false }, onBroken = ::overlayLost)
        if (!o.show()) return overlayLost()
        overlay = o
        LiveHub.problem.value = null
        if (App.prefs.bubbleOnAt == 0L) App.prefs.bubbleOnAt = System.currentTimeMillis()
        lastSeen = 0
        lastQuestionAt = SystemClock.uptimeMillis()
        ocrQuestion = null
        // Queued behind the close() of the previous run, then loads aside so that page reading does not wait.
        loader = main.launch(worker) {
            withContext(Dispatchers.IO) { runCatching(ocr::prepare).onFailure { Log.w(TAG, "text recognition failed to load", it) } }
        }
        loop = main.launch(worker) {
            // Written only after a while: an app that crashes at once must not come back forever.
            var marked = System.currentTimeMillis()
            while (isActive) {
                val now = System.currentTimeMillis()
                if (now - marked > 20_000) {
                    marked = now
                    App.prefs.bubbleOnAt = now
                }
                if (!Settings.canDrawOverlays(this@LiveService)) withContext(Dispatchers.Main) { overlayLost() }
                val byEvent = withTimeoutOrNull(POLL_MS) { trigger.receive() } != null
                delay(30) // Lets a burst of page changes settle into one read.
                runCatching { readOnce(browser, fresh = !byEvent || forced) }
                    .onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        Log.w(TAG, "read failed", it)
                    }
                delay(MIN_GAP_MS)
            }
        }
    }

    /** The permission to draw over other apps is missing or was taken away. */
    private fun overlayLost() {
        if (!LiveHub.bubbleOn.value) return
        LiveHub.problem.value = "אין הרשאה להצגה מעל אפליקציות אחרות, ולכן הבועה נסגרה. אשרו אותה בשלב 2."
        Toast.makeText(this, "הבועה נסגרה: חסרה הרשאה להצגה מעל אפליקציות", Toast.LENGTH_LONG).show()
        LiveHub.bubbleOn.value = false
    }

    private fun stop() {
        loop?.cancel()
        loop = null
        loader?.cancel()
        loader = null
        overlay?.hide()
        overlay = null
        listen(null)
        LiveHub.reading.value = Reading()
        ocrQuestion = null
        CoroutineScope(worker).launch { ocr.close() } // Not in the main scope, which may be cancelled right now.
    }

    fun reread() {
        forced = true
        trigger.trySend(Unit)
    }

    private suspend fun readOnce(browser: String, fresh: Boolean) {
        val started = SystemClock.uptimeMillis()
        val force = forced
        forced = false
        val page = reader.read(browser, fresh)
        val keyboard = reader.keyboardTop()
        if (page == null) {
            // Roots may be missing for a moment during transitions; wait before hiding.
            if (started - lastSeen > 1500) publish(ReadStatus.OTHER_APP, null, emptyList(), keyboard, Source.PAGE_TEXT, 0)
            return
        }
        lastSeen = started
        val site = App.prefs.site.value
        if (site.isNotEmpty() && page.address != null && !page.address.contains(site, ignoreCase = true)) {
            publish(ReadStatus.OTHER_SITE, null, emptyList(), keyboard, Source.PAGE_TEXT, 0)
            return
        }
        val screen = overlay?.screenBox() ?: return
        val region = App.prefs.region.value?.toPixels(screen)
        val important = answerArea(page.texts, screen)

        val base = Trace(
            at = System.currentTimeMillis(), browser = browser, address = page.address, windows = page.windows, screen = screen,
            region = region, keyboardTop = keyboard, page = page.texts, pageMillis = SystemClock.uptimeMillis() - started,
        )
        val found = detector.detect(page.texts, screen, region)
        if (found != null) {
            LiveHub.trace(base.copy(question = found.text, raw = found.text, source = Source.PAGE_TEXT))
            lastQuestionAt = started
            ocrQuestion = null
            publish(
                ReadStatus.OK, found.text, important + found.box, keyboard, Source.PAGE_TEXT,
                SystemClock.uptimeMillis() - started,
            )
            return
        }

        // Not exposed as text: read the picture instead.
        val due = started - lastOcrAt >= OCR_GAP_MS && started - lastQuestionAt >= OCR_DELAY_MS
        if (force || due) {
            lastOcrAt = started
            val area = region ?: defaultArea(page.webBox ?: screen, keyboard)
            val result = ocr.read(page.windowId, area, force) {
                ocrQuestion = null
                publish(ReadStatus.READING, null, important, keyboard, Source.SCREENSHOT, 0)
            }
            when (val r = result) {
                is OcrReader.Result.Texts -> {
                    val hit = detector.detect(r.texts, screen, region)
                    ocrQuestion = hit?.let { OcrHit(it.text, it.box) }
                    val took = SystemClock.uptimeMillis() - started
                    LiveHub.trace(
                        base.copy(
                            question = hit?.text, raw = hit?.text, source = Source.SCREENSHOT, ocrMillis = took,
                            ocr = listOf(OcrRun("page", area, r.texts.joinToString("\n") { it.text }, 0, took)),
                        ),
                    )
                    ocr.watch(hit?.box)
                }
                OcrReader.Result.Blocked -> {
                    LiveHub.trace(base.copy(ocrProblem = "SECURE_WINDOW"))
                    publish(ReadStatus.SCREENSHOT_BLOCKED, null, important, keyboard, Source.SCREENSHOT, 0)
                    return
                }
                else -> Unit
            }
        }
        val hit = ocrQuestion
        if (hit != null) {
            publish(
                ReadStatus.OK, hit.text, important + hit.box, keyboard, Source.SCREENSHOT,
                SystemClock.uptimeMillis() - started,
            )
        } else if (started - lastQuestionAt >= 600) {
            publish(ReadStatus.NO_QUESTION, null, important, keyboard, Source.PAGE_TEXT, 0)
        }
    }

    /** The answer box together with the buttons right next to it. */
    private fun answerArea(texts: List<ScreenText>, screen: Box): List<Box> {
        val input = texts.firstOrNull { it.editable }?.box ?: return emptyList()
        val near = texts.filter {
            it.clickable && it.box.height < screen.height / 8 &&
                it.box.top < input.bottom + input.height * 3 / 2 && it.box.bottom > input.top - 8
        }
        return near.fold(input) { a, t -> a.union(t.box) }.let(::listOf)
    }

    private fun defaultArea(web: Box, keyboard: Int?): Box {
        val bottom = minOf(web.bottom, keyboard ?: web.bottom)
        return Box(web.left, web.top, web.right, maxOf(web.top + 1, bottom))
    }

    private fun Box.toPixels(s: Box) = Box(
        s.left + left * s.width / 1000, s.top + top * s.height / 1000,
        s.left + right * s.width / 1000, s.top + bottom * s.height / 1000,
    )

    private suspend fun publish(
        status: ReadStatus, question: String?, important: List<Box>, keyboard: Int?, source: Source, millis: Long,
    ) = withContext(Dispatchers.Main.immediate) {
        val old = LiveHub.reading.value
        val same = question != null && old.question != null &&
            HebrewText.normalize(old.question) == HebrewText.normalize(question)
        // Keep showing the last question while the page shows results.
        val next = when {
            // A question typed by hand stays until the page shows a different one.
            same -> old.copy(status = status)
            question != null && old.source == Source.MANUAL && question == lastRead -> old
            question != null -> {
                Log.i(TAG, "question read from $source in $millis ms") // Timing only, never the text.
                App.session.ask(question)
                Reading(status, question, source, millis)
            }
            else -> old.copy(status = status)
        }
        if (question != null) lastRead = question
        if (old.status != next.status) Log.i(TAG, "status ${next.status}")
        LiveHub.reading.value = next
        overlay?.layout(important, keyboard, browserVisible = status != ReadStatus.OTHER_APP)
    }

    companion object {
        /** What the service asked the system for, for the report. */
        @Volatile
        var info = ""
            private set
        private const val TAG = "RareAnswers"
        private const val COME_BACK_MS = 3 * 60_000L
        private const val POLL_MS = 700L
        private const val MIN_GAP_MS = 90L
        private const val OCR_GAP_MS = 500L
        private const val OCR_DELAY_MS = 500L
    }
}
