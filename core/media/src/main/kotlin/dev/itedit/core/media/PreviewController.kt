package dev.itedit.core.media

import android.content.Context
import android.net.Uri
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
import kotlinx.coroutines.flow.flow

/**
 * Owns the preview [CompositionPlayer]. Create and use it on the main thread only (Media3 requirement).
 * The editor UI renders [player] with media3-ui-compose `PlayerSurface`.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class)
class PreviewController(context: Context, private val resolveUri: (String) -> Uri = Uri::parse) {

    /** Multi-input video graph so picture-in-picture layers (P2-05) preview like they export. */
    val player: CompositionPlayer = CompositionPlayer.Builder(context.applicationContext)
        .setVideoGraphFactory(MultipleInputVideoGraph.Factory())
        .build()
    private val luts = LutLibrary(context)

    /** Called on the main thread with a short, readable reason when the preview fails or stalls for good. */
    var onProblem: (String) -> Unit = {}

    private var lastPlan: RenderPlan? = null
    private val stalls = StallDetector()

    /** Where the preview last played without trouble; an error rebuild resumes from here. */
    private var lastGoodPositionMs = 0L

    /** One rebuild per tap on play, so a file that always fails can't loop error -> rebuild -> error. */
    private var rebuiltAfterError = false

    /** False for an empty timeline: there is nothing to prepare or play. */
    private var hasComposition = false

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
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
        })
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
        if (plan == lastPlan) return
        lastPlan = plan
        stalls.reset()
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
        if (!hasComposition) return
        rebuiltAfterError = false
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun pause() = player.pause()

    /** Uses playWhenReady, not isPlaying: while the preview buffers, isPlaying is false but a tap should pause. */
    fun togglePlay() = if (wantsToPlay) pause() else play()

    /** True from a tap on play until pause or the end, including short buffering pauses. */
    val wantsToPlay: Boolean
        get() = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE

    /** Seek to a timeline position; callers snap [timeUs] to a frame first via FrameRate.snap. */
    fun seekTo(timeUs: Long) {
        lastGoodPositionMs = timeUs / 1_000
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
            val playing = wantsToPlay
            val pos = positionUs
            if (playing && player.isPlaying) lastGoodPositionMs = pos / 1_000
            emit(Status(pos, playing))
            val durationUs = lastPlan?.durationUs ?: 0L
            when (val action = stalls.tick(System.currentTimeMillis(), playing, pos, durationUs)) {
                is StallDetector.Action.Reseek -> player.seekTo(action.positionUs / 1_000)
                is StallDetector.Action.GiveUp -> {
                    player.pause()
                    onProblem("Preview got stuck here. Tap play to continue.")
                }
                StallDetector.Action.None -> Unit
            }
            delay(if (playing) 16 else 100)
        }
    }

    fun release() = player.release()

    companion object {
        /** CompositionPlayer supports one video sequence + one audio sequence today (Media3 1.11). */
        const val PREVIEW_AUDIO_LANES = 1
    }
}
