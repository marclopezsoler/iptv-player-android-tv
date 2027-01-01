@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.player

import androidx.media3.common.C
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * Decides how much is stored before playback goes on. With a provider that is a little too slow, the three seconds that are enough for a
 * channel are gone soon after a freeze, and the film freezes again every few seconds. So a film waits for more after each freeze:
 * one longer wait instead of many short ones. Starting and skipping stay as quick as they were.
 */
class Steady(bytes: Int, private val live: () -> Boolean) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    LEAST, LEAST, MOST, MOST, START, START, AGAIN, AGAIN, bytes, false, false, 0, false,
) {
    private var froze = C.TIME_UNSET
    private var freezes = 0

    /** Another title: what the previous one did no longer counts. */
    @Synchronized fun fresh() { froze = C.TIME_UNSET; freezes = 0 }

    /** Seconds to store after the freeze that began [at]. Asked many times during each. */
    @Synchronized private fun wait(at: Long): Int {
        if (at != froze) {
            freezes = if (froze == C.TIME_UNSET || at - froze > FORGIVEN) 1 else freezes + 1
            froze = at
        }
        return minOf(freezes, 3) * 10
    }

    override fun shouldStartPlayback(p: LoadControl.Parameters): Boolean {
        val enough = !p.rebuffering || live() || Util.getPlayoutDurationForMediaDuration(p.bufferedDurationUs, p.playbackSpeed) >= wait(p.lastRebufferRealtimeMs) * 1_000_000L
        // Once the memory is full nothing more arrives, so waiting would never end.
        return super.shouldStartPlayback(p) && (enough || !shouldContinueLoading(p))
    }

    private companion object {
        const val LEAST = 15_000
        const val MOST = 50_000
        const val START = 1_200
        const val AGAIN = 3_000
        const val FORGIVEN = 10 * 60_000L
    }
}
