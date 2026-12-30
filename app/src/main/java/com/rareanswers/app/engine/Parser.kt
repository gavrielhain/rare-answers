package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.QuestionDetector
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10

/**
 * Turns a Hebrew question into a category plus filters.
 *
 * 1. The text is cleaned ([QuestionCleaner]) and conditions of a fixed shape are taken out ([PatternFilters]).
 * 2. Categories are proposed in two ways: by the synonym table, at any place in the question, and by a sentence
 *    model that compares the question with example questions of every category.
 * 3. For every proposal the remaining words are read as conditions. The proposal that explains the question best wins.
 * 4. Words that nothing explains are reported, never dropped silently.
 */
class Parser(private val sql: Sql) {
    private class Name(
        val norm: String, val tokens: List<String>, val category: Category, val gender: Int?,
        /** The phrase often means something else. */
        val doubtful: Boolean,
        /** A condition that is a part of the phrase, as "genre:text". */
        val adds: String?,
    )

    val categories: List<Category> = sql.query("SELECT id, key, name, grp, size, classes FROM category") {
        Category(it.int(0), it.string(1), it.string(2), it.string(3), it.int(4), it.string(5).split(' ').filter(String::isNotEmpty))
    }
    private val byId = categories.associateBy { it.id }
    private val byKey = categories.associateBy { it.key }
    private val names: List<Name> = sql.query("SELECT norm, cat, gender, doubtful, adds FROM cat_name") {
        val norm = it.string(0)
        Name(norm, norm.split(' '), byId.getValue(it.int(1)), it.intOrNull(2), it.int(3) == 1, it.stringOrNull(4))
    }
    // "שיר" is a song before it is a poem: the bigger category comes first.
    private val byNorm: Map<String, List<Name>> = names.sortedByDescending { it.category.size }.groupBy { it.norm }
    private val byStem: Map<String, List<Name>> = names.groupBy { n -> n.tokens.joinToString(" ", transform = ::stem) }
    private val bySound: Map<String, List<Name>> = names.groupBy { n -> n.tokens.joinToString(" ", transform = ::sound) }
    private val maxNameTokens = names.maxOf { it.tokens.size }

    /** The words of all phrasings of a category: they carry no information beyond the category itself. */
    private val wordsOf: Map<Category, Set<String>> by lazy {
        names.filter { !it.doubtful && it.adds == null }.groupBy { it.category }.mapValues { (_, l) -> l.flatMapTo(HashSet()) { n -> n.tokens.map(::stem) } }
    }

    /** The sentence model. Null until it is loaded; then only the synonym table is used. */
    @Volatile
    var meaning: Meaning? = null

    /** Phrases that the user assigned to a category by tapping a button: normalized text to category key. */
    @Volatile
    var learned: Map<String, String> = emptyMap()

    /** Small sets of facet names, kept in memory to forgive typing mistakes. Read at start, never in the middle of a question. */
    private val fuzzyFacets: List<Triple<String, Int, Int>> =
        sql.query(
            "SELECT norm, kind, value FROM facet_name WHERE kind IN (${Kind.COUNTRY}, ${Kind.CONTINENT}, ${Kind.GROUP}, " +
                "${Kind.LANG}, ${Kind.COLOR}) AND length(norm) >= 4",
        ) { Triple(it.string(0), it.int(1), it.int(2)) }

    /** The same few words are asked about again for every possible reading of a question. */
    private val closeCache = ConcurrentHashMap<String, List<Triple<String, Int, Int>>>()

    private fun closeFacets(word: String): List<Triple<String, Int, Int>> {
        if (closeCache.size > 2000) closeCache.clear()
        return closeCache.getOrPut(word) { fuzzyFacets.filter { HebrewText.distance(word, it.first, 1) <= 1 } }
    }

    /** Words that questions are made of: category names, places, languages, colors, awards and genres. */
    val vocabulary: Set<String> by lazy {
        val out = HashSet<String>()
        names.forEach { n -> out += n.tokens }
        out += stopWords
        hints.keys.forEach { out += it }
        sql.query(
            "SELECT norm FROM facet_name WHERE kind IN (${Kind.COUNTRY}, ${Kind.CONTINENT}, ${Kind.GROUP}, ${Kind.LANG}, ${Kind.COLOR}, " +
                "${Kind.AWARD}, ${Kind.GENRE}, ${Kind.CURRENCY}, ${Kind.INSTRUMENT})",
        ) { it.string(0) }.forEach { out += it.split(' ') }
        out.filterTo(HashSet()) { w -> w.length >= 2 && HebrewText.hebrewLetters(w) == w.length }
    }

    /** 0..1: how sure we are that the text is a question about a known category. Used by the detector. */
    fun coverage(text: String): Float {
        val norm = HebrewText.normalize(text)
        val body = norm.substring(QuestionDetector.cueLength(norm)).trim()
        if (body.isEmpty()) return 0f
        val tokens = body.split(' ')
        val count = (minOf(maxNameTokens, tokens.size) downTo 1).firstOrNull { exactNames(tokens.subList(0, it)).isNotEmpty() } ?: return 0f
        return 0.6f + 0.4f * count / tokens.size
    }

    /** Repairs recognition mistakes. Built once: it holds thousands of words. */
    val corrector: Corrector by lazy { Corrector(vocabulary) }

    /** @param deep false when the same picture is read in many ways: the sentence model takes too long for that. */
    fun parse(question: String, deep: Boolean = true): Understanding = read(question, null, deep)

    /** The question again, with the category that the user picked from the quick buttons. */
    fun parseAs(question: String, category: Category): Understanding = read(question, category, false)

    /** True when [text] is exactly the name of a category. */
    fun isName(text: String): Boolean = HebrewText.normalize(text).let { t -> names.any { it.norm == t && !it.doubtful } }

    /** The categories closest to the question apart from [current], for a user who says that it was understood wrongly. */
    fun closest(question: String, current: Category?): List<Category> {
        val text = Text(question)
        val near = meaning?.nearest(text.meant).orEmpty().filter { it.first != 0 }.map { byId.getValue(it.first) }
        val named = spans(text.tokens, text.lead).filter { it.start <= text.lead }.sortedByDescending { it.count + it.quality }.map { it.name.category }
        return (named.distinct().take(2) + near + suggest(text.body)).filter { it != current }.distinct().take(BUTTONS)
    }

    /** What to remember when the user says that [question] is about [category]: the whole question, and the words that name the thing. */
    fun phrases(question: String, category: Category): List<String> {
        val whole = HebrewText.normalize(QuestionCleaner.clean(question))
        val text = Text(question)
        if (spans(text.tokens, text.lead).any { it.name.category == category }) return listOf(whole)
        return listOfNotNull(whole, headWords(text, category).joinToString(" ").takeIf { it.isNotEmpty() })
    }

    /** The question after cleaning, split into fixed conditions and the remaining words. */
    private inner class Text(question: String) {
        val whole = HebrewText.normalize(QuestionCleaner.clean(question))
        val patterns = mutableListOf<Filter>()
        val years = mutableListOf<Pair<Int, Int>>()
        val tokens: List<String> = PatternFilters.extract(cuisine.replace(" $whole ", " "), patterns, years).trim().split(' ').filter { it.isNotEmpty() }.let(::unglue)

        /** Opening words such as "תנו שם של". */
        val lead: Int = tokens.indexOfFirst { it !in leadWords }.let { if (it < 0) 0 else it }
        val body get() = tokens.drop(lead)

        /** For the sentence model "something" matters: "משהו קר" is not a kind of thing that we know. */
        val meant: String get() = tokens.drop(if (lead > 0 && tokens[lead - 1] in vague) lead - 1 else lead).joinToString(" ")
        val asked = question
    }

    /** "תנושם שלעיר": pictures lose the spaces between the opening words. */
    private fun unglue(tokens: List<String>): List<String> = tokens.flatMapIndexed { i, t ->
        val opening = if (i == 0) listOf("תנו", "כתבו", "רשמו", "ציינו", "הקלידו").firstOrNull { t.startsWith(it) && t.removePrefix(it) in setOf("שם", "שמות") } else null
        when {
            opening != null -> listOf(opening, t.removePrefix(opening))
            i in 1..3 && tokens[i - 1].endsWith("שם") && t.length > 4 && t.startsWith("של") && t !in firstWords && t.substring(2) in firstWords -> listOf("של", t.substring(2))
            else -> listOf(t)
        }
    }

    private val firstWords: Set<String> by lazy { names.mapTo(HashSet()) { it.tokens.first() } }

    /** A category that the question may be about. [count] words from [start] on name it; none when only the model proposed it. */
    private class Candidate(val category: Category, val span: Span?, val similarity: Float) {
        var filters: List<Filter> = emptyList()
        var unknown: List<String> = emptyList()
        var score = 0f
        var hinted = 0f
    }

    private class Span(val name: Name, val start: Int, val count: Int, val quality: Float)

    private fun read(question: String, forced: Category?, deep: Boolean): Understanding {
        val text = Text(question)
        val spans = spans(text.tokens, text.lead)
        val nearest = if (deep && forced == null && text.body.isNotEmpty()) meaning?.nearest(text.meant).orEmpty() else emptyList()
        val top = nearest.firstOrNull { it.first != 0 }?.second ?: 0f
        val similar = nearest.toMap()
        fun near(c: Category) = if (nearest.isEmpty()) 0f else (similar[c.id] ?: 0f) - top

        val chosen = forced ?: learned[text.whole]?.let(byKey::get)
        val pool = if (chosen != null) {
            spans.filter { it.name.category == chosen }.map { Candidate(chosen, it, 0f) } + Candidate(chosen, null, 0f)
        } else {
            spans.map { Candidate(it.name.category, it, near(it.name.category)) } +
                nearest.filter { it.first != 0 }.take(MODEL_ONLY).map { (id, s) -> Candidate(byId.getValue(id), null, s - top) }
        }
        // Reading the conditions takes database queries, so only the most promising proposals get that far.
        val ranked = pool.sortedByDescending { headScore(it, text) }.take(MAX_CANDIDATES)
            .onEach { c -> explain(c, text); c.score = headScore(c, text) + conditionScore(c) }
            .sortedByDescending { it.score }
        val first = ranked.firstOrNull()
        val order = (ranked.map { it.category } + nearest.filter { it.first != 0 }.map { byId.getValue(it.first) }).distinct()

        if (first != null && chosen != null) return result(text, atHome(first, text), emptyList(), chosen = true)

        val rival = ranked.firstOrNull { it.category != first?.category }
        val missing = nearest.firstOrNull()?.first == 0 && (first?.span == null || first.unknown.isNotEmpty() || first.span.quality <= FUZZY)
        fun clear(c: Candidate): Boolean {
            val margin = c.score - ((if (c === first) rival else first)?.score ?: -9f)
            return when {
                c.span == null -> c.unknown.isEmpty() && nearest.isNotEmpty() && top >= MODEL_SURE && margin >= MODEL_MARGIN
                // One word that only looks similar needs the rest to be clear.
                c.span.quality <= FUZZY && c.span.count == 1 -> c.unknown.isEmpty()
                c.span.name.doubtful && c.span.count == 1 -> c.unknown.isEmpty() || margin > 0.3f
                else -> true
            }
        }
        // When the best proposal is only a guess of the model, one that the synonym table found goes first.
        val best = if (missing || first == null) null else
            (first.takeIf(::clear) ?: ranked.firstOrNull { it.span != null && !it.span.name.doubtful && it.span.start <= text.lead && clear(it) })?.let { atHome(it, text) }
        if (best != null) {
            // "בירה" is a capital and a drink: offer the other meaning as a button.
            val twins = ranked.filter { it.category != best.category && it.span != null && it.span.name.norm == best.span?.name?.norm && best.score - it.score < TWIN }
            val offer = if (best.unknown.isNotEmpty() || twins.isNotEmpty()) {
                (listOf(best.category) + twins.map { it.category } + if (best.unknown.isEmpty()) emptyList() else order + suggest(text.body)).distinct().take(BUTTONS)
            } else emptyList()
            return result(text, best, offer)
        }

        val rest = text.body.toMutableList()
        val base = if (missing) null else findBase(rest)
        if (base != null) {
            val filters = text.patterns.toMutableList()
            val unknown = mutableListOf<String>()
            findFacets(rest, null, base, filters, unknown)
            filters += years(text, null)
            if (unknown.isEmpty()) return Understanding(question, null, base, filters, unknown, 1f, emptyList())
        }
        return Understanding(
            question = question, category = null, base = null, filters = emptyList(), unknown = text.body.ifEmpty { text.tokens }, coverage = 0f,
            suggestions = if (deep || missing) (order + suggest(text.body)).distinct().take(BUTTONS) else emptyList(), missing = missing,
        )
    }

    /** "עיר בצפון הארץ" asks for a city in Israel: the category of Israeli cities is complete, the one of all cities is not. */
    private fun atHome(c: Candidate, text: Text): Candidate {
        val home = byKey[homes[c.category.key] ?: return c] ?: return c
        val places = c.filters.filterIsInstance<Filter.Facet>().filter { f ->
            !f.negate && f.values.any { it == Kind.COUNTRY to ISRAEL || it.first == Kind.GROUP && it.second <= AREAS || it.first == Kind.REGION }
        }
        val inside = places.any { f -> f.values.any { it == Kind.COUNTRY to ISRAEL || it.first == Kind.GROUP && it.second in LAST_AREA..AREAS } } ||
            places.any { f -> f.values.sumOf { countIn(it, home) } > f.values.sumOf { countIn(it, c.category) } }
        if (!inside) return c
        val other = Candidate(home, c.span, c.similarity)
        explain(other, text)
        other.score = c.score
        return if (other.unknown.size <= c.unknown.size) other else c
    }

    private fun result(text: Text, c: Candidate, suggestions: List<Category>, chosen: Boolean = false) = Understanding(
        question = text.asked, category = c.category, base = null, filters = c.filters, unknown = c.unknown,
        coverage = 1f - c.unknown.size.toFloat() / maxOf(1, text.body.size), suggestions = suggestions, chosen = chosen,
    )

    /** How well the category fits before the conditions are read. */
    private fun headScore(c: Candidate, text: Text): Float {
        var s = c.similarity * MODEL_WEIGHT
        val span = c.span ?: return s - NO_WORDS
        s += span.quality + WORD * (span.count - 1)
        if (span.name.doubtful) s -= DOUBT
        if (span.start > text.lead) {
            val between = text.tokens.subList(text.lead, span.start).count { it !in skippable && it !in stopWords }
            if (between > 0) s -= LATER + 0.1f * between
        }
        return s
    }

    private fun conditionScore(c: Candidate): Float =
        -UNKNOWN * c.unknown.size + CONDITION * c.filters.count { it is Filter.Facet && !it.negate } + HINTED * c.hinted + if (c.span?.name?.adds != null && c.filters.isEmpty()) -1f else 0f

    /** Reads everything except the name of the category as conditions. */
    private fun explain(c: Candidate, text: Text) {
        val filters = text.patterns.toMutableList()
        val unknown = mutableListOf<String>()
        val rest: MutableList<String>
        var gender = c.span?.name?.gender
        if (c.span != null) {
            val at = c.span.start
            rest = (text.tokens.subList(0, at).filterIndexed { i, _ -> i >= text.lead } + text.tokens.subList(at + c.span.count, text.tokens.size)).toMutableList()
            // "זמר או זמרת", "שחקן/שחקנית": both genders are fine.
            val i = maxOf(0, at - text.lead)
            val next = rest.getOrNull(i)?.let { if (it == "או") rest.getOrNull(i + 1) else it }
            if (next != null && byNorm[next].orEmpty().any { it.category == c.category && it.gender != gender && it.adds == null }) {
                gender = null
                if (rest[i] == "או") rest.removeAt(i)
                rest.removeAt(i)
            }
            c.span.name.adds?.let { adds ->
                val kind = Kind.byName.getValue(adds.substringBefore(':'))
                val values = lookup(listOf(HebrewText.normalize(adds.substringAfter(':'))), "kind = $kind").values.flatten().filter { countIn(it, c.category) > 0 }
                if (values.isNotEmpty()) filters += Filter.Facet(adds.substringAfter(':'), values) else unknown += c.span.name.tokens
            }
        } else {
            rest = text.body.toMutableList()
        }
        gender?.let { filters += Filter.Gender(it) }
        findFacets(rest, c.category, null, filters, unknown)
        filters += years(text, c.category)
        if (filters.any { it is Filter.Size || it is Filter.Population }) unknown.removeAll { it.trimPrefix() in sizeWords }
        if (text.years.isNotEmpty()) unknown.removeAll { it in eventWords }
        c.hinted = hinted.get()
        c.filters = filters.distinct()
        c.unknown = unknown
    }

    private fun String.trimPrefix() = removePrefix("ש").removePrefix("ה")

    /** A verb decides what a year talks about. */
    private fun years(text: Text, category: Category?): List<Filter> {
        val tokens = text.tokens
        val person = category == null || isPerson(category)
        val field = when {
            tokens.any { it.startsWith("נולד") || it.startsWith("שנולד") || it == "יליד" || it == "ילידת" || it == "ילידי" } -> YearField.BIRTH
            tokens.any { it in deathWords } -> YearField.DEATH
            person && category != null -> YearField.ACTIVE
            else -> YearField.MADE
        }
        val out = text.years.map<Pair<Int, Int>, Filter> { Filter.Years(field, it.first, it.second) }.toMutableList()
        if (person && text.years.isEmpty()) {
            if (tokens.any { it in deathWords }) out += Filter.Alive(false)
            if (tokens.any { it in aliveWords }) out += Filter.Alive(true)
        }
        return out
    }

    /** The words that name the thing when no known phrase does: the first words that no condition explains. */
    private fun headWords(text: Text, category: Category): List<String> {
        val c = Candidate(category, null, 0f)
        explain(c, text)
        return text.body.dropWhile { it !in c.unknown }.takeWhile { it in c.unknown }.let { l ->
            l.withIndex().takeWhile { (i, w) -> i == 0 || w !in clauseWords && !(w.length > 3 && w[0] == 'ש') }.map { it.value }
        }
    }

    fun isPerson(c: Category) = c.classes.any { it.startsWith("P106:") } || c.key in personKeys

    /** Every place in the question where a category is named, in all the ways that the name may be spelled. */
    private fun spans(tokens: List<String>, lead: Int): List<Span> {
        val out = mutableListOf<Span>()
        for (start in tokens.indices) for (n in minOf(maxNameTokens, tokens.size - start) downTo 1) {
            // "תנו שם של בן": "שם של בן" is a name although it starts with opening words, but "תנו" alone is not.
            if (start + n <= lead) continue
            val span = tokens.subList(start, start + n)
            exactNames(span).forEach { (name, quality) -> out += Span(name, start, n, quality) }
            learned[span.joinToString(" ")]?.let(byKey::get)?.let { c ->
                out += Span(Name(span.joinToString(" "), span.toList(), c, null, false, null), start, n, LEARNED)
            }
        }
        if (out.none { it.start <= lead }) {
            for (n in minOf(maxNameTokens, tokens.size - lead) downTo 1) {
                val found = fuzzyName(tokens.subList(lead, lead + n)) ?: continue
                out += Span(found, lead, n, FUZZY)
                break
            }
        }
        // The best spelling of each category at each place.
        return out.groupBy { Triple(it.name.category, it.start, it.count) }.map { (_, l) -> l.maxBy { it.quality - if (it.name.doubtful) 0.05f else 0f } }
    }

    private fun exactNames(span: List<String>): List<Pair<Name, Float>> {
        val joined = span.joinToString(" ")
        byNorm[joined]?.let { l -> return l.map { it to 1f } }
        byNorm[dropArticle(joined)]?.let { l -> return l.map { it to 0.98f } }
        if (span.size > 1 && span.all { it in stopWords || it in leadWords }) return emptyList()
        byNorm[span.joinToString(" ", transform = ::dropArticle)]?.let { l -> return l.map { it to 0.96f } }
        if (span.none { it.length >= 4 }) return emptyList()
        byStem[span.joinToString(" ") { stem(it) }]?.let { l -> return l.map { it to 0.9f } }
        // "שחקן כדורגאל" must not stop at "שחקן".
        if (span.size > 1) bySound[span.joinToString(" ", transform = ::sound)]?.let { l -> return l.map { it to 0.8f } }
        return emptyList()
    }

    /** The word without its article and without the endings of number and gender. */
    private fun stem(word: String): String {
        val w = dropArticle(word)
        for (e in endings) if (w.length - e.length >= 3 && w.endsWith(e)) return HebrewText.foldFinals(w.dropLast(e.length))
        return HebrewText.foldFinals(w)
    }

    private fun dropArticle(s: String) = if (s.length > 3 && s[0] == 'ה') s.substring(1) else s

    /** Letters that sound alike and vowel letters are the usual spelling mistakes: "מדינא", "כדורגאל". */
    private val nameSounds: Map<String, String> = names.flatMap { it.tokens }.associateWith(::sound)

    private fun soundOf(token: String) = nameSounds[token] ?: sound(token)

    private fun sound(s: String) = buildString {
        for ((i, c) in s.withIndex()) when (c) {
            'א', 'ה', 'ע' -> if (i == 0) append('א') else if (i == s.lastIndex) append('ה')
            'ט' -> append('ת')
            'ק' -> append('כ')
            'ש' -> append('ס')
            'ו', 'י' -> if (i == 0 || i == s.lastIndex) append(c)
            else -> append(c)
        }
    }

    private fun fuzzyName(span: List<String>): Name? {
        if (span.none { it.length >= 4 } || span.all { it in stopWords }) return null
        val sounds = span.map(::sound)
        var best: Name? = null
        var bestCost = Int.MAX_VALUE
        for (name in names) {
            if (name.tokens.size != span.size) continue
            var cost = 0
            for (i in span.indices) {
                val a = span[i]
                val b = name.tokens[i]
                if (a == b) continue
                if (sounds[i] == soundOf(b)) continue
                val limit = if (minOf(a.length, b.length) >= 7) 2 else if (minOf(a.length, b.length) >= 4) 1 else 0
                val d = if (limit == 0) 9 else HebrewText.distance(a, b, limit)
                if (d > limit) { cost = 99; break }
                cost += d
            }
            if (cost < bestCost) {
                bestCost = cost
                best = name
            }
        }
        return if (bestCost <= 2) best else null
    }

    /** A kind of thing that is not one of our categories, such as "מגדלור" or "ארכאולוג". */
    private fun findBase(rest: MutableList<String>): Filter.Facet? {
        for (n in minOf(4, rest.size) downTo 1) {
            val span = rest.subList(0, n).joinToString(" ")
            if (span in stopWords) continue
            val values = lookup(listOf(span, dropArticle(span)), "kind IN (${Kind.TYPE}, ${Kind.OCCUPATION}, ${Kind.OFFICE})")
                .values.flatten().distinct().filter { count(it) >= 5 }
            if (values.isNotEmpty()) {
                repeat(n) { rest.removeAt(0) }
                return Filter.Facet(span, values.take(6))
            }
        }
        return null
    }

    /** Facet values by name; the key is the variant that matched. */
    private fun lookup(variants: List<String>, where: String = "1"): Map<String, List<Pair<Int, Int>>> {
        val v = variants.distinct()
        if (where != "1") return find(v, where)
        if (known.size > 3000) known.clear()
        return known.getOrPut(v) { find(v, where) }
    }

    /** Every proposed category reads the same words again. */
    private val known = ConcurrentHashMap<List<String>, Map<String, List<Pair<Int, Int>>>>()

    private fun find(v: List<String>, where: String): Map<String, List<Pair<Int, Int>>> {
        return sql.query("SELECT norm, kind, value FROM facet_name WHERE norm IN (${v.joinToString(",") { "?" }}) AND $where", v) {
            it.string(0) to (it.int(1) to it.int(2))
        }.groupBy({ it.first }, { it.second })
    }

    private fun count(f: Pair<Int, Int>) =
        sql.query("SELECT COUNT(*) FROM (SELECT 1 FROM facet WHERE kind = ? AND value = ? LIMIT 50)", listOf(f.first, f.second)) { it.int(0) }.first()

    private val facetSizes = ConcurrentHashMap<Pair<Int, Int>, Int>()

    /** How many items a facet has, up to [BIG_FACET]. Decides which list is shorter to walk. */
    fun facetSize(f: Pair<Int, Int>): Int = facetSizes.getOrPut(f) {
        sql.query("SELECT COUNT(*) FROM (SELECT 1 FROM facet WHERE kind = ? AND value = ? LIMIT $BIG_FACET)", listOf(f.first, f.second)) { it.int(0) }.first()
    }

    private fun countIn(f: Pair<Int, Int>, category: Category?): Int =
        if (category == null) count(f) else sql.query(
            // Walks the shorter list: a facet such as "Asia" has tens of thousands of items.
            if (category.size <= facetSize(f)) {
                "SELECT COUNT(*) FROM (SELECT 1 FROM member m CROSS JOIN facet f ON f.kind = ? AND f.value = ? AND f.item = m.item WHERE m.cat = ? LIMIT 300)"
            } else {
                "SELECT COUNT(*) FROM (SELECT 1 FROM facet f CROSS JOIN member m WHERE f.kind = ? AND f.value = ? AND m.cat = ? AND m.item = f.item LIMIT 300)"
            },
            listOf(f.first, f.second, category.id),
        ) { it.int(0) }.first()

    private fun findFacets(
        rest: List<String>, category: Category?, base: Filter.Facet?, filters: MutableList<Filter>, unknown: MutableList<String>,
    ) {
        var i = 0
        hinted.set(0f)
        var hint: List<Int> = emptyList()
        var hintWord: String? = null
        var negate: String? = null
        var lastFacetEnd = -1
        val israeli = category?.key?.endsWith("_il") == true
        while (i < rest.size) {
            val word = rest[i]
            // "עם גבול עם צרפת": the specific word stays in charge.
            hints[word]?.let { if (hint.isEmpty() || word !in stopWords) { hint = it; hintWord = word } }
            if (word in negations) {
                negate = word
                i++
                continue
            }
            var matched = false
            for (n in minOf(6, rest.size - i) downTo 1) {
                val span = rest.subList(i, i + n)
                val home = span.joinToString(" ") in israelWords
                if (home && negate == null && israeli) {
                    i += n
                    matched = true
                    break
                }
                if (n == 1 && word in stopWords && !home) break
                if (span.last() in stopWords && n > 1 && span.last().length <= 3) continue
                // "עומר אדם" is a known name without answers here. Another "עומר" is not what was asked.
                if (n in 2..3 && negate == null && !home && span.none { it in stopWords || it in hints } && isPersonName(span) && facet(span, category, base, hint, false) == null) {
                    unknown += span
                    i += n
                    matched = true
                    break
                }
                // "עיר שהיא לא תל אביב".
                val f = (if (negate != null) not(span, category) else null)
                    ?: (if (home && hint != border) israel(span, category, negate != null) else null)
                    ?: facet(span, category, base, hint, negate != null) ?: continue
                val shown = if (f is Filter.Facet && hintWord in shownHints) f.copy(text = hintWord + " " + f.text) else f
                // The more answers it has, the more likely it is what was meant: a few actors played football too.
                if (f is Filter.Facet && f.values.first().first in hint) hinted.set(hinted.get() + log10(1f + f.values.sumOf { countIn(it, category) }))
                val previous = filters.lastOrNull() as? Filter.Facet
                if (shown is Filter.Facet && previous != null && rest.getOrNull(i - 1) == "או" && lastFacetEnd == i - 1) {
                    filters[filters.lastIndex] = Filter.Facet(previous.text + " או " + shown.text, previous.values + shown.values, previous.negate)
                } else {
                    filters += shown
                }
                i += n
                lastFacetEnd = i
                matched = true
                break
            }
            if (matched) {
                negate = null
                hint = emptyList()
                hintWord = null
                continue
            }
            if (word !in stopWords && word !in hints && category?.let { nameWord(word, it) } != true) unknown += word
            else if (negate != null && word !in filler) { unknown += negate; unknown += word; negate = null }
            i++
        }
        // A condition that begins and never ends: "מפלגה שכבר לא".
        negate?.let { unknown += it }
        if (hint.isNotEmpty() && hintWord!! in needsMore && rest.lastOrNull() == hintWord) unknown += hintWord!!
    }

    /** How well the conditions of the last reading fit the verb before them ("ששיחק ב" and a team). */
    private val hinted = ThreadLocal.withInitial { 0f }

    private fun isPersonName(span: List<String>): Boolean =
        lookup(variants(span.joinToString(" "))).values.any { l -> l.any { it.first in people } }

    private fun israel(span: List<String>, category: Category?, negate: Boolean): Filter.Facet? {
        val f = Kind.COUNTRY to ISRAEL
        return if (countIn(f, category) > 0) Filter.Facet(span.joinToString(" "), listOf(f), negate) else null
    }

    /** One answer that must not be given. */
    private fun not(span: List<String>, category: Category?): Filter.Not? {
        if (category == null) return null
        val text = span.joinToString(" ")
        val v = variants(text)
        val ids = sql.query(
            "SELECT a.item FROM alias a JOIN member m ON m.item = a.item AND m.cat = ? WHERE a.norm IN (${v.joinToString(",") { "?" }})", listOf<Any>(category.id) + v,
        ) { it.int(0) }.ifEmpty {
            // "תל אביב" is short for "תל אביב-יפו".
            if (text.length < 5) emptyList() else sql.query(
                "SELECT a.item FROM alias a JOIN member m ON m.item = a.item AND m.cat = ? WHERE a.norm BETWEEN ? AND ?", listOf<Any>(category.id, "$text ", "$text \uFFFF"),
            ) { it.int(0) }
        }
        return if (ids.isEmpty()) null else Filter.Not(text, ids.toSet())
    }

    /** Repeats of the category itself ("שחקן קולנוע ... שחקן") carry no new information. */
    private fun nameWord(word: String, category: Category): Boolean =
        wordsOf[category].orEmpty().let { w -> stem(word) in w || word.length > 3 && word[0] in "בלמש" && stem(word.substring(1)) in w }

    private fun facet(span: List<String>, category: Category?, base: Filter.Facet?, hint: List<Int>, negate: Boolean): Filter.Facet? {
        val text = span.joinToString(" ")
        if (HebrewText.hebrewLetters(text) < 2 && text.none { it.isLetterOrDigit() }) return null
        // "זוכי פרס נובל לשלום": the award was already named by the category.
        category?.let { prizes[it.key] }?.let { p ->
            val full = lookup(listOf("$p $text", "$p ה$text", "$p ב$text", "$p ל$text", "$p ל" + text.removePrefix("ב"))).values.flatten().distinct()
            choose(text, full, category, base, listOf(if (p == "שר") Kind.OFFICE else Kind.AWARD), false, negate)?.let { return it }
        }
        val variants = variants(text)
        val known = lookup(variants)
        for (variant in variants) {
            val found = known[variant] ?: continue
            choose(variant, found, category, base, hint, text.startsWith("ב"), negate)?.let { return it.copy(text = text) }
        }
        if (known.isEmpty() && span.size == 1 && text.length >= 5) {
            val close = variants.filter { it.length >= 4 }.flatMap(::closeFacets).distinct()
            for ((name, found) in close.groupBy({ it.first }, { it.second to it.third })) {
                choose(name, found, category, base, hint, text.startsWith("ב"), negate)?.let { return it.copy(text = text) }
            }
        }
        return null
    }

    private fun choose(
        name: String, found: List<Pair<Int, Int>>, category: Category?, base: Filter.Facet?, hint: List<Int>, inside: Boolean, negate: Boolean,
    ): Filter.Facet? {
        val counted = found.map { it to countIn(it, category) }.filter { it.second > 0 && (base == null || it.first !in base.values) }
        if (counted.isEmpty()) return null
        val byKind = counted.groupBy { it.first.first }
        // What the verb suggests, then places, then whatever is most common.
        val order = hint + (if (inside) placeKinds else emptyList()) + general
        val sizes = byKind.mapValues { e -> e.value.sumOf { it.second } }
        val most = sizes.values.max()
        // A kind with one stray item ("country: Paris") must not hide the real meaning.
        val kind = order.firstOrNull { it in byKind && (it in hint || sizes.getValue(it) * 8 >= most) } ?: byKind.maxBy { e -> e.value.sumOf { it.second } }.key
        val values = byKind.getValue(kind).map { it.first }
        // Wikidata files the same fact in several ways: Everest is "part of" the Himalayas or lies in that "range".
        // A list written by hand completes whatever Wikidata has.
        val same = counted.map { it.first }.filter { f -> f.first != kind && (f.second <= BY_HAND || f.first in relations && kind in relations && values.any { it.second == f.second }) }
        return Filter.Facet(name, values + same, negate)
    }

    /** The word as written, then without prefix letters. */
    private fun variants(text: String): List<String> {
        val out = mutableListOf(text)
        if (text.startsWith("שב") && text.length > 5) out += text.substring(2)
        for (p in prefixes) if (text.length > p.length + 1 && text.startsWith(p)) out += text.substring(p.length)
        // "בגליל" is written without the article of "הגליל".
        if (text.length > 3 && (text[0] == 'ב' || text[0] == 'ל')) out += "ה" + text.substring(1)
        return out.distinct()
    }

    /** The closest categories by spelling. Never empty: when nothing is similar, the most common kinds of questions. */
    private fun suggest(tokens: List<String>): List<Category> {
        val close = similar(tokens)
        if (close.size >= BUTTONS) return close
        // Badly read words: compare whole words by letters that look alike.
        val words = tokens.filter { it.length >= 3 && it !in stopWords }
        val far = names.asSequence().filter { it.tokens.size == 1 && it.category !in close }.mapNotNull { n ->
            val limit = n.norm.length * 0.45f
            val d = words.minOfOrNull { Corrector.distance(it, n.norm, limit) } ?: return@mapNotNull null
            if (d <= limit) n.category to d / n.norm.length else null
        }.sortedBy { it.second }.map { it.first }.distinct().take(BUTTONS - close.size).toList()
        return (close + far + common).distinct().take(BUTTONS)
    }

    private val common: List<Category> by lazy { commonKeys.mapNotNull { k -> categories.firstOrNull { it.key == k } } }

    private fun similar(tokens: List<String>): List<Category> {
        val words = tokens.flatMap { variants(it) }.filter { it.length >= 3 && it !in stopWords }
        if (words.isEmpty()) return emptyList()
        val score = HashMap<Category, Float>()
        for (name in names) {
            var s = 0f
            for (t in name.tokens) for (w in words) {
                if (t == w) s = maxOf(s, 3f / name.tokens.size + 1f)
                else if (t.length >= 4 && w.length >= 4 && (t.startsWith(w) || w.startsWith(t))) s = maxOf(s, 1.5f / name.tokens.size)
                else if (t.length >= 5 && HebrewText.distance(t, w, 2) <= 2) s = maxOf(s, 1f / name.tokens.size)
            }
            if (s > 0f) score[name.category] = maxOf(score[name.category] ?: 0f, s)
        }
        return score.entries.sortedWith(compareByDescending<Map.Entry<Category, Float>> { it.value }.thenByDescending { it.key.size })
            .take(BUTTONS).map { it.key }
    }

    private companion object {
        const val BIG_FACET = 12000
        val commonKeys = listOf("country", "city", "film", "animal")
        const val ISRAEL = 801

        // Scores of a proposal. Chosen by trying values on questions_dev.txt.
        const val MAX_CANDIDATES = 10
        const val MODEL_ONLY = 5
        const val MODEL_WEIGHT = 6f
        const val NO_WORDS = 0.1f
        const val WORD = 0.35f
        const val DOUBT = 0.35f
        const val LATER = 0.4f
        const val UNKNOWN = 0.45f
        const val CONDITION = 0.05f
        const val TWIN = 0.25f
        const val HINTED = 0.25f

        /** Values of [Kind.GROUP] for the parts of Israel: AREAS in build_db.py. */
        const val AREAS = -100
        const val LAST_AREA = -199

        /** Lists written by hand in extra.py have values from here down. */
        const val BY_HAND = -1000
        private val people = setOf(Kind.PERFORMER, Kind.DIRECTOR, Kind.AUTHOR, Kind.COMPOSER, Kind.CREATOR, Kind.CAST)

        /** General category to the same category in Israel. */
        private val homes = mapOf(
            "city" to "city_il", "mountain" to "mountain_il", "river" to "stream_il", "street" to "street_il", "singer" to "singer_il", "band" to "band_il", "actor" to "actor_il",
            "tv" to "tv_il", "film" to "film_il", "song" to "song_il", "author" to "author_il", "company" to "company_il", "newspaper" to "newspaper_il", "football_club" to "football_club_il",
            "footballer" to "footballer_il", "comedian" to "comedian_il", "journalist" to "journalist_il", "person" to "israeli", "party" to "party_il", "dish" to "dish_il",
        )
        const val FUZZY = 0.6f
        private val vague = setOf("משהו", "דבר", "דברים", "מה")
        const val LEARNED = 2f

        /** The model alone decides only when it is this sure, and this much surer than about any other category. */
        const val MODEL_SURE = 0.9f
        const val MODEL_MARGIN = 0.1f
        const val BUTTONS = 4

        private val endings = listOf("יות", "ים", "ות", "ית", "אי", "ת", "ה", "י")

        /** Opening words: they say that an answer is wanted, not which one. */
        val leadWords = setOf(
            "תנו", "תן", "תני", "כתבו", "כתוב", "כתבי", "רשמו", "רשום", "רשמי", "ציינו", "ציין", "צייני", "הזינו", "הזן", "אמרו", "אמור", "מצאו", "מצא", "מצאי", "חשבו", "חשוב",
            "נסו", "למצוא", "הביאו", "הבא", "נקבו", "נקוב", "תגידו", "תגיד", "תכתבו", "תכתוב", "תרשמו", "תנקבו", "ענו", "הקלידו", "הקלד", "נחשו", "בחרו", "השלימו", "זכרו", "היזכרו", "אתם", "מכירים",
            "לנו", "לי", "את", "שם", "שמו", "שמה", "שמם", "שמות", "בשם", "בשמו", "בשמה", "שמותיהם", "השם", "של", "אחד", "אחת", "על", "מה", "מהו", "מהי", "מהם", "מהן", "מי", "מיהו", "מיהי", "איזה", "איזו", "אילו",
            "באיזה", "באיזו", "באילו", "הוא", "היא", "הם", "הן", "היה", "הייתה", "היתה", "היו", "יש", "עוד", "דוגמה", "דוגמא", "לדוגמה", "דוגמאות", "אנא", "נא", "עכשיו", "השאלה", "שאלה",
            "תשובה", "נדירה", "מישהו", "מישהי", "אדם", "משהו", "שהוא", "שהיא", "שהיה", "שהייתה", "כל", "כלשהו", "כלשהי", "סוג", "סוגי", "סוגים", "מין", "מיני", "זן", "זני", "ל", "ב", "מ", "ה", "קוראים", "נקרא", "נקראת",
        )
        val israelWords = setOf(
            "ישראל", "בישראל", "מישראל", "הישראלי", "הישראלית", "ישראלי", "ישראלית", "ישראלים", "ישראליות", "בארץ", "הארץ", "מהארץ", "בארץ ישראל", "ארץ ישראל", "ארצנו", "בארצנו", "אצלנו",
            "אצלנו בארץ", "במדינת ישראל", "מדינת ישראל", "בתחומי ישראל",
        )
        private val sizeWords = setOf("גבוה", "גבוהה", "גבוהים", "גבוהות", "ארוך", "ארוכה", "ארוכים", "גובה", "אורך", "גובהו", "אורכו", "גובהה", "נמוך", "נמוכים", "קצר", "אוכלוסייה", "אוכלוסיה")
        private val eventWords = setOf(
            "קיבלה", "שקיבלה", "שקיבלו", "עצמאות", "עצמאית", "הפכה", "שהפכה", "לעצמאית", "שזכתה", "לעצמאות", "שהתרחש", "שהתרחשה", "שהתרחשו", "שהתקיים", "שהתקיימה", "שהתקיימו", "שפרצה", "שפרץ",
            "שנבנה", "שנבנתה", "שנבנו", "שהושלם", "שפורסם", "שפורסמה", "שפורסמו", "שיצאו", "ששודר", "ששודרה", "ששודרו", "שעלתה", "שעלה", "שהומצא", "שהומצאה", "שהוקמו", "שנוסדו", "שנכתב", "שנכתבה",
            "שפעל", "שפעלה", "שפעלו", "פעל", "פעלה", "פעלו", "פעיל", "פעילה", "שחיו", "חיו", "שהוציא", "שהוציאה", "שנוצר", "שנוצרה", "שהופיע", "שהופיעה", "שהוכרזה", "שהתחיל", "שהתחילה",
        )
        /** "מאכל מהמטבח ההודי" is "מאכל הודי". */
        private val cuisine = Regex(" (?:של |מ|ב|מן )?ה?מטבח ה(?=\\S)")
        private val filler = setOf("נמצא", "נמצאת", "נמצאים", "נמצאות", "שייך", "שייכת", "שייכים", "ששייכת", "של", "את", "הוא", "היא", "הם", "הן", "ב", "מ", "ל", "ה", "ש")
        private val needsMore = setOf("שגובל", "שגובלת", "שזכה", "שזכתה", "בכיכוב", "בבימוי", "ששיחק", "ששיחקה")
        private val shownHints = setOf("של", "מאת", "בבימוי", "בכיכוב", "עם", "בצבע", "שביים")
        private val clauseWords = setOf("עם", "בלי", "ללא", "של", "ליד", "מתוך", "אחרי", "לפני", "בין", "לא", "או", "כמו", "בזמן", "על", "מעל", "מתחת")
        private val prizes = mapOf("nobel" to "פרס נובל", "israel_prize" to "פרס ישראל", "oscar_actor" to "פרס אוסקר", "minister_il" to "שר")
        private val relations = setOf(
            Kind.CONFLICT, Kind.PARTOF, Kind.RANGE, Kind.MEMBER, Kind.LABEL, Kind.MAKER, Kind.NETWORK, Kind.CREATOR, Kind.FOUNDER, Kind.WORK, Kind.REGION, Kind.OCCUPATION, Kind.FIELD, Kind.GENRE,
        )
        val prefixes = listOf("ב", "ה", "מ", "ל", "ש", "ו", "כ", "שב", "מה", "שה", "וה", "בה", "לה", "שמ", "של")
        val placeKinds = listOf(Kind.COUNTRY, Kind.CONTINENT, Kind.GROUP, Kind.REGION, Kind.WATER, Kind.WORK, Kind.TEAM, Kind.LEAGUE)
        val general = listOf(
            Kind.COUNTRY, Kind.CONTINENT, Kind.GROUP, Kind.COLOR, Kind.GENRE, Kind.REGION, Kind.WATER, Kind.LANG, Kind.AWARD, Kind.TEAM,
            Kind.LEAGUE, Kind.SPORT, Kind.INSTRUMENT, Kind.DIRECTOR, Kind.AUTHOR, Kind.PERFORMER, Kind.COMPOSER, Kind.CREATOR,
            Kind.MAKER, Kind.WORK, Kind.CAST, Kind.OCCUPATION, Kind.OFFICE, Kind.PARTY, Kind.NETWORK,
        )
        private val made = listOf(Kind.DIRECTOR, Kind.AUTHOR, Kind.PERFORMER, Kind.COMPOSER, Kind.CREATOR, Kind.MAKER, Kind.NETWORK, Kind.LABEL, Kind.COUNTRY, Kind.CONTINENT)
        private val border = listOf(Kind.BORDER)
        private val award = listOf(Kind.AWARD)
        private val played = listOf(Kind.TEAM, Kind.WORK, Kind.LEAGUE, Kind.SPORT)
        private val place = listOf(Kind.COUNTRY, Kind.CONTINENT, Kind.GROUP, Kind.REGION, Kind.WATER)
        private val language = listOf(Kind.LANG, Kind.GROUP)
        val hints: Map<String, List<Int>> = buildMap {
            for (w in listOf("זכה", "זכתה", "זוכה", "זוכת", "זכו", "קיבל", "קיבלה", "קיבלו", "זוכי")) { put(w, award); put("ש$w", award) }
            for (w in listOf("שיחק", "שיחקה", "משחק", "משחקת", "שיחקו", "השתתף", "השתתפה", "השתתפו", "הופיע", "הופיעה", "הופיעו")) { put(w, played); put("ש$w", played) }
            for (w in listOf("של", "מאת", "שכתב", "שכתבה", "כתב", "שיצר", "שיצרה", "שהלחין", "ששר", "ששרה", "שביצע", "שביצעה")) put(w, made)
            for (w in listOf("בבימוי", "שביים", "שביימה", "בבימויו")) put(w, listOf(Kind.DIRECTOR))
            for (w in listOf("בכיכוב", "בכיכובו", "בכיכובה", "עם")) put(w, listOf(Kind.CAST, Kind.PERFORMER, Kind.MEMBER))
            for (w in listOf("נמצא", "נמצאת", "שוכן", "שוכנת", "ממוקם", "ממוקמת", "הנמצא", "הנמצאת", "זורם", "שזורם", "הזורם")) { put(w, place); put("ש$w", place) }
            for (w in listOf("מדברים", "דוברי", "דוברת", "דובר", "דוברים", "דוברות", "השפה", "שפה", "שפת")) { put(w, language); put("ש$w", language); put("ה$w", language) }
            for (w in listOf("גובל", "גובלת", "גובלים", "גובלות", "שכנה", "שכנות", "שכן", "גבול", "נושקת")) { put(w, border); put("ש$w", border); put("ה$w", border) }
            for (w in listOf("מהסדרה", "בסדרה", "הסדרה", "מהסרט", "בסרט", "הסרט", "מהספר", "בספר")) put(w, listOf(Kind.WORK))
            for (w in listOf("בצבע", "צבעו", "צבעה", "שצבעו", "שצבעה", "הצבע")) put(w, listOf(Kind.COLOR))
            for (w in listOf("המטבע", "מטבע", "שהמטבע", "משתמשים")) put(w, listOf(Kind.CURRENCY))
            for (w in listOf("שנולד", "שנולדה", "נולד", "נולדה", "יליד", "ילידת", "ילידי")) put(w, listOf(Kind.COUNTRY, Kind.BIRTHPLACE, Kind.CONTINENT))
            for (w in listOf("שייצג", "שייצגה", "שייצגו", "ייצג", "ייצגה", "ייצגו")) put(w, listOf(Kind.PARTICIPANT, Kind.COUNTRY))
            for (w in listOf("שמנגן", "שמנגנת", "מנגן", "מנגנת")) put(w, listOf(Kind.INSTRUMENT))
            for (w in listOf("שייסד", "שהקים", "ממפלגת", "במפלגת", "חבר", "חברת", "חברה", "חברי", "שחבר", "שחברה")) put(w, listOf(Kind.PARTY, Kind.GROUP, Kind.MEMBER, Kind.LABEL, Kind.TEAM))
        }
        val negations = setOf("לא", "שלא", "אינה", "אינו", "שאינה", "שאינו", "שאיננה", "שאיננו", "חוץ", "מלבד", "למעט")
        val stopWords = setOf(
            "של", "עם", "את", "או", "גם", "הוא", "היא", "הם", "הן", "אשר", "שהוא", "שהיא", "שהם", "על", "אל", "כל", "אחד", "אחת", "יש", "שיש",
            "לו", "לה", "בו", "בה", "שיש לו", "שם", "שמו", "שמה", "ששמו", "ששמה", "ידוע", "ידועה", "ידועים", "מפורסם", "מפורסמת", "מפורסמים",
            "נמצא", "נמצאת", "שנמצא", "שנמצאת", "הנמצא", "הנמצאת", "בעולם", "העולם", "מהעולם", "כלשהו", "כלשהי", "מסוים", "מסוימת", "ב", "ה", "מ", "ל", "ש",
            "פעם", "רשמית", "הרשמית", "רשמי", "הרשמי", "שלה", "שלו", "שלהם", "שלהן", "מהסדרה", "הסדרה", "מהסרט", "הסרט", "מהספר", "בספר", "אי פעם", "בפרס", "פרס", "הפרס", "שהיה", "שהיתה", "שהייתה", "היה", "הייתה", "היתה", "שהיו", "היו", "מתוך", "מן", "אמיתי", "אמיתית",
            "מוכר", "מוכרת", "מוכרים", "גדול", "גדולה", "כמו", "שנת", "בשנת", "משנת", "בשנים", "מאז", "שיצא", "שיצאה", "יצא", "יצאה", "שהוקם", "שהוקמה",
            "הוקם", "הוקמה", "שנוסד", "שנוסדה", "עדיין", "שעדיין", "כיום", "היום", "שקיים", "שקיימת", "קיים", "קיימת", "שחי", "שחיה", "חי", "חיה", "בחיים",
            "שמת", "מת", "מתה", "שמתה", "שנפטר", "שנפטרה", "נפטר", "נפטרה", "שיחק", "ששיחק", "ששיחקה", "בסרט", "בסדרה", "בקבוצת", "בקבוצה", "בנבחרת", "סוג", "כלשהם",
            "מישהו", "מישהי", "דבר", "משהו", "ששייך", "ששייכת", "שייך", "שייכת", "שמגיע", "שמגיעה", "המגיע", "שמוצאו", "שמוצאה", "שמקורו", "שמקורה", "אותיות", "אות",
            "באות", "מילה", "מילים", "תושבים", "עולמי", "עולמית", "בינלאומי", "בינלאומית", "נחשב", "נחשבת", "בסרטו", "בז", "היבשת", "ביבשת", "יבשת", "מיבשת", "מדינת", "במדינת", "ממדינת", "השם", "שהשם", "הפרטי", "שבו", "שבה", "שבהם", "שבהן", "ששמם", "ששמן", "שמם", "שמן", "להן", "להם", "שיש להן", "שישנם",
            "שנמצאים", "שנמצאות", "הנמצאים", "הנמצאות", "נמצאים", "נמצאות", "שוכן", "שוכנת", "ששוכן", "ששוכנת", "ששוכנים", "ששוכנות", "ידועות", "מפורסמות", "מוכרות", "אנשים", "מגיע", "מגיעה", "שמגיעים",
            "שמוכר", "שמופיע", "שמופיעה", "שמופיעים", "המופיע", "המופיעה", "בשם", "שנקרא", "שנקראת", "ועד", "בכלל", "לפחות", "כלשהן", "שמשתתף", "ששיחקו", "ששחקו", "שחקה", "שהופיע", "שהופיעה", "שהופיעו", "הופיע", "הופיעה",
        )
        val skippable = setOf("אחד", "אחת", "סוג", "של", "סוגים", "איזה", "איזו", "כל", "עוד", "לפחות", "דוגמה", "דוגמא", "ל", "מפורסם", "מוכר", "ידוע")
        val deathWords = setOf("שמת", "שמתה", "שנפטר", "שנפטרה", "המנוח", "מנוח", "מת", "נפטר")
        val aliveWords = setOf("שחי", "שחיה", "בחיים", "שעדיין", "חי")
        val personKeys = setOf("person", "israeli", "nobel", "israel_prize", "roman_emperor", "us_president", "nba_player", "president_il", "ramatkal", "oscar_actor", "tanna")
    }
}
