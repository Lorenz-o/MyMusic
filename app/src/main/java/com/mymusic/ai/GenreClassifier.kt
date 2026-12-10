package com.mymusic.ai

import android.content.Context
import android.net.Uri
import kotlin.math.exp

/** End-to-end GTZAN classifier: audio Uri -> training frontend -> ExecuTorch -> genre. */
class GenreClassifier(context: Context) {

    private val preprocessor = GenreAudioPreprocessor(context.applicationContext)
    private val runner = GenreModelRunner(context.applicationContext)

    fun classify(uri: Uri): String {
        val windows = preprocessor.normalizedLogMelWindows(uri)
        require(windows.isNotEmpty()) { "Nessuna finestra audio disponibile" }

        val meanProbabilities = DoubleArray(LABELS.size)
        windows.forEach { window ->
            val logits = runner.infer(window)
            val probabilities = softmax(logits)
            for (index in probabilities.indices) {
                meanProbabilities[index] += probabilities[index]
            }
        }

        val bestIndex = meanProbabilities.indices.maxByOrNull { meanProbabilities[it] }
            ?: error("Il modello non ha restituito probabilità")
        return LABELS[bestIndex]
    }

    /** Executes model loading and a native forward pass with a correctly shaped tensor. */
    fun smokeTest(): Boolean = runner.smokeTest()

    private fun softmax(logits: FloatArray): DoubleArray {
        val maxLogit = logits.maxOrNull()?.toDouble() ?: 0.0
        val values = DoubleArray(logits.size) { index -> exp(logits[index].toDouble() - maxLogit) }
        val sum = values.sum().coerceAtLeast(1e-30)
        return DoubleArray(values.size) { values[it] / sum }
    }

    companion object {
        // Exact index order from preprocess.json used when training/exporting the model.
        val LABELS = listOf(
            "blues", "classical", "country", "disco", "hiphop",
            "jazz", "metal", "pop", "reggae", "rock"
        )
    }
}
