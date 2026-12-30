package com.rareanswers.app.live

import com.rareanswers.app.App
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.engine.Answer
import com.rareanswers.app.engine.AnswerSet
import com.rareanswers.app.engine.Category
import com.rareanswers.app.engine.Engine
import com.rareanswers.app.engine.LiveSearch
import com.rareanswers.app.engine.Mark
import com.rareanswers.app.engine.Understanding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the panel shows about the current question. Memory only. */
data class PanelState(
    val question: String? = null,
    val understanding: Understanding? = null,
    val main: Answer? = null,
    val others: List<Answer> = emptyList(),
    val total: Int = 0,
    val searching: Boolean = false,
    /** True when even "another" has nothing left. */
    val exhausted: Boolean = false,
    val mark: Mark? = null,
    val usedCount: Int = 0,
    /** The chosen level when it has no answer and the nearest level is shown instead. */
    val missingLevel: Int? = null,
    /** Other categories to pick from, after the user asked to replace the one that was understood. */
    val options: List<Category> = emptyList(),
) {
    /** The categories to show as buttons. */
    val buttons: List<Category> get() = options.ifEmpty { understanding?.suggestions.orEmpty() }
}

/** An answer offered earlier in this match, so that it can be marked later. Memory only. */
data class Played(val category: String, val title: String, val answer: Answer, val mark: Mark? = null)

/** One match: the current question, the answers offered and the answers already used. */
class Session(private val scope: CoroutineScope, private val ready: suspend () -> Engine, private val live: LiveSearch = LiveSearch()) {
    private val _state = MutableStateFlow(PanelState())
    val state: StateFlow<PanelState> = _state

    private val _played = MutableStateFlow<List<Played>>(emptyList())
    val played: StateFlow<List<Played>> = _played

    /** Answers of earlier questions in this match. */
    private val used = LinkedHashSet<Int>()

    /** Answers already offered for the current question. */
    private val skipped = LinkedHashSet<Int>()
    private var set: AnswerSet? = null
    private var engine: Engine? = null
    private var lastActivity = 0L
    private var job: Job? = null

    /** The user chose the category by hand just now, so partly understood questions are answered with a warning. */
    private var byHand = false

    /** The level that "another" stays at: the chosen one, until "rarer", "safer" or an alternative moves it. */
    private var target = 0

    fun ask(question: String) {
        val now = System.currentTimeMillis()
        if (now - lastActivity > MATCH_GAP_MS) newMatch()
        lastActivity = now
        // The answer that was on screen when the question changed counts as used.
        val st = _state.value
        val e = engine
        if (st.main != null && st.understanding != null && e != null) {
            used += st.main.id
            if (st.mark == null) _played.value += Played(e.keyOf(st.understanding), st.understanding.title, st.main)
        }
        byHand = false
        start(question) { it.parser.parse(question) }
    }

    /** Recognition may spell the same question a little differently the next time. */
    suspend fun sameMeaning(question: String): Boolean {
        val now = _state.value.understanding?.takeIf { it.understood } ?: return false
        val e = engine ?: return false
        val next = withContext(Dispatchers.Default) { e.parser.parse(question) }
        return next.sameAs(now)
    }

    /** Shows the closest other categories, when the one that was understood is wrong. */
    fun reconsider() {
        val st = _state.value
        val e = engine ?: return
        if (st.options.isNotEmpty()) {
            _state.value = st.copy(options = emptyList())
            return
        }
        val q = st.question ?: return
        scope.launch {
            val list = withContext(Dispatchers.Default) { e.parser.closest(q, st.understanding?.category) }
            if (_state.value.question == q) _state.value = _state.value.copy(options = list)
        }
    }

    /** The user picked what the question is about. The phrasing is remembered for good. */
    fun choose(category: Category) {
        val q = _state.value.question ?: return
        scope.launch(Dispatchers.IO) {
            App.unclear.picked(q, category.name)
            App.learning.learn((engine ?: return@launch).parser.phrases(q, category), category.key)
        }
        byHand = true
        start(q) { it.parser.parseAs(q, category) }
    }

    private fun start(question: String, parse: (Engine) -> Understanding) {
        job?.cancel()
        skipped.clear()
        set = null
        _state.value = PanelState(question, searching = true, usedCount = used.size)
        job = scope.launch {
            val e = ready().also { engine = it }
            val local = withContext(Dispatchers.Default) { e.answers(parse(e)) }
            set = local
            val u = local.understanding
            if (!u.understood && !byHand) launch(Dispatchers.IO) { App.unclear.add(u) }
            show(App.prefs.rarity.value)
            if (_state.value.main != null || !App.prefs.online.value) return@launch
            _state.value = _state.value.copy(searching = true)
            val found = withTimeoutOrNull(LIVE_MS + 200L) { withContext(Dispatchers.IO) { live.search(u, LIVE_MS) } }.orEmpty()
            val key = e.keyOf(u)
            set = AnswerSet(u, found.filterNot { e.learning.rejected(key, HebrewText.normalize(it.name)) })
            show(App.prefs.rarity.value)
        }
    }

    private fun show(level: Int) {
        val s = set ?: return
        target = level
        // Words that were not understood make every answer a guess, so none is presented as an answer.
        val guess = s.understanding.unknown.isNotEmpty() && s.all.none { it.live } && !byHand && !s.understanding.chosen
        val pick = if (guess) null else {
            engine?.pick(s, level, used + skipped)
        }
        _state.value = _state.value.copy(
            understanding = s.understanding, main = pick?.main, others = pick?.others.orEmpty(), total = s.all.size,
            searching = false, exhausted = pick == null && s.all.isNotEmpty() && !guess, mark = null,
            missingLevel = level.takeIf { pick != null && pick.main.level != it },
        )
    }

    fun setLevel(level: Int) {
        App.prefs.setRarity(level)
        show(level)
    }

    fun another() {
        val main = _state.value.main ?: return
        skipped += main.id
        show(target)
        if (_state.value.main == null) { // Everything was offered: start over.
            skipped.clear()
            show(target)
        }
    }

    fun rarer() = step(1)

    fun safer() = step(-1)

    private fun step(direction: Int) {
        val s = set ?: return
        val main = _state.value.main ?: return
        engine?.step(s, main, direction, used)?.let(::use)
    }

    /** Makes [answer] the big one. */
    fun use(answer: Answer) {
        val s = set ?: return
        target = answer.level
        val pick = engine?.pick(s, answer.level, used + answer.id)
        val others = listOfNotNull(pick?.main).plus(pick?.others.orEmpty()).distinctBy { it.id }.take(3).sortedBy { it.rank }
        _state.value = _state.value.copy(main = answer, others = others, mark = null, missingLevel = null)
    }

    fun mark(accepted: Boolean, belt: Int?) {
        val st = _state.value
        val main = st.main ?: return
        val key = engine?.keyOf(st.understanding ?: return) ?: return
        val mark = Mark(key, main.name, accepted, belt, main.level, System.currentTimeMillis())
        App.learning.add(mark)
        if (accepted) used += main.id
        _state.value = st.copy(mark = mark)
        if (!accepted) scope.launch { offerAfterReject(main) }
    }

    /** Marks an answer of an earlier question. */
    fun markPlayed(p: Played, accepted: Boolean, belt: Int?) {
        val mark = Mark(p.category, p.answer.name, accepted, belt, p.answer.level, System.currentTimeMillis())
        App.learning.add(mark)
        _played.value = _played.value.map { if (it === p) it.copy(mark = mark) else it }
    }

    /** A wrong answer can be replaced while time remains, so show the next one at once. */
    private fun offerAfterReject(rejected: Answer) {
        set = set?.let { s -> s.copy(all = s.all.filterNot { it.id == rejected.id }) }
        show(App.prefs.rarity.value)
    }

    fun newMatch() {
        _played.value = emptyList()
        used.clear()
        skipped.clear()
        _state.value = _state.value.copy(usedCount = 0)
    }

    fun clear() {
        job?.cancel()
        set = null
        _state.value = PanelState(usedCount = used.size)
    }

    private companion object {
        const val MATCH_GAP_MS = 10 * 60_000L
        const val LIVE_MS = 4000
    }
}
