package app.finestra.tv.catalog

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.migration.Migration
import android.content.Context
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import app.finestra.tv.source.Kind
import kotlinx.coroutines.flow.Flow

/** For FREE, [Profile.base] holds a country code. */
enum class Login { XTREAM, LINK, FILE, FREE }

@Entity
data class Profile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val login: Login,
    val base: String,
    /** Encrypted [app.finestra.tv.source.Credentials]. */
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

@Entity(primaryKeys = ["profileId", "channel", "start"], indices = [Index("stop")])
data class Programme(val profileId: Long, val channel: String, val start: Long, val stop: Long, val title: String, val desc: String?)

private const val VISIBLE =
    "FROM Item i CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
        "WHERE i.profileId = :p AND i.kind = :kind AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) "

@Dao
interface CatalogDao {
    @Query("SELECT * FROM Profile ORDER BY lastUsed DESC") fun profiles(): Flow<List<Profile>>
    @Query("SELECT * FROM Profile WHERE id = :id") suspend fun profile(id: Long): Profile?
    @Insert suspend fun addProfile(p: Profile): Long
    @Update suspend fun updateProfile(p: Profile)
    @Query("UPDATE Profile SET lastUsed = :now WHERE id = :id") suspend fun touch(id: Long, now: Long)
    @Query("UPDATE Profile SET liveFormat = :f WHERE id = :id") suspend fun liveFormat(id: Long, f: String)
    @Query("UPDATE Profile SET guideAt = :t WHERE id = :id") suspend fun guideAt(id: Long, t: Long)
    @Query("UPDATE Profile SET expiresAt = :e, maxConnections = :m, timezone = :z WHERE id = :id")
    suspend fun account(id: Long, e: Long?, m: Int?, z: String?)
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
        dropFavourites(p); dropProgress(p); dropProgrammes(p); dropProfile(p)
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
    @Query("SELECT i.* $VISIBLE ORDER BY i.added DESC LIMIT :limit") suspend fun recent(p: Long, kind: Kind, limit: Int): List<Item>
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = :kind AND categoryId = :c ORDER BY added DESC LIMIT :limit") suspend fun row(p: Long, kind: Kind, c: String, limit: Int): List<Item>
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = 'LIVE' AND categoryId = :c ORDER BY position") suspend fun channels(p: Long, c: String): List<Item>
    @RawQuery suspend fun page(q: SupportSQLiteQuery): List<Item>
    @Query("SELECT * FROM Item WHERE profileId = :p AND kind = :kind AND key = :key") suspend fun item(p: Long, kind: Kind, key: String): Item?
    @Query(
        "SELECT i.* FROM ItemFts f CROSS JOIN Item i ON i.id = f.rowid " +
            "CROSS JOIN Category c ON c.profileId = i.profileId AND c.kind = i.kind AND c.remoteId = i.categoryId " +
            "WHERE ItemFts MATCH :match AND i.profileId = :p AND i.kind = :kind AND c.hidden = 0 AND (i.adult = 0 OR c.adult = 1) " +
            "ORDER BY CASE WHEN i.searchText = :plain THEN 0 WHEN i.searchText LIKE :plain || '%' THEN 1 ELSE 2 END, i.year DESC, i.added DESC LIMIT :limit",
    )
    suspend fun search(p: Long, kind: Kind, match: String, plain: String, limit: Int): List<Item>

    // Details
    @Query("SELECT * FROM Detail WHERE profileId = :p AND kind = :kind AND key = :key") suspend fun detail(p: Long, kind: Kind, key: String): Detail?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveDetail(d: Detail)
    @Query("SELECT * FROM Episode WHERE profileId = :p AND seriesKey = :s ORDER BY season, number") suspend fun episodes(p: Long, s: String): List<Episode>
    @Query("DELETE FROM Episode WHERE profileId = :p AND seriesKey = :s") suspend fun clearEpisodes(p: Long, s: String)
    @Transaction suspend fun replaceEpisodes(p: Long, s: String, l: List<Episode>) { clearEpisodes(p, s); insertEpisodes(l) }

    // Library
    @Query(
        "SELECT i.* FROM Favourite f JOIN Item i ON i.profileId = f.profileId AND i.kind = f.kind AND i.key = f.key " +
            "WHERE f.profileId = :p AND f.kind = :kind ORDER BY f.addedAt DESC",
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
    @Query("SELECT * FROM Progress WHERE profileId = :p AND kind = 'LIVE' ORDER BY updatedAt DESC LIMIT 10") fun recentChannels(p: Long): Flow<List<Progress>>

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
}

@Database(
    entities = [Profile::class, Category::class, Item::class, ItemFts::class, Detail::class, Episode::class, Favourite::class, Progress::class, Programme::class],
    version = 2,
)
abstract class Db : RoomDatabase() {
    abstract fun dao(): CatalogDao

    companion object {
        fun open(context: Context, secrets: Secrets) = Room.databaseBuilder(context, Db::class.java, "finestra.db")
            .addMigrations(hideLinks(secrets)).setJournalMode(JournalMode.WRITE_AHEAD_LOGGING).build()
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
