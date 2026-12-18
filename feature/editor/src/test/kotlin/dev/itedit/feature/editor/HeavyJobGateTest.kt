package dev.itedit.feature.editor

import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.TitleLayer
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.timeline.ClipProps
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class HeavyJobGateTest {

    @Test
    fun serializesConcurrentJobsAndReleasesOnCancel() = runTest {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val observedKinds = mutableListOf<String?>()

        val j1 = launch {
            HeavyJobGate.withExclusive("export", yieldProxy = false) {
                observedKinds += HeavyJobGate.activeKind.value
                maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                delay(50)
                active.decrementAndGet()
            }
        }
        val j2 = launch {
            HeavyJobGate.withExclusive("clip", yieldProxy = false) {
                observedKinds += HeavyJobGate.activeKind.value
                maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                delay(10)
                active.decrementAndGet()
            }
        }
        joinAll(j1, j2)
        assertEquals(1, maxActive.get())
        assertEquals(setOf("export", "clip"), observedKinds.toSet())
        assertNull(HeavyJobGate.activeKind.value)

        // Cancellation inside withExclusive must release the mutex and reset activeKind.
        val entered = CompletableDeferred<Unit>()
        val cancellingJob = launch {
            HeavyJobGate.withExclusive("captions", yieldProxy = false) {
                entered.complete(Unit)
                delay(10_000)
            }
        }
        entered.await()
        assertEquals("captions", HeavyJobGate.activeKind.value)
        cancellingJob.cancel()
        cancellingJob.join()
        assertNull(HeavyJobGate.activeKind.value)

        // Subsequent job must acquire the released mutex and complete cleanly.
        val result = HeavyJobGate.withExclusive("backup", yieldProxy = false) {
            assertEquals("backup", HeavyJobGate.activeKind.value)
            "ok"
        }
        assertEquals("ok", result)
        assertNull(HeavyJobGate.activeKind.value)
    }

    @Test
    fun yieldProxyHookInvokedOnlyWhenRequested() = runTest {
        val original = HeavyJobGate.yieldProxyAction
        var yields = 0
        HeavyJobGate.yieldProxyAction = { yields++ }
        try {
            HeavyJobGate.withExclusive("proxy", yieldProxy = false) {
                assertEquals(0, yields)
            }
            HeavyJobGate.withExclusive("export", yieldProxy = true) {
                assertEquals(1, yields)
            }
        } finally {
            HeavyJobGate.yieldProxyAction = original
        }
        assertNull(HeavyJobGate.activeKind.value)
    }

    @Test
    fun sanitizedForFormatStripsVideoAndHdrForAudioFormats() {
        val title = TitleLayer(
            startUs = 0L,
            durationUs = 2_000_000L,
            sourceStartUs = 0L,
            props = ClipProps(),
            style = TitleStyle(text = "Intro"),
            clipId = "t1",
        )
        val plan = RenderPlan(
            video = emptyList(),
            audio = emptyList(),
            durationUs = 2_000_000L,
            titles = listOf(title),
        )
        val cues = listOf(CaptionWords.sample("Hello world", 2_000_000L))
        val layers = listOf(ExportManager.CaptionLayer(cues))

        for (audioFormat in listOf(ExportFormat.M4A, ExportFormat.MP3, ExportFormat.WAV)) {
            val request = ExportManager.Request(
                plan = plan,
                settings = ExportSettings(
                    format = audioFormat,
                    hdr = true,
                    social = true,
                    socialDenoise = true,
                    burnCaptions = true,
                ),
                destination = null,
                title = "Audio export",
                captions = cues,
                captionLayers = layers,
            )
            val sanitized = request.sanitizedForFormat()
            assertTrue("captions must be cleared for $audioFormat", sanitized.captions.isEmpty())
            assertTrue("captionLayers must be cleared for $audioFormat", sanitized.captionLayers.isEmpty())
            assertTrue("titles must be cleared for $audioFormat", sanitized.plan.titles.isEmpty())
            assertFalse("hdr must be false for $audioFormat", sanitized.settings.hdr)
            assertFalse("social must be false for $audioFormat", sanitized.settings.social)
            assertFalse("socialDenoise must be false for $audioFormat", sanitized.settings.socialDenoise)
            assertFalse("burnCaptions must be false for $audioFormat", sanitized.settings.burnCaptions)
            assertEquals(audioFormat, sanitized.settings.format)
        }

        for (videoFormat in listOf(ExportFormat.MP4, ExportFormat.WEBM, ExportFormat.GIF)) {
            val request = ExportManager.Request(
                plan = plan,
                settings = ExportSettings(
                    format = videoFormat,
                    hdr = true,
                    social = true,
                    socialDenoise = true,
                    burnCaptions = true,
                ),
                destination = null,
                title = "Video export",
                captions = cues,
                captionLayers = layers,
            )
            val sanitized = request.sanitizedForFormat()
            assertEquals("request must be preserved for $videoFormat", request, sanitized)
            assertEquals(cues, sanitized.captions)
            assertEquals(layers, sanitized.captionLayers)
            assertEquals(listOf(title), sanitized.plan.titles)
            assertTrue(sanitized.settings.hdr)
            assertTrue(sanitized.settings.social)
            assertTrue(sanitized.settings.socialDenoise)
            assertTrue(sanitized.settings.burnCaptions)
        }
    }
}
