package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LottieAiTest {
    private val reply = """Sure! ```json
        {"name":"Party","seconds":2,"layers":[
          {"shape":"star","color":"#FFC53D","x":50,"y":50,"size":40,"motion":"pop","delay":0},
          {"shape":"Heart","color":"red","x":20,"y":30,"size":500,"motion":"slide-left","delay":9},
          {"shape":"blob","color":"#000000"},
          {"shape":"ring","motion":"burst"}]}
        ``` Enjoy"""

    @Test fun parseClampsAndDropsUnknown() {
        val spec = assertNotNull(LottieAi.parse(reply))
        assertEquals(3, spec.layers.size)
        assertEquals(100.0, spec.layers[1].size)
        assertEquals(3.0, spec.layers[1].delay)
        assertEquals(LottieAi.Motion.SLIDE_LEFT, spec.layers[1].motion)
        assertEquals(0xFFFF3B30.toInt(), spec.layers[1].color)
        assertEquals(LottieAi.Motion.BURST, spec.layers[2].motion)
    }

    @Test fun garbageGivesNull() {
        assertNull(LottieAi.parse("sorry, no"))
        assertNull(LottieAi.parse("""{"layers":[{"shape":"blob"}]}"""))
    }

    @Test fun everyShapeAndMotionBuildsValidLottie() {
        for (shape in LottieAi.Shape.entries) for (motion in LottieAi.Motion.entries) for (delay in listOf(0.0, 1.5)) {
            val spec = LottieAi.LottieSpec("t", 2.0, listOf(LottieAi.Layer(shape, 0xFF112233.toInt(), 50.0, 50.0, 30.0, motion, delay)))
            val out = LottieAi.build(spec)
            assertNull(LottieAi.problem(out), "$shape $motion $delay")
            val frames = Json.parseToJsonElement(out).jsonObject["op"].toString().toInt()
            assertEquals(60, frames)
        }
    }

    @Test fun keyframesAreOrderedAndLayersStackBackToFront() {
        val (spec, out) = assertNotNull(LottieAi.make(reply))
        val layers = Json.parseToJsonElement(out).jsonObject["layers"]!!.jsonArray
        assertEquals(spec.layers.size, layers.size)
        assertTrue(layers.first().toString().contains("ring")) // last spec layer is on top, so first in Lottie
        for (l in layers) {
            val k = l.jsonObject["ks"]!!.jsonObject
            for (prop in k.values) {
                val o = prop.jsonObject
                if (o["a"].toString() != "1") continue
                val times = o["k"]!!.jsonArray.map { it.jsonObject["t"].toString().toInt() }
                assertEquals(times.sorted().distinct(), times)
            }
        }
    }

    @Test fun problemCatchesBrokenFiles() {
        assertEquals("not JSON", LottieAi.problem("nope"))
        assertEquals("missing size or frame rate", LottieAi.problem("{}"))
        assertEquals("no layers", LottieAi.problem("""{"w":1,"h":1,"fr":30,"op":30,"layers":[]}"""))
    }
}
