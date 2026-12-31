package xyz.marclopez.stream

import android.content.res.Configuration
import android.content.pm.ActivityInfo
import xyz.marclopez.stream.ui.Hand
import java.util.Locale
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import xyz.marclopez.stream.catalog.ShelfLink
import xyz.marclopez.stream.ui.Root

class MainActivity : ComponentActivity() {
    /** A playlist file opened from a file manager, waiting to be imported. */
    private val incoming = mutableStateOf<Uri?>(null)

    /** A card chosen on the TV's home screen, waiting to be played. */
    private val chosen = mutableStateOf<ShelfLink?>(null)

    /** The app was opened from its icon. */
    private val opened = mutableStateOf(false)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        chosenLanguage(base)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hand.read(this)
        if (!Hand.touch) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        Locale.setDefault(resources.configuration.locales[0]) // for dates and names of countries
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (!Hand.touch) WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        if (savedInstanceState == null) { incoming.value = fileFrom(intent); chosen.value = link(intent); opened.value = plain(intent) }
        setContent { Root(application as StreamApp, incoming, chosen, opened, onExit = ::finish) }
        window.setBackgroundDrawable(null) // every screen paints all of itself
    }

    /** A folding phone becomes a tablet when it opens. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isInPictureInPictureMode) Hand.read(this) // a small window does not make a tablet a phone
    }

    override fun onPictureInPictureModeChanged(on: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(on, newConfig)
        (application as StreamApp).small = on
        if (!on) Hand.read(this)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) (application as StreamApp).entering = true
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        fileFrom(intent)?.let { incoming.value = it }
        link(intent)?.let { chosen.value = it }
        if (plain(intent)) opened.value = true
    }

    /** A reminder opened from the list of recent apps was answered long ago. */
    private fun link(i: Intent?) = ShelfLink.from(i)?.takeIf { it.start == 0L || i!!.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.also { Bell.answered(this, it) }

    private fun plain(i: Intent?) = i?.action == Intent.ACTION_MAIN && ShelfLink.from(i) == null

    private fun fileFrom(i: Intent?): Uri? = when (i?.action) {
        Intent.ACTION_VIEW -> i.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }?.takeIf { it.scheme == "content" }
}
