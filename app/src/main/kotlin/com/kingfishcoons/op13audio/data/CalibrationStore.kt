package com.kingfishcoons.op13audio.data

import android.content.Context
import androidx.core.content.edit
import com.kingfishcoons.op13audio.core.CalibrationFile
import com.kingfishcoons.op13audio.core.MicCalibration
import java.io.File
import java.time.LocalDate

/** The two calibrations and their level adjustments, kept in the app's private storage. */
class CalibrationStore(context: Context) {
    private val umikPath = File(context.filesDir, "umik.txt")
    private val phonePath = File(context.filesDir, "phone.txt")
    private val prefs = context.getSharedPreferences("calibration", Context.MODE_PRIVATE)

    var umikFile: CalibrationFile? = load(umikPath)
        private set
    var phone: MicCalibration? = load(phonePath)?.phone()
        private set

    /** Correction for the gain the phone adds to USB mics, or null until someone has checked it. */
    var umikTrimDb: Double?
        get() = getDb("umikTrim")
        set(value) = putDb("umikTrim", value)

    /** Manual level adjustment for the phone mic. */
    var phoneTrimDb: Double
        get() = getDb("phoneTrim") ?: 0.0
        set(value) = putDb("phoneTrim", value)

    val phoneDate: String? get() = prefs.getString("phoneDate", null)

    /** The Android audio source the phone was calibrated with. Others may have a different level. */
    val phoneSource: Int? get() = if (prefs.contains("phoneSource")) prefs.getInt("phoneSource", 0) else null

    /**
     * Saves a UMIK-1 file or a phone calibration this app exported, and returns a line saying which
     * it was. Throws [IllegalArgumentException] if it is neither.
     */
    fun import(text: String): String {
        val file = CalibrationFile.parse(text)
        return when {
            file.sensFactorDb != null -> {
                umikPath.writeText(text)
                umikFile = file
                umikTrimDb = null
                "UMIK-1 file loaded" + (file.serial?.let { " (serial $it)" } ?: "") + "."
            }
            file.fullScaleSpl != null -> {
                savePhone(file.phone(), source = null)
                "Phone calibration loaded."
            }
            else -> throw IllegalArgumentException(
                "This file has a response curve but no Sens Factor line. Use the file miniDSP provides for your serial number.",
            )
        }
    }

    fun savePhone(calibration: MicCalibration, source: Int?) {
        phonePath.writeText(CalibrationFile.format(calibration, PHONE_TITLE))
        phone = calibration
        phoneTrimDb = 0.0
        prefs.edit {
            putString("phoneDate", LocalDate.now().toString())
            if (source != null) putInt("phoneSource", source) else remove("phoneSource")
        }
    }

    /** The phone calibration as a file, with any manual adjustment included. */
    fun exportPhone(): String? = phone?.let { CalibrationFile.format(it.withTrim(phoneTrimDb), PHONE_TITLE) }

    private fun load(path: File): CalibrationFile? =
        if (path.exists()) CalibrationFile.parse(path.readText()) else null

    private fun getDb(key: String): Double? = if (prefs.contains(key)) prefs.getFloat(key, 0f).toDouble() else null

    private fun putDb(key: String, value: Double?) = prefs.edit {
        if (value == null) remove(key) else putFloat(key, value.toFloat())
    }

    private companion object {
        const val PHONE_TITLE = "OnePlus 13 internal microphone, calibrated by OP13 Audio"
    }
}
