package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.CompositionPlayer
import dev.itedit.core.project.RenderPlan
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

/**
 * Owns the preview [CompositionPlayer]. Create and use it on the main thread only (Media3 requirement).
 * The editor UI renders [player] with media3-ui-compose `PlayerSurface`.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class)
class PreviewController(context: Context, private val resolveUri: (String) -> Uri = Uri::parse) {

    private val appContext = context.applicationContext
    private val luts = LutLibrary(context)

    /** Called on the main thread with a short, readable reason when the preview fails or stalls for good. */
    var onProblem: (String) -> Unit = {}

    /**
     * The preview player. It is swapped for a new one when the timeline gains or loses picture-in-picture layers,
     * so the UI must follow [players], not keep one instance.
     */
    private val _players = MutableStateFlow(newPlayer(layered = false))
    /** Typed as [Player] so UI callers need no opt-in to experimental Media3 APIs. */
    val players: StateFlow<Player> = _players.asStateFlow()
    val player: CompositionPlayer get() = _players.value

    /** True while [player] runs the multi-input graph that layers need. */
    private var layered = false

    private var lastPlan: RenderPlan? = null
    private val stalls = StallDetector()

    /** Where the preview last played without trouble; an error rebuild resumes from here. */
    private var lastGoodPositionMs = 0L

    /** One rebuild per tap on play, so a file that always fails can't loop error -> rebuild -> error. */
    private var rebuiltAfterError = false

    /** False for an empty timeline: there is nothing to prepare or play. */
    private var hasComposition = false

    /**
     * Media3's MultipleInputVideoGraph freezes the picture at clip changes (image to video, androidx/media#3533)
     * and after seeks (#3541), so it is used only when the timeline has layers to composite. A plain timeline
     * gets the default single-input graph, which plays item changes and seeks reliably.
     */
    private fun newPlayer(layered: Boolean): CompositionPlayer {
        val builder = CompositionPlayer.Builder(appContext)
        if (layered) builder.setVideoGraphFactory(MultipleInputVideoGraph.Factory())
        return builder.build().also { p ->
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) = handleError(error)
                override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                    lastSuppression = playbackSuppressionReason
                }
            })
        }
    }

    private var lastSuppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE
    private var lastError: String? = null

    /** One line of player state for a Play tap that does nothing, so the phone can show what the player is doing. */
    fun describe(): String {
        val state = when (player.playbackState) {
            Player.STATE_IDLE -> "idle"
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> "ready"
            else -> "ended"
        }
        return "state=$state playWhenReady=${player.playWhenReady} isPlaying=${player.isPlaying} suppression=$lastSuppression " +
            "composition=$hasComposition layered=$layered pos=${player.currentPosition}ms error=${lastError ?: "none"}"
    }

    private fun handleError(error: PlaybackException) {
        lastError = "${error.errorCodeName}: ${error.message}"
        // The player is now idle and would stay frozen. Rebuild it at the last good position, paused.
        player.pause()
        // A bad proxy must never block editing: drop proxies for good and play the originals.
        if (proxies.isNotEmpty()) proxiesFailed = true
        val plan = lastPlan
        if (plan != null && !rebuiltAfterError) {
            rebuiltAfterError = true
            lastPlan = null
            setPlan(plan, lastGoodPositionMs)
        }
        onProblem("Preview error (${error.errorCodeName}). Tap play to try again.")
    }

    /** Output frame shape (width / height) the preview lays clips out in; matches the export aspect (P2-15). */
    var outputAspect: Float = 16f / 9f
        set(value) {
            if (field == value) return
            field = value
            lastPlan?.let { p -> lastPlan = null; setPlan(p) }
        }

    /**
     * Media id to proxy file URI (P2-06). Preview plays these light copies instead of heavy originals; export
     * never sees them. Rebuilds the preview when the set changes.
     */
    var proxies: Map<String, String> = emptyMap()
        set(value) {
            if (field == value) return
            field = value
            if (!proxiesFailed) lastPlan?.let { p -> lastPlan = null; setPlan(p) }
        }

    /** Set after a preview error while proxies were in use; the preview then sticks to originals. */
    private var proxiesFailed = false

    /** Rebuild the preview after an edit, keeping the playhead where it was. */
    fun setPlan(plan: RenderPlan, positionMs: Long = player.currentPosition) {
        if (plan == (pending?.plan ?: lastPlan)) return
        if (plan == lastPlan) { cancelPending(); return } // edited and undone before the rebuild ran
        stalls.reset()
        // Rebuilds overlapping on one player (open, media check, proxies, quick edits) left it buffering forever or
        // timing out on the emulator: only the latest plan is built, one at a time, a short while after the last edit.
        pending = Pending(plan, positionMs)
        handler.removeCallbacks(flushPending)
        handler.postDelayed(flushPending, REBUILD_DEBOUNCE_MS)
    }

    private class Pending(val plan: RenderPlan, var positionMs: Long)

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Pending? = null
    private var lastBuildAtMs = 0L
    private val flushPending: Runnable = Runnable { if (building()) handler.postDelayed(flushPending, REBUILD_RECHECK_MS) else flushNow() }

    /** The last build is still preparing (a heavy clip can take seconds); the next one waits for it, up to [BUILD_TIMEOUT_MS]. */
    private fun building() = player.playbackState == Player.STATE_BUFFERING && SystemClock.uptimeMillis() - lastBuildAtMs < BUILD_TIMEOUT_MS

    /** Play was tapped while a build was running: start as soon as the newest plan is built. */
    private var playWhenBuilt = false

    private fun cancelPending() {
        pending = null
        handler.removeCallbacks(flushPending)
    }

    /** Builds the waiting plan now (Play and the timer call this), so the player never starts on an outdated one. */
    private fun flushNow() {
        val p = pending ?: return
        cancelPending()
        lastBuildAtMs = SystemClock.uptimeMillis()
        build(p.plan, p.positionMs)
        if (playWhenBuilt) { playWhenBuilt = false; play() }
    }

    /** Fresh composition (and a fresh player when layers come or go) starting at [positionMs]. */
    private fun build(plan: RenderPlan, positionMs: Long) {
        lastPlan = plan
        val wantLayered = CompositionFactory.hasLayers(plan)
        if (wantLayered != layered) {
            val old = player
            layered = wantLayered
            _players.value = newPlayer(wantLayered)
            old.release()
        }
        val composition = CompositionFactory.build(plan, maxAudioLanes = PREVIEW_AUDIO_LANES, resolveUri = resolveUri, outputAspect = outputAspect, luts = luts::load, proxies = if (proxiesFailed) emptyMap() else proxies)
        hasComposition = composition != null
        if (composition == null) {
            player.stop()
            player.seekTo(0)
            return
        }
        // Start position goes in with the composition: a seek right after prepare can land the player in a
        // state it never leaves (androidx/media#3452).
        player.setComposition(composition, positionMs.coerceIn(0, plan.durationUs / 1_000))
        player.prepare()
    }

    fun play() {
        if (pending != null) {
            if (building()) { playWhenBuilt = true; return }
            flushNow()
        }
        if (!hasComposition) return
        rebuiltAfterError = false
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun pause() {
        playWhenBuilt = false
        player.pause()
    }

    /** Silences the preview, e.g. while a voiceover records through the phone speaker (N-01). */
    fun setMuted(muted: Boolean) {
        if (player.isCommandAvailable(Player.COMMAND_SET_VOLUME)) player.volume = if (muted) 0f else 1f
    }

    /** Uses playWhenReady, not isPlaying: while the preview buffers, isPlaying is false but a tap should pause. */
    fun togglePlay() = if (wantsToPlay) pause() else play()

    /** True from a tap on play until pause or the end, including short buffering pauses. */
    val wantsToPlay: Boolean
        get() = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE

    /** Seek to a timeline position; callers snap [timeUs] to a frame first via FrameRate.snap. */
    fun seekTo(timeUs: Long) {
        lastGoodPositionMs = timeUs / 1_000
        // No composition is set yet while a rebuild waits (a seek then throws): the build starts at this position.
        pending?.let { it.positionMs = timeUs / 1_000; return }
        stalls.reset()
        player.seekTo(timeUs / 1_000)
    }

    val isPlaying: Boolean get() = player.isPlaying
    val positionUs: Long get() = player.currentPosition * 1_000

    /** One poll of the preview clock, for the timeline's moving playhead. */
    data class Status(val positionUs: Long, val playing: Boolean)

    /**
     * Playhead position and play state (~60 Hz while playing). Also watches for a frozen clock and nudges the
     * player past the stuck point, see [StallDetector].
     */
    fun positionUpdates(): Flow<Status> = flow {
        while (true) {
            // THROWAWAY test hook (never merged): a flag file asks for five rebuilds back to back, like quick edits.
            java.io.File("/sdcard/Download/stress").let { f -> if (f.exists()) { f.delete(); lastPlan?.let { p -> repeat(5) { android.util.Log.i("ITEditStress", "rebuild " + it); lastPlan = null; setPlan(p, player.currentPosition) } } } }
            val playing = wantsToPlay
            val pos = positionUs
            if (playing && player.isPlaying) lastGoodPositionMs = pos / 1_000
            emit(Status(pos, playing))
            val durationUs = lastPlan?.durationUs ?: 0L
            when (val action = stalls.tick(System.currentTimeMillis(), playing, pos, durationUs, player.playbackState == Player.STATE_BUFFERING)) {
                // Rebuilding restarts the load, so a player that is merely buffering gets a longer grace (see StallDetector).
                // A seek alone can leave the graph frozen (androidx/media#3541): rebuild the pipeline a little past
                // the stuck point instead, so it starts fresh with a real frame on screen.
                is StallDetector.Action.Reseek -> lastPlan?.let { plan ->
                    build(plan, action.positionUs / 1_000)
                    player.play()
                }
                is StallDetector.Action.GiveUp -> {
                    player.pause()
                    onProblem("Preview got stuck here. Tap play to continue.")
                }
                StallDetector.Action.None -> Unit
            }
            delay(if (playing) 16 else 100)
        }
    }

    fun release() {
        cancelPending()
        player.release()
    }

    companion object {
        /** CompositionPlayer supports one video sequence + one audio sequence today (Media3 1.11). */
        const val PREVIEW_AUDIO_LANES = 1
        private const val REBUILD_DEBOUNCE_MS = 150L
        private const val REBUILD_RECHECK_MS = 100L
        private const val BUILD_TIMEOUT_MS = 6_000L
    }
}
