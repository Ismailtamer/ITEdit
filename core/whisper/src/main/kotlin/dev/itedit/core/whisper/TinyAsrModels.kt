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

    /** TinyASR language (code, name) with the model file (without `.tzf.gz`) that knows it; the first four lead the list. */
    class Language(val code: String, val name: String, val model: String)

    val LANGUAGES: List<Language> = listOf(
        Language("ar", "Arabic", "ar"), Language("en", "English", "en-es-it-pt"),
        Language("it", "Italian", "en-es-it-pt"), Language("fr", "French", "fr-de"),
        Language("es", "Spanish", "en-es-it-pt"), Language("pt", "Portuguese", "en-es-it-pt"), Language("de", "German", "fr-de"),
        Language("ru", "Russian", "en-ru-uk"), Language("uk", "Ukrainian", "en-ru-uk"),
        Language("tr", "Turkish", "tr-az"), Language("az", "Azerbaijani", "tr-az"),
        Language("fa", "Persian", "fa"), Language("he", "Hebrew", "he"), Language("el", "Greek", "el"),
        Language("hi", "Hindi", "hi-mr-ur"), Language("mr", "Marathi", "hi-mr-ur"), Language("ur", "Urdu", "hi-mr-ur"),
        Language("bn", "Bengali", "bn"), Language("id", "Indonesian", "id-ms"), Language("ms", "Malay", "id-ms"),
        Language("ja", "Japanese", "ja"), Language("zh", "Chinese", "zh"), Language("yue", "Cantonese", "yue"),
        Language("ko", "Korean", "ko"), Language("vi", "Vietnamese", "vi"), Language("th", "Thai", "th-lo"), Language("lo", "Lao", "th-lo"),
        Language("pl", "Polish", "pl-cs-sk"), Language("cs", "Czech", "pl-cs-sk"), Language("sk", "Slovak", "pl-cs-sk"),
        Language("nl", "Dutch", "nl-sv-no-da-is-af"), Language("sv", "Swedish", "nl-sv-no-da-is-af"), Language("da", "Danish", "nl-sv-no-da-is-af"),
        Language("ro", "Romanian", "ro-sq"), Language("bg", "Bulgarian", "bg-sr-hr-bs-sl-mk"), Language("sr", "Serbian", "bg-sr-hr-bs-sl-mk"),
        Language("hr", "Croatian", "bg-sr-hr-bs-sl-mk"), Language("hu", "Hungarian", "hu-fi-et"), Language("fi", "Finnish", "hu-fi-et"),
        Language("et", "Estonian", "hu-fi-et"), Language("ta", "Tamil", "ta-te-kn-ml"), Language("te", "Telugu", "ta-te-kn-ml"),
        Language("kk", "Kazakh", "kk-ky"), Language("ky", "Kyrgyz", "kk-ky"), Language("ka", "Georgian", "ka-hy"), Language("hy", "Armenian", "ka-hy"),
        Language("uz", "Uzbek", "uz"), Language("tg", "Tajik", "tg"),
    )

    /** The model name for [language] (a code such as "ar"), or null when TinyASR has none here. */
    fun modelFor(language: String): String? = language.lowercase().substringBefore('-').let { c -> LANGUAGES.firstOrNull { it.code == c }?.model }

    /** Names of the languages that share [model]'s file. */
    fun languagesOf(model: String): List<String> = LANGUAGES.filter { it.model == model }.map { it.name }

    /** Download size in MB of [model] (the gzip on Hugging Face), for the sheet. */
    fun sizeMb(model: String): Int = when (model) {
        "ar" -> 30
        "en-es-it-pt", "fr-de", "hi-mr-ur", "id-ms", "tr-az", "pl-cs-sk" -> 32
        "en-fa", "en-km" -> 30
        "ja", "yue", "gu-bn-pa-si-or-as", "ta-te-kn-ml", "zh" -> 38
        else -> 37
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
