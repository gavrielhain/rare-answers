package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText

/** Leaves only the question: no timer, round number, score or instructions around it. */
internal object QuestionCleaner {
    private val separators = Regex("[|\\n\\r•·]+|\\s[–—-]\\s")
    private val noise = listOf(
        Regex("^[\\d:.,/%\\s+-]+(שניות|שנ'?|נקודות|נק'?|sec|s)?$"),
        Regex("^(שאלה|סיבוב|שלב|משחק|round|question)\\s*(מספר|מס'?)?\\s*\\d*(\\s*(מתוך|/|of)\\s*\\d+)?$"),
        Regex("^(ניקוד|הניקוד שלך|תוצאה|נקודות|זמן|נותרו|נשארו|זמן שנותר|הזמן שנותר)\\s*:?\\s*[\\d:.\\-/\\s]*(שניות|נקודות)?$"),
        Regex("^(התשובה שלך|התשובה שלכם|הקלידו תשובה|הקלד תשובה|הקלידו כאן|כתבו כאן|שלח|שליחה|אישור|דלג|יריב|היריב|התור שלך|התור שלכם|בהצלחה)\\s*[:.!…]*$"),
    )
    /** Instructions and timers inside the line of the question. */
    private val inline = listOf(
        Regex("(?:^|\\s)\\d{1,2}:\\d{2}(?=\\s|$)"),
        Regex("\\(?\\s*(?:יש לכם |יש לך |תוך |ב-?|נותרו |נשארו )?\\d+\\s*(?:שניות|שנ')\\s*(?:לענות)?\\)?"),
        Regex("(?:^|\\s)(?:סיבוב|שאלה|שלב)\\s*(?:מספר|מס'?)?\\s*\\d+(?:\\s*(?:מתוך|/)\\s*\\d+)?\\s*[:.\\-–]?(?=\\s|$)"),
    )
    /** What may stand before a colon without being a part of the question. */
    private val intro = setOf(
        "השאלה", "שאלה", "היא", "הבאה", "כתבו", "כתוב", "כתבי", "רשמו", "רשום", "תנו", "תן", "ענו", "ענה", "הקלידו", "תשובה", "התשובה", "נדירה", "הכי", "ביותר",
        "הנדירה", "על", "את", "שלכם", "שלך", "סיבוב", "שלב", "מספר", "מס", "קטגוריה", "הקטגוריה", "נושא", "הנושא", "חידון", "טריוויה", "מתוך", "ככל", "האפשר", "אחת",
        "נסו", "למצוא", "עכשיו", "מהר", "זמן", "אתגר", "משימה", "המשימה", "לפניכם", "אנא", "ציינו", "נכונה", "שאף", "אחד", "לא", "יכתוב", "מקורית",
    )
    private val tail = Regex("\\s(?:בבקשה|מהר|תשובה נדירה|כמה שיותר נדיר|כמה שיותר נדירה|הכי נדיר שיש|לפני שהזמן נגמר)\\s*[!.?]*$")

    fun clean(raw: String): String {
        val parts = raw.split(separators).map { it.trim() }.filter { p -> p.isNotEmpty() && noise.none { it.matches(p) } }
        var s = (if (parts.isEmpty()) raw else parts.joinToString(" ")).replace(Regex("\\s+"), " ").trim()
        for (r in inline) s = r.replace(s, " ")
        for (i in 0..1) {
            val colon = s.indexOf(':')
            if (colon <= 0) break
            val words = HebrewText.normalize(s.substring(0, colon)).split(' ')
            val rest = s.substring(colon + 1)
            if (words.any { it !in intro && !it.all(Char::isDigit) } || HebrewText.hebrewLetters(rest) < 2) break
            s = rest
        }
        s = tail.replace(s.trim(), "").trim()
        return s.ifEmpty { raw.trim() }
    }
}
