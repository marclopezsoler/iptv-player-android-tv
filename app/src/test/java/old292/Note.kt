// As it was in Stream 2.9.2, to prove that newer versions still understand it. Never change this file.
package old292
import kotlinx.serialization.Serializable
import java.security.MessageDigest
@Serializable
data class Note(
    val what: String, val key: String, val at: Long, val gone: Boolean = false,
    val text: String? = null, val more: String? = null, val from: Long = 0, val length: Long = 0,
    val seen: Boolean = false, val season: Int = 0, val number: Int = 0,
)
fun digest(notes: List<Note>): String = MessageDigest.getInstance("SHA-256").run {
    notes.map { it.toString() }.sorted().forEach { update(it.toByteArray()); update(10) }
    digest().joinToString("") { "%02x".format(it) }
}
