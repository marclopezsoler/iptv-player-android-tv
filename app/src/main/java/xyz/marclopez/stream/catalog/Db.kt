package xyz.marclopez.stream.catalog

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.migration.Migration
import android.content.Context
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** For FREE, [Profile.base] holds a country code. */
enum class Login { XTREAM, LINK, FILE, FREE }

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
)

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

/** How often a channel was watched. */
@Entity(primaryKeys = ["profileId", "key"])
data class Watched(val profileId: Long, val key: String, val times: Int, val lastAt: Long)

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
data class Programme(val profileId: Long, val channel: String, val start: Long, val stop: Long, val title: String, val desc: String?)

/** Leaves out single channels that were hidden. */
private const val SHOWN = "AND NOT EXISTS (SELECT 1 FROM HiddenChannel h WHERE h.profileId = i.profileId AND h.`key` = i.`key` AND i.kind = 'LIVE') "

private const val VISIBLE =
    "FROM Item i CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
        "WHERE i.profileId = :p AND i.kind = :kind AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) $SHOWN"

@Dao
interface CatalogDao {
    @Query("SELECT * FROM Profile ORDER BY lastUsed DESC") fun profileRows(): Flow<List<ProfileRow>>
    @Query("SELECT * FROM Profile WHERE id = :id") suspend fun profileRow(id: Long): ProfileRow?
    @Insert suspend fun addProfile(p: ProfileRow): Long
    @Update suspend fun updateProfile(p: ProfileRow)
    @Query("UPDATE Profile SET lastUsed = :now WHERE id = :id") suspend fun touch(id: Long, now: Long)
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
        dropItems(p); dropEpisodes(p); dropDetails(p); dropCategories(p)
        dropFavourites(p); dropHidden(p); dropEntries(p); dropLists(p); dropWatched(p); dropChosen(p); dropChanges(p); dropProgress(p); dropProgrammes(p); dropProfile(p)
    }

    // Refresh
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertItems(l: List<Item>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertEpisodes(l: List<Episode>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCategories(l: List<Category>)
    @Query("SELECT COUNT(*) FROM Item WHERE profileId = :p AND kind = :kind") suspend fun count(p: Long, kind: Kind): Int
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
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = :kind AND categoryId = :c ORDER BY added DESC LIMIT :limit") suspend fun row(p: Long, kind: Kind, c: String, limit: Int): List<Item>
    @Query("SELECT i.* FROM Item i WHERE i.profileId = :p AND i.kind = 'LIVE' AND i.categoryId = :c $SHOWN ORDER BY i.position") suspend fun channels(p: Long, c: String): List<Item>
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
            "WHERE d.profileId = :p AND d.kind = :kind AND d.`key` != :key AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) " +
            "AND (instr(d.`cast`, :a) OR instr(d.`cast`, :b) OR instr(d.`cast`, :c) OR instr(d.director, :d)) ORDER BY i.year DESC LIMIT 20",
    )
    suspend fun samePeople(p: Long, kind: Kind, key: String, a: String, b: String, c: String, d: String): List<Item>

    // Library
    @Query(
        "SELECT i.* FROM Favourite f JOIN Item i ON i.profileId = f.profileId AND i.kind = f.kind AND i.key = f.key " +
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
            "(SELECT MAX(updatedAt) FROM Progress y WHERE y.profileId = x.profileId AND y.kind = x.kind AND y.`group` = x.`group`) " +
            "ORDER BY updatedAt DESC LIMIT 20",
    )
    fun continuing(p: Long): Flow<List<Progress>>
    @Query("SELECT * FROM Progress WHERE profileId = :p AND kind = 'LIVE' AND `key` NOT IN (SELECT `key` FROM HiddenChannel WHERE profileId = :p) ORDER BY updatedAt DESC LIMIT 10") fun recentChannels(p: Long): Flow<List<Progress>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun hideChannel(h: HiddenChannel)
    @Query("DELETE FROM HiddenChannel WHERE profileId = :p AND `key` = :key") suspend fun showChannel(p: Long, key: String)
    @Query("SELECT i.* FROM HiddenChannel h JOIN Item i ON i.profileId = h.profileId AND i.kind = 'LIVE' AND i.`key` = h.`key` WHERE h.profileId = :p ORDER BY i.title") fun hiddenChannels(p: Long): Flow<List<Item>>
    @Query("DELETE FROM HiddenChannel WHERE profileId = :p") suspend fun dropHidden(p: Long)

    @Query("SELECT * FROM Watched WHERE profileId = :p AND `key` = :key") suspend fun watched(p: Long, key: String): Watched?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveWatched(w: Watched)
    @Query("DELETE FROM Watched WHERE profileId = :p") suspend fun dropWatched(p: Long)
    /** The channels watched most, once there is a habit to speak of. */
    @Query(
        "SELECT i.* FROM Watched w JOIN Item i ON i.profileId = w.profileId AND i.kind = 'LIVE' AND i.`key` = w.`key` " +
            "JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "WHERE w.profileId = :p AND w.times >= 3 AND c.hidden = 0 AND c.adult = 0 AND i.adult = 0 $SHOWN ORDER BY w.times DESC, w.lastAt DESC LIMIT 12",
    )
    fun mostWatched(p: Long): Flow<List<Item>>

    @Query("SELECT * FROM Chosen WHERE profileId = :p AND kind = :kind AND `key` = :key") suspend fun chosen(p: Long, kind: Kind, key: String): Chosen?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveChosen(c: Chosen)
    @Query("DELETE FROM Chosen WHERE profileId = :p") suspend fun dropChosen(p: Long)

    /** Everything that tells what was watched. */
    @Transaction suspend fun forgetHistory(p: Long, now: Long) { dropWatched(p); clearBefore(p, now) }
    @Query("DELETE FROM Progress WHERE profileId = :p AND updatedAt <= :at") suspend fun dropProgressBefore(p: Long, at: Long)
    @Query("DELETE FROM Chosen WHERE profileId = :p AND NOT EXISTS (SELECT 1 FROM `Change` c WHERE c.profileId = :p AND c.what = 'pick' AND c.`key` = kind || '|' || Chosen.`key` AND c.at > :at)") suspend fun dropChosenBefore(p: Long, at: Long)
    @Query("DELETE FROM `Change` WHERE profileId = :p AND what = 'pick' AND at <= :at") suspend fun dropChosenChanges(p: Long, at: Long)
    @Transaction suspend fun clearBefore(p: Long, at: Long) { dropProgressBefore(p, at); dropChosenBefore(p, at); dropChosenChanges(p, at); mark(Change(p, What.CLEARED, "", at, true)) }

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
        "SELECT i.*, l.listId FROM Listed l JOIN MyList m ON m.id = l.listId JOIN Item i ON i.profileId = m.profileId AND i.kind = l.kind AND i.`key` = l.`key` " +
            "WHERE m.profileId = :p $SHOWN ORDER BY l.addedAt DESC",
    )
    fun listed(p: Long): Flow<List<ListedItem>>

    // Guide
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertProgrammes(l: List<Programme>)
    @Query("SELECT * FROM Programme WHERE profileId = :p AND channel = :c AND stop > :from AND start < :to ORDER BY start") suspend fun programmes(p: Long, c: String, from: Long, to: Long): List<Programme>
    @Query("DELETE FROM Programme WHERE stop < :before") suspend fun forgetProgrammes(before: Long)
    @Query(
        "SELECT DISTINCT i.epgId FROM Item i LEFT JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "LEFT JOIN Favourite f ON f.profileId = i.profileId AND f.kind = i.kind AND f.key = i.key " +
            "WHERE i.profileId = :p AND i.kind = 'LIVE' AND i.epgId IS NOT NULL AND (f.key IS NOT NULL OR c.openedAt > :since)",
    )
    suspend fun wantedGuide(p: Long, since: Long): List<String>
    @Query("SELECT DISTINCT i.epgId $VISIBLE AND i.epgId IS NOT NULL") suspend fun allGuide(p: Long, kind: Kind): List<String>
    @Query("SELECT i.* $VISIBLE AND c.adult = 0 AND (i.epgId IN (SELECT channel FROM Programme WHERE profileId = :p AND start <= :t AND stop > :t) OR '#' || i.key IN (SELECT channel FROM Programme WHERE profileId = :p AND start <= :t AND stop > :t)) ORDER BY c.position, i.position")
    suspend fun channelsOnAir(p: Long, kind: Kind, t: Long): List<Item>
    @Query("SELECT * FROM Programme WHERE profileId = :p AND start <= :t AND stop > :t") suspend fun onAir(p: Long, t: Long): List<Programme>
}

@Database(
    entities = [ProfileRow::class, Category::class, Item::class, ItemFts::class, Detail::class, Episode::class, Favourite::class, Progress::class, Programme::class, HiddenChannel::class, Watched::class, Chosen::class, MyList::class, Listed::class, Change::class],
    version = 7,
)
abstract class Db : RoomDatabase() {
    abstract fun dao(): CatalogDao

    companion object {
        fun open(context: Context, secrets: Secrets) = Room.databaseBuilder(context, Db::class.java, "stream.db")
            .addMigrations(hideLinks(secrets), hideAccounts(secrets), addTrailers, addHidden, addLists, addChanges).setJournalMode(JournalMode.WRITE_AHEAD_LOGGING).build()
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
