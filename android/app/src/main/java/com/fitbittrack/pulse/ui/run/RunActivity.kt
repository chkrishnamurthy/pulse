package com.fitbittrack.pulse.ui.run

import com.fitbittrack.pulse.ui.theme.MatchSystemBars
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.run.RunPermissions
import com.fitbittrack.pulse.run.RunScreens
import com.fitbittrack.pulse.run.RunService
import com.fitbittrack.pulse.ui.theme.PulseTheme

/**
 * Setting up, recording and saving a run or walk. It is its own screen so that the live numbers can show over
 * a locked phone without showing anything else of Pulse: history and the rest need an unlock.
 */
class RunActivity : ComponentActivity() {

    private val vm: RunViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Before the first frame: without a running session nothing of this screen may show over the lock.
        setShowWhenLocked(vm.live.value?.finished == false)
        vm.open(if (savedInstanceState == null) RunScreens.kindOf(intent) else null)
        setContent {
            val theme by vm.theme.collectAsStateWithLifecycle()
            theme?.let {
                MatchSystemBars(it)
                PulseTheme(mode = it) { Content() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.open(RunScreens.kindOf(intent))
    }

    @Composable
    private fun Content() {
        val stage by vm.stage.collectAsStateWithLifecycle()
        val live by vm.live.collectAsStateWithLifecycle()
        val units by vm.units.collectAsStateWithLifecycle()
        val settings by vm.settings.collectAsStateWithLifecycle()
        val stepGoal by vm.stepGoal.collectAsStateWithLifecycle()

        var resumed by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) {
            resumed++
            // The service may be missing after the app was in the background: give the recording its notification back.
            val current = vm.live.value
            if (current != null && !current.interrupted && !current.finished) RunService.start(this@RunActivity)
            onPauseOrDispose {}
        }

        val session = stage == Stage.Session
        val overLock = live?.finished == false
        LaunchedEffect(overLock) { setShowWhenLocked(overLock) }
        // Saved or deleted elsewhere (or nothing open any more): back to the choice.
        LaunchedEffect(session, live == null) { if (session && live == null && !closing) vm.toChoose() }

        Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (val at = stage) {
                    Stage.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    Stage.Choose -> ChooseScreen(vm, onClose = ::finish)
                    is Stage.Ready -> {
                        BackHandler { vm.toChoose() }
                        ReadyScreen(vm, at.kind)
                    }
                    is Stage.Countdown -> {
                        BackHandler { vm.cancelCountdown() }
                        CountdownScreen(vm, at.kind)
                    }
                    Stage.Session -> live?.let { run ->
                        val keyguard = getSystemService(KeyguardManager::class.java)
                        val phone = remember(resumed, run.snapshot.elapsedMs, run.snapshot.phase) {
                            PhoneNow(keyguard.isKeyguardLocked, RunPermissions.preciseLocation(this@RunActivity))
                        }
                        if (run.finished) {
                            SaveScreen(vm, run, units, onSaved = ::showSaved, onDeleted = ::close, onClose = ::finish, healthRow = { HealthSwitch() })
                        } else {
                            LiveScreen(vm, run, units, settings.voice, stepGoal, phone, onMinimise = ::finish, onFinish = ::finishSession)
                        }
                    }
                }
            }
        }
    }

    private var closing = false

    /** Finishing shows the save page, so a locked phone is unlocked first. */
    private fun finishSession() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            vm.finish()
            return
        }
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                vm.finish()
            }
        })
    }

    private fun showSaved(id: String) {
        closing = true
        startActivity(RunScreens.page(this, id))
        finish()
    }

    private fun close() {
        closing = true
        finish()
    }
}
