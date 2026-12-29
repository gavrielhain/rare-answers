package com.rareanswers.app.live

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.googlecode.tesseract.android.TessBaseAPI
import com.rareanswers.app.core.Box
import com.rareanswers.app.core.ScreenText
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Fallback for questions that are drawn as an image: takes a screenshot with the accessibility
 * service and reads it on the device. The picture stays in memory and is dropped right away.
 */
class OcrReader(private val service: AccessibilityService) {
    sealed interface Result {
        data class Texts(val texts: List<ScreenText>) : Result
        data object Unchanged : Result
        data object Blocked : Result
        data object TryLater : Result
    }

    private var api: TessBaseAPI? = null
    private var lastHash = 0

    suspend fun read(windowId: Int, area: Box, force: Boolean): Result {
        val shot = screenshot(windowId) ?: return Result.TryLater
        if (shot is Shot.Failed) return if (shot.secure) Result.Blocked else Result.TryLater
        val full = (shot as Shot.Ok).bitmap
        val left = (area.left - shot.offsetX).coerceIn(0, full.width - 1)
        val top = (area.top - shot.offsetY).coerceIn(0, full.height - 1)
        val w = area.width.coerceAtMost(full.width - left)
        val h = area.height.coerceAtMost(full.height - top)
        if (w < 20 || h < 20) return Result.TryLater
        val crop = Bitmap.createBitmap(full, left, top, w, h)
        val hash = hash(crop)
        if (!force && hash == lastHash) return Result.Unchanged
        lastHash = hash
        return Result.Texts(recognize(crop, left + shot.offsetX, top + shot.offsetY))
    }

    fun close() {
        api?.recycle()
        api = null
        lastHash = 0
    }

    private fun recognize(bitmap: Bitmap, dx: Int, dy: Int): List<ScreenText> {
        val tess = engine()
        tess.setImage(bitmap)
        tess.utF8Text // Runs recognition.
        val out = mutableListOf<ScreenText>()
        val it = tess.resultIterator ?: return out
        val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
        it.begin()
        do {
            val text = it.getUTF8Text(level)?.trim().orEmpty()
            if (text.isNotEmpty() && it.confidence(level) > 35f) {
                val r = it.getBoundingRect(level)
                out += ScreenText(text, Box(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy))
            }
        } while (it.next(level))
        it.delete()
        tess.clear()
        return out
    }

    private fun engine(): TessBaseAPI = api ?: run {
        val dir = File(service.filesDir, "tessdata").apply { mkdirs() }
        val model = File(dir, "heb.traineddata")
        val size = service.assets.openFd("tessdata/heb.traineddata").use { it.length }
        if (model.length() != size) {
            service.assets.open("tessdata/heb.traineddata").use { i -> model.outputStream().use { i.copyTo(it) } }
        }
        TessBaseAPI().also {
            check(it.init(service.filesDir.absolutePath, "heb", TessBaseAPI.OEM_LSTM_ONLY)) { "tesseract init failed" }
            it.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            api = it
        }
    }

    /** Coarse picture fingerprint: recognition runs only when the area really changed. */
    private fun hash(b: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(b, 64, 48, true)
        val px = IntArray(64 * 48)
        small.getPixels(px, 0, 64, 0, 0, 64, 48)
        var h = 17
        for (p in px) h = h * 31 + (((p shr 16) and 0xE0) + ((p shr 8) and 0xE0) + (p and 0xE0))
        return h
    }

    private sealed interface Shot {
        class Ok(val bitmap: Bitmap, val offsetX: Int, val offsetY: Int) : Shot
        class Failed(val secure: Boolean) : Shot
    }

    private suspend fun screenshot(windowId: Int): Shot? = suspendCancellableCoroutine { cont ->
        val executor = Executor { it.run() }
        if (Build.VERSION.SDK_INT >= 34) {
            // Captures only the browser window, so our own bubble is never in the picture.
            val r = android.graphics.Rect()
            service.windows.firstOrNull { it.id == windowId }?.getBoundsInScreen(r)
            service.takeScreenshotOfWindow(windowId, executor, callback(cont, r.left, r.top))
        } else {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, executor, callback(cont, 0, 0))
        }
    }

    private fun callback(cont: CancellableContinuation<Shot?>, dx: Int, dy: Int) =
        object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                result.hardwareBuffer.close()
                if (cont.isActive) cont.resume(copy?.let { Shot.Ok(it, dx, dy) })
            }

            override fun onFailure(errorCode: Int) {
                val secure = Build.VERSION.SDK_INT >= 34 &&
                    errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                if (cont.isActive) cont.resume(Shot.Failed(secure))
            }
        }
}
