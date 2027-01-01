package xyz.marclopez.stream.catalog

import xyz.marclopez.stream.files.Kept
import xyz.marclopez.stream.files.KeptState
import xyz.marclopez.stream.source.Problem
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.migration.Migration
import android.content.Context
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import xyz.marclopez.stream.files.PlaceRow
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** For FREE, [Profile.base] holds a country code. */
/** [kinds] are what it can hold. */
enum class Login(val kinds: List<Kind> = listOf(Kind.MOVIE, Kind.SERIES, Kind.LIVE)) {
    XTREAM, LINK, FILE,
    /** Free channels come without films or series. */
    FREE(listOf(Kind.LIVE)),
    /** The viewer's own files. */
    FILES(listOf(Kind.MOVIE, Kind.SERIES)),
}

/** As the app sees it. It is stored as a [ProfileRow]. */
data class Profile(
    val id: Long = 0,
    val name: String,
    val login: Login,
    val base: String,
    /** Encrypted [xyz.marclopez.stream.source.Credentials]. */
    val secret: String,
    val lastUsed: Long = 0,
    val expiresAt: Long? = null,
    val maxConnections: Int? = null,
    val timezone: String? = null,
    val liveFormat: String? = null,
    val moviesAt: Long = 0,
    val seriesAt: Long = 0,
    val liveAt: Long = 0,
    val guideAt: Long = 0,
    /** What the source was asked for and does not have. Not stored: it follows from the catalogue. */
    val empty: Set<Kind> = emptySet(),
    /** Who is watching. Not stored here either. */
    val viewer: Long = 0,
    /** Some categories, here or in another profile, are switched off for whoever is watching. */
    val limited: Boolean = false,
) {
    /** What favourites, history and all else of this viewer's own go by. */
    val own get() = own(id, viewer)
}

/**
 * Somebody who watches on this device. All share the profiles, their catalogue and the locks; the rest is everyone's own.
 * There is no row until somebody gives a name. What was there before belongs to number 0, whose rows carry the plain id of the profile.
 */
@Entity
data class Viewer(@PrimaryKey val id: Long, val name: String, val lastUsed: Long = 0, /** Only the PIN leads to what is theirs, as long as there is one. */ @ColumnInfo(defaultValue = "0") val locked: Boolean = false, /** Sees nothing but what was [Allowed]. */ @ColumnInfo(defaultValue = "0") val kids: Boolean = false)

/** A profile that is not for everybody, and one of those it is for. One without any is for all, also for whoever comes later. */
@Entity(primaryKeys = ["profileId", "viewer"])
data class Given(val profileId: Long, val viewer: Long)

/** A category that a [viewer] for kids can see. All others are left out by the queries themselves. */
@Entity(primaryKeys = ["viewer", "profileId", "kind", "category"])
data class Allowed(val viewer: Long, val profileId: Long, val kind: Kind, val category: String)

/** A category that a [viewer] who is not for kids does not see. Whatever is not here they do see, also what is new. */
@Entity(primaryKeys = ["viewer", "profileId", "kind", "category"])
data class Denied(val viewer: Long, val profileId: Long, val kind: Kind, val category: String)

/** When a [viewer] last chose a profile, so that everyone finds the one they left. */
@Entity(primaryKeys = ["viewer", "profileId"])
data class Used(val viewer: Long, val profileId: Long, val at: Long)

/** Whether viewer [id] can be deleted: somebody who is not a child has to be left, and the main one goes only while somebody else is [watching]. */
fun mayGo(id: Long, all: List<Viewer>, watching: Long): Boolean =
    all.any { it.id == id } && all.any { it.id != id && !it.kids } && (id != all.minOf { it.id } || id != watching)

/** The most viewers a device can have. */
const val MOST_VIEWERS = 8
private const val SHIFT = 32
/** In queries: leaves the id of the profile, whoever the viewer is. */
private const val SOURCE = "4294967295"
/** Stands in the profileId of everything that belongs to one viewer. */
fun own(profile: Long, viewer: Long) = profile + (viewer shl SHIFT)
/** The profile that [own] is about. */
fun sourceOf(own: Long) = own and 0xFFFFFFFFL
fun viewerOf(own: Long) = own shr SHIFT
/** Two names that look alike are the same one. */
fun nameKey(name: String) = java.text.Normalizer.normalize(name.trim(), java.text.Normalizer.Form.NFKC).lowercase(java.util.Locale.ROOT)

/** What is stored: everything about the account itself is in [sealed], which only this device can read. */
@Entity(tableName = "Profile")
data class ProfileRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val login: Login,
    /** Encrypted [Account]. */
    val sealed: String,
    val lastUsed: Long = 0,
    val liveFormat: String? = null,
    val moviesAt: Long = 0,
    val seriesAt: Long = 0,
    val liveAt: Long = 0,
    val guideAt: Long = 0,
)

@Serializable
data class Account(val name: String = "", val base: String = "", val secret: String = "", val expiresAt: Long? = null, val maxConnections: Int? = null, val timezone: String? = null) {
    fun seal(secrets: Secrets) = secrets.hide(Json.encodeToString(serializer(), this))
    companion object {
        /** An empty account when the device has lost its key, so that it is simply asked for again. */
        fun open(s: String, secrets: Secrets) = try { Json.decodeFromString(serializer(), secrets.show(s)) } catch (_: IllegalArgumentException) { Account() }
    }
}

fun Profile.row(secrets: Secrets) = ProfileRow(id, login, Account(name, base, secret, expiresAt, maxConnections, timezone).seal(secrets), lastUsed, liveFormat, moviesAt, seriesAt, liveAt, guideAt)
fun ProfileRow.open(secrets: Secrets) = Account.open(sealed, secrets).let { Profile(id, it.name, login, it.base, it.secret, lastUsed, it.expiresAt, it.maxConnections, it.timezone, liveFormat, moviesAt, seriesAt, liveAt, guideAt) }

@Entity(primaryKeys = ["profileId", "kind", "remoteId"])
data class Category(
    val profileId: Long,
    val kind: Kind,
    val remoteId: String,
    val name: String,
    val position: Int,
    val hidden: Boolean = false,
    val adult: Boolean = false,
    val openedAt: Long = 0,
)

/** Rows still downloading carry the negated profile id until the whole section has arrived. */
@Entity(
    indices = [
        Index("profileId", "kind", "key", unique = true),
        Index("profileId", "kind", "categoryId", "added"),
        Index("profileId", "kind", "added"),
    ],
)
data class Item(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val kind: Kind,
    val key: String,
    val title: String,
    val rawTitle: String,
    val searchText: String,
    val categoryId: String,
    val position: Int,
    val year: Int? = null,
    val quality: String? = null,
    val poster: String? = null,
    val rating: Double? = null,
    val added: Long = 0,
    val ext: String? = null,
    val url: String? = null,
    val epgId: String? = null,
    val archiveDays: Int = 0,
    val adult: Boolean = false,
    val plot: String? = null,
    /** What a channel is called by on the remote, where the source gives one. */
    val number: Int? = null,
)

@Fts4(contentEntity = Item::class)
@Entity(tableName = "ItemFts")
data class ItemFts(val searchText: String)

@Entity(primaryKeys = ["profileId", "kind", "key"])
data class Detail(
    val profileId: Long,
    val kind: Kind,
    val key: String,
    val plot: String?,
    val cast: String?,
    val director: String?,
    val genre: String?,
    val durationSecs: Int,
    val backdrop: String?,
    val poster: String?,
    val rating: Double?,
    val year: Int?,
    val fetchedAt: Long,
    /** Its name on YouTube, when the provider gives one. */
    val trailer: String? = null,
)

@Entity(primaryKeys = ["profileId", "seriesKey", "key"])
data class Episode(
    val profileId: Long,
    val seriesKey: String,
    val key: String,
    val season: Int,
    val number: Int,
    val title: String,
    val plot: String?,
    val image: String?,
    val durationSecs: Int,
    val ext: String?,
    val url: String?,
)

@Entity(primaryKeys = ["profileId", "kind", "key"])
data class Favourite(val profileId: Long, val kind: Kind, val key: String, val addedAt: Long)

/** [group] is the film itself, or the series an episode belongs to. */
@Entity(primaryKeys = ["profileId", "kind", "key"], indices = [Index("profileId", "kind", "group")])
data class Progress(
    val profileId: Long,
    val kind: Kind,
    val key: String,
    val group: String,
    val positionMs: Long,
    val durationMs: Long,
    val watched: Boolean,
    val updatedAt: Long,
    val season: Int = 0,
    val number: Int = 0,
) {
    val fraction get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** A channel the viewer does not want to see. Kept apart from [Item], which is written anew at every refresh. */
@Entity(primaryKeys = ["profileId", "key"])
data class HiddenChannel(val profileId: Long, val key: String)

/** The PIN, sealed, and whether what it locks is [shut] away. There is one row, or none without a PIN. */
@Entity
data class Gate(@PrimaryKey val id: Int = 0, val pin: String, val shut: Boolean, val wrong: Int = 0)

/** A whole [category] or a single title. Providers list the same title several times and replace it now and then, so it is known by [name] and [year] too. Not [locked] means that something adult, which is locked by itself, was opened for good. */
@Entity(primaryKeys = ["profileId", "kind", "category", "key"])
data class Lock(val profileId: Long, val kind: Kind, val category: Boolean, val key: String, val locked: Boolean, val name: String = "", val year: Int? = null)

/** How often a channel was watched. */
@Entity(primaryKeys = ["profileId", "key"])
data class Watched(val profileId: Long, val key: String, val times: Int, val lastAt: Long)

/** How many [seconds] before the end of an episode the next one is offered, for a whole series. Only where it was chosen. */
@Entity(primaryKeys = ["profileId", "key"])
data class Lead(val profileId: Long, val key: String, val seconds: Int)

/** The sound and subtitles chosen for a film, a whole series or a channel. Null where nothing was chosen, empty for no subtitles. */
@Entity(primaryKeys = ["profileId", "kind", "key"])
data class Chosen(val profileId: Long, val kind: Kind, val key: String, val audio: String? = null, val subs: String? = null)

/** A list the viewer made. [uid] is what it is called between devices. */
@Entity(indices = [Index("profileId")])
data class MyList(@PrimaryKey(autoGenerate = true) val id: Long = 0, val profileId: Long, val name: String, val createdAt: Long, val uid: String = java.util.UUID.randomUUID().toString().replace("-", "").take(16))

@Entity(primaryKeys = ["listId", "kind", "key"])
data class Listed(val listId: Long, val kind: Kind, val key: String, val addedAt: Long)

class ListedItem(@androidx.room.Embedded val item: Item, val listId: Long)

@Entity(primaryKeys = ["profileId", "channel", "start"], indices = [Index("stop")])
data class Programme(
    val profileId: Long, val channel: String, val start: Long, val stop: Long, val title: String, val desc: String?,
    /** What it is searched by: a space before every word, no accents. Filled in when it is saved. */
    @ColumnInfo(defaultValue = "") val words: String = "",
) {
    fun searchable() = copy(words = " " + TitleCleaner.normalise(title + " " + desc.orEmpty().take(300)))
}

private const val SAME = "(l.`key` = i.`key` OR l.name != '' AND l.name = i.searchText AND (l.year IS NULL OR i.year IS NULL OR l.year = i.year))"
private const val TITLE_LOCK = "(SELECT MAX(l.locked) FROM `Lock` l WHERE l.profileId = i.profileId AND l.kind = i.kind AND l.category = 0 AND $SAME)"
private const val CATEGORY_LOCK = "(SELECT l.locked FROM `Lock` l WHERE l.profileId = i.profileId AND l.kind = i.kind AND l.category = 1 AND l.`key` = i.categoryId)"
private const val ADULT_CATEGORY = "(SELECT k.adult FROM Category k WHERE k.profileId = i.profileId AND k.kind = i.kind AND k.remoteId = i.categoryId)"
/** Whether a title i or its category is locked, with the PIN entered or not. */
private const val MARKED = "(COALESCE($TITLE_LOCK, $CATEGORY_LOCK, i.adult) = 1 OR COALESCE($CATEGORY_LOCK, $ADULT_CATEGORY, 0) = 1)"
private const val SHUT = "EXISTS (SELECT 1 FROM Gate WHERE shut = 1)"
/** Leaves out what is locked, until the PIN is entered. */
private const val UNLOCKED = "AND NOT ($SHUT AND $MARKED) "
/** Who is watching, see [CatalogDao.viewer], and whether they are a child. */
private const val WATCHER = "(SELECT v.id FROM Viewer v ORDER BY v.lastUsed DESC, v.id LIMIT 1)"
private const val KID = "(COALESCE((SELECT v.kids FROM Viewer v ORDER BY v.lastUsed DESC, v.id LIMIT 1), 0) = 1)"
/** Chosen for that child. What is locked never is, not even while the PIN has opened it. */
private const val CHOSEN = "(EXISTS (SELECT 1 FROM Allowed a WHERE a.viewer = $WATCHER AND a.profileId = i.profileId AND a.kind = i.kind AND a.category = i.categoryId) AND NOT $MARKED)"
/** Switched off for whoever is watching. A child has [CHOSEN] instead. */
private const val REFUSED = "(EXISTS (SELECT 1 FROM Denied d WHERE d.viewer = $WATCHER AND d.profileId = i.profileId AND d.kind = i.kind AND d.category = i.categoryId) AND NOT $KID)"
/** Leaves out what is locked or switched off, and for a child everything that was not chosen. */
internal const val FREE = UNLOCKED + "AND NOT ($KID AND NOT $CHOSEN) AND NOT $REFUSED "
/** The same for a line x of the viewing history. */
private const val FREE_PAST = "AND NOT ($SHUT AND EXISTS (SELECT 1 FROM Item i WHERE i.profileId = (x.profileId & $SOURCE) AND i.kind = x.kind AND i.`key` = x.`group` AND $MARKED)) " +
    "AND NOT ($KID AND NOT EXISTS (SELECT 1 FROM Item i WHERE i.profileId = (x.profileId & $SOURCE) AND i.kind = x.kind AND i.`key` = x.`group` AND $CHOSEN)) " +
    "AND NOT EXISTS (SELECT 1 FROM Item i WHERE i.profileId = (x.profileId & $SOURCE) AND i.kind = x.kind AND i.`key` = x.`group` AND $REFUSED) "

/** Leaves out what is locked, and single channels that were hidden. */
private const val SHOWN = FREE + "AND NOT EXISTS (SELECT 1 FROM HiddenChannel h WHERE h.profileId = i.profileId AND h.`key` = i.`key` AND i.kind = 'LIVE') "

private const val VISIBLE =
    "FROM Item i CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
        "WHERE i.profileId = :p AND i.kind = :kind AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $SHOWN"

/** Channels whose whole guide is kept: every viewer's favourites and recently opened categories. */
private const val WANTED =
    "FROM Item i LEFT JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
        "WHERE i.profileId = :p AND i.kind = 'LIVE' AND i.epgId IS NOT NULL AND " +
        "(i.`key` IN (SELECT f.`key` FROM Favourite f WHERE f.kind = 'LIVE' AND (f.profileId & $SOURCE) = :p) OR c.openedAt > :since)"

@Dao
interface CatalogDao {
    @Query("SELECT * FROM Profile ORDER BY lastUsed DESC") fun profileRows(): Flow<List<ProfileRow>>
    @Query("SELECT * FROM Profile WHERE id = :id") suspend fun profileRow(id: Long): ProfileRow?
    @Insert suspend fun addProfile(p: ProfileRow): Long
    @Update suspend fun updateProfile(p: ProfileRow)
    /** Makes it the one in use for whoever is watching, and for nobody else. Always the latest, also when the clock went back. */
    @Query("INSERT OR REPLACE INTO Used (viewer, profileId, at) SELECT COALESCE($WATCHER, 0), :id, MAX(:now, COALESCE((SELECT MAX(u.at) + 1 FROM Used u WHERE u.viewer = COALESCE($WATCHER, 0)), 0))") suspend fun touch(id: Long, now: Long)
    @Query("SELECT * FROM Used") fun usedFlow(): Flow<List<Used>>
    @Query("DELETE FROM Used WHERE profileId = :p") suspend fun dropUsedIn(p: Long)
    @Query("DELETE FROM Used WHERE viewer = :viewer") suspend fun dropUsed(viewer: Long)
    /** Somebody new starts where whoever adds them is. */
    @Query("INSERT OR REPLACE INTO Used (viewer, profileId, at) SELECT :to, u.profileId, u.at FROM Used u WHERE u.viewer = $WATCHER") suspend fun copyUsed(to: Long)
    /** Adds it, and goes on with it. */
    @Transaction suspend fun enter(p: ProfileRow, now: Long): Long = addProfile(p).also { touch(it, now) }
    @Query("UPDATE Profile SET liveFormat = :f WHERE id = :id") suspend fun liveFormat(id: Long, f: String)
    @Query("UPDATE Profile SET guideAt = :t WHERE id = :id") suspend fun guideAt(id: Long, t: Long)
    @Query("UPDATE Profile SET sealed = :sealed WHERE id = :id") suspend fun account(id: Long, sealed: String)
    /** Changes only the account, whatever else was updated meanwhile. */
    @Transaction suspend fun account(id: Long, secrets: Secrets, change: (Account) -> Account) {
        profileRow(id)?.let { account(id, change(Account.open(it.sealed, secrets)).seal(secrets)) }
    }
    @Query(
        "UPDATE Profile SET moviesAt = CASE WHEN :kind = 'MOVIE' THEN :t ELSE moviesAt END, " +
            "seriesAt = CASE WHEN :kind = 'SERIES' THEN :t ELSE seriesAt END, " +
            "liveAt = CASE WHEN :kind = 'LIVE' THEN :t ELSE liveAt END WHERE id = :id",
    )
    suspend fun refreshed(id: Long, kind: Kind, t: Long)

    @Query("DELETE FROM Profile WHERE id = :p") suspend fun dropProfile(p: Long)
    @Query("DELETE FROM Category WHERE profileId = :p") suspend fun dropCategories(p: Long)
    @Query("DELETE FROM Item WHERE profileId = :p OR profileId = -:p") suspend fun dropItems(p: Long)
    @Query("DELETE FROM Detail WHERE profileId = :p") suspend fun dropDetails(p: Long)
    @Query("DELETE FROM Episode WHERE profileId = :p OR profileId = -:p") suspend fun dropEpisodes(p: Long)
    @Query("DELETE FROM Favourite WHERE profileId = :p") suspend fun dropFavourites(p: Long)
    @Query("DELETE FROM Progress WHERE profileId = :p") suspend fun dropProgress(p: Long)
    @Query("DELETE FROM Programme WHERE profileId = :p") suspend fun dropProgrammes(p: Long)

    @Transaction
    suspend fun deleteProfile(p: Long) {
        for (v in seats()) dropOwn(own(p, v))
        dropItems(p); dropEpisodes(p); dropDetails(p); dropCategories(p)
        dropHidden(p); dropChanges(p); dropProgrammes(p); dropLocks(p); dropPlaces(p); dropAllowedIn(p); dropDeniedIn(p); dropUsedIn(p); dropGiven(p); dropProfile(p)
        nobodyWithout()
    }

    // Viewers. What a query calls :o belongs to one of them, see [own].
    @Query("SELECT * FROM Viewer ORDER BY id") fun viewersFlow(): Flow<List<Viewer>>
    @Query("SELECT * FROM Viewer ORDER BY id") suspend fun viewers(): List<Viewer>
    /** Who is watching. */
    @Query("SELECT COALESCE((SELECT id FROM Viewer ORDER BY lastUsed DESC, id LIMIT 1), 0)") suspend fun viewer(): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveViewer(v: Viewer)
    @Query("UPDATE Viewer SET lastUsed = :now WHERE id = :id") suspend fun useViewer(id: Long, now: Long)
    /** Always the latest, also when the clock went back: a TV may start with a wrong one. */
    @Query("UPDATE Viewer SET lastUsed = MAX(:now, (SELECT MAX(lastUsed) + 1 FROM Viewer)) WHERE id = :id") suspend fun switchTo(id: Long, now: Long)
    @Query("UPDATE Viewer SET name = :name WHERE id = :id") suspend fun nameViewer(id: Long, name: String)
    @Query("DELETE FROM Viewer WHERE id = :id") suspend fun dropViewer(id: Long)
    @Query("UPDATE Viewer SET locked = :on WHERE id = :id") suspend fun markViewer(id: Long, on: Boolean)
    @Transaction suspend fun lockViewer(id: Long, on: Boolean) { if (id == 0L && viewers().isEmpty()) saveViewer(Viewer(0, "", locked = on)) else markViewer(id, on) }
    @Query("SELECT * FROM Given") fun givenFlow(): Flow<List<Given>>
    @Query("SELECT * FROM Given") suspend fun given(): List<Given>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveGiven(l: List<Given>)
    @Query("DELETE FROM Given WHERE profileId = :p") suspend fun dropGiven(p: Long)
    @Query("DELETE FROM Given WHERE viewer = :viewer") suspend fun dropGivenTo(viewer: Long)
    @Query("SELECT p.id FROM Profile p LEFT JOIN Used u ON u.profileId = p.id AND u.viewer = COALESCE($WATCHER, 0) ORDER BY COALESCE(u.at, 0) DESC, p.lastUsed DESC, p.id") suspend fun profilesByUse(): List<Long>
    /** Makes the profile one for [to] alone, or for all if that is everybody. Returns who would be left without any profile, in which case nothing changes. */
    @Transaction suspend fun give(p: Long, to: Set<Long>): Viewer? {
        val all = viewers().ifEmpty { listOf(Viewer(0, "")) }
        // Nobody at all would read as everybody.
        if (all.none { it.id in to }) return all.first()
        val rest = given().filter { it.profileId != p }.groupBy({ it.profileId }, { it.viewer }); val others = profileIds() - p
        all.find { v -> v.id !in to && others.none { rest[it]?.contains(v.id) ?: true } }?.let { return it }
        dropGiven(p)
        if (all.any { it.id !in to }) saveGiven(all.filter { it.id in to }.map { Given(p, it.id) })
        return null
    }
    /** Somebody who adds to a profile has to find it. */
    @Transaction suspend fun letIn(p: Long, viewer: Long) { if (given().any { it.profileId == p }) saveGiven(listOf(Given(p, viewer))) }
    /** Whoever has no profile left gets the one in use, never one that whoever is watching does not have. */
    @Transaction suspend fun nobodyWithout() {
        val l = profilesByUse().ifEmpty { return }; val by = given().groupBy({ it.profileId }, { it.viewer })
        for (v in viewers()) if (l.none { by[it]?.contains(v.id) ?: true }) saveGiven(listOf(Given(l.firstOrNull { by[it]?.contains(viewer()) ?: true } ?: l.first(), v.id)))
    }
    @Query("SELECT id FROM Profile") suspend fun profileIds(): List<Long>
    /** Everybody there may be something of. */
    suspend fun seats(): Set<Long> = viewers().mapTo(linkedSetOf(0L)) { it.id }
    /** Hidden channels are for all viewers, and so are the marks that go with them. */
    @Query("DELETE FROM `Change` WHERE profileId = :o AND what != 'hide'") suspend fun dropOwnChanges(o: Long)
    /** All that one viewer has in one profile. */
    @Transaction suspend fun dropOwn(o: Long) {
        dropFavourites(o); dropEntries(o); dropLists(o); dropWatched(o); dropChosen(o); dropLeads(o); dropReminders(o); dropOwnChanges(o); dropProgress(o)
    }
    /** One more, beside the main one, who has all there was before and may have no name yet. Null if the name is taken or there are too many. */
    @Transaction suspend fun admit(name: String, now: Long): Long? {
        val all = viewers()
        if (all.size >= MOST_VIEWERS || all.any { nameKey(it.name) == nameKey(name) }) return null
        if (all.isEmpty()) saveViewer(Viewer(0, "", now))
        val id = (all.maxOfOrNull { it.id } ?: 0) + 1
        // Somebody deleted may have had the same number, and a film they left may have been noted down after that.
        for (p in profileIds()) dropOwn(own(p, id))
        dropAllowed(id); dropDenied(id); dropUsed(id); copyUsed(id); dropGivenTo(id)
        saveViewer(Viewer(id, name)); nobodyWithout(); return id
    }
    @Transaction suspend fun renameViewer(id: Long, name: String): Boolean {
        if (viewers().any { it.id != id && nameKey(it.name) == nameKey(name) }) return false
        if (id == 0L && viewers().isEmpty()) saveViewer(Viewer(0, name)) else nameViewer(id, name)
        return true
    }
    /** Not the last one, see [mayGo]. */
    @Transaction suspend fun deleteViewer(id: Long): Boolean {
        if (!mayGo(id, viewers(), viewer())) return false
        for (p in profileIds()) dropOwn(own(p, id))
        // What was for them alone goes to the first one left who is not a child: without anybody it would be for all.
        val theirs = given().groupBy { it.profileId }.filterValues { l -> l.all { it.viewer == id } }.keys
        dropAllowed(id); dropDenied(id); dropUsed(id); dropGivenTo(id); dropViewer(id)
        val heir = viewers().first { !it.kids }.id
        saveGiven(theirs.map { Given(it, heir) }); return true
    }

    // Saved on this device
    @Query("SELECT * FROM Kept ORDER BY addedAt DESC, id DESC") fun keptFlow(): Flow<List<Kept>>
    @Query("SELECT * FROM Kept ORDER BY addedAt, id") suspend fun kept(): List<Kept>
    @Query("SELECT * FROM Kept WHERE id = :id") suspend fun kept(id: Long): Kept?
    @Query("SELECT * FROM Kept WHERE source = :p AND kind = :kind AND `key` = :key AND state = 'DONE' ORDER BY id DESC LIMIT 1") suspend fun keptCopy(p: Long, kind: Kind, key: String): Kept?
    @Insert suspend fun keep(x: Kept): Long
    @Query("UPDATE Kept SET state = :state, problem = :problem WHERE id = :id") suspend fun keptIs(id: Long, state: KeptState, problem: Problem? = null)
    @Query("UPDATE Kept SET done = :done, size = :size WHERE id = :id") suspend fun keptHas(id: Long, done: Long, size: Long)
    @Query("UPDATE Kept SET path = :path WHERE id = :id") suspend fun keptAt(id: Long, path: String)
    @Query("UPDATE Kept SET stop = :stop WHERE id = :id") suspend fun keptUntil(id: Long, stop: Long)
    @Query("DELETE FROM Kept WHERE id = :id") suspend fun dropKept(id: Long)

    // Places with the viewer's own files. The key of everything in a place starts with its id, and all ids are equally long.
    @Query("SELECT * FROM Place WHERE profileId = :p ORDER BY rowid") fun placesFlow(p: Long): Flow<List<PlaceRow>>
    @Query("SELECT * FROM Place WHERE profileId = :p ORDER BY rowid") suspend fun places(p: Long): List<PlaceRow>
    @Query("SELECT * FROM Place") suspend fun allPlaces(): List<PlaceRow>
    @Query("SELECT EXISTS (SELECT 1 FROM Place WHERE shared = 1)") fun sharesAny(): Flow<Boolean>
    /** Files on this device itself are shared. */
    @Query("SELECT EXISTS (SELECT 1 FROM Place WHERE shared = 1 AND type IN ('FOLDER', 'FILM', 'KEPT'))") fun lendsAny(): Flow<Boolean>
    /** The place with what Stream itself saved on this device. There is one at most. */
    @Query("SELECT * FROM Place WHERE type = 'KEPT' LIMIT 1") suspend fun keptPlace(): PlaceRow?
    @Query("SELECT * FROM Place WHERE type = 'KEPT' LIMIT 1") fun keptPlaceFlow(): Flow<PlaceRow?>
    @Query("SELECT * FROM Place WHERE id = :id") suspend fun place(id: String): PlaceRow?
    /** Changed where it is: replacing it would move it to the end. */
    @Upsert suspend fun savePlace(x: PlaceRow)
    @Query("UPDATE Place SET scannedAt = :t WHERE id = :id") suspend fun scanned(id: String, t: Long)
    @Query("DELETE FROM Place WHERE profileId = :p") suspend fun dropPlaces(p: Long)
    @Query("DELETE FROM Place WHERE id = :id") suspend fun dropPlace(id: String)
    @Query("SELECT * FROM Item WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun itemsIn(p: Long, id: String): List<Item>
    @Query("SELECT * FROM Episode WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun episodesIn(p: Long, id: String): List<Episode>
    @Query("DELETE FROM Item WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropItemsIn(p: Long, id: String)
    @Query("DELETE FROM Episode WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropEpisodesIn(p: Long, id: String)
    @Query("DELETE FROM Detail WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropDetailsIn(p: Long, id: String)
    @Query("DELETE FROM Favourite WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropFavouritesIn(p: Long, id: String)
    @Query("DELETE FROM Progress WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropProgressIn(p: Long, id: String)
    @Query("DELETE FROM Chosen WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropChosenIn(p: Long, id: String)
    @Query("DELETE FROM `Lock` WHERE profileId = :p AND category = 0 AND substr(`key`, 1, length(:id)) = :id") suspend fun dropLocksIn(p: Long, id: String)
    @Query("DELETE FROM Listed WHERE listId IN (SELECT id FROM MyList WHERE profileId = :p) AND substr(`key`, 1, length(:id)) = :id") suspend fun dropListedIn(p: Long, id: String)
    @Query("DELETE FROM Lead WHERE profileId = :p AND substr(`key`, 1, length(:id)) = :id") suspend fun dropLeadsIn(p: Long, id: String)
    @Query("DELETE FROM `Change` WHERE profileId = :p AND instr(`key`, :id) > 0") suspend fun dropChangesIn(p: Long, id: String)
    @Query("DELETE FROM Category WHERE profileId = :p AND NOT EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = Category.kind AND i.categoryId = Category.remoteId)") suspend fun dropEmptyCategories(p: Long)
    @Transaction suspend fun removePlace(p: Long, id: String) {
        dropItemsIn(p, id); dropEpisodesIn(p, id); dropDetailsIn(p, id); dropLocksIn(p, id)
        for (v in seats()) own(p, v).let { o -> dropFavouritesIn(o, id); dropProgressIn(o, id); dropChosenIn(o, id); dropLeadsIn(o, id); dropListedIn(o, id); dropChangesIn(o, id) }
        dropEmptyCategories(p); dropPlace(id)
    }

    // Locks
    @Query("SELECT * FROM Gate") fun gateFlow(): Flow<Gate?>
    @Query("SELECT * FROM Gate") suspend fun gate(): Gate?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveGate(g: Gate)
    @Query("UPDATE Gate SET wrong = :n") suspend fun wrongTries(n: Int)
    @Query("UPDATE Gate SET shut = 0, wrong = 0") suspend fun openGate()
    @Query("UPDATE Gate SET shut = 1 WHERE shut = 0") suspend fun shutGate()
    @Query("DELETE FROM Gate") suspend fun dropGate()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun lock(l: Lock)
    @Query("DELETE FROM `Lock` WHERE rowid IN (SELECT l.rowid FROM `Lock` l JOIN Item i ON i.profileId = l.profileId AND i.kind = l.kind WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND l.category = 0 AND $SAME)") suspend fun forgetLock(p: Long, kind: Kind, key: String)
    /** Every copy of a title at once. */
    @Transaction suspend fun lockTitle(i: Item, on: Boolean) { forgetLock(i.profileId, i.kind, i.key); lock(Lock(i.profileId, i.kind, false, i.key, on, i.searchText, i.year)) }
    @Query("SELECT * FROM `Lock` WHERE profileId = :p") fun lockRows(p: Long): Flow<List<Lock>>
    @Query("DELETE FROM `Lock` WHERE profileId = :p") suspend fun dropLocks(p: Long)
    @Query("SELECT EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND $MARKED)") suspend fun isMarked(p: Long, kind: Kind, key: String): Boolean
    /** Whether others should never see it, not even while the PIN is entered. */
    @Query("SELECT EXISTS (SELECT 1 FROM Gate) AND EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND $MARKED)") suspend fun isPrivate(p: Long, kind: Kind, key: String): Boolean
    /** Whether the PIN has to be entered for it now. */
    @Query("SELECT $SHUT AND EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND $MARKED)") suspend fun isShut(p: Long, kind: Kind, key: String): Boolean
    @Query(
        "SELECT c.* FROM Category c LEFT JOIN `Lock` l ON l.profileId = c.profileId AND l.kind = c.kind AND l.category = 1 AND l.`key` = c.remoteId " +
            "WHERE c.profileId = :p AND COALESCE(l.locked, c.adult) = 1 AND $SHUT ORDER BY c.kind, c.position",
    )
    fun shutCategories(p: Long): Flow<List<Category>>
    /** Locked, with the PIN entered or not. */
    @Query(
        "SELECT c.* FROM Category c LEFT JOIN `Lock` l ON l.profileId = c.profileId AND l.kind = c.kind AND l.category = 1 AND l.`key` = c.remoteId " +
            "WHERE c.profileId = :p AND COALESCE(l.locked, c.adult) = 1 ORDER BY c.kind, c.position",
    )
    fun markedCategories(p: Long): Flow<List<Category>>
    @Query("SELECT EXISTS (SELECT 1 FROM Category i WHERE i.profileId = :p AND i.kind = :kind AND i.remoteId = :id AND COALESCE((SELECT l.locked FROM `Lock` l WHERE l.profileId = :p AND l.kind = :kind AND l.category = 1 AND l.`key` = :id), i.adult) = 1)")
    suspend fun isCategoryMarked(p: Long, kind: Kind, id: String): Boolean
    @Query("SELECT i.* FROM `Lock` l JOIN Item i ON i.profileId = l.profileId AND i.kind = l.kind AND $SAME WHERE l.profileId = :p AND l.category = 0 AND l.locked = 1 AND (i.`key` = l.`key` OR NOT EXISTS (SELECT 1 FROM Item e WHERE e.profileId = l.profileId AND e.kind = l.kind AND e.`key` = l.`key`)) GROUP BY l.kind, l.`key` ORDER BY i.kind, i.title") fun lockedTitles(p: Long): Flow<List<Item>>
    /** For its button: without a PIN nothing counts as locked. */
    @Query("SELECT EXISTS (SELECT 1 FROM Gate) AND EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND $MARKED)") fun isLocked(p: Long, kind: Kind, key: String): Flow<Boolean>

    suspend fun isCategoryShut(p: Long, kind: Kind, id: String) = gate()?.shut == true && isCategoryMarked(p, kind, id)

    // Refresh
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertItems(l: List<Item>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertEpisodes(l: List<Episode>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCategories(l: List<Category>)
    /** Whether there is anything to see: not hidden, not locked. */
    @Query("SELECT EXISTS (SELECT 1 $VISIBLE)") suspend fun any(p: Long, kind: Kind): Boolean
    @Query("SELECT EXISTS (SELECT 1 $VISIBLE AND i.archiveDays > 0)") suspend fun anyPast(p: Long, kind: Kind): Boolean
    /** What was watched last, of what may be seen. [past]: only channels that keep at least so many days. */
    @Query("SELECT i.* $VISIBLE AND c.adult = 0 AND i.archiveDays >= :past AND i.key IN (SELECT x.`group` FROM Progress x WHERE x.profileId = :o AND x.kind = :kind) ORDER BY (SELECT MAX(x.updatedAt) FROM Progress x WHERE x.profileId = :o AND x.kind = :kind AND x.`group` = i.key) DESC LIMIT 1")
    suspend fun seenLast(p: Long, kind: Kind, past: Int = 0, o: Long = p): Item?
    @Query("SELECT i.* $VISIBLE AND c.adult = 0 AND i.archiveDays >= :past ORDER BY c.position, i.position LIMIT 1") suspend fun firstOf(p: Long, kind: Kind, past: Int = 0): Item?
    /** Whether any channel to be seen has a guide that goes on after [now]. */
    @Query("SELECT EXISTS (SELECT 1 $VISIBLE AND (i.epgId IN (SELECT channel FROM Programme WHERE profileId = :p AND stop > :now) OR '#' || i.key IN (SELECT channel FROM Programme WHERE profileId = :p AND stop > :now)))") suspend fun anyComing(p: Long, kind: Kind, now: Long): Boolean
    @Query("SELECT COUNT(*) FROM Item WHERE profileId = :p AND kind = :kind") suspend fun count(p: Long, kind: Kind): Int
    /** Whether there is anything at all, hidden and locked things too. */
    @Query("SELECT EXISTS (SELECT 1 FROM Item WHERE profileId = :p AND kind = :kind)") suspend fun holds(p: Long, kind: Kind): Boolean
    @Query("DELETE FROM Item WHERE profileId = :p AND kind = :kind") suspend fun deleteItems(p: Long, kind: Kind)
    @Query("UPDATE Item SET profileId = :p WHERE profileId = -:p AND kind = :kind") suspend fun publishItems(p: Long, kind: Kind)
    @Query("DELETE FROM Category WHERE profileId = :p AND kind = :kind") suspend fun deleteCategories(p: Long, kind: Kind)
    @Query("DELETE FROM Episode WHERE profileId = :p") suspend fun deleteEpisodes(p: Long)
    @Query("UPDATE Episode SET profileId = :p WHERE profileId = -:p") suspend fun publishEpisodes(p: Long)

    @Transaction
    suspend fun publish(p: Long, kind: Kind, categories: List<Category>, episodes: Boolean, now: Long) {
        val old = categoriesOnce(p, kind).associateBy { it.remoteId }
        deleteCategories(p, kind)
        insertCategories(categories.map { c ->
            old[c.remoteId]?.let { c.copy(hidden = it.hidden, openedAt = it.openedAt, position = if (it.position < 0) it.position else c.position) } ?: c
        })
        deleteItems(p, kind)
        publishItems(p, kind)
        if (episodes) { deleteEpisodes(p); publishEpisodes(p) }
        refreshed(p, kind, now)
    }

    // Browse
    @Query("SELECT * FROM Category WHERE profileId = :p AND kind = :kind ORDER BY position") suspend fun categoriesOnce(p: Long, kind: Kind): List<Category>
    /** Those that whoever is watching may know of. */
    @Query("SELECT c.* FROM Category c WHERE c.profileId = :p AND c.kind = :kind AND NOT ($KID AND NOT EXISTS (SELECT 1 FROM Allowed a WHERE a.viewer = $WATCHER AND a.profileId = c.profileId AND a.kind = c.kind AND a.category = c.remoteId)) " +
        "AND NOT (NOT $KID AND EXISTS (SELECT 1 FROM Denied d WHERE d.viewer = $WATCHER AND d.profileId = c.profileId AND d.kind = c.kind AND d.category = c.remoteId)) ORDER BY c.position") fun ownCategories(p: Long, kind: Kind): Flow<List<Category>>
    /** Whoever is watching does not get to see this, whether the PIN was entered or not. */
    @Query("SELECT $KID AND NOT EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND $CHOSEN) OR EXISTS (SELECT 1 FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.`key` = :key AND $REFUSED)") suspend fun isAway(p: Long, kind: Kind, key: String): Boolean
    @Query("SELECT $KID AND NOT EXISTS (SELECT 1 FROM Allowed a WHERE a.viewer = $WATCHER AND a.profileId = :p AND a.kind = :kind AND a.category = :id) OR NOT $KID AND EXISTS (SELECT 1 FROM Denied d WHERE d.viewer = $WATCHER AND d.profileId = :p AND d.kind = :kind AND d.category = :id)") suspend fun isCategoryAway(p: Long, kind: Kind, id: String): Boolean
    @Query("SELECT * FROM Allowed WHERE viewer = :viewer") fun allowed(viewer: Long): Flow<List<Allowed>>
    @Query("SELECT * FROM Allowed WHERE profileId = :p") suspend fun allowedRows(p: Long): List<Allowed>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun allow(a: Allowed)
    @Query("SELECT * FROM Denied") fun deniedFlow(): Flow<List<Denied>>
    @Query("SELECT * FROM Denied WHERE profileId = :p") suspend fun deniedRows(p: Long): List<Denied>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun allowAll(l: List<Allowed>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun denyAll(l: List<Denied>)
    @Query("DELETE FROM Allowed WHERE viewer = :v AND profileId = :p AND kind = :kind AND category IN (:ids)") suspend fun unallow(v: Long, p: Long, kind: Kind, ids: List<String>)
    @Query("DELETE FROM Denied WHERE viewer = :v AND profileId = :p AND kind = :kind AND category IN (:ids)") suspend fun undeny(v: Long, p: Long, kind: Kind, ids: List<String>)
    /** Switches categories on or off for one viewer. For a child only what is on is kept, for others only what is off. */
    @Transaction suspend fun show(v: Viewer, p: Long, kind: Kind, ids: List<String>, on: Boolean) {
        if (v.kids) { if (on) allowAll(ids.map { Allowed(v.id, p, kind, it) }) else ids.chunked(500).forEach { unallow(v.id, p, kind, it) } }
        else if (on) ids.chunked(500).forEach { undeny(v.id, p, kind, it) } else denyAll(ids.map { Denied(v.id, p, kind, it) })
    }
    /** Whether [viewer] has any category left here that is not hidden from all. */
    @Query("SELECT EXISTS (SELECT 1 FROM Category c WHERE c.profileId = :p AND c.kind = :kind AND c.hidden = 0 AND NOT EXISTS (SELECT 1 FROM Denied d WHERE d.viewer = :viewer AND d.profileId = c.profileId AND d.kind = c.kind AND d.category = c.remoteId))") suspend fun anyLeft(viewer: Long, p: Long, kind: Kind): Boolean
    @Query("DELETE FROM Denied WHERE viewer = :viewer") suspend fun dropDenied(viewer: Long)
    @Query("DELETE FROM Denied WHERE profileId = :p") suspend fun dropDeniedIn(p: Long)
    @Delete suspend fun disallow(a: Allowed)
    @Query("DELETE FROM Allowed WHERE viewer = :viewer") suspend fun dropAllowed(viewer: Long)
    @Query("DELETE FROM Allowed WHERE profileId = :p") suspend fun dropAllowedIn(p: Long)
    /** Somebody for kids needs no lock: there is nothing in there to keep from anyone. */
    @Query("UPDATE Viewer SET kids = :on, locked = CASE WHEN :on THEN 0 ELSE locked END WHERE id = :id") suspend fun setKids(id: Long, on: Boolean)
    @Query("SELECT * FROM Category WHERE profileId = :p AND kind = :kind ORDER BY position") fun categories(p: Long, kind: Kind): Flow<List<Category>>
    @Query("UPDATE Category SET hidden = :hidden WHERE profileId = :p AND kind = :kind AND remoteId = :id") suspend fun hide(p: Long, kind: Kind, id: String, hidden: Boolean)
    @Query("UPDATE Category SET openedAt = :t WHERE profileId = :p AND kind = :kind AND remoteId = :id") suspend fun opened(p: Long, kind: Kind, id: String, t: Long)
    /** The channels watched last, or else any. */
    @Query("SELECT i.`key` FROM Item i LEFT JOIN Progress w ON w.profileId = i.profileId AND w.kind = i.kind AND w.`key` = i.`key` WHERE i.profileId = :p AND i.kind = 'LIVE' ORDER BY w.updatedAt DESC, i.position LIMIT 3")
    suspend fun someChannels(p: Long): List<String>
    @Query("SELECT i.* $VISIBLE ORDER BY i.added DESC LIMIT :limit") suspend fun recent(p: Long, kind: Kind, limit: Int): List<Item>
    /** The newest year up to [now] with at least [least] titles. */
    @Query("SELECT i.year $VISIBLE AND i.year <= :now GROUP BY i.year HAVING COUNT(*) >= :least ORDER BY i.year DESC LIMIT 1") suspend fun newestYear(p: Long, kind: Kind, now: Int, least: Int): Int?
    @Query("SELECT i.* $VISIBLE ORDER BY c.position, i.position") suspend fun everything(p: Long, kind: Kind): List<Item>
    @Query("SELECT i.* FROM Item i WHERE i.profileId = :p AND i.kind = :kind AND i.categoryId = :c $FREE ORDER BY i.added DESC LIMIT :limit") suspend fun row(p: Long, kind: Kind, c: String, limit: Int): List<Item>
    @Query("SELECT i.* FROM Item i WHERE i.profileId = :p AND i.kind = 'LIVE' AND i.categoryId = :c $SHOWN ORDER BY i.position") suspend fun channels(p: Long, c: String): List<Item>
    @Query("SELECT EXISTS (SELECT 1 FROM Item WHERE profileId = :p AND kind = 'LIVE' AND number IS NOT NULL)") suspend fun numbered(p: Long): Boolean
    /** Playlists may give a number twice. */
    @Query("SELECT i.* FROM Item i WHERE i.profileId = :p AND i.kind = 'LIVE' AND i.number = :n $SHOWN ORDER BY i.position LIMIT 50") suspend fun channelsCalled(p: Long, n: Int): List<Item>
    /** Channels of any of the sources [ps] with all the words of a name. */
    @Query(
        "SELECT i.* FROM ItemFts f CROSS JOIN Item i ON i.id = f.rowid CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "WHERE ItemFts MATCH :match AND i.profileId IN (:ps) AND i.kind = 'LIVE' AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $SHOWN ORDER BY i.position LIMIT 200",
    )
    suspend fun namesakes(ps: List<Long>, match: String): List<Item>
    @RawQuery suspend fun page(q: SupportSQLiteQuery): List<Item>
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = :kind AND key = :key") suspend fun item(p: Long, kind: Kind, key: String): Item?
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = :kind AND rawTitle = :title ORDER BY position LIMIT 1") suspend fun titled(p: Long, kind: Kind, title: String): Item?
    @Query(
        "SELECT i.* FROM ItemFts f CROSS JOIN Item i ON i.id = f.rowid " +
            "CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "WHERE ItemFts MATCH :match AND i.profileId = :p AND i.kind = :kind AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $SHOWN" +
            "ORDER BY CASE WHEN i.searchText = :plain THEN 0 WHEN i.searchText LIKE :plain || '%' THEN 1 ELSE 2 END, i.year DESC, i.added DESC LIMIT :limit",
    )
    suspend fun search(p: Long, kind: Kind, match: String, plain: String, limit: Int): List<Item>

    // Details
    @Query("SELECT * FROM Detail WHERE profileId = :p AND kind = :kind AND key = :key") suspend fun detail(p: Long, kind: Kind, key: String): Detail?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveDetail(d: Detail)
    @Query("SELECT * FROM Episode WHERE profileId = :p AND seriesKey = :s ORDER BY season, number") suspend fun episodes(p: Long, s: String): List<Episode>
    @Query("DELETE FROM Episode WHERE profileId = :p AND seriesKey = :s") suspend fun clearEpisodes(p: Long, s: String)
    @Transaction suspend fun replaceEpisodes(p: Long, s: String, l: List<Episode>) { clearEpisodes(p, s); insertEpisodes(l) }

    /** Others by the same people, among those whose cast is already known: a provider only gives it film by film. */
    @Query(
        "SELECT i.* FROM Detail d JOIN Item i ON i.profileId = d.profileId AND i.kind = d.kind AND i.`key` = d.`key` " +
            "JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "WHERE d.profileId = :p AND d.kind = :kind AND d.`key` != :key AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $FREE" +
            "AND (instr(d.`cast`, :a) OR instr(d.`cast`, :b) OR instr(d.`cast`, :c) OR instr(d.director, :d)) ORDER BY i.year DESC LIMIT 20",
    )
    suspend fun samePeople(p: Long, kind: Kind, key: String, a: String, b: String, c: String, d: String): List<Item>

    // Library
    @Query(
        "SELECT i.* FROM Favourite f JOIN Item i ON i.profileId = (f.profileId & $SOURCE) AND i.kind = f.kind AND i.key = f.key " +
            "WHERE f.profileId = :p AND f.kind = :kind $SHOWN ORDER BY f.addedAt DESC",
    )
    fun favourites(p: Long, kind: Kind): Flow<List<Item>>
    @Query("SELECT EXISTS(SELECT 1 FROM Favourite WHERE profileId = :p AND kind = :kind AND key = :key)") fun isFavourite(p: Long, kind: Kind, key: String): Flow<Boolean>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addFavourite(f: Favourite)
    @Query("DELETE FROM Favourite WHERE profileId = :p AND kind = :kind AND key = :key") suspend fun removeFavourite(p: Long, kind: Kind, key: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveProgress(x: Progress)
    @Query("SELECT * FROM Progress WHERE profileId = :p AND kind = :kind AND key = :key") suspend fun progress(p: Long, kind: Kind, key: String): Progress?
    @Query("SELECT * FROM Progress WHERE profileId = :p AND kind = :kind AND `group` = :g ORDER BY updatedAt DESC") fun progressOf(p: Long, kind: Kind, g: String): Flow<List<Progress>>
    @Query("DELETE FROM Progress WHERE profileId = :p AND kind = :kind AND `group` = :g") suspend fun forget(p: Long, kind: Kind, g: String)
    /** Newest entry per film or series, unless that newest one is already watched. */
    @Query(
        "SELECT * FROM Progress x WHERE profileId = :p AND kind != 'LIVE' AND watched = 0 AND updatedAt = " +
            "(SELECT MAX(updatedAt) FROM Progress y WHERE y.profileId = x.profileId AND y.kind = x.kind AND y.`group` = x.`group`) $FREE_PAST" +
            "ORDER BY updatedAt DESC LIMIT 20",
    )
    fun continuing(p: Long): Flow<List<Progress>>
    @Query("SELECT * FROM Progress x WHERE profileId = :p AND kind = 'LIVE' AND `key` NOT IN (SELECT `key` FROM HiddenChannel WHERE profileId = (:p & $SOURCE)) $FREE_PAST ORDER BY updatedAt DESC LIMIT 10") fun recentChannels(p: Long): Flow<List<Progress>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun hideChannel(h: HiddenChannel)
    @Query("DELETE FROM HiddenChannel WHERE profileId = :p AND `key` = :key") suspend fun showChannel(p: Long, key: String)
    @Query("SELECT i.* FROM HiddenChannel h JOIN Item i ON i.profileId = h.profileId AND i.kind = 'LIVE' AND i.`key` = h.`key` WHERE h.profileId = :p $FREE ORDER BY i.title") fun hiddenChannels(p: Long): Flow<List<Item>>
    @Query("DELETE FROM HiddenChannel WHERE profileId = :p") suspend fun dropHidden(p: Long)

    @Query("SELECT * FROM Watched WHERE profileId = :p AND `key` = :key") suspend fun watched(p: Long, key: String): Watched?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveWatched(w: Watched)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveWatched(l: List<Watched>)
    @Query("SELECT * FROM Watched WHERE profileId = :p") suspend fun watchedRows(p: Long): List<Watched>
    @Query("SELECT url FROM Episode WHERE profileId = :p AND `key` = :key LIMIT 1") suspend fun episodeAddress(p: Long, key: String): String?
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = :kind AND id > :after ORDER BY id LIMIT :n") suspend fun itemsAfter(p: Long, kind: Kind, after: Long, n: Int): List<Item>
    @Query("DELETE FROM Watched WHERE profileId = :p") suspend fun dropWatched(p: Long)
    /** The channels watched most, once there is a habit to speak of. */
    @Query(
        "SELECT i.* FROM Watched w JOIN Item i ON i.profileId = (w.profileId & $SOURCE) AND i.kind = 'LIVE' AND i.`key` = w.`key` " +
            "JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "WHERE w.profileId = :p AND w.times >= 3 AND c.hidden = 0 AND c.adult = 0 AND i.adult = 0 $SHOWN ORDER BY w.times DESC, w.lastAt DESC LIMIT 12",
    )
    fun mostWatched(p: Long): Flow<List<Item>>

    @Query("SELECT * FROM Chosen WHERE profileId = :p AND kind = :kind AND `key` = :key") suspend fun chosen(p: Long, kind: Kind, key: String): Chosen?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveChosen(c: Chosen)
    @Query("DELETE FROM Chosen WHERE profileId = :p") suspend fun dropChosen(p: Long)

    @Query("SELECT seconds FROM Lead WHERE profileId = :p AND `key` = :key") fun lead(p: Long, key: String): Flow<Int?>
    @Query("SELECT * FROM Lead WHERE profileId = :p") suspend fun leadRows(p: Long): List<Lead>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveLead(l: Lead)
    @Query("DELETE FROM Lead WHERE profileId = :p") suspend fun dropLeads(p: Long)

    /** Everything that tells what was watched. */
    @Transaction suspend fun forgetHistory(p: Long, now: Long) { dropWatched(p); clearBefore(p, now) }
    @Query("DELETE FROM Progress WHERE profileId = :p AND updatedAt <= :at") suspend fun dropProgressBefore(p: Long, at: Long)
    @Query("DELETE FROM Chosen WHERE profileId = :p AND NOT EXISTS (SELECT 1 FROM `Change` c WHERE c.profileId = :p AND c.what = 'pick' AND c.`key` = kind || '|' || Chosen.`key` AND c.at > :at)") suspend fun dropChosenBefore(p: Long, at: Long)
    @Query("DELETE FROM `Change` WHERE profileId = :p AND what = 'pick' AND at <= :at") suspend fun dropChosenChanges(p: Long, at: Long)
    @Transaction suspend fun clearBefore(p: Long, at: Long) { dropProgressBefore(p, at); dropChosenBefore(p, at); dropChosenChanges(p, at); mark(Change(p, What.CLEARED, "", at, true)) }

    // Reminders
    @Query("SELECT * FROM Reminder ORDER BY start") fun reminders(): Flow<List<Reminder>>
    @Query("SELECT * FROM Reminder WHERE profile = :p ORDER BY start") suspend fun reminderRows(p: Long): List<Reminder>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveReminder(r: Reminder)
    @Query("DELETE FROM Reminder WHERE profile = :p AND channel = :channel AND start = :start") suspend fun removeReminder(p: Long, channel: String, start: Long): Int
    @Query("DELETE FROM Reminder WHERE profile = :p") suspend fun dropReminders(p: Long)
    @Query("DELETE FROM Reminder WHERE start < :before") suspend fun dropRemindersBefore(before: Long)
    /** Their keys begin with the start. */
    @Query("DELETE FROM `Change` WHERE what = 'bell' AND CAST(`key` AS INTEGER) < :before") suspend fun dropReminderMarks(before: Long)
    @Transaction suspend fun forgetReminders(before: Long) { dropRemindersBefore(before); dropReminderMarks(before) }
    /** Returns whether it is now set. */
    @Transaction suspend fun toggleReminder(r: Reminder, now: Long): Boolean {
        val gone = removeReminder(r.profile, r.channel, r.start) > 0
        if (!gone) saveReminder(r)
        mark(Change(r.profile, What.REMINDER, r.key, now, gone)); return !gone
    }
    @Transaction suspend fun moveReminder(r: Reminder, to: Long, now: Long) {
        val moved = r.copy(start = to)
        removeReminder(r.profile, r.channel, r.start); mark(Change(r.profile, What.REMINDER, r.key, now, true))
        saveReminder(moved); mark(Change(r.profile, What.REMINDER, moved.key, now, false))
    }
    @Query("SELECT DISTINCT i.epgId FROM Reminder r CROSS JOIN Item i ON i.profileId = :p AND i.kind = 'LIVE' AND i.`key` = r.channel WHERE (r.profile & $SOURCE) = :p AND i.epgId IS NOT NULL") suspend fun remindedGuide(p: Long): List<String>

    // Between devices
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun mark(c: Change)
    @Query("SELECT * FROM `Change` WHERE profileId = :p") suspend fun changes(p: Long): List<Change>
    @Query("SELECT * FROM `Change` WHERE profileId = :p AND what = :what AND `key` = :key") suspend fun change(p: Long, what: String, key: String): Change?
    @Query("DELETE FROM `Change` WHERE profileId = :p") suspend fun dropChanges(p: Long)
    @Query("DELETE FROM `Change` WHERE profileId = :p AND what = 'in' AND substr(`key`, 1, length(:start)) = :start") suspend fun forgetEntries(p: Long, start: String)
    @Query("UPDATE OR REPLACE `Change` SET `key` = :to || substr(`key`, length(:from) + 1) WHERE profileId = :p AND what = 'in' AND substr(`key`, 1, length(:from) + 1) = :from || '|'") suspend fun moveEntries(p: Long, from: String, to: String)
    @Query("UPDATE MyList SET uid = :uid, name = :name, createdAt = :created WHERE id = :id") suspend fun becomes(id: Long, uid: String, name: String, created: Long)
    @Transaction suspend fun relabel(p: Long, list: MyList, to: String, name: String, created: Long) { becomes(list.id, to, name, created); moveEntries(p, list.uid, to) }
    @Query("SELECT * FROM Favourite WHERE profileId = :p") suspend fun favouriteRows(p: Long): List<Favourite>
    @Query("SELECT * FROM Progress WHERE profileId = :p") suspend fun progressRows(p: Long): List<Progress>
    @Query("SELECT * FROM HiddenChannel WHERE profileId = :p") suspend fun hiddenRows(p: Long): List<HiddenChannel>
    @Query("SELECT * FROM Chosen WHERE profileId = :p") suspend fun chosenRows(p: Long): List<Chosen>
    @Query("SELECT * FROM MyList WHERE profileId = :p ORDER BY createdAt, id") suspend fun listRows(p: Long): List<MyList>
    @Query("SELECT l.* FROM Listed l JOIN MyList m ON m.id = l.listId WHERE m.profileId = :p") suspend fun listedRows(p: Long): List<Listed>
    @Query("SELECT * FROM MyList WHERE id = :id") suspend fun listRow(id: Long): MyList?
    @Transaction suspend fun notes(p: Long): List<Note> = collectNotes(p)
    @Transaction suspend fun merge(p: Long, notes: List<Note>, now: Long): Boolean = takeOver(p, notes, now)

    // The viewer's own lists
    @Query("SELECT * FROM MyList WHERE profileId = :p ORDER BY createdAt, id") fun lists(p: Long): Flow<List<MyList>>
    @Insert suspend fun addList(l: MyList): Long
    @Query("UPDATE MyList SET name = :name WHERE id = :id") suspend fun renameList(id: Long, name: String)
    @Query("DELETE FROM MyList WHERE id = :id") suspend fun dropList(id: Long)
    @Query("DELETE FROM Listed WHERE listId = :id") suspend fun emptyList(id: Long)
    @Transaction suspend fun deleteList(id: Long) { emptyList(id); dropList(id) }
    @Query("DELETE FROM Listed WHERE listId IN (SELECT id FROM MyList WHERE profileId = :p)") suspend fun dropEntries(p: Long)
    @Query("DELETE FROM MyList WHERE profileId = :p") suspend fun dropLists(p: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addListed(l: Listed)
    @Query("DELETE FROM Listed WHERE listId = :id AND kind = :kind AND `key` = :key") suspend fun removeListed(id: Long, kind: Kind, key: String): Int
    @Query("SELECT l.listId FROM Listed l JOIN MyList m ON m.id = l.listId WHERE m.profileId = :p AND l.kind = :kind AND l.`key` = :key") fun listsWith(p: Long, kind: Kind, key: String): Flow<List<Long>>
    @Query(
        "SELECT i.*, l.listId FROM Listed l JOIN MyList m ON m.id = l.listId JOIN Item i ON i.profileId = (m.profileId & $SOURCE) AND i.kind = l.kind AND i.`key` = l.`key` " +
            "WHERE m.profileId = :p $SHOWN ORDER BY l.addedAt DESC",
    )
    fun listed(p: Long): Flow<List<ListedItem>>

    // Guide
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putProgrammes(l: List<Programme>)
    suspend fun insertProgrammes(l: List<Programme>) = putProgrammes(l.map { it.searchable() })
    /** Those not over yet with all three patterns in their words, the soonest first. */
    @Query("SELECT * FROM Programme WHERE profileId = :p AND stop > :from AND start < :to AND words LIKE :a AND words LIKE :b AND words LIKE :c ORDER BY start LIMIT :most")
    suspend fun findProgrammes(p: Long, from: Long, to: Long, a: String, b: String, c: String, most: Int): List<Programme>
    @Query("SELECT i.* $VISIBLE AND c.adult = 0 AND (i.epgId IN (:keys) OR '#' || i.key IN (:keys)) ORDER BY c.position, i.position")
    suspend fun channelsOf(p: Long, kind: Kind, keys: List<String>): List<Item>
    /** Past programmes of channels nobody watches, which came along for searching. */
    @Query("DELETE FROM Programme WHERE profileId = :p AND stop < :before AND channel NOT LIKE '#%' AND channel NOT IN (SELECT i.epgId $WANTED)")
    suspend fun forgetUnwatched(p: Long, before: Long, since: Long)
    @Query("SELECT * FROM Programme WHERE profileId = :p AND channel = :c AND stop > :from AND start < :to ORDER BY start") suspend fun programmes(p: Long, c: String, from: Long, to: Long): List<Programme>
    @Query("DELETE FROM Programme WHERE stop < :before") suspend fun forgetProgrammes(before: Long)
    @Query("SELECT DISTINCT i.epgId $WANTED")
    suspend fun wantedGuide(p: Long, since: Long): List<String>
    /** For everybody, also while a child is watching. */
    @Query("SELECT DISTINCT i.epgId FROM Item i CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId WHERE i.profileId = :p AND i.kind = :kind AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $UNLOCKED AND NOT EXISTS (SELECT 1 FROM HiddenChannel h WHERE h.profileId = i.profileId AND h.`key` = i.`key` AND i.kind = 'LIVE') AND i.epgId IS NOT NULL") suspend fun allGuide(p: Long, kind: Kind): List<String>
    @Query("SELECT i.* $VISIBLE AND c.adult = 0 AND (i.epgId IN (SELECT channel FROM Programme WHERE profileId = :p AND start <= :t AND stop > :t) OR '#' || i.key IN (SELECT channel FROM Programme WHERE profileId = :p AND start <= :t AND stop > :t)) ORDER BY c.position, i.position")
    suspend fun channelsOnAir(p: Long, kind: Kind, t: Long): List<Item>
    @Query("SELECT * FROM Programme WHERE profileId = :p AND start <= :t AND stop > :t") suspend fun onAir(p: Long, t: Long): List<Programme>
}

/** Whether the database could not be read or written because the device has no space left. */
fun noRoom(e: Throwable) = generateSequence(e) { it.cause }.any { it is SQLiteFullException || it is SQLiteDiskIOException || it is SQLiteCantOpenDatabaseException }

@Database(
    entities = [ProfileRow::class, Category::class, Item::class, ItemFts::class, Detail::class, Episode::class, Favourite::class, Progress::class, Programme::class, HiddenChannel::class, Watched::class, Chosen::class, MyList::class, Listed::class, Change::class, Gate::class, Lock::class, Lead::class, PlaceRow::class, Reminder::class, Viewer::class, Allowed::class, Given::class, Denied::class, Used::class, Kept::class],
    version = 18,
)
abstract class Db : RoomDatabase() {
    abstract fun dao(): CatalogDao

    companion object {
        fun open(context: Context, secrets: Secrets, name: String = "stream.db") = Room.databaseBuilder(context, Db::class.java, name)
            // Before anything is read: the app may have been closed while open to all.
            .addCallback(object : Callback() { override fun onOpen(db: SupportSQLiteDatabase) = db.execSQL("UPDATE Gate SET shut = 1") })
            .addMigrations(hideLinks(secrets), hideAccounts(secrets), addTrailers, addHidden, addLists, addChanges, addLocks, addLeads, addPlaces, addReminders, addWords, addViewers, addViewerLocks, addKids, addSeeing, addNumbers, addKept).setJournalMode(JournalMode.WRITE_AHEAD_LOGGING).build()
    }
}

val addLeads = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Lead` (`profileId` INTEGER NOT NULL, `key` TEXT NOT NULL, `seconds` INTEGER NOT NULL, PRIMARY KEY(`profileId`, `key`))")
    }
}

val addPlaces = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Place` (`id` TEXT NOT NULL, `profileId` INTEGER NOT NULL, `type` TEXT NOT NULL, `sealed` TEXT NOT NULL, `scannedAt` INTEGER NOT NULL, `shared` INTEGER NOT NULL, `hidden` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_Place_profileId` ON `Place` (`profileId`)")
    }
}

val addReminders = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Reminder` (`profile` INTEGER NOT NULL, `channel` TEXT NOT NULL, `name` TEXT NOT NULL, `title` TEXT NOT NULL, `start` INTEGER NOT NULL, PRIMARY KEY(`profile`, `channel`, `start`))")
    }
}

/** Programmes saved before have no words yet. They get them with the next guide. */
val addWords = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE Programme ADD COLUMN words TEXT NOT NULL DEFAULT ''")
}

/** Nobody has a name yet, so nothing changes until somebody gets one. */
val addViewers = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("CREATE TABLE IF NOT EXISTS `Viewer` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `lastUsed` INTEGER NOT NULL, PRIMARY KEY(`id`))")
}

val addKids = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Viewer ADD COLUMN kids INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Allowed` (`viewer` INTEGER NOT NULL, `profileId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `category` TEXT NOT NULL, PRIMARY KEY(`viewer`, `profileId`, `kind`, `category`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Given` (`profileId` INTEGER NOT NULL, `viewer` INTEGER NOT NULL, PRIMARY KEY(`profileId`, `viewer`))")
    }
}

/** Until now there was one profile in use for everybody, so that is where everyone starts. */
val addSeeing = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Denied` (`viewer` INTEGER NOT NULL, `profileId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `category` TEXT NOT NULL, PRIMARY KEY(`viewer`, `profileId`, `kind`, `category`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Used` (`viewer` INTEGER NOT NULL, `profileId` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`viewer`, `profileId`))")
        db.execSQL("INSERT INTO Used (viewer, profileId, at) SELECT v.id, p.id, p.lastUsed FROM Profile p, (SELECT id FROM Viewer UNION SELECT 0) v")
    }
}

/** Channels get their numbers with the next refresh. */
val addNumbers = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE Item ADD COLUMN number INTEGER")
}

/** Films saved on the device, and recordings. */
val addKept = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Kept` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `source` INTEGER NOT NULL, `kind` TEXT NOT NULL, `key` TEXT NOT NULL, `series` TEXT NOT NULL, `title` TEXT NOT NULL, `detail` TEXT NOT NULL, `root` TEXT NOT NULL, `path` TEXT NOT NULL, `state` TEXT NOT NULL, `problem` TEXT, `done` INTEGER NOT NULL, `size` INTEGER NOT NULL, `start` INTEGER NOT NULL, `stop` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_Kept_source_kind_key` ON `Kept` (`source`, `kind`, `key`)")
    }
}

val addViewerLocks = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE Viewer ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
}

val addLocks = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Gate` (`id` INTEGER NOT NULL, `pin` TEXT NOT NULL, `shut` INTEGER NOT NULL, `wrong` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Lock` (`profileId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `category` INTEGER NOT NULL, `key` TEXT NOT NULL, `locked` INTEGER NOT NULL, `name` TEXT NOT NULL, `year` INTEGER, PRIMARY KEY(`profileId`, `kind`, `category`, `key`))")
    }
}

val addChanges = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Change` (`profileId` INTEGER NOT NULL, `what` TEXT NOT NULL, `key` TEXT NOT NULL, `at` INTEGER NOT NULL, `gone` INTEGER NOT NULL, PRIMARY KEY(`profileId`, `what`, `key`))")
        db.execSQL("ALTER TABLE MyList ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE MyList SET uid = lower(hex(randomblob(8)))")
    }
}

val addLists = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Watched` (`profileId` INTEGER NOT NULL, `key` TEXT NOT NULL, `times` INTEGER NOT NULL, `lastAt` INTEGER NOT NULL, PRIMARY KEY(`profileId`, `key`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Chosen` (`profileId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `key` TEXT NOT NULL, `audio` TEXT, `subs` TEXT, PRIMARY KEY(`profileId`, `kind`, `key`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `MyList` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` INTEGER NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_MyList_profileId` ON `MyList` (`profileId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Listed` (`listId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `key` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`listId`, `kind`, `key`))")
    }
}

val addHidden = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) =
        db.execSQL("CREATE TABLE IF NOT EXISTS `HiddenChannel` (`profileId` INTEGER NOT NULL, `key` TEXT NOT NULL, PRIMARY KEY(`profileId`, `key`))")
}

/** Films are asked about once more, since only new answers name a trailer. */
val addTrailers = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Detail ADD COLUMN trailer TEXT")
        db.execSQL("UPDATE Detail SET fetchedAt = 0")
    }
}

/** Version 1 kept playlist addresses readable. They are dropped here and read again from the source; favourites and history move to the new names. */
fun hideLinks(secrets: Secrets) = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() }
        val lists = "(SELECT id FROM Profile WHERE login IN ('LINK', 'FILE'))"
        db.execSQL("DELETE FROM Item WHERE abs(profileId) IN $lists")
        db.execSQL("DELETE FROM Episode WHERE abs(profileId) IN $lists")
        db.execSQL("DELETE FROM Programme WHERE profileId IN $lists")
        db.execSQL("UPDATE Profile SET moviesAt = 0, seriesAt = 0, liveAt = 0, guideAt = 0 WHERE login IN ('LINK', 'FILE')")
        // A series is known by its name, everything else by its address.
        for ((table, where) in listOf("Favourite" to "kind != 'SERIES'", "Progress" to "1")) {
            val old = db.query("SELECT profileId, kind, `key` FROM $table WHERE profileId IN $lists AND $where").use { c ->
                buildList { while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1), c.getString(2))) }
            }
            for ((p, kind, key) in old) {
                val id = secrets.id(key)
                if (table == "Progress" && kind != "SERIES") db.execSQL("UPDATE Progress SET `key` = ?, `group` = ? WHERE profileId = ? AND kind = ? AND `key` = ?", arrayOf<Any>(id, id, p, kind, key))
                else db.execSQL("UPDATE $table SET `key` = ? WHERE profileId = ? AND kind = ? AND `key` = ?", arrayOf<Any>(id, p, kind, key))
            }
        }
    }
}

/** Version 2 kept the profile's name, server and expiry date readable next to the encrypted login. */
fun hideAccounts(secrets: Secrets) = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Deleted rows are overwritten instead of lingering in the file.
        db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() }
        val old = db.query("SELECT id, name, login, base, secret, lastUsed, expiresAt, maxConnections, timezone, liveFormat, moviesAt, seriesAt, liveAt, guideAt FROM Profile").use { c ->
            fun text(n: Int) = if (c.isNull(n)) null else c.getString(n)
            buildList {
                while (c.moveToNext()) add(
                    arrayOf<Any?>(
                        c.getLong(0), c.getString(2),
                        Account(c.getString(1), c.getString(3), c.getString(4), if (c.isNull(6)) null else c.getLong(6), if (c.isNull(7)) null else c.getInt(7), text(8)).seal(secrets),
                        c.getLong(5), text(9), c.getLong(10), c.getLong(11), c.getLong(12), c.getLong(13),
                    ),
                )
            }
        }
        db.execSQL("DELETE FROM Profile")
        db.execSQL("DROP TABLE Profile")
        db.execSQL("CREATE TABLE Profile (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `login` TEXT NOT NULL, `sealed` TEXT NOT NULL, `lastUsed` INTEGER NOT NULL, `liveFormat` TEXT, `moviesAt` INTEGER NOT NULL, `seriesAt` INTEGER NOT NULL, `liveAt` INTEGER NOT NULL, `guideAt` INTEGER NOT NULL)")
        for (row in old) db.execSQL("INSERT INTO Profile (id, login, sealed, lastUsed, liveFormat, moviesAt, seriesAt, liveAt, guideAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", row)
    }
}
