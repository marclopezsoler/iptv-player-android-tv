package xyz.marclopez.stream.catalog

import java.text.Normalizer
import java.time.Year

data class CleanTitle(val title: String, val year: Int?, val quality: String?)

object TitleCleaner {
    private val quality = Regex("(?i)(?<![\\p{L}\\d])(2160p|4k|uhd|1080[pi]|fhd|720p|576p|480p)(?![\\p{L}\\d])")
    private val tags = Regex(
        "(?i)(?<![\\p{L}\\d])(2160p|4k|uhd|1080[pi]|fhd|720p|576p|480p|[xh][ .]?26[45]|hevc|avc|10bits?|" +
            "blu-?ray|b[rd]rip|web-?dl|web-?rip|hdrip|dvdrip|hdtv|microhd|remux|aac|e?ac3|dts|xvid|divx)(?![\\p{L}\\d])",
    )
    private val bracketedYear = Regex("[(\\[]\\s*((?:19|20)\\d{2})\\s*[)\\]]")
    private val trailingYear = Regex("(?<=[\\s._-])((?:19|20)\\d{2})\\s*$")
    private val emptyBrackets = Regex("[(\\[]\\s*[)\\]]")
    private val edges = charArrayOf(' ', '-', '_', '.', '|', ',', '·')

    fun clean(raw: String): CleanTitle {
        val source = raw.trim()
        val q = quality.find(source)?.value?.lowercase()?.let {
            when (it) { "2160p", "4k", "uhd" -> "4K"; "fhd", "1080i" -> "1080p"; else -> it }
        }
        var text = source.replace('_', ' ')
        text = tidy(emptyBrackets.replace(tags.replace(text, " "), " "))
        var year: Int? = null
        val match = (bracketedYear.findAll(text).lastOrNull() ?: trailingYear.find(text))
            ?.takeIf { it.groupValues[1].toInt() <= Year.now().value + 2 }
        if (match != null) {
            val without = tidy(text.removeRange(match.range))
            // "1917" and "2012" are films, not years.
            if (without.isNotEmpty()) { year = match.groupValues[1].toInt(); text = without }
        }
        return CleanTitle(text.ifEmpty { source.ifEmpty { "?" } }, year, q)
    }

    private fun tidy(s: String) = s.replace(Regex("\\s+"), " ").trim(*edges)

    private val episodeMark = Regex("(?i)(?<![\\p{L}\\d])(s\\d{1,2}[ ._-]?e\\d{1,4}|\\d{1,2}x\\d{1,4})(?!\\d)")

    /** Many providers name an episode "Series (2026) 1080p S01E02 - Name"; only the name says anything. Empty when there is none. */
    fun episode(raw: String): String {
        val mark = episodeMark.find(raw) ?: return raw.trim()
        return clean(raw.substring(mark.range.last + 1)).title.takeIf { it != "?" }.orEmpty().trim(*edges)
    }

    private val decoration = Regex("^[\\s=#*|~_•►▎-]+|[\\s=#*|~_•►▎-]+$")

    /** Providers often dress category names up as "== NEWS ==". */
    fun category(raw: String): String = decoration.replace(raw, "").ifEmpty { raw.trim() }

    private val marks = Regex("\\p{Mn}+")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case, no accents, single spaces: used for search and sorting. */
    fun normalise(s: String): String =
        nonWord.replace(marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), ""), " ").trim().lowercase()

    private val adultName = Regex("(?i)(?<![\\p{L}\\d])(xxx|adult(s|os|as|o|a|es|e|i)?|erwachsene\\w*|helduen\\w*|helduak|porn\\w*|er[oó]tic\\w*|\\+\\s?18|18\\s?\\+)(?![\\p{L}\\d])")
    fun isAdultCategory(name: String) = adultName.containsMatchIn(name)
}
