package xyz.marclopez.stream.ui

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer

/** On a phone or tablet, what plays goes on in a small window when the app is left while [ready]. Returns whether it is in one. */
@Composable
fun floating(ready: Boolean, width: Int, height: Int): Boolean {
    val activity = LocalActivity.current as? ComponentActivity ?: return false
    if (!Hand.touch || !remember { activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }) return false
    var on by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    // The system refuses shapes flatter or taller than this.
    val ratio = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(.42f, 2.38f) else 16f / 9
    fun set(auto: Boolean): PictureInPictureParams = PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(auto) }.build()
    val now by rememberUpdatedState(ready to set(false))
    LaunchedEffect(ready, ratio) { activity.setPictureInPictureParams(set(ready)) }
    DisposableEffect(activity) {
        val changed = Consumer<PictureInPictureModeChangedInfo> { on = it.isInPictureInPictureMode }
        // Before Android 12 the app has to ask for the window itself.
        val left = Runnable { if (Build.VERSION.SDK_INT < 31 && now.first) runCatching { activity.enterPictureInPictureMode(now.second) } }
        activity.addOnPictureInPictureModeChangedListener(changed); activity.addOnUserLeaveHintListener(left)
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(changed); activity.removeOnUserLeaveHintListener(left)
            if (Build.VERSION.SDK_INT >= 31 && !activity.isDestroyed) activity.setPictureInPictureParams(set(false))
        }
    }
    return on
}
