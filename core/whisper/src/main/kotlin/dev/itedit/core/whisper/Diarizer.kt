package dev.itedit.core.whisper

import android.content.Context
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dev.itedit.core.project.Transcripts
import java.io.Closeable
import java.io.File

/**
 * On-device speaker detection (P3-01d) with sherpa-onnx: pyannote segmentation finds speech turns, a speaker
 * embedding model groups them by voice. Works for any language. Models download once on an explicit tap, like the
 * Whisper models; nothing is uploaded.
 */
class Diarizer private constructor(private val sd: OfflineSpeakerDiarization) : Closeable {

    /** Speaker turns in 16 kHz mono [samples], timed from their start. */
    fun turns(samples: FloatArray): List<Transcripts.Turn> =
        sd.process(samples).map { Transcripts.Turn((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.speaker) }

    override fun close() = sd.release()

    companion object {
        /** Speaker count when the user leaves it on Auto: lower means more speakers. */
        private const val THRESHOLD = 0.6f

        /** [speakers] is how many people talk, or 0 to let the model decide. */
        fun load(context: Context, speakers: Int): Diarizer {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val config = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(SpeakerModels.file(context, SpeakerModels.SEGMENTATION).absolutePath),
                    numThreads = threads,
                ),
                embedding = SpeakerEmbeddingExtractorConfig(SpeakerModels.file(context, SpeakerModels.EMBEDDING).absolutePath, numThreads = threads),
                clustering = FastClusteringConfig(numClusters = if (speakers > 0) speakers else -1, threshold = THRESHOLD),
            )
            val sd = try {
                OfflineSpeakerDiarization(config = config)
            } catch (e: UnsatisfiedLinkError) {
                throw IllegalStateException("Speaker tags need a 64-bit ARM phone")
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("Couldn't load the speaker models. Try again to download them.")
            }
            return Diarizer(sd)
        }
    }
}

/** The two sherpa-onnx speaker models (about 32 MB together), from Hugging Face. */
object SpeakerModels {
    const val SEGMENTATION = "pyannote-segmentation-3-0.onnx"
    const val EMBEDDING = "wespeaker_en_voxceleb_resnet34_LM.onnx"
    private val URLS = mapOf(
        SEGMENTATION to "https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/main/model.onnx",
        EMBEDDING to "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/$EMBEDDING",
    )
    const val APPROX_MB = 32

    fun file(context: Context, name: String): File = File(File(context.filesDir, "speakers"), name)

    fun installed(context: Context): Boolean = URLS.keys.all { file(context, it).length() > MIN_BYTES }

    /** Bytes the speaker models take on the phone. */
    fun sizeBytes(context: Context): Long = URLS.keys.sumOf { file(context, it).length() }

    fun delete(context: Context) = URLS.keys.forEach { file(context, it).delete() }

    suspend fun download(context: Context, onProgress: (Int) -> Unit) {
        URLS.entries.forEachIndexed { i, (name, url) ->
            if (file(context, name).length() > MIN_BYTES) return@forEachIndexed
            WhisperModels.fetch(url, file(context, name), MIN_BYTES) { p -> onProgress(if (p < 0) -1 else (i * 100 + p) / URLS.size) }
        }
    }

    private const val MIN_BYTES = 1L * 1024 * 1024
}
