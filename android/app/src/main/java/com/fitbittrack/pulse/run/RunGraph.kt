package com.fitbittrack.pulse.run

import android.content.Context
import com.fitbittrack.pulse.PulseGraph
import com.fitbittrack.pulse.training.TrainingGraph
import com.fitbittrack.pulse.training.TrainingHealth
import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.prefs.UiPrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/** Wiring for runs and walks: one of each for the whole app. */
object RunGraph {
    private class Graph(val context: Context) {
        val prefs = RunPrefs(context)
        val repository = RunRepository(
            TrainingGraph.runDao(context),
            workoutOpen = { TrainingGraph.repository(context).dao.activeSessionNow() != null },
        )
        val recorder by lazy { RunRecorder(context, repository, prefs) }
        val voice by lazy { RunVoice(context) }
        val health = RunHealth(context)
    }

    // Holds the application context only.
    @android.annotation.SuppressLint("StaticFieldLeak")
    @Volatile private var graph: Graph? = null

    private fun graph(context: Context): Graph = graph ?: synchronized(this) { graph ?: Graph(context.applicationContext).also { graph = it } }

    fun repository(context: Context): RunRepository = graph(context).repository
    fun prefs(context: Context): RunPrefs = graph(context).prefs
    fun recorder(context: Context): RunRecorder = graph(context).recorder
    fun voice(context: Context): RunVoice = graph(context).voice
    fun health(context: Context): RunHealth = graph(context).health

    suspend fun units(context: Context): Units = UiPrefsStore(context.applicationContext).prefs.first().units

    /** The choices a new session is counted with: the user's own settings and body numbers. */
    suspend fun config(context: Context, kind: RunKind, target: RunTarget): RunConfig {
        val app = context.applicationContext
        val ui = UiPrefsStore(app)
        val settings = prefs(app).settings.first()
        val personal = ui.personal.first()
        val resting = quietly {
            val today = LocalDate.now()
            PulseGraph.repository(app).daySummaries(today.minusDays(14), today).first().sortedBy { it.date }.mapNotNull { it.restingHeartRate }.lastOrNull()
        }
        val weight = quietly { TrainingHealth(app).bodyWeight()?.second?.div(1_000.0) } ?: settings.weightKg
        return RunConfig(
            kind = kind,
            splitMeters = RunFormat.unitMeters(ui.prefs.first().units),
            target = target,
            autoPause = settings.autoPause && kind != RunKind.Treadmill,
            maxHeartRate = personal.maxHeartRate,
            restingHeartRate = resting,
            weightKg = weight,
            walkStepMeters = settings.walkStepMeters,
            runStepMeters = settings.runStepMeters,
        )
    }

    /** A missing extra never stops a session from starting. */
    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
