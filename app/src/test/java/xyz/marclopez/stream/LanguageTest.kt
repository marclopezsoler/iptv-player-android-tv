package xyz.marclopez.stream

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.marclopez.stream.ui.length
import java.util.Locale

/** The device speaks English; the viewer chose another language inside Stream. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "en")
class LanguageTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private fun choose(tag: String) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("language", tag).commit()

    @Test fun whatIsShownOutsideTheScreenFollowsTheChosenLanguage() {
        assertEquals("Only on this phone", c.spoken().getString(R.string.calendar_local))
        choose("ca")
        assertEquals("Només en aquest mòbil", c.spoken().getString(R.string.calendar_local))
        assertEquals("Sincronitza entre dispositius", c.spoken().getString(R.string.sync))
        choose("")
        assertEquals("Only on this phone", c.spoken().getString(R.string.calendar_local))
    }

    @Test fun everyLanguageOnOfferHasItsOwnTexts() {
        for (tag in APP_LANGUAGES - "en") { choose(tag); assertNotEquals(tag, "Only on this phone", c.spoken().getString(R.string.calendar_local)) }
    }

    @Test fun lengthsAreWrittenInTheViewersLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ca")); assertEquals("2 h 9 min", length(7740)); assertNull(length(59))
            Locale.setDefault(Locale("ru")); assertTrue(length(7740)!!, "ч" in length(7740)!!)
        } finally { Locale.setDefault(before) }
    }
}
