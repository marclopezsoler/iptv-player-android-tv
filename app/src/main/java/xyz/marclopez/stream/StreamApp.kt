package xyz.marclopez.stream

import xyz.marclopez.stream.files.*
import kotlinx.serialization.json.Json
import xyz.marclopez.stream.ui.Route
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.ui.Look
import xyz.marclopez.stream.ui.Style
import xyz.marclopez.stream.ui.View
import java.io.IOException
import coil3.request.ErrorResult
import coil3.intercept.Interceptor
import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.annotation.ExperimentalCoilApi
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.NetworkFetcher
import coil3.network.okhttp.asNetworkClient
import coil3.size.Dimension
import coil3.request.allowRgb565
import coil3.request.crossfade
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class StreamApp : Application(), SingletonImageLoader.Factory {
    /** Refreshes outlive screens; nothing here runs once the app is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
        // A full device must not close the app. Anything else is a mistake of ours and shows as one.
        if (noRoom(e)) notice.value = spoken().getString(R.string.err_full) else Thread.currentThread().let { t -> (t.uncaughtExceptionHandler ?: Thread.getDefaultUncaughtExceptionHandler())?.uncaughtException(t, e) }
    })
    /** Sends no name of its own: servers only see the library's, which many apps share. No cookies are kept. */
    val http: OkHttpClient by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    /** Pictures have their own queue, or a slow server would show them five at a time. */
    private val pictures by lazy { http.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = xyz.marclopez.stream.ui.PICTURES_AT_ONCE }).build() }
    internal val secrets by lazy { KeystoreSecrets(this) }
    private val db by lazy { Db.open(this, secrets) }
    private val _opened = MutableStateFlow<Boolean?>(null)
    /** Whether the database is open. False when the device has no space even for that, null until it is known. */
    val opened: StateFlow<Boolean?> = _opened
    fun open() { scope.launch(Dispatchers.IO) { _opened.value = opens() } }
    private fun opens(): Boolean {
        for (again in listOf(true, false)) try { db.openHelper.writableDatabase; return true } catch (e: android.database.SQLException) {
            if (!noRoom(e)) throw e
            // Pictures can be fetched again, and a little space is enough.
            if (again) for (n in listOf("rewind", "images", "stills", "renew.apk")) cacheDir.resolve(n).deleteRecursively()
        }
        return false
    }
    /** Does [work] once the database is open. */
    private fun begin(work: suspend CoroutineScope.() -> Unit) { scope.launch { opened.first { it == true }; work() } }
    val repo: Repository by lazy { Repository(db.dao(), http, secrets, filesDir, stores = { id, type, place -> when (type) {
        PlaceType.SMB -> SmbStore(place)
        PlaceType.FOLDER, PlaceType.FILM -> deviceStore(this, type, place)
        PlaceType.KEPT -> KeptStore(keptRoots(this))
        PlaceType.PEER -> xyz.marclopez.stream.share.PeerStore(id, place.peer, nearby)
    } }) }
    val prefs by lazy { Prefs(this) }
    val keeper by lazy { Keeper(this) }
    val plans by lazy { Plans(this) }
    val moving by lazy { Moving(db, secrets, filesDir, prefs, { spoken().getString(R.string.my_files) }, { spoken().getString(R.string.viewer_main) }) }
    val mover by lazy { xyz.marclopez.stream.share.Mover(this, nearby) }
    /** When Android's own window for choosing a file was opened. Going there is not leaving, unless it takes long. */
    var picking = 0L
    val diary by lazy { Diary(this, prefs, scope) { repo } }
    private val stills by lazy { Stills(cacheDir.resolve("stills"), scope, repo::store) }
    /** Forgets a place, and with it Android's permission to read it, unless another place needs that too. */
    fun removePlace(row: PlaceRow) { scope.launch {
        val uri = repo.place(row).uri
        repo.removePlace(row.id)
        val left = repo.dao.places(row.profileId).map { repo.place(it).uri }
        if (uri.startsWith("content:") && uri !in left) runCatching { contentResolver.releasePersistableUriPermission(android.net.Uri.parse(uri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    } }
    val locks by lazy { Locks(repo.dao, secrets, android.os.SystemClock::elapsedRealtime) }
    class GateState(val shut: Boolean)
    /** Null until it has been read. */
    val gate: StateFlow<GateState?> by lazy { locks.state.map { it?.shut == true }.distinctUntilChanged().withIndex().onEach { if (it.index > 0) repo.changed() }.map { GateState(it.value) }.stateIn(scope, SharingStarted.Eagerly, null) }
    /** Locked viewers whose things may be shown, because the PIN was entered. Forgotten on leaving, and on handing over to somebody else. */
    var inside by mutableStateOf(emptySet<Long>())
    /** Locks again what the PIN had opened, and goes back to the start: any screen may still show some of it. */
    fun shut(nav: xyz.marclopez.stream.ui.Navigator) {
        inside = emptySet()
        scope.launch {
            if (repo.dao.gate()?.shut != false) return@launch
            locks.shut()
            withContext(Dispatchers.Main) { current = null; before = null; if (!prefs.closed) nav.reset(Route.Main) }
        }
    }
    /** Stream is being opened, as opposed to being shown again after a change of language. */
    var entering = true
    /** Hands over to another viewer, for whom the PIN was entered if they are locked. What it had opened is locked again: they may not know it. */
    fun watchAs(viewer: Long) {
        inside += viewer
        current = null; before = null
        scope.launch { locks.shut(); repo.useViewer(viewer) }
    }
    /** Deletes a viewer with everything that is theirs. */
    fun removeViewer(viewer: Long) { scope.launch {
        val all = repo.dao.viewers()
        if (!mayGo(viewer, all, repo.dao.viewer())) return@launch
        if (repo.dao.viewer() == viewer) withContext(Dispatchers.Main) { current = null; before = null }
        nearby.unlink(viewer, main = viewer == all.minOf { it.id })
        // The next one added may get the same number.
        if (prefs.openAs == viewer) prefs.openAs = null
        if (repo.deleteViewer(viewer)) for (p in repo.dao.profileIds()) prefs.forgetSearches(own(p, viewer))
    } }
    /** Deletes a profile, for all viewers. */
    fun removeProfile(p: Profile) { scope.launch { for (v in repo.dao.seats()) prefs.forgetSearches(own(p.id, v)); repo.delete(p) } }
    /** Remembers a search, unless it led to something locked. */
    fun searched(profile: Long, text: String, item: Item) {
        if (!item.adult) scope.launch { if (!repo.dao.isPrivate(item.profileId, item.kind, item.key)) prefs.searched(profile, text) }
    }
    val updates by lazy { Updates(this, http).also { it.tried = { v -> prefs.updating = v.orEmpty() } } }
    val nearby: xyz.marclopez.stream.share.Nearby by lazy { xyz.marclopez.stream.share.Nearby(this, secrets) { xyz.marclopez.stream.ui.Hand.fingers(this) }.also { n -> n.lender = { lending.takeIf { !prefs.closed } }; n.tapes = { plans.desk.takeIf { !prefs.closed } }; n.people = { repo.people.takeIf { !prefs.closed } }; n.left = { peer -> scope.launch { lending.left(peer) } } } }
    private val lending: xyz.marclopez.stream.share.Lending by lazy { xyz.marclopez.stream.share.Lending(repo, { spoken().getString(R.string.my_files) }, { !prefs.closed && (front || prefs.shareClosed) }) { p -> if (!prefs.closed) refresh(p, force = true) } }
    /** Stream is on the screen. */
    var front by mutableStateOf(false)
    /** A newer version waits for the viewer to leave. */
    var renewLater = false
    /** But only as a small window over something else. */
    var small by mutableStateOf(false)
    /** Something shown inside Stream would be noticed. */
    val seen get() = front && !small
    val reminders by lazy { repo.dao.reminders().stateIn(scope, SharingStarted.Eagerly, emptyList()) }
    /** A place is shared with the viewer's other devices. */
    val shares by lazy { repo.dao.sharesAny().stateIn(scope, SharingStarted.Eagerly, false) }
    val homeArt by lazy { HomeArt(this) }

    /** What to do with a title a phone sends, while there is a screen to show it on. */
    var stage: (suspend (xyz.marclopez.stream.share.Handed, xyz.marclopez.stream.share.Paired) -> xyz.marclopez.stream.share.Answer)? = null
    /** What is playing on the whole screen, for as long as it does. */
    var showing: xyz.marclopez.stream.ui.Showing? = null
    private val listeners = HashSet<Any>()
    private var ears: Job? = null
    /** Answers other devices as long as at least one [who] asks for it. */
    @Synchronized fun listen(who: Any, on: Boolean) {
        if (on) listeners += who else listeners -= who
        if (listeners.isEmpty()) { ears?.cancel(); ears = null }
        else if (ears?.isActive != true) ears = scope.launch { nearby.homeOrNot().collectLatest { home -> while (home) { nearby.serve(xyz.marclopez.stream.ui.Hand.fingers(this@StreamApp), { repo.book.takeIf { !prefs.closed } }) { what, who -> stage?.invoke(what, who) ?: xyz.marclopez.stream.share.Answer.SILENT }; delay(5000) } } } // it ends only when the network fails it
    }

    private var telling: Job? = null
    /** Tells the viewer's other devices, shortly after the last of several changes. */
    @Synchronized fun syncSoon() {
        telling?.cancel()
        telling = scope.launch { delay(1500); if (!prefs.closed) withContext(NonCancellable) { nearby.syncKnown(repo.book) } }
    }

    /** Servers the viewer added. Pictures from anywhere else can be turned off. */
    private val ownHosts by lazy { repo.everyProfile().map { l -> l.mapNotNullTo(HashSet<String?>()) { it.base.toHttpUrlOrNull()?.host } as Set<String?> }.stateIn(scope, SharingStarted.Eagerly, null) }

    private val scans = Scans(scope)
    /** [force] comes from the viewer adding or refreshing a source, which also ends a closed session. */
    fun refresh(profile: Long, force: Boolean = false) {
        if (force) prefs.closed = false else if (prefs.closed) return
        scans.start(profile, force) {
            if (force) stills.fresh()
            repo.refresh(profile, force)
            repo.refreshGuide(profile, force)
            // Now the end of a programme may be known.
            announce(this)
        }
    }

    /** The channel being watched and the one before it, to jump between two. */
    private var current: Route.Channel? = null
    private var before: Route.Channel? = null
    fun watched(r: Route.Channel) {
        if (current?.channel?.key != r.channel.key || current?.channel?.profileId != r.channel.profileId) { before = current; current = r }
    }
    /** The channel watched last, and the one before it. */
    var lastTwo: Pair<Route.Channel?, Route.Channel?> get() = current to before; set(v) { current = v.first; before = v.second }
    val habits by lazy { xyz.marclopez.stream.ui.Habits(prefs) }
    /** What the ball will tell on the next screen with the menu. */
    var hint by mutableStateOf<xyz.marclopez.stream.ui.Help?>(null)
    fun longWay(id: String) { habits.long(id)?.let { hint = it } }
    /** [r] is about to be opened from a list. */
    fun opening(r: Route.Channel) { xyz.marclopez.stream.ui.longWay(r, current, before)?.let(::longWay) }
    /** Where one press leads from [here]. A channel only passed through does not count. */
    fun lastChannel(here: Item): Route.Channel? = listOfNotNull(current, before).firstOrNull { it.channel.profileId == here.profileId && it.channel.key != here.key }

    /** When playback stops by itself. */
    var sleepAt by mutableStateOf<Long?>(null)
    /** Playback stopped by itself: nothing starts again until a key is pressed. */
    var resting by mutableStateOf(false)
    /** A short message at the bottom of the screen. */
    val notice = mutableStateOf<String?>(null)

    /** Ends every connection and makes no new ones until a profile is chosen. The logins stay on the TV. */
    fun closeSession() {
        prefs.closed = true
        entering = true
        inside = emptySet()
        scans.stop()
        scope.launch { keeper.settle() }
        scope.launch(Dispatchers.IO) { http.dispatcher.cancelAll(); pictures.dispatcher.cancelAll(); http.connectionPool.evictAll() }
    }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        prefs // before the database, whose absence tells that Stream is new here
        Updates.tidy(cacheDir) // an update ends the app before it can tidy up
        scope.launch(Dispatchers.IO) { cacheDir.resolve("rewind").deleteRecursively() }
        open()
        begin { repo.links = { peer -> nearby.trusted.find { it.id == peer }?.who }; repo.onChange = ::syncSoon; repo.onMove = { r, to -> prefs.chosen[r.told]?.let { prefs.choose(r.copy(start = to).told, it) } } }
        begin { gate }
        // What was left unfinished goes on, and so does a recording that should have begun.
        begin { snapshotFlow { front to prefs.closed }.collect { (here, closed) -> if (here && !closed) keeper.settle() } }
        // What the other devices will record shows in the guide here too.
        begin { snapshotFlow { nearby.trusted.filter { it.sync }.map { it.id }.takeIf { front && !prefs.closed }.orEmpty() }.collectLatest { l -> if (l.isNotEmpty()) { delay(2500); while (true) { plans.look(true); delay(180_000) } } } }
        begin { plans.tell() }
        begin { Upkeep.settle(this@StreamApp, prefs.autoUpdate); snapshotFlow { front to prefs.closed }.collect { (here, closed) ->
            if (!here && renewLater) { renewLater = false; Upkeep.soon(this@StreamApp, 60_000L) }
            // The daily look may always fall while the session is closed.
            if (here && !closed && prefs.autoUpdate && due(prefs.looked, System.currentTimeMillis())) Upkeep.soon(this@StreamApp, 60_000L)
        } }
        // Nothing of this device is shared any more: no reason to stay awake, and the switch for it is gone.
        begin { repo.dao.lendsAny().distinctUntilChanged().collect { if (!it && prefs.shareClosed) { prefs.shareClosed = false; xyz.marclopez.stream.share.Ears.settle(this@StreamApp) } } }
        begin {
            repo.adopt(prefs.oldReminders); prefs.dropOldReminders()
            combine(repo.dao.reminders(), repo.profiles().map { it.firstOrNull()?.own }.distinctUntilChanged(), snapshotFlow { listOf(prefs.closed, seen, prefs.chosen) }) { _, _, _ -> }.collect { announce(this@StreamApp) } // also on leaving: the alarm may have come while the card had no time to
        }
        val shelf = HomeShelf(this, homeArt)
        begin {
            delay(3000) // the first screen comes first
            // Other apps can read what is there, so nothing of a locked viewer is.
            combine(repo.profiles().map { l -> l.firstOrNull()?.let { it.id to it.own } }.distinctUntilChanged(), snapshotFlow { prefs.homeShelf }, repo.viewers, locks.state.map { it != null }.distinctUntilChanged()) { p, on, all, pin ->
                p.takeIf { x -> on && !(pin && all.any { it.locked && it.id == viewerOf(x?.second ?: 0) }) }
            }.distinctUntilChanged()
                .flatMapLatest { x ->
                    if (x == null) return@flatMapLatest flowOf(emptyList())
                    val (p, own) = x
                    combine(repo.dao.continuing(own), repo.dao.recentChannels(own), combine(repo.dao.categories(p, Kind.LIVE), repo.dao.lockRows(p), locks.state) { _, _, _ -> }, repo.refresh.map { it.version }.distinctUntilChanged()) { a, b, _, _ -> repo.shelf(a, b) }
                }
                .debounce(300).distinctUntilChanged()
                .collect { withContext(Dispatchers.IO) { shelf.show(it, spoken().getString(R.string.live)) } }
        }
    }

    /** A picture was left out because it is on another site. */
    var artHeld by mutableStateOf(false); private set
    private val artRule = Interceptor { chain ->
        val data = chain.request.data
        val elsewhere = prefs.outsideArt
        if (data is String && !data.startsWith("${Still.SCHEME}://") && !mayLoad(data, elsewhere, if (elsewhere) emptySet() else ownHosts.filterNotNull().first())) {
            if (!elsewhere && mayLoad(data, true, emptySet())) artHeld = true
            ErrorResult(null, chain.request, IOException("not allowed"))
        } else {
            val w = (chain.size.width as? Dimension.Pixels)?.px ?: 0
            val h = (chain.size.height as? Dimension.Pixels)?.px ?: 0
            // Only upright cards: a wide picture comes in other sizes.
            val smaller = if (data is String && w in 1 until h) posterFor(data, w) else data
            if (smaller == data) chain.proceed() else chain.withRequest(chain.request.newBuilder().data(smaller).build()).proceed()
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(artRule); add(stills); add(NetworkFetcher.Factory(networkClient = { pictures.asNetworkClient() }, concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(pictureBudget(cacheDir.usableSpace)).build() }
        .allowRgb565(true)
        .crossfade(180)
        .build()
}

/** Artwork addresses come from the provider. They may only lead to the web, and to [own] servers alone if the viewer wants that. */
fun mayLoad(url: String, elsewhere: Boolean, own: Set<String?>): Boolean {
    val host = url.toHttpUrlOrNull()?.host ?: return false
    return elsewhere || host in own
}

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var _shareClosed by mutableStateOf(store.getBoolean("shareClosed", false))
    /** Shared files of this device can be read while Stream is closed too. */
    var shareClosed: Boolean get() = _shareClosed; set(v) { _shareClosed = v; store.edit().putBoolean("shareClosed", v).apply() }
    private var _audio by mutableStateOf(store.getString("audio", "")!!)
    /** Language code, or empty for the original track. */
    var audio: String get() = _audio; set(v) { _audio = v; store.edit().putString("audio", v).apply() }
    private var _subs by mutableStateOf(store.getString("subs", "")!!)
    /** Language code, or empty for none. */
    var subs: String get() = _subs; set(v) { _subs = v; store.edit().putString("subs", v).apply() }
    private var _subSize by mutableStateOf(store.getInt("subSize", 1))
    var subSize: Int get() = _subSize; set(v) { _subSize = v; store.edit().putInt("subSize", v).apply() }
    private var _subColour by mutableStateOf(store.getInt("subColour", 0))
    var subColour: Int get() = _subColour; set(v) { _subColour = v; store.edit().putInt("subColour", v).apply() }
    /** The folder that new films and recordings are saved in, or empty for the device itself. */
    private var _keepOn by mutableStateOf(store.getString("keepOn", "")!!)
    var keepOn: String get() = _keepOn; set(v) { _keepOn = v; store.edit().putString("keepOn", v).apply() }
    private var _backup by mutableStateOf(BackupOrder.entries.find { it.name == store.getString("backup", "") } ?: BackupOrder.LOWER)
    /** Which quality is tried first when a channel stops working, or none. */
    var backup: BackupOrder get() = _backup; set(v) { _backup = v; store.edit().putString("backup", v.name).apply() }
    private var _shape by mutableStateOf(store.getInt("shape", 0))
    /** How a picture that does not have the shape of the screen is shown: whole, cropped or stretched. */
    var shape: Int get() = _shape; set(v) { _shape = v; store.edit().putInt("shape", v).apply() }
    /** Milliseconds the sound comes later than the picture, or earlier below zero. It makes up for this TV or its speakers, so it stays here. */
    var soundDelay: Int get() = store.getInt("soundDelay", 0); set(v) = store.edit().putInt("soundDelay", v).apply()
    private var _matchRate by mutableStateOf(store.getBoolean("matchRate", true))
    var matchRate: Boolean get() = _matchRate; set(v) { _matchRate = v; store.edit().putBoolean("matchRate", v).apply() }
    private var _shelf by mutableStateOf(store.getBoolean("homeShelf", false))
    /** What was being watched, on the TV's home screen. Off until asked for: other apps can read it there. */
    var homeShelf: Boolean get() = _shelf; set(v) { _shelf = v; store.edit().putBoolean("homeShelf", v).apply() }
    init {
        // Off for somebody new, who is asked once. Whoever had Stream before keeps what they had.
        if (!store.contains("outsideArt")) context.getDatabasePath("stream.db").exists().let { old -> store.edit().putBoolean("outsideArt", old).putBoolean("askArt", !old).apply() }
    }
    private var _art by mutableStateOf(store.getBoolean("outsideArt", false))
    private var _askArt by mutableStateOf(store.getBoolean("askArt", false))
    /** Whether the viewer is still to be asked about [outsideArt]. */
    var askArt: Boolean get() = _askArt; set(v) { _askArt = v; store.edit().putBoolean("askArt", v).apply() }
    /** Whether posters and logos may come from servers the viewer did not add. */
    var outsideArt: Boolean get() = _art; set(v) { _art = v; askArt = false; store.edit().putBoolean("outsideArt", v).apply() }
    private var _preview by mutableStateOf(store.getBoolean("livePreview", true))
    var livePreview: Boolean get() = _preview; set(v) { _preview = v; store.edit().putBoolean("livePreview", v).apply() }
    private var _arrival by mutableStateOf(xyz.marclopez.stream.ui.Arrival.entries.find { it.name == store.getString("arrival", "") } ?: xyz.marclopez.stream.ui.Arrival.ASK)
    /** What happens to something another device sends while this one is playing. */
    var arrival: xyz.marclopez.stream.ui.Arrival get() = _arrival; set(v) { _arrival = v; store.edit().putString("arrival", v.name).apply() }
    private var _openAs by mutableStateOf(if (store.contains("openAs")) store.getLong("openAs", 0) else null)
    /** The viewer Stream opens with on this device. Null asks who is watching. */
    var openAs: Long? get() = _openAs; set(v) { _openAs = v; store.edit().apply { if (v == null) remove("openAs") else putLong("openAs", v) }.apply() }
    private var _startLast by mutableStateOf(store.getBoolean("startLast", false))
    /** Opening the app goes straight to the channel watched last. */
    var startLast: Boolean get() = _startLast; set(v) { _startLast = v; store.edit().putBoolean("startLast", v).apply() }
    var view: View get() = Look.view; set(v) { Look.view = v; store.edit().putString("view", v.name).apply() }
    var style: Style get() = Look.style; set(v) { Look.style = v; store.edit().putString("style", v.name).apply() }
    init {
        Look.view = View.entries.find { it.name == store.getString("view", null) } ?: View.DOCK
        Look.style = Style.entries.find { it.name == store.getString("style", null) } ?: Style.GLASS
    }
    /** Up to version 2.7 they were kept here. */
    val oldReminders: List<Reminder> get() = try { Json.decodeFromString(store.getString("reminders", "[]")!!) } catch (_: IllegalArgumentException) { emptyList() }
    fun dropOldReminders() = store.edit().remove("reminders").apply()
    private var _told by mutableStateOf(store.getStringSet("told", emptySet())!!.toSet())
    /** Reminders this device has shown. They stay set until the programme begins, for the viewer's other devices. */
    val told: Set<String> get() = _told
    @Synchronized fun tell(r: Reminder) {
        val old = System.currentTimeMillis() - 24 * 3_600_000L
        _told = _told.filterTo(HashSet()) { (it.split('|').getOrNull(1)?.toLongOrNull() ?: 0) > old } + r.told
        store.edit().putStringSet("told", _told).apply()
    }
    private inline fun <reified T> read(name: String): T? = try { store.getString(name, null)?.let { Json.decodeFromString<T>(it) } } catch (_: IllegalArgumentException) { null }
    private var _calendars by mutableStateOf(read<List<Calendar>>("calendars") ?: listOfNotNull(store.getLong("calendar", -1).takeIf { it >= 0 }?.let { Calendar(it, store.getString("calendarName", "")!!) }))
    /** The calendars of this phone that reminders can be written in. None until asked for: others may see them. Version 2.10 had only one. */
    var calendars: List<Calendar> get() = _calendars; set(v) { _calendars = v; store.edit().putString("calendars", Json.encodeToString(v)).apply() }
    /** Events written for reminders, by [line]. */
    var jotted: Map<String, Jotted>
        get() = read<Map<String, Jotted>>("events") ?: read<Map<String, Jotted>>("jotted").orEmpty().mapKeys { (k, j) -> line(k, j.calendar) }
        set(v) = store.edit().putString("events", Json.encodeToString(v)).apply()
    private var _chosen by mutableStateOf(read<Map<String, Set<String>>>("chosen").orEmpty())
    /** Where this phone tells about reminders, by [told], if the viewer said so. */
    val chosen: Map<String, Set<String>> get() = _chosen
    @Synchronized fun choose(told: String, places: Set<String>?) {
        val old = System.currentTimeMillis() - 24 * 3_600_000L
        _chosen = _chosen.filterKeys { it != told && (it.split('|').getOrNull(1)?.toLongOrNull() ?: 0) > old } + (places?.let { mapOf(told to it) }.orEmpty())
        store.edit().putString("chosen", Json.encodeToString(_chosen)).apply()
    }
    private var _bellAsked by mutableStateOf(store.getBoolean("bellAsked", false))
    /** Whether the viewer was asked to let reminders through. */
    var bellAsked: Boolean get() = _bellAsked; set(v) { _bellAsked = v; store.edit().putBoolean("bellAsked", v).apply() }
    /** The last things looked for and opened, per profile and viewer. Kept on this device; cleared with the viewing history. */
    fun searches(profile: Long): List<String> = store.getString("searches/$profile", null)?.split('\n').orEmpty()
    fun searched(profile: Long, text: String) {
        val t = text.trim().replace('\n', ' ')
        if (t.length > 1) store.edit().putString("searches/$profile", (listOf(t) + searches(profile).filterNot { it.equals(t, true) }).take(8).joinToString("\n")).apply()
    }
    fun forgetSearches(profile: Long) = store.edit().remove("searches/$profile").apply()
    private var _closed by mutableStateOf(store.getBoolean("closed", false))
    /** The viewer closed the session: nothing connects until they choose a profile again, also after a restart. */
    var closed: Boolean get() = _closed; set(v) { _closed = v; store.edit().putBoolean("closed", v).apply() }
    private var _tips by mutableStateOf(store.getString("tips", "")!!)
    /** Whether the first tips are still to be shown: "due" or "done", or empty before anybody asked. */
    var tips: String get() = _tips; set(v) { _tips = v; store.edit().putString("tips", v).apply() }
    private var _news by mutableStateOf(store.getString("news", "")!!)
    /** The last version whose news were shown. */
    var news: String get() = _news; set(v) { _news = v; store.edit().putString("news", v).apply() }
    private var _updating by mutableStateOf(store.getString("updating", "")!!)
    /** The version Android was asked to install here. If that is what runs at the next start, the viewer is told. */
    var updating: String get() = _updating; set(v) { _updating = v; store.edit().putString("updating", v).apply() }
    private var _autoUpdate by mutableStateOf(store.getBoolean("autoUpdate", false))
    /** Whether Stream looks for newer versions, and installs them, without being asked. Off until turned on. */
    var autoUpdate: Boolean get() = _autoUpdate; set(v) { _autoUpdate = v; store.edit().putBoolean("autoUpdate", v).apply(); if (!v) { newer = null; looked = 0 } }
    /** When GitHub was last asked that way. */
    var looked: Long get() = store.getLong("looked", 0); set(v) = store.edit().putLong("looked", v).apply()
    private var _newer by mutableStateOf(read<Newer>("newer"))
    /** The newer version found that way. */
    var newer: Newer? get() = _newer; set(v) { _newer = v; store.edit().putString("newer", v?.let { Json.encodeToString(it) }).apply() }
    // The ball belongs to this device: none of this is synced or exported.
    private var _ball by mutableStateOf(store.getString("ball", "")!!)
    /** Whether the ball stands in the "menu" or is "gone" from it. Empty before the first start with it. */
    var ball: String get() = _ball; set(v) { _ball = v; store.edit().putString("ball", v).apply() }
    private var _hints by mutableStateOf(store.getBoolean("hints", true))
    /** Whether the ball may point out a shorter way now and then. */
    var hints: Boolean get() = _hints; set(v) { _hints = v; store.edit().putBoolean("hints", v).apply() }
    /** Hints already given. */
    var hinted: Set<String> get() = store.getStringSet("hinted", emptySet())!!.toSet(); set(v) = store.edit().putStringSet("hinted", v).apply()
    /** The day of the last hint, counted from 1970. */
    var hintDay: Long get() = store.getLong("hintDay", 0); set(v) = store.edit().putLong("hintDay", v).apply()
    private var _language by mutableStateOf(store.getString("language", "")!!)
    /** Language of the interface, or empty for the TV's own. */
    var language: String get() = _language; set(v) { _language = v; store.edit().putString("language", v).commit() }
    private var _decode by mutableStateOf(store.getBoolean("decode", false))
    var alwaysDecode: Boolean get() = _decode; set(v) { _decode = v; store.edit().putBoolean("decode", v).apply() }
}
