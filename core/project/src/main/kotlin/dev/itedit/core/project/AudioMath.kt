package dev.itedit.core.project

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure audio math for P2-07, shared by the processor in `core:media` and tested here. */
object AudioMath {
    /** Fade gain at [localUs] into a clip of [durationUs]: smooth S-curves over the fade lengths. */
    fun fadeGain(localUs: Long, durationUs: Long, fadeInUs: Long, fadeOutUs: Long): Float {
        var g = 1f
        if (fadeInUs > 0 && localUs < fadeInUs) g *= smooth(localUs.toFloat() / fadeInUs)
        val toEnd = durationUs - localUs
        if (fadeOutUs > 0 && toEnd < fadeOutUs) g *= smooth(toEnd.toFloat() / fadeOutUs)
        return g
    }

    private fun smooth(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3 - 2 * c)
    }

    /**
     * Ducking gain at timeline [timeUs]: [depthDb] (negative) inside any of [ranges], ramping over [rampUs] at the
     * edges, 1 elsewhere.
     */
    fun duckGain(timeUs: Long, ranges: List<LongRange>, depthDb: Float = -12f, rampUs: Long = 250_000): Float {
        var amount = 0f
        for (r in ranges) {
            val a = when {
                timeUs < r.first - rampUs || timeUs > r.last + rampUs -> 0f
                timeUs < r.first -> 1f - (r.first - timeUs).toFloat() / rampUs
                timeUs > r.last -> 1f - (timeUs - r.last).toFloat() / rampUs
                else -> 1f
            }
            if (a > amount) amount = a
        }
        return dbToGain(depthDb * amount)
    }

    fun dbToGain(db: Float): Float = 10f.pow(db / 20f)

    /** RBJ cookbook biquad, direct form I, one channel. */
    class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }

        fun reset() { x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0 }

        /** Gain magnitude at [freq] Hz for sample rate [fs]. */
        fun magnitude(freq: Double, fs: Double): Double {
            val w = 2 * PI * freq / fs
            val (cr, ci) = cos(w) to -sin(w)
            val (c2r, c2i) = cos(2 * w) to -sin(2 * w)
            val nr = b0 + b1 * cr + b2 * c2r
            val ni = b1 * ci + b2 * c2i
            val dr = 1 + a1 * cr + a2 * c2r
            val di = a1 * ci + a2 * c2i
            return sqrt((nr * nr + ni * ni) / (dr * dr + di * di))
        }

        companion object {
            private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
                Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

            fun lowShelf(freq: Double, gainDb: Double, fs: Double): Biquad {
                val a = 10.0.pow(gainDb / 40)
                val w = 2 * PI * freq / fs
                val alpha = sin(w) / 2 * sqrt(2.0)
                val c = cos(w)
                val s = 2 * sqrt(a) * alpha
                return make(
                    a * ((a + 1) - (a - 1) * c + s), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - s),
                    (a + 1) + (a - 1) * c + s, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - s,
                )
            }

            fun highShelf(freq: Double, gainDb: Double, fs: Double): Biquad {
                val a = 10.0.pow(gainDb / 40)
                val w = 2 * PI * freq / fs
                val alpha = sin(w) / 2 * sqrt(2.0)
                val c = cos(w)
                val s = 2 * sqrt(a) * alpha
                return make(
                    a * ((a + 1) + (a - 1) * c + s), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - s),
                    (a + 1) - (a - 1) * c + s, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - s,
                )
            }

            /** Butterworth high-pass (Q 0.707): cuts rumble and handling noise below [freq]. */
            fun highPass(freq: Double, fs: Double): Biquad {
                val w = 2 * PI * freq / fs
                val alpha = sin(w) / (2 * 0.70710678)
                val c = cos(w)
                return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
            }

            fun peaking(freq: Double, gainDb: Double, q: Double, fs: Double): Biquad {
                val a = 10.0.pow(gainDb / 40)
                val w = 2 * PI * freq / fs
                val alpha = sin(w) / (2 * q)
                val c = cos(w)
                return make(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
            }
        }
    }

    /**
     * Soft downward expander for "Clean voice" (P2-19): below [thresholdDb] the level drops 2:1, never by more
     * than [floorDb], so hiss and room tone between words fade without chopping speech. Opens in ~5 ms, closes in
     * ~150 ms. One instance per channel; not thread-safe.
     */
    class NoiseGate(fs: Double, thresholdDb: Float = -45f, floorDb: Float = -18f) {
        private val threshold = dbToGain(thresholdDb).toDouble()
        private val floor = dbToGain(floorDb).toDouble()
        private val envRelease = kotlin.math.exp(-1.0 / (0.05 * fs))
        private val open = 1 - kotlin.math.exp(-1.0 / (0.005 * fs))
        private val close = 1 - kotlin.math.exp(-1.0 / (0.15 * fs))
        private var env = 0.0
        private var gain = 1.0

        fun process(x: Double): Double {
            val a = kotlin.math.abs(x)
            env = if (a > env) a else env * envRelease
            val target = if (env >= threshold) 1.0 else maxOf(floor, env / threshold)
            gain += (target - gain) * if (target > gain) open else close
            return x * gain
        }

        fun reset() {
            env = 0.0
            gain = 1.0
        }
    }

    /**
     * Constant-power pan (N-35) as (left, right) gains, scaled so the centre is (1, 1): a centred clip sounds
     * exactly as before, and hard left/right keeps the same loudness (+3 dB on the one side).
     */
    fun panGains(pan: Float): Pair<Float, Float> {
        val a = (pan.coerceIn(-1f, 1f) + 1f) * (Math.PI / 4).toFloat()
        val k = kotlin.math.sqrt(2f)
        return kotlin.math.cos(a) * k to kotlin.math.sin(a) * k
    }

    /**
     * Feed-forward voice compressor (N-35): above [thresholdDb] the level rises only 1/[ratio] as fast, with
     * [makeupDb] added back. Peak envelope with fast attack and slower release, so words don't pump.
     */
    class Compressor(
        fs: Double,
        private val thresholdDb: Float = -24f,
        private val ratio: Float = 3f,
        private val makeupDb: Float = 6f,
    ) {
        private val attack = kotlin.math.exp(-1.0 / (0.005 * fs))
        private val release = kotlin.math.exp(-1.0 / (0.12 * fs))
        private val makeup = dbToGain(makeupDb).toDouble()
        private var env = 0.0

        /** Gain the compressor applies at an input level of [db] dBFS, once settled. */
        fun staticGainDb(db: Float): Float =
            makeupDb - if (db > thresholdDb) (db - thresholdDb) * (1 - 1 / ratio) else 0f

        fun process(x: Double): Double {
            val a = kotlin.math.abs(x)
            env = if (a > env) attack * env + (1 - attack) * a else release * env + (1 - release) * a
            if (env < 1e-6) return x * makeup
            val db = (20 * kotlin.math.log10(env)).toFloat()
            return x * dbToGain(staticGainDb(db))
        }

        fun reset() {
            env = 0.0
        }
    }

    /** The 3-band EQ: low shelf 200 Hz, bell 1 kHz, high shelf 5 kHz. */
    fun eqBands(lowDb: Float, midDb: Float, highDb: Float, fs: Double): List<Biquad> = listOf(
        Biquad.lowShelf(200.0, lowDb.toDouble(), fs),
        Biquad.peaking(1000.0, midDb.toDouble(), 0.9, fs),
        Biquad.highShelf(5000.0, highDb.toDouble(), fs),
    )
}
