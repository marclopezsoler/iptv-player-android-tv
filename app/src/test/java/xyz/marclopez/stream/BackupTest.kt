package xyz.marclopez.stream

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Credentials
import xyz.marclopez.stream.source.Kind
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BackupTest {
    private var n = 0
    private fun channel(title: String, source: Long = 1, adult: Boolean = false) =
        Item(profileId = source, kind = Kind.LIVE, key = "k${n++}", title = title, rawTitle = title, searchText = TitleCleaner.normalise(title), categoryId = "c", position = n, adult = adult)
    private fun ranked(me: Item, all: List<Item>, order: BackupOrder = BackupOrder.LOWER, height: Int = 0, most: Int = Int.MAX_VALUE) = Backup.rank(me, all, order, height, most).map { it.channel.title }

    @Test fun qualityIsNoPartOfTheName() {
        assertEquals(Backup.Name("la 1", "la 1", 1080), Backup.name("La 1 FHD"))
        assertEquals(2160, Backup.name("La 1 Ultra HD").lines); assertEquals(1080, Backup.name("La 1 Full HD").lines); assertNull(Backup.name("La 1").lines)
        assertEquals("la 1", Backup.name("La 1 HD HEVC").exact)
        assertEquals("la 1", Backup.name("ES| La 1 HD").loose); assertEquals("es la 1", Backup.name("ES| La 1 HD").exact); assertEquals("la 1", Backup.name("ES: La 1 (Madrid)").loose)
        assertNotEquals(Backup.name("Canal").loose, Backup.name("Canal+").loose); assertNotEquals(Backup.name("La 1").loose, Backup.name("La 1 +1").loose)
    }

    @Test fun theSameQualityElsewhereComesFirstAndThenLower() {
        val me = channel("La 1 FHD")
        val all = listOf(me, channel("La 1 4K"), channel("La 1"), channel("La 1 SD"), channel("La 1 HD"), channel("LA 1 1080p", 2), channel("La 2 FHD"))
        assertEquals(listOf("LA 1 1080p", "La 1 HD", "La 1 SD", "La 1 4K", "La 1"), ranked(me, all))
        assertEquals(listOf("LA 1 1080p", "La 1 4K", "La 1 HD", "La 1 SD", "La 1"), ranked(me, all, BackupOrder.HIGHER))
        assertEquals("too much for this device", listOf("LA 1 1080p", "La 1 HD", "La 1 SD", "La 1"), ranked(me, all, BackupOrder.HIGHER, most = 1080))
        assertEquals(emptyList<String>(), ranked(me, all, BackupOrder.OFF))
    }

    @Test fun thePictureCountsMoreThanTheName() {
        val me = channel("La 1 4K")
        assertEquals("it was HD all along", listOf("La 1 HD", "La 1 SD", "La 1 FHD"), ranked(me, listOf(channel("La 1 FHD"), channel("La 1 SD"), channel("La 1 HD")), height = 720))
    }

    @Test fun aDoubtfulNameIsNotSureAndAdultOnesNeverStandIn() {
        val l = Backup.rank(channel("La 1 HD"), listOf(channel("ES| La 1 HD"), channel("La 1 SD"), channel("La 1 HD", adult = true)), BackupOrder.LOWER)
        assertEquals(listOf("La 1 SD" to true, "ES| La 1 HD" to false), l.map { it.channel.title to it.sure })
        assertEquals("a name that is only a quality", emptyList<StandIn>(), Backup.rank(channel("HD"), listOf(channel("SD")), BackupOrder.LOWER))
    }

    @Test fun onlyWhatTheViewerMaySeeStandsIn() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Db::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.dao(); val secrets = PlainSecrets()
            val repo = Repository(dao, OkHttpClient(), secrets, Files.createTempDirectory("f").toFile()) { 1L }
            for (s in 1L..2L) { dao.addProfile(Profile(name = "S$s", login = Login.LINK, base = "", secret = secrets.seal(Credentials())).row(secrets)); dao.insertCategories(listOf(Category(s, Kind.LIVE, "c", "TV", 0), Category(s, Kind.LIVE, "h", "Hidden", 1, hidden = true))) }
            val me = channel("Canal+ HD"); val twin = channel("Canal+ HD", 2); val low = channel("Canal+ SD"); val gone = channel("Canal+ 4K"); val shut = channel("Canal+ FHD", 2).copy(categoryId = "h")
            dao.insertItems(listOf(me, twin, low, gone, shut, channel("Canal HD", 2))); dao.hideChannel(HiddenChannel(1, gone.key))
            assertEquals(listOf(twin.key, low.key), repo.standIns(me, BackupOrder.LOWER).map { it.channel.key })
            assertEquals("its provider is down", listOf(twin.key), repo.standIns(me, BackupOrder.LOWER, down = setOf(1)).map { it.channel.key })
        } finally { db.close() }
    }
}
