package com.fitbittrack.pulse.run

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** The one place runs and walks are read and written. Everything is on this phone. */
class RunRepository(
    private val dao: RunDao,
    /** True while a strength workout is open: only one session at a time. */
    private val workoutOpen: suspend () -> Boolean = { false },
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val lock = Mutex()

    sealed interface Start {
        data class Started(val run: RunEntity) : Start
        /** A run or walk is open already: show that one. */
        data class AlreadyOpen(val run: RunEntity) : Start
        data object WorkoutOpen : Start
    }

    val open: Flow<RunEntity?> get() = dao.openRun()
    val saved: Flow<List<RunEntity>> get() = dao.saved()
    fun run(id: String): Flow<RunEntity?> = dao.runFlow(id)
    suspend fun openNow(): RunEntity? = dao.openRunNow()
    suspend fun get(id: String): RunEntity? = dao.run(id)

    suspend fun start(config: RunConfig): Start = lock.withLock {
        dao.openRunNow()?.let { return@withLock Start.AlreadyOpen(it) }
        if (workoutOpen()) return@withLock Start.WorkoutOpen
        val at = now()
        val z = zone()
        val row = RunEntity(
            id = UUID.randomUUID().toString(), kind = config.kind, state = RunRowState.Open,
            startMs = at.toEpochMilli(), zone = z.id, date = at.atZone(z).toLocalDate().toString(),
            config = json.encodeToString(RunConfig.serializer(), config), changedMs = at.toEpochMilli(),
        )
        dao.insert(row)
        Start.Started(row)
    }

    fun config(run: RunEntity): RunConfig =
        runCatching { json.decodeFromString(RunConfig.serializer(), run.config) }.getOrDefault(RunConfig(run.kind))

    suspend fun append(id: String, events: List<RunEvent>) {
        val data = RunCodec.encode(events)
        if (data.isEmpty()) return
        dao.append(id, data, events.maxOf { it.t })
    }

    suspend fun events(id: String): List<RunEvent> = withContext(Dispatchers.Default) {
        dao.chunks(id).flatMap { RunCodec.decode(it.data) }
    }

    /** The session played back from what was saved. */
    suspend fun engine(run: RunEntity): RunEngine = withContext(Dispatchers.Default) {
        RunEngine(config(run)).also { e -> events(run.id).forEach { e.apply(it) } }
    }

    /**
     * Keeps a session: its totals are written next to what was recorded. Also used to change the name,
     * the note or the treadmill distance of a saved one. Returns the row, or null if it is gone.
     */
    suspend fun save(id: String, title: String, note: String, feeling: Int, treadmillMeters: Double?): RunEntity? = lock.withLock {
        val run = dao.run(id) ?: return@withLock null
        val engine = engine(run)
        // Saved without being finished (the app was cut off and the user chose Finish): end it where it stops.
        if (engine.phase != RunPhase.Finished) {
            val finish = RunEvent.Finish(engine.lastT)
            append(id, listOf(finish))
            engine.apply(finish)
        }
        val s = RunSummary.of(engine, treadmillMeters)
        val row = (dao.run(id) ?: return@withLock null).copy(
            state = RunRowState.Saved, title = title.trim().take(80), note = note.trim().take(500), feeling = feeling.coerceIn(0, 4),
            movingMs = s.movingMs, elapsedMs = s.snapshot.elapsedMs, meters = s.meters,
            treadmillMeters = treadmillMeters?.takeIf { it > 0 && run.kind == RunKind.Treadmill },
            steps = s.snapshot.steps, avgBpm = s.snapshot.avgBpm, maxBpm = s.snapshot.maxBpm, recovery = s.snapshot.recovery,
            calories = s.calories, climbMeters = s.snapshot.climbMeters, fast1kMs = s.fast1kMs, fast5kMs = s.fast5kMs,
            changedMs = now().toEpochMilli(),
        )
        dao.update(row)
        row
    }

    /** The heart rate a minute after the finish can arrive after Save: add it to the totals then. */
    suspend fun refreshRecovery(id: String) = lock.withLock {
        val run = dao.run(id)?.takeIf { it.state == RunRowState.Saved } ?: return@withLock
        val recovery = engine(run).snapshot().recovery ?: return@withLock
        dao.update(run.copy(recovery = recovery))
    }

    suspend fun delete(id: String) = lock.withLock { dao.delete(id) }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
