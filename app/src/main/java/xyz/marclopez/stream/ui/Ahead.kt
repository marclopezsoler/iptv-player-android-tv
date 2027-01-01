package xyz.marclopez.stream.ui

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Scale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/** Fewer than [PICTURES_AT_ONCE], so the cards on the screen never wait for those that are not. */
private const val AHEAD_AT_ONCE = 4

/** How many pictures one server is asked for at the same time. */
const val PICTURES_AT_ONCE = 10

/**
 * Loads what is likely to be looked at next, the first of each list first and nothing twice.
 * A new list replaces what was still waiting. Ends with the screen that collects it. For one thread, like a LaunchedEffect.
 */
suspend fun <T : Any> Flow<List<T>>.ahead(atOnce: Int = AHEAD_AT_ONCE, load: suspend (T) -> Unit): Unit = coroutineScope {
    val wanted = MutableStateFlow(emptyList<T>())
    val begun = HashSet<T>()
    repeat(atOnce) { launch { while (true) load(wanted.mapNotNull { l -> l.firstOrNull(begun::add) }.first()) } }
    collect { wanted.value = it }
}

/** Puts a poster where a card of this size finds it at once. Pictures out of the viewer's own files are left: making those is work. */
suspend fun Context.fetchPoster(url: String, width: Int, height: Int) {
    if (url.startsWith("http")) SingletonImageLoader.get(this).execute(ImageRequest.Builder(this).data(url).size(width, height).scale(Scale.FILL).build())
}

/** The next [count] after the one at [last]. */
fun <T> List<T>.after(last: Int, count: Int): List<T> = subList((last + 1).coerceIn(0, size), (last + 1 + count).coerceIn(0, size))
