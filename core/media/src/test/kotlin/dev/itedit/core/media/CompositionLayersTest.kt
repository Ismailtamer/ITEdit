package dev.itedit.core.media

import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.RenderPlan.Segment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plain timelines must get the single-input preview graph; only real layers need the multi-input one. */
class CompositionLayersTest {
    private val image = Segment.Item(MediaRef("img", MediaKind.IMAGE, "still.png", "content://img"), 0, 3_000_000)
    private val video = Segment.Item(MediaRef("vid", MediaKind.VIDEO, "clip.mp4", "content://vid", durationUs = 10_000_000), 0, 10_000_000)

    @Test
    fun imageThenVideoWithoutLayersIsSingleInput() {
        assertFalse(CompositionFactory.hasLayers(RenderPlan(listOf(image, video), emptyList(), 13_000_000)))
    }

    @Test
    fun overlayOnVideoIsLayered() {
        assertTrue(CompositionFactory.hasLayers(RenderPlan(listOf(video), emptyList(), 10_000_000, overlays = listOf(listOf(image)))))
    }

    @Test
    fun overlayWithoutMainVideoIsNotLayered() {
        assertFalse(CompositionFactory.hasLayers(RenderPlan(listOf(Segment.Gap(3_000_000)), emptyList(), 3_000_000, overlays = listOf(listOf(image)))))
    }
}
