package com.kingfishcoons.op13audio.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingfishcoons.op13audio.AppViewModel
import com.kingfishcoons.op13audio.R

enum class Tab(val label: String, val icon: Int) {
    METER("Meter", R.drawable.ic_meter),
    ANALYSER("Analyser", R.drawable.ic_analyser),
    CALIBRATE("Calibrate", R.drawable.ic_calibrate),
}

@Composable
fun App(model: AppViewModel = viewModel()) = AppTheme {
    val context = LocalContext.current
    var allowed by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askPermission = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
    var tab by rememberSaveable { mutableStateOf(Tab.METER) }

    LifecycleStartEffect(tab, allowed) {
        model.setMetering(allowed && tab != Tab.CALIBRATE)
        onStopOrDispose { }
    }
    LifecycleStartEffect(Unit) {
        onStopOrDispose {
            model.setMetering(false)
            model.stopAudio()
        }
    }

    val snackbar = remember { SnackbarHostState() }
    val message by model.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.clearMessage()
        }
    }

    val openCalibration = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::importCalibration) }
    val savePhone = rememberLauncherForActivityResult(CreateDocument("text/plain")) { it?.let(model::exportPhoneCalibration) }
    val saveNoise = rememberLauncherForActivityResult(CreateDocument("audio/wav")) { it?.let(model::exportNoise) }
    val saveLog = rememberLauncherForActivityResult(CreateDocument("text/csv")) { it?.let(model::exportLog) }

    val setup by model.setup.collectAsStateWithLifecycle()
    val meter by model.meter.collectAsStateWithLifecycle()

    AppFrame(tab, onTab = { tab = it }, snackbar = { SnackbarHost(snackbar) }) {
        if (!allowed) {
            PermissionScreen { askPermission.launch(Manifest.permission.RECORD_AUDIO) }
            return@AppFrame
        }
        when (tab) {
            Tab.METER -> MeterScreen(
                state = meter,
                setup = setup,
                onMic = model::selectMic,
                onReset = model::resetRun,
                onSaveLog = { saveLog.launch("spl-log.csv") },
                onRetry = model::retryMeter,
            )
            Tab.ANALYSER -> AnalyserScreen(
                state = meter,
                onAveraging = model::setAveraging,
                onReset = model::resetRun,
                onRetry = model::retryMeter,
            )
            Tab.CALIBRATE -> {
                val calibration by model.calibration.collectAsStateWithLifecycle()
                val micCheck by model.micCheck.collectAsStateWithLifecycle()
                CalibrateScreen(
                    setup = setup,
                    calibration = calibration,
                    micCheck = micCheck,
                    actions = CalibrateActions(
                        importFile = { openCalibration.launch(arrayOf("*/*")) },
                        exportPhone = { savePhone.launch("oneplus13-mic-cal.txt") },
                        exportNoise = { saveNoise.launch("pink-noise.wav") },
                        setUmikTrim = model::setUmikTrim,
                        setPhoneTrim = model::setPhoneTrim,
                        setNoiseFromApp = model::setNoiseFromApp,
                        measure = model::measureStep,
                        cancel = model::stopAudio,
                        restart = model::restartCalibration,
                        save = model::saveCalibration,
                        runMicCheck = model::runMicCheck,
                    ),
                )
            }
        }
    }
}

@Composable
fun AppFrame(tab: Tab, onTab: (Tab) -> Unit, snackbar: @Composable () -> Unit = {}, content: @Composable () -> Unit) = Scaffold(
    snackbarHost = snackbar,
    bottomBar = {
        NavigationBar {
            for (entry in Tab.entries) {
                NavigationBarItem(
                    selected = entry == tab,
                    onClick = { onTab(entry) },
                    icon = { Icon(painterResource(entry.icon), contentDescription = null) },
                    label = { Text(entry.label) },
                )
            }
        }
    },
) { padding -> Box(Modifier.fillMaxSize().padding(padding)) { content() } }

@Composable
private fun PermissionScreen(onAsk: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text("The app needs the microphone to measure sound. It never saves or sends a recording.")
    Button(onAsk) { Text("Allow microphone") }
}
