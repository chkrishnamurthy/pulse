package com.fitbittrack.pulse.ui.run

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunGraph
import com.fitbittrack.pulse.run.RunPrefs
import com.fitbittrack.pulse.run.RunSettings
import com.fitbittrack.pulse.run.RunSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The saved sessions, for the pages of the main app. */
class RunPagesViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = RunGraph.repository(app)
    private val prefs: RunPrefs = RunGraph.prefs(app)
    private val health = RunGraph.health(app)

    /** Null while still reading. */
    val saved: StateFlow<List<RunEntity>?> = repository.saved.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The session being recorded or waiting for Save. */
    val open: StateFlow<RunEntity?> = repository.open.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val settings: StateFlow<RunSettings> = prefs.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RunSettings())

    fun run(id: String): Flow<RunEntity?> = repository.run(id)

    /** The session played back: samples, splits and route. */
    suspend fun summary(run: RunEntity): RunSummary = RunSummary.of(repository.engine(run), run.treadmillMeters)

    fun edit(id: String, title: String, note: String, feeling: Int, treadmillMeters: Double?) = viewModelScope.launch {
        repository.save(id, title, note, feeling, treadmillMeters)?.let { health.write(it) }
    }

    fun delete(id: String) = viewModelScope.launch {
        repository.delete(id)
        health.remove(id)
    }

    fun setVoice(on: Boolean) = viewModelScope.launch { prefs.setVoice(on) }
    fun setAutoPause(on: Boolean) = viewModelScope.launch { prefs.setAutoPause(on) }
}
