# OP13 Audio

A sound level meter and spectrum analyser for the OnePlus 13. A miniDSP UMIK-1 is used once, as the
reference that calibrates the phone's own microphone. After that the phone works alone.

**Status:** runs on a OnePlus 13, where the phone offers unprocessed input and passes the mic check.
It has not yet been calibrated with a real UMIK-1.

## What it does

- **Meter:** A, C and Z weighting, Fast and Slow, Leq, max, min, C-weighted peak, overload warning,
  a one-minute chart and a CSV log.
- **Analyser:** 1/3-octave bands, a 32k-point FFT and a 30-second spectrogram, from 20 Hz to 20 kHz,
  in dB SPL.
- **Calibrate:** a guided UMIK-1 calibration, a phone mic check that needs no UMIK-1, and manual
  level adjustment.

## How the calibration works

The phone mic is compared with the UMIK-1 by substitution: both measure the same steady pink noise
from the same spot, one after the other.

1. Both mics record the quiet room, so background noise can be subtracted.
2. The UMIK-1 measures the noise. Its own calibration file turns that into true SPL per band.
3. The phone measures the noise from the same spot. The difference, in 1/6-octave bands, is the
   phone's response.
4. The UMIK-1 measures again. If the two UMIK-1 results differ by more than 1 dB in any band from
   250 Hz to 4 kHz, the calibration is refused.

When the app plays the noise itself, it also repeats steps 2 and 3 at 12 dB lower. If the phone's
level doesn't follow the UMIK-1's, something like automatic gain control is active, and the app says
so. Bands less than 10 dB above the background are left out, and the nearest good value is used.

## What limits accuracy

- **USB gain.** A UMIK-1 reads `dBFS + 124 - Sens Factor` dB SPL when the USB input adds no gain.
  Android doesn't report the gain it uses. Compare the app's UMIK-1 reading with REW or a 94 dB
  calibrator once and enter the difference. Any error here carries straight over to the phone.
- **Audio processing.** The app uses Android's unprocessed input if the phone offers it, and the
  voice recognition input otherwise. The mic check shows whether the level is being adjusted.
- **Direction and grip.** Above about 5 kHz, the reading depends on how the phone is held. Measure
  the way you calibrated: mic end towards the sound, no hand or case over the mic.
- **Loud sound.** Phone mics overload well before a UMIK-1 does. The app warns when samples clip, but
  a mic can distort before that.

This is not a certified sound level meter. Don't use it for legal or workplace safety measurements.

## Building

```
./gradlew :app:assembleDebug     # APK in app/build/outputs/apk/debug
./gradlew :core:test             # measurement engine tests
./gradlew -p core test           # the same tests, without the Android SDK
```

Every push also builds the APK in GitHub Actions. `core` holds the measurement code and has no
Android dependencies. `app` holds recording, storage and the screens.
