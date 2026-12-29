package com.rareanswers.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import com.rareanswers.app.App
import com.rareanswers.app.core.Box
import com.rareanswers.app.engine.PictureReader
import com.rareanswers.app.engine.PictureRun
import com.rareanswers.app.live.Recognizer
import com.rareanswers.app.live.toPicture

/** Runs the whole path, picture to answer, on a screenshot that the user picked. Nothing is saved or sent. */
object ImageCheck {
    fun run(c: Context, uri: Uri): String {
        val engine = App.engine.value ?: return "המאגר עוד לא נטען. נסו שוב בעוד רגע."
        val bitmap = c.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream) ?: return "התמונה לא נפתחה"
        if (bitmap.width.toLong() * bitmap.height > 20_000_000) return "התמונה גדולה מדי. צריך צילום מסך רגיל."
        val picture = bitmap.toPicture()
        val recognizer = Recognizer(c)
        try {
            val runs = mutableListOf<PictureRun>()
            val start = SystemClock.elapsedRealtime()
            // The bars of the phone and of the browser are not part of the page.
            val area = Box(0, picture.height * 4 / 100, picture.width, picture.height)
            val q = PictureReader(engine.parser, recognize = recognizer::recognize).read(picture, area, marked = false, runs = runs)
            val readMs = SystemClock.elapsedRealtime() - start
            return buildString {
                appendLine("תמונה: ${picture.width}x${picture.height}, קריאה: $readMs אלפיות שנייה")
                if (q == null) appendLine("שאלה: לא נמצאה") else {
                    val u = engine.parser.parse(q.text)
                    val set = engine.answers(u)
                    val pick = engine.pick(set, App.prefs.rarity.value, emptySet())
                    appendLine("שאלה: ${q.text}${if (q.sure) "" else " (לא בטוח)"}")
                    if (q.raw != q.text) appendLine("לפני תיקון: ${q.raw.replace('\n', ' ')}")
                    appendLine("הובנה: ${u.title.ifEmpty { "לא" }}${if (u.unknown.isEmpty()) "" else ", לא מובן: ${u.unknown.joinToString(" ")}"}")
                    appendLine("תשובות מתאימות: ${set.all.size}")
                    appendLine("תשובה: ${pick?.main?.name?.takeIf { u.unknown.isEmpty() } ?: "אין תשובה בטוחה"}")
                }
                runs.forEach { r ->
                    appendLine("${r.name} [${r.area.left},${r.area.top},${r.area.right},${r.area.bottom}] ${r.confidence}% ${r.millis}ms: ${r.text.replace('\n', '/')}")
                }
            }.trim()
        } finally {
            recognizer.close()
            bitmap.recycle()
        }
    }
}
