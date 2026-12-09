package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SplitAudioTest {
    private val sec = 1_000_000L
    private var n = 0
    private val newId = { "n${n++}" }

    private fun timeline(audio: List<Clip> = emptyList()) = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(
                Clip("a", "m", 0, 2 * sec, 6 * sec, props = ClipProps(volume = Animated(0.5f)), audio = AudioFx(fadeInUs = sec)),
            )),
            Track("o1", TrackKind.OVERLAY, listOf(Clip("pip", "p", sec, 0, sec))),
            Track("a1", TrackKind.AUDIO, audio),
        ),
    )

    @Test
    fun soundMovesToFreeAudioTrackLinkedToItsClip() {
        val (t, id) = Edits.splitAudio(timeline(), "a", newId)
        val (track, sound) = t.findClip(id)
        assertEquals("a1", track.id)
        assertEquals(listOf(0L, 2 * sec, 6 * sec), listOf(sound.startUs, sound.sourceStartUs, sound.sourceEndUs))
        assertEquals(Animated(0.5f), sound.props.volume)
        assertEquals(sec, sound.audio.fadeInUs)
        assertEquals("a", sound.anchorId)
        val video = t.findClip("a").second
        assertEquals(Animated.ZERO, video.props.volume)
        assertEquals(AudioFx(), video.audio)
        assertFailsWith<EditException> { Edits.splitAudio(t, "a", newId) }
    }

    @Test
    fun busyAudioTrackGetsANewLaneAndOverlaysStayUnlinked() {
        val (t, id) = Edits.splitAudio(timeline(listOf(Clip("music", "s", sec, 0, sec))), "pip", newId)
        val (track, sound) = t.findClip(id)
        assertEquals(TrackKind.AUDIO, track.kind)
        assertEquals(4, t.tracks.size)
        assertNull(sound.anchorId)
    }

    @Test
    fun audioAndLockedClipsCannotSplit() {
        val t = timeline(listOf(Clip("music", "s", 8 * sec, 0, sec)))
        assertFailsWith<EditException> { Edits.splitAudio(t, "music", newId) }
        val locked = t.copy(tracks = t.tracks.map { if (it.id == "v1") it.copy(locked = true) else it })
        assertFailsWith<EditException> { Edits.splitAudio(locked, "a", newId) }
    }
}
