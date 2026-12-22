package com.kingfishcoons.op13audio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place radix-2 complex FFT of a fixed power-of-two size. */
class Fft(val size: Int) {
    private val cosTable: DoubleArray
    private val sinTable: DoubleArray

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two" }
        cosTable = DoubleArray(size / 2) { cos(2 * PI * it / size) }
        sinTable = DoubleArray(size / 2) { sin(2 * PI * it / size) }
    }

    fun forward(re: DoubleArray, im: DoubleArray) {
        require(re.size == size && im.size == size)
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val m = im[i]; im[i] = im[j]; im[j] = m
            }
        }
        var length = 2
        while (length <= size) {
            val half = length / 2
            val step = size / length
            var start = 0
            while (start < size) {
                for (k in 0 until half) {
                    val c = cosTable[k * step]
                    val s = sinTable[k * step]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * c + im[b] * s
                    val ti = im[b] * c - re[b] * s
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                start += length
            }
            length *= 2
        }
    }

    fun inverse(re: DoubleArray, im: DoubleArray) {
        // Swapping the real and imaginary parts turns a forward transform into an inverse one.
        forward(im, re)
        for (i in 0 until size) {
            re[i] /= size
            im[i] /= size
        }
    }
}
