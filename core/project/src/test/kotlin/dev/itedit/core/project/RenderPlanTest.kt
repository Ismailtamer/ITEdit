package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RenderPlanTest {
    private val v = MediaRef("v", MediaKind.VIDEO, "v.mp4", "content://v", durationUs = 10_000_000)
    private val a = MediaRef("a", MediaKind.AUDIO, "a.mp3", "content://a", durationUs = 10_000_000)

    private fun doc(tracks: List<Track>) = ProjectDocument(
        id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline(tracks), media = listOf(v, a),
    )

    @Test fun gapsBecomeExplicitAndMutedTracksAreDropped() {
        val plan = RenderPlan.from(doc(listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("c1", "v", 0, 1_000_000, 3_000_000))),
            Track("a1", TrackKind.AUDIO, listOf(Clip("m", "a", 1_000_000, 0, 4_000_000))),
            Track("a2", TrackKind.AUDIO, listOf(Clip("n", "a", 0, 0, 1_000_000)), muted = true),
        )))
        assertEquals(1, plan.video.size)
        assertEquals(2_000_000, plan.video[0].durationUs)
        assertEquals(1, plan.audio.size)
        assertIs<RenderPlan.Segment.Gap>(plan.audio[0][0])
        assertEquals(5_000_000, plan.durationUs)
    }
}
