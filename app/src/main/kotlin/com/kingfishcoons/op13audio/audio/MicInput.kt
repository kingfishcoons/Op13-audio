package com.kingfishcoons.op13audio.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.kingfishcoons.op13audio.core.PressureFilter
import com.kingfishcoons.op13audio.core.SAMPLE_RATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

enum class Mic { PHONE, UMIK }

/** A recording problem, with a message to show as it is. */
class MicException(message: String) : IOException(message)

/** What Android says about the recording in progress. */
data class InputInfo(val device: String, val source: Int, val channels: Int, val microphones: List<String>)

fun sourceName(source: Int) = when (source) {
    MediaRecorder.AudioSource.UNPROCESSED -> "Unprocessed"
    MediaRecorder.AudioSource.VOICE_RECOGNITION -> "Voice recognition"
    else -> "Source $source"
}

class MicInput(private val context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /**
     * The least processed input this phone offers. Android asks makers to keep gain control and
     * noise reduction out of the voice recognition input too, so it is the next best choice.
     */
    val preferredSource: Int
        get() = if (audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true") {
            MediaRecorder.AudioSource.UNPROCESSED
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }

    /**
     * Records from [mic] in blocks of [PressureFilter.BLOCK] samples until cancelled or until [onBlock]
     * returns false. The array is reused, so [onBlock] must not keep it. Throws [MicException] on any problem.
     */
    suspend fun record(mic: Mic, source: Int, onInfo: (InputInfo) -> Unit, onBlock: (FloatArray) -> Boolean) =
        withContext(Dispatchers.IO) {
            val device = find(mic)
            // Some systems put a USB mic's signal in one channel of two, which a mono mix would
            // halve. Reading stereo and keeping the first channel avoids that.
            val record = (if (mic == Mic.UMIK) open(source, 2) else null)
                ?: open(source, 1)
                ?: throw MicException("Android could not open the microphone. Close other apps that use it and try again.")
            try {
                disableEffects(record.audioSessionId)
                if (!record.setPreferredDevice(device)) throw MicException("Android refused to record from ${label(device)}.")
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw MicException("Recording did not start. Another app may be using the microphone.")
                }
                val channels = record.channelCount
                val raw = FloatArray(PressureFilter.BLOCK * channels)
                val block = FloatArray(PressureFilter.BLOCK)
                var blocks = 0
                var silentBlocks = 0
                do {
                    coroutineContext.ensureActive()
                    readFully(record, raw)
                    for (i in block.indices) block[i] = raw[i * channels]
                    blocks++

                    if (blocks % ROUTE_CHECK_BLOCKS == 1) {
                        val routed = record.routedDevice
                        if (routed == null || !matches(mic, routed)) {
                            throw MicException(
                                "Android is recording from ${routed?.let(::label) ?: "an unknown input"} instead of ${label(device)}.",
                            )
                        }
                        if (blocks == 1) onInfo(describe(record, routed, source, channels))
                    }
                    silentBlocks = if (block.all { it == 0f }) silentBlocks + 1 else 0
                    if (silentBlocks > SILENT_BLOCKS) {
                        throw MicException("The microphone is sending pure silence. Check that microphone access is on in Quick Settings and that no call is active.")
                    }
                } while (onBlock(block))
            } finally {
                record.release()
            }
        }

    private fun find(mic: Mic): AudioDeviceInfo {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { matches(mic, it) }
        return devices.firstOrNull { it.productName.contains("umik", ignoreCase = true) }
            ?: devices.firstOrNull()
            ?: throw MicException(
                if (mic == Mic.UMIK) {
                    "No USB microphone found. Plug in the UMIK-1, and check that OTG connection is on in the phone's settings."
                } else {
                    "Android does not list a built-in microphone."
                },
            )
    }

    private fun matches(mic: Mic, device: AudioDeviceInfo) = when (mic) {
        Mic.PHONE -> device.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
        Mic.UMIK -> device.type == AudioDeviceInfo.TYPE_USB_DEVICE || device.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }

    private fun label(device: AudioDeviceInfo) =
        if (device.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) "the phone's microphone" else device.productName.toString()

    /** The caller holds RECORD_AUDIO: the UI asks for it before it shows anything that records. */
    @SuppressLint("MissingPermission")
    private fun open(source: Int, channels: Int): AudioRecord? {
        val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, mask, AudioFormat.ENCODING_PCM_FLOAT)
        if (minimum <= 0) return null
        val oneSecond = SAMPLE_RATE * channels * Float.SIZE_BYTES
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(mask)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minimum, oneSecond))
                .build()
        } catch (_: UnsupportedOperationException) {
            return null
        }
        if (record.state == AudioRecord.STATE_INITIALIZED) return record
        record.release()
        return null
    }

    private fun readFully(record: AudioRecord, buffer: FloatArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = record.read(buffer, offset, buffer.size - offset, AudioRecord.READ_BLOCKING)
            if (count <= 0) throw MicException("The microphone stopped (error $count). Check that it is still plugged in.")
            offset += count
        }
    }

    private fun disableEffects(session: Int) {
        if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session)?.enabled = false
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session)?.enabled = false
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session)?.enabled = false
    }

    private fun describe(record: AudioRecord, device: AudioDeviceInfo, source: Int, channels: Int): InputInfo {
        val microphones = try {
            record.activeMicrophones.map { mic ->
                val p = mic.position
                "${mic.description} at ${p.x}, ${p.y}, ${p.z} m"
            }
        } catch (_: IOException) {
            emptyList()
        }
        return InputInfo(label(device), source, channels, microphones)
    }

    private companion object {
        const val ROUTE_CHECK_BLOCKS = 12
        const val SILENT_BLOCKS = 24
    }
}
