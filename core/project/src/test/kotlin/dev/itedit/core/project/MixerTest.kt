package dev.itedit.core.project

import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MixerTest {
    private val sec = 1_000_000L

    @Test fun laneGainFollowsFaderMuteAndSolo() {
        val v = Track("v", TrackKind.VIDEO, gainDb = -6f)
        val a = Track("a", TrackKind.AUDIO)
        assertEquals(AudioMath.dbToGain(-6f), Mixer.laneGain(v, listOf(v, a)), 1e-6f)
        assertEquals(0f, Mixer.laneGain(v.copy(audioMuted = true), listOf(v, a)))
        val soloA = a.copy(solo = true)
        assertEquals(0f, Mixer.laneGain(v, listOf(v, soloA)))
        assertEquals(1f, Mixer.laneGain(soloA, listOf(v, soloA)))
        // A solo on a hidden track or a text track does not silence the rest.
        val text = Track("t", TrackKind.TEXT, solo = true)
        assertEquals(1f, Mixer.laneGain(a, listOf(a, text, soloA.copy(muted = true))))
    }

    @Test fun metersMapPeaksToDbfs() {
        assertEquals(Mixer.METER_FLOOR_DB, Mixer.meterDb(0f))
        assertEquals(-6.02f, Mixer.meterDb(0.5f), 0.01f)
        assertEquals(0f, Mixer.meterFraction(-60f))
        assertEquals(1f, Mixer.meterFraction(0f))
    }

    @Test fun renderPlanCarriesLaneGainAndSkipsDuckingWhenMainIsSilent() {
        val d = ImportPlanner.place(
            ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty()),
            listOf(MediaRef("a", MediaKind.VIDEO, "a.mp4", "content://a", durationUs = 2 * sec)),
            0,
        ) { "c1" }.document
        val main = d.timeline.tracks.first { it.kind == TrackKind.VIDEO }
        val quiet = d.copy(timeline = Edits.setTrackMix(d.timeline, main.id, -12f, solo = false, audioMuted = false))
        val item = RenderPlan.from(quiet).video.filterIsInstance<RenderPlan.Segment.Item>().single()
        assertEquals(AudioMath.dbToGain(-12f), item.laneGain, 1e-6f)
        val muted = d.copy(timeline = Edits.setTrackMix(d.timeline, main.id, 0f, solo = false, audioMuted = true))
        assertTrue(RenderPlan.from(muted).duckRanges.isEmpty())
        assertTrue(RenderPlan.from(d).duckRanges.isNotEmpty())
    }

    @Test fun onlyLanesWithSoundCanBeMixedAndGainIsClamped() {
        val t = Timeline.empty()
        val subs = t.tracks.first { it.kind == TrackKind.SUBTITLE }
        assertFailsWith<EditException> { Edits.setTrackMix(t, subs.id, 0f, true, false) }
        val v = t.tracks.first { it.kind == TrackKind.VIDEO }
        assertEquals(Track.MAX_GAIN_DB, Edits.setTrackMix(t, v.id, 40f, false, false).track(v.id).gainDb)
    }

    @Test fun cleanVoiceCutsRumbleAndGatesQuietNoise() {
        val fs = 48_000.0
        val hp = AudioMath.Biquad.highPass(80.0, fs)
        assertTrue(20 * log10(hp.magnitude(20.0, fs)) < -20)
        assertEquals(0.0, 20 * log10(hp.magnitude(1000.0, fs)), 0.1)

        fun rms(amp: Double): Double {
            val gate = AudioMath.NoiseGate(fs)
            var sum = 0.0
            val n = fs.toInt()
            for (i in 0 until n) {
                val y = gate.process(amp * sin(2 * PI * 440 * i / fs))
                if (i >= n / 2) sum += y * y
            }
            return kotlin.math.sqrt(sum / (n / 2)) / (amp / kotlin.math.sqrt(2.0))
        }
        assertTrue(abs(rms(0.5) - 1.0) < 0.01, "speech-level signal passes")
        assertTrue(rms(0.0005) < 0.2, "hiss-level signal is lowered")
    }
}
