package com.rareanswers.app

import com.rareanswers.app.core.Page
import com.rareanswers.app.core.Picture
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/** The same recognition model as in the app, run by the command line program of the build machine. */
object Cli {
    private val model = listOf("src/main/assets/tessdata", "app/src/main/assets/tessdata").map(::File).first { it.exists() }.absolutePath
    val available by lazy { runCatching { ProcessBuilder("tesseract", "--version").start().waitFor() == 0 }.getOrDefault(false) }

    /** Text and mean confidence. */
    fun recognize(p: Page): Pair<String, Int> {
        val pr = ProcessBuilder("tesseract", "-", "-", "--tessdata-dir", model, "-l", "heb", "--psm", if (p.singleLetter) "10" else "6", "--dpi", "300", "-c", "tessedit_create_tsv=1")
            .redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).apply { environment()["OMP_THREAD_LIMIT"] = "1" }.start()
        val image = ByteArrayOutputStream().apply { write("P5\n${p.width} ${p.height}\n255\n".toByteArray()); write(p.gray) }
        pr.outputStream.use { image.writeTo(it) }
        val rows = String(pr.inputStream.readBytes()).lines().drop(1).map { it.split('\t') }.filter { it.size >= 12 && it[0] == "5" && it[11].isNotBlank() }
        pr.waitFor()
        val text = rows.groupBy { Triple(it[2], it[3], it[4]) }.values.joinToString("\n") { l -> l.joinToString(" ") { it[11] } }
        return text to (rows.map { it[10].toFloat() }.average().takeIf { !it.isNaN() } ?: 0.0).toInt()
    }

    fun load(f: File): Picture {
        val i = ImageIO.read(f)
        return Picture(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
    }
}
