package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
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

    val player: CompositionPlayer = CompositionPlayer.Builder(context.applicationContext).build()

    private var lastPlan: RenderPlan? = null

    /** Rebuild the preview after an edit, keeping the playhead where it was. */
    fun setPlan(plan: RenderPlan) {
        if (plan == lastPlan) return
        lastPlan = plan
        val position = player.currentPosition
        val composition = CompositionFactory.build(plan, maxAudioLanes = PREVIEW_AUDIO_LANES, resolveUri = resolveUri)
        if (composition == null) {
            player.stop()
            player.seekTo(0)
            return
        }
        player.setComposition(composition)
        player.prepare()
        player.seekTo(position.coerceAtMost(plan.durationUs / 1_000))
    }

    fun play() = player.play()
    fun pause() = player.pause()
    fun togglePlay() = if (player.isPlaying) player.pause() else player.play()

    /** Seek to a timeline position; callers snap [timeUs] to a frame first via FrameRate.snap. */
    fun seekTo(timeUs: Long) = player.seekTo(timeUs / 1_000)

    val isPlaying: Boolean get() = player.isPlaying
    val positionUs: Long get() = player.currentPosition * 1_000

    /** Playhead position while playing, for the timeline's moving playhead (~60 Hz). */
    fun positionUpdates(): Flow<Long> = flow {
        while (true) {
            emit(positionUs)
            delay(if (player.playbackState == Player.STATE_READY && player.isPlaying) 16 else 100)
        }
    }

    fun release() = player.release()

    companion object {
        /** CompositionPlayer supports one video sequence + one audio sequence today (Media3 1.11). */
        const val PREVIEW_AUDIO_LANES = 1
    }
}
