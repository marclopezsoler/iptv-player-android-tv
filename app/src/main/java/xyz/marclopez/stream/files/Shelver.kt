package xyz.marclopez.stream.files

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import xyz.marclopez.stream.catalog.TitleCleaner
import xyz.marclopez.stream.source.*
import java.text.Normalizer

/** Turns folders and file names into films, series and categories. */
class Shelver(private val place: String, private val name: String, private val sink: CatalogSink) {
    private val series = HashSet<String>()
    private var videos = 0
    private var folders = 0
    private var skipped = false
    /** Pictures in the folders on the way down, for the series in them. */
    private val pictures = HashMap<List<String>, List<Entry>>()

    /** Returns how many videos there are. */
    suspend fun shelve(store: Store): Int {
        folder(store, emptyList())
        // Folders that vanish one after another may be a drive that was pulled out: then this fails too, and nothing is lost.
        if (skipped) store.list("")
        return videos
    }

    private suspend fun folder(store: Store, path: List<String>) {
        currentCoroutineContext().ensureActive()
        if (++folders > MOST) return
        val entries = try { store.list(path.joinToString("/")) } catch (e: SourceException) {
            // One folder that may not be opened is no reason to go without the others.
            if (path.isNotEmpty() && (e.problem == Problem.REJECTED || e.problem == Problem.UNAVAILABLE)) { skipped = true; return }
            throw e
        }.filterNot { it.name.startsWith(".") || it.name.lowercase() in system }.sortedBy { it.name.lowercase() }
        val films = entries.filter { !it.folder && isVideo(it) }
        entries.filter { !it.folder && Still.isPicture(it.name) }.let { if (it.isNotEmpty()) pictures[path] = it }
        val season = path.lastOrNull()?.let(::seasonOf)
        // "Film A (2019)/Film A (2019).mkv": such a folder holds one film, and is no category.
        val folder = TitleCleaner.clean(title(path.lastOrNull().orEmpty()))
        val single = path.size == 1 && (films.any { same(TitleCleaner.clean(title(it.name.substringBeforeLast('.'))).title, folder.title) } || (films.size == 1 && folder.year != null))
        val numbers = if (season == null) emptyMap() else number(films)
        for (f in films) {
            if (videos >= MOST) return
            videos++
            val base = f.name.substringBeforeLast('.')
            val ref = M3uParser.episodeOf(base)
            if (season != null || ref != null) episode(path, f, ref, season, numbers[f.name]) else film(path, f, films.size == 1, if (single) null else path.firstOrNull())
        }
        if (path.size < DEEPEST) for (d in entries) if (d.folder && videos < MOST) folder(store, path + d.name)
    }

    /** Numbers for the episodes that do not carry one like S01E02: the one in front, or else the next that is free. */
    private fun number(films: List<Entry>): Map<String, Int> {
        val sure = films.associate { f -> f.name to (f.name.substringBeforeLast('.').let { b -> M3uParser.episodeOf(b)?.number ?: leading.find(b)?.groupValues?.get(1)?.toInt() }) }
        val taken = sure.values.filterNotNull().toHashSet()
        return sure.mapValues { (_, n) -> n ?: generateSequence(1) { it + 1 }.first(taken::add) }
    }

    private fun address(path: List<String>, e: Entry) = Still.address(FileKey.make(place, (path + e.name).joinToString("/")), e.changed)

    private suspend fun film(path: List<String>, f: Entry, alone: Boolean, top: String?) {
        val beside = pictures[path].orEmpty()
        // "folder.jpg" beside many films is a picture of none of them.
        val picture = Still.named(f.name, beside) ?: if (alone && path.isNotEmpty()) Still.general(beside) else null
        val group = category(Kind.MOVIE, top)
        sink.item(RemoteItem(Kind.MOVIE, FileKey.make(place, (path + f.name).joinToString("/")), title(f.name.substringBeforeLast('.')), group, videos, poster = address(path, picture ?: f), added = f.changed, ext = extension(f.name)))
    }

    private suspend fun episode(path: List<String>, f: Entry, ref: M3uParser.EpisodeRef?, season: Int?, number: Int?) {
        val base = f.name.substringBeforeLast('.')
        // The show's own folder says its name best; without one, the file does.
        val home = if (season != null) path.dropLast(1) else path
        val own = ref?.series?.takeIf { it != base && it != ref.rest }
        val show = title(if (season != null) home.lastOrNull() ?: name else own ?: home.lastOrNull() ?: name)
        val clean = TitleCleaner.clean(show)
        val key = "$place:" + TitleCleaner.normalise(clean.title).ifEmpty { clean.title.replace('/', ' ') } + (clean.year?.let { ":$it" } ?: "")
        if (series.add(key)) {
            // A folder that holds just this show is not a category.
            val top = path.firstOrNull()?.takeUnless { TitleCleaner.normalise(TitleCleaner.clean(title(it)).title) == TitleCleaner.normalise(clean.title) || (season != null && path.size == 1) }
            val whole = if (season != null || TitleCleaner.normalise(TitleCleaner.clean(title(home.lastOrNull().orEmpty())).title) == TitleCleaner.normalise(clean.title)) listOf(home, path).distinct().filter { it.isNotEmpty() } else emptyList()
            val picture = whole.firstNotNullOfOrNull { p -> Still.general(pictures[p].orEmpty())?.let { address(p, it) } } ?: address(path, f)
            sink.item(RemoteItem(Kind.SERIES, key, show, category(Kind.SERIES, top), series.size, poster = picture, added = f.changed))
        }
        val rest = if (ref != null) ref.rest else leading.replaceFirst(base, "").trim(*edges)
        sink.episode(RemoteEpisode(key, FileKey.make(place, (path + f.name).joinToString("/")), ref?.season ?: season ?: 1, ref?.number ?: number ?: 1, episodeTitle(rest), image = address(path, Still.named(f.name, pictures[path].orEmpty()) ?: f), ext = extension(f.name)))
    }

    private suspend fun category(kind: Kind, folder: String?): String {
        val shown = Normalizer.normalize(folder ?: name, Normalizer.Form.NFC)
        val id = TitleCleaner.normalise(shown).ifEmpty { shown }
        sink.category(RemoteCategory(kind, id, shown))
        return id
    }

    companion object {
        const val DEEPEST = 12
        const val MOST = 20_000
        private const val SAMPLE = 100L shl 20
        private val edges = charArrayOf(' ', '-', '_', '.', '|', ':')
        internal val video = setOf("mp4", "mkv", "avi", "mov", "m4v", "wmv", "flv", "mpg", "mpeg", "webm", "ts", "m2ts", "mts", "3gp", "ogv", "divx")
        /** What computers and servers keep for themselves. */
        private val system = setOf("\$recycle.bin", "system volume information", "@eadir", "#recycle", "lost+found")
        private val sample = Regex("(?i)(?<![\\p{L}\\d])sample(?![\\p{L}\\d])")
        private val seasonName = Regex("(?i)^(?:season|temporada|staffel|saison|stagione|s)[ ._-]*(\\d{1,2})$")
        private val leading = Regex("(?i)^(?:episode|episodio|episodi|folge|ep|e)?[ ._-]*(\\d{1,3})(?!\\d)")
        /** From here on a file name speaks of the file, not of the film. */
        private val technical = Regex("(?i)(?<=[\\s(\\[])(2160p|4k|uhd|1080[pi]|720p|576p|480p|blu-?ray|b[rd]rip|web-?dl|web-?rip|hdrip|dvdrip|hdtv|remux|[xh][ .]?26[45]|hevc)(?![\\p{L}\\d])")
        private val sharp = Regex("(?i)(2160p|4k|uhd|1080[pi]|720p|576p|480p)")

        /** Not the one for addresses: a file name may hold "?" and "/" has been dealt with. */
        fun extension(name: String) = name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }
        fun isVideo(e: Entry) = extension(e.name) in video && !(e.size < SAMPLE && sample.containsMatchIn(e.name))
        fun seasonOf(folder: String): Int? = if (folder.trim().lowercase() == "specials") 0 else seasonName.find(folder.trim())?.groupValues?.get(1)?.toInt()

        /** "Night.Harbour.2019.1080p.BluRay.x264-GROUP" is "Night Harbour 2019 1080p". */
        fun title(raw: String): String {
            val n = Normalizer.normalize(raw, Normalizer.Form.NFC).let { if (' ' in it.trim()) it else it.replace('.', ' ').replace('_', ' ') }.trim()
            val cut = technical.find(n)?.takeIf { it.range.first > 0 } ?: return n
            val before = n.substring(0, cut.range.first).trim(*edges, '(', '[')
            return if (before.isEmpty()) n else listOfNotNull(before, sharp.find(n, cut.range.first)?.value).joinToString(" ")
        }
        private fun same(a: String, b: String) = TitleCleaner.normalise(a).let { it.isNotEmpty() && it == TitleCleaner.normalise(b) }
        private fun episodeTitle(rest: String): String {
            val t = title(" $rest").trim(*edges)
            return if (t.isEmpty() || sharp.matchEntire(t) != null) "" else TitleCleaner.clean(t).title.takeIf { it != "?" }.orEmpty()
        }
    }
}
