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

    @Test fun lightRevealsOnlyForRevealingKinds() {
        val emerge = TextFx(sparkle = TextSparkle.EMERGE)
        assertEquals(0f, TextFxMath.lightProgress(emerge, 0, 5_000_000))
        assertEquals(1f, TextFxMath.lightProgress(emerge, 5_000_000, 5_000_000))
        assertEquals(1f, TextFxMath.lightProgress(TextFx(sparkle = TextSparkle.EDGE), 0, 5_000_000))
        assertTrue(TextFxMath.lightDurationUs(emerge.copy(sparkleSpeed = 2f), 5_000_000) < TextFxMath.lightDurationUs(emerge, 5_000_000))
    }

    @Test fun cometsSpreadAlongTheOutline() {
        assertTrue(TextFxMath.edgePhase(1f, 1f, 0) != TextFxMath.edgePhase(1f, 1f, 1))
        assertTrue(TextFxMath.edgePhase(3f, 1f, 5) in 0f..1f)
    }

    @Test fun glitterIsRetiredButStillLoads() {
        assertTrue(TextSparkle.GLITTER.legacy)
        assertTrue(TextSparkle.GLITTER.overlay)
        assertTrue(TextFx.PRESETS.none { it.second.sparkle == TextSparkle.GLITTER })
        val json = kotlinx.serialization.json.Json.decodeFromString<TextFx>("""{"sparkle":"GLITTER"}""")
        assertEquals(TextSparkle.GLITTER, json.sparkle)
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

class CaptionCombineTest {
    @Test fun effectKeepsTheStyleAndStyleKeepsTheEffect() {
        val styled = CaptionPresets.apply(SubtitleStyle(), CaptionPresets.ALL.first { it.id == "sticker" })
        val fxPreset = CaptionPresets.ALL.first { it.category == CaptionPresets.Category.TEXT_FX }
        val both = CaptionPresets.apply(styled, fxPreset)
        assertEquals(styled.boxColor, both.boxColor)
        assertEquals(fxPreset.style.fx, both.fx)
        val restyled = CaptionPresets.apply(both, CaptionPresets.ALL.first { it.id == "news" })
        assertEquals(fxPreset.style.fx, restyled.fx)
        assertEquals(null, both.copy(fx = null).fx)
    }

    @Test fun noneStyleIsPlainAndKeepsTheEffect() {
        val withFx = SubtitleStyle(fx = TextFx(reveal = TextReveal.TRACE), boxColor = 1, wordFx = WordFx.POP)
        val plain = CaptionPresets.apply(withFx, CaptionPresets.NONE)
        assertEquals(null, plain.boxColor)
        assertEquals(WordFx.NONE, plain.wordFx)
        assertEquals(withFx.fx, plain.fx)
    }
}

class KineticTest {
    private val rise = KineticFx(KineticKind.RISE, ease = KineticEase.OUT)

    @Test fun orderIsAPermutationForEveryMode() {
        for (o in KineticOrder.entries) {
            val a = KineticMath.order(o, 7)
            assertEquals((0 until 7).toList(), a.sorted())
        }
        assertEquals(listOf(0, 1, 2, 3), KineticMath.order(KineticOrder.FORWARD, 4).toList())
        assertEquals(listOf(3, 2, 1, 0), KineticMath.order(KineticOrder.REVERSE, 4).toList())
        assertEquals(0, KineticMath.order(KineticOrder.CENTER, 5)[2])
        assertEquals(4, KineticMath.order(KineticOrder.EDGES, 5)[2])
    }

    @Test fun unitsStartOneAfterAnotherAndSettle() {
        val clip = 4_000_000L
        val first = KineticMath.frame(rise, 0, 0, 3, 100_000, clip)
        val last = KineticMath.frame(rise, 2, 2, 3, 100_000, clip)
        assertTrue(first.alpha > last.alpha)
        val done = KineticMath.frame(rise, 2, 2, 3, 3_000_000, clip)
        assertEquals(1f, done.alpha)
        assertEquals(0f, done.dy)
    }

    @Test fun entryFinishesWithinTheClipEvenForManyUnits() {
        val clip = 1_000_000L
        val f = KineticMath.frame(rise.copy(unit = KineticUnit.LETTER), 39, 39, 40, 800_000, clip)
        assertEquals(1f, f.alpha)
    }

    @Test fun outroLeavesInTheSameOrder() {
        val k = rise.copy(outro = true)
        val clip = 4_000_000L
        val a = KineticMath.frame(k, 0, 0, 3, clip - 200_000, clip)
        val b = KineticMath.frame(k, 2, 2, 3, clip - 200_000, clip)
        assertTrue(a.alpha < b.alpha)
    }

    @Test fun speechStartOverridesStagger() {
        val before = KineticMath.frame(rise, 1, 1, 3, 500_000, 4_000_000, startUs = 2_000_000)
        assertEquals(0f, before.alpha)
        assertEquals(1f, KineticMath.frame(rise, 1, 1, 3, 3_000_000, 4_000_000, startUs = 2_000_000).alpha)
    }

    @Test fun loopOnlyKeepsUnitsVisibleAndMoving() {
        val wave = KineticFx(loop = KineticLoop.WAVE)
        val a = KineticMath.frame(wave, 1, 1, 4, 0, 4_000_000)
        val b = KineticMath.frame(wave, 1, 1, 4, 400_000, 4_000_000)
        assertEquals(1f, a.alpha)
        assertTrue(a.dy != b.dy)
    }

    @Test fun offIsIdentityAndEasesEndAtOne() {
        assertEquals(UnitFrame(), KineticMath.frame(KineticFx(), 0, 0, 3, 0, 1_000_000))
        for (e in KineticEase.entries) {
            assertEquals(1f, KineticMath.ease(e, 1f, 1f))
            assertEquals(0f, KineticMath.ease(e, 0f, 1f))
        }
        assertTrue(KineticFx.PRESETS.all { it.second.isOn })
    }

    @Test fun kineticStacksWithOtherEffects() {
        val fx = TextFx(reveal = TextReveal.TRACE, kinetic = rise)
        assertTrue(fx.isOn)
        assertTrue(!fx.clearKinetic().kinetic.isOn)
        assertEquals(rise, fx.clearBase().kinetic)
        assertTrue(!fx.clearBase().reveal.let { it != TextReveal.NONE })
        assertTrue(TextFx(kinetic = rise).isOn)
    }
}

class EchoTest {
    @Test fun offByDefaultAndPresetsAreOn() {
        assertTrue(!Echo().isOn)
        assertTrue(Echo.PRESETS.all { it.second.isOn })
        assertEquals(0f, EchoMath.alpha(Echo(), 500_000, 3_000_000))
    }

    @Test fun fadesInAndOutAndDrifts() {
        val e = Echo(scale = 2f, opacity = 0.4f, drift = 0.5f)
        assertEquals(0f, EchoMath.alpha(e, 0, 3_000_000))
        assertEquals(0.4f, EchoMath.alpha(e, 1_500_000, 3_000_000), 1e-4f)
        assertTrue(EchoMath.alpha(e, 2_900_000, 3_000_000) < 0.4f)
        assertEquals(2f, EchoMath.scale(e, 0, 3_000_000), 1e-4f)
        assertEquals(3f, EchoMath.scale(e, 3_000_000, 3_000_000), 1e-4f)
    }

    @Test fun echoStacksWithOtherParts() {
        val fx = TextFx(reveal = TextReveal.TRACE, echo = Echo(scale = 2f), depth = Depth3D(extrude = 0.1f))
        assertTrue(fx.clearEcho().depth.isOn && !fx.clearEcho().echo.isOn)
        assertTrue(fx.clearBase().echo.isOn && fx.clearBase().depth.isOn)
        assertTrue(!fx.base().echo.isOn)
    }
}

class CalligraphyTest {
    @Test fun fillComesOnlyAtTheEndAndWriteIsOn() {
        assertEquals(0f, TextFxMath.writeFill(0.5f))
        assertEquals(1f, TextFxMath.writeStrokeProgress(0.85f))
        assertEquals(0.5f, TextFxMath.writeStrokeProgress(0.425f), 1e-4f)
        assertEquals(1f, TextFxMath.writeFill(1f), 1e-4f)
        assertTrue(TextFxMath.writeFill(0.95f) in 0.01f..0.99f)
        assertTrue(TextFx(reveal = TextReveal.WRITE).isOn)
        assertTrue(TextFx.PRESETS.any { it.second.reveal == TextReveal.WRITE })
    }
}

class PenGlowTest {
    @Test fun glowSettlesAndTipEnds() {
        assertEquals(1f, TextFxMath.penGlowLevel(0.5f))
        assertEquals(0.35f, TextFxMath.penGlowLevel(2f), 1e-4f)
        assertEquals(0f, TextFxMath.penTipLevel(0f))
        assertEquals(1f, TextFxMath.penTipLevel(0.5f))
        assertEquals(0f, TextFxMath.penTipLevel(1f), 1e-4f)
        assertTrue(TextFx.PRESETS.any { it.second.penGlow > 0f })
    }
}

class Depth3DTest {
    @Test fun offIsOffAndPresetsAreOn() {
        assertTrue(!Depth3D().isOn)
        assertTrue(Depth3D.PRESETS.all { it.second.isOn })
    }

    @Test fun spinTurnsAndAnglesWrap() {
        val d = Depth3D(spinY = 90f, tiltX = 10f)
        assertEquals(10f, Depth3DMath.angles(d, 0f).first)
        assertEquals(90f, Depth3DMath.angles(d, 1f).second)
        assertEquals(-90f, Depth3DMath.angles(d, 3f).second, 1e-3f)
    }

    @Test fun bodyLayersGrowWithDepthAndGetDarker() {
        assertEquals(0, Depth3DMath.steps(Depth3D()))
        assertTrue(Depth3DMath.steps(Depth3D(extrude = 0.3f)) > Depth3DMath.steps(Depth3D(extrude = 0.05f)))
        assertEquals(12, Depth3DMath.steps(Depth3D(extrude = 1f)))
        val d = Depth3D(extrude = 0.2f, extrudeAngle = 0f)
        val (dx, dy) = Depth3DMath.offset(d, 8, 8, 100f)
        assertEquals(20f, dx, 1e-3f)
        assertEquals(0f, dy, 1e-3f)
        assertTrue(Depth3DMath.darkness(d, 8, 8) > Depth3DMath.darkness(d, 2, 8))
    }

    @Test fun projectionKeepsFlatTextAndShrinksTheFarSide() {
        val (x, y) = Depth3DMath.project(50f, 20f, 0f, 0f, 500f)
        assertEquals(50f, x, 1e-3f)
        assertEquals(20f, y, 1e-3f)
        val near = Depth3DMath.project(50f, 0f, 0f, 40f, 500f).second
        val far = Depth3DMath.project(-50f, 20f, 0f, 40f, 500f).second
        assertTrue(Depth3DMath.project(-50f, 20f, 0f, 40f, 500f).first != 0f && near == 0f && far != 20f)
    }

    @Test fun writeOnRevealsInOrderWithoutMoving() {
        val k = KineticFx(KineticKind.WRITE, KineticUnit.LETTER, ease = KineticEase.LINEAR, stagger = 0.5f, distance = 0f)
        val t = 600_000L
        val first = KineticMath.frame(k, 0, 0, 4, t, 10_000_000)
        val last = KineticMath.frame(k, 3, 3, 4, t, 10_000_000)
        assertTrue(first.alpha > last.alpha)
        assertEquals(0f, first.dx)
        assertEquals(0f, first.dy)
        assertEquals(1f, first.scaleX)
        assertEquals(1f, KineticMath.frame(k, 3, 3, 4, 9_000_000, 10_000_000).alpha)
    }

    @Test fun threeDCombinesWithKineticAndEffects() {
        val fx = TextFx(reveal = TextReveal.TRACE, kinetic = KineticFx(KineticKind.RISE), depth = Depth3D(extrude = 0.1f))
        assertTrue(fx.clearDepth().kinetic.isOn && !fx.clearDepth().depth.isOn)
        assertTrue(fx.clearBase().depth.isOn && fx.clearBase().kinetic.isOn)
        assertTrue(!fx.base().kinetic.isOn && !fx.base().depth.isOn)
        val turn = KineticMath.frame(KineticFx(KineticKind.TURN, ease = KineticEase.OUT), 0, 0, 1, 0, 3_000_000)
        assertTrue(turn.rotY != 0f)
    }
}

class SkeletonTest {
    private fun bar(w: Int, h: Int, x0: Int, x1: Int, y0: Int, y1: Int) = BooleanArray(w * h) { val x = it % w; val y = it / w; x in x0..x1 && y in y0..y1 }

    @Test fun thickBarThinsToItsCentreLine() {
        val w = 60; val h = 20
        val skel = Skeleton.thin(bar(w, h, 5, 54, 7, 13), w, h)
        val ys = skel.indices.filter { skel[it] }.map { it / w }
        assertTrue(ys.isNotEmpty() && ys.all { it in 8..12 })
        assertTrue(skel.count { it } in 40..60)
    }

    @Test fun strokeStartsAtTheRightEndForRtlAndLeftForLtr() {
        val w = 60; val h = 20
        val skel = Skeleton.thin(bar(w, h, 5, 54, 7, 13), w, h)
        val rtl = Skeleton.strokes(skel, w, h, rtl = true)
        val ltr = Skeleton.strokes(skel, w, h, rtl = false)
        assertEquals(1, rtl.size)
        assertTrue(rtl[0].first().x > 40 && rtl[0].last().x < 20)
        assertTrue(ltr[0].first().x < 20 && ltr[0].last().x > 40)
    }

    @Test fun anLShapeIsCoveredByStrokesInOrder() {
        val w = 40; val h = 40
        val mask = BooleanArray(w * h) { val x = it % w; val y = it / w; (x in 5..9 && y in 5..34) || (y in 30..34 && x in 5..34) }
        val skel = Skeleton.thin(mask, w, h)
        val strokes = Skeleton.strokes(skel, w, h, rtl = false)
        val covered = strokes.flatten().map { it.y * w + it.x }.toSet()
        assertTrue(skel.indices.filter { skel[it] }.all { it in covered })
        assertTrue(strokes.first().first().y < 12 || strokes.first().first().x > 28)
    }
}

class LyricStackTest {
    @Test fun heroIsTheLongestWordAndNeedsTwoWords() {
        assertEquals(-1, LyricStackMath.hero(listOf("خيال"), null))
        assertEquals(1, LyricStackMath.hero(listOf("مر", "خيال", "بي"), null))
        assertEquals(0, LyricStackMath.hero(listOf("same", "size"), null))
    }

    @Test fun keyWordWinsWhenEmphasisPicksOne() {
        val e = WordEmphasis(keywords = true, list = listOf("بي"))
        assertEquals(2, LyricStackMath.hero(listOf("مر", "خيال", "بي"), e))
    }

    @Test fun smallWordsMoveAwayFromTheHero() {
        val s = LyricStack(big = 2f)
        assertTrue(LyricStackMath.pushLines(s, true) < 0f)
        assertTrue(LyricStackMath.pushLines(s, false) > 0f)
        assertEquals(0f, LyricStackMath.pushLines(LyricStack(big = 1f), true))
    }
}
