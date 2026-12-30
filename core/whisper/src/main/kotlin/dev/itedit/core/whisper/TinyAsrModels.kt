package dev.itedit.core.whisper

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * TinyASR models (Apache-2.0, huggingface.co/TelegramMessenger/TinyASR). Not bundled: each ~30-38 MB model (several
 * languages share one) downloads once, on the tap that first needs it, and is unzipped into app storage. Plus
 * Silero VAD (MIT, ~2 MB) the same way.
 */
object TinyAsrModels {

    private const val BASE_URL = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/"

    /** Which model file (without `.tzf.gz`) knows each language code the caption sheet offers. */
    private val MODEL_OF = mapOf(
        "en" to "en-es-it-pt", "es" to "en-es-it-pt", "it" to "en-es-it-pt", "pt" to "en-es-it-pt",
        "fr" to "fr-de", "de" to "fr-de", "ru" to "en-ru-uk", "uk" to "en-ru-uk",
        "ar" to "ar", "fa" to "fa", "he" to "he", "tr" to "tr-az", "az" to "tr-az",
        "hi" to "hi-mr-ur", "mr" to "hi-mr-ur", "ur" to "hi-mr-ur", "bn" to "bn",
        "id" to "id-ms", "ms" to "id-ms", "ja" to "ja", "zh" to "zh", "yue" to "yue", "ko" to "ko",
        "vi" to "vi", "th" to "th-lo", "lo" to "th-lo", "el" to "el", "pl" to "pl-cs-sk", "cs" to "pl-cs-sk",
        "sk" to "pl-cs-sk", "nl" to "nl-sv-no-da-is-af", "sv" to "nl-sv-no-da-is-af", "da" to "nl-sv-no-da-is-af",
        "ro" to "ro-sq", "bg" to "bg-sr-hr-bs-sl-mk", "sr" to "bg-sr-hr-bs-sl-mk", "hr" to "bg-sr-hr-bs-sl-mk",
        "hu" to "hu-fi-et", "fi" to "hu-fi-et", "et" to "hu-fi-et", "ta" to "ta-te-kn-ml", "te" to "ta-te-kn-ml",
        "kk" to "kk-ky", "ky" to "kk-ky", "ka" to "ka-hy", "hy" to "ka-hy", "uz" to "uz", "tg" to "tg",
    )

    /** The model name for [language] (a code such as "ar"), or null when TinyASR has none. */
    fun modelFor(language: String): String? = MODEL_OF[language.lowercase().substringBefore('-')]

    /** Download size in MB of [model] (the gzip on Hugging Face), for the sheet. */
    fun sizeMb(model: String): Int = when (model) {
        "ar" -> 30; "en-es-it-pt" -> 31; "fr-de", "en-ru-uk", "hi-mr-ur", "id-ms", "tr-az", "pl-cs-sk" -> 31
        "en-fa", "en-km" -> 29; "ja", "yue", "gu-bn-pa-si-or-as", "ta-te-kn-ml", "zh" -> 38
        else -> 36
    }

    fun supports(language: String): Boolean = modelFor(language) != null

    fun dir(context: Context): File = File(context.filesDir, "tinyasr")

    fun modelFile(context: Context, model: String): File = File(dir(context), "$model.tzf")

    fun vadFile(context: Context): File = File(dir(context), "silero_vad.onnx")

    fun installed(context: Context, model: String): Boolean =
        modelFile(context, model).length() > MIN_MODEL_BYTES && vadFile(context).length() > MIN_VAD_BYTES

    /** Downloads and unzips [model] and the VAD when missing. [onProgress] gets 0..100 or -1 when the size is unknown. */
    suspend fun ensure(context: Context, model: String, onProgress: (Int) -> Unit) {
        if (vadFile(context).length() <= MIN_VAD_BYTES) fetchGz("silero_vad.onnx", vadFile(context), MIN_VAD_BYTES) { }
        if (modelFile(context, model).length() <= MIN_MODEL_BYTES) fetchGz("$model.tzf", modelFile(context, model), MIN_MODEL_BYTES, onProgress)
    }

    /** Frees one downloaded model; it downloads again when next used. */
    fun delete(context: Context, model: String) {
        modelFile(context, model).delete()
    }

    private suspend fun fetchGz(name: String, target: File, minBytes: Long, onProgress: (Int) -> Unit) {
        val gz = File(target.parentFile, "$name.gz")
        WhisperModels.fetch("$BASE_URL$name.gz", gz, 1024 * 1024, onProgress)
        withContext(Dispatchers.IO) {
            val part = File(target.parentFile, "$name.part")
            try {
                GZIPInputStream(gz.inputStream().buffered()).use { input -> part.outputStream().use { input.copyTo(it) } }
                if (part.length() < minBytes || !part.renameTo(target)) error("Couldn't unpack the TinyASR model. Try again.")
            } finally {
                part.delete()
                gz.delete()
            }
        }
    }

    private const val MIN_MODEL_BYTES = 10L * 1024 * 1024
    private const val MIN_VAD_BYTES = 1L * 1024 * 1024
}
