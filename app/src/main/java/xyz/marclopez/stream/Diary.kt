package xyz.marclopez.stream

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.catalog.Repository
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.Hand
import java.util.TimeZone

/** How long something lasts if the guide does not say. */
const val USUAL = 2 * 3_600_000L
/** How many minutes before its start the calendar tells about it. */
private const val NOTICE = 10

/** What the calendar shows about a reminder. [known] if the guide has it, so that its end is not a guess. */
data class Page(val title: String, val start: Long, val stop: Long, val text: String, val known: Boolean) {
    val print get() = "$title|$start|$stop|$text".hashCode()
}

/** An event written for a reminder. [id] is 0 if the calendar already had the same one: that one is not Stream's to change. */
@Serializable data class Jotted(val id: Long, val calendar: Long, val print: Int)

class Turn(val add: List<String>, val change: List<String>, val drop: List<String>, val forget: List<String>)

/**
 * What to do so that [calendar] shows what is [wanted]; with none, nothing is wanted. Both maps are by [Reminder.told].
 * A null page is one nothing certain is known about now: it is left as it is. What has begun stays in the calendar.
 */
fun turn(wanted: Map<String, Page?>, have: Map<String, Jotted>, calendar: Long?, now: Long): Turn {
    val forget = have.keys.filter { (it.split('|').getOrNull(1)?.toLongOrNull() ?: 0) <= now }.toSet()
    val live = have - forget
    val drop = live.filter { (k, j) -> calendar == null || j.calendar != calendar || k !in wanted }.keys
    val add = if (calendar == null) emptyList() else wanted.filter { (k, p) -> p != null && p.start > now && (k !in live || k in drop) }.keys.toList()
    val change = (live - drop).filter { (k, j) -> wanted[k]?.let { it.known && it.print != j.print } == true && j.id != 0L }.keys.toList()
    return Turn(add, change, drop.toList(), forget.toList())
}

data class Calendar(val id: Long, val name: String, val account: String)

/** Writes reminders into a calendar of the phone, which its owner chose. Android's own store is all it needs: whoever owns that calendar passes it on. */
class Diary(private val c: Context, private val prefs: Prefs, private val repo: () -> Repository) {
    private val one = Mutex()
    private val store get() = c.contentResolver

    fun allowed() = ASKS.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Those that can be written in. */
    suspend fun calendars(): List<Calendar> = withContext(Dispatchers.IO) {
        if (!allowed()) return@withContext emptyList()
        val found = ArrayList<Calendar>()
        try {
            store.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME), "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null, "${Calendars.IS_PRIMARY} DESC, ${Calendars._ID}")
                ?.use { while (it.moveToNext()) found += Calendar(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty()) }
        } catch (_: RuntimeException) { } // some devices have no such store, or a broken one
        found
    }

    /** Makes the calendar agree with the reminders. */
    suspend fun keep() = withContext(Dispatchers.IO + NonCancellable) {
        one.withLock {
            if (prefs.closed || prefs.calendar == null && prefs.jotted.isEmpty() || !allowed()) return@withLock
            // An account can be taken off the phone, and its calendars with it.
            val calendar = prefs.calendar?.also { id -> if (calendars().none { it.id == id }) return@withLock }
            val now = System.currentTimeMillis()
            val wanted = LinkedHashMap<String, Page?>()
            if (calendar != null) for (p in repo().profiles().first()) for (r in repo().dao.reminderRows(p.id)) if (r.start > now) {
                val item = repo().dao.item(r.profile, Kind.LIVE, r.channel)
                if (item == null) wanted[r.told] = null
                else if (repo().mayShow(item)) wanted[r.told] = page(r, repo().dao.programmes(p.id, repo().channelKey(item), r.start, r.start + 1).firstOrNull { it.start == r.start }?.let { it.stop to it.desc })
            }
            val have = HashMap(prefs.jotted)
            val t = turn(wanted, have, calendar, now)
            try {
                for (k in t.forget) have -= k
                for (k in t.drop) { erase(have.getValue(k)); have -= k }
                for (k in t.change) { val p = wanted[k]!!; change(have.getValue(k), p); have[k] = have.getValue(k).copy(print = p.print) }
                for (k in t.add) { val p = wanted[k]!!; have[k] = Jotted((if (there(calendar!!, p)) 0L else write(calendar, p)) ?: continue, calendar, p.print) }
            } catch (_: RuntimeException) { // permission taken back in this very moment, or a store that fails: the next time makes up for it
            } finally { if (have != prefs.jotted) prefs.jotted = have }
        }
    }

    private fun values(p: Page) = ContentValues().apply {
        put(Events.TITLE, p.title); put(Events.DESCRIPTION, p.text); put(Events.DTSTART, p.start); put(Events.DTEND, p.stop)
        put(Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
    }

    private fun there(calendar: Long, p: Page) = store.query(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.CALENDAR_ID} = ? AND ${Events.DTSTART} = ? AND ${Events.TITLE} = ? AND ${Events.DELETED} = 0", arrayOf("$calendar", "${p.start}", p.title), null)
        ?.use { it.moveToFirst() } == true

    private fun write(calendar: Long, p: Page): Long? {
        val id = store.insert(Events.CONTENT_URI, values(p).apply { put(Events.CALENDAR_ID, calendar) })?.let(ContentUris::parseId) ?: return null
        // Without its alert the event is still worth having.
        try { store.insert(Reminders.CONTENT_URI, ContentValues().apply { put(Reminders.EVENT_ID, id); put(Reminders.MINUTES, NOTICE); put(Reminders.METHOD, Reminders.METHOD_ALERT) }) } catch (_: RuntimeException) { }
        return id
    }

    private fun change(j: Jotted, p: Page) { store.update(ContentUris.withAppendedId(Events.CONTENT_URI, j.id), values(p), null, null) }
    private fun erase(j: Jotted) { if (j.id != 0L) store.delete(ContentUris.withAppendedId(Events.CONTENT_URI, j.id), null, null) }

    companion object {
        val ASKS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

        /** [guide] is the end and the description there, if it has the programme. */
        fun page(r: Reminder, guide: Pair<Long, String?>?): Page {
            val stop = guide?.first?.takeIf { it > r.start }
            val about = guide?.second?.trim()?.take(1000)?.takeIf { it.isNotEmpty() && it != r.title }
            return Page(r.title.ifEmpty { r.name }, r.start, stop ?: (r.start + USUAL), listOfNotNull(r.name.takeIf { r.title.isNotEmpty() }, about).joinToString("\n\n"), guide != null)
        }
    }
}

/** Tells about reminders wherever this device does: by itself, and in the calendar. */
suspend fun announce(app: StreamApp) {
    Bell.ring(app)
    if (Hand.fingers(app)) app.diary.keep()
}
