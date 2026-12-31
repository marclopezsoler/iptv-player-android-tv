package xyz.marclopez.stream.ui

import xyz.marclopez.stream.Prefs

/**
 * Notices when somebody goes a long way round for the third time, and then has the ball tell the shorter one: each once, at most one a
 * day. Counted on this device only, and not at all with the hints turned off.
 */
class Habits(private val prefs: Prefs, private val today: () -> Long = { System.currentTimeMillis() / 86_400_000L }) {
    /** The long way was taken. Returns what to tell, if it is time to. */
    fun long(id: String): Help? {
        val told = prefs.hinted
        if (!prefs.hints || id in told) return null
        val n = told.firstOrNull { it.startsWith("$id#") }?.substringAfter('#')?.toIntOrNull() ?: 0
        if (n < 2 || prefs.hintDay == today()) { prefs.hinted = told.without(id) + "$id#${(n + 1).coerceAtMost(2)}"; return null }
        prefs.hinted = told.without(id) + id; prefs.hintDay = today()
        return HELPS.first { it.id == id }
    }

    /** The short way was taken, so it is known. */
    fun short(id: String) { val told = prefs.hinted; if (id !in told) prefs.hinted = told.without(id) + id }

    private fun Set<String>.without(id: String) = filterNot { it.startsWith("$id#") }.toSet()
}

/** The help that would have spared opening [to] from a list: [current] is the channel watched last, [before] the one before it. */
fun longWay(to: Route.Channel, current: Route.Channel?, before: Route.Channel?): String? {
    if (current == null || current.channel.profileId != to.channel.profileId || current.channel.key == to.channel.key) return null
    if (before?.channel?.key == to.channel.key) return "last"
    val at = to.list.indexOfFirst { it.key == current.channel.key }
    return "zap".takeIf { at >= 0 && kotlin.math.abs(at - to.list.indexOfFirst { it.key == to.channel.key }) == 1 }
}
