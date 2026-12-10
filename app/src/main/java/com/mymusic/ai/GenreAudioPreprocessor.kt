package com.mymusic.ai

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Decodes a local audio Uri and reproduces the GTZAN training-time log-mel frontend. */
internal class GenreAudioPreprocessor(private val context: Context) {

    fun normalizedLogMelWindows(uri: Uri): List<FloatArray> {
        val decoded = decodeMono16k(uri)
        require(decoded.isNotEmpty()) { "Audio vuoto o non decodificabile" }

        val mel = logMel(decoded)
        val frameCount = mel.firstOrNull()?.size ?: 0
        require(frameCount > 0) { "Impossibile calcolare le log-mel" }

        val normalized = Array(MEL_BINS) { band ->
            FloatArray(frameCount) { frame ->
                ((mel[band][frame] - NORMALIZATION_MEAN) / NORMALIZATION_STD).toFloat()
            }
        }

        val paddedFrameCount = max(FRAMES, frameCount)
        // Match torch.unfold(..., size=150, step=75): ignore an incomplete tail window.
        val windowCount = 1 + (paddedFrameCount - FRAMES) / WINDOW_HOP
        val floorNormalized = ((DB_FLOOR - NORMALIZATION_MEAN) / NORMALIZATION_STD).toFloat()

        return List(windowCount) { windowIndex ->
            val start = windowIndex * WINDOW_HOP
            val output = FloatArray(MEL_BINS * FRAMES) { floorNormalized }
            for (band in 0 until MEL_BINS) {
                for (frame in 0 until FRAMES) {
                    val sourceFrame = start + frame
                    if (sourceFrame < frameCount) {
                        output[band * FRAMES + frame] = normalized[band][sourceFrame]
                    }
                }
            }
            output
        }
    }

    private fun decodeMono16k(uri: Uri): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val sourceSamples = FloatAccumulator()
        var codecStarted = false
        val deadline = SystemClock.elapsedRealtime() + MAX_DECODE_TIME_MS
        var iterations = 0
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    inputFormat = format
                    break
                }
            }
            require(audioTrack >= 0 && inputFormat != null) { "Nessuna traccia audio trovata" }

            extractor.selectTrack(audioTrack)
            val mime = inputFormat!!.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()
            codecStarted = true

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var decodedSampleRate = inputFormat!!.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var decodedChannels = inputFormat!!.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = 2 // AudioFormat.ENCODING_PCM_16BIT

            while (!outputDone) {
                check(++iterations <= MAX_CODEC_ITERATIONS) {
                    "Decoder audio non termina (limite iterazioni raggiunto)"
                }
                check(SystemClock.elapsedRealtime() < deadline) {
                    "Timeout durante la decodifica audio"
                }

                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: error("Input buffer MediaCodec non disponibile")
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = codec.outputFormat
                        decodedSampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        decodedChannels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outputIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && info.size > 0) {
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)
                            val chunk = decodePcmToMono(
                                outputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN),
                                decodedChannels,
                                pcmEncoding
                            )
                            val maxSourceSamples = max(1, (MAX_ANALYSIS_SECONDS * decodedSampleRate))
                            val remaining = maxSourceSamples - sourceSamples.size
                            if (remaining > 0) sourceSamples.addAll(chunk, remaining)
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                            sourceSamples.size >= MAX_ANALYSIS_SECONDS * decodedSampleRate
                        ) {
                            outputDone = true
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            require(sourceSamples.size > 0) { "Audio vuoto o non decodificabile" }
            // Resample once, after collecting a short prefix. This avoids repeated
            // filter startup work and prevents decoding entire long music files.
            return resampleSinc(sourceSamples.toArray(), decodedSampleRate, TARGET_SR)
        } finally {
            if (codecStarted) {
                try { codec?.stop() } catch (_: Exception) { }
            }
            try { codec?.release() } catch (_: Exception) { }
            extractor.release()
        }
    }

    private fun decodePcmToMono(buffer: java.nio.ByteBuffer, channels: Int, encoding: Int): FloatArray {
        require(channels > 0) { "Numero di canali audio non valido" }
        val bytesPerSample = if (encoding == PCM_FLOAT) 4 else 2
        val frameCount = buffer.remaining() / (bytesPerSample * channels)
        val result = FloatArray(frameCount)
        for (frame in 0 until frameCount) {
            var sum = 0f
            for (channel in 0 until channels) {
                val value = if (encoding == PCM_FLOAT) {
                    buffer.float
                } else {
                    buffer.short.toFloat() / 32768f
                }
                sum += value
            }
            result[frame] = (sum / channels).coerceIn(-1f, 1f)
        }
        return result
    }

    private fun resampleSinc(input: FloatArray, sourceRate: Int, targetRate: Int): FloatArray {
        if (input.isEmpty()) return input
        require(sourceRate > 0 && targetRate > 0) { "Sample rate audio non valido" }
        if (sourceRate == targetRate) return input

        // Windowed-sinc low-pass resampling. Coefficients are precomputed by phase:
        // for common audio rates this avoids millions of repeated sin/cos evaluations.
        val outputSize = max(1, kotlin.math.ceil(input.size.toDouble() * targetRate / sourceRate).toInt())
        val divisor = gcd(sourceRate, targetRate)
        val phaseCount = targetRate / divisor
        val cutoff = min(1.0, targetRate.toDouble() / sourceRate) * 0.94
        val radius = RESAMPLE_RADIUS
        val tapCount = radius * 2
        val coefficients = Array(phaseCount) { phase ->
            val fraction = (phase * divisor).toDouble() / targetRate
            DoubleArray(tapCount) { tapIndex ->
                val tap = tapIndex - radius + 1
                val distance = fraction - tap
                val normalizedDistance = distance / radius
                if (abs(normalizedDistance) >= 1.0) return@DoubleArray 0.0
                val window = 0.42 + 0.5 * cos(PI * normalizedDistance) +
                    0.08 * cos(2.0 * PI * normalizedDistance)
                val argument = PI * distance * cutoff
                val sinc = if (abs(argument) < 1e-12) cutoff else sin(argument) / (PI * distance)
                sinc * window
            }
        }

        return FloatArray(outputSize) { outputIndex ->
            val numerator = outputIndex.toLong() * sourceRate
            val center = (numerator / targetRate).toInt()
            val phase = ((numerator % targetRate) / divisor).toInt()
            val weights = coefficients[phase]
            var weighted = 0.0
            var weightSum = 0.0
            for (tapIndex in 0 until tapCount) {
                val sourceIndex = center + tapIndex - radius + 1
                if (sourceIndex !in input.indices) continue
                val weight = weights[tapIndex]
                weighted += input[sourceIndex].toDouble() * weight
                weightSum += weight
            }
            if (abs(weightSum) < 1e-12) 0f else (weighted / weightSum).toFloat()
        }
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = a
        var y = b
        while (y != 0) {
            val remainder = x % y
            x = y
            y = remainder
        }
        return x
    }

    /** Librosa-compatible centered STFT + Slaney mel filters + power_to_db(ref=1). */
    private fun logMel(wave: FloatArray): Array<FloatArray> {
        val filters = melFilterBank()
        val filterStarts = IntArray(MEL_BINS) { band -> filters[band].indexOfFirst { it > 0.0 }.coerceAtLeast(0) }
        val filterEnds = IntArray(MEL_BINS) { band -> filters[band].indexOfLast { it > 0.0 }.coerceAtLeast(filterStarts[band]) }
        val window = FloatArray(N_FFT) { index ->
            (0.5 - 0.5 * cos(2.0 * PI * index / N_FFT)).toFloat() // periodic Hann
        }
        val frameCount = 1 + wave.size / HOP_LENGTH
        val result = Array(MEL_BINS) { FloatArray(frameCount) }
        val real = DoubleArray(N_FFT)
        val imag = DoubleArray(N_FFT)
        val power = DoubleArray(N_FFT / 2 + 1)

        for (frame in 0 until frameCount) {
            val center = frame * HOP_LENGTH
            for (i in 0 until N_FFT) {
                val sourceIndex = center + i - N_FFT / 2
                real[i] = if (sourceIndex in wave.indices) wave[sourceIndex].toDouble() * window[i] else 0.0
                imag[i] = 0.0
            }
            fft(real, imag)
            for (bin in power.indices) power[bin] = real[bin] * real[bin] + imag[bin] * imag[bin]

            for (band in 0 until MEL_BINS) {
                var energy = 0.0
                val filter = filters[band]
                for (bin in filterStarts[band]..filterEnds[band]) {
                    energy += power[bin] * filter[bin]
                }
                val db = 10.0 * log10(max(energy, 1e-10))
                result[band][frame] = max(db, DB_FLOOR).toFloat()
            }
        }
        return result
    }

    private fun melFilterBank(): Array<DoubleArray> {
        val fftFrequencies = DoubleArray(N_FFT / 2 + 1) { it.toDouble() * TARGET_SR / N_FFT }
        val melMin = hzToMelSlaney(FMIN.toDouble())
        val melMax = hzToMelSlaney(FMAX.toDouble())
        val melPoints = DoubleArray(MEL_BINS + 2) { index ->
            melToHzSlaney(melMin + (melMax - melMin) * index / (MEL_BINS + 1))
        }
        return Array(MEL_BINS) { band ->
            val lower = melPoints[band]
            val center = melPoints[band + 1]
            val upper = melPoints[band + 2]
            val filter = DoubleArray(fftFrequencies.size)
            val enorm = 2.0 / (upper - lower)
            for (bin in fftFrequencies.indices) {
                val frequency = fftFrequencies[bin]
                val lowerSlope = (frequency - lower) / (center - lower)
                val upperSlope = (upper - frequency) / (upper - center)
                filter[bin] = max(0.0, min(lowerSlope, upperSlope)) * enorm
            }
            filter
        }
    }

    private fun hzToMelSlaney(hz: Double): Double {
        val fSp = 200.0 / 3.0
        return if (hz < 1000.0) hz / fSp else 15.0 + ln(hz / 1000.0) / (ln(6.4) / 27.0)
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        return if (mel < 15.0) mel * fSp else 1000.0 * exp((ln(6.4) / 27.0) * (mel - 15.0))
    }

    /** In-place radix-2 Cooley-Tukey FFT. */
    private fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imag[i]; imag[i] = imag[j]; imag[j] = im
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var start = 0
            while (start < n) {
                var wr = 1.0
                var wi = 0.0
                for (offset in 0 until length / 2) {
                    val even = start + offset
                    val odd = even + length / 2
                    val tr = real[odd] * wr - imag[odd] * wi
                    val ti = real[odd] * wi + imag[odd] * wr
                    real[odd] = real[even] - tr
                    imag[odd] = imag[even] - ti
                    real[even] += tr
                    imag[even] += ti
                    val nextWr = wr * wLenR - wi * wLenI
                    wi = wr * wLenI + wi * wLenR
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }

    private class FloatAccumulator {
        private var values = FloatArray(16_384)
        var size: Int = 0
            private set

        fun addAll(chunk: FloatArray, maxCount: Int = chunk.size) {
            val count = min(chunk.size, maxCount)
            if (count <= 0) return
            if (size + count > values.size) {
                var newSize = values.size
                while (newSize < size + count) newSize *= 2
                values = values.copyOf(newSize)
            }
            chunk.copyInto(values, destinationOffset = size, startIndex = 0, endIndex = count)
            size += count
        }

        fun toArray() = values.copyOf(size)
    }

    companion object {
        private const val TARGET_SR = 16_000
        private const val N_FFT = 1024
        private const val HOP_LENGTH = 320
        private const val MEL_BINS = 128
        private const val FMIN = 20
        private const val FMAX = 8_000
        private const val DB_FLOOR = -80.0
        private const val FRAMES = 150
        private const val WINDOW_HOP = 75
        private const val NORMALIZATION_MEAN = -17.305004119873047
        private const val NORMALIZATION_STD = 15.459579467773438
        private const val TIMEOUT_US = 10_000L
        private const val MAX_ANALYSIS_SECONDS = 8
        private const val MAX_DECODE_TIME_MS = 15_000L
        private const val MAX_CODEC_ITERATIONS = 4_000
        private const val RESAMPLE_RADIUS = 16
        private const val PCM_FLOAT = 4
    }
}
