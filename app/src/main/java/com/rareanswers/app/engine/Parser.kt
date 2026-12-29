package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.QuestionDetector
import java.util.concurrent.ConcurrentHashMap

/** Turns a Hebrew question into a category plus filters. */
class Parser(private val sql: Sql) {
    private class Name(val norm: String, val tokens: List<String>, val category: Category, val gender: Int?)

    val categories: List<Category> = sql.query("SELECT id, key, name, grp, size, classes FROM category") {
        Category(it.int(0), it.string(1), it.string(2), it.string(3), it.int(4), it.string(5).split(' ').filter(String::isNotEmpty))
    }
    private val byId = categories.associateBy { it.id }
    private val names: List<Name> = sql.query("SELECT norm, cat, gender FROM cat_name") {
        val norm = it.string(0)
        Name(norm, norm.split(' '), byId.getValue(it.int(1)), it.intOrNull(2))
    }
    // "שיר" is a song before it is a poem: the bigger category comes first.
    private val byNorm: Map<String, List<Name>> = names.sortedByDescending { it.category.size }.groupBy { it.norm }
    private val bySound: Map<String, List<Name>> = names.groupBy { n -> n.tokens.joinToString(" ", transform = ::sound) }
    private val maxNameTokens = names.maxOf { it.tokens.size }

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
        val hit = findCategory(tokens, fuzzy = false) ?: return 0f
        if (hit.start > 0) return 0f
        return 0.6f + 0.4f * hit.count / tokens.size
    }

    /** Repairs recognition mistakes. Built once: it holds thousands of words. */
    val corrector: Corrector by lazy { Corrector(vocabulary) }

    /** @param suggest false when only the meaning matters: finding similar categories takes time. */
    fun parse(question: String, suggest: Boolean = true): Understanding {
        val norm = HebrewText.normalize(question)
        var text = " " + norm.substring(QuestionDetector.cueLength(norm)).trim() + " "
        if (text.isBlank()) text = " $norm "
        val filters = mutableListOf<Filter>()
        val years = mutableListOf<Pair<Int, Int>>()
        text = PatternFilters.extract(text, filters, years)

        val tokens = text.trim().split(' ').filter { it.isNotEmpty() }.toMutableList()
        val exact = findCategory(tokens, fuzzy = false)
        val hit = exact ?: findCategory(tokens, fuzzy = true)
        var category = hit?.name?.category
        var gender = hit?.name?.gender
        var base: Filter.Facet? = null
        val rest: MutableList<String>
        if (hit != null) {
            rest = (tokens.subList(0, hit.start) + tokens.subList(hit.start + hit.count, tokens.size)).toMutableList()
            // "זמר או זמרת", "שחקן/שחקנית": both genders are fine.
            val at = hit.start
            val next = rest.getOrNull(at)?.let { if (it == "או") rest.getOrNull(at + 1) else it }
            val twin = next?.let { byNorm[it] }?.firstOrNull { it.category == category }
            if (twin != null) {
                gender = null
                if (rest[at] == "או") rest.removeAt(at)
                rest.removeAt(at)
            }
        } else {
            rest = tokens
            base = findBase(rest)
        }
        gender?.let { filters += Filter.Gender(it) }

        // A verb decides what a year talks about.
        val person = category == null || isPerson(category)
        val field = when {
            tokens.any { it.startsWith("נולד") || it.startsWith("שנולד") || it == "יליד" || it == "ילידת" || it == "ילידי" } -> YearField.BIRTH
            tokens.any { it in deathWords } -> YearField.DEATH
            person && category != null -> YearField.ACTIVE
            else -> YearField.MADE
        }
        years.forEach { filters += Filter.Years(field, it.first, it.second) }
        if (person && years.isEmpty()) {
            if (tokens.any { it in deathWords }) filters += Filter.Alive(false)
            if (tokens.any { it in aliveWords }) filters += Filter.Alive(true)
        }

        val unknown = mutableListOf<String>()
        if (category != null || base != null) findFacets(rest, category, base, filters, unknown) else unknown += rest

        // "חומר גלם" is not "חומש": one word that only looks similar needs the rest to be clear.
        if (exact == null && hit?.count == 1 && unknown.isNotEmpty()) {
            return Understanding(
                question = question, category = null, base = null, filters = emptyList(), unknown = tokens, coverage = 0f,
                suggestions = (listOfNotNull(category) + (if (suggest) suggest(tokens, category) else emptyList())).take(3),
            )
        }

        // "בירה" is a capital and a drink: offer the other meaning as a button.
        val twins = hit?.let { h -> byNorm[h.name.norm].orEmpty().map { it.category }.filter { it != category }.distinct() }.orEmpty()
        val total = maxOf(1, tokens.size)
        return Understanding(
            question = question,
            category = category,
            base = base,
            filters = filters,
            unknown = unknown,
            coverage = 1f - unknown.size.toFloat() / total,
            suggestions = if ((category == null && base == null) || unknown.isNotEmpty()) (listOfNotNull(category) + (if (suggest) suggest(tokens, category) else emptyList())).take(3) else if (twins.isNotEmpty()) (listOfNotNull(category) + twins).take(3) else emptyList(),
        )
    }

    /** The question restarted with a category that the user picked from the quick buttons. */
    fun parseAs(question: String, category: Category): Understanding {
        val u = parse(question)
        if (u.category == category) return u.copy(suggestions = emptyList())
        val again = parse(category.name + " " + u.unknown.joinToString(" "))
        return again.copy(
            question = question, category = category, base = null, suggestions = emptyList(),
            filters = (u.filters.filter { it !is Filter.Gender || isPerson(category) } + again.filters).distinct(),
        )
    }

    fun isPerson(c: Category) = c.classes.any { it.startsWith("P106:") } || c.key in personKeys

    private class Hit(val name: Name, val start: Int, val count: Int)

    private fun findCategory(tokens: List<String>, fuzzy: Boolean): Hit? {
        // The category is normally the first thing after "תנו שם של". Later positions are a fallback.
        for (start in 0 until minOf(tokens.size, 4)) {
            if (start > 0 && tokens[start - 1] !in skippable) break
            for (n in minOf(maxNameTokens, tokens.size - start) downTo 1) {
                val span = tokens.subList(start, start + n)
                val found = if (fuzzy) fuzzyName(span) else {
                    val joined = span.joinToString(" ")
                    byNorm[joined]?.first() ?: byNorm[dropArticle(joined)]?.first() ?: byNorm[span.joinToString(" ", transform = ::dropArticle)]?.first()
                        // "שחקן כדורגאל" must not stop at "שחקן".
                        ?: if (n > 1) bySound[span.joinToString(" ", transform = ::sound)]?.first() else null
                }
                if (found != null) return Hit(found, start, n)
            }
        }
        return null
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
        var hint: List<Int> = emptyList()
        var negate = false
        var lastFacetEnd = -1
        while (i < rest.size) {
            val word = rest[i]
            // "עם גבול עם צרפת": the specific word stays in charge.
            hints[word]?.let { if (hint.isEmpty() || word !in stopWords) hint = it }
            if (word in negations) {
                negate = true
                i++
                continue
            }
            var matched = false
            for (n in minOf(6, rest.size - i) downTo 1) {
                val span = rest.subList(i, i + n)
                if (n == 1 && word in stopWords) break
                if (span.last() in stopWords && n > 1 && span.last().length <= 3) continue
                val f = facet(span, category, base, hint, negate) ?: continue
                val previous = filters.lastOrNull() as? Filter.Facet
                if (previous != null && rest.getOrNull(i - 1) == "או" && lastFacetEnd == i - 1) {
                    filters[filters.lastIndex] = Filter.Facet(previous.text + " או " + f.text, previous.values + f.values, previous.negate)
                } else {
                    filters += f
                }
                i += n
                lastFacetEnd = i
                matched = true
                break
            }
            if (matched) {
                negate = false
                hint = emptyList()
                continue
            }
            if (word !in stopWords && word !in hints && category?.let { nameWord(word, it) } != true) unknown += word
            i++
        }
    }

    /** Repeats of the category itself ("שחקן קולנוע ... שחקן") carry no new information. */
    private fun nameWord(word: String, category: Category): Boolean =
        byNorm[word]?.any { it.category == category } == true || byNorm[dropArticle(word)]?.any { it.category == category } == true

    private fun facet(span: List<String>, category: Category?, base: Filter.Facet?, hint: List<Int>, negate: Boolean): Filter.Facet? {
        val text = span.joinToString(" ")
        if (HebrewText.hebrewLetters(text) < 2 && text.none { it.isLetterOrDigit() }) return null
        val variants = variants(text)
        val known = lookup(variants)
        for (variant in variants) {
            val found = known[variant] ?: continue
            choose(variant, found, category, base, hint, text.startsWith("ב"), negate)?.let { return it }
        }
        if (known.isEmpty() && span.size == 1 && text.length >= 5) {
            val close = variants.filter { it.length >= 4 }.flatMap(::closeFacets).distinct()
            for ((name, found) in close.groupBy({ it.first }, { it.second to it.third })) {
                choose(name, found, category, base, hint, text.startsWith("ב"), negate)?.let { return it }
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
        return Filter.Facet(name, byKind.getValue(kind).map { it.first }, negate)
    }

    /** The word as written, then without prefix letters. */
    private fun variants(text: String): List<String> {
        val out = mutableListOf(text)
        for (p in prefixes) if (text.length > p.length + 1 && text.startsWith(p)) out += text.substring(p.length)
        // "בגליל" is written without the article of "הגליל".
        if (text.length > 3 && (text[0] == 'ב' || text[0] == 'ל')) out += "ה" + text.substring(1)
        return out.distinct()
    }

    /** The closest categories. Never empty: when nothing is similar, the most common kinds of questions. */
    private fun suggest(tokens: List<String>, current: Category?): List<Category> {
        val close = similar(tokens, current)
        if (close.size >= 3) return close
        // Badly read words: compare whole words by letters that look alike.
        val words = tokens.filter { it.length >= 3 && it !in stopWords }
        val far = names.asSequence().filter { it.tokens.size == 1 && it.category != current && it.category !in close }.mapNotNull { n ->
            val limit = n.norm.length * 0.45f
            val d = words.minOfOrNull { Corrector.distance(it, n.norm, limit) } ?: return@mapNotNull null
            if (d <= limit) n.category to d / n.norm.length else null
        }.sortedBy { it.second }.map { it.first }.distinct().take(3 - close.size).toList()
        return (close + far + common.filter { it != current }).distinct().take(3)
    }

    private val common: List<Category> by lazy { commonKeys.mapNotNull { k -> categories.firstOrNull { it.key == k } } }

    private fun similar(tokens: List<String>, current: Category?): List<Category> {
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
            if (s > 0f && name.category != current) score[name.category] = maxOf(score[name.category] ?: 0f, s)
        }
        return score.entries.sortedWith(compareByDescending<Map.Entry<Category, Float>> { it.value }.thenByDescending { it.key.size })
            .take(3).map { it.key }
    }

    private companion object {
        const val BIG_FACET = 12000
        val commonKeys = listOf("country", "city", "film")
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
            for (w in listOf("זכה", "זכתה", "זוכה", "זוכת", "זכו", "קיבל", "קיבלה", "זוכי")) { put(w, award); put("ש$w", award) }
            for (w in listOf("שיחק", "שיחקה", "משחק", "משחקת", "שיחקו", "השתתף", "השתתפה")) { put(w, played); put("ש$w", played) }
            for (w in listOf("של", "מאת", "שכתב", "שכתבה", "כתב", "שיצר", "שיצרה", "שהלחין", "ששר", "ששרה", "שביצע", "שביצעה")) put(w, made)
            for (w in listOf("בבימוי", "שביים", "שביימה", "בבימויו")) put(w, listOf(Kind.DIRECTOR))
            for (w in listOf("בכיכוב", "בכיכובו", "בכיכובה", "עם")) put(w, listOf(Kind.CAST, Kind.PERFORMER, Kind.MEMBER))
            for (w in listOf("נמצא", "נמצאת", "שוכן", "שוכנת", "ממוקם", "ממוקמת", "הנמצא", "הנמצאת", "זורם", "שזורם", "הזורם")) { put(w, place); put("ש$w", place) }
            for (w in listOf("מדברים", "דוברי", "דוברת", "דובר", "דוברים", "השפה", "שפה", "שפת")) { put(w, language); put("ש$w", language); put("ה$w", language) }
            for (w in listOf("גובל", "גובלת", "שכנה", "שכן", "גבול", "נושקת")) { put(w, border); put("ש$w", border); put("ה$w", border) }
            for (w in listOf("מהסדרה", "בסדרה", "הסדרה", "מהסרט", "בסרט", "הסרט", "מהספר", "בספר")) put(w, listOf(Kind.WORK))
            for (w in listOf("בצבע", "צבעו", "צבעה", "שצבעו", "שצבעה", "הצבע")) put(w, listOf(Kind.COLOR))
            for (w in listOf("המטבע", "מטבע", "שהמטבע", "משתמשים")) put(w, listOf(Kind.CURRENCY))
            for (w in listOf("שנולד", "שנולדה", "נולד", "נולדה", "יליד", "ילידת", "ילידי")) put(w, listOf(Kind.COUNTRY, Kind.BIRTHPLACE, Kind.CONTINENT))
            for (w in listOf("שמנגן", "שמנגנת", "מנגן", "מנגנת")) put(w, listOf(Kind.INSTRUMENT))
            for (w in listOf("שייסד", "שהקים", "ממפלגת", "במפלגת", "חבר", "חברת", "חברה")) put(w, listOf(Kind.PARTY, Kind.GROUP, Kind.MEMBER, Kind.TEAM))
        }
        val negations = setOf("לא", "שלא", "אינה", "אינו", "שאינה", "שאינו", "שאיננה", "שאיננו", "חוץ", "מלבד", "למעט")
        val stopWords = setOf(
            "של", "עם", "את", "או", "גם", "הוא", "היא", "הם", "הן", "אשר", "שהוא", "שהיא", "שהם", "על", "אל", "כל", "אחד", "אחת", "יש", "שיש",
            "לו", "לה", "בו", "בה", "שיש לו", "שם", "שמו", "שמה", "ששמו", "ששמה", "ידוע", "ידועה", "ידועים", "מפורסם", "מפורסמת", "מפורסמים",
            "נמצא", "נמצאת", "שנמצא", "שנמצאת", "הנמצא", "הנמצאת", "בעולם", "העולם", "מהעולם", "כלשהו", "כלשהי", "מסוים", "מסוימת", "ב", "ה", "מ", "ל", "ש",
            "אי", "פעם", "רשמית", "הרשמית", "רשמי", "הרשמי", "שלה", "שלו", "שלהם", "שלהן", "מהסדרה", "הסדרה", "מהסרט", "הסרט", "מהספר", "בספר", "אי פעם", "בפרס", "פרס", "הפרס", "שהיה", "שהיתה", "שהייתה", "היה", "הייתה", "היתה", "שהיו", "היו", "מתוך", "מן", "אמיתי", "אמיתית",
            "מוכר", "מוכרת", "מוכרים", "גדול", "גדולה", "כמו", "שנת", "בשנת", "משנת", "בשנים", "מאז", "שיצא", "שיצאה", "יצא", "יצאה", "שהוקם", "שהוקמה",
            "הוקם", "הוקמה", "שנוסד", "שנוסדה", "עדיין", "שעדיין", "כיום", "היום", "שקיים", "שקיימת", "קיים", "קיימת", "שחי", "שחיה", "חי", "חיה", "בחיים",
            "שמת", "מת", "מתה", "שמתה", "שנפטר", "שנפטרה", "נפטר", "נפטרה", "שיחק", "ששיחק", "ששיחקה", "בסרט", "בסדרה", "בקבוצת", "בקבוצה", "בנבחרת", "סוג", "כלשהם",
            "מישהו", "מישהי", "דבר", "משהו", "ששייך", "ששייכת", "שייך", "שייכת", "שמגיע", "שמגיעה", "המגיע", "שמוצאו", "שמוצאה", "שמקורו", "שמקורה", "אותיות", "אות",
            "באות", "מילה", "מילים", "תושבים", "עולמי", "עולמית", "בינלאומי", "בינלאומית", "נחשב", "נחשבת", "בסרטו", "בז", "היבשת", "ביבשת", "יבשת", "מיבשת", "מדינת", "במדינת", "ממדינת",
        )
        val skippable = setOf("אחד", "אחת", "סוג", "של", "סוגים", "איזה", "איזו", "כל", "עוד", "לפחות", "דוגמה", "דוגמא", "ל", "מפורסם", "מוכר", "ידוע")
        val deathWords = setOf("שמת", "שמתה", "שנפטר", "שנפטרה", "שנהרג", "שנהרגה", "שנרצח", "שנרצחה", "המנוח", "מנוח", "מת", "נפטר")
        val aliveWords = setOf("שחי", "שחיה", "בחיים", "שעדיין", "חי")
        val personKeys = setOf("person", "israeli", "nobel", "israel_prize", "roman_emperor", "us_president", "nba_player", "president_il", "ramatkal", "oscar_actor", "tanna")
    }
}
