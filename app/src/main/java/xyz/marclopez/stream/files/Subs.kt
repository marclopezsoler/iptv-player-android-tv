package xyz.marclopez.stream.files

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.Locale

/** Subtitles in files of their own, beside the film. */
object Subs {
    data class Named(val name: String, val language: String?, val mime: String, val label: String?)

    const val LARGEST = 2L shl 20
    private val kinds = mapOf("srt" to "application/x-subrip", "ass" to "text/x-ssa", "ssa" to "text/x-ssa", "vtt" to "text/vtt")
    private val languages by lazy { Locale.getISOLanguages().toHashSet() }
    private val long by lazy { Locale.getISOLanguages().associateBy { runCatching { Locale(it).isO3Language }.getOrDefault("") } + mapOf("ger" to "de", "fre" to "fr", "dut" to "nl", "chi" to "zh", "cze" to "cs", "gre" to "el", "rum" to "ro", "per" to "fa", "ice" to "is", "slo" to "sk", "alb" to "sq", "baq" to "eu") }

    fun isText(name: String) = Shelver.extension(name) in kinds

    /** Those that belong to [film]: "Film.srt", "Film.es.srt" or "Film.forced.en.ass" for "Film.mkv". */
    fun of(film: String, beside: List<Entry>): List<Named> {
        val base = film.substringBeforeLast('.').lowercase()
        return beside.filter { !it.folder && it.size in 1..LARGEST }.mapNotNull { e ->
            val mime = kinds[Shelver.extension(e.name)] ?: return@mapNotNull null
            val name = e.name.substringBeforeLast('.')
            if (!name.lowercase().startsWith(base)) return@mapNotNull null
            val rest = name.substring(base.length)
            // "Film 2.srt" is not for "Film".
            if (rest.isNotEmpty() && rest[0] !in "._-([") return@mapNotNull null
            val words = rest.split('.', '_', ' ', '(', ')', '[', ']').map { it.trim('-') }.filter { it.isNotEmpty() }
            val at = words.indexOfFirst { language(it) != null }
            Named(e.name, words.getOrNull(at)?.let(::language), mime, words.filterIndexed { i, _ -> i != at }.joinToString(" ").take(40).ifEmpty { null })
        }.sortedWith(compareBy({ it.label != null }, { it.name.lowercase() })).take(40)
    }

    private fun language(word: String): String? {
        val w = word.lowercase(); val main = w.substringBefore('-')
        if (main in languages && (main == w || w.length <= 7)) return if (main == w) main else Locale.forLanguageTag(word).toLanguageTag().takeIf { it != "und" }
        return long[w]?.ifEmpty { null }
    }

    /** The player expects UTF-8. Older files are written the way Windows did it in the west of Europe. */
    fun utf8(b: ByteArray): ByteArray {
        if (b.size >= 2 && ((b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) || (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()))) return String(b, Charsets.UTF_16).toByteArray()
        return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)); b } catch (_: CharacterCodingException) { String(b, Charset.forName("windows-1252")).toByteArray() }
    }
}
