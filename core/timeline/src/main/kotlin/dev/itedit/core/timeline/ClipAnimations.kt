package dev.itedit.core.timeline

/** When a clip animation plays: entering, leaving, or looping for the whole clip. */
enum class AnimPhase { IN, OUT, LOOP }

/** One-tap clip motion presets (CapCut-style In / Out / Loop). They are written as ordinary keyframes. */
enum class ClipAnim(val label: String, val phase: AnimPhase) {
    FADE_IN("Fade in", AnimPhase.IN),
    ZOOM_IN("Zoom in", AnimPhase.IN),
    POP_IN("Pop", AnimPhase.IN),
    SPIN_IN("Spin in", AnimPhase.IN),
    SLIDE_IN_LEFT("Slide from left", AnimPhase.IN),
    SLIDE_IN_RIGHT("Slide from right", AnimPhase.IN),
    SLIDE_IN_UP("Slide from top", AnimPhase.IN),
    SLIDE_IN_DOWN("Slide from bottom", AnimPhase.IN),
    FADE_OUT("Fade out", AnimPhase.OUT),
    ZOOM_OUT("Zoom out", AnimPhase.OUT),
    SHRINK_OUT("Shrink", AnimPhase.OUT),
    SPIN_OUT("Spin out", AnimPhase.OUT),
    SLIDE_OUT_LEFT("Slide to left", AnimPhase.OUT),
    SLIDE_OUT_RIGHT("Slide to right", AnimPhase.OUT),
    SLIDE_OUT_UP("Slide to top", AnimPhase.OUT),
    SLIDE_OUT_DOWN("Slide to bottom", AnimPhase.OUT),
    PULSE("Pulse", AnimPhase.LOOP),
    SWAY("Sway", AnimPhase.LOOP),
    FLOAT("Float", AnimPhase.LOOP),
    SPIN_LOOP("Spin", AnimPhase.LOOP),
}

/**
 * Writes [ClipAnim] presets as keyframes on a clip's transform props, relative to each prop's static value. In and Out
 * only replace the keys inside their own window, so one clip can have both; Loop replaces the keys of the props it uses.
 * Pure: returns a new [Clip].
 */
object ClipAnimations {
    const val DEFAULT_US = 500_000L
    const val LOOP_PERIOD_US = 1_000_000L

    private const val SLIDE = 1.2f

    /** Props and their value at the outside edge of the motion, as `base -> outside`. */
    private fun edge(anim: ClipAnim): List<Pair<Prop, (Float) -> Float>> = when (anim) {
        ClipAnim.FADE_IN, ClipAnim.FADE_OUT -> listOf(Prop.OPACITY to { _ -> 0f })
        ClipAnim.ZOOM_IN -> listOf(Prop.SCALE to { b -> b * 0.5f }, Prop.OPACITY to { _ -> 0f })
        ClipAnim.ZOOM_OUT -> listOf(Prop.SCALE to { b -> b * 1.6f }, Prop.OPACITY to { _ -> 0f })
        ClipAnim.POP_IN, ClipAnim.SHRINK_OUT -> listOf(Prop.SCALE to { _ -> 0.1f })
        ClipAnim.SPIN_IN -> listOf(Prop.ROTATION to { b -> b - 180f }, Prop.SCALE to { b -> b * 0.4f }, Prop.OPACITY to { _ -> 0f })
        ClipAnim.SPIN_OUT -> listOf(Prop.ROTATION to { b -> b + 180f }, Prop.SCALE to { b -> b * 0.4f }, Prop.OPACITY to { _ -> 0f })
        ClipAnim.SLIDE_IN_LEFT, ClipAnim.SLIDE_OUT_LEFT -> listOf(Prop.X to { b -> b - SLIDE })
        ClipAnim.SLIDE_IN_RIGHT, ClipAnim.SLIDE_OUT_RIGHT -> listOf(Prop.X to { b -> b + SLIDE })
        ClipAnim.SLIDE_IN_UP, ClipAnim.SLIDE_OUT_UP -> listOf(Prop.Y to { b -> b - SLIDE })
        ClipAnim.SLIDE_IN_DOWN, ClipAnim.SLIDE_OUT_DOWN -> listOf(Prop.Y to { b -> b + SLIDE })
        else -> emptyList()
    }

    /** Loop motion: prop, then the offset (or factor for scale) at the peak. */
    private fun loop(anim: ClipAnim): Pair<Prop, (Float) -> Float>? = when (anim) {
        ClipAnim.PULSE -> Prop.SCALE to { b -> b * 1.08f }
        ClipAnim.SWAY -> Prop.ROTATION to { b -> b + 4f }
        ClipAnim.FLOAT -> Prop.Y to { b -> b - 0.03f }
        else -> null
    }

    /** Source-time length of [lenUs] of timeline time on this clip (speed-aware, using the clip's average speed). */
    private fun srcLen(clip: Clip, lenUs: Long): Long =
        if (clip.durationUs <= 0) lenUs else (lenUs.toDouble() * clip.sourceDurationUs / clip.durationUs).toLong()

    private fun windowOf(clip: Clip, phase: AnimPhase, lenUs: Long): LongRange {
        val len = srcLen(clip, lenUs).coerceAtMost(clip.sourceDurationUs / 2).coerceAtLeast(1)
        return if (phase == AnimPhase.IN) clip.sourceStartUs..(clip.sourceStartUs + len) else (clip.sourceEndUs - len)..clip.sourceEndUs
    }

    fun apply(clip: Clip, anim: ClipAnim, lenUs: Long = DEFAULT_US): Clip {
        require(lenUs > 0) { "Animation length must be positive" }
        if (clip.sourceDurationUs <= 0) return clip
        val cleared = clear(clip, anim.phase, lenUs)
        val start = clip.sourceStartUs
        val end = clip.sourceEndUs
        var props = cleared.props
        when (anim.phase) {
            AnimPhase.IN, AnimPhase.OUT -> {
                val isIn = anim.phase == AnimPhase.IN
                val w = windowOf(clip, anim.phase, lenUs)
                val e = if (isIn) Easing.EASE_OUT else Easing.EASE_IN
                for ((p, outside) in edge(anim)) {
                    val a = props.get(p)
                    val base = a.value
                    val out = outside(base).coerceIn(p.min, p.max)
                    val keys = a.keys + listOfNotNull(
                        Keyframe(w.first, if (isIn) out else base, e),
                        if (anim == ClipAnim.POP_IN) Keyframe(w.first + (w.last - w.first) * 7 / 10, (base * 1.12f).coerceIn(p.min, p.max), Easing.EASE_IN_OUT) else null,
                        Keyframe(w.last, if (isIn) base else out, e),
                    )
                    props = props.with(p, a.copy(keys = keys.sortedBy { it.sourceUs }.distinctBy { it.sourceUs }))
                }
            }
            AnimPhase.LOOP -> {
                if (anim == ClipAnim.SPIN_LOOP) {
                    val a = props.rotation
                    props = props.with(Prop.ROTATION, a.copy(keys = listOf(
                        Keyframe(start, a.value, Easing.LINEAR),
                        Keyframe(end, (a.value + 360f).coerceAtMost(Prop.ROTATION.max), Easing.LINEAR),
                    )))
                } else {
                    val period = srcLen(clip, LOOP_PERIOD_US).coerceAtLeast(2)
                    val (p, peak) = loop(anim)!!
                    val a = props.get(p)
                    val keys = ArrayList<Keyframe>()
                    var t = start
                    var up = false
                    while (t < end) {
                        keys += Keyframe(t, if (up) peak(a.value).coerceIn(p.min, p.max) else a.value, Easing.EASE_IN_OUT)
                        up = !up
                        t += period / 2
                    }
                    keys += Keyframe(end, a.value, Easing.EASE_IN_OUT)
                    props = props.with(p, a.copy(keys = keys.distinctBy { it.sourceUs }))
                }
            }
        }
        return clip.copy(props = props)
    }

    /**
     * Removes the keys of every preset in [phase]: for In and Out only those inside that phase's window of [lenUs],
     * for Loop all keys of the props loops use.
     */
    fun clear(clip: Clip, phase: AnimPhase, lenUs: Long = DEFAULT_US): Clip {
        val touched = ClipAnim.entries.filter { it.phase == phase }.flatMap { a ->
            if (phase == AnimPhase.LOOP) listOfNotNull(loop(a)?.first) + if (a == ClipAnim.SPIN_LOOP) listOf(Prop.ROTATION) else emptyList()
            else edge(a).map { it.first }
        }.toSet()
        val w = if (phase == AnimPhase.LOOP) null else windowOf(clip, phase, lenUs)
        var props = clip.props
        for (p in touched) {
            val a = props.get(p)
            props = props.with(p, a.copy(keys = if (w == null) emptyList() else a.keys.filter { it.sourceUs !in w }))
        }
        return clip.copy(props = props)
    }
}
