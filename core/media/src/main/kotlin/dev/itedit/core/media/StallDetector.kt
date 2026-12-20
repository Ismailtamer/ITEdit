package dev.itedit.core.media

/**
 * Notices when the preview should be playing but its clock has stopped moving.
 *
 * Media3's CompositionPlayer can freeze for good near a clip boundary while still reporting that it plays
 * (androidx/media#3452, #3019). A seek a little past the stuck point gets it going again, so on a stall this
 * asks for [Action.Reseek] up to [maxNudges] times, each one a bit further ahead, then gives up.
 * Pure logic: the caller feeds it one [tick] per position poll.
 */
class StallDetector(
    private val stallAfterMs: Long = 1_000,
    private val bufferingStallAfterMs: Long = 8_000,
    private val maxNudges: Int = 3,
    private val nudgeStepUs: Long = 100_000,
) {
    sealed interface Action {
        data object None : Action
        data class Reseek(val positionUs: Long) : Action
        data class GiveUp(val positionUs: Long) : Action
    }

    private var lastPositionUs = Long.MIN_VALUE
    private var stillSinceMs = 0L
    private var nudges = 0
    private var nudgedToUs = Long.MIN_VALUE

    /** [buffering]: the player is still preparing the next item (big photo, depth layers). That is slow, not frozen. */
    fun tick(nowMs: Long, wantsToPlay: Boolean, positionUs: Long, durationUs: Long, buffering: Boolean = false): Action {
        if (!wantsToPlay || positionUs >= durationUs - nudgeStepUs) {
            reset()
            return Action.None
        }
        if (positionUs != lastPositionUs) {
            lastPositionUs = positionUs
            stillSinceMs = nowMs
            // Real progress well past the last nudge: the player recovered, start counting afresh.
            if (positionUs > nudgedToUs + RECOVERED_US) nudges = 0
            return Action.None
        }
        if (nowMs - stillSinceMs < (if (buffering) bufferingStallAfterMs else stallAfterMs)) return Action.None
        stillSinceMs = nowMs
        if (nudges >= maxNudges) {
            reset()
            return Action.GiveUp(positionUs)
        }
        nudges++
        nudgedToUs = (positionUs + nudges * nudgeStepUs).coerceAtMost(durationUs)
        return Action.Reseek(nudgedToUs)
    }

    fun reset() {
        lastPositionUs = Long.MIN_VALUE
        nudges = 0
        nudgedToUs = Long.MIN_VALUE
    }

    private companion object {
        const val RECOVERED_US = 500_000L
    }
}
