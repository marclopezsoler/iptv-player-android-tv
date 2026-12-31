package xyz.marclopez.stream

import android.Manifest
import android.accounts.AccountManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.catalog.Repository
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.Hand
import xyz.marclopez.stream.ui.meta
import java.util.TimeZone

/** How long something lasts if the guide does not say. */
const val USUAL = 2 * 3_600_000L
/** How many minutes before its start the calendar tells about it. */
private const val NOTICE = 10

/** What the calendar shows about a reminder. [known] if the guide has it, so that its end is not a guess. */
data class Page(val title: String, val start: Long, val stop: Long, val text: String, val known: Boolean) {
    val print get() = "$title|$start|$stop|$text".hashCode()
}

/**
 * An event written for a reminder. [id] is 0 if the calendar already had one like it that Stream did not write: that one is not Stream's to change.
 * [title] and [text] are what was written, to know it again. [gone]: taken out, but a sync under way may still bring it back.
 */
@Serializable data class Jotted(val id: Long, val calendar: Long, val print: Int, val title: String = "", val text: String = "", val gone: Boolean = false)

/** An event of a calendar as it is found there. */
data class Found(val id: Long, val title: String, val stop: Long, val text: String)

private fun plain(s: String) = s.replace(Regex("<[^>]*>"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

/** Which of those that begin with it is the event of [j]. A calendar's own sync may put it back under another number, so the number alone does not tell. */
fun again(j: Jotted, start: Long, there: List<Found>): Found? =
    if (j.title.isNotEmpty()) there.firstOrNull { it.title == j.title && plain(it.text) == plain(j.text) }
    else there.firstOrNull { Page(it.title, start, it.stop, it.text, true).print == j.print } // written by 2.10

/** A reminder in one of the calendars. */
fun line(told: String, calendar: Long) = "$told@$calendar"
private val String.starts get() = split('|').getOrNull(1)?.toLongOrNull() ?: 0

class Turn(val add: List<String>, val change: List<String>, val drop: List<String>, val forget: List<String>)

/**
 * What to do so that the calendars show what is [wanted]. Both maps are by [line].
 * A null page is one nothing certain is known about now: it is left as it is. What has begun stays in the calendar.
 */
fun turn(wanted: Map<String, Page?>, have: Map<String, Jotted>, now: Long): Turn {
    val forget = have.keys.filter { it.starts <= now }.toSet()
    val live = have.filter { (k, j) -> k !in forget && !j.gone }
    val add = wanted.filter { (k, p) -> p != null && p.start > now && k !in live }.keys.toList()
    val change = live.filter { (k, j) -> j.id != 0L && wanted[k]?.let { it.known && it.print != j.print } == true }.keys.toList()
    return Turn(add, change, live.keys.filter { it !in wanted }, forget.toList())
}

/** [type] is the kind of account it belongs to, as Android calls it. */
@Serializable data class Calendar(val id: Long, val name: String, val account: String = "", val type: String = "")

/** Whose calendar it is. Null for one that is only on this device. */
fun Calendar.service(label: (String) -> String?): String? = when {
    type.equals("LOCAL", true) || type.isEmpty() -> null
    type == "com.google" -> "Google Calendar"
    type == "com.osp.app.signin" -> "Samsung Calendar"
    type.startsWith("com.microsoft") -> "Outlook"
    type.contains("exchange", true) || type.endsWith(".eas") -> "Exchange"
    else -> label(type)?.takeIf { it.isNotBlank() } ?: type
}

/** Where a reminder is told about on this phone: the phone itself, or a calendar by its number. */
const val PHONE = "phone"

/** Where to tell about a reminder. Nothing [chosen], as for one set on the TV, means everywhere; what is no longer there does not count. */
fun places(chosen: Set<String>?, calendars: List<Long>): Set<String> {
    val all = calendars.mapTo(linkedSetOf(PHONE)) { "$it" }
    return chosen?.intersect(all)?.ifEmpty { setOf(PHONE) } ?: all
}

/** Writes reminders into calendars of the phone, which its owner chose. Android's own store is all it needs: whoever owns such a calendar passes it on. */
class Diary(private val c: Context, private val prefs: Prefs, private val scope: CoroutineScope, private val repo: () -> Repository) {
    private val one = Mutex()
    private val press = Mutex()
    private val store get() = c.contentResolver

    fun allowed() = ASKS.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    /** The calendars turned on, if Stream may still write in them. */
    val on get() = if (prefs.calendars.isEmpty() || !allowed()) emptyList() else prefs.calendars
    fun places(r: Reminder) = places(prefs.chosen[r.told], on.map { it.id })
    /** Whether the phone itself tells about it. */
    fun rings(r: Reminder) = PHONE in places(r)

    /** Those that can be written in, those of one account together. */
    suspend fun calendars(): List<Calendar> = withContext(Dispatchers.IO) {
        if (!allowed()) return@withContext emptyList()
        val found = ArrayList<Calendar>()
        try {
            store.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE), "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null, "${Calendars.ACCOUNT_TYPE}, ${Calendars.ACCOUNT_NAME}, ${Calendars.IS_PRIMARY} DESC, ${Calendars._ID}")
                ?.use { while (it.moveToNext()) found += Calendar(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3).orEmpty()) }
        } catch (_: RuntimeException) { } // some devices have no such store, or a broken one
        found
    }

    /** The service a calendar belongs to, and its account if the name does not already say it. */
    fun about(x: Calendar): String = meta(x.service(::accountLabel) ?: c.spoken().getString(R.string.calendar_local), x.account.takeIf { it != x.name && !x.type.equals("LOCAL", true) })
    private fun accountLabel(type: String) = try {
        AccountManager.get(c).authenticatorTypes.firstOrNull { it.type == type }?.let { c.packageManager.getText(it.packageName, it.labelId, null)?.toString() }
    } catch (_: RuntimeException) { null }

    /** Adds [place] to where [r] is told about, or takes it away. The first one sets the reminder; without the last one it is gone. */
    suspend fun toggle(r: Reminder, place: String) = withContext(NonCancellable) { press.withLock {
        val set = repo().dao.reminderRows(r.profile).any { it.told == r.told }
        val now = if (set) places(r) else emptySet()
        val next = if (place in now) now - place else now + place
        // Known before the reminder itself changes: whoever hears of that looks here.
        if (next.isNotEmpty()) prefs.choose(r.told, next)
        if (set == next.isEmpty()) repo().remind(r)
        if (next.isEmpty()) prefs.choose(r.told, null)
        keep()
    } }

    /** Makes the calendars agree with the reminders. */
    suspend fun keep(): Unit = withContext(Dispatchers.IO + NonCancellable) {
        val dropped = one.withLock {
            if (prefs.closed || prefs.calendars.isEmpty() && prefs.jotted.isEmpty() || !allowed()) return@withLock false
            val now = System.currentTimeMillis()
            // An account can be taken off the phone, and its calendars with it: nothing can be done there, nor should it be forgotten.
            val real = calendars().mapTo(HashSet()) { it.id }
            val wanted = LinkedHashMap<String, Page?>()
            val on = prefs.calendars.map { it.id }.filter { it in real }
            if (on.isNotEmpty()) for (p in repo().everyProfile().first()) for (r in repo().dao.seats().flatMap { repo().dao.reminderRows(xyz.marclopez.stream.catalog.own(p.id, it)) }) if (r.start > now) {
                val into = places(r).mapNotNull { it.toLongOrNull() }.filter { it in on }
                if (into.isEmpty()) continue
                val item = repo().dao.item(p.id, Kind.LIVE, r.channel)
                if (item != null && !repo().mayShow(item)) continue
                val page = item?.let { i -> page(r, repo().dao.programmes(p.id, repo().channelKey(i), r.start, r.start + 1).firstOrNull { it.start == r.start }?.let { it.stop to it.desc }) }
                for (id in into) wanted[line(r.told, id)] = page
            }
            val all = prefs.jotted
            val away = all.filter { it.value.calendar !in real && it.key.starts > now }
            val have = HashMap(all - away.keys)
            val t = turn(wanted, have, now)
            try {
                for (k in t.forget) have -= k
                for (k in t.drop) { val j = have.getValue(k); if (j.id == 0L) have -= k else { find(j, k.starts)?.let(::erase); have[k] = j.copy(gone = true) } }
                for (k in t.change) { val j = have.getValue(k); val p = wanted[k]!!; have[k] = jot(find(j, k.starts)?.also { change(it, p) } ?: j.id, j.calendar, p) }
                for (k in t.add) { val p = wanted[k]!!; val id = k.substringAfterLast('@').toLong(); have[k] = jot(there(id, p) ?: write(id, p) ?: continue, id, p) }
                // Brought back by a sync that was under way when they were taken out.
                for ((k, j) in have) if (j.gone && k !in t.drop) again(j, k.starts, at(j.calendar, k.starts))?.let { erase(it.id) }
            } catch (_: RuntimeException) { // permission taken back in this very moment, or a store that fails: the next time makes up for it
            } finally { (have + away).let { if (it != all) prefs.jotted = it } }
            t.drop.isNotEmpty()
        }
        if (dropped) scope.launch { for (wait in AFTER) { delay(wait); keep() } }
    }

    private fun jot(id: Long, calendar: Long, p: Page) = Jotted(id, calendar, p.print, p.title, p.text)

    /** What begins at [start] in a calendar. */
    private fun at(calendar: Long, start: Long): List<Found> = store.query(Events.CONTENT_URI, arrayOf(Events._ID, Events.TITLE, Events.DTEND, Events.DESCRIPTION), "${Events.CALENDAR_ID} = ? AND ${Events.DTSTART} = ? AND ${Events.DELETED} = 0", arrayOf("$calendar", "$start"), null)
        ?.use { q -> List(q.count) { q.moveToPosition(it); Found(q.getLong(0), q.getString(1).orEmpty(), q.getLong(2), q.getString(3).orEmpty()) } }.orEmpty()

    /** The number an event has now, if it is still there. */
    private fun find(j: Jotted, start: Long): Long? {
        val same = store.query(ContentUris.withAppendedId(Events.CONTENT_URI, j.id), arrayOf(Events._ID), "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0", arrayOf("${j.calendar}"), null)?.use { it.moveToFirst() } == true
        return if (same) j.id else again(j, start, at(j.calendar, start))?.id
    }

    /** One exactly as Stream writes it is taken for its own; 0 if there is another of that name. */
    private fun there(calendar: Long, p: Page): Long? {
        val named = at(calendar, p.start).filter { it.title == p.title }
        return again(Jotted(0, calendar, 0, p.title, p.text), p.start, named)?.id ?: if (named.isEmpty()) null else 0
    }

    private fun values(p: Page) = ContentValues().apply {
        put(Events.TITLE, p.title); put(Events.DESCRIPTION, p.text); put(Events.DTSTART, p.start); put(Events.DTEND, p.stop)
        put(Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
    }

    private fun write(calendar: Long, p: Page): Long? {
        val id = store.insert(Events.CONTENT_URI, values(p).apply { put(Events.CALENDAR_ID, calendar) })?.let(ContentUris::parseId) ?: return null
        // Without its alert the event is still worth having.
        try { store.insert(Reminders.CONTENT_URI, ContentValues().apply { put(Reminders.EVENT_ID, id); put(Reminders.MINUTES, NOTICE); put(Reminders.METHOD, Reminders.METHOD_ALERT) }) } catch (_: RuntimeException) { }
        return id
    }

    private fun change(id: Long, p: Page) { store.update(ContentUris.withAppendedId(Events.CONTENT_URI, id), values(p), null, null) }
    private fun erase(id: Long) { store.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null) }

    companion object {
        /** When to look again after taking something out. */
        private val AFTER = longArrayOf(20_000, 100_000)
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
