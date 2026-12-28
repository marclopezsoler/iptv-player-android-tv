package xyz.marclopez.stream.source

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A server address typed by a person, possibly a whole pasted get.php link. */
data class ServerUrl(val base: String, val username: String?, val password: String?) {
    val secure get() = base.startsWith("https://")

    companion object {
        private val endpoint = Regex("(get|player_api|xmltv|panel_api)\\.php$", RegexOption.IGNORE_CASE)

        fun parse(input: String): ServerUrl? {
            val text = input.trim()
            if (text.isEmpty() || text.any { it.isWhitespace() }) return null
            val url = (if (text.contains("://")) text else "http://$text").toHttpUrlOrNull() ?: return null
            val path = url.encodedPathSegments.toMutableList()
            if (path.isNotEmpty() && endpoint.containsMatchIn(path.last())) path.removeAt(path.lastIndex)
            while (path.isNotEmpty() && path.last().isEmpty()) path.removeAt(path.lastIndex)
            val root = HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build().toString().trimEnd('/')
            val base = if (path.isEmpty()) root else root + "/" + path.joinToString("/")
            return ServerUrl(base, url.queryParameter("username"), url.queryParameter("password"))
        }

        /** True when a playlist link is really an Xtream account. */
        fun looksLikeXtream(input: String): Boolean {
            val p = parse(input) ?: return false
            return input.contains("get.php", true) && !p.username.isNullOrEmpty() && !p.password.isNullOrEmpty()
        }
    }
}
