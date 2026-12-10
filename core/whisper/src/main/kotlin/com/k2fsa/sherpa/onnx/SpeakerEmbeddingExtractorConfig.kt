// Vendored unchanged from k2-fsa/sherpa-onnx v2.0.4 (Apache-2.0), sherpa-onnx/kotlin-api/SpeakerEmbeddingExtractorConfig.kt.
// The JNI library looks these classes and fields up by name: do not rename or move them.
package com.k2fsa.sherpa.onnx

data class SpeakerEmbeddingExtractorConfig(
    val model: String = "",
    var numThreads: Int = 1,
    var debug: Boolean = false,
    var provider: String = "cpu",
)
