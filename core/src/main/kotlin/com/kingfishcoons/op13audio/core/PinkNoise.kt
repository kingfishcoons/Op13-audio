package com.kingfishcoons.op13audio.core

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pink noise that repeats seamlessly every [PERIOD] samples.
 *
 * Because it repeats at the analyser's FFT length, its measured spectrum has none of the random
 * scatter of ordinary noise, so ten seconds gives a repeatable result even at 20 Hz.
 */
object PinkNoise {
    const val PERIOD = 32_768

    /** One period, peaking at [peak]. */
    fun period(peak: Double = 0.9): FloatArray {
        val random = Random(1)
        val re = DoubleArray(PERIOD)
        val im = DoubleArray(PERIOD)
        val binWidth = SAMPLE_RATE.toDouble() / PERIOD
        for (k in 1 until PERIOD / 2) {
            val frequency = k * binWidth
            if (frequency < 15 || frequency > 22_000) continue
            val phase = 2 * PI * random.nextDouble()
            val amplitude = 1 / sqrt(frequency)
            re[k] = amplitude * cos(phase)
            im[k] = amplitude * sin(phase)
        }
        Fft(PERIOD).inverse(re, im)
        val scale = peak / re.maxOf { abs(it) }
        return FloatArray(PERIOD) { (re[it] * scale).toFloat() }
    }

    /** Writes a 16-bit mono WAV of about [seconds], for playing the noise from another device. */
    fun writeWav(out: OutputStream, seconds: Int) {
        val samples = period()
        val periods = (seconds * SAMPLE_RATE + PERIOD - 1) / PERIOD
        val dataBytes = periods * PERIOD * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVEfmt ".toByteArray())
        header.putInt(16).putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2)
        header.putShort(2).putShort(16).put("data".toByteArray()).putInt(dataBytes)
        out.write(header.array())
        val body = ByteBuffer.allocate(PERIOD * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in samples) body.putShort((sample * 32767).toInt().toShort())
        repeat(periods) { out.write(body.array()) }
    }
}
