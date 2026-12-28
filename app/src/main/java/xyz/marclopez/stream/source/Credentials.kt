package xyz.marclopez.stream.source

import kotlinx.serialization.Serializable
import java.net.URLEncoder

/** Everything secret about a profile. Stored only encrypted. */
@Serializable
data class Credentials(
    val username: String = "",
    val password: String = "",
    /** Full playlist link, which may itself contain credentials. */
    val playlistUrl: String = "",
    val guideUrl: String = "",
) {
    override fun toString() = "Credentials(hidden)"
}

fun encodePath(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** Hides account details inside playlist addresses, and puts them back for playback. */
class UrlTemplate(private val username: String, private val password: String) {
    private val pairs = if (username.isEmpty() || password.isEmpty()) emptyList()
    else listOf(username to password, encodePath(username) to encodePath(password)).distinct()

    fun hide(url: String): String {
        for ((u, p) in pairs) {
            if (url.contains("/$u/$p/")) return url.replace("/$u/$p/", "/$USER/$PASS/")
            if (url.contains("username=$u&password=$p"))
                return url.replace("username=$u&password=$p", "username=$USER&password=$PASS")
        }
        return url
    }

    fun fill(url: String) = url.replace(USER, encodePath(username)).replace(PASS, encodePath(password))

    companion object {
        const val USER = "~user~"
        const val PASS = "~pass~"
        private val xtreamPath = Regex("^https?://[^/]+/(?:(?:live|movie|series)/)?([^/?]+)/([^/?]+)/\\d+(?:\\.\\w+)?$")

        fun detect(url: String): Pair<String, String>? =
            xtreamPath.find(url)?.let { it.groupValues[1] to it.groupValues[2] }
                ?.takeIf { it.first !in setOf("live", "movie", "series") }

        /** Identity that survives a server or password change. Expects an already hidden address. */
        fun keyOf(hidden: String): String = hidden.substringAfter("://").substringAfter('/', hidden)
    }
}
