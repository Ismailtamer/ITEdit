package dev.itedit.core.project

import dev.itedit.core.project.SceneChanges.Move

/**
 * Music and B-roll matching (N-41), offline. The mood comes from the script's words plus how the footage moves
 * (cut rate, camera moves); each mood maps to search words for the free music library and a tempo range.
 * B-roll slots pair each script line with a few picture keywords and a spot where a cutaway fits.
 */
object Matching {

    enum class Mood(val label: String, val musicQuery: String, val bpm: IntRange) {
        CALM("Calm", "calm ambient piano", 60..90),
        HAPPY("Happy", "happy upbeat acoustic", 100..130),
        ENERGETIC("Energetic", "energetic electronic dance", 120..150),
        EPIC("Epic", "epic cinematic orchestral", 80..140),
        TENSE("Tense", "tense suspense dark", 70..120),
        SAD("Sad", "sad emotional piano", 55..85),
        ROMANTIC("Romantic", "romantic soft acoustic", 60..95),
        MYSTERY("Mystery", "mystery ambient eerie", 60..100),
    }

    private val words: Map<Mood, Set<String>> = mapOf(
        Mood.CALM to setOf("calm", "relax", "peace", "peaceful", "quiet", "gentle", "slow", "breathe", "nature", "sleep", "meditation", "هدوء", "سلام", "راحة"),
        Mood.HAPPY to setOf("happy", "fun", "joy", "smile", "laugh", "party", "celebrate", "love it", "amazing", "great", "summer", "friends", "سعادة", "فرح", "احتفال"),
        Mood.ENERGETIC to setOf("fast", "run", "race", "speed", "workout", "gym", "sport", "action", "jump", "go", "hustle", "energy", "اسرع", "سرعة", "رياضة"),
        Mood.EPIC to setOf("epic", "journey", "mountain", "victory", "win", "hero", "legend", "history", "empire", "war", "glory", "adventure", "بطل", "مجد", "رحلة"),
        Mood.TENSE to setOf("danger", "fear", "threat", "crash", "chase", "fight", "attack", "escape", "dark", "panic", "scream", "warning", "خطر", "خوف", "هروب"),
        Mood.SAD to setOf("sad", "lost", "loss", "cry", "tears", "alone", "miss", "goodbye", "grief", "memory", "lonely", "حزن", "فراق", "وحدة", "دموع"),
        Mood.ROMANTIC to setOf("love", "kiss", "heart", "wedding", "together", "romance", "date", "forever", "beloved", "حب", "قلب", "عشق"),
        Mood.MYSTERY to setOf("mystery", "secret", "hidden", "unknown", "strange", "shadow", "ghost", "night", "clue", "why", "سر", "غموض", "ظلام"),
    )

    /** Footage evidence for the mood: how fast it cuts and how the camera moves. */
    class Footage(val scenes: List<SceneChanges.Scene>, val changes: List<SceneChanges.Change>) {
        val durationUs: Long get() = (scenes.lastOrNull()?.endUs ?: 0L) - (scenes.firstOrNull()?.startUs ?: 0L)
        val cutsPerMinute: Float get() = if (durationUs <= 0) 0f else changes.count { it.kind == SceneChanges.Kind.CUT } * 60_000_000f / durationUs
    }

    data class Suggestion(val mood: Mood, val score: Float, val reasons: List<String>) {
        val musicQuery: String get() = mood.musicQuery
    }

    private fun tokens(text: String) = ScriptAlign.plainText(text).lowercase()
        .split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }

    /** Best moods first (score 0 ones are dropped). Empty input gives no suggestion. */
    fun moods(script: String, footage: Footage? = null): List<Suggestion> {
        val toks = tokens(script)
        val text = " " + toks.joinToString(" ") + " "
        val score = Mood.entries.associateWith { 0f }.toMutableMap()
        val why = Mood.entries.associateWith { mutableListOf<String>() }
        for ((mood, list) in words) for (w in list) {
            val n = if (w.contains(' ')) Regex(" ${Regex.escape(w)} ").findAll(text).count() else toks.count { it == w }
            if (n > 0) { score[mood] = score.getValue(mood) + n; why.getValue(mood) += "\"$w\" in script" }
        }
        if (footage != null && footage.durationUs > 2_000_000) {
            fun add(m: Mood, v: Float, r: String) { score[m] = score.getValue(m) + v; why.getValue(m) += r }
            val cpm = footage.cutsPerMinute
            if (cpm >= 25) add(Mood.ENERGETIC, 2f, "fast cuts (${cpm.toInt()}/min)")
            else if (cpm <= 6) add(Mood.CALM, 1f, "slow cutting")
            val total = footage.scenes.sumOf { it.durationUs }.coerceAtLeast(1L)
            fun share(vararg m: Move) = footage.scenes.filter { it.move in m }.sumOf { it.durationUs }.toFloat() / total
            if (share(Move.SHAKY) > 0.3f) add(Mood.TENSE, 1.5f, "handheld camera")
            if (share(Move.ZOOM_IN) > 0.25f) add(Mood.TENSE, 1f, "slow push-ins")
            if (share(Move.ZOOM_OUT, Move.PAN_LEFT, Move.PAN_RIGHT) > 0.3f) add(Mood.EPIC, 1f, "sweeping camera moves")
            if (share(Move.STATIC) > 0.7f) add(Mood.CALM, 0.5f, "locked-off shots")
            val spikes = footage.changes.count { it.kind == SceneChanges.Kind.SPIKE || it.kind == SceneChanges.Kind.FLASH }
            if (spikes * 60_000_000f / footage.durationUs >= 6) add(Mood.ENERGETIC, 1.5f, "sudden motion and flashes")
        }
        return score.filterValues { it > 0f }.map { (m, v) -> Suggestion(m, v, why.getValue(m)) }.sortedByDescending { it.score }
    }

    /** What a B-roll cutaway shows, when it starts and how long it should stay. */
    data class BrollSlot(val startUs: Long, val endUs: Long, val query: String, val line: String)

    private val stop = ("a an the and or but if then so of to in on at for with from by as is are was were be been being it its this that these those " +
        "i you he she we they me my your our their him her them us do does did have has had will would can could should not no yes very just really " +
        "about into over than too also more most some any all one two get got going gonna like what when where who how which there here out up down " +
        "في من على الى إلى عن مع هذا هذه ذلك التي الذي هو هي انا نحن هم كان يكون").split(' ').toSet()

    /** The most telling words of a line: longest and repeated first, at most [max]. */
    fun keywords(line: String, max: Int = 3): List<String> {
        val ws = tokens(line).filter { it.length > 2 && it !in stop && !it.all(Char::isDigit) }
        val count = ws.groupingBy { it }.eachCount()
        return ws.distinct().sortedWith(compareByDescending<String> { count.getValue(it) }.thenByDescending { it.length }).take(max)
            .let { top -> ws.distinct().filter { it in top } }
    }

    /**
     * One slot per script line that has picture words. Timed segments place the slot inside the line (a short cutaway
     * in its middle, [cutawayUs] long, clamped to the line); a slot snaps to a detected change within [snapUs].
     */
    fun brollSlots(segments: List<Transcripts.Segment>, changes: List<SceneChanges.Change> = emptyList(), cutawayUs: Long = 3_000_000, snapUs: Long = 400_000): List<BrollSlot> =
        segments.mapNotNull { seg ->
            val kw = keywords(seg.text)
            if (kw.isEmpty()) return@mapNotNull null
            val s = seg.startMs * 1000
            val e = seg.endMs * 1000
            val len = minOf(cutawayUs, e - s)
            if (len < 1_000_000) return@mapNotNull null
            var start = s + (e - s - len) / 2
            changes.minByOrNull { kotlin.math.abs(it.timeUs - start) }?.takeIf { kotlin.math.abs(it.timeUs - start) <= snapUs }
                ?.let { start = it.timeUs.coerceIn(s, e - len) }
            BrollSlot(start, start + len, kw.joinToString(" "), seg.text.trim())
        }

    /** Script text with no timing: splits into sentences and spreads them evenly over [durationUs]. */
    fun evenSegments(script: String, durationUs: Long): List<Transcripts.Segment> {
        val lines = ScriptAlign.plainText(script).split(Regex("(?<=[.!?؟])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || durationUs <= 0) return emptyList()
        val step = durationUs / lines.size
        return lines.mapIndexed { i, t -> Transcripts.Segment(i * step / 1000, (i + 1) * step / 1000, t, emptyList()) }
    }
}
