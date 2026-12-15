package com.atothei.roadhouse.overlay

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the sherpa-onnx streaming English model (20M Zipformer, int8)
 * on first run into app-private storage — NOT bundled in the APK.
 * Total ~44 MB: encoder int8 ~41 MB + decoder/joiner/tokens ~3 MB.
 * Source: csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17
 * (Apache-2.0, LibriSpeech-trained) via Hugging Face.
 */
object SherpaModelManager {

    const val MODEL_DIR = "sherpa-en-20m"
    private const val BASE =
        "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/main/"

    val FILES = listOf(
        "encoder-epoch-99-avg-1.int8.onnx",
        "decoder-epoch-99-avg-1.onnx",
        "joiner-epoch-99-avg-1.int8.onnx",
        "tokens.txt"
    )

    /** Minimum plausible sizes; guards against truncated/error-page downloads. */
    private val MIN_BYTES = mapOf(
        "encoder-epoch-99-avg-1.int8.onnx" to 30_000_000L,
        "decoder-epoch-99-avg-1.onnx" to 500_000L,
        "joiner-epoch-99-avg-1.int8.onnx" to 100_000L,
        "tokens.txt" to 1_000L
    )

    fun dir(context: Context): File = File(context.filesDir, MODEL_DIR)

    fun file(context: Context, name: String): File = File(dir(context), name)

    fun isReady(context: Context): Boolean = FILES.all { name ->
        val f = file(context, name)
        f.exists() && f.length() >= (MIN_BYTES[name] ?: 1L)
    }

    /**
     * Blocking download — call from a background thread.
     * onProgress(fileName, percentOfThatFile 0..100).
     * Returns true when all files are present and plausible.
     * Partial files use .part and are renamed only when complete, so a
     * dropped cellular connection never leaves a corrupt "ready" model.
     */
    fun download(context: Context, onProgress: (String, Int) -> Unit): Boolean {
        val d = dir(context)
        if (!d.exists()) d.mkdirs()
        for (name in FILES) {
            val dest = file(context, name)
            if (dest.exists() && dest.length() >= (MIN_BYTES[name] ?: 1L)) continue
            val part = File(d, "$name.part")
            try {
                val conn = URL(BASE + name).openConnection() as HttpURLConnection
                conn.connectTimeout = 30_000
                conn.readTimeout = 60_000
                conn.instanceFollowRedirects = true
                conn.connect()
                if (conn.responseCode !in 200..299) {
                    Log.w("SherpaModel", "$name HTTP ${conn.responseCode}")
                    return false
                }
                val total = conn.contentLengthLong
                var done = 0L
                conn.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress(name, ((done * 100) / total).toInt())
                        }
                    }
                }
                if (part.length() < (MIN_BYTES[name] ?: 1L)) {
                    Log.w("SherpaModel", "$name too small: ${part.length()}")
                    part.delete()
                    return false
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) return false
                onProgress(name, 100)
            } catch (e: Exception) {
                Log.w("SherpaModel", "download $name failed", e)
                return false
            }
        }
        return isReady(context)
    }
}
