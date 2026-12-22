package com.kingfishcoons.op13audio.core

import kotlin.math.log10
import kotlin.math.pow

/** Sample rate used everywhere. It is the UMIK-1's only rate and the phone's native one. */
const val SAMPLE_RATE = 48_000

fun powerToDb(power: Double): Double = 10 * log10(power.coerceAtLeast(1e-30))

fun dbToPower(db: Double): Double = 10.0.pow(db / 10)

fun dbToAmplitude(db: Double): Double = 10.0.pow(db / 20)
