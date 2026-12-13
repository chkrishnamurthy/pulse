package com.fitbittrack.pulse.run

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.runStore: DataStore<Preferences> by preferencesDataStore(name = "run_prefs")

/** The user's choices for runs and walks, and what Pulse has learned about their steps. */
data class RunSettings(
    val voice: Boolean = true,
    val autoPause: Boolean = true,
    /** Saved sessions go to Health Connect. Off until switched on. */
    val healthConnect: Boolean = false,
    val walkStepMeters: Double = 0.70,
    val runStepMeters: Double = 1.00,
    /** Typed by the user, for calories, when neither Health Connect nor Train knows it. */
    val weightKg: Double? = null,
    val target: RunTarget = RunTarget.None,
)

class RunPrefs(private val context: Context) {
    private val voiceKey = booleanPreferencesKey("voice")
    private val autoPauseKey = booleanPreferencesKey("auto_pause")
    private val healthKey = booleanPreferencesKey("health_connect")
    private val walkKey = doublePreferencesKey("walk_step")
    private val runKey = doublePreferencesKey("run_step")
    private val weightKey = doublePreferencesKey("weight_kg")
    private val targetKey = stringPreferencesKey("target")

    val settings: Flow<RunSettings> = context.runStore.data.map { p ->
        val d = RunSettings()
        RunSettings(
            voice = p[voiceKey] ?: d.voice,
            autoPause = p[autoPauseKey] ?: d.autoPause,
            healthConnect = p[healthKey] ?: d.healthConnect,
            walkStepMeters = p[walkKey] ?: d.walkStepMeters,
            runStepMeters = p[runKey] ?: d.runStepMeters,
            weightKg = p[weightKey],
            target = p[targetKey]?.let { runCatching { Json.decodeFromString(RunTarget.serializer(), it) }.getOrNull() } ?: RunTarget.None,
        )
    }

    suspend fun setVoice(on: Boolean) = context.runStore.edit { it[voiceKey] = on }
    suspend fun setAutoPause(on: Boolean) = context.runStore.edit { it[autoPauseKey] = on }
    suspend fun setHealthConnect(on: Boolean) = context.runStore.edit { it[healthKey] = on }
    suspend fun setStepLengths(walk: Double, run: Double) = context.runStore.edit { it[walkKey] = walk; it[runKey] = run }
    suspend fun setWeight(kg: Double) = context.runStore.edit { it[weightKey] = kg }
    suspend fun setTarget(t: RunTarget) = context.runStore.edit { it[targetKey] = Json.encodeToString(RunTarget.serializer(), t) }
}
