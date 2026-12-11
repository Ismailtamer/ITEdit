package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip

/**
 * Offline captions (P3-01): pure helpers around whisper.cpp output. The native side returns plain lines
 * (`S\tt0\tt1\ttext` per segment, `W\tt0\tt1\ttext` per word, times in ms from the start of the audio it was
 * given, and `L\t0\t0\tcode` for the language Whisper used); these turn them into caption cues on the timeline,
 * split for reading.
 */
object Transcripts {

    data class Word(val startMs: Long, val endMs: Long, val text: String)
    /** [language] is the ISO code the engine heard, when it says; [speaker] a label such as "Speaker 1". */
    data class Segment(
        val startMs: Long,
        val endMs: Long,
        val text: String,
        val words: List<Word>,
        val language: String? = null,
        val speaker: String? = null,
    )

    /** Parses the native result. Words attach to the segment before them; blank and malformed lines are skipped. */
    fun parse(native: String): List<Segment> {
        val out = mutableListOf<Segment>()
        var language: String? = null
        for (line in native.lineSequence()) {
            val parts = line.split('\t', limit = 4)
            if (parts.size < 4) continue
            val t0 = parts[1].toLongOrNull() ?: continue
            val t1 = parts[2].toLongOrNull() ?: continue
            when (parts[0]) {
                "L" -> language = parts[3].trim().ifEmpty { null }
                "S" -> out += Segment(t0, maxOf(t0, t1), parts[3].trim(), emptyList(), language)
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
                if (text.isNotEmpty() && end > start) out += SubtitleCue(start, end, text, seg.speaker)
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

    /** Who speaks when, from on-device diarization; [speaker] counts from 0. */
    data class Turn(val startMs: Long, val endMs: Long, val speaker: Int)

    /**
     * Labels [segments] with the [turns] they overlap most, word by word: a segment whose words change speaker is
     * split there. Speakers are named "Speaker 1", "Speaker 2"... in order of first speaking. Words no turn
     * covers take the speaker before them.
     */
    fun assignSpeakers(segments: List<Segment>, turns: List<Turn>): List<Segment> {
        if (turns.isEmpty()) return segments
        fun who(start: Long, end: Long): Int? = turns
            .map { it.speaker to (minOf(end, it.endMs) - maxOf(start, it.startMs)) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }?.first
        val raw = mutableListOf<Pair<Segment, Int?>>()
        for (seg in segments) {
            if (seg.words.isEmpty()) {
                raw += seg to who(seg.startMs, seg.endMs)
                continue
            }
            var last: Int? = null
            val runs = mutableListOf<Pair<Int?, MutableList<Word>>>()
            for (w in seg.words) {
                val id = who(w.startMs, maxOf(w.endMs, w.startMs + 1)) ?: last
                if (runs.isEmpty() || id != runs.last().first) runs += id to mutableListOf()
                runs.last().second += w
                last = id
            }
            raw += runs.map { (id, words) ->
                val text = if (runs.size == 1) seg.text else words.joinToString("") { it.text }.trim()
                seg.copy(startMs = words.first().startMs, endMs = words.last().endMs, text = text, words = words) to id
            }
        }
        val names = LinkedHashMap<Int, String>()
        return raw.map { (seg, id) ->
            seg.copy(speaker = id?.let { names.getOrPut(it) { "Speaker ${names.size + 1}" } })
        }
    }

    /**
     * Splits 16 kHz mono [pcm] into pieces of at most [maxMs], cut at the quietest 20 ms in the last [searchMs] of
     * each piece, so a cut falls in a pause rather than mid-word. Used for videos that switch language: Whisper picks
     * one language per piece it hears, so short pieces let each phrase have its own. Returns [start, end) sample
     * ranges covering all of [pcm].
     */
    fun chunks(pcm: FloatArray, maxMs: Long = 28_000, searchMs: Long = 8_000): List<IntRange> {
        val frame = WHISPER_RATE / 50
        val max = (maxMs * WHISPER_RATE / 1000).toInt()
        val search = (searchMs * WHISPER_RATE / 1000).toInt().coerceAtMost(max - frame)
        val out = mutableListOf<IntRange>()
        var from = 0
        while (from < pcm.size) {
            if (pcm.size - from <= max) {
                out += from until pcm.size
                break
            }
            var cut = from + max
            var quietest = Double.MAX_VALUE
            var at = from + max - frame
            while (at >= from + max - search) {
                var energy = 0.0
                for (i in at until at + frame) energy += pcm[i] * pcm[i]
                if (energy < quietest) {
                    quietest = energy
                    cut = at + frame / 2
                }
                at -= frame
            }
            out += from until cut
            from = cut
        }
        return out
    }

    /**
     * 16 kHz mono audio with its long quiet stretches cut out, and the way back to the original times. Whisper's
     * encoder costs the same for 30 s of silence as for 30 s of speech, so skipping pauses, intros and gaps saves time.
     */
    class Squeezed internal constructor(val pcm: FloatArray, private val keptAt: IntArray, private val originalAt: IntArray) {
        /** A time in [pcm] (ms) mapped to the original audio. */
        fun toOriginalMs(ms: Long): Long {
            val sample = ms * WHISPER_RATE / 1000
            var i = keptAt.size - 1
            while (i > 0 && keptAt[i] > sample) i--
            return (originalAt[i] + sample - keptAt[i]) * 1000 / WHISPER_RATE
        }

        /** [segments] heard in [pcm], with every time moved back to the original audio. */
        fun restore(segments: List<Segment>): List<Segment> = segments.map { s ->
            s.copy(
                startMs = toOriginalMs(s.startMs), endMs = toOriginalMs(s.endMs),
                words = s.words.map { w -> w.copy(startMs = toOriginalMs(w.startMs), endMs = toOriginalMs(w.endMs)) },
            )
        }
    }

    /**
     * Cuts quiet stretches longer than [minGapMs] out of 16 kHz mono [pcm], keeping [padMs] of each edge so words
     * are never clipped. Quiet is relative to the loud parts, so soft recordings keep their speech.
     */
    fun skipSilence(pcm: FloatArray, minGapMs: Long = 1_500, padMs: Long = 300): Squeezed {
        val frame = WHISPER_RATE / 50
        val frames = pcm.size / frame
        val rms = FloatArray(frames) { f ->
            var e = 0.0
            for (i in f * frame until (f + 1) * frame) e += pcm[i] * pcm[i]
            kotlin.math.sqrt(e / frame).toFloat()
        }
        val loud = rms.sortedArray().let { if (it.isEmpty()) 0f else it[(it.size * 95) / 100] }
        val quiet = minOf(0.01f, loud * 0.05f)
        val minGap = (minGapMs * 50 / 1000).toInt()
        val pad = (padMs * 50 / 1000).toInt()
        // Cut ranges in frames: the middle of each long quiet run.
        val cuts = mutableListOf<IntRange>()
        var f = 0
        while (f < frames) {
            if (rms[f] > quiet) { f++; continue }
            val start = f
            while (f < frames && rms[f] <= quiet) f++
            if (f - start >= minGap) {
                val from = if (start == 0) 0 else start + pad
                val to = if (f == frames) frames else f - pad
                if (to > from) cuts += from until to
            }
        }
        if (cuts.isEmpty()) return Squeezed(pcm, intArrayOf(0), intArrayOf(0))
        val keptAt = mutableListOf<Int>()
        val originalAt = mutableListOf<Int>()
        val out = FloatArray(pcm.size)
        var written = 0
        var from = 0
        fun keep(until: Int) {
            if (until <= from) return
            keptAt += written
            originalAt += from
            pcm.copyInto(out, written, from, until)
            written += until - from
        }
        for (c in cuts) {
            keep(c.first * frame)
            from = if (c.last + 1 == frames) pcm.size else (c.last + 1) * frame
        }
        keep(pcm.size)
        if (keptAt.isEmpty()) return Squeezed(FloatArray(0), intArrayOf(0), intArrayOf(0))
        return Squeezed(out.copyOf(written), keptAt.toIntArray(), originalAt.toIntArray())
    }

    /** "About 4 min left" from the time spent so far and the share done (0..1); null until there is enough to judge. */
    fun timeLeft(elapsedMs: Long, done: Double): String? {
        if (done < 0.02 || elapsedMs < 5_000) return null
        val leftS = (elapsedMs * (1 - done) / done / 1000).toLong()
        return when {
            leftS < 60 -> "under a minute left"
            else -> "about ${(leftS + 30) / 60} min left"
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
