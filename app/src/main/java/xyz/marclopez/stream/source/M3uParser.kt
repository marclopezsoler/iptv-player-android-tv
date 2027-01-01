package xyz.marclopez.stream.source

data class M3uEntry(val title: String, val url: String, val group: String, val logo: String?, val epgId: String?, val number: Int? = null)

object M3uParser {
    private val attribute = Regex("([A-Za-z0-9-]+)=\"([^\"]*)\"")
    private val video = setOf("mp4", "mkv", "avi", "mov", "m4v", "wmv", "flv", "mpg", "mpeg", "webm")
    private val seasonEpisode = Regex("(?i)\\bS(\\d{1,2})\\s*[._-]?\\s*E(\\d{1,4})\\b|\\b(\\d{1,2})x(\\d{1,3})\\b")

    /** Calls [onEntry] for each stream and returns the guide address from the header, if any. */
    suspend fun parse(lines: Iterator<String>, onEntry: suspend (M3uEntry) -> Unit): String? {
        var guide: String? = null
        var sawHeader = false
        var info: String? = null
        var group: String? = null
        var count = 0
        while (lines.hasNext()) {
            val line = lines.next().trim().removePrefix("\uFEFF")
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTM3U", true) -> {
                    sawHeader = true
                    val a = attributes(line)
                    guide = (a["url-tvg"] ?: a["x-tvg-url"])?.substringBefore(',')?.takeIf { it.isNotBlank() }
                }
                line.startsWith("#EXTINF", true) -> info = line
                line.startsWith("#EXTGRP:", true) -> group = line.substringAfter(':').trim()
                line.startsWith("#") -> Unit
                else -> {
                    if (!sawHeader && info == null) throw SourceException(Problem.BAD_DATA, "not a playlist")
                    val a = info?.let(::attributes).orEmpty()
                    val title = info?.let(::titleOf)?.takeIf { it.isNotBlank() } ?: a["tvg-name"]
                    if (line.contains("://")) {
                        onEntry(
                            M3uEntry(
                                title?.takeIf { it.isNotBlank() } ?: line.substringAfterLast('/').substringBefore('?'),
                                line,
                                (a["group-title"]?.takeIf { it.isNotBlank() } ?: group).orEmpty(),
                                a["tvg-logo"]?.takeIf { it.startsWith("http") },
                                a["tvg-id"]?.takeIf { it.isNotBlank() },
                                (a["tvg-chno"] ?: a["channel-number"])?.trim()?.toIntOrNull()?.takeIf { it > 0 },
                            ),
                        )
                        count++
                    }
                    info = null
                    group = null
                }
            }
        }
        if (!sawHeader && count == 0) throw SourceException(Problem.BAD_DATA, "not a playlist")
        return guide
    }

    private fun attributes(line: String) =
        attribute.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    /** The title follows the first comma outside quotes. */
    private fun titleOf(line: String): String {
        var quoted = false
        line.forEachIndexed { i, c ->
            if (c == '"') quoted = !quoted else if (c == ',' && !quoted) return line.substring(i + 1).trim()
        }
        return ""
    }

    fun extension(url: String): String? =
        url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }

    fun kindOf(url: String, title: String): Kind = when {
        url.contains("/movie/") -> Kind.MOVIE
        url.contains("/series/") -> Kind.SERIES
        extension(url) in video -> if (episodeOf(title) != null) Kind.SERIES else Kind.MOVIE
        else -> Kind.LIVE
    }

    data class EpisodeRef(val series: String, val season: Int, val number: Int, val rest: String)

    fun episodeOf(title: String): EpisodeRef? {
        val m = seasonEpisode.find(title) ?: return null
        val g = m.groupValues
        val season = g[1].ifEmpty { g[3] }.toInt()
        val number = g[2].ifEmpty { g[4] }.toInt()
        val name = title.substring(0, m.range.first).trim(' ', '-', '_', '.', '|', ':')
        val rest = title.substring(m.range.last + 1).trim(' ', '-', '_', '.', '|', ':')
        return EpisodeRef(name.ifEmpty { rest.ifEmpty { title } }, season, number, rest)
    }
}
