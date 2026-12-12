package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.TitleFold

/**
 * Picking the right TMDb result: scoring by Levenshtein distance on folded texts
 * (rules from NOVA CINEMA, SCRAPE.md §4, §5.2, §5.4, §5.5, rewritten in plain Kotlin).
 */
object TmdbMatcher {
    data class Scored(val candidate: TmdbCandidate, val distance: Int)

    sealed interface Pick {
        data class Confident(val id: Int) : Pick
        data class Low(val ids: List<Int>) : Pick
        data object None : Pick
    }

    private const val YEAR_PENALTY = 5
    private const val LOW_IDS = 5
    private val ROMAN_NUMERALS = setOf(
        "i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x",
        "xi", "xii", "xiii", "xiv", "xv", "xvi", "xvii", "xviii", "xix", "xx",
    )

    /** Candidates ordered best first: distance, popularity, date present, oldest date. */
    fun rank(query: String, year: Int?, candidates: List<TmdbCandidate>, isShow: Boolean): List<Scored> {
        val q = TitleFold.fold(query)
        val qWords = words(q)
        val base = candidates.map { baseDistance(q, qWords, it) }.toMutableList()

        // Trailing roman numeral (movies only): only if no candidate is already an exact match.
        val numeral = if (!isShow && qWords.size >= 2 && qWords.last() in ROMAN_NUMERALS) qWords.last() else null
        if (numeral != null && base.none { it == 0 }) {
            for (i in candidates.indices) {
                val boosted = romanHeadDistance(q, qWords, candidates[i], numeral)
                if (boosted != null && boosted < base[i]) base[i] = boosted
            }
        }

        val scored = candidates.mapIndexed { i, c ->
            Scored(c, base[i] + yearPenalty(year, c.year))
        }
        val sorted = scored.sortedWith(
            compareBy<Scored> { it.distance }
                .thenByDescending { it.candidate.popularity }
                .thenBy { if (it.candidate.year != null) 0 else 1 }
                .thenBy { it.candidate.year ?: Int.MAX_VALUE },
        )
        return if (!isShow && year == null) applyRemakeRule(sorted) else sorted
    }

    /**
     * Confident: distance 0, or distance <= max(2, 20% of the length) and the first distinct from the second
     * (the second has a strictly greater distance). Otherwise Low (first 5 ids), or None if there is nothing.
     * The year is already included in the distances from [rank].
     */
    @Suppress("UNUSED_PARAMETER")
    fun pick(query: String, year: Int?, ranked: List<Scored>): Pick {
        val first = ranked.firstOrNull() ?: return Pick.None
        val threshold = maxOf(2, TitleFold.fold(query).length * 20 / 100)
        val distinct = ranked.size < 2 || ranked[1].distance > first.distance
        return if (first.distance == 0 || (first.distance <= threshold && distinct)) {
            Pick.Confident(first.candidate.id)
        } else {
            Pick.Low(ranked.take(LOW_IDS).map { it.candidate.id })
        }
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    // ---- internals ----

    private fun words(folded: String): List<String> = if (folded.isEmpty()) emptyList() else folded.split(' ')

    private fun yearPenalty(queryYear: Int?, candidateYear: Int?): Int {
        if (queryYear == null || candidateYear == null) return 0
        return if (kotlin.math.abs(queryYear - candidateYear) <= 1) 0 else YEAR_PENALTY
    }

    private fun baseDistance(q: String, qWords: List<String>, c: TmdbCandidate): Int {
        var best = textDistance(q, qWords, c.title)
        if (c.originalTitle.isNotBlank()) best = minOf(best, textDistance(q, qWords, c.originalTitle))
        return best
    }

    private fun textDistance(q: String, qWords: List<String>, raw: String): Int {
        val t = TitleFold.fold(raw)
        var d = levenshtein(q, t)
        if (d == 0 || q.isEmpty()) return d
        // Acronym before the colon, or subtitle after ":" or " - ".
        val colon = raw.indexOf(':')
        if (colon >= 0) {
            if (TitleFold.fold(raw.substring(0, colon)) == q || TitleFold.fold(raw.substring(colon + 1)) == q) return 0
        }
        val dash = raw.indexOf(" - ")
        if (dash >= 0 && TitleFold.fold(raw.substring(dash + 3)) == q) return 0
        // All the query words are in the title: at most the extra words.
        val tWords = words(t)
        if (qWords.all { it in tWords }) d = minOf(d, maxOf(0, tWords.size - qWords.size))
        return d
    }

    /** Distance from the head of the title only, up to and including the roman numeral; null if the title does not contain it. */
    private fun romanHeadDistance(q: String, qWords: List<String>, c: TmdbCandidate, numeral: String): Int? {
        var best: Int? = null
        for (raw in listOf(c.title, c.originalTitle)) {
            if (raw.isBlank()) continue
            val tWords = words(TitleFold.fold(raw))
            val at = tWords.indexOf(numeral)
            if (at < 0) continue
            val head = tWords.subList(0, at + 1)
            val d = textDistance(q, qWords, head.joinToString(" "))
            if (best == null || d < best) best = d
        }
        return best
    }

    /**
     * Remakes (movies only, no year in the query): with equal distance and the same non-trivial
     * title and known dates, the oldest wins, before popularity. It is applied per group
     * (distance, folded title) by reassigning the same slots, so the ordering stays consistent.
     */
    private fun applyRemakeRule(sorted: List<Scored>): List<Scored> {
        val out = sorted.toMutableList()
        val groups = sorted.indices.groupBy { i ->
            val s = sorted[i]
            val f = TitleFold.fold(s.candidate.title)
            if (s.candidate.year != null && f.length > 3 && f.any { !it.isDigit() }) s.distance to f else null
        }
        for ((key, slots) in groups) {
            if (key == null || slots.size < 2) continue
            val byAge = slots.map { sorted[it] }.sortedBy { it.candidate.year } // stable: on ties the popularity order is kept
            slots.forEachIndexed { n, slot -> out[slot] = byAge[n] }
        }
        return out
    }
}
