package com.rareanswers.app.engine

data class Category(
    val id: Int,
    val key: String,
    val name: String,
    val group: String,
    val size: Int,
    /** Wikidata classes ("P31:Q515") used by the live search. */
    val classes: List<String>,
)

/** Facet kinds, same numbers as KINDS in tools/data/build_db.py. */
object Kind {
    const val COUNTRY = 1
    const val CONTINENT = 2
    const val REGION = 3
    const val WATER = 4
    const val GENRE = 5
    const val AWARD = 6
    const val TEAM = 7
    const val SPORT = 8
    const val POSITION = 9
    const val OCCUPATION = 10
    const val AUTHOR = 11
    const val DIRECTOR = 12
    const val CAST = 13
    const val PERFORMER = 14
    const val COMPOSER = 15
    const val CREATOR = 16
    const val MAKER = 17
    const val LANG = 18
    const val CURRENCY = 19
    const val COLOR = 20
    const val MATERIAL = 21
    const val INSTRUMENT = 22
    const val RELIGION = 23
    const val FIELD = 24
    const val LEAGUE = 25
    const val CONSTELLATION = 26
    const val NETWORK = 27
    const val BIRTHPLACE = 28
    const val PARTY = 29
    const val CONFLICT = 30
    const val TYPE = 31
    const val PARTOF = 32
    const val WORK = 33
    const val SETTING = 34
    const val CAPITALOF = 35
    const val OFFICE = 36
    const val INDUSTRY = 37
    const val PLATFORM = 38
    const val FOUNDER = 39
    const val RANGE = 40
    const val MOUTH = 41
    const val ETHNIC = 42
    const val LABEL = 43
    const val GROUP = 44
    const val DISCOVERER = 45
    const val PARTICIPANT = 46
    const val MEMBER = 47
    const val BORDER = 48

    /** The kinds that phrases of the synonym table use, such as "genre:קומדיה". */
    val byName = mapOf("country" to COUNTRY, "continent" to CONTINENT, "genre" to GENRE, "color" to COLOR, "type" to TYPE, "occupation" to OCCUPATION)
}

enum class YearField { MADE, BIRTH, DEATH, ACTIVE }

sealed interface Filter {
    /** Short Hebrew description for the panel. */
    val label: String

    data class First(val letter: Char) : Filter {
        override val label get() = "מתחיל ב-$letter"
    }

    data class Last(val letter: Char) : Filter {
        override val label get() = "נגמר ב-$letter"
    }

    data class Contains(val letter: Char, val present: Boolean) : Filter {
        override val label get() = if (present) "כולל $letter" else "בלי $letter"
    }

    data class Length(val min: Int, val max: Int) : Filter {
        override val label
            get() = when {
                min == max -> "$min אותיות"
                max == Int.MAX_VALUE -> "לפחות $min אותיות"
                else -> "עד $max אותיות"
            }
    }

    data class Words(val count: Int) : Filter {
        override val label get() = if (count == 1) "מילה אחת" else "$count מילים"
    }

    data class Years(val field: YearField, val from: Int, val to: Int) : Filter {
        override val label
            get() = when {
                from == to -> "$from"
                from <= MIN -> "עד $to"
                to >= MAX -> "מ-$from"
                else -> "$from עד $to"
            }

        companion object {
            const val MIN = -20000
            const val MAX = 9000
        }
    }

    data class Population(val min: Long, val max: Long) : Filter {
        override val label get() = if (max == Long.MAX_VALUE) "מעל $min תושבים" else "עד $max תושבים"
    }

    /** Height, length or area in SI units. */
    data class Size(val min: Double, val max: Double) : Filter {
        override val label get() = if (max == Double.MAX_VALUE) "מעל ${min.toLong()}" else "עד ${max.toLong()}"
    }

    data class Gender(val value: Int) : Filter {
        override val label get() = if (value == 2) "אישה" else "גבר"
    }

    data class Alive(val value: Boolean) : Filter {
        override val label get() = if (value) "בחיים" else "כבר לא בחיים"
    }

    data class Facet(val text: String, val values: List<Pair<Int, Int>>, val negate: Boolean = false) : Filter {
        override val label get() = if (negate) "לא $text" else text
    }

    /** Everything but this answer: "שאינה פריז". */
    data class Not(val text: String, val items: Set<Int>) : Filter {
        override val label get() = "לא $text"
    }
}

data class Understanding(
    val question: String,
    val category: Category?,
    /** Used when no category matched but the phrase is a known kind of thing. */
    val base: Filter.Facet?,
    val filters: List<Filter>,
    /** Words that were not understood; when there are any, the answer is not verified. */
    val unknown: List<String>,
    val coverage: Float,
    val suggestions: List<Category>,
    /** The user chose the category, now or earlier for the same question. */
    val chosen: Boolean = false,
    /** The question is about something that the database has no category for. */
    val missing: Boolean = false,
) {
    val understood get() = (category != null || base != null) && unknown.isEmpty()

    /** True when both ask for the same answers, even if the words differ. */
    fun sameAs(o: Understanding): Boolean {
        fun key(f: Filter): Any = if (f is Filter.Facet) f.values.toSet() to f.negate else f
        return understood && o.understood && category == o.category && base?.values == o.base?.values && filters.mapTo(HashSet(), ::key) == o.filters.mapTo(HashSet(), ::key)
    }

    val title: String
        get() = (listOfNotNull(category?.name ?: base?.text) + filters.map { it.label }).joinToString(" · ")
}

enum class Confidence { LOW, MEDIUM, HIGH }

data class Answer(
    val id: Int,
    val name: String,
    /** 1 (very common) to 7 (rarest). */
    val level: Int,
    val confidence: Confidence,
    val rank: Int,
    val fame: Int,
    val live: Boolean = false,
)

data class AnswerSet(
    val understanding: Understanding,
    /** Every matching item, most common first. */
    val all: List<Answer>,
)
