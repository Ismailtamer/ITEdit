package dev.itedit.feature.editor

import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import dev.itedit.core.ai.Languages
import kotlinx.coroutines.tasks.await
import java.util.Locale

/**
 * Google's on-device translation (ML Kit): no key, nothing uploaded. Each language model (~30 MB) downloads once
 * from Google the first time it is needed. Each line's language is detected on its own, so mixed videos work.
 */
internal object GoogleTranslate {

    /**
     * ML Kit code for a language typed as a name ("Arabic") or code ("ar"), or null. Dialects and regional variants
     * map to their base language (ML Kit has one Arabic: Modern Standard).
     */
    fun code(language: String): String? {
        val l = Languages.find(language)?.base ?: language.trim()
        return TranslateLanguage.getAllLanguages().firstOrNull { c ->
            c.equals(l, ignoreCase = true) || Locale.forLanguageTag(c).getDisplayLanguage(Locale.ENGLISH).equals(l, ignoreCase = true)
        }
    }

    /** [texts] translated into [target]; lines already in it, or in a language ML Kit lacks, stay as they are. */
    suspend fun translate(texts: List<String>, target: String, progress: (Int) -> Unit): List<String> {
        val to = code(target) ?: throw IllegalStateException("Google on-device translation doesn't know \"$target\"")
        val id = LanguageIdentification.getClient()
        val translators = HashMap<String, Translator>()
        try {
            // Each distinct line once: repeated captions ("Yes.", "Thank you.") are translated a single time.
            val unique = texts.distinct()
            val done = HashMap<String, String>()
            unique.forEachIndexed { i, text ->
                progress(i)
                val from = id.identifyLanguage(text).await().takeIf { it != "und" }?.let(TranslateLanguage::fromLanguageTag)
                if (from == null || from == to) { done[text] = text; return@forEachIndexed }
                val t = translators.getOrPut(from) {
                    Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
                        .also { it.downloadModelIfNeeded().await() }
                }
                done[text] = t.translate(text).await()
            }
            return texts.map { done.getValue(it) }
        } finally {
            translators.values.forEach { it.close() }
            id.close()
        }
    }

    /** Downloaded translation models: language name to model. */
    suspend fun downloaded(): List<Pair<String, TranslateRemoteModel>> =
        RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java).await()
            .map { Locale.forLanguageTag(it.language).getDisplayLanguage(Locale.ENGLISH) to it }
            .sortedBy { it.first }

    suspend fun delete(model: TranslateRemoteModel) {
        RemoteModelManager.getInstance().deleteDownloadedModel(model).await()
    }
}
