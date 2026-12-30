package xyz.marclopez.stream.catalog

import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvContract.WatchNextPrograms
import xyz.marclopez.stream.MainActivity
import xyz.marclopez.stream.source.Kind

/** Something to go back to. [key] is the film, the series or the channel. */
data class ShelfEntry(
    val profileId: Long, val kind: Kind, val key: String, val title: String,
    val season: Int, val number: Int, val positionMs: Long, val durationMs: Long, val at: Long,
    /** Web addresses, for this app's own use only. */
    val wide: String? = null, val poster: String? = null,
) {
    val id get() = shelfId(profileId, kind, key)
}

fun shelfId(profileId: Long, kind: Kind, key: String) = "$profileId/$kind/$key"

/** What a card on the TV's home screen, or a reminder for a programme that begins at [start], asks this app to play. It holds no address and no login. */
data class ShelfLink(val profileId: Long, val kind: Kind, val key: String, val start: Long = 0) {
    fun intent(context: Context): Intent = Intent(ACTION).setComponent(ComponentName(context, MainActivity::class.java))
        .putExtra("profile", profileId).putExtra("kind", kind.name).putExtra("key", key).apply { if (start > 0) putExtra("start", start) }

    companion object {
        private const val ACTION = "xyz.marclopez.stream.PLAY"
        fun from(i: Intent?): ShelfLink? {
            if (i?.action != ACTION) return null
            val kind = Kind.entries.find { it.name == i.getStringExtra("kind") } ?: return null
            return ShelfLink(i.getLongExtra("profile", 0), kind, i.getStringExtra("key") ?: return null, i.getLongExtra("start", 0))
        }
    }
}

/** Keeps Android TV's shared Watch Next list equal to what this app wants on it. The system only shows an app its own rows. */
class HomeShelf(private val context: Context, private val art: HomeArt) {
    private class Row(val uri: android.net.Uri, val title: String?, val at: Long, val visible: Boolean, val picture: String?)

    suspend fun show(entries: List<ShelfEntry>, live: String) = try {
        val resolver = context.contentResolver
        val rows = HashMap<String, Row>()
        val gone = mutableListOf<android.net.Uri>()
        resolver.query(
            WatchNextPrograms.CONTENT_URI,
            arrayOf(WatchNextPrograms._ID, WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, WatchNextPrograms.COLUMN_TITLE, WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, WatchNextPrograms.COLUMN_BROWSABLE, WatchNextPrograms.COLUMN_POSTER_ART_URI),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val row = Row(ContentUris.withAppendedId(WatchNextPrograms.CONTENT_URI, c.getLong(0)), c.getString(2), c.getLong(3), c.getInt(4) != 0, c.getString(5))
                rows.put(c.getString(1).orEmpty(), row)?.let { gone += it.uri }
            }
        }
        val used = HashSet<String>()
        for (e in entries) {
            val picture = (art.address(e) ?: banner).also { uri -> uri.lastPathSegment?.let(used::add) }.toString()
            val row = rows.remove(e.id)
            when {
                row == null -> resolver.insert(WatchNextPrograms.CONTENT_URI, values(e, live, picture))
                row.at == e.at && row.title == e.title && (row.picture == picture || !row.visible) -> Unit
                row.visible -> resolver.update(row.uri, values(e, live, picture), null, null)
                // Taken off by the viewer: it only comes back once it has been watched again.
                e.at > row.at -> { resolver.delete(row.uri, null, null); resolver.insert(WatchNextPrograms.CONTENT_URI, values(e, live, picture)) }
            }
        }
        for (uri in gone + rows.values.map { it.uri }) resolver.delete(uri, null, null)
        art.tidy(used, entries.mapTo(HashSet()) { it.id })
    } catch (_: RuntimeException) {
        // Not every device has this list.
    } catch (_: java.io.IOException) {
        // No room for pictures.
    }

    private val banner = android.net.Uri.parse("android.resource://${context.packageName}/drawable/banner")

    private fun values(e: ShelfEntry, live: String, picture: String) = ContentValues().apply {
        put(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, e.id)
        put(WatchNextPrograms.COLUMN_TITLE, e.title)
        put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, e.at)
        put(WatchNextPrograms.COLUMN_INTENT_URI, ShelfLink(e.profileId, e.kind, e.key).intent(context).toUri(Intent.URI_INTENT_SCHEME))
        put(WatchNextPrograms.COLUMN_POSTER_ART_URI, picture)
        put(WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, WatchNextPrograms.ASPECT_RATIO_16_9)
        put(WatchNextPrograms.COLUMN_TYPE, when (e.kind) { Kind.MOVIE -> WatchNextPrograms.TYPE_MOVIE; Kind.SERIES -> WatchNextPrograms.TYPE_TV_EPISODE; Kind.LIVE -> WatchNextPrograms.TYPE_CHANNEL })
        val next = e.kind == Kind.SERIES && e.positionMs == 0L
        put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, if (next) WatchNextPrograms.WATCH_NEXT_TYPE_NEXT else WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
        put(WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, if (e.kind == Kind.SERIES) "${e.season}" else null)
        put(WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, if (e.kind == Kind.SERIES) "${e.number}" else null)
        put(WatchNextPrograms.COLUMN_EPISODE_TITLE, if (e.kind == Kind.LIVE) live else null)
        put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, e.positionMs.toInt())
        put(WatchNextPrograms.COLUMN_DURATION_MILLIS, e.durationMs.toInt())
    }
}
