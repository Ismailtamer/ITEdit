package dev.itedit.core.media

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** The optional MODNet people matting model (Apache-2.0, LiteRT build by litert-community): file, download address and check. */
object Modnet {
    const val APPROX_MB = 26
    const val URL = "https://huggingface.co/litert-community/MODNet-LiteRT/resolve/main/modnet.tflite"
    const val MIN_BYTES = 26_000_000L
    private const val SHA256 = "f7d1e9eca9562abddb60e4b0a3ed0c29441ef09cd621954978f1613914cc64bc"

    fun modelFile(context: Context) = File(context.filesDir, "models/modnet.tflite")

    fun installed(context: Context) = modelFile(context).length() >= MIN_BYTES

    /** True when [file] is the published model. */
    fun verified(file: File): Boolean = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) } == SHA256
    }.getOrDefault(false)
}
