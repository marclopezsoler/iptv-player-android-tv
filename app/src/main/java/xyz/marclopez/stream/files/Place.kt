package xyz.marclopez.stream.files

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.marclopez.stream.catalog.Secrets

enum class PlaceType { SMB, FOLDER, FILM, PEER, /** What Stream saved here. */ KEPT }

/** What is stored. Where it is, and the login, are in [sealed], which only this device can read. */
@Entity(tableName = "Place", indices = [Index("profileId")])
data class PlaceRow(
    /** Made at random; a paired device it is shared with calls it the same. */
    @PrimaryKey val id: String,
    val profileId: Long,
    val type: PlaceType,
    /** Encrypted [Place]. */
    val sealed: String,
    val scannedAt: Long = 0,
    val shared: Boolean = false,
    val hidden: Boolean = false,
) {
    fun open(secrets: Secrets) = try { Json.decodeFromString(Place.serializer(), secrets.show(sealed)) } catch (_: IllegalArgumentException) { Place("") }
}

@Serializable
data class Place(
    val name: String,
    val host: String = "", val share: String = "", val path: String = "",
    val user: String = "", val pass: String = "", val domain: String = "", val guest: Boolean = false,
    val uri: String = "", val peer: String = "", val encrypted: Boolean = false,
    /** What the category for films outside any folder is called, if not like the place. */
    val shelf: String = "",
    /** The login goes along when the place is shared. */
    val loginToo: Boolean = false,
) {
    fun seal(secrets: Secrets) = secrets.hide(Json.encodeToString(serializer(), this))
    /** Never the login or the address: this may end up in a log. */
    override fun toString() = "Place"
}

fun interface Stores { fun open(id: String, type: PlaceType, place: Place): Store }
