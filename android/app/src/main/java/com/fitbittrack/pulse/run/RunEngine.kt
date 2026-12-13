package com.fitbittrack.pulse.run

/**
 * Turns the session time into something that cannot jump: the time already recorded plus how far the phone's
 * uptime clock (SystemClock.elapsedRealtime) has moved since. After a restart [startT] comes from what was
 * saved, so a changed phone clock never makes the session run backwards.
 */
class SessionClock(private val startT: Long, private val uptimeAtStart: Long) {
    fun now(uptime: Long): Long = startT + (uptime - uptimeAtStart).coerceAtLeast(0)
}

/**
 * The one place where a session is counted. Feed it events as they arrive; read [snapshot].
 * Sensors report late (steps by up to 10 seconds), so an event may be older than the one before it. Then the
 * clock stays where it is: steps and heart rate count from now, and GPS points keep their own time for speed.
 * Not thread safe: one owner calls it from one thread.
 */
class RunEngine(val config: RunConfig) {

    var phase = RunPhase.Recording
        private set

    /** Session time of the last event. */
    var lastT = 0L
        private set

    private var movingMs = 0L
    private var meters = 0.0
    private var finishedAt = 0L

    private val history = mutableListOf(RunSample(0, 0.0))
    val samples: List<RunSample> get() = history

    private val segments = mutableListOf<MutableList<GeoPoint>>()
    /** The route for the map, broken where the session was paused. */
    val route: List<List<GeoPoint>> get() = segments

    // GPS
    private var anchor: RunEvent.Fix? = null
    private var newSegment = true
    private var jump: RunEvent.Fix? = null
    private var jumps = 0
    private var lastFix: RunEvent.Fix? = null
    private var lastGoodT: Long? = null

    // auto-pause
    private var smoothLat = 0.0
    private var smoothLon = 0.0
    private var stillRef: RunEvent.Fix? = null
    private var stillSince: Long? = null
    private var movingSince: Long? = null

    // steps
    private var counter: Long? = null
    private var steps = 0L
    private val stepTrail = ArrayDeque<Pair<Long, Long>>()

    // heart
    private var bpm: Int? = null
    private var bpmAt = 0L
    private val zoneMs = Zone.entries.associateWith { 0L }.toMutableMap()
    private var beatSum = 0.0
    private var beatMs = 0L
    private var maxBpm: Int? = null
    private var bpmAtFinish: Int? = null
    private var recovery: Int? = null

    // treadmill
    /** Metres a second as the user typed it, or null while steps are counted. */
    var typedSpeed: Double? = null
        private set
    private var grade = 0.0
    val inclinePercent: Double get() = grade * 100

    /** Calories for the ground covered, without the body's resting burn. */
    var moveKcal = 0.0
        private set

    // height
    private var barometer = false
    private var smooth: Double? = null
    private var low: Double? = null
    private var climb = 0.0

    private var splitsSaid = 0
    private var halfSaid = false
    private var doneSaid = false

    private val treadmill = config.kind == RunKind.Treadmill
    private val cues = mutableListOf<RunCue>()

    /** Takes one event and returns what there is to announce because of it. */
    fun apply(e: RunEvent): List<RunCue> {
        cues.clear()
        if (phase == RunPhase.Finished) {
            afterFinish(e)
            return emptyList()
        }
        advance(e.t)
        when (e) {
            is RunEvent.Fix -> fix(e)
            is RunEvent.Steps -> step(e)
            is RunEvent.Heart -> heart(e)
            is RunEvent.Altitude -> {
                // The two sensors disagree by tens of metres: switching must not look like a climb.
                if (!barometer) {
                    smooth = null
                    low = null
                }
                barometer = true
                height(e.meters, BAROMETER_STEP_M)
            }
            is RunEvent.Speed -> typedSpeed = e.metersPerSecond?.takeIf { it > 0 && treadmill }
            is RunEvent.Incline -> grade = (e.percent / 100).coerceIn(0.0, 0.4)
            is RunEvent.Pause -> if (phase != RunPhase.Paused) stop(RunPhase.Paused)
            is RunEvent.Resume -> if (phase != RunPhase.Recording) restart()
            is RunEvent.SensorsLost -> {
                counter = null
                stepTrail.clear()
                bpm = null
                anchor = null
                newSegment = true
                lastFix = null
                lastGoodT = null
            }
            is RunEvent.Finish -> {
                bpmAtFinish = freshBpm()
                finishedAt = lastT
                phase = RunPhase.Finished
                if (meters > history.last().meters || movingMs > history.last().movingMs) mark()
            }
            is RunEvent.Tick -> Unit
        }
        announce()
        return cues.toList()
    }

    private fun advance(t: Long) {
        val dt = t - lastT
        if (dt <= 0) return
        if (phase == RunPhase.Recording) {
            movingMs += dt
            // A reading counts for a few seconds only; after that the band is silent and nothing is added.
            bpm?.let { b ->
                val counted = (minOf(t, bpmAt + HEART_FRESH_MS) - lastT).coerceAtLeast(0)
                if (counted > 0) {
                    zoneMs.merge(RunMath.zone(b, config.maxHeartRate, config.restingHeartRate), counted, Long::plus)
                    beatSum += b.toDouble() * counted
                    beatMs += counted
                }
            }
        }
        lastT = t
        typedSpeed?.let { if (phase == RunPhase.Recording) add(it * dt / 1_000, it) }
    }

    private fun add(more: Double, speed: Double) {
        meters += more
        config.weightKg?.let { moveKcal += RunMath.moveCalories(more, speed, grade, it) }
        mark()
    }

    /** Notes how far the session is now, at most one note a second. */
    private fun mark() {
        val s = RunSample(movingMs, meters, climb, freshBpm())
        if (history.size > 1 && movingMs - history[history.size - 2].movingMs < 1_000) history[history.lastIndex] = s
        else history += s
    }

    private fun stop(into: RunPhase) {
        phase = into
        stillSince = null
        movingSince = null
        stillRef = null
        if (into == RunPhase.Paused) {
            // No line across a pause: the user may have taken a lift or a bus.
            anchor = null
            newSegment = true
            jump = null
            jumps = 0
        }
    }

    private fun restart() {
        phase = RunPhase.Recording
        stillSince = null
        movingSince = null
        stillRef = null
        stepTrail.clear()
    }

    private fun fix(f: RunEvent.Fix) {
        if (treadmill) return
        lastFix = f
        if (f.accuracy > MAX_ACCURACY_M) return
        // After a silence there is nothing to say about the time in between.
        val silent = lastGoodT.let { it == null || f.t - it > SILENT_MS }
        lastGoodT = f.t
        if (!barometer && f.altitude != null) height(f.altitude, GPS_STEP_M)
        if (phase == RunPhase.Paused) return
        if (config.autoPause) autoPause(f, silent)
        if (phase != RunPhase.Recording) return

        val from = anchor
        if (from == null) {
            accept(f)
        } else {
            val dt = f.t - from.t
            if (dt <= 0) return
            val d = RunMath.distance(from.lat, from.lon, f.lat, f.lon)
            val speed = d / (dt / 1_000.0)
            if (speed > MAX_SPEED) {
                outlier(f)
                return
            }
            jump = null
            jumps = 0
            // Small moves are GPS noise until they add up, and nothing counts while the chip says we stand.
            if (d < noise(f) || (f.speed != null && f.speed < STILL_SPEED)) {
                mark()
                return
            }
            accept(f)
            add(d, speed)
        }
    }

    /** A move smaller than this may be nothing but GPS noise. */
    private fun noise(f: RunEvent.Fix): Double = maxOf(MIN_MOVE_M, f.accuracy / 2.0)

    /** An impossible jump is ignored. Several that agree with each other mean the old position was the wrong one. */
    private fun outlier(f: RunEvent.Fix) {
        val last = jump
        val agrees = last != null && f.t > last.t &&
            RunMath.distance(last.lat, last.lon, f.lat, f.lon) / ((f.t - last.t) / 1_000.0) <= MAX_SPEED
        jumps = if (agrees) jumps + 1 else 1
        jump = f
        if (jumps >= JUMPS_TO_BELIEVE) {
            newSegment = true
            accept(f)
            jump = null
            jumps = 0
        }
    }

    private fun accept(f: RunEvent.Fix) {
        anchor = f
        if (newSegment || segments.isEmpty()) segments += mutableListOf<GeoPoint>()
        newSegment = false
        segments.last() += GeoPoint(f.t, f.lat, f.lon, f.altitude)
    }

    private fun autoPause(f: RunEvent.Fix, silent: Boolean) {
        if (silent) {
            stillSince = null
            movingSince = null
        }
        // Without a speed from the chip, movement is judged on position. Rough points jump about, so those are smoothed.
        if (silent || stillRef == null || f.accuracy <= SHARP_ACCURACY_M) {
            smoothLat = f.lat
            smoothLon = f.lon
        } else {
            smoothLat += (f.lat - smoothLat) * SMOOTHING_POSITION
            smoothLon += (f.lon - smoothLon) * SMOOTHING_POSITION
        }
        val here = f.copy(lat = smoothLat, lon = smoothLon)
        val ref = stillRef
        val moved = ref != null && RunMath.distance(ref.lat, ref.lon, here.lat, here.lon) >= noise(f)
        val moving = f.speed?.let { it > if (phase == RunPhase.AutoPaused) MOVING_SPEED else STILL_SPEED } ?: moved
        // While stopped the spot stays, so walking away from it keeps counting as movement.
        if (ref == null || (phase == RunPhase.Recording && (moved || moving))) stillRef = here

        if (phase == RunPhase.Recording) {
            if (moving) {
                stillSince = null
                return
            }
            val since = stillSince ?: f.t.also { stillSince = it }
            if (f.t - since >= STILL_AFTER_MS) {
                // The waiting time before noticing was standing too.
                movingMs = (movingMs - (f.t - since)).coerceAtLeast(0)
                forgetHeart(f.t - since)
                for (i in history.indices) if (history[i].movingMs > movingMs) history[i] = history[i].copy(movingMs = movingMs)
                stop(RunPhase.AutoPaused)
                stillRef = here
                cues += RunCue.AutoPaused
            }
        } else if (phase == RunPhase.AutoPaused) {
            if (!moving) {
                movingSince = null
                return
            }
            val since = movingSince ?: f.t.also { movingSince = it }
            if (f.t - since >= MOVING_AFTER_MS) {
                movingMs += f.t - since
                restart()
                stillRef = here
                cues += RunCue.AutoResumed
            }
        }
    }

    /** Takes waiting time back out of the zones too, so they never add up to more than the moving time. */
    private fun forgetHeart(ms: Long) {
        val b = bpm ?: return
        val zone = RunMath.zone(b, config.maxHeartRate, config.restingHeartRate)
        val cut = minOf(ms, zoneMs.getValue(zone), beatMs)
        zoneMs[zone] = zoneMs.getValue(zone) - cut
        beatSum -= b.toDouble() * cut
        beatMs -= cut
    }

    private fun step(e: RunEvent.Steps) {
        val before = counter
        counter = e.counter
        // A smaller number means the sensor started again (phone restarted): start from there.
        if (before == null || e.counter < before || phase != RunPhase.Recording) return
        val more = e.counter - before
        steps += more
        // The first batch was walked at some unknown time before now, so cadence is measured from here on.
        stepTrail.addLast(lastT to steps)
        while (stepTrail.size > 2 && lastT - stepTrail[1].first >= CADENCE_MS) stepTrail.removeFirst()
        if (treadmill && typedSpeed == null && more > 0) {
            val cadence = cadence() ?: 0
            val length = if (cadence >= RUN_CADENCE) config.runStepMeters else config.walkStepMeters
            add(more * length, length * (if (cadence > 0) cadence else 100) / 60.0)
        }
    }

    private fun cadence(): Int? {
        val first = stepTrail.firstOrNull() ?: return null
        // Between the first and the newest batch: the time since the newest one has no steps to go with it yet.
        val newest = stepTrail.last()
        val span = newest.first - first.first
        if (span < CADENCE_MIN_MS || lastT - newest.first > STEPS_FRESH_MS) return null
        return Math.round((newest.second - first.second) * 60_000.0 / span).toInt()
    }

    private fun heart(e: RunEvent.Heart) {
        bpm = e.bpm
        bpmAt = lastT
        e.bpm?.let { maxBpm = maxOf(maxBpm ?: it, it) }
    }

    private fun freshBpm(): Int? = bpm?.takeIf { lastT - bpmAt <= HEART_FRESH_MS }

    private fun height(meters: Double, step: Double) {
        val s = smooth?.let { it + (meters - it) * SMOOTHING } ?: meters
        smooth = s
        val from = low
        when {
            from == null || phase != RunPhase.Recording -> low = s
            s - from >= step -> {
                climb += s - from
                low = s
            }
            s < from -> low = s
        }
    }

    private fun announce() {
        val done = (meters / config.splitMeters).toInt()
        if (done > splitsSaid) {
            splitsSaid = done
            RunMath.splits(history, config.splitMeters).getOrNull(done - 1)?.let { cues += RunCue.SplitDone(done, it.ms) }
        }
        val share = targetShare() ?: return
        if (share >= 1 && !doneSaid) {
            doneSaid = true
            halfSaid = true
            cues += RunCue.TargetDone
        } else if (share >= 0.5 && !halfSaid) {
            halfSaid = true
            cues += RunCue.TargetHalf
        }
    }

    private fun targetShare(): Float? = when (val t = config.target) {
        RunTarget.None -> null
        is RunTarget.Distance -> (meters / t.meters).toFloat()
        is RunTarget.Time -> (movingMs.toDouble() / t.ms).toFloat()
    }

    /** Only the heart rate a minute later is still of interest. */
    private fun afterFinish(e: RunEvent) {
        if (e !is RunEvent.Heart || recovery != null) return
        val start = bpmAtFinish ?: return
        val now = e.bpm ?: return
        if (e.t - finishedAt in RECOVERY_AFTER_MS..RECOVERY_AFTER_MS + HEART_FRESH_MS) recovery = start - now
    }

    private fun speedNow(): Double? {
        if (phase != RunPhase.Recording) return null
        typedSpeed?.let { return it }
        if (!treadmill && lastGoodT.let { it == null || lastT - it > SIGNAL_LOST_MS }) return null
        val from = history.lastOrNull { it.movingMs <= movingMs - PACE_WINDOW_MS } ?: history.first()
        val span = movingMs - from.movingMs
        return if (span < PACE_MIN_MS) null else (meters - from.meters) / (span / 1_000.0)
    }

    private fun gps(): GpsState {
        val f = lastFix ?: return GpsState.NoSignal
        return when {
            lastT - f.t > SIGNAL_LOST_MS -> GpsState.NoSignal
            f.accuracy <= MAX_ACCURACY_M -> GpsState.Good
            f.accuracy <= WEAK_ACCURACY_M -> GpsState.Weak
            else -> GpsState.NoSignal
        }
    }

    fun snapshot(): RunSnapshot {
        // Outdoors without a single good point there is no distance to show, not zero.
        val distance = if (!treadmill && segments.isEmpty()) null else meters
        val now = freshBpm()
        return RunSnapshot(
            kind = config.kind,
            phase = phase,
            elapsedMs = lastT,
            movingMs = movingMs,
            meters = distance,
            speedNow = speedNow(),
            avgSpeed = distance?.takeIf { movingMs >= PACE_MIN_MS }?.let { it / (movingMs / 1_000.0) },
            steps = steps,
            cadence = if (phase == RunPhase.Recording) cadence() else null,
            stepLengthMeters = distance?.takeIf { steps > 0 && it > 0 }?.let { it / steps },
            bpm = now,
            zone = now?.let { RunMath.zone(it, config.maxHeartRate, config.restingHeartRate) },
            zoneMs = zoneMs.toMap(),
            avgBpm = if (beatMs > 0) Math.round(beatSum / beatMs).toInt() else null,
            maxBpm = maxBpm,
            recovery = recovery,
            calories = config.weightKg?.let { moveKcal + RunMath.restCalories(movingMs, it) },
            climbMeters = climb,
            gps = gps(),
            targetDone = targetShare()?.coerceIn(0f, 1f),
        )
    }

    companion object {
        const val MAX_ACCURACY_M = 20f
        private const val WEAK_ACCURACY_M = 50f
        /** 43 km/h: faster than any runner. */
        private const val MAX_SPEED = 12.0
        private const val JUMPS_TO_BELIEVE = 3
        private const val MIN_MOVE_M = 3.0
        private const val SIGNAL_LOST_MS = 10_000L
        private const val SILENT_MS = 5_000L
        private const val PACE_WINDOW_MS = 20_000L
        private const val PACE_MIN_MS = 5_000L
        private const val STILL_AFTER_MS = 5_000L
        private const val MOVING_AFTER_MS = 3_000L
        private const val SMOOTHING_POSITION = 0.3
        private const val SHARP_ACCURACY_M = 6f
        private const val STILL_SPEED = 0.5f
        private const val MOVING_SPEED = 0.8f
        private const val CADENCE_MS = 30_000L
        private const val CADENCE_MIN_MS = 10_000L
        private const val STEPS_FRESH_MS = 12_000L
        const val RUN_CADENCE = 140
        const val HEART_FRESH_MS = 10_000L
        private const val RECOVERY_AFTER_MS = 60_000L
        private const val SMOOTHING = 0.2
        private const val BAROMETER_STEP_M = 2.0
        private const val GPS_STEP_M = 8.0
    }
}
