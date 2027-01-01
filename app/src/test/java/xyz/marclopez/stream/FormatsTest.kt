package xyz.marclopez.stream

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The player finds the part for each kind of address by name, and throws when the app does not include it. */
@RunWith(RobolectricTestRunner::class)
class FormatsTest {
    private val factory = DefaultMediaSourceFactory(ApplicationProvider.getApplicationContext<Context>())
    private fun opens(url: String) = assertNotNull(url, factory.createMediaSource(MediaItem.fromUri(url)))

    @Test fun whatChannelsUseIsIncluded() { for (x in listOf("live.m3u8", "live.mpd", "live.ts", "film.mkv")) opens("https://tv.example/$x") }
}
