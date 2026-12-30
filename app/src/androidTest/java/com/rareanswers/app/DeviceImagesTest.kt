package com.rareanswers.app

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rareanswers.app.core.Box
import com.rareanswers.app.engine.PictureReader
import com.rareanswers.app.engine.PictureRun
import com.rareanswers.app.engine.Understanding
import com.rareanswers.app.live.Recognizer
import com.rareanswers.app.live.toPicture
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The full path on a device: Android pictures, the recognition library inside the app, and the bundled database. */
@RunWith(AndroidJUnit4::class)
class DeviceImagesTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    private fun meaning(u: Understanding) = listOf(u.category?.key, u.base, u.filters.map { it.label }.sorted(), u.unknown)

    @Test
    fun picturesToAnswers() {
        val until = SystemClock.elapsedRealtime() + 60_000
        while (App.engine.value == null && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
        val engine = App.engine.value!!
        val recognizer = Recognizer(app)
        recognizer.prepare()
        // The app loads the known words when it starts, long before the first picture. Wait for the same here, and say how long it took.
        val warm = SystemClock.elapsedRealtime()
        engine.parser.corrector.fix("חנו שס של מדינח באפריקח")
        Log.i(TAG, "known words ready after ${SystemClock.elapsedRealtime() - warm} ms")
        val reader = PictureReader(engine.parser, recognize = recognizer::recognize)
        val rows = assets.open("game/index.txt").bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(';').map(String::trim) }
        var read = 0
        var answered = 0
        val times = mutableListOf<Long>()
        for (r in rows) {
            val p = assets.open("game/${r[0]}").use(BitmapFactory::decodeStream).toPicture()
            val start = SystemClock.elapsedRealtime()
            val runs = mutableListOf<PictureRun>()
            val q = reader.read(p, Box(0, 0, p.width, p.height), marked = false, runs = runs)
            val set = q?.let { engine.ask(it.text) }
            val main = set?.takeIf { it.understanding.unknown.isEmpty() }?.let { engine.pick(it, 4, emptySet()) }?.main
            times += SystemClock.elapsedRealtime() - start
            if (times.last() > 2000) Log.i(TAG, "slow ${r[0]} ${times.last()} ms: " + runs.joinToString { "${it.name} ${it.area.width}x${it.area.height} ${it.millis}" })
            val right = engine.ask(r[1])
            if (set != null && meaning(set.understanding) == meaning(right.understanding)) read++ else Log.i(TAG, "${r[0]}: ${r[1]} -> ${q?.text}")
            if (main != null && right.all.any { it.id == main.id }) answered++
        }
        recognizer.close()
        times.sort()
        Log.i(TAG, "RESULT pictures=${rows.size} understood=$read answered=$answered median=${times[times.size / 2]}ms worst=${times.last()}ms")
        assertTrue("understood $read of ${rows.size}", read * 100 >= rows.size * 90)
        assertTrue("a picture took ${times.last()} ms", times.last() < 6000)
        assertTrue("answered $answered of ${rows.size}", answered * 100 >= rows.size * 90)
    }

    /** The sentence model on a real Android system: it loads from the app's files, and finds what no table has. */
    @Test
    fun theSentenceModelWorks() {
        val until = SystemClock.elapsedRealtime() + 60_000
        while (App.model.value == null && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
        assertTrue("the model was not loaded", App.model.value == true)
        val engine = App.engine.value!!
        val questions = listOf("הר שיורק לבה", "גזע של כלב קטן", "ערים בישראל שמתחילות באות ק", "אדם שמנגן בפסנתר", "משהו ששותים בבוקר")
        val times = questions.map { q ->
            val start = SystemClock.elapsedRealtimeNanos()
            val u = engine.ask(q).understanding
            ((SystemClock.elapsedRealtimeNanos() - start) / 1_000_000).also { Log.i(TAG, "$it ms: $q -> ${u.title} | ${u.unknown} | ${u.suggestions.map { c -> c.name }}") }
        }
        Log.i(TAG, "RESULT questions=${times.size} slowest=${times.max()}ms")
        assertTrue("a question took ${times.max()} ms", times.max() < 1000)
        assertTrue(engine.ask(questions[0]).understanding.let { u -> u.category?.key == "volcano" || u.suggestions.any { it.key == "volcano" } })
    }

    private companion object {
        const val TAG = "DeviceImages"
    }
}
