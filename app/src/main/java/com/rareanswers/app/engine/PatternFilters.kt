package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText

/** Filters that have a fixed shape in the question: letters, length, years, population and size. */
internal object PatternFilters {
    private val letterNames = mapOf(
        "אלף" to 'א', "בית" to 'ב', "גימל" to 'ג', "דלת" to 'ד', "הא" to 'ה', "וו" to 'ו', "ויו" to 'ו', "זין" to 'ז', "חית" to 'ח',
        "טית" to 'ט', "יוד" to 'י', "כף" to 'כ', "למד" to 'ל', "מם" to 'מ', "נון" to 'נ', "סמך" to 'ס', "עין" to 'ע', "פא" to 'פ',
        "צדי" to 'צ', "צדיק" to 'צ', "קוף" to 'ק', "ריש" to 'ר', "שין" to 'ש', "תו" to 'ת', "תיו" to 'ת',
    )
    private val numbers = mapOf(
        "אחת" to 1, "אחד" to 1, "שתי" to 2, "שתיים" to 2, "שני" to 2, "שלוש" to 3, "שלושה" to 3, "ארבע" to 4, "ארבעה" to 4, "חמש" to 5,
        "חמישה" to 5, "שש" to 6, "שישה" to 6, "שבע" to 7, "שבעה" to 7, "שמונה" to 8, "תשע" to 9, "תשעה" to 9, "עשר" to 10, "עשרה" to 10,
    )
    private val decades = mapOf(
        "העשרים" to 1920, "השלושים" to 1930, "הארבעים" to 1940, "החמישים" to 1950, "השישים" to 1960, "השבעים" to 1970,
        "השמונים" to 1980, "התשעים" to 1990, "האלפיים" to 2000,
    )
    private val centuries = mapOf(
        "העשרים" to 20, "התשע עשרה" to 19, "השמונה עשרה" to 18, "השבע עשרה" to 17, "השש עשרה" to 16, "החמש עשרה" to 15,
        "העשרים ואחת" to 21, "ה עשרים" to 20,
    )
    private const val NUM = "(\\d+|${"אחת|אחד|שתי|שתיים|שני|שלושה|שלוש|ארבעה|ארבע|חמישה|חמש|שישה|שש|שבעה|שבע|שמונה|תשעה|תשע|עשרה|עשר"})"
    private const val LETTER = "(?:ה?אותיות |ה?אות |ב?אות |ב )?(?:ה)?ב?(${"אלף|בית|גימל|דלת|הא|ויו|וו|זין|חית|טית|יוד|כף|למד|מם|נון|סמך|עין|פא|צדיק|צדי|קוף|ריש|שין|תיו|תו"}|ב[א-ת]|[א-ת])"
    private const val WHAT = "(?:ה?שם |שמו |שמה |שמם |ששמו |ששמה )?"

    private val starts = Regex(" $WHAT(?:ש|ה|וש|וה|ו)?(?:מתחיל|פותח|מתחילה|פותחת|מתחילים|מתחילות|נפתח|נפתחת|השם מתחיל|שמו מתחיל|שמה מתחיל)(?: שמו| שמה)?(?: עם)? $LETTER(?= )")
    private val ends = Regex(" $WHAT(?:ש|ה|וש|וה|ו)?(?:מסתיים|מסתיימת|מסתיימים|מסתיימות|נגמר|נגמרת|נגמרים|נגמרות|מסיים|מסיימת)(?: שמו| שמה)?(?: עם)? $LETTER(?= )")
    private val without = Regex(" (?:בלי|ללא|שאין בו|שאין בה|שאין בשמו|שאין בשמה|שלא מכילה|שלא מכיל|לא מכיל|לא מכילה) (?:את )?(?:ה)?אות (${"[א-ת]"})(?= )")
    private val contains = Regex(" (?:שיש בו|שיש בה|שיש בשמו|שיש בשמה|שמכיל|שמכילה|המכיל|המכילה|מכיל|מכילה|שכולל|שכוללת|עם|הכולל|הכוללת|ובו|ובה)(?: את)? האות ([א-ת])(?= )")
    private val bareLetter = Regex(" (?:ב|על ה|עם ה)אות ([א-ת])(?= )")
    private val lengthMore = Regex(" (?:(?:בת|בן|בעל|בעלת|עם|של|ש?יש ב\\S+|באורך(?: של)?) )?(?:יותר מ|מעל|למעלה מ|לפחות) ?$NUM אותיות(?: או יותר)?(?= )")
    private val lengthLess = Regex(" (?:(?:בת|בן|בעל|בעלת|עם|של|ש?יש ב\\S+|באורך(?: של)?) )?(?:פחות מ|עד|לכל היותר) ?$NUM אותיות(?= )")
    private val length = Regex(" (?:(?:בת|בן|בעל|בעלת|עם|של|ש?יש ב\\S+|באורך(?: של)?|שמכילה?|שאורכו|שאורכה|המורכב מ|המורכבת מ|שמורכב מ|שמורכבת מ) ?)?(?:בדיוק )?$NUM אותיות(?: בדיוק)?(?: בשם| בשמו| בשמה)?(?= )")
    private val oneWord = Regex(" (?:(?:בן|בת|של|עם) )?מילה אחת(?= )")
    private val words = Regex(" (?:(?:בן|בת|של|עם|בעל|בעלת) )?$NUM מילים(?= )")

    private val between = Regex(" (?:ש\\S+ )?(?:בין|משנת|מ) ?(?:ה?שנים |ה?שנת )?(\\d{3,4}) (?:ל|ועד|עד|ו|לבין|לשנת) ?(?:שנת )?(\\d{3,4})(?= )")
    private val decadeNum = Regex(" (?:מ|ב|של )?(?:שנות|משנות|בשנות) ?ה? ?(\\d{2,4})(?: של המאה ה ?\\d+)?(?= )")
    private val decadeWord = Regex(" (?:מ|ב|של )?שנות (${"העשרים|השלושים|הארבעים|החמישים|השישים|השבעים|השמונים|התשעים|האלפיים"})(?= )")
    private val century = Regex(" (?:מ|ב|של )?ה?מאה ה ?(\\d{1,2})( לפני הספירה)?(?= )")
    private val centuryWord = Regex(" (?:מ|ב|של )?ה?מאה (${"העשרים ואחת|התשע עשרה|השמונה עשרה|השבע עשרה|השש עשרה|החמש עשרה|העשרים|ה עשרים"})(?= )")
    private val after = Regex(" (?:אחרי|לאחר|מאז|החל מ|מאחרי) ?(?:ה?שנת )?(\\d{3,4})(?= )")
    private val before = Regex(" (?:לפני|עד) ?(?:ה?שנת )?(\\d{3,4})(?= )")
    private val exactYear = Regex(" (?:משנת |בשנת |שנת |ב |מ |ב|מ|של )?(1\\d{3}|20\\d{2})(?= )")

    private const val AMOUNT = "((?:\\d+(?: \\d{3})*|חצי|רבע)?(?: ?(?:מיליארד|מיליון|אלף|אלפים))?)"
    private val popMore = Regex(" (?:(?:ש?יש בה|ש?יש בו|עם|שבה|בעלת|בעל|שמונה|שמתגוררים בה|שגרים בה|שאוכלוסייתה|עם אוכלוסייה של|שאוכלוסיתה) )?(?:יותר מ|מעל|למעלה מ|לפחות) ?$AMOUNT (?:תושבים|איש|אנשים|נפש)(?= )")
    private val popLess = Regex(" (?:(?:ש?יש בה|ש?יש בו|עם|שבה|בעלת|בעל|שמונה|שמתגוררים בה|שגרים בה|שאוכלוסייתה|עם אוכלוסייה של|שאוכלוסיתה) )?(?:פחות מ|מתחת ל|עד) ?$AMOUNT (?:תושבים|איש|אנשים|נפש)(?= )")
    private val sizeMore = Regex(" (?:(?:בגובה|באורך|שגובהו|שאורכו|שגובהה|גבוה|ארוך|בגובה של|באורך של|שגבוה|שארוך) )?(?:יותר מ|מעל|למעלה מ|לפחות|מ) ?$AMOUNT (מטרים|מטר|קילומטרים|קילומטר|קמ)(?= )")
    private val sizeLess = Regex(" (?:(?:בגובה|באורך|שגובהו|שאורכו|שגובהה|נמוך|קצר|בגובה של|באורך של) )?(?:פחות מ|מתחת ל|עד) ?$AMOUNT (מטרים|מטר|קילומטרים|קילומטר|קמ)(?= )")

    /** "שמתחיל ה באות": the end of the word was cut off by a line break or by recognition. */
    private val cutEnding = Regex(" (\\S*(?:מתחיל|פותח|נפתח|מסתיים|נגמר|מסיים)) (ה|ת|ים|ות) (?=ב?אות )")

    fun extract(input: String, out: MutableList<Filter>, years: MutableList<Pair<Int, Int>>): String {
        var s = cutEnding.replace(input, " $1$2 ")
        fun take(r: Regex, use: (MatchResult) -> Boolean) {
            val m = r.find(s) ?: return
            if (use(m)) s = s.removeRange(m.range)
            if (!s.startsWith(" ")) s = " $s"
        }
        take(starts) { m -> letter(m.groupValues[1])?.let { out += Filter.First(it) } != null }
        take(ends) { m -> letter(m.groupValues[1])?.let { out += Filter.Last(it) } != null }
        take(without) { m -> out.add(Filter.Contains(HebrewText.foldFinal(m.groupValues[1][0]), false)) }
        take(contains) { m -> out.add(Filter.Contains(HebrewText.foldFinal(m.groupValues[1][0]), true)) }
        take(bareLetter) { m -> out.add(Filter.First(HebrewText.foldFinal(m.groupValues[1][0]))) }
        take(lengthMore) { m ->
            val n = number(m.groupValues[1])
            out.add(Filter.Length(if ("לפחות" in m.value || "או יותר" in m.value) n else n + 1, Int.MAX_VALUE))
        }
        take(lengthLess) { m ->
            val n = number(m.groupValues[1])
            out.add(Filter.Length(1, if ("פחות מ" in m.value) n - 1 else n))
        }
        take(length) { m -> number(m.groupValues[1]).let { out.add(Filter.Length(it, it)) } }
        take(oneWord) { out.add(Filter.Words(1)) }
        take(words) { m -> out.add(Filter.Words(number(m.groupValues[1]))) }

        take(popMore) { m -> amount(m.groupValues[1])?.let { out.add(Filter.Population(it, Long.MAX_VALUE)) } ?: false }
        take(popLess) { m -> amount(m.groupValues[1])?.let { out.add(Filter.Population(0, it)) } ?: false }
        take(sizeMore) { m -> meters(m)?.let { out.add(Filter.Size(it, Double.MAX_VALUE)) } ?: false }
        take(sizeLess) { m -> meters(m)?.let { out.add(Filter.Size(0.0, it)) } ?: false }

        take(between) { m -> years.add(m.groupValues[1].toInt() to m.groupValues[2].toInt()) }
        take(decadeNum) { m ->
            var y = m.groupValues[1].toInt()
            if (m.groupValues[1].length <= 2) y += if (y < 30) 2000 else 1900
            if (y % 10 != 0) false else years.add(y to y + if (y == 2000 && m.groupValues[1] == "2000") 9 else 9)
        }
        take(decadeWord) { m -> decades.getValue(m.groupValues[1]).let { years.add(it to it + 9) } }
        take(centuryWord) { m -> centuries.getValue(m.groupValues[1]).let { years.add((it - 1) * 100 + 1 to it * 100) } }
        take(century) { m ->
            val c = m.groupValues[1].toInt()
            if (m.groupValues[2].isNotEmpty()) years.add(-c * 100 to -(c - 1) * 100 - 1) else years.add((c - 1) * 100 + 1 to c * 100)
        }
        take(after) { m -> years.add(m.groupValues[1].toInt() + 1 to Filter.Years.MAX) }
        take(before) { m -> years.add(Filter.Years.MIN to m.groupValues[1].toInt() - 1) }
        take(exactYear) { m -> m.groupValues[1].toInt().let { years.add(it to it) } }
        return s
    }

    private fun letter(s: String): Char? = when {
        s.length == 1 -> HebrewText.foldFinal(s[0])
        s in letterNames -> letterNames[s]
        s.length == 2 && s[0] == 'ב' -> HebrewText.foldFinal(s[1])
        else -> null
    }

    private fun number(s: String): Int = s.toIntOrNull() ?: numbers.getValue(s)

    private fun amount(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val unit = when {
            "מיליארד" in s -> 1_000_000_000L
            "מיליון" in s -> 1_000_000L
            "אלף" in s || "אלפים" in s -> 1_000L
            else -> 1L
        }
        val digits = s.filter { it.isDigit() }
        val value = when {
            digits.isNotEmpty() -> digits.toDouble()
            "חצי" in s -> 0.5
            "רבע" in s -> 0.25
            else -> 1.0
        }
        return (value * unit).toLong()
    }

    private fun meters(m: MatchResult): Double? {
        val v = amount(m.groupValues[1]) ?: return null
        return if (m.groupValues[2].startsWith("ק")) v * 1000.0 else v.toDouble()
    }
}
