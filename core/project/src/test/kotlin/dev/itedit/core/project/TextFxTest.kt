package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextFxTest {
    @Test fun revealSpeedShortensAndIsCappedToClip() {
        assertEquals(1_400_000, TextFxMath.revealDurationUs(1f, 10_000_000))
        assertEquals(700_000, TextFxMath.revealDurationUs(2f, 10_000_000))
        assertEquals(800_000, TextFxMath.revealDurationUs(0.2f, 1_000_000))
    }

    @Test fun piecesStaggerAndAllFinishTogetherAtEnd() {
        assertEquals(1f, TextFxMath.pieceProgress(1f, 4, 5))
        assertTrue(TextFxMath.pieceProgress(0.3f, 0, 5) > TextFxMath.pieceProgress(0.3f, 3, 5))
        assertEquals(0f, TextFxMath.pieceProgress(0.1f, 4, 5))
        assertEquals(0.4f, TextFxMath.pieceProgress(0.4f, 0, 1))
    }

    @Test fun fillAppearsOnlyAtTheEnd() {
        assertEquals(0f, TextFxMath.fillAlpha(0.7f))
        assertEquals(1f, TextFxMath.fillAlpha(1f))
    }

    @Test fun cameraStartsSmallOrBigAndSettlesAtOne() {
        val push = TextFx(camera = TextCamera.PUSH_IN, cameraAmount = 1f)
        assertTrue(TextFxMath.cameraScale(push, 0, 3_000_000) < 0.2f)
        assertEquals(1f, TextFxMath.cameraScale(push, 3_000_000, 3_000_000))
        val pull = TextFx(camera = TextCamera.PULL_OUT)
        assertTrue(TextFxMath.cameraScale(pull, 0, 3_000_000) > 1.5f)
        assertEquals(1f, TextFxMath.cameraScale(TextFx(), 0, 3_000_000))
        val fast = TextFx(camera = TextCamera.PUSH_IN, cameraSpeed = 4f)
        assertEquals(1f, TextFxMath.cameraScale(fast, 1_000_000, 4_000_000))
    }

    @Test fun sparksAreDeterministicAndInsideTheBox() {
        val a = TextFxMath.sparks(14)
        assertEquals(a, TextFxMath.sparks(14))
        assertTrue(a.all { it.u in 0f..1f && it.v in 0f..1f })
        assertEquals(0, TextFxMath.sparkCount(0f))
    }

    @Test fun offFxIsOff() {
        assertTrue(!TextFx().isOn)
        assertTrue(TextFx.PRESETS.all { it.second.isOn })
    }
}

class CaptionTextPresetsTest {
    @Test fun captionsOfferEveryTextLookAndEffect() {
        val ids = CaptionPresets.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(TitleStyle.LOOKS.size, CaptionPresets.ALL.count { it.category == CaptionPresets.Category.TEXT_LOOKS })
        assertEquals(TextFx.PRESETS.size, CaptionPresets.ALL.count { it.category == CaptionPresets.Category.TEXT_FX })
        assertTrue(CaptionPresets.ALL.filter { it.category == CaptionPresets.Category.TEXT_FX }.all { it.style.fx?.isOn == true })
    }

    @Test fun textLookMapsColorsAndBox() {
        val look = TitleStyle.LOOKS.first { it.first == "Yellow box" }.second
        val s = CaptionPresets.fromTitleLook(look)
        assertEquals(look.boxColor, s.boxColor)
        assertEquals(look.color, s.color)
        assertEquals(WordFx.NONE, s.wordFx)
    }

    @Test fun existingPresetsAreKept() {
        assertTrue(CaptionPresets.ALL.any { it.id == "cloud" } && CaptionPresets.ALL.any { it.id == "kashida" })
    }
}

class CaptionTypeStylingTest {
    @Test fun presetKeepsTheUsersTypography() {
        val mine = SubtitleStyle(bold = true, italic = true, letterSpacing = 0.2f, lineSpacing = 1.4f)
        val applied = CaptionPresets.apply(mine, CaptionPresets.ALL.first { it.id == "cloud" })
        assertTrue(applied.bold && applied.italic)
        assertEquals(0.2f, applied.letterSpacing)
        assertEquals(1.4f, applied.lineSpacing)
    }
}

class CaptionShadowBoxTest {
    @Test fun defaultsKeepTheOldFixedLook() {
        val s = SubtitleStyle()
        assertEquals(0.09f, s.shadowBlur)
        assertEquals(0.05f, s.shadowDy)
        assertEquals(0.3f, s.boxRadius)
        assertEquals(0.3f * 0.3f, s.boxPadY, 1e-6f)
        assertEquals(0.65f, (s.shadowColor ushr 24) / 255f, 0.01f)
    }

    @Test fun textLookShadowIsConvertedToTextSizeUnits() {
        val hard = TitleStyle.LOOKS.first { it.first == "Hard shadow" }.second
        val s = CaptionPresets.fromTitleLook(hard)
        assertEquals(hard.shadowDx / SubtitleStyle().sizeFraction, s.shadowDx, 1e-6f)
        assertEquals(0f, s.shadowBlur)
    }
}
