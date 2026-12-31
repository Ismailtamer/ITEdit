package dev.itedit.core.timeline

/**
 * Pure, immutable edit operations. Every function returns a new [Timeline] and never mutates.
 * Undo/redo is therefore just a stack of Timeline snapshots (or of [EditCommand]s).
 *
 * Rules enforced here (see CLAUDE.md "Timeline invariants"):
 *  - All cut points are snapped to frame boundaries of [Timeline.frameRate].
 *  - Locked tracks are never modified.
 *  - Clips on one track never overlap.
 *  - With ripple on, a length change at time T shifts every clip that starts at or after T
 *    on every *unlocked* track by the same delta, so audio/overlays stay in sync.
 */
object Edits {

    fun split(timeline: Timeline, clipId: String, atUs: Long, newClipId: String): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val cut = timeline.frameRate.snap(atUs)
        if (cut <= clip.startUs || cut >= clip.endUs) {
            throw EditException("Split point $cut is outside clip ${clip.id} [${clip.startUs}, ${clip.endUs})")
        }
        // At non-1x speeds the cut lands within a few microseconds of [cut]; the right part starts where the left
        // ends, so the pair covers exactly the original span.
        val srcCut = clip.sourceAt(cut)
        if (srcCut <= clip.sourceStartUs || srcCut >= clip.sourceEndUs) throw EditException("Split point too close to clip edge")
        val left = clip.copy(sourceEndUs = srcCut)
        val right = clip.copy(id = newClipId, startUs = left.endUs, sourceStartUs = srcCut)
        return timeline.replaceTrack(track.copy(clips = track.clips.flatMap { if (it.id == clipId) listOf(left, right) else listOf(it) }))
    }

    /** Move the clip's in-point. Positive [deltaUs] (timeline time) shortens the clip from the head. */
    fun trimStart(timeline: Timeline, clipId: String, deltaUs: Long): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val d = snapDelta(timeline, deltaUs)
        val newSourceStart = clip.sourceFor(clip.startUs + d)
        if (newSourceStart < 0 || newSourceStart >= clip.sourceEndUs) throw EditException("Trim out of range")
        val trimmed = clip.copy(sourceStartUs = newSourceStart)
        if (trimmed.durationUs <= 0) throw EditException("Trim out of range")
        val change = trimmed.durationUs - clip.durationUs
        return if (timeline.rippleEnabled) {
            // Head trim with ripple: clip stays anchored at its start, downstream moves by the length change.
            val t = timeline.replaceClip(track, trimmed)
            ripple(t, afterUs = clip.endUs, deltaUs = change, excludeClipId = clip.id)
        } else {
            val placed = trimmed.copy(startUs = clip.endUs - trimmed.durationUs)
            checkNoOverlap(track, placed)
            timeline.replaceClip(track, placed)
        }
    }

    /** Move the clip's out-point. Negative [deltaUs] (timeline time) shortens the clip from the tail. */
    fun trimEnd(timeline: Timeline, clipId: String, deltaUs: Long): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val d = snapDelta(timeline, deltaUs)
        val newSourceEnd = clip.sourceFor(clip.endUs + d)
        if (newSourceEnd <= clip.sourceStartUs) throw EditException("Trim out of range")
        val trimmed = clip.copy(sourceEndUs = newSourceEnd)
        if (trimmed.durationUs <= 0) throw EditException("Trim out of range")
        val change = trimmed.durationUs - clip.durationUs
        return if (timeline.rippleEnabled) {
            ripple(timeline.replaceClip(track, trimmed), afterUs = clip.endUs, deltaUs = change, excludeClipId = clip.id)
        } else {
            checkNoOverlap(track, trimmed)
            timeline.replaceClip(track, trimmed)
        }
    }

    /** The clip that starts exactly where [clipId] ends on its track, if any. */
    fun nextAdjacent(timeline: Timeline, clipId: String): Clip? {
        val (track, clip) = timeline.findClip(clipId)
        return track.clips.firstOrNull { it.id != clip.id && it.startUs == clip.endUs }
    }

    /** Sets or clears the transition after [clipId]: into the next clip, or out to black when none follows. */
    fun setTransition(timeline: Timeline, clipId: String, transition: Transition?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(transitionOut = transition))
    }

    /** The clip ending exactly where [clipId] starts, on the same track. */
    fun previousAdjacent(timeline: Timeline, clipId: String): Clip? {
        val (track, clip) = timeline.findClip(clipId)
        return track.clips.firstOrNull { it.id != clip.id && it.endUs == clip.startUs }
    }

    /** Sets or clears the head transition (in from black) of [clipId] (N-34). */
    fun setHeadTransition(timeline: Timeline, clipId: String, transition: Transition?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(transitionHead = transition))
    }

    /**
     * Puts [transition] on every cut of [clipId]'s track (N-34): each clip with a clip right after it. Clips with
     * nothing after keep their tail transition; null clears every cut.
     */
    fun setTransitionAllCuts(timeline: Timeline, clipId: String, transition: Transition?): Timeline {
        val (track, _) = timeline.findClip(clipId)
        requireUnlocked(track)
        val starts = track.clips.map { it.startUs }.toSet()
        val next = track.copy(clips = track.clips.map { if (it.endUs in starts) it.copy(transitionOut = transition) else it })
        return timeline.copy(tracks = timeline.tracks.map { if (it.id == track.id) next else it })
    }

    /** Replaces a clip's fades, EQ and ducking. Fades are capped so in + out fit the clip. */
    fun setAudioFx(timeline: Timeline, clipId: String, fx: AudioFx): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val fadeIn = fx.fadeInUs.coerceAtMost(clip.durationUs)
        val fadeOut = fx.fadeOutUs.coerceAtMost(clip.durationUs - fadeIn)
        return timeline.replaceClip(track, clip.copy(audio = fx.copy(fadeInUs = fadeIn, fadeOutUs = fadeOut)))
    }

    /** Sets or clears a clip's chroma key. */
    fun setChromaKey(timeline: Timeline, clipId: String, key: ChromaKey?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(chromaKey = key))
    }

    /** Text/watermark removal areas (P3-08b); null or empty removes them. */
    fun setErase(timeline: Timeline, clipId: String, erase: Erase?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(erase = erase?.takeUnless { it.isEmpty }))
    }

    /** Face retouch (N-44); null removes it. */
    fun setRetouch(timeline: Timeline, clipId: String, retouch: Retouch?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (retouch != null && track.kind != TrackKind.VIDEO && track.kind != TrackKind.OVERLAY) throw EditException("Retouch works on picture clips")
        return timeline.replaceClip(track, clip.copy(retouch = retouch))
    }

    /** AI background removal (N-09); null removes it. */
    fun setCutout(timeline: Timeline, clipId: String, cutout: Cutout?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (cutout != null && track.kind != TrackKind.VIDEO && track.kind != TrackKind.OVERLAY) throw EditException("Cutout works on picture clips")
        return timeline.replaceClip(track, clip.copy(cutout = cutout))
    }

    /** Cinematic focus; null removes it. */
    fun setFocus(timeline: Timeline, clipId: String, focus: Focus?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (focus != null && track.kind != TrackKind.VIDEO && track.kind != TrackKind.OVERLAY) throw EditException("Focus works on picture clips")
        return timeline.replaceClip(track, clip.copy(focus = focus))
    }

    /**
     * Pins a layer to a tracked subject (N-10): replaces its X and Y keyframes so it follows [samples]. The layer
     * keeps its offset from the subject at the first sample. [yDown] is true for text and sticker layers.
     */
    fun pinToTrack(timeline: Timeline, clipId: String, samples: List<TrackSample>, yDown: Boolean): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (samples.size < 2) throw EditException("Nothing was tracked")
        val (x, y) = Tracking.keys(clip, samples, yDown)
        return timeline.replaceClip(track, clip.copy(props = clip.props.copy(x = x, y = y)))
    }

    /** Blend mode for a layer clip (P2-05d); main-track and audio clips have nothing under them to blend with. */
    fun setBlend(timeline: Timeline, clipId: String, mode: BlendMode): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (track.kind != TrackKind.OVERLAY) throw EditException("Blend modes work on overlay layers")
        return timeline.replaceClip(track, clip.copy(blend = mode))
    }

    /** Sets a clip's photo motion (P3-07): Ken Burns, parallax or subject zoom, at most one; all null clears it. */
    fun setMotion(timeline: Timeline, clipId: String, kenBurns: KenBurns?, parallax: Parallax?, subjectZoom: SubjectZoom? = null): Timeline {
        require(listOfNotNull(kenBurns, parallax, subjectZoom).size <= 1) { "Photo motions can't be combined" }
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(kenBurns = kenBurns, parallax = parallax, subjectZoom = subjectZoom))
    }

    /**
     * Sets or clears the background canvas (N-07) of [clipId], or with [wholeTrack] of every clip on its track.
     * Only main-track (VIDEO) clips have a canvas: layers keep their own shape.
     */
    fun setCanvas(timeline: Timeline, clipId: String, canvas: Canvas?, wholeTrack: Boolean = false): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (track.kind != TrackKind.VIDEO) throw EditException("Canvas is for main-track clips")
        val ids = if (wholeTrack) track.clips.map { it.id }.toSet() else setOf(clip.id)
        val next = track.copy(clips = track.clips.map { if (it.id in ids) it.copy(canvas = canvas) else it })
        return timeline.copy(tracks = timeline.tracks.map { if (it.id == track.id) next else it })
    }

    /** Replaces the extra masks stacked on [clipId]'s first mask (N-30); at most [Mask.MAX_EXTRA]. */
    fun setExtraMasks(timeline: Timeline, clipId: String, masks: List<Mask>): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (masks.isNotEmpty() && clip.mask == null) throw EditException("Add a first mask before stacking more")
        if (masks.size > Mask.MAX_EXTRA) throw EditException("Up to ${Mask.MAX_EXTRA + 1} masks per clip")
        return timeline.replaceClip(track, clip.copy(extraMasks = masks))
    }

    /** Sets or clears a clip's shape mask (P2-12). */
    fun setMask(timeline: Timeline, clipId: String, mask: Mask?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        // Removing the mask drops its keyframes too.
        val more = if (mask == null) clip.props.more.filterKeys { it.group != PropGroup.MASK } else clip.props.more
        // Extra masks only make sense on top of a first one.
        val extra = if (mask == null) emptyList() else clip.extraMasks
        return timeline.replaceClip(track, clip.copy(mask = mask, extraMasks = extra, props = clip.props.copy(more = more)))
    }

    /** Turns [kind] on (at [intensity]) or updates its intensity; null [intensity] removes it. One of each kind. */
    fun setEffect(timeline: Timeline, clipId: String, kind: EffectKind, intensity: Float?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val others = clip.effects.filter { it.kind != kind }
        val next = if (intensity == null) others else {
            val e = ClipEffect(kind, intensity.coerceIn(0f, 1f))
            val i = clip.effects.indexOfFirst { it.kind == kind }
            if (i < 0) clip.effects + e else clip.effects.toMutableList().also { it[i] = e }
        }
        return timeline.replaceClip(track, clip.copy(effects = next))
    }

    /** Effect stack (P2-14): add [kind] on top of the stack (applied last). */
    fun addEffect(timeline: Timeline, clipId: String, kind: EffectKind, intensity: Float = 0.6f): Timeline =
        updateEffects(timeline, clipId) { it + ClipEffect(kind, intensity.coerceIn(0f, 1f)) }

    /** Adds an imported community effect [pack] with its sliders at [args] (0..1 each). */
    fun addCustomEffect(timeline: Timeline, clipId: String, pack: String, args: List<Float>): Timeline =
        updateEffects(timeline, clipId) { it + ClipEffect(EffectKind.CUSTOM, 0.8f, pack = pack, args = args) }

    /** Changes the effect at [index]; null arguments keep the current value. */
    fun updateEffect(
        timeline: Timeline, clipId: String, index: Int, intensity: Float? = null, enabled: Boolean? = null,
        speed: Float? = null, size: Float? = null, angle: Float? = null, color: Int? = null, args: List<Float>? = null,
    ): Timeline =
        updateEffects(timeline, clipId) { list ->
            val e = list.getOrNull(index) ?: throw EditException("No effect $index")
            list.toMutableList().also {
                it[index] = e.copy(
                    intensity = intensity?.coerceIn(0f, 1f) ?: e.intensity, enabled = enabled ?: e.enabled,
                    speed = speed?.coerceIn(0.1f, 5f) ?: e.speed, size = size?.coerceIn(0f, 1f) ?: e.size,
                    angle = angle?.coerceIn(-360f, 360f) ?: e.angle, color = color ?: e.color,
                    args = args?.map { it.coerceIn(0f, 1f) }?.take(4) ?: e.args,
                )
            }
        }

    fun setEffects(timeline: Timeline, clipId: String, effects: List<ClipEffect>): Timeline =
        updateEffects(timeline, clipId) { effects }

    fun removeEffect(timeline: Timeline, clipId: String, index: Int): Timeline =
        updateEffects(timeline, clipId) { list -> list.filterIndexed { i, _ -> i != index } }

    /** Moves the effect at [from] to position [to] in the stack. */
    fun moveEffect(timeline: Timeline, clipId: String, from: Int, to: Int): Timeline =
        updateEffects(timeline, clipId) { list ->
            if (from !in list.indices) throw EditException("No effect $from")
            list.toMutableList().also { it.add(to.coerceIn(0, list.lastIndex), it.removeAt(from)) }
        }

    private fun updateEffects(timeline: Timeline, clipId: String, change: (List<ClipEffect>) -> List<ClipEffect>): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(effects = change(clip.effects)))
    }

    /** Replace a clip's color grade. Length and position do not change. */
    fun setColor(timeline: Timeline, clipId: String, color: ColorAdjust): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(color = color))
    }

    /**
     * Change a clip's speed. Its source range stays; its timeline length changes, rippling later clips when
     * ripple is on. A new, unanchored ramp is stretched over the clip's current source range.
     */
    fun setSpeed(timeline: Timeline, clipId: String, speed: Speed): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val sped = clip.copy(speed = speed.anchoredTo(clip.sourceStartUs, clip.sourceEndUs))
        // Snap the new length down to whole frames by dropping a little source from the tail, so the clip end
        // and everything rippled after it stay on the frame grid.
        val fr = timeline.frameRate
        val frames = fr.frameAt(sped.durationUs)
        if (frames < 1) throw EditException("Speed too high for this clip")
        val snappedEnd = sped.sourceFor(clip.startUs + fr.timeOfFrame(frames)).coerceIn(clip.sourceStartUs + 1, clip.sourceEndUs)
        val changed = sped.copy(sourceEndUs = snappedEnd)
        val change = changed.durationUs - clip.durationUs
        return if (timeline.rippleEnabled) {
            ripple(timeline.replaceClip(track, changed), afterUs = clip.endUs, deltaUs = change, excludeClipId = clip.id)
        } else {
            checkNoOverlap(track, changed)
            timeline.replaceClip(track, changed)
        }
    }

    /**
     * Place a clip that has no source media (subtitle cue, text) at an exact span, snapped to frames.
     * Never ripples: retiming one caption must not move anything else.
     */
    fun setSpan(timeline: Timeline, clipId: String, startUs: Long, endUs: Long): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val start = timeline.frameRate.snap(startUs)
        val end = timeline.frameRate.snap(endUs)
        if (start < 0 || end <= start) throw EditException("Span must be at least one frame and not before 0")
        val placed = clip.copy(startUs = start, sourceStartUs = 0, sourceEndUs = end - start)
        checkNoOverlap(track, placed)
        return timeline.replaceClip(track, placed)
    }

    /**
     * Slip: moves the footage inside the clip by [frames] (positive = later footage) without changing the clip's
     * place or length. Stops at the start of the media or at its end ([availableUs] = the media's full length).
     * Keyframes stay with the footage.
     */
    fun slip(timeline: Timeline, clipId: String, frames: Int, availableUs: (mediaId: String) -> Long = { Long.MAX_VALUE }): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (frames == 0) return timeline
        val span = timeline.frameRate.timeOfFrame(kotlin.math.abs(frames).toLong()) * clip.sourceDurationUs.toDouble() / clip.durationUs.coerceAtLeast(1)
        val wanted = Math.round(span) * if (frames < 0) -1 else 1
        val d = wanted.coerceIn(-clip.sourceStartUs, (availableUs(clip.mediaId) - clip.sourceEndUs).coerceAtLeast(0))
        if (d == 0L) throw EditException(if (frames > 0) "No more footage after this clip to slip into" else "No more footage before this clip to slip into")
        return timeline.replaceClip(track, clip.copy(sourceStartUs = clip.sourceStartUs + d, sourceEndUs = clip.sourceEndUs + d))
    }

    /** Applies an In / Out / Loop motion preset to [clipId] as keyframes ([ClipAnimations]); null clears [phase]. */
    fun setClipAnimation(timeline: Timeline, clipId: String, phase: AnimPhase, anim: ClipAnim?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, if (anim == null) ClipAnimations.clear(clip, phase) else ClipAnimations.apply(clip, anim))
    }

    /**
     * Sets [prop] at timeline time [atUs] (the playhead). With keyframes, updates or adds the one there;
     * without, changes the static value. Values are clamped to the property's range.
     */
    fun setProp(timeline: Timeline, clipId: String, prop: Prop, atUs: Long, value: Float): Timeline =
        updateAnimated(timeline, clipId, prop) { clip, a -> a.set(clip.sourceAt(atUs), value.coerceIn(prop.min, prop.max), halfFrame(timeline)) }

    /** Adds a keyframe for [prop] at the playhead holding its current value, or removes the keyframe there. */
    fun toggleKeyframe(timeline: Timeline, clipId: String, prop: Prop, atUs: Long): Timeline =
        updateAnimated(timeline, clipId, prop) { clip, a -> a.toggleKeyframe(clip.sourceAt(atUs), halfFrame(timeline)) }

    fun setEasing(timeline: Timeline, clipId: String, prop: Prop, atUs: Long, easing: Easing): Timeline =
        updateAnimated(timeline, clipId, prop) { clip, a -> a.setEasing(clip.sourceAt(atUs), easing, halfFrame(timeline)) }

    /** Custom Bezier easing for the keyframe of [prop] at the playhead (P2-13); null returns to the preset. */
    fun setCurve(timeline: Timeline, clipId: String, prop: Prop, atUs: Long, curve: Bezier?): Timeline =
        updateAnimated(timeline, clipId, prop) { clip, a -> a.setCurve(clip.sourceAt(atUs), curve, halfFrame(timeline)) }

    /**
     * Quick-action keyframe (P3-06b, like VN's one-tap Keyframe): if any of position, scale, rotation or opacity has a
     * keyframe at the playhead, removes them all there; otherwise adds one for each, holding the current values.
     */
    fun toggleTransformKeyframes(timeline: Timeline, clipId: String, atUs: Long): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val src = clip.sourceAt(atUs)
        val tol = halfFrame(timeline)
        val props = listOf(Prop.X, Prop.Y, Prop.SCALE, Prop.ROTATION, Prop.OPACITY)
        val has = props.any { p -> clip.animated(p).keys.any { kotlin.math.abs(it.sourceUs - src) <= tol } }
        val next = props.fold(clip) { c, p ->
            val a = c.animated(p)
            val hasHere = a.keys.any { kotlin.math.abs(it.sourceUs - src) <= tol }
            if (has == hasHere) c.withAnimated(p, a.toggleKeyframe(src, tol)) else c
        }
        return timeline.replaceClip(track, next)
    }

    /**
     * Quick actions "Delete left" / "Delete right" (P3-06b): cuts the clip at the playhead and drops the part before
     * ([keepRight]) or after it. Ripples like a trim.
     */
    fun trimToPlayhead(timeline: Timeline, clipId: String, atUs: Long, keepRight: Boolean): Timeline {
        val (_, clip) = timeline.findClip(clipId)
        val cut = timeline.frameRate.snap(atUs)
        if (cut <= clip.startUs || cut >= clip.endUs) throw EditException("Move the playhead inside the clip first")
        return if (keepRight) trimStart(timeline, clipId, cut - clip.startUs) else trimEnd(timeline, clipId, cut - clip.endUs)
    }

    /**
     * Quick actions "Lane up/down" (P3-06b): the nearest unlocked lane above ([up]) or below of the same kind with
     * room for [clipId] at its time, or null if there is none. Move there with [move].
     */
    fun neighbourLane(timeline: Timeline, clipId: String, up: Boolean): String? {
        val (track, clip) = timeline.findClip(clipId)
        val i = timeline.tracks.indexOf(track)
        val order = if (up) (i - 1 downTo 0) else (i + 1 until timeline.tracks.size)
        return order.map { timeline.tracks[it] }.firstOrNull { t ->
            t.kind == track.kind && !t.locked && t.clips.none { it.startUs < clip.endUs && clip.startUs < it.endUs }
        }?.id
    }

    /**
     * Spot effect: puts a muted copy of [clipId] on a new overlay lane above, cut to a soft circle in the middle and
     * blurred, pixelated or magnified, so a region of the picture is blurred, mosaicked or magnified. Move and
     * resize the circle with the mask tools.
     */
    fun addSpot(timeline: Timeline, clipId: String, kind: SpotKind, newClipId: String, newTrackId: String): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        if (track.kind != TrackKind.VIDEO && track.kind != TrackKind.OVERLAY) throw EditException("Spot effects work on picture clips")
        val withLane = addTrack(timeline, TrackKind.OVERLAY, newTrackId)
        val lane = withLane.track(newTrackId).copy(muted = true)
        val spot = clip.copy(
            id = newClipId, linkId = null, anchorId = null, transitionOut = null, transitionHead = null,
            mask = Mask(MaskShape.CIRCLE, width = if (kind == SpotKind.MAGNIFIER) 0.25f else 0.4f, height = if (kind == SpotKind.MAGNIFIER) 0.25f else 0.4f, feather = 0.15f),
            extraMasks = emptyList(),
            effects = when (kind) {
                SpotKind.BLUR -> clip.effects + ClipEffect(EffectKind.BLUR, 0.8f)
                SpotKind.MOSAIC -> clip.effects + ClipEffect(EffectKind.PIXELATE, 0.8f)
                SpotKind.MAGNIFIER -> clip.effects
            },
            props = if (kind == SpotKind.MAGNIFIER) clip.props.copy(scale = Animated(2f)) else clip.props,
        )
        return withLane.replaceTrack(lane.copy(clips = listOf(spot)))
    }

    /**
     * Quick action "Replace" (P3-06b): the clip plays [mediaId] from its start instead, keeping its place, length,
     * speed, look and effects. When the new file is shorter ([availableUs] of source), the clip is trimmed to fit.
     */
    fun replaceSource(timeline: Timeline, clipId: String, mediaId: String, availableUs: Long): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (availableUs <= 0) throw EditException("That file has no length")
        val len = clip.sourceEndUs - clip.sourceStartUs
        val swapped = clip.copy(mediaId = mediaId, sourceStartUs = 0, sourceEndUs = len)
        val t = timeline.replaceClip(track, swapped)
        if (availableUs >= len) return t
        return trimEnd(t, clipId, swapped.timelineAt(availableUs) - swapped.endUs)
    }

    private fun updateAnimated(timeline: Timeline, clipId: String, prop: Prop, change: (Clip, Animated) -> Animated): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (prop.group == PropGroup.MASK && clip.mask == null) throw EditException("Add a mask first")
        return timeline.replaceClip(track, clip.withAnimated(prop, change(clip, clip.animated(prop))))
    }

    fun setFit(timeline: Timeline, clipId: String, fit: Fit): Timeline =
        updateProps(timeline, clipId) { _, props -> props.copy(fit = fit) }

    fun setCrop(timeline: Timeline, clipId: String, crop: Crop): Timeline =
        updateProps(timeline, clipId) { _, props -> props.copy(crop = crop) }

    /** Sets several properties at the playhead in one step (on-preview pinch/drag/rotate). */
    fun setProps(timeline: Timeline, clipId: String, atUs: Long, values: Map<Prop, Float>): Timeline =
        values.entries.fold(timeline) { t, (prop, v) -> setProp(t, clipId, prop, atUs, v) }

    /** Replaces a clip's properties wholesale (auto-reframe writes zoom and position keys this way). */
    fun replaceProps(timeline: Timeline, clipId: String, props: ClipProps): Timeline = updateProps(timeline, clipId) { _, _ -> props }

    /** Back to defaults: no transform, full opacity and volume, no keyframes. */
    fun resetProps(timeline: Timeline, clipId: String): Timeline = updateProps(timeline, clipId) { _, _ -> ClipProps() }

    private fun updateProps(timeline: Timeline, clipId: String, change: (Clip, ClipProps) -> ClipProps): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        return timeline.replaceClip(track, clip.copy(props = change(clip, clip.props)))
    }

    private fun halfFrame(timeline: Timeline): Long = timeline.frameRate.timeOfFrame(1) / 2

    /**
     * Delete a clip. Only a main-track delete ripples (closes the gap on every unlocked track); deleting from any
     * other lane (text, captions, overlays, audio) just leaves a gap, so it can't shift cues into each other.
     */
    fun delete(timeline: Timeline, clipId: String): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val t = timeline.replaceTrack(track.copy(clips = track.clips.filterNot { it.id == clipId }))
        val isMain = track.id == timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.id
        return if (timeline.rippleEnabled && isMain) ripple(t, afterUs = clip.endUs, deltaUs = -clip.durationUs) else t
    }

    /** Move a clip to [newStartUs] on [targetTrackId] (same track if null). Never ripples. */
    fun move(timeline: Timeline, clipId: String, newStartUs: Long, targetTrackId: String? = null): Timeline {
        val (source, clip) = timeline.findClip(clipId)
        requireUnlocked(source)
        val target = targetTrackId?.let { timeline.track(it) } ?: source
        requireUnlocked(target)
        val moved = clip.copy(startUs = timeline.frameRate.snap(newStartUs.coerceAtLeast(0)))
        val withoutClip = timeline.replaceTrack(source.copy(clips = source.clips.filterNot { it.id == clipId }))
        val targetNow = withoutClip.track(target.id)
        checkNoOverlap(targetNow, moved)
        return followAnchors(timeline, withoutClip.replaceTrack(targetNow.copy(clips = targetNow.clips + moved)))
    }

    /**
     * Long-press drag on a lane: like [move], but instead of failing on a neighbour the clip is dropped in place and
     * the clips it would overlap are pushed later (keeping their length and order, cascading only as far as needed),
     * so it can be dragged before or after other items. Items it passes shift in time; nothing is trimmed.
     */
    fun moveShoving(timeline: Timeline, clipId: String, newStartUs: Long, targetTrackId: String? = null): Timeline {
        val (source, clip) = timeline.findClip(clipId)
        requireUnlocked(source)
        val target = targetTrackId?.let { timeline.track(it) } ?: source
        requireUnlocked(target)
        val wanted = clip.copy(startUs = timeline.frameRate.snap(newStartUs.coerceAtLeast(0)))
        val withoutClip = timeline.replaceTrack(source.copy(clips = source.clips.filterNot { it.id == clipId }))
        val rest = withoutClip.track(target.id).sortedClips
        // Neighbours whose middle is left of the dragged clip's middle stay before it; the others come after it.
        val mid = (wanted.startUs + wanted.endUs) / 2
        val (head, tail) = rest.partition { (it.startUs + it.endUs) / 2 <= mid }
        val moved = wanted.copy(startUs = maxOf(wanted.startUs, head.maxOfOrNull { it.endUs } ?: 0L))
        var cursor = moved.endUs
        val pushed = tail.map { c -> if (c.startUs >= cursor) c else c.copy(startUs = cursor).also { cursor = it.endUs } }
        return followAnchors(timeline, withoutClip.replaceTrack(withoutClip.track(target.id).copy(clips = head + moved + pushed)))
    }

    /**
     * Duplicate a clip directly after itself. With ripple on, later clips on unlocked tracks shift right;
     * with ripple off the copy needs free space after the original.
     */
    fun duplicate(timeline: Timeline, clipId: String, newClipId: String): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val copy = clip.copy(id = newClipId, startUs = clip.endUs)
        val base = if (timeline.rippleEnabled) ripple(timeline, afterUs = clip.endUs, deltaUs = clip.durationUs) else timeline
        val t = base.track(track.id)
        checkNoOverlap(t, copy)
        return base.replaceTrack(t.copy(clips = t.clips + copy))
    }

    /**
     * Nudge a clip by whole frames (negative = left). Never ripples. With free space on that side the clip moves
     * up to the neighbour or 0:00. When it already touches the neighbour (the gap-free main track) the nudge
     * becomes a slide edit: the clip keeps its content and length, the clip it moves into gets shorter and the clip
     * on the other side fills the space with its spare footage (with no clip there to fill it, it fails) ([availableUs] = a media's full length, so the
     * clip before can't run past its end). Total length and all other tracks stay put. If fewer frames fit, it
     * moves as far as it can; if none fit, the edit fails with a plain-words reason.
     */
    fun nudge(timeline: Timeline, clipId: String, frames: Int, availableUs: (mediaId: String) -> Long = { Long.MAX_VALUE }): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        if (frames == 0) return timeline
        val fr = timeline.frameRate
        val others = track.clips.filter { it.id != clipId }
        val before = others.filter { it.endUs <= clip.startUs }.maxByOrNull { it.endUs }
        val after = others.filter { it.startUs >= clip.endUs }.minByOrNull { it.startUs }
        val wanted = fr.timeOfFrame(fr.frameAt(clip.startUs) + frames)
        val target = if (frames < 0) {
            val limit = before?.endUs ?: 0L
            if (clip.startUs <= limit) {
                if (before == null) throw EditException("The clip is already at the start")
                return slide(timeline, track, clip, frames, availableUs)
            }
            maxOf(wanted, limit)
        } else {
            if (after != null && clip.endUs >= after.startUs) return slide(timeline, track, clip, frames, availableUs)
            if (after == null) wanted else minOf(wanted, after.startUs - clip.durationUs)
        }
        if (target == clip.startUs) return timeline
        return followAnchors(timeline, timeline.replaceClip(track, clip.copy(startUs = target)))
    }

    /** Slide [clip] by up to [frames] between touching neighbours (see [nudge]); tries fewer frames if needed. */
    private fun slide(timeline: Timeline, track: Track, clip: Clip, frames: Int, availableUs: (String) -> Long): Timeline {
        val fr = timeline.frameRate
        val minLen = halfFrame(timeline)
        val right = frames > 0
        // "into" is the touching clip the slide eats into; "behind" (if it touches) grows to fill the space.
        val into = track.clips.first { if (right) it.startUs == clip.endUs else it.endUs == clip.startUs }
        val behind = track.clips.firstOrNull { it.id != into.id && if (right) it.endUs == clip.startUs else it.startUs == clip.endUs }
        if (behind == null) {
            // Nothing to fill the space: sliding would leave a hole or shorten the project, so refuse.
            val edge = track.clips.none { if (right) it.endUs <= clip.startUs else it.startUs >= clip.endUs }
            throw EditException(
                when {
                    edge && right -> "The first clip can't slide right: nothing before it would fill the space"
                    edge -> "The last clip can't slide left: nothing after it would fill the space"
                    else -> "No room: the clip touches the one ${if (right) "after" else "before"} it"
                },
            )
        }
        var reason = "No room to slide the clip"
        for (n in kotlin.math.abs(frames) downTo 1) {
            val d = fr.timeOfFrame(fr.frameAt(clip.startUs) + if (right) n else -n) - clip.startUs
            // Clip's constructor rejects empty clips and negative times: those candidates come back null.
            val moved = runCatching { clip.copy(startUs = clip.startUs + d) }.getOrNull() ?: continue
            val shrunk = runCatching {
                if (right) {
                    into.copy(startUs = into.startUs + d, sourceStartUs = into.sourceFor(into.startUs + d))
                } else {
                    into.copy(sourceEndUs = into.sourceFor(into.endUs + d))
                }
            }.getOrNull()
            if (shrunk == null || shrunk.durationUs <= minLen) {
                reason = "No room: the clip ${if (right) "after" else "before"} is too short"
                continue
            }
            val grown = runCatching {
                if (right) behind.copy(sourceEndUs = behind.sourceFor(behind.endUs + d)) else behind.copy(startUs = behind.startUs + d, sourceStartUs = behind.sourceFor(behind.startUs + d))
            }.getOrNull()
            if (grown == null || grown.sourceStartUs < 0 || grown.sourceEndUs > availableUs(grown.mediaId)) {
                reason = "No room: the clip ${if (right) "before" else "after"} has no more footage to fill the space"
                continue
            }
            val changed = listOf(moved, shrunk, grown).associateBy { it.id }
            val t = timeline.replaceTrack(track.copy(clips = track.clips.map { changed[it.id] ?: it }))
            return followAnchors(timeline, t)
        }
        throw EditException(reason)
    }

    /**
     * Long-press reorder on a magnetic track: move [clipId] to position [newIndex] among the track's clips and
     * re-pack the track from its first clip's start, gap-free. Total length is unchanged, so other tracks stay put.
     */
    fun reorder(timeline: Timeline, clipId: String, newIndex: Int): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        requireUnlocked(track)
        val ordered = track.sortedClips.toMutableList()
        val origin = ordered.first().startUs
        ordered.remove(clip)
        ordered.add(newIndex.coerceIn(0, ordered.size), clip)
        var cursor = origin
        val packed = ordered.map { c -> c.copy(startUs = cursor).also { cursor += c.durationUs } }
        return followAnchors(timeline, timeline.replaceTrack(track.copy(clips = packed)))
    }

    fun setTrackMuted(timeline: Timeline, trackId: String, muted: Boolean): Timeline =
        timeline.replaceTrack(timeline.track(trackId).copy(muted = muted))

    /** Mixer lane settings (P2-19). Only lanes that carry sound (video, overlay, audio) can be mixed. */
    fun setTrackMix(timeline: Timeline, trackId: String, gainDb: Float, solo: Boolean, audioMuted: Boolean): Timeline {
        val track = timeline.track(trackId)
        if (track.kind !in MIXABLE) throw EditException("This track has no sound")
        return timeline.replaceTrack(
            track.copy(gainDb = gainDb.coerceIn(Track.MIN_GAIN_DB, Track.MAX_GAIN_DB), solo = solo, audioMuted = audioMuted),
        )
    }

    /** Track kinds whose clips play sound. */
    val MIXABLE = setOf(TrackKind.VIDEO, TrackKind.OVERLAY, TrackKind.AUDIO)

    fun setRipple(timeline: Timeline, enabled: Boolean): Timeline = timeline.copy(rippleEnabled = enabled)

    /**
     * Adds an empty lane of [kind] right after the last lane of that kind (or at the end), so lanes stay grouped
     * and a new overlay lane sits above the older ones. Extra picture lanes are [TrackKind.OVERLAY]: the project
     * keeps exactly one main [TrackKind.VIDEO] track.
     */
    fun addTrack(timeline: Timeline, kind: TrackKind, id: String): Timeline {
        if (kind == TrackKind.VIDEO) throw EditException("Add a video layer as an overlay lane")
        if (timeline.tracks.any { it.id == id }) throw EditException("Track $id exists")
        val after = timeline.tracks.indexOfLast { it.kind == kind }
        val at = if (after >= 0) after + 1 else timeline.tracks.size
        return timeline.copy(tracks = timeline.tracks.toMutableList().apply { add(at, Track(id, kind)) })
    }

    /**
     * Layer order: puts the picture or text lane [trackId] on top of ([toFront]) or beneath its lanes of the same
     * kind. Later lanes draw over earlier ones; text always draws over pictures. The main track and locked lanes stay.
     */
    fun bringLane(timeline: Timeline, trackId: String, toFront: Boolean): Timeline {
        val track = timeline.track(trackId)
        if (track.kind != TrackKind.OVERLAY && track.kind != TrackKind.TEXT) throw EditException("Only video, image and text lanes have a layer order")
        requireUnlocked(track)
        // Locked lanes keep their place, so the lane stops beside them.
        val slots = timeline.tracks.indices.filter { timeline.tracks[it].kind == track.kind && (!timeline.tracks[it].locked || it == timeline.tracks.indexOf(track)) }
        val at = timeline.tracks.indexOf(track)
        val to = if (toFront) slots.last() else slots.first()
        if (at == to) throw EditException(if (toFront) "Already the top layer" else "Already the bottom layer")
        val list = timeline.tracks.toMutableList().apply { removeAt(at); add(to, track) }
        return timeline.copy(tracks = list)
    }

    /** Removes an empty, unlocked lane. The main video track always stays. */
    fun removeTrack(timeline: Timeline, trackId: String): Timeline {
        val track = timeline.track(trackId)
        if (track.kind == TrackKind.VIDEO) throw EditException("The main track can't be removed")
        requireUnlocked(track)
        if (track.clips.isNotEmpty()) throw EditException("Only an empty track can be removed")
        return timeline.copy(tracks = timeline.tracks.filter { it.id != trackId })
    }

    fun setTrackLocked(timeline: Timeline, trackId: String, locked: Boolean): Timeline =
        timeline.replaceTrack(timeline.track(trackId).copy(locked = locked))

    // ---- Anchors (P2-17b) -----------------------------------------------------------------------------------

    /**
     * Links [clipId] to the main-track clip under its start (or [anchorId] when given); null [anchorId] with
     * [unlink] true removes the link. Main-track clips can't be anchored.
     */
    fun setAnchor(timeline: Timeline, clipId: String, anchorId: String?, unlink: Boolean = false): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        if (unlink) return timeline.replaceClip(track, clip.copy(anchorId = null))
        val main = timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: throw EditException("No main track")
        if (track.id == main.id) throw EditException("Main-track clips are the anchors")
        val target = if (anchorId != null) {
            main.clips.firstOrNull { it.id == anchorId } ?: throw EditException("No main-track clip $anchorId")
        } else {
            main.clips.firstOrNull { clip.startUs >= it.startUs && clip.startUs < it.endUs }
        }
            ?: throw EditException("No main-track clip under this clip's start")
        return timeline.replaceClip(track, clip.copy(anchorId = target.id))
    }

    // ---- Split audio (P2-22) -----------------------------------------------------------------------------------

    /**
     * Detaches [clipId]'s sound: a copy with the same media, source range, speed, volume and audio settings goes
     * on the first unlocked audio track with room (a new audio track otherwise), and the picture clip is muted.
     * A main-track clip becomes the new clip's anchor, so they keep moving together until unlinked.
     * Returns the timeline and the new audio clip's id.
     */
    fun splitAudio(timeline: Timeline, clipId: String, newId: () -> String): Pair<Timeline, String> {
        val (track, clip) = timeline.findClip(clipId)
        if (track.kind != TrackKind.VIDEO && track.kind != TrackKind.OVERLAY) throw EditException("Only video clips have sound to split")
        if (track.locked) throw EditException("Track ${track.id} is locked")
        if (clip.props.volume == Animated.ZERO) throw EditException("This clip's sound is already off or split")
        val id = newId()
        val sound = Clip(
            id = id,
            mediaId = clip.mediaId,
            startUs = clip.startUs,
            sourceStartUs = clip.sourceStartUs,
            sourceEndUs = clip.sourceEndUs,
            props = ClipProps(volume = clip.props.volume),
            speed = clip.speed,
            audio = clip.audio,
            anchorId = clip.id.takeIf { track.kind == TrackKind.VIDEO },
        )
        val muted = timeline.replaceClip(track, clip.copy(props = clip.props.copy(volume = Animated.ZERO), audio = AudioFx()))
        val target = muted.tracks.firstOrNull { t ->
            t.kind == TrackKind.AUDIO && !t.locked && t.clips.none { it.startUs < sound.endUs && sound.startUs < it.endUs }
        }
        val tracks = if (target != null) {
            muted.tracks.map { if (it.id == target.id) it.copy(clips = it.clips + sound) else it }
        } else {
            muted.tracks + Track("a${muted.tracks.count { it.kind == TrackKind.AUDIO } + 1}-${id.take(6)}", TrackKind.AUDIO, listOf(sound))
        }
        return muted.copy(tracks = tracks) to id
    }

    /**
     * After an edit that moved main-track clips without rippling everything ([before] to [after]), moves each
     * anchored clip by its anchor's shift. Clips whose anchor is gone are unlinked; a move that would overlap or
     * touch a locked track is skipped, so the edit itself never fails because of an anchor.
     */
    internal fun followAnchors(before: Timeline, after: Timeline): Timeline {
        val starts = before.tracks.flatMap { it.clips }.associate { it.id to it.startUs }
        // Only clips still on the main track count as anchors.
        val anchors = after.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips.orEmpty().associateBy { it.id }
        val tracks = after.tracks.map { track ->
            val moves = mutableMapOf<String, Clip>()
            val cleared = track.clips.map { c ->
                val a = c.anchorId ?: return@map c
                val anchor = anchors[a] ?: return@map c.copy(anchorId = null)
                val delta = anchor.startUs - (starts[a] ?: return@map c)
                // Skip clips the edit already moved themselves, and locked tracks.
                if (delta != 0L && !track.locked && starts[c.id] == c.startUs) {
                    moves[c.id] = c.copy(startUs = (c.startUs + delta).coerceAtLeast(0))
                }
                c
            }
            if (moves.isEmpty()) return@map track.copy(clips = cleared)
            // Place the whole linked group together: check against the clips that stay and each other.
            val placed = cleared.filter { it.id !in moves }.toMutableList()
            for (c in cleared.filter { it.id in moves }) {
                val m = moves.getValue(c.id)
                placed += if (placed.none { it.startUs < m.endUs && m.startUs < it.endUs }) m else c
            }
            track.copy(clips = placed)
        }
        return after.copy(tracks = tracks)
    }

    // ---- Smart timeline (P2-17) ------------------------------------------------------------------------------

    fun setSnap(timeline: Timeline, enabled: Boolean): Timeline = timeline.copy(snapEnabled = enabled)

    fun setEditMode(timeline: Timeline, mode: EditMode): Timeline = timeline.copy(editMode = mode)

    fun setTag(timeline: Timeline, clipId: String, tag: Int?): Timeline {
        val (track, clip) = timeline.findClip(clipId)
        return timeline.replaceClip(track, clip.copy(tag = tag))
    }

    /** Adds a marker at [atUs] (frame-snapped), or removes the one within half a frame of it. */
    fun toggleMarker(timeline: Timeline, atUs: Long, id: String): Timeline {
        val t = timeline.frameRate.snap(atUs.coerceAtLeast(0))
        val near = timeline.markers.firstOrNull { kotlin.math.abs(it.timeUs - t) <= halfFrame(timeline) }
        val next = if (near != null) timeline.markers - near else (timeline.markers + Marker(id, t, "M${(timeline.markers.mapNotNull { it.label.removePrefix("M").toIntOrNull() }.maxOrNull() ?: 0) + 1}")).sortedBy { it.timeUs }
        return timeline.copy(markers = next)
    }

    fun renameMarker(timeline: Timeline, id: String, label: String): Timeline =
        timeline.copy(markers = timeline.markers.map { if (it.id == id) it.copy(label = label.trim()) else it })

    /** The nearest marker strictly after (or, with [forward] false, before) [fromUs], if any. */
    fun adjacentMarker(timeline: Timeline, fromUs: Long, forward: Boolean): Marker? {
        val slack = halfFrame(timeline)
        return if (forward) timeline.markers.firstOrNull { it.timeUs > fromUs + slack }
        else timeline.markers.lastOrNull { it.timeUs < fromUs - slack }
    }

    /**
     * Insert edit: opens a [durationUs] gap at [atUs] on every unlocked track (splitting the clips that cross it)
     * so new media can drop in without covering anything.
     */
    fun insertGap(timeline: Timeline, atUs: Long, durationUs: Long, newId: () -> String): Timeline {
        val at = timeline.frameRate.snap(atUs.coerceAtLeast(0))
        var t = timeline
        for (track in timeline.tracks) {
            if (track.locked) continue
            // Throws when a clip can't be cut there (too close to its edge); the caller shows the reason.
            track.clips.firstOrNull { at > it.startUs && at < it.endUs }?.let { c -> t = split(t, c.id, at, newId()) }
        }
        return ripple(t, afterUs = at, deltaUs = durationUs)
    }

    /**
     * Overwrite edit: frees [startUs, endUs) on [trackId] by cutting away whatever is there (clips partly inside
     * are trimmed or split). Nothing else moves.
     */
    fun clearRange(timeline: Timeline, trackId: String, startUs: Long, endUs: Long, newId: () -> String): Timeline {
        val fr = timeline.frameRate
        val a = fr.snap(startUs.coerceAtLeast(0))
        val b = fr.snap(endUs)
        if (b <= a) return timeline
        var t = timeline
        requireUnlocked(t.track(trackId))
        for (c in t.track(trackId).clips.toList()) {
            if (c.endUs <= a || c.startUs >= b) continue
            var id = c.id
            if (c.startUs < a) {
                val right = newId()
                t = split(t, c.id, a, right)
                id = right
            }
            val cur = t.findClip(id).second
            if (cur.endUs > b) {
                val keep = newId()
                t = split(t, id, b, keep)
            }
            val track = t.track(trackId)
            t = t.replaceTrack(track.copy(clips = track.clips.filterNot { it.id == id }))
        }
        return t
    }

    /**
     * Ripple cut: removes [startUs, endUs) from every unlocked track and closes the gap, so later material moves
     * left by the cut's length (P3-03 silence cuts).
     */
    fun rippleCut(timeline: Timeline, startUs: Long, endUs: Long, newId: () -> String): Timeline {
        val fr = timeline.frameRate
        val a = fr.snap(startUs.coerceAtLeast(0))
        val b = fr.snap(endUs)
        if (b <= a) return timeline
        var t = timeline
        for (track in timeline.tracks) if (!track.locked) t = clearRange(t, track.id, a, b, newId)
        return ripple(t, afterUs = b, deltaUs = -(b - a))
    }

    /** Shift every clip on unlocked tracks that starts at or after [afterUs] by [deltaUs]. */
    internal fun ripple(timeline: Timeline, afterUs: Long, deltaUs: Long, excludeClipId: String? = null): Timeline {
        if (deltaUs == 0L) return timeline
        return timeline.copy(
            tracks = timeline.tracks.map { track ->
                if (track.locked) {
                    track
                } else {
                    track.copy(clips = track.clips.map { c ->
                        if (c.id != excludeClipId && c.startUs >= afterUs) c.copy(startUs = c.startUs + deltaUs) else c
                    })
                }
            },
        ).also { result ->
            result.tracks.forEach { t ->
                t.clips.forEach { if (it.startUs < 0) throw EditException("Ripple would move ${it.id} before 0") }
                checkTrackValid(t)
            }
        }
    }

    private fun snapDelta(timeline: Timeline, deltaUs: Long): Long {
        val fr = timeline.frameRate
        val frames = Math.round(deltaUs * fr.fps / US_PER_SECOND)
        return if (frames >= 0) fr.timeOfFrame(frames) else -fr.timeOfFrame(-frames)
    }

    private fun requireUnlocked(track: Track) {
        if (track.locked) throw EditException("Track ${track.id} is locked")
    }

    private fun checkNoOverlap(track: Track, candidate: Clip) {
        track.clips.filter { it.id != candidate.id }.forEach {
            if (candidate.startUs < it.endUs && it.startUs < candidate.endUs) {
                throw EditException("Clip ${candidate.id} would overlap ${it.id} on track ${track.id}")
            }
        }
    }

    private fun checkTrackValid(track: Track) {
        track.sortedClips.zipWithNext().forEach { (a, b) ->
            if (a.endUs > b.startUs) throw EditException("Clips ${a.id} and ${b.id} overlap on track ${track.id}")
        }
    }
}

private fun Timeline.replaceTrack(track: Track): Timeline =
    copy(tracks = tracks.map { if (it.id == track.id) track else it })

private fun Timeline.replaceClip(track: Track, clip: Clip): Timeline =
    replaceTrack(track(track.id).let { t -> t.copy(clips = t.clips.map { if (it.id == clip.id) clip else it }) })

/** What [Edits.addSpot] does inside its circle. */
enum class SpotKind(val label: String) { BLUR("Blur"), MOSAIC("Mosaic"), MAGNIFIER("Magnifier") }
