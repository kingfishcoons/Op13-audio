package com.kingfishcoons.op13audio.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import com.kingfishcoons.op13audio.core.PinkNoise
import com.kingfishcoons.op13audio.core.SAMPLE_RATE
import com.kingfishcoons.op13audio.core.dbToAmplitude

/** Loops the test noise through whatever speaker the phone's media sound is going to. */
class NoisePlayer {
    private var track: AudioTrack? = null

    val isPlaying get() = track != null

    fun start() {
        stop()
        val noise = PinkNoise.period()
        val newTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .build(),
            )
            .setBufferSizeInBytes(noise.size * Float.SIZE_BYTES)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        newTrack.write(noise, 0, noise.size, AudioTrack.WRITE_BLOCKING)
        newTrack.setLoopPoints(0, noise.size, -1)
        newTrack.play()
        track = newTrack
    }

    /** Lowers the noise by [db] from full level. */
    fun attenuate(db: Double) {
        track?.setVolume(dbToAmplitude(-db).toFloat())
    }

    /** True if the sound comes from the phone itself, which moves with the mic being measured. */
    fun usesPhoneSpeaker(): Boolean = when (track?.routedDevice?.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        -> true
        else -> false
    }

    fun stop() {
        track?.release()
        track = null
    }
}
