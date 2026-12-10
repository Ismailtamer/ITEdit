package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip

/**
 * Offline captions (P3-01): pure helpers around whisper.cpp output. The native side returns plain lines
 * (`S\tt0\tt1\ttext` per segment, `W\tt0\tt1\ttext` per word, times in ms from the start of the audio it was
 * given); these turn them into caption cues on the timeline, split for reading.
 */
object Transcripts {

    data class Word(val startMs: Long, val endMs: Long, val text: String)
    data class Segment(val startMs: Long, val endMs: Long, val text: String, val words: List<Word>)

    /** Parses the native result. Words attach to the segment before them; blank and malformed lines are skipped. */
    fun parse(native: String): List<Segment> {
        val out = mutableListOf<Segment>()
        for (line in native.lineSequence()) {
            val parts = line.split('\t', limit = 4)
            if (parts.size < 4) continue
            val t0 = parts[1].toLongOrNull() ?: continue
            val t1 = parts[2].toLongOrNull() ?: continue
            when (parts[0]) {
                "S" -> out += Segment(t0, maxOf(t0, t1), parts[3].trim(), emptyList())
                "W" -> if (out.isNotEmpty() && parts[3].isNotBlank()) {
                    val last = out.removeAt(out.lastIndex)
                    out += last.copy(words = last.words + Word(t0, maxOf(t0, t1), parts[3]))
                }
            }
        }
        return out.filter { it.text.isNotBlank() }
    }

    /**
     * Cues for [clip], given [segments] timed from the clip's source start. Source time maps to timeline time
     * through the clip's speed; anything outside the clip is dropped. Cues hold at most [maxChars] characters
     * and [maxDurationUs], and break after sentence ends. With [dropFillers], "um"/"uh" are left out of the text.
     */
    fun cues(
        clip: Clip,
        segments: List<Segment>,
        maxChars: Int = 42,
        maxDurationUs: Long = 5_000_000,
        dropFillers: Boolean = false,
    ): List<SubtitleCue> {
        val base = clip.speed.timeOf(clip.sourceStartUs)
        fun toTimeline(ms: Long): Long = clip.startUs + clip.speed.timeOf(clip.sourceStartUs + ms * 1_000) - base
        val out = mutableListOf<SubtitleCue>()
        for (seg in segments) {
            val words = seg.words.ifEmpty { listOf(Word(seg.startMs, seg.endMs, seg.text)) }
            var group = mutableListOf<Word>()
            fun flush() {
                if (group.isEmpty()) return
                val joined = group.joinToString("") { it.text }.trim().replace(Regex("\\s+"), " ")
                val text = if (dropFillers) Fillers.stripHesitations(joined) else joined
                val start = toTimeline(group.first().startMs).coerceIn(clip.startUs, clip.endUs)
                val end = toTimeline(group.last().endMs).coerceIn(clip.startUs, clip.endUs)
                if (text.isNotEmpty() && end > start) out += SubtitleCue(start, end, text)
                group = mutableListOf()
            }
            for (w in words) {
                if (group.isNotEmpty()) {
                    val chars = group.sumOf { it.text.length } + w.text.length
                    val span = (w.endMs - group.first().startMs) * 1_000
                    if (chars > maxChars || span > maxDurationUs) flush()
                }
                group += w
                if (w.text.trimEnd().lastOrNull() in SENTENCE_END) flush()
            }
            flush()
        }
        // Cues on one track must not overlap.
        return out.sortedBy { it.startUs }.fold(mutableListOf()) { acc, c ->
            val prev = acc.lastOrNull()
            if (prev != null && c.startUs < prev.endUs) {
                if (c.endUs > prev.endUs) acc += c.copy(startUs = prev.endUs)
            } else {
                acc += c
            }
            acc
        }
    }

    /**
     * Interleaved PCM ([channels], [sampleRate] Hz, -1..1) to mono 16 kHz, what Whisper expects. Averages the
     * channels, then box-filters and linearly interpolates down (or up) to 16 kHz.
     */
    fun toMono16k(pcm: FloatArray, channels: Int, sampleRate: Int): FloatArray {
        require(channels > 0 && sampleRate > 0)
        val frames = pcm.size / channels
        val mono = FloatArray(frames) { f ->
            var s = 0f
            for (c in 0 until channels) s += pcm[f * channels + c]
            s / channels
        }
        if (sampleRate == WHISPER_RATE) return mono
        val ratio = sampleRate.toDouble() / WHISPER_RATE
        val outLen = (frames / ratio).toInt()
        val box = maxOf(1, ratio.toInt())
        return FloatArray(outLen) { i ->
            val pos = i * ratio
            val i0 = pos.toInt()
            val frac = (pos - i0).toFloat()
            fun avg(at: Int): Float {
                var s = 0f
                var n = 0
                for (k in at until minOf(at + box, frames)) { s += mono[k]; n++ }
                return if (n == 0) 0f else s / n
            }
            val a = avg(i0)
            val b = avg(minOf(i0 + 1, frames - 1))
            a + (b - a) * frac
        }
    }

    const val WHISPER_RATE = 16_000
    private val SENTENCE_END = setOf('.', '!', '?', '؟', '。')
}
