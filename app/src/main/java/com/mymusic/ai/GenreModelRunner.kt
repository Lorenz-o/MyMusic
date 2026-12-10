package com.mymusic.ai

import android.content.Context
import org.pytorch.executorch.EValue
import org.pytorch.executorch.Module
import org.pytorch.executorch.Tensor
import java.io.File

/**
 * Minimal ExecuTorch runner for the exported GTZAN genre CNN.
 *
 * Input must already use the training-time frontend:
 * mono 16 kHz -> log-mel [128, 150] -> normalization with
 * mean -17.3050041199 and std 15.4595794678.
 *
 * This class does not decode audio or calculate mel features yet.
 */
class GenreModelRunner(context: Context) {

    private val module: Module

    init {
        val appContext = context.applicationContext
        val modelFile = File(appContext.filesDir, MODEL_FILE_NAME)

        if (!modelFile.exists() || modelFile.length() == 0L) {
            appContext.assets.open(MODEL_ASSET_NAME).use { input ->
                modelFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }

        check(modelFile.exists() && modelFile.length() > 0L) {
            "Modello ExecuTorch mancante o vuoto: $MODEL_ASSET_NAME"
        }

        module = Module.load(modelFile.absolutePath)
    }

    /**
     * Runs one 3-second normalized log-mel window.
     * Returns the 10 raw logits in the order defined by preprocess.json.
     */
    fun infer(normalizedLogMel: FloatArray): FloatArray {
        require(normalizedLogMel.size == MEL_BINS * FRAMES) {
            "Input non valido: attesi ${MEL_BINS * FRAMES} float, ricevuti ${normalizedLogMel.size}"
        }

        val inputTensor = Tensor.fromBlob(
            normalizedLogMel,
            longArrayOf(1L, 1L, MEL_BINS.toLong(), FRAMES.toLong())
        )

        val outputs: Array<EValue> = module.forward(EValue.from(inputTensor))

        check(outputs.isNotEmpty()) {
            "ExecuTorch non ha restituito output"
        }

        val logits = outputs[0].toTensor().dataAsFloatArray

        check(logits.size == GENRE_COUNT) {
            "Output non valido: attesi $GENRE_COUNT valori, ricevuti ${logits.size}"
        }

        return logits
    }

    /**
     * Checks model loading and native inference.
     * It does not test audio preprocessing or genre accuracy.
     */
    fun smokeTest(): Boolean {
        val output = infer(FloatArray(MEL_BINS * FRAMES))
        return output.size == GENRE_COUNT && output.all { it.isFinite() }
    }

    companion object {
        const val MODEL_ASSET_NAME = "genre_cnn.pte"

        private const val MODEL_FILE_NAME = "genre_cnn.pte"
        private const val MEL_BINS = 128
        private const val FRAMES = 150
        private const val GENRE_COUNT = 10
    }
}
