package com.rareanswers.app.live

import com.rareanswers.app.core.Box
import com.rareanswers.app.core.ScreenText

/** One attempt to recognize the text of a picture. */
data class OcrRun(val name: String, val area: Box, val text: String, val confidence: Int, val millis: Long)

/** Everything that happened in one look at the page, for the check screen. Memory only. */
data class Trace(
    val at: Long,
    val browser: String,
    val address: String?,
    val windows: List<String> = emptyList(),
    val screen: Box? = null,
    val region: Box? = null,
    val keyboardTop: Int? = null,
    val page: List<ScreenText> = emptyList(),
    val ocr: List<OcrRun> = emptyList(),
    val ocrProblem: String? = null,
    val question: String? = null,
    /** The recognized text before mistakes were corrected. */
    val raw: String? = null,
    val source: Source? = null,
    val pageMillis: Long = 0,
    val ocrMillis: Long = 0,
)
