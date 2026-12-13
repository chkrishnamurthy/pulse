package com.fitbittrack.pulse.run

import kotlinx.coroutines.async
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.fitbittrack.pulse.direct.HeartHub
import com.fitbittrack.pulse.direct.LiveState
import com.fitbittrack.pulse.direct.PhoneSteps
import com.fitbittrack.pulse.ui.model.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The open session as the screens and the notification see it. */
data class LiveRun(
    val run: RunEntity,
    val config: RunConfig,
    val snapshot: RunSnapshot,
    val route: List<List<GeoPoint>>,
    val splits: List<RunSplit>,
    /** Pulse was stopped during this session and nothing is being recorded: ask Resume or Finish. */
    val interrupted: Boolean,
    val typedSpeed: Double?,
    val incline: Double,
) {
    val finished: Boolean get() = snapshot.phase == RunPhase.Finished
}

/**
 * The one owner of the open session: it listens to the sensors, counts with [RunEngine] and saves every few
 * seconds. Screens only show [live] and pass on what the user taps. Everything runs on the main thread.
 */
class RunRecorder(
    private val context: Context,
    private val repo: RunRepository,
    private val prefs: RunPrefs,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val heart get() = HeartHub.get(context)
    private val voice get() = RunGraph.voice(context)
    private var voiceOn = false
    private var units = Units.Metric
    private val gps = GpsSource(context)
    private val barometer = Barometer(context)
    /** A new one for every start: an old one still holds the last session's count, which would be read as the baseline. */
    private var phone: PhoneSteps? = null
    private var wake: PowerManager.WakeLock? = null

    private val _live = MutableStateFlow<LiveRun?>(null)
    val live: StateFlow<LiveRun?> = _live.asStateFlow()

    /** True while the foreground service is needed: sensors on, or waiting for the heart rate after the finish. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private var run: RunEntity? = null
    private var engine: RunEngine? = null
    private var clock = SessionClock(0, 0)
    private val buffer = mutableListOf<RunEvent>()
    private var sensing = false
    private var startedAtUptime = 0L
    private val jobs = mutableListOf<Job>()
    private var recoveryJob: Job? = null

    /** Start, finish and the like, one at a time. */
    private val actions = Mutex()
    /** Writes go to the database in the order they were made. */
    private val writing = Mutex()

    private var route: List<List<GeoPoint>> = emptyList()
    private var routePoints = 0
    private var splits: List<RunSplit> = emptyList()
    private var splitsFor = -1

    private fun uptime() = SystemClock.elapsedRealtime()
    private fun now() = clock.now(uptime())

    suspend fun start(config: RunConfig): RunRepository.Start = actions.withLock {
        val result = repo.start(config)
        if (result is RunRepository.Start.Started) {
            recoveryJob?.cancel()
            reset()
            run = result.run
            engine = RunEngine(config)
            clock = SessionClock(0, uptime())
            startSensors()
            publish()
        } else if (result is RunRepository.Start.AlreadyOpen) {
            loadLocked()
        }
        result
    }

    /** Brings back an open session from the database, without starting any sensor. */
    suspend fun load() = actions.withLock { loadLocked() }

    private suspend fun loadLocked() {
        if (engine != null) return
        val open = repo.openNow() ?: return
        val e = repo.engine(open)
        reset()
        run = open
        engine = e
        publish()
    }

    fun pause() = command { feed(RunEvent.Pause(now())); flush() }

    fun resume() = command {
        val e = engine ?: return@command
        if (e.phase == RunPhase.Finished) return@command
        if (!sensing) {
            // Cut off: the time and ground in between are unknown, so they count as a pause.
            val r = run ?: return@command
            val last = e.lastT
            val wall = (System.currentTimeMillis() - r.startMs).coerceIn(last, last + MAX_GAP_MS)
            clock = SessionClock(wall, uptime())
            feed(RunEvent.Pause(last))
            feed(RunEvent.SensorsLost(last))
            startSensors()
        }
        feed(RunEvent.Resume(now()))
        flush()
    }

    fun setSpeed(metersPerSecond: Double?) = command {
        if (sensing) feed(RunEvent.Speed(now(), metersPerSecond?.takeIf { it > 0 }))
    }

    fun setIncline(percent: Double) = command {
        if (sensing) feed(RunEvent.Incline(now(), percent.coerceIn(0.0, 40.0)))
    }

    /** Ends the session. It stays open until the user saves or deletes it. */
    suspend fun finish() = actions.withLock {
        loadLocked()
        val e = engine ?: return@withLock
        if (e.phase == RunPhase.Finished) return@withLock
        val wasSensing = sensing
        val bpm = e.snapshot().bpm
        val t = if (sensing) now() else e.lastT
        feed(RunEvent.Finish(t))
        if (wasSensing && bpm != null) watchRecovery(run!!.id, t)
        stopSensors(keepHeart = false)
        flush()
    }

    /** Runs in the recorder's own scope: closing the screen must not stop it half way. */
    suspend fun save(title: String, note: String, feeling: Int, treadmillMeters: Double?): RunEntity? =
        scope.async { saveNow(title, note, feeling, treadmillMeters) }.await()

    private suspend fun saveNow(title: String, note: String, feeling: Int, treadmillMeters: Double?): RunEntity? = actions.withLock {
        loadLocked()
        val r = run ?: return@withLock null
        val e = engine ?: return@withLock null
        stopSensors(keepHeart = false)
        flush()
        // Wait for every earlier write before the totals are read back.
        writing.withLock { }
        val saved = repo.save(r.id, title, note, feeling, treadmillMeters) ?: return@withLock null
        if (saved.treadmillMeters != null) learnStepLength(e, saved.treadmillMeters)
        // In the background: Health Connect must not hold up the Save button.
        scope.launch { RunGraph.health(context).write(saved) }
        reset()
        saved
    }

    suspend fun discard() = scope.async { discardNow() }.await()

    private suspend fun discardNow() = actions.withLock {
        loadLocked()
        val r = run ?: return@withLock
        stopSensors(keepHeart = false)
        recoveryJob?.cancel()
        buffer.clear()
        writing.withLock { repo.delete(r.id) }
        reset()
    }

    /** Test builds feed made-up steps and heart rate through here. */
    fun inject(make: (t: Long) -> RunEvent) = command { if (sensing) feed(make(now())) }

    private suspend fun learnStepLength(e: RunEngine, meters: Double) {
        val s = e.snapshot()
        val cadence = if (s.movingMs > 0) s.steps * 60_000.0 / s.movingMs else 0.0
        val c = e.config
        val running = cadence >= RunEngine.RUN_CADENCE
        prefs.setStepLengths(
            walk = if (running) c.walkStepMeters else RunMath.learnStepLength(c.walkStepMeters, meters, s.steps),
            run = if (running) RunMath.learnStepLength(c.runStepMeters, meters, s.steps) else c.runStepMeters,
        )
    }

    private fun command(block: suspend () -> Unit) {
        scope.launch { actions.withLock { block() } }
    }

    private fun reset() {
        run = null
        engine = null
        buffer.clear()
        route = emptyList()
        routePoints = 0
        splits = emptyList()
        splitsFor = -1
        _live.value = null
    }

    private fun feed(event: RunEvent) {
        val e = engine ?: return
        val cues = e.apply(event)
        if (event !is RunEvent.Tick) buffer += event
        // Spoken here, not by a screen: the screen may be off.
        if (voiceOn) cues.forEach { voice.say(it, units, e.config.kind) }
        publish()
    }

    private fun publish() {
        val e = engine ?: return
        val r = run ?: return
        val points = e.route.sumOf { it.size }
        if (points != routePoints) {
            routePoints = points
            route = e.route.map { it.toList() }
        }
        val marks = e.samples.size
        if (marks != splitsFor) {
            splitsFor = marks
            splits = RunMath.splits(e.samples, e.config.splitMeters)
        }
        _live.value = LiveRun(r, e.config, e.snapshot(), route, splits, interrupted = !sensing && e.phase != RunPhase.Finished, e.typedSpeed, e.inclinePercent)
    }

    private fun flush() {
        val r = run ?: return
        if (buffer.isEmpty()) return
        val batch = buffer.toList()
        buffer.clear()
        scope.launch {
            writing.withLock {
                runCatching { repo.append(r.id, batch) }
                    // The database is busy or full: keep them for the next try.
                    .onFailure { if (run?.id == r.id) buffer.addAll(0, batch) }
            }
        }
    }

    private fun startSensors() {
        val e = engine ?: return
        stopSensors(keepHeart = false)
        sensing = true
        startedAtUptime = uptime()
        _busy.value = true
        hold()
        if (e.config.kind != RunKind.Treadmill) {
            gps.start { p ->
                val at = p.elapsedRealtimeNanos / 1_000_000
                // A point left over from before the start says nothing about this session.
                if (at < startedAtUptime - STALE_MS || !p.hasAccuracy()) return@start
                feed(
                    RunEvent.Fix(
                        clock.now(at), p.latitude, p.longitude, p.accuracy,
                        if (p.hasAltitude()) p.altitude else null, if (p.hasSpeed()) p.speed else null,
                    ),
                )
            }
            barometer.start { feed(RunEvent.Altitude(now(), it)) }
        }
        val counter = PhoneSteps(context).also { phone = it }
        if (counter.start()) jobs += scope.launch { counter.steps.filter { it > 0 }.collect { feed(RunEvent.Steps(now(), it)) } }
        heart.watch()
        jobs += scope.launch {
            var lastAt: java.time.Instant? = null
            var had = false
            heart.state.collect { s ->
                if (s is LiveState.Live) {
                    if (s.at == lastAt) return@collect
                    lastAt = s.at
                    val bpm = s.bpm.takeIf { s.onSkin }
                    had = bpm != null
                    feed(RunEvent.Heart(now(), bpm))
                } else if (had) {
                    had = false
                    feed(RunEvent.Heart(now(), null))
                }
            }
        }
        jobs += scope.launch {
            units = RunGraph.units(context)
            prefs.settings.collect {
                voiceOn = it.voice
                if (it.voice) voice.prepare()
            }
        }
        jobs += scope.launch {
            var ticks = 0
            while (true) {
                delay(1_000)
                feed(RunEvent.Tick(now()))
                if (++ticks % FLUSH_TICKS == 0) flush()
                if (ticks % HOLD_TICKS == 0) hold()
            }
        }
    }

    private fun stopSensors(keepHeart: Boolean) {
        if (sensing) {
            gps.stop()
            barometer.stop()
            phone?.stop()
            phone = null
            jobs.forEach { it.cancel() }
            jobs.clear()
            if (!keepHeart) heart.unwatch()
            sensing = false
        }
        val waiting = recoveryJob?.isActive == true
        if (!waiting) release()
        _busy.value = waiting
    }

    /** Keeps the band a little longer after the finish, to see how fast the heart rate comes down. */
    private fun watchRecovery(runId: String, finishT: Long) {
        recoveryJob?.cancel()
        val from = uptime()
        heart.watch()
        hold()
        recoveryJob = scope.launch {
            try {
                delay(RECOVERY_MS)
                repeat(RECOVERY_TRIES) {
                    val s = heart.state.value as? LiveState.Live
                    val bpm = s?.bpmAt(java.time.Instant.now())?.takeIf { s.onSkin }
                    if (bpm != null) {
                        writing.withLock {
                            repo.append(runId, listOf(RunEvent.Heart(finishT + (uptime() - from), bpm)))
                        }
                        repo.refreshRecovery(runId)
                        return@launch
                    }
                    delay(1_000)
                }
            } finally {
                heart.unwatch()
                if (!sensing) {
                    release()
                    _busy.value = false
                }
            }
        }
        _busy.value = true
    }

    private fun hold() {
        val lock = wake ?: context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pulse:run").apply { setReferenceCounted(false) }.also { wake = it }
        lock.acquire(WAKE_MS)
    }

    private fun release() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
    }

    private companion object {
        const val FLUSH_TICKS = 10
        const val HOLD_TICKS = 600
        const val WAKE_MS = 15 * 60_000L
        const val STALE_MS = 2_000L
        const val MAX_GAP_MS = 24 * 3_600_000L
        const val RECOVERY_MS = 60_000L
        const val RECOVERY_TRIES = 8
    }
}
