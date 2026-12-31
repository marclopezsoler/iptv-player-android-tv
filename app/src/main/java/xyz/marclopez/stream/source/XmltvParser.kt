package xyz.marclopez.stream.source

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.BufferedInputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

object XmltvParser {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    fun time(s: String?): Long? {
        if (s == null || s.length < 12) return null
        return try {
            val digits = s.takeWhile { it.isDigit() }.padEnd(14, '0').take(14)
            val zone = s.drop(s.takeWhile { it.isDigit() }.length).trim()
            val offset = if (zone.isEmpty() || zone == "Z") ZoneOffset.UTC else ZoneOffset.of(zone)
            LocalDateTime.parse(digits, stamp).toInstant(offset).toEpochMilli()
        } catch (_: java.time.DateTimeException) { null }
    }

    /** What stands in the element just begun, also when a guide puts markup inside. */
    private fun XmlPullParser.words(): String {
        val out = StringBuilder(); val outside = depth
        while (true) when (next()) {
            XmlPullParser.TEXT -> out.append(text)
            XmlPullParser.END_TAG -> if (depth == outside) return out.trim().toString()
            XmlPullParser.END_DOCUMENT -> return out.trim().toString()
        }
    }

    /** Reports programmes for [wanted] channels that overlap the [from]..[to] window. Where a guide is broken it ends, and what came before counts. */
    suspend fun parse(raw: InputStream, wanted: Set<String>, from: Long, to: Long, onProgramme: suspend (RemoteProgramme) -> Unit) {
        val b = BufferedInputStream(raw, 64 * 1024)
        b.mark(2)
        val zipped = b.read() == 0x1f && b.read() == 0x8b
        b.reset()
        val x = Xml.newPullParser()
        var any = false
        try {
            x.setInput((if (zipped) Guarded(GZIPInputStream(b), Guarded.LIST) else b).let(::Ampersands), null)
            var channel = ""; var start: Long? = null; var stop: Long? = null
            var title: String? = null; var desc: String? = null
            var inside = false
            while (x.next() != XmlPullParser.END_DOCUMENT) {
                if (x.eventType == XmlPullParser.START_TAG) when (x.name) {
                    "programme" -> {
                        channel = x.getAttributeValue(null, "channel")?.lowercase().orEmpty()
                        inside = channel in wanted
                        if (inside) {
                            start = time(x.getAttributeValue(null, "start"))
                            stop = time(x.getAttributeValue(null, "stop"))
                            title = null; desc = null
                        }
                    }
                    "title" -> if (inside && title == null) title = x.words()
                    "desc" -> if (inside && desc == null) desc = x.words()
                } else if (x.eventType == XmlPullParser.END_TAG && x.name == "programme" && inside) {
                    val s = start; val e = stop
                    if (s != null && e != null) any = true
                    if (s != null && e != null && e > from && s < to && !title.isNullOrEmpty())
                        onProgramme(RemoteProgramme(channel, s, e, title!!, desc?.take(600)?.ifEmpty { null }))
                    inside = false
                }
            }
        } catch (_: XmlPullParserException) {
            if (!any) throw SourceException(Problem.BAD_DATA)
        }
    }
}
