package xyz.marclopez.stream.ui

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.flow.Flow

enum class Tab { HOME, FILMS, SERIES, LIVE, SEARCH, SETTINGS }
/** Only where there can be something to see. */
val xyz.marclopez.stream.catalog.Login.tabs get() = when (this) {
    xyz.marclopez.stream.catalog.Login.FREE -> listOf(Tab.LIVE, Tab.SEARCH, Tab.SETTINGS)
    xyz.marclopez.stream.catalog.Login.FILES -> Tab.entries - Tab.LIVE
    else -> Tab.entries
}

/** The sections of the menu: none that the source has nothing for. With nothing at all they stay, as something must have gone wrong. */
val Profile.tabs: List<Tab> get() {
    val gone = empty.map { when (it) { Kind.MOVIE -> Tab.FILMS; Kind.SERIES -> Tab.SERIES; Kind.LIVE -> Tab.LIVE } }
    return login.tabs.let { l -> (l - gone.toSet()).takeIf { left -> left.any { it == Tab.FILMS || it == Tab.SERIES || it == Tab.LIVE } } ?: l }
}

sealed interface Route {
    data object Main : Route
    data class Login(val editing: Profile? = null) : Route
    data class Details(val item: Item) : Route
    /** Every title of a category or of a [year], or simply all of them. */
    data class All(val kind: Kind, val category: Category?, val year: Int? = null) : Route
    /** A row in full, for rows that are not a category. [resume] goes on where each was left. */
    data class Some(val title: String, val items: List<Item>, val resume: Boolean = false) : Route
    data class Categories(val kind: Kind) : Route
    /** Channels hidden one by one, to show again. */
    data object Hidden : Route
    /** Saved films and recordings. */
    data object Kept : Route
    /** The viewer's own lists: to put [item] in, or to look after them. */
    data class Lists(val item: Item? = null) : Route
    /** Where this phone tells about [reminder]. */
    data class Remind(val reminder: Reminder) : Route
    /** Which calendars of the phone reminders can go to. */
    data object Calendars : Route
    /** Names a new list, which [item] then goes into, or changes [list]. */
    data class Naming(val list: xyz.marclopez.stream.catalog.MyList? = null, val item: Item? = null) : Route
    /** Phones that may play on this TV. */
    data object Phones : Route
    /** The viewer's other devices. */
    data object Sync : Route
    /** Opens at [channel] and what it shows at [start], if given. */
    data class Guide(val category: String?, val channel: String? = null, val start: Long = 0) : Route
    data object Now : Route
    /** Several channels at once, beginning with [start]. */
    data class Multi(val start: List<Pick>) : Route
    data class CatchUp(val channel: Item) : Route
    data object Settings : Route
    /** Everything to another device, and from one. */
    data object Export : Route
    data object Import : Route
    /** Everything locked. */
    data object Locked : Route
    /** Asks for the PIN, or for a new one, and then goes on with [then]. */
    class Pin(val make: Boolean, val then: () -> Unit) : Route
    data object Profiles : Route
    /** Who is watching, on a device with several viewers. */
    data object Who : Route
    /** Who of those [there] on [tv] is who here. */
    data class WhoIsWho(val tv: xyz.marclopez.stream.share.Tv, val there: List<xyz.marclopez.stream.share.Seat>) : Route
    /** Gives a new viewer a name, or [editing] another one. */
    data class ViewerName(val editing: Viewer? = null) : Route
    /** What a [viewer] can see: which profiles, and what of each. [fresh]: they were just added. */
    data class See(val viewer: Viewer, val fresh: Boolean = false) : Route
    /** Which categories of one kind. */
    data class SeeKind(val viewer: Viewer, val profile: Profile, val kind: Kind) : Route
    /** Who has a profile. [fresh]: it was just added. */
    data class ForWhom(val profile: Profile, val fresh: Boolean = false) : Route
    data object How : Route
    /** The steps for sharing a folder at home. */
    data object ServerHelp : Route
    /** Adds a place with the viewer's own files, or changes the login of [editing]. */
    data class AddPlace(val editing: xyz.marclopez.stream.files.PlaceRow? = null) : Route
    /** The places of a profile with the viewer's own files. */
    data class Places(val profile: Long) : Route
    /** A film another app opened. It is played once and not kept. */
    data class File(val uri: String, val title: String) : Route
    data class Film(val item: Item, val startMs: Long) : Route
    data class Show(val series: Item, val episode: Episode, val startMs: Long) : Route
    data class Channel(val channel: Item, val list: List<Item>) : Route
    data class Past(val channel: Item, val programme: Programme) : Route
    data class Choose(val title: String, val options: List<Option>, val selected: String, val picture: (@Composable (String) -> Unit)? = null, val note: String? = null, val onPick: (String) -> Unit) : Route
    /** A channel's own page: what it shows and what can be done with it. [list] is gone through while watching; [onHide] looks after the place it was opened from. */
    data class Station(val channel: Item, val list: List<Item> = emptyList(), val onHide: () -> Unit = {}) : Route
    /**
     * A question. [key] is the part of it that matters most; [danger] marks what cannot be taken back.
     * [leaving]: asked on the way out. It also offers to only close the app, and so does going back once more.
     */
    data class Ask(val text: String, val yes: String, val key: String? = null, val title: String? = null, val danger: Boolean = false, val leaving: Boolean = false, val unlocking: Boolean = false, val ringing: Boolean = false, val action: () -> Unit) : Route
}

/** A channel, a film or an episode of a series, for multiview. Without [at] it goes on from where it was left. */
data class Pick(val item: Item, val episode: Episode? = null, val at: Long? = null)

val Route.video get() = this is Route.Film || this is Route.Show || this is Route.Channel || this is Route.Past || this is Route.Multi || this is Route.File

/** Remembers scroll, loaded content and focus for a screen while others are on top of it. */
class ScreenMemory {
    var last: String? = null
    var pending: String? = null
    private val lists = HashMap<String, LazyListState>()
    private val grids = HashMap<String, LazyGridState>()
    val values = HashMap<String, Any?>()
    fun list(id: String) = lists.getOrPut(id) { LazyListState() }
    /** For a row inside a scrolling page: its [cards] are built one by one in spare moments before it comes into view. */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    fun row(id: String, cards: Int) = lists.getOrPut(id) { LazyListState(prefetchStrategy = androidx.compose.foundation.lazy.LazyListPrefetchStrategy(cards)) }
    fun grid(id: String) = grids.getOrPut(id) { LazyGridState() }
}

class Entry(val route: Route) {
    var memory = ScreenMemory(); private set
    private var owner = 0L

    /** What a screen remembers belongs to one profile and is dropped when another takes over. */
    fun memoryFor(profile: Long): ScreenMemory {
        if (owner != 0L && owner != profile) memory = ScreenMemory()
        owner = profile
        return memory
    }
}

class Navigator {
    val stack = mutableStateListOf<Entry>()
    val top get() = stack.last()
    /** 1 after going deeper, -1 after coming back, 0 for a fresh start. */
    var direction = 0; private set
    fun push(r: Route) { direction = 1; stack += Entry(r) }
    fun pop() {
        if (stack.size < 2) return
        direction = -1
        stack.removeAt(stack.lastIndex)
        top.memory.pending = top.memory.last
    }
    fun replaceTop(r: Route) { stack[stack.lastIndex] = Entry(r) }
    fun reset(r: Route) { direction = 0; stack.clear(); stack += Entry(r) }
    /** Back to an earlier [to], with everything those screens remember. */
    fun restore(to: List<Entry>) {
        if (to.isEmpty() || to == stack.toList()) return
        direction = -1
        stack.clear(); stack += to
        top.memory.pending = top.memory.last
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("nav") }
val LocalApp = staticCompositionLocalOf<StreamApp> { error("app") }
val LocalProfile = compositionLocalOf<Profile> { error("profile") }
/** Whoever is watching sees only what was chosen for them. */
val LocalKid = compositionLocalOf { false }

/** Straight back to where [viewer] left it; a series with nothing under way opens its page. */
suspend fun CatalogDao.resume(item: Item, viewer: Long): Route = when (item.kind) {
    Kind.MOVIE -> Route.Film(item, progress(own(item.profileId, viewer), Kind.MOVIE, item.key)?.positionMs ?: 0)
    Kind.LIVE -> Route.Channel(item, channels(item.profileId, item.categoryId))
    Kind.SERIES -> {
        val x = progressOf(own(item.profileId, viewer), Kind.SERIES, item.key).first().firstOrNull()?.takeIf { !it.watched }
        val e = x?.let { episodes(item.profileId, item.key).find { e -> e.key == it.key } }
        if (e != null) Route.Show(item, e, x.positionMs) else Route.Details(item)
    }
}

/** Loads once per [keys]; on return to a screen the earlier value is there from the first frame. */
@Composable
fun <T> loaded(memory: ScreenMemory, id: String, vararg keys: Any?, load: suspend () -> T): State<T?> {
    @Suppress("UNCHECKED_CAST")
    val state = remember(id) { mutableStateOf(memory.values[id] as T?) }
    LaunchedEffect(id, *keys) {
        val v = load()
        memory.values[id] = v
        state.value = v
    }
    return state
}

@Composable
fun <T> Flow<T>.kept(memory: ScreenMemory, id: String): State<T?> {
    @Suppress("UNCHECKED_CAST")
    val state = remember(id) { mutableStateOf(memory.values[id] as T?) }
    LaunchedEffect(id) { collect { memory.values[id] = it; state.value = it } }
    return state
}
