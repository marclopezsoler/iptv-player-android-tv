@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.player

import xyz.marclopez.stream.catalog.Chosen
import androidx.compose.runtime.mutableFloatStateOf
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.common.VideoSize
import androidx.media3.common.Format
import xyz.marclopez.stream.source.playable
import androidx.media3.datasource.ResolvingDataSource
import android.app.Activity
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.*
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import xyz.marclopez.stream.Prefs
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Closer than this counts as live. */
const val AT_LIVE = 9_000L

/** [id] names the track by what it is, so that the same one is found again in the next episode. */
data class Track(val group: Tracks.Group, val index: Int, val name: String?, val selected: Boolean, val id: String)

/** The track that was [wanted] among [have]: the very same, or else the first in its language. */
fun sameTrack(wanted: String, have: List<String>): Int? {
    val exact = have.indexOf(wanted)
    if (exact >= 0) return exact
    val language = wanted.substringBefore('|').ifEmpty { return null }
    return have.indexOfFirst { it.substringBefore('|') == language }.takeIf { it >= 0 }
}

/** Chooses the display mode whose rate is a whole multiple of the video's. */
fun bestRate(rates: List<Float>, fps: Float): Float? = rates
    .map { it to (it / fps).roundToInt() }
    .filter { (r, k) -> k >= 1 && abs(r / (k * fps) - 1) < 0.0015f }
    .minWithOrNull(compareBy({ (r, k) -> (abs(r / (k * fps) - 1) / 0.0005f).roundToInt() }, { -it.first }))?.first

/** Frames per second from presentation times in microseconds. Frames skipped along the way are counted, not taken for a slower video. */
fun measuredRate(times: List<Long>): Float {
    val gaps = times.zipWithNext { a, b -> b - a }.filter { it > 0 }
    if (gaps.isEmpty()) return 0f
    val usual = gaps.sorted()[gaps.size / 2].toDouble()
    return (gaps.sumOf { (it / usual).roundToInt() } * 1_000_000.0 / gaps.sum()).toFloat()
}

/** One quick second try for network trouble; none when the server has already said no. */
private object Patience : DefaultLoadErrorHandlingPolicy(1) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (info.exception is HttpDataSource.InvalidResponseCodeException) C.TIME_UNSET else super.getRetryDelayMsFor(info)
}

/** Mixes everything down itself, so that several channels can be heard one at a time even with Dolby sound. */
private class QuietRenderers(context: android.content.Context) : DefaultRenderersFactory(context) {
    @Suppress("DEPRECATION")
    override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder().setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES).build()
}

/** Shows subtitles [by] microseconds later than they say. */
private class Later(subtitles: Renderer, private val by: () -> Long) : ForwardingRenderer(subtitles) {
    override fun enable(configuration: RendererConfiguration, formats: Array<Format>, stream: SampleStream, positionUs: Long, joining: Boolean, mayRenderStartOfStream: Boolean, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) =
        super.enable(configuration, formats, stream, positionUs - by(), joining, mayRenderStartOfStream, startPositionUs, offsetUs, mediaPeriodId)
    override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) = super.resetPosition(positionUs - by(), sampleStreamIsResetToKeyFrame)
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - by(), elapsedRealtimeUs)
    // Shown early they may not have arrived yet, which must not hold up the picture.
    override fun isReady() = by() != 0L || super.isReady()
}

/**
 * Hands Dolby and DTS to the TV as they are, unless [decode]: sound the TV decodes itself cannot be sped up.
 * The picture follows the sound, so telling it that the sound is [lag] microseconds further makes the sound late, also where the TV decodes it.
 */
private class TvRenderers(context: android.content.Context, private val lag: () -> Long, private val subsLag: () -> Long, private val decode: () -> Boolean) : DefaultRenderersFactory(context) {
    override fun buildTextRenderers(context: android.content.Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) {
        val own = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, own)
        own.mapTo(out) { Later(it, subsLag) }
    }
    @Suppress("DEPRECATION")
    override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
        val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
        return object : ForwardingAudioSink(sink) {
            private fun fits(f: Format) = f.sampleMimeType == MimeTypes.AUDIO_RAW || !decode()
            override fun getCurrentPositionUs(sourceEnded: Boolean) = super.getCurrentPositionUs(sourceEnded).let { if (it == AudioSink.CURRENT_POSITION_NOT_SET) it else it + lag() }
            override fun supportsFormat(format: Format) = fits(format) && super.supportsFormat(format)
            override fun getFormatSupport(format: Format) = if (fits(format)) super.getFormatSupport(format) else AudioSink.SINK_FORMAT_UNSUPPORTED
        }
    }
}

private val CODED = setOf(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_TRUEHD)
const val MOST_SOUND_DELAY = 2_000
const val MOST_SUBS_DELAY = 30_000
val SPEEDS = listOf(.75f, 1f, 1.25f, 1.5f, 2f)

/** [small] is for one of several pictures at a time: less memory, and sound only when asked for. */
class Engine(private val activity: Activity, http: OkHttpClient, private val prefs: Prefs, private val small: Boolean = false, /** Recordings that are running. Needed by every one of them, since a small picture can become the large one. */ private val tap: (Long) -> Tap?, store: suspend (String) -> xyz.marclopez.stream.files.Store = { throw SourceException(Problem.UNAVAILABLE) }) : Player.Listener {
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(true); private set
    var ended by mutableStateOf(false); private set
    /** From asking for a stream until its first picture, or its first sound when it has no picture. */
    var opening by mutableStateOf(true); private set
    var problem by mutableStateOf<Problem?>(null)
    var silent by mutableStateOf(false); private set
    /** A radio station: there will never be a picture. */
    var soundOnly by mutableStateOf(false); private set
    var generation by mutableIntStateOf(0); private set
    var speed by mutableFloatStateOf(1f); private set
    /** Size of the picture, 0 until known. */
    var size by mutableStateOf(0 to 0); private set
    @Volatile private var decoding = false
    /** How much later the sound comes, in milliseconds. */
    var soundDelay by mutableIntStateOf(prefs.soundDelay); private set
    /** The same for subtitles. It belongs to what is playing. */
    var subsDelay by mutableIntStateOf(0); private set
    @Volatile private var soundLag = prefs.soundDelay * 1000L
    @Volatile private var subsLag = 0L
    fun delaySound(ms: Int) { soundDelay = ms.coerceIn(-MOST_SOUND_DELAY, MOST_SOUND_DELAY); soundLag = soundDelay * 1000L; prefs.soundDelay = soundDelay }
    fun delaySubs(ms: Int) { subsDelay = ms.coerceIn(-MOST_SUBS_DELAY, MOST_SUBS_DELAY); subsLag = subsDelay * 1000L }

    /** Called when the provider refused a stream; the caller finds out why. */
    var onRefused: () -> Unit = {}
    var onWorked: (String) -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private var urls: List<Pair<String, String?>> = emptyList()
    private var attempt = 0
    private var retries = 0
    @Volatile private var live = false
    private var started = false
    private var startAt = 0L
    private var rateKnown = false
    private var rate = 0f
    /** Behind a menu: the TV must not change its refresh rate, which can turn the screen black for a moment. */
    var preview = false
        set(on) { field = on; if (!on && rate > 0) match(rate) }

    @Volatile private var rewind: Rewind? = null
    /** When the picture at position zero was broadcast. */
    private var began = 0L
    private val sound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    private val calls = http.newBuilder().readTimeout(15, TimeUnit.SECONDS).build()

    private val files = OpenFiles(store)
    /** The viewer's own files that were asked for by the app itself, never by a stream. */
    private var subs: List<xyz.marclopez.stream.catalog.Sub> = emptyList()
    @Volatile private var mine: Set<android.net.Uri> = emptySet()

    private fun source(factory: okhttp3.Call.Factory): DataSource.Factory = ResolvingDataSource.Factory({ Fork(DefaultDataSource.Factory(activity, OkHttpDataSource.Factory(factory)).createDataSource(), FileSource(files), TapSource(tap)) }) { spec ->
        // A stream may name further addresses; none of them may lead into this device.
        if (!playable(spec.uri.toString()) && spec.uri.scheme != "data" && spec.uri !in mine) throw java.io.IOException("address not allowed")
        spec
    }
    private val plain = source(calls)

    private val steady = if (small) null else Steady(48 * 1024 * 1024) { live }

    val player: ExoPlayer = ExoPlayer.Builder(
        activity,
        (if (small) QuietRenderers(activity) else TvRenderers(activity, { soundLag }, { subsLag }) { decoding }).setEnableDecoderFallback(true).setExtensionRendererMode(
            if (prefs.alwaysDecode) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
        ),
    )
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                { rewind?.let { r -> RewindSource(r) { source { q -> calls.newCall(q).also { c -> r.hangUp = c::cancel } }.createDataSource() } } ?: plain.createDataSource() },
                DefaultExtractorsFactory().setTsExtractorFlags(
                    DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS,
                ),
            ).setLoadErrorHandlingPolicy(Patience),
        )
        .setLoadControl(steady ?: DefaultLoadControl.Builder().setBufferDurationsMs(8_000, 20_000, 1_500, 3_000).setTargetBufferBytes(14 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build())
        .setAudioAttributes(sound, !small)
        // Otherwise the library reports every playback to Android's own statistics service.
        .setUsePlatformDiagnostics(false)
        .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        .setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
        .build().also { it.addListener(this) }

    init {
        // Its messages can contain stream addresses, and with them the login.
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .apply { if (prefs.audio.isNotEmpty()) setPreferredAudioLanguage(prefs.audio) }
            .apply { if (prefs.subs.isNotEmpty()) setPreferredTextLanguage(prefs.subs) else setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT) }
            .apply { if (small) setMaxVideoSize(1280, 720).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true) }
            .build()
        if (small) player.volume = 0f
        player.setVideoFrameMetadataListener { time, _, format, _ -> if (!rateKnown) measure(time, format.frameRate) }
    }

    fun open(urls: List<Pair<String, String?>>, live: Boolean, startAt: Long, subs: List<xyz.marclopez.stream.catalog.Sub> = emptyList()) {
        main.removeCallbacksAndMessages(null)
        this.urls = urls; this.live = live; this.startAt = startAt; this.subs = subs
        attempt = 0; retries = 0; started = false; generation++; steady?.fresh()
        mine = if (live) urls.map { android.net.Uri.parse(it.first) }.filterTo(HashSet(), ::isTap) else (urls.map { it.first } + subs.map { it.uri }).map(android.net.Uri::parse).filterTo(HashSet()) { isFile(it) || it.scheme == "content" }
        // Accounts often allow one connection, so the old one closes before the next opens.
        player.stop(); player.clearMediaItems(); forget()
        player.playWhenReady = true
        problem = null; ended = false; silent = false; soundOnly = false; buffering = true; opening = true
        main.postDelayed(::load, 150)
    }

    /** For what is not live. It stays for the next episode. */
    fun pace(to: Float) {
        speed = to
        player.setPlaybackSpeed(to)
        if (to == 1f || decoding || player.audioFormat?.sampleMimeType !in CODED) return
        decoding = true
        player.stop(); player.prepare() // chooses the decoders again, at the same place
    }

    /** Lets go of the stream but stays ready for the next. */
    fun quiet() {
        main.removeCallbacksAndMessages(null)
        player.stop(); player.clearMediaItems(); forget()
        problem = null; opening = true
    }

    private fun load() {
        rateKnown = false; rate = 0f; times.clear()
        val url = urls.getOrNull(attempt)?.first ?: return
        forget()
        // Playlists in pieces keep a stretch of their own on the server; anything else is kept here.
        if (live && !small && Util.inferContentType(android.net.Uri.parse(url)) == C.CONTENT_TYPE_OTHER) {
            val dir = activity.cacheDir.resolve("rewind").resolve("${System.nanoTime()}")
            rewind = Rewind(dir, minOf(64L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6), rewindBudget(activity.cacheDir.usableSpace), clock = android.os.SystemClock::elapsedRealtime)
            began = 0
        }
        val item = MediaItem.Builder().setUri(url).setSubtitleConfigurations(subs.map { s ->
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(s.uri)).setMimeType(s.mime).setLanguage(s.language).setLabel(s.label).build()
        }).build()
        // Some kinds of address need a part of the player that is not in the app, and it throws instead of reporting that.
        try { player.setMediaItem(item, if (live) C.TIME_UNSET else startAt) } catch (_: IllegalStateException) {
            if (attempt < urls.lastIndex) { attempt++; load() } else { buffering = false; problem = Problem.UNSUPPORTED }
            return
        }
        player.prepare()
    }

    private fun forget() { rewind?.close(); rewind = null }

    // ---- Going back in a live channel

    /** How far behind the broadcast this is. */
    val behind: Long get() {
        if (!live) return 0
        val r = rewind
        if (r != null) {
            if (began == 0L) began = r.oldest ?: return 0
            return maxOf(0, android.os.SystemClock.elapsedRealtime() - began - player.currentPosition)
        }
        val t = player.currentTimeline
        if (t.isEmpty || !player.isCurrentMediaItemSeekable) return 0
        return maxOf(0, t.getWindow(player.currentMediaItemIndex, Timeline.Window()).defaultPositionMs - player.currentPosition)
    }

    /** Whether there is anything to go back to. */
    val canGoBack: Boolean get() = live && !small && (rewind?.let { !it.direct && it.oldest != null } ?: player.isCurrentMediaItemSeekable)

    /** Moves by [ms] within what is kept, no further than the broadcast itself. */
    fun shift(ms: Long) {
        if (!canGoBack || opening) return
        val late = behind
        val r = rewind ?: return player.seekTo(maxOf(0, player.currentPosition + minOf(ms, late)))
        if (ms > 0 && late < AT_LIVE) return
        // A little earlier than the very latest, or it would stop at once to wait for more.
        val at = r.startFrom(android.os.SystemClock.elapsedRealtime() - maxOf(2500, late - ms)) ?: return
        began = at
        player.setMediaItem(player.currentMediaItem ?: return, C.TIME_UNSET)
        player.prepare()
    }

    fun toLive() { if (rewind == null) player.seekToDefaultPosition() else shift(behind); player.play() }

    /** For one of several pictures: only one is heard, and only that one asks other apps to be quiet. */
    fun loud(on: Boolean) { player.setAudioAttributes(sound, on); player.volume = if (on) 1f else 0f }

    /** For one of several pictures: the big one may be finer than the rest, where the channel offers a choice. */
    fun large(on: Boolean) { if (small) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setMaxVideoSize(if (on) 1920 else 1280, if (on) 1080 else 720).build() }

    fun retry() { player.playWhenReady = true; attempt = 0; retries = 0; problem = null; buffering = true; if (!live && player.currentPosition > 0) startAt = player.currentPosition; load() }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        playing = isPlaying
        if (isPlaying) {
            if (!player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) opening = false
            if (!started) { started = true; urls.getOrNull(attempt)?.second?.let(onWorked) }
            main.postDelayed({ if (player.isPlaying) retries = 0 }, 30_000)
        }
    }

    override fun onPlaybackStateChanged(state: Int) {
        buffering = state == Player.STATE_BUFFERING || (state == Player.STATE_IDLE && problem == null)
        if (state == Player.STATE_ENDED) { if (live) again(Problem.UNAVAILABLE) else ended = true } else ended = false
    }

    override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0) size = (v.width * v.pixelWidthHeightRatio).toInt() to v.height }

    override fun onRenderedFirstFrame() { opening = false; main.removeCallbacks(redraw) }

    /** The picture has moved to another surface. Some decoders never draw on the new one; those start again at the same place. */
    fun moved() { main.removeCallbacks(redraw); if (!opening && !soundOnly && problem == null) main.postDelayed(redraw, 2_000) }
    private val redraw = Runnable { if (!opening && !ended && problem == null && player.playbackState != Player.STATE_IDLE) { player.stop(); player.prepare() } }

    override fun onTracksChanged(tracks: Tracks) {
        soundOnly = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.containsType(C.TRACK_TYPE_VIDEO)
        silent = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
        if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) { player.pause(); problem = Problem.UNSUPPORTED }
        settle()
    }

    override fun onPlayerError(error: PlaybackException) {
        val http = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val own = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<SourceException>().firstOrNull()?.problem
        val why = when {
            own != null -> own
            http != null -> Problem.UNAVAILABLE
            error.errorCode in 2000..2999 -> Problem.UNREACHABLE
            // A channel that is off the air often sends nothing, or a web page.
            live && error.errorCode in 3000..3999 -> Problem.UNAVAILABLE
            else -> Problem.UNSUPPORTED
        }
        if (!started && attempt < urls.lastIndex) { attempt++; load(); return }
        if (http == 401 || http == 403 || http == 429) { problem = Problem.UNAVAILABLE; onRefused(); return }
        if (live && started) again(why) else problem = why
    }

    /** A live stream that drops gets three more chances, each after a longer wait. */
    private fun again(why: Problem) {
        if (retries >= 3) { problem = why; return }
        buffering = true
        main.postDelayed(::load, 1000L shl retries++)
    }

    fun tracks(type: Int): List<Track> = player.currentTracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
            val f = g.getTrackFormat(i)
            val language = f.language?.takeIf { it != "und" }?.let { java.util.Locale.forLanguageTag(it).displayLanguage.replaceFirstChar(Char::uppercase) }
            val codec = when (f.sampleMimeType) { MimeTypes.AUDIO_AC3 -> "Dolby"; MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby+"; MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"; else -> null }
            val channels = if (type == C.TRACK_TYPE_AUDIO && f.channelCount >= 6) "5.1" else null
            Track(g, i, id = f.language?.takeIf { it != "und" }.orEmpty() + "|" + f.label.orEmpty(), selected = g.isTrackSelected(i), name = listOfNotNull(language, f.label?.takeIf { it != language }, codec, channels).joinToString(" · ").ifEmpty { null })
        }
    }.let { l -> if (l.count { it.id == "|" } > 1) l.mapIndexed { n, t -> if (t.id == "|") t.copy(id = "|#$n") else t } else l }

    /** Shown instead of trying at all. */
    fun refuse(why: Problem) { quiet(); opening = false; buffering = false; problem = why }

    private var wanted: Chosen? = null

    /** What was chosen for this title before. Anything picked for the previous one no longer counts. */
    fun prefer(c: Chosen?) {
        wanted = c
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, small || c?.subs == "").build()
        settle()
    }

    /** The choice just made, for when the stream starts again. */
    fun keep(c: Chosen) { wanted = c }

    private fun settle() {
        val c = wanted ?: return
        for ((type, id) in listOf(C.TRACK_TYPE_AUDIO to c.audio, C.TRACK_TYPE_TEXT to c.subs)) {
            if (id.isNullOrEmpty()) continue
            val have = tracks(type)
            val t = sameTrack(id, have.map { it.id })?.let { have[it] } ?: continue
            if (!t.selected && t.group.mediaTrackGroup !in player.trackSelectionParameters.overrides) select(type, t)
        }
    }

    fun select(type: Int, t: Track?) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, t == null)
            .apply { if (t != null) setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)) }.build()
    }

    // ---- Refresh rate

    private val times = java.util.Collections.synchronizedList(ArrayList<Long>())

    /** Trusts the file's own rate when it states one, otherwise times 48 frames. Runs on the playback thread. */
    private fun measure(time: Long, stated: Float) {
        val fps = if (stated > 1) stated else {
            times += time
            if (times.size < 49) return
            measuredRate(times.toList())
        }
        rateKnown = true
        if (fps in 10f..121f) main.post { rate = fps; if (!preview) match(fps) }
    }

    @Suppress("DEPRECATION")
    private fun match(fps: Float) {
        if (!prefs.matchRate) return
        val display = activity.windowManager.defaultDisplay
        val current = display.mode
        val modes = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        if (bestRate(listOf(current.refreshRate), fps) != null) return
        val rate = bestRate(modes.map { it.refreshRate }, fps) ?: return
        activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = modes.first { it.refreshRate == rate }.modeId }
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        player.release(); forget()
        Thread { files.close() }.start()
        activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = 0 }
    }
}
