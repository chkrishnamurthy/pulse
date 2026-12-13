package com.fitbittrack.pulse.ui.run

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fitbittrack.pulse.PulseGraph
import com.fitbittrack.pulse.direct.HeartDevice
import com.fitbittrack.pulse.direct.HeartHub
import com.fitbittrack.pulse.run.LiveRun
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunGraph
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunRepository
import com.fitbittrack.pulse.run.RunService
import com.fitbittrack.pulse.run.RunSettings
import com.fitbittrack.pulse.run.RunTarget
import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.prefs.UiPrefsStore
import com.fitbittrack.pulse.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the run screens show: setting up, counting down, or the session itself (which the recorder owns). */
sealed interface Stage {
    data object Loading : Stage
    data object Choose : Stage
    data class Ready(val kind: RunKind) : Stage
    data class Countdown(val kind: RunKind) : Stage
    data object Session : Stage
}

class RunViewModel(private val app: Application) : AndroidViewModel(app) {

    private val recorder = RunGraph.recorder(app)
    private val prefs = RunGraph.prefs(app)
    private val ui = UiPrefsStore(app)
    val heart = HeartHub.get(app)

    private val _stage = MutableStateFlow<Stage>(Stage.Loading)
    val stage: StateFlow<Stage> = _stage.asStateFlow()

    val live: StateFlow<LiveRun?> = recorder.live
    val settings: StateFlow<RunSettings> = prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, RunSettings())
    val units: StateFlow<Units> = ui.prefs.map { it.units }.stateIn(viewModelScope, SharingStarted.Eagerly, Units.Metric)
    val theme: StateFlow<ThemeMode?> = ui.theme.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val heartOn: StateFlow<Boolean> = ui.liveHeart.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val bandKnown: StateFlow<Boolean> = ui.heartBand.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Today's step goal, for the walk screen. */
    val stepGoal = MutableStateFlow<Int?>(null)

    /** Something the user should read, such as why a session cannot start. */
    val message = MutableStateFlow<String?>(null)

    private var starting = false

    /** Called with what the screen was opened for. An open session always wins. */
    fun open(kind: RunKind?) {
        viewModelScope.launch {
            recorder.load()
            val now = _stage.value
            _stage.value = when {
                recorder.live.value != null -> Stage.Session
                kind != null -> Stage.Ready(kind)
                // Coming back to the app must not throw the user out of the step they are on.
                now is Stage.Ready || now is Stage.Countdown -> now
                else -> Stage.Choose
            }
        }
        viewModelScope.launch {
            stepGoal.value = runCatching { PulseGraph.repository(app).goals.first().dailySteps }.getOrNull()
        }
    }

    fun choose(kind: RunKind) { _stage.value = Stage.Ready(kind) }
    fun toChoose() { message.value = null; _stage.value = Stage.Choose }

    fun countdown(kind: RunKind) { message.value = null; _stage.value = Stage.Countdown(kind) }
    fun cancelCountdown() {
        val s = _stage.value
        if (s is Stage.Countdown && !starting) _stage.value = Stage.Ready(s.kind)
    }

    /** The countdown is over: start recording. Call only while the screen is visible. */
    fun begin(kind: RunKind) {
        // The countdown's clock keeps ticking while the screen is away, so check it was not cancelled.
        if (starting || _stage.value !is Stage.Countdown) return
        starting = true
        viewModelScope.launch {
            try {
                when (recorder.start(RunGraph.config(app, kind, settings.value.target))) {
                    is RunRepository.Start.Started, is RunRepository.Start.AlreadyOpen -> {
                        RunService.start(app)
                        _stage.value = Stage.Session
                    }
                    RunRepository.Start.WorkoutOpen -> {
                        message.value = "Finish or discard your strength workout first."
                        _stage.value = Stage.Ready(kind)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message.value = "Could not start. Please try again."
                _stage.value = Stage.Ready(kind)
            } finally {
                starting = false
            }
        }
    }

    fun pause() = recorder.pause()

    fun resume() {
        recorder.resume()
        RunService.start(app)
    }

    fun finish() = viewModelScope.launch { recorder.finish() }

    fun save(title: String, note: String, feeling: Int, treadmillMeters: Double?, done: (RunEntity) -> Unit) {
        message.value = null
        viewModelScope.launch {
            val saved = runCatching { recorder.save(title, note, feeling, treadmillMeters) }.getOrNull()
            if (saved == null) message.value = "Could not save. Your session is still here; try again."
            else done(saved)
        }
    }

    fun delete(done: () -> Unit) {
        viewModelScope.launch {
            recorder.discard()
            done()
        }
    }

    fun setSpeed(metersPerSecond: Double?) = recorder.setSpeed(metersPerSecond)
    fun setIncline(percent: Double) = recorder.setIncline(percent)

    fun setTarget(t: RunTarget) = viewModelScope.launch { prefs.setTarget(t) }
    fun setVoice(on: Boolean) = viewModelScope.launch { prefs.setVoice(on) }
    fun setAutoPause(on: Boolean) = viewModelScope.launch { prefs.setAutoPause(on) }
    fun setWeight(kg: Double) = viewModelScope.launch { prefs.setWeight(kg) }

    fun useHeart() = viewModelScope.launch { ui.setLiveHeart(true) }
    fun searchBand() = heart.search()
    fun connectBand(d: HeartDevice) = heart.connect(d)

    /** Today, for the default name of a saved session. */
    fun today(): LocalDate = LocalDate.now()
}
