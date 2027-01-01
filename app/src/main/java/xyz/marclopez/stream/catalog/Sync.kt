package xyz.marclopez.stream.catalog

import androidx.room.Entity
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.marclopez.stream.source.Kind
import java.security.MessageDigest

/** When something was last changed, for what does not say so itself, and what was removed: without it, a removal would come back from the next device. */
@Entity(primaryKeys = ["profileId", "what", "key"])
data class Change(val profileId: Long, val what: String, val key: String, val at: Long, val gone: Boolean)

/** One thing two devices may disagree about. The later [at] wins. It names titles by the provider's own numbers, never by address. */
@Serializable
data class Note(
    val what: String, val key: String, val at: Long, val gone: Boolean = false,
    val text: String? = null, val more: String? = null, val from: Long = 0, val length: Long = 0,
    val seen: Boolean = false, val season: Int = 0, val number: Int = 0,
)

object What {
    const val FAVOURITE = "fav"; const val PROGRESS = "seen"; const val HIDDEN = "hide"; const val CHOSEN = "pick"
    /** Apart from [CHOSEN], so that neither choice undoes the other. Versions that do not know it pass over it. */
    const val LEAD = "lead"
    const val LIST = "list"; const val LISTED = "in"
    /** A reminder: when it starts and on which channel. */
    const val REMINDER = "bell"
    /** The history was cleared: nothing watched before that counts. */
    const val CLEARED = "past"
}

/** Nothing longer is taken from another device. */
private const val LONGEST_LEAD = 3600L
private const val LONGEST_NAME = 200
private const val FARTHEST = 60 * 24 * 3_600_000L
private fun oneLine(s: String?) = s.orEmpty().take(LONGEST_NAME).map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()

fun keyOf(kind: Kind, key: String) = "${kind.name}|$key"
private fun kindOf(s: String): Pair<Kind, String>? = Kind.entries.find { it.name == s.substringBefore('|') }?.takeIf { '|' in s }?.let { it to s.substringAfter('|') }

/**
 * What two devices must share for their profiles to be the same one, or null if they never can be.
 * Playlists are left out: every device gives their entries names only it can make.
 */
fun Profile.identity(secrets: Secrets): String? = when (login) {
    Login.XTREAM -> base.toHttpUrlOrNull()?.host?.let { "xtream|$it|" + secrets.open(secret).username }
    Login.FREE -> "free|$base"
    // Which places both have is looked at note by note.
    Login.FILES -> FILES
    else -> null
}

const val FILES = "files"

private const val NAMED = "viewers|"
/**
 * Under which names the viewers of the profile called [id] are compared with those of another device, and whose number each stands for.
 * Between two devices with viewers the same name means the same person. A device without any, or an older version, knows only [id]
 * itself and goes with number 0. The one in [NAMED] says that there are viewers here; see [settled].
 * Whoever is the only one left goes with number 0 too, whatever their own number.
 * Only until somebody decides who is who on the two, see [linkedNames].
 */
fun viewerNames(id: String, viewers: List<Viewer>): List<Pair<String, Long?>> =
    if (viewers.all { it.name.isEmpty() }) listOf(id to 0L)
    else viewers.map { "viewer|${nameKey(it.name).replace('|', ' ')}|$id" to it.id } + listOfNotNull(viewers.singleOrNull() ?: viewers.find { it.id == 0L }).map { id to it.id } + (NAMED + id to null)

/** The same once it was decided: [links] are what the two devices call each viewer between them. Nobody else is compared. */
fun linkedNames(id: String, viewers: List<Viewer>, links: Map<Long, String>): List<Pair<String, Long?>> =
    viewers.mapNotNull { v -> links[v.id]?.let { "who|$it|$id" to v.id } }

/** What is really compared, of the names [both] devices know: once both have viewers, only their names count. */
fun settled(both: Set<String>): Set<String> = both.filterTo(HashSet()) { !it.startsWith(NAMED) && NAMED + it !in both }

/** The place a note about one of the viewer's own files belongs to. Lists and a cleared history belong to none, and stay here. */
fun Note.place(): String? {
    if (what !in setOf(What.FAVOURITE, What.PROGRESS, What.CHOSEN, What.LEAD)) return null
    val k = if (what == What.LEAD) key else key.substringAfter('|')
    return k.take(PLACE_ID).takeIf { k.length > PLACE_ID && k[PLACE_ID] in "/:" }
}
const val PLACE_ID = 32

/** The same for two devices that hold the same notes, whatever their versions: how a [Note] is written here must not change, so a new field may not count. */
fun digest(notes: List<Note>): String = MessageDigest.getInstance("SHA-256").run {
    notes.map { it.toString() }.sorted().forEach { update(it.toByteArray()); update(10) }
    digest().joinToString("") { "%02x".format(it) }
}

/** [p] is one viewer's, see [own]. Hidden channels are the same for all viewers, and go along with each. */
internal suspend fun CatalogDao.collectNotes(p: Long): List<Note> = buildList {
    val all = sourceOf(p)
    val changes = (if (all == p) changes(p) else changes(p).filter { it.what != What.HIDDEN } + changes(all).filter { it.what == What.HIDDEN }).associateBy { it.what to it.key }
    fun at(what: String, key: String, otherwise: Long) = changes[what to key]?.takeIf { !it.gone }?.at ?: otherwise
    for (f in favouriteRows(p)) keyOf(f.kind, f.key).let { add(Note(What.FAVOURITE, it, at(What.FAVOURITE, it, f.addedAt))) }
    for (x in progressRows(p)) add(Note(What.PROGRESS, keyOf(x.kind, x.key), x.updatedAt, text = x.group, from = x.positionMs, length = x.durationMs, seen = x.watched, season = x.season, number = x.number))
    for (h in hiddenRows(all)) add(Note(What.HIDDEN, h.key, at(What.HIDDEN, h.key, 0)))
    for (c in chosenRows(p)) keyOf(c.kind, c.key).let { add(Note(What.CHOSEN, it, at(What.CHOSEN, it, 0), text = c.audio, more = c.subs)) }
    for (l in leadRows(p)) add(Note(What.LEAD, l.key, at(What.LEAD, l.key, 0), length = l.seconds.toLong()))
    for (r in reminderRows(p)) add(Note(What.REMINDER, r.key, at(What.REMINDER, r.key, 0), text = r.title, more = r.name))
    val lists = listRows(p)
    for (l in lists) add(Note(What.LIST, l.uid, at(What.LIST, l.uid, l.createdAt), text = l.name, from = l.createdAt))
    val uids = lists.associate { it.id to it.uid }
    for (l in listedRows(p)) uids[l.listId]?.let { u -> "$u|${keyOf(l.kind, l.key)}" }?.let { add(Note(What.LISTED, it, at(What.LISTED, it, l.addedAt))) }
    for (c in changes.values) if (c.gone) add(Note(c.what, c.key, c.at, gone = true))
}

/** Takes over whatever is newer in [notes]. Returns whether anything here changed. */
internal suspend fun CatalogDao.takeOver(p: Long, notes: List<Note>, now: Long): Boolean {
    var changed = false
    val all = sourceOf(p)
    // A device whose clock runs ahead must not win for ever.
    val theirs = notes.map { if (it.at > now) it.copy(at = now) else it }
    var mine = collectNotes(p).associateBy { it.what to it.key }
    // At the very same moment a removal wins, so that both sides settle on the same.
    fun newer(n: Note) = mine[n.what to n.key].let { it == null || n.at > it.at || (n.at == it.at && n.gone && !it.gone) }

    // Lists first. Two devices may each have made one of the same name: those become one, under the smaller of the two ids.
    val alias = HashMap<String, String>()
    for (n in theirs) if (n.what == What.LIST && !n.gone && newer(n)) {
        val name = listName(n.text.orEmpty()) ?: continue
        val rows = listRows(p)
        val known = rows.find { it.uid == n.key }
        val twin = if (known == null) rows.find { it.name.equals(name, true) } else null
        if (known != null) renameList(known.id, name)
        else if (twin == null) addList(MyList(profileId = p, name = name, createdAt = n.from, uid = n.key))
        else {
            val at = maxOf(n.at, mine[What.LIST to twin.uid]?.at ?: 0)
            if (twin.uid < n.key) { alias[n.key] = twin.uid; mark(Change(p, What.LIST, n.key, at, true)); changed = true; continue }
            relabel(p, twin, n.key, name, n.from)
            mark(Change(p, What.LIST, twin.uid, at, true))
        }
        mark(Change(p, What.LIST, n.key, n.at, false)); changed = true
    }
    if (changed) mine = collectNotes(p).associateBy { it.what to it.key }

    for (n in theirs) if (n.what == What.CLEARED && newer(n)) { clearBefore(p, n.at); changed = true }
    val cleared = change(p, What.CLEARED, "")?.at ?: -1
    val lists = listRows(p).associate { it.uid to it.id }

    for (n in theirs) {
        when (n.what) {
            What.FAVOURITE -> { val (kind, key) = kindOf(n.key) ?: continue; if (!newer(n)) continue; if (n.gone) removeFavourite(p, kind, key) else addFavourite(Favourite(p, kind, key, n.at)) }
            What.HIDDEN -> { if (!newer(n)) continue; if (n.gone) showChannel(all, n.key) else hideChannel(HiddenChannel(all, n.key)) }
            What.PROGRESS -> {
                val (kind, key) = kindOf(n.key) ?: continue
                if (n.gone || n.at <= cleared || !newer(n)) continue
                saveProgress(Progress(p, kind, key, n.text ?: key, maxOf(0, n.from), maxOf(0, n.length), n.seen, n.at, n.season, n.number))
                changed = true; continue
            }
            What.CHOSEN -> { val (kind, key) = kindOf(n.key) ?: continue; if (n.gone || n.at <= cleared || !newer(n)) continue; saveChosen(Chosen(p, kind, key, n.text, n.more)) }
            What.LEAD -> { if (n.gone || n.length !in 1..LONGEST_LEAD || !newer(n)) continue; saveLead(Lead(p, n.key, n.length.toInt())) }
            What.REMINDER -> {
                val start = n.key.substringBefore('|').toLongOrNull() ?: continue
                val channel = n.key.substringAfter('|', "")
                if (channel.isEmpty() || start <= now || start > now + FARTHEST || !newer(n)) continue
                if (n.gone) removeReminder(p, channel, start) else saveReminder(Reminder(p, channel, oneLine(n.more), oneLine(n.text), start))
            }
            What.LISTED -> {
                val uid = n.key.substringBefore('|').let { alias[it] ?: it }
                val (kind, key) = kindOf(n.key.substringAfter('|')) ?: continue
                val list = lists[uid] ?: continue
                val here = n.copy(key = "$uid|${keyOf(kind, key)}")
                if (!newer(here)) continue
                if (n.gone) removeListed(list, kind, key) else addListed(Listed(list, kind, key, n.at))
                mark(Change(p, n.what, here.key, n.at, n.gone)); changed = true; continue
            }
            // Last of all a list is removed, once its entries had the chance to move to its twin.
            What.LIST -> { if (!n.gone || !newer(n)) continue; lists[n.key]?.let { deleteList(it) }; forgetEntries(p, n.key + "|") }
            else -> continue
        }
        mark(Change(if (n.what == What.HIDDEN) all else p, n.what, n.key, n.at, n.gone)); changed = true
    }
    return changed
}
