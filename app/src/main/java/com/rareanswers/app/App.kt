package com.rareanswers.app

import android.app.Application
import android.util.Log
import com.rareanswers.app.data.AnswerDb
import com.rareanswers.app.data.CrashLog
import com.rareanswers.app.data.LearningStore
import com.rareanswers.app.data.Prefs
import com.rareanswers.app.engine.Engine
import com.rareanswers.app.engine.Practice
import com.rareanswers.app.live.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        prefs = Prefs(this)
        learning = LearningStore(this)
        scope.launch(Dispatchers.IO) {
            runCatching {
                val start = System.currentTimeMillis()
                val db = AnswerDb.open(this@App)
                val e = Engine(db)
                e.learning = learning.learning.value
                e.ask("תנו שם של מדינה באפריקה") // Warms up the caches before the first real question.
                _engine.value = e
                _database.value = true
                e.parser.corrector.fix("חנו שס של מדינח באפריקח") // The same for questions read from a picture.
                _practice.value = Practice(db, e)
                Log.i("RareAnswers", "database and known words ready in ${System.currentTimeMillis() - start} ms")
                learning.learning.collectLatest { e.learning = it }
            }.onFailure {
                Log.e("RareAnswers", "database failed", it)
                CrashLog.note(this@App, "database", it)
                _database.value = false
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val _engine = MutableStateFlow<Engine?>(null)
        val engine: StateFlow<Engine?> = _engine
        private val _database = MutableStateFlow<Boolean?>(null)

        /** Null while the answers are loading, false when they could not be opened. */
        val database: StateFlow<Boolean?> = _database
        private val _practice = MutableStateFlow<Practice?>(null)
        val practice: StateFlow<Practice?> = _practice
        lateinit var prefs: Prefs
            private set
        lateinit var learning: LearningStore
            private set

        /** The match that the bubble is following. */
        val session by lazy { Session(scope, { _engine.filterNotNull().first() }) }
    }
}
