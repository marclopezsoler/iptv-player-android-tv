@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.ui

import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.PlayerView
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.player.Engine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Passes a running channel from one screen to the next, so it neither stops nor opens a second connection. */
object Handover {
    private val main = Handler(Looper.getMainLooper())
    private var engine: Engine? = null
    private var key: String? = null

    fun give(e: Engine, channel: String) {
        expire()
        engine = e; key = channel
        main.postDelayed(::expire, 500)
    }

    fun take(channel: String?): Engine? {
        val e = engine?.takeIf { key == channel } ?: return null
        engine = null
        main.removeCallbacksAndMessages(null)
        return e
    }

    /** Nobody came for it. */
    private fun expire() { main.removeCallbacksAndMessages(null); engine?.release(); engine = null }
}

class Preview {
    var engine by mutableStateOf<Engine?>(null)
    var key: String? = null
    private var given = false

    /** Call right before opening [channel] on the whole screen. */
    fun handOver(channel: String) {
        val e = engine?.takeIf { key == channel && it.problem == null } ?: return
        given = true
        Handover.give(e, channel)
    }

    fun drop() { if (!given) engine?.release(); engine = null; key = null }
}

/** Plays the channel under the cursor once the viewer has settled on it. Trouble stays silent: the artwork simply remains. */
@Composable
fun rememberPreview(item: Item?): Preview {
    val app = LocalApp.current
    val p = LocalProfile.current
    val activity = LocalActivity.current!!
    val preview = remember { Preview().apply { Handover.take(item?.key)?.let { engine = it; key = item?.key } } }
    if (!app.prefs.livePreview || app.resting) return preview
    var awake by remember { mutableStateOf(true) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { awake = false; preview.drop() } else if (e == Lifecycle.Event.ON_START) awake = true }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); preview.drop() }
    }
    LaunchedEffect(item?.key, awake) {
        if (item == null || !awake) { preview.drop(); return@LaunchedEffect }
        if (preview.engine != null && preview.key == item.key) return@LaunchedEffect
        preview.engine?.quiet()
        preview.key = null
        delay(450)
        if (app.keeper.busy(p)) { preview.drop(); return@LaunchedEffect }
        val e = preview.engine ?: Engine(activity, app.http, app.prefs, tap = app.keeper::tap, store = app.repo::store).also { it.preview = true; preview.engine = it }
        val stream = app.repo.playChannel(p, item)
        e.onWorked = { f -> app.scope.launch { app.repo.dao.liveFormat(p.id, f) } }
        e.open(stream.urls, true, 0)
        preview.key = item.key
        // Moving quickly can leave the provider still counting the last channel; it lets go after a few seconds.
        repeat(2) {
            snapshotFlow { e.problem }.first { it != null }
            delay(3000)
            e.open(stream.urls, true, 0)
        }
    }
    return preview
}

@Composable
/** [above] is for a picture that lies over another one. It counts only for a new surface, hence the key. */
fun PreviewPicture(engine: Engine, modifier: Modifier, playing: Boolean, above: Boolean = false) = key(engine, above) {
    val behind = LocalBehind.current
    var surface by remember { mutableStateOf<SurfaceView?>(null) }
    if (playing && Build.VERSION.SDK_INT >= 33) surface?.let { LaunchedEffect(it, behind) { behind.follow(it) } }
    AndroidView(
        { c ->
            PlayerView(c).apply {
                useController = false; layoutParams = ViewGroup.LayoutParams(-1, -1); isFocusable = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShutterBackgroundColor(Color.BLACK)
                subtitleView?.visibility = android.view.View.GONE
                engine.moved()
                surface = videoSurfaceView as? SurfaceView
                if (above) surface?.setZOrderMediaOverlay(true)
                player = engine.player
            }
        }, modifier, onRelease = { it.player = null },
    )
}
