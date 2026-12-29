package com.rareanswers.app.live

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.googlecode.tesseract.android.TessBaseAPI
import com.rareanswers.app.App
import com.rareanswers.app.core.Box
import com.rareanswers.app.core.Page
import com.rareanswers.app.core.Picture
import com.rareanswers.app.engine.PictureQuestion
import com.rareanswers.app.engine.PictureReader
import com.rareanswers.app.engine.PictureRun
import com.rareanswers.app.engine.Recognized
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.abs

/** Hebrew text recognition on the device. */
class Recognizer(private val context: Context) {
    private var api: TessBaseAPI? = null

    @Synchronized
    fun recognize(p: Page): Recognized {
        val tess = engine()
        tess.pageSegMode = if (p.singleLetter) TessBaseAPI.PageSegMode.PSM_SINGLE_CHAR else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
        tess.setImage(p.gray, p.width, p.height, 1, p.width)
        // The library's own call for text is not used for structure: plain lines are enough.
        val text = tess.utF8Text.orEmpty().trim()
        val confidence = tess.meanConfidence()
        tess.clear()
        return Recognized(text, confidence)
    }

    /** Loads the model ahead of time: it is slow, and the first question should not pay for it. */
    @Synchronized
    fun prepare() {
        val start = SystemClock.uptimeMillis()
        engine()
        Log.i("RareAnswers", "text recognition ready in ${SystemClock.uptimeMillis() - start} ms")
    }

    @Synchronized
    fun close() {
        api?.recycle()
        api = null
    }

    private fun engine(): TessBaseAPI = api ?: run {
        val dir = File(context.filesDir, "tessdata").apply { mkdirs() }
        val model = File(dir, "heb.traineddata")
        val size = context.assets.openFd("tessdata/heb.traineddata").use { it.length }
        if (model.length() != size) {
            context.assets.open("tessdata/heb.traineddata").use { i -> model.outputStream().use { i.copyTo(it) } }
        }
        TessBaseAPI().also {
            check(it.init(context.filesDir.absolutePath, "heb", TessBaseAPI.OEM_LSTM_ONLY)) { "tesseract init failed" }
            it.setVariable("user_defined_dpi", "300")
            api = it
        }
    }
}

fun Bitmap.toPicture(): Picture {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return Picture(width, height, px)
}

/**
 * Fallback for questions that are drawn as an image: takes a screenshot with the accessibility
 * service and reads it on the device. The picture stays in memory and is dropped right away.
 *
 * @param ownWindows where our own bubble and panel are, to cover them in a picture of the whole screen.
 * @param hideOwn hides and shows our own windows.
 */
class OcrReader(
    private val service: AccessibilityService,
    private val ownWindows: suspend () -> List<Box>,
    private val hideOwn: suspend (Boolean) -> Unit,
) {
    sealed interface Result {
        /** [question] is null when the picture holds no question. */
        data class Read(val question: PictureQuestion?, val runs: List<PictureRun>, val note: String?, val changing: Boolean = false) : Result
        data object Unchanged : Result
        data class Failed(val reason: String, val secure: Boolean) : Result
    }

    private val recognizer = Recognizer(service)
    private var lastPrint: IntArray? = null

    /**
     * The place of the last question: nothing is read again until its picture changes.
     * [around] is a little larger, for text that is still being typed out; it is ignored when something else moves there.
     */
    private class Watch(val box: Box, val print: IntArray, val around: Box, val aroundPrint: IntArray, val noisy: Boolean)

    private var watched: Watch? = null
    private var lastBox: Box? = null

    /** The picture of the browser window alone came out empty, so the whole screen is taken instead. */
    private var wholeScreen = Build.VERSION.SDK_INT < 34

    /** Screenshots in a row that the system never answered. */
    private var silent = 0

    /** [onChanged] runs before the slow recognition, once it is clear that the old question is gone. */
    suspend fun read(windowId: Int, area: Box, marked: Boolean, answerTop: Int?, force: Boolean, onChanged: suspend () -> Unit): Result {
        val parser = App.engine.value?.parser ?: return Result.Failed("המאגר עוד נטען", false)
        var shot = screenshot(windowId, force)
        if (shot is Shot.Failed) return Result.Failed(shot.reason, shot.secure)
        shot as Shot.Ok
        if (!wholeScreen && blank(shot, area)) {
            wholeScreen = true
            delay(SHOT_GAP_MS)
            val whole = screenshot(windowId, force) as? Shot.Ok
            if (whole == null || blank(whole, area)) {
                // The page itself is empty, for example while it loads: nothing is wrong with the picture of the window.
                wholeScreen = false
                return Result.Failed("הדף ריק", false)
            }
            shot = whole
        }
        watched?.let { w ->
            val still = same(print(shot, w.box), w.print) && (w.noisy || same(print(shot, w.around), w.aroundPrint))
            if (still) { if (!force) return Result.Unchanged } else watched = null
        }
        val now = print(shot, area)
        if (!force && lastPrint?.let { same(it, now, PAGE_CELLS) } == true) return Result.Unchanged
        lastPrint = now
        if (watched == null) onChanged()

        val takenAt = SystemClock.uptimeMillis()
        val inner = area.shift(-shot.dx, -shot.dy).clip(shot.picture)
        if (inner.width < 40 || inner.height < 20) return Result.Failed("אזור הקריאה קטן מדי", false)
        val runs = mutableListOf<PictureRun>()
        val q = PictureReader(parser, recognize = recognizer::recognize)
            .read(shot.picture, inner, marked, answerTop?.minus(shot.dy), runs, lastBox?.shift(-shot.dx, -shot.dy))
        val moved = runs.map { it.copy(area = it.area.shift(shot.dx, shot.dy)) }
        val note = if (wholeScreen) "צילום של כל המסך" else null
        if (q == null) {
            watched = null
            return Result.Read(null, moved, note)
        }
        val box = q.box.shift(shot.dx, shot.dy)
        // A question that is still being typed out grows sideways and down, so a little more than its box is compared.
        val around = Box(area.left, maxOf(area.top, box.top - 8), area.right, minOf(area.bottom, answerTop ?: area.bottom, box.bottom + box.height.coerceAtMost(160)))
            .takeIf { it.height > 8 } ?: box
        val first = print(shot, box)
        val firstAround = print(shot, around)
        delay((SHOT_GAP_MS - (SystemClock.uptimeMillis() - takenAt)).coerceAtLeast(0))
        val again = screenshot(windowId, false) as? Shot.Ok
        val moving = again != null && !same(print(again, around), firstAround)
        // Something moves next to the question: either more words of it, or a timer that has nothing to do with it.
        val grew = moving && PictureReader(parser, 800, recognizer::recognize)
            .read(again.picture, around.shift(-again.dx, -again.dy).clip(again.picture), marked = true)?.text != q.text
        if (again != null && (!same(print(again, box), first) || grew)) {
            // Changed while it was being read: the next look will read it again.
            lastPrint = null
            return Result.Read(null, moved, "הטקסט עוד השתנה", changing = true)
        }
        watched = Watch(box, first, around, firstAround, noisy = moving)
        lastBox = box
        return Result.Read(q.copy(box = box), moved, note)
    }

    fun prepare() = recognizer.prepare()

    fun close() {
        recognizer.close()
        lastPrint = null
        watched = null
        lastBox = null
    }

    /** Average brightness of the cells of a grid: small and quick to compare. */
    private fun print(s: Shot.Ok, area: Box): IntArray {
        val b = area.shift(-s.dx, -s.dy).clip(s.picture)
        val out = IntArray(PRINT_W * PRINT_H)
        if (b.width < PRINT_W || b.height < 4) return out
        val rows = minOf(PRINT_H, b.height)
        for (y in 0 until rows) for (x in 0 until PRINT_W) {
            var sum = 0
            var n = 0
            val y0 = b.top + y * b.height / rows
            val x0 = b.left + x * b.width / PRINT_W
            val y1 = maxOf(y0 + 1, b.top + (y + 1) * b.height / rows)
            val x1 = b.left + (x + 1) * b.width / PRINT_W
            for (yy in y0 until y1 step 2) for (xx in x0 until x1 step 2) {
                val v = s.picture.pixels[yy * s.picture.width + xx]
                sum += (v shr 16 and 255) + (v shr 8 and 255) + (v and 255)
                n++
            }
            out[y * PRINT_W + x] = sum / maxOf(1, n) / 3
        }
        return out
    }

    /** A blinking cursor or a small animation is not a new question; new text changes many cells. */
    private fun same(a: IntArray, b: IntArray, cells: Int = TEXT_CELLS) = a.indices.count { abs(a[it] - b[it]) > 24 } <= cells

    private fun blank(s: Shot.Ok, area: Box): Boolean {
        val p = print(s, area)
        return p.max() - p.min() < 6
    }

    private fun Box.shift(x: Int, y: Int) = Box(left + x, top + y, right + x, bottom + y)

    private fun Box.clip(p: Picture) =
        Box(left.coerceIn(0, p.width), top.coerceIn(0, p.height), right.coerceIn(0, p.width), bottom.coerceIn(0, p.height))

    private sealed interface Shot {
        class Ok(val picture: Picture, val dx: Int, val dy: Int) : Shot
        class Failed(val reason: String, val secure: Boolean) : Shot
    }

    private suspend fun screenshot(windowId: Int, clean: Boolean): Shot {
        var shot = shoot(windowId, clean)
        if (shot is Shot.Failed && shot.reason == TOO_SOON) {
            delay(SHOT_GAP_MS)
            shot = shoot(windowId, clean)
        } else if (shot is Shot.Failed && shot.reason == NO_ANSWER) {
            // Usually it works the second time. A phone that keeps silent gets a picture of the whole screen.
            if (++silent >= 3 && !wholeScreen) wholeScreen = true
            shot = shoot(windowId, clean)
        } else if (shot is Shot.Failed && !shot.secure && !wholeScreen) {
            wholeScreen = true
            shot = shoot(windowId, clean)
        }
        if (shot is Shot.Ok) silent = 0
        return shot
    }

    private suspend fun shoot(windowId: Int, clean: Boolean): Shot {
        if (!wholeScreen && Build.VERSION.SDK_INT >= 34) {
            // Only the browser window, so our own bubble is never in the picture.
            val r = Rect()
            service.windows.firstOrNull { it.id == windowId }?.getBoundsInScreen(r)
            return take { service.takeScreenshotOfWindow(windowId, direct, callback(it, r.left, r.top)) }
        }
        val own = ownWindows()
        if (clean) {
            hideOwn(true)
            delay(80)
        }
        try {
            val shot = take { service.takeScreenshot(Display.DEFAULT_DISPLAY, direct, callback(it, 0, 0)) }
            // Our own words must not be read as the question.
            if (!clean && shot is Shot.Ok) own.forEach { cover(shot.picture, it) }
            return shot
        } finally {
            if (clean) hideOwn(false)
        }
    }

    /** The system sometimes never answers; waiting for it forever would stop the reading. */
    private suspend fun take(ask: (CancellableContinuation<Shot>) -> Unit): Shot =
        withTimeoutOrNull(SHOT_WAIT_MS) { suspendCancellableCoroutine(ask) }
            ?: Shot.Failed(NO_ANSWER, false).also { Log.w("RareAnswers", "screenshot: no answer from the system") }

    private fun cover(p: Picture, box: Box) {
        val b = box.clip(p)
        if (b.isEmpty) return
        val color = p.pixels[b.top.coerceAtMost(p.height - 1) * p.width + (if (b.left > 4) b.left - 4 else b.left)]
        for (y in b.top until b.bottom) java.util.Arrays.fill(p.pixels, y * p.width + b.left, y * p.width + b.right, color)
    }

    private fun callback(cont: CancellableContinuation<Shot>, dx: Int, dy: Int) =
        object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val shot = runCatching {
                    val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle()
                    copy?.let { b -> Shot.Ok(b.toPicture(), dx, dy).also { b.recycle() } }
                }.getOrNull()
                result.hardwareBuffer.close()
                if (cont.isActive) cont.resume(shot ?: Shot.Failed("הצילום לא נפתח", false))
            }

            override fun onFailure(errorCode: Int) {
                val secure = Build.VERSION.SDK_INT >= 34 &&
                    errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                val reason = if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) TOO_SOON else "קוד $errorCode"
                if (cont.isActive) cont.resume(Shot.Failed(reason, secure))
            }
        }

    private companion object {
        val direct = Executor { it.run() }
        const val TOO_SOON = "מוקדם מדי"
        const val NO_ANSWER = "המערכת לא החזירה צילום"
        const val SHOT_WAIT_MS = 1000L
        const val PRINT_W = 90
        const val PRINT_H = 60

        /** How many cells may change by accident: next to the question, and on the whole page. */
        const val TEXT_CELLS = 12
        const val PAGE_CELLS = 5

        /** The system allows about three screenshots a second. */
        const val SHOT_GAP_MS = 350L
    }
}
