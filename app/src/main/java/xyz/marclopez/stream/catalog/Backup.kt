package xyz.marclopez.stream.catalog

/** What to do when a channel stops working. */
enum class BackupOrder { LOWER, HIGHER, OFF }

/** A channel that can stand in for another. Not [sure] when the names only agree without what some lists put around them. */
data class StandIn(val channel: Item, val sure: Boolean)

/** Finds the same channel in another quality or from another source, by its name. */
object Backup {
    /** [exact] is the name without its quality, [loose] also without a country in front or anything in brackets. */
    data class Name(val exact: String, val loose: String, val lines: Int?)

    private val sizes = listOf(
        2160 to "2160p|4k|uhd|ultra ?hd", 1080 to "1080[pi]|fhd|full ?hd", 720 to "720p|hd", 576 to "576[pi]|480[pi]|sd",
    ).map { (lines, words) -> lines to Regex("(?i)(?<![\\p{L}\\d])($words)(?![\\p{L}\\d])") }
    private val codecs = Regex("(?i)(?<![\\p{L}\\d])(hevc|avc|[xh][ .]?26[45]|50 ?fps|60 ?fps)(?![\\p{L}\\d])")
    private val country = Regex("^\\s*[\\[(|]?\\s*\\p{L}{2,3}\\s*[])|:]+\\s*")
    private val brackets = Regex("[(\\[][^)\\]]*[)\\]]")

    /** "Canal+" is not "Canal". */
    private fun plain(s: String) = TitleCleaner.normalise(s.replace("+", " plus "))

    fun name(title: String): Name {
        var text = title; var lines: Int? = null
        for ((n, words) in sizes) { if (lines == null && words.containsMatchIn(text)) lines = n; text = words.replace(text, " ") }
        text = codecs.replace(text, " ")
        return Name(plain(text), plain(brackets.replace(country.replace(text, ""), " ")), lines)
    }

    /**
     * Who can stand in for [channel] among [all], the best first: the same quality, from another source if possible, and then the nearest in the direction of [order].
     * [height] is what the picture really measured, if it was ever seen; more than [most] lines cannot be shown here.
     */
    fun rank(channel: Item, all: List<Item>, order: BackupOrder, height: Int = 0, most: Int = Int.MAX_VALUE): List<StandIn> {
        if (order == BackupOrder.OFF) return emptyList()
        val me = name(channel.title)
        if (me.loose.isEmpty()) return emptyList()
        val mine = if (height > 0) size(height) else me.lines
        fun step(lines: Int?): Int {
            if (lines == null) return if (mine == null) 0 else 1_000
            if (mine == null) return if (order == BackupOrder.LOWER) 1 + sizes.size - at(lines) else 1 + at(lines)
            val by = at(lines) - at(mine) // above zero is lower
            val wanted = if (order == BackupOrder.LOWER) by else -by
            return if (by == 0) 0 else if (wanted > 0) wanted else 100 - wanted
        }
        return all.asSequence().filter { it.key != channel.key || it.profileId != channel.profileId }.filter { channel.adult || !it.adult }
            .map { it to name(it.title) }.filter { (_, n) -> n.loose == me.loose && (n.lines ?: 0) <= most }
            .map { (c, n) -> Triple(StandIn(c, n.exact == me.exact), step(n.lines), c.profileId == channel.profileId) }
            .sortedWith(compareBy({ !it.first.sure }, { it.second }, { if (it.second == 0) it.third else !it.third }, { it.first.channel.position }))
            .map { it.first }.toList()
    }

    private fun at(lines: Int) = sizes.indexOfFirst { it.first == lines }
    /** The class a measured picture belongs to. */
    private fun size(height: Int) = when { height > 1200 -> 2160; height > 800 -> 1080; height > 600 -> 720; else -> 576 }
}
