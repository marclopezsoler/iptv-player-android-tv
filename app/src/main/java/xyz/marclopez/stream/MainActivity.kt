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
        if (savedInstanceState == null) { incoming.value = fileFrom(intent); chosen.value = ShelfLink.from(intent) }
        setContent { Root(application as StreamApp, incoming, chosen, onExit = ::finish) }
        window.setBackgroundDrawable(null) // every screen paints all of itself
    }

    /** A folding phone becomes a tablet when it opens. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Hand.read(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        fileFrom(intent)?.let { incoming.value = it }
        ShelfLink.from(intent)?.let { chosen.value = it }
    }

    private fun fileFrom(i: Intent?): Uri? = when (i?.action) {
        Intent.ACTION_VIEW -> i.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }?.takeIf { it.scheme == "content" }
}
