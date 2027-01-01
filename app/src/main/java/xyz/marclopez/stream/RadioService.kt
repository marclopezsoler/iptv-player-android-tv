@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/** Lets a radio station play on with the screen off, and shows it on the lock screen and to headphones. The player stays the screen's own. */
class RadioService : MediaSessionService() {
    private var session: MediaSession? = null
    private var shown: Pair<ExoPlayer, String>? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        super.onStartCommand(i, flags, id)
        show()
        return START_NOT_STICKY
    }

    private fun show() {
        val (player, name) = now ?: return stopSelf()
        // The library starts this service again by itself to bring it to the foreground. A new session each time would never end.
        if (session != null && shown == now) return
        shown = now
        session?.let { removeSession(it); it.release() }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 9, it, PendingIntent.FLAG_IMMUTABLE) }
        session = MediaSession.Builder(this, Station(player, name)).apply { if (open != null) setSessionActivity(open) }.build().also(::addSession)
    }

    override fun onGetSession(c: MediaSession.ControllerInfo) = session

    /** Swiped away: nobody could stop it any more. */
    override fun onTaskRemoved(i: Intent?) { now?.first?.pause(); stopSelf() }
    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }

    /** A station can be played and stopped, and has a name. Its logo is not asked for from here. */
    private class Station(player: Player, private val name: String) : ForwardingPlayer(player) {
        override fun getMediaMetadata() = MediaMetadata.Builder().setTitle(name).setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()
        private val can = Player.Commands.Builder().addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_AUDIO_ATTRIBUTES, Player.COMMAND_RELEASE).build()
        override fun getAvailableCommands() = can
        override fun isCommandAvailable(c: Int) = can.contains(c)
        // Stopped it could not be started again from there.
        override fun stop() = pause()
    }

    companion object {
        private var now: Pair<ExoPlayer, String>? = null
        /** To be called while Stream is on the screen. */
        fun play(c: Context, player: ExoPlayer, name: String) {
            player.setWakeMode(C.WAKE_MODE_NETWORK); player.setHandleAudioBecomingNoisy(true)
            now = player to name
            try { c.startService(Intent(c, RadioService::class.java)) } catch (_: IllegalStateException) { }
        }
        fun end(c: Context) { val p = now ?: return; now = null; p.first.setWakeMode(C.WAKE_MODE_NONE); p.first.setHandleAudioBecomingNoisy(false); c.stopService(Intent(c, RadioService::class.java)) }
        fun pause() { now?.first?.pause() }
    }
}
