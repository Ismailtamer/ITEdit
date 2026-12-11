package dev.itedit.core.whisper

import java.io.File

/** What the phone's CPU offers, read once from the kernel, so speech runs on the right cores with the right maths. */
internal object CpuInfo {

    /** Dot product and half-precision float support (ARMv8.2), which the fast whisper.cpp build needs. */
    val hasFastMath: Boolean by lazy {
        val features = runCatching { File("/proc/cpuinfo").readLines() }.getOrDefault(emptyList())
            .filter { it.startsWith("Features") }
        features.isNotEmpty() && features.all { line ->
            val flags = line.substringAfter(':').trim().split(Regex("\\s+")).toSet()
            "asimddp" in flags && "fphp" in flags && "asimdhp" in flags
        }
    }

    /**
     * Threads for whisper.cpp: the big and middle cores, leaving out the slowest cluster. Its threads wait for each
     * other at every step, so one slow little core holds all of them back. 4 to 8.
     */
    val fastCores: Int by lazy {
        val all = Runtime.getRuntime().availableProcessors()
        val maxFreq = (0 until all).mapNotNull { cpu ->
            runCatching { File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
        val slowest = maxFreq.minOrNull()
        val fast = if (maxFreq.size == all && slowest != null) maxFreq.count { it > slowest } else 0
        (if (fast > 0) fast else all).coerceIn(minOf(4, all), 8)
    }
}
