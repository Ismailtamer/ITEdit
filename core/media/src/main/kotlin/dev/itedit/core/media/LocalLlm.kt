package dev.itedit.core.media

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File

/**
 * On-phone language model through LiteRT-LM (Apache-2.0). The model is an optional download (Qwen3, Apache-2.0,
 * litert-community builds); nothing is bundled and nothing leaves the phone when it runs.
 */
object LocalLlm {
    class Model(val label: String, val repo: String, val file: String, val approxMb: Int) {
        val url get() = "https://huggingface.co/litert-community/$repo/resolve/main/$file"
        val minBytes get() = approxMb * 900_000L
    }

    val MODELS = listOf(
        Model("Small (fast, about 590 MB)", "Qwen3-0.6B", "Qwen3-0.6B.litertlm", 590),
        Model("Better (slower, about 1.7 GB)", "Qwen3-1.7B", "Qwen3_1.7B.litertlm", 1700),
    )

    fun modelFile(context: Context, m: Model) = File(context.filesDir, "models/${m.file}")

    /** The installed model to use: the better one when both are there. */
    fun installed(context: Context): Model? = MODELS.lastOrNull { modelFile(context, it).length() >= it.minBytes }

    /** Runs one question and returns the answer text. Blocking: call off the main thread. The first call loads the model (seconds). */
    fun ask(context: Context, model: Model, system: String, prompt: String): String {
        val config = EngineConfig(modelPath = modelFile(context, model).path, backend = Backend.CPU(), cacheDir = context.cacheDir.path)
        Engine(config).use { engine ->
            engine.initialize()
            engine.createConversation(ConversationConfig(systemInstruction = Contents.of(system))).use { c ->
                return stripThinking(c.sendMessage(prompt).toString())
            }
        }
    }

    /** Qwen3 writes its reasoning inside think tags first; the steps come after it. */
    internal fun stripThinking(text: String): String = text.replace(Regex("(?s)<think>.*?</think>"), "").trim()
}
