package xyz.marclopez.stream

private const val MB = 1024L * 1024

/** How much storage pictures may use: an eighth of what is free, within limits. */
fun pictureBudget(free: Long): Long = (free / 8).coerceIn(100 * MB, 400 * MB)

private val tmdb = Regex("""^(https?://image\.tmdb\.org/t/p/)(original|w(\d+)(?:_and_h\d+_\w+)?)(/.+)$""")
private val widths = listOf(154, 185, 342, 500, 780)

/** Providers often give posters of The Movie Database in their full size. It has smaller ones, and a card needs no more than [width]. */
fun posterFor(url: String, width: Int): String {
    val (site, _, now, file) = tmdb.find(url)?.destructured ?: return url
    val enough = widths.firstOrNull { it >= width } ?: return url
    return if (now.isNotEmpty() && now.toInt() <= enough) url else "${site}w$enough$file"
}
