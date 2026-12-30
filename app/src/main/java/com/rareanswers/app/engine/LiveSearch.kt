package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Asks Wikidata when the local database has no match. Only the name of the thing that is searched is
 * sent ("מגדלור"), never the text of the screen.
 */
class LiveSearch(private val fetch: (url: String, millis: Int) -> String = ::httpGet) {
    /** Blocking; every step gets only what is left of [budget]. Returns nothing rather than a guess. */
    fun search(u: Understanding, budget: Int = 4000): List<Answer> {
        val end = System.nanoTime() / 1_000_000 + budget
        fun left() = (end - System.nanoTime() / 1_000_000).toInt()
        val facets = u.filters.filterIsInstance<Filter.Facet>()
        if (facets.any { f -> f.negate || f.values.any { it.first !in props || it.second < 0 } }) return emptyList()
        if (u.filters.any { it is Filter.Population || it is Filter.Size || it is Filter.Years || it is Filter.Alive }) return emptyList()

        val classes: List<String>
        if (u.category != null) {
            if (u.unknown.isNotEmpty() || u.category.classes.isEmpty()) return emptyList()
            classes = u.category.classes
        } else {
            // Everything that was not understood must be the name of the thing itself.
            val phrase = u.unknown.joinToString(" ")
            if (phrase.isBlank() || u.unknown.size > 4) return emptyList()
            val id = findClass(phrase, left()) ?: return emptyList()
            classes = listOf("P31:$id", "P106:$id")
        }
        if (left() < 300) return emptyList()
        val conditions = facets.joinToString(" ") { f ->
            f.values.joinToString(" UNION ") { "{ ?i ${props.getValue(it.first)} wd:Q${it.second} }" } + " ."
        }
        val gender = u.filters.filterIsInstance<Filter.Gender>().firstOrNull()
            ?.let { "?i wdt:P21 wd:${if (it.value == 2) "Q6581072" else "Q6581097"} ." }.orEmpty()
        // One request per class, side by side: a slow one must not hold back the others.
        val rows = java.util.concurrent.ConcurrentLinkedQueue<JSONObject>()
        val threads = classes.take(4).map { c ->
            val (p, q) = c.split(':')
            // People carry the exact occupation; the full class tree would be too slow for them.
            val kind = if (p == "P106") "?i wdt:P106 wd:$q ." else "?i wdt:P31/wdt:P279* wd:$q ."
            val query = "SELECT DISTINCT ?i ?l ?s WHERE { $kind $conditions $gender ?i rdfs:label ?l . " +
                "FILTER(LANG(?l) = \"he\") ?i wikibase:sitelinks ?s } ORDER BY DESC(?s) LIMIT 3000"
            thread(isDaemon = true) {
                runCatching {
                    val json = fetch("https://query.wikidata.org/sparql?format=json&query=" + enc(query), left())
                    val list = JSONObject(json).getJSONObject("results").getJSONArray("bindings")
                    for (i in 0 until list.length()) rows += list.getJSONObject(i)
                }
            }
        }
        for (t in threads) t.join(maxOf(1, left()).toLong())
        fun links(r: JSONObject) = r.getJSONObject("s").getString("value").toInt()
        val seen = HashSet<String>()
        val letters = u.filters.filter { it is Filter.First || it is Filter.Last || it is Filter.Contains || it is Filter.Length || it is Filter.Words }
        val found = rows.toList().sortedByDescending(::links).mapNotNull { r ->
            val name = r.getJSONObject("l").getString("value").replace(Regex("\\s*\\([^()]*\\)$"), "")
            val norm = HebrewText.normalize(name)
            val id = r.getJSONObject("i").getString("value").substringAfterLast("/Q").toIntOrNull()
            if (id == null || HebrewText.hebrewLetters(norm) < 2 || !seen.add(norm) || !Engine.matches(norm, letters)) null
            else Triple(id, name, links(r))
        }
        return found.mapIndexed { rank, (id, name, links) ->
            Answer(
                id, name, Engine.level(rank, found.size), if (links >= 8) Confidence.MEDIUM else Confidence.LOW, rank, links, live = true,
            )
        }
    }

    private fun findClass(phrase: String, millis: Int): String? {
        if (millis < 300) return null
        val url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&format=json&language=he&uselang=he&type=item&limit=5&search=" + enc(phrase)
        val hits = runCatching { JSONObject(fetch(url, millis)).getJSONArray("search") }.getOrNull() ?: return null
        for (i in 0 until hits.length()) {
            val hit = hits.getJSONObject(i)
            // Only an exact name: a near match could be a different kind of thing.
            val name = hit.optJSONObject("match")?.optString("text") ?: hit.optString("label")
            if (HebrewText.normalize(name) == HebrewText.normalize(phrase)) return hit.getString("id")
        }
        return null
    }

    companion object {
        /** Facet kinds that can be asked as one Wikidata property. */
        private val props = mapOf(
            Kind.COUNTRY to "(wdt:P17|wdt:P27|wdt:P495)", Kind.CONTINENT to "(wdt:P30|wdt:P17/wdt:P30|wdt:P27/wdt:P30)",
            Kind.AWARD to "wdt:P166", Kind.GENRE to "wdt:P136", Kind.TEAM to "wdt:P54", Kind.SPORT to "wdt:P641",
            Kind.AUTHOR to "wdt:P50", Kind.DIRECTOR to "wdt:P57", Kind.CAST to "wdt:P161", Kind.PERFORMER to "wdt:P175",
            Kind.COLOR to "wdt:P462", Kind.LANG to "(wdt:P407|wdt:P364|wdt:P37)", Kind.OCCUPATION to "wdt:P106",
        )

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private fun httpGet(url: String, millis: Int): String {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = millis
            c.readTimeout = millis
            // Generic client name: nothing about the user is sent.
            c.setRequestProperty("User-Agent", "RareAnswersApp/1.0")
            c.setRequestProperty("Accept", "application/json")
            return try {
                c.inputStream.use { it.reader().readText() }
            } finally {
                c.disconnect()
            }
        }
    }
}
