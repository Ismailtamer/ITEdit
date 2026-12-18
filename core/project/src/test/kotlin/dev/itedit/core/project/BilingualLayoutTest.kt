package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BilingualLayoutTest {

    @Test
    fun stackedBottomPlacesSecondaryAbovePrimaryWithNoOverlap() {
        val top = BilingualLayout.resolveTopY(
            primaryBoxTopPx = 1520f,
            secondaryHeightPx = 110f,
            frameHeightPx = 1920,
            mode = BilingualMode.STACKED_BOTTOM,
            secondaryDefaultY = 0.88f,
            gapPx = 16f,
        )
        assertEquals(1394f, top, 0.5f)
        assertTrue(top + 110f <= 1520f - 16f)
    }

    @Test
    fun stackedBottomClampsToTopMarginWhenPrimaryIsHigh() {
        val top = BilingualLayout.resolveTopY(
            primaryBoxTopPx = 120f,
            secondaryHeightPx = 110f,
            frameHeightPx = 1920,
            mode = BilingualMode.STACKED_BOTTOM,
            secondaryDefaultY = 0.88f,
            gapPx = 16f,
        )
        assertEquals(1920f * BilingualLayout.MIN_MARGIN_FRACTION, top, 0.5f)
    }

    @Test
    fun splitTopBottomPlacesSecondaryNearTop() {
        val top = BilingualLayout.resolveTopY(
            primaryBoxTopPx = 1520f,
            secondaryHeightPx = 110f,
            frameHeightPx = 1920,
            mode = BilingualMode.SPLIT_TOP_BOTTOM,
            secondaryDefaultY = 0.88f,
            gapPx = 16f,
        )
        assertEquals(1920f * BilingualLayout.SPLIT_TOP_Y - 55f, top, 1f)
    }

    @Test
    fun singleUsesSecondaryDefaultYCentered() {
        val top = BilingualLayout.resolveTopY(
            primaryBoxTopPx = 1520f,
            secondaryHeightPx = 110f,
            frameHeightPx = 1920,
            mode = BilingualMode.SINGLE,
            secondaryDefaultY = 0.88f,
            gapPx = 16f,
        )
        assertEquals(1920f * 0.88f - 55f, top, 0.5f)
    }

    @Test
    fun projectDocumentRoundTripsBilingualModeWithDefault() {
        val doc = ProjectDocument(
            id = "p",
            name = "P",
            createdAtMs = 0,
            modifiedAtMs = 0,
            timeline = Timeline.empty(),
            bilingualMode = BilingualMode.SPLIT_TOP_BOTTOM,
        )
        val decoded = ProjectCodec.decode(ProjectCodec.encode(doc))
        assertEquals(BilingualMode.SPLIT_TOP_BOTTOM, decoded.bilingualMode)
    }
}
