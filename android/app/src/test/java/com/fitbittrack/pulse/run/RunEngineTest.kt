package com.fitbittrack.pulse.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunEngineTest {

    private val run = RunConfig(RunKind.Run, autoPause = false)
    private val treadmill = RunConfig(RunKind.Treadmill, weightKg = 70.0)

    /** A point [north] metres up from the start, at second [s]. */
    private fun fix(s: Int, north: Double, accuracy: Float = 5f, speed: Float? = null, altitude: Double? = null) =
        RunEvent.Fix(s * 1_000L, north / METERS_PER_DEGREE, 0.0, accuracy, altitude, speed)

    /** Running north at [speed] m/s from second [from] to [to], one point a second. */
    private fun RunEngine.go(from: Int, to: Int, speed: Double, start: Double = 0.0, gpsSpeed: Boolean = false): List<RunCue> =
        (from..to).flatMap { apply(fix(it, start + (it - from) * speed, speed = if (gpsSpeed) speed.toFloat() else null)) }

    private fun meters(e: RunEngine) = e.snapshot().meters!!

    @Test fun `distance, pace and steady speed of a run`() {
        val e = RunEngine(run)
        e.go(0, 600, 3.0)
        val s = e.snapshot()
        assertEquals(1_800.0, s.meters!!, 3.0)
        assertEquals(600_000L, s.movingMs)
        assertEquals(3.0, s.speedNow!!, 0.2)
        assertEquals(3.0, s.avgSpeed!!, 0.05)
        assertEquals(GpsState.Good, s.gps)
    }

    @Test fun `without a single good point there is no distance, only time`() {
        val e = RunEngine(run)
        repeat(100) { e.apply(fix(it, it * 3.0, accuracy = 1_500f)) }
        val s = e.snapshot()
        assertNull(s.meters)
        assertNull(s.speedNow)
        assertNull(s.avgSpeed)
        assertEquals(99_000L, s.movingMs)
        assertEquals(GpsState.NoSignal, s.gps)
    }

    @Test fun `weak points are not counted`() {
        val e = RunEngine(run)
        e.go(0, 10, 3.0)
        e.apply(fix(11, 500.0, accuracy = 35f))
        assertEquals(30.0, meters(e), 3.0)
        assertEquals(GpsState.Weak, e.snapshot().gps)
    }

    @Test fun `one wild jump is ignored`() {
        val e = RunEngine(run)
        e.go(0, 30, 3.0)
        e.apply(fix(31, 2_000.0))
        e.go(32, 60, 3.0, start = 96.0)
        assertEquals(180.0, meters(e), 4.0)
    }

    @Test fun `a wrong first point is dropped after three that agree`() {
        val e = RunEngine(run)
        e.apply(fix(0, 5_000.0))
        e.go(1, 61, 3.0)
        assertEquals(174.0, meters(e), 8.0)
        assertEquals(2, e.route.size)
    }

    @Test fun `jitter while standing adds nothing`() {
        val e = RunEngine(run)
        repeat(300) { e.apply(fix(it, if (it % 2 == 0) 0.0 else 2.0)) }
        assertEquals(0.0, meters(e), 0.0)
    }

    @Test fun `a tunnel is bridged with a straight line at a possible speed`() {
        val e = RunEngine(run)
        e.go(0, 30, 3.0)
        e.go(130, 160, 3.0, start = 390.0)
        assertEquals(480.0, meters(e), 4.0)
    }

    @Test fun `a pause adds no time and no distance, and breaks the route`() {
        val e = RunEngine(run)
        e.go(0, 60, 3.0)
        e.apply(RunEvent.Pause(60_000))
        e.go(61, 119, 10.0, start = 180.0)
        assertEquals(RunPhase.Paused, e.phase)
        e.apply(RunEvent.Resume(120_000))
        e.go(120, 180, 3.0, start = 1_000.0)
        val s = e.snapshot()
        assertEquals(360.0, s.meters!!, 4.0)
        assertEquals(120_000L, s.movingMs)
        assertEquals(180_000L, s.elapsedMs)
        assertEquals(2, e.route.size)
    }

    @Test fun `standing still pauses by itself and walking on resumes`() {
        for (gpsSpeed in listOf(true, false)) {
            val e = RunEngine(run.copy(autoPause = true))
            e.go(0, 60, 3.0, gpsSpeed = gpsSpeed)
            val stopCues = e.go(61, 120, 0.0, start = 180.0, gpsSpeed = gpsSpeed)
            assertTrue("speed $gpsSpeed", RunCue.AutoPaused in stopCues)
            assertEquals(RunPhase.AutoPaused, e.phase)
            // The five seconds it took to notice are not moving time.
            assertEquals(60_000.0, e.snapshot().movingMs.toDouble(), 2_000.0)
            val goCues = e.go(121, 180, 1.4, start = 180.0, gpsSpeed = gpsSpeed)
            assertTrue("speed $gpsSpeed", RunCue.AutoResumed in goCues)
            assertEquals(RunPhase.Recording, e.phase)
            assertEquals(120_000.0, e.snapshot().movingMs.toDouble(), 5_000.0)
            assertEquals(262.0, meters(e), 6.0)
        }
    }

    @Test fun `noisy points while standing still pause once and stay paused`() {
        val random = java.util.Random(7)
        val e = RunEngine(RunConfig(RunKind.Walk))
        fun noisy(s: Int, north: Double) = fix(s, north + random.nextDouble() * 12 - 6, accuracy = 10f)
        for (i in 0..60) e.apply(noisy(i, i * 1.4))
        assertEquals(RunPhase.Recording, e.phase)
        val standing = (61..360).flatMap { e.apply(noisy(it, 84.0)) }
        assertEquals(listOf(RunCue.AutoPaused), standing.filter { it == RunCue.AutoPaused || it == RunCue.AutoResumed })
        val walking = (361..420).flatMap { e.apply(noisy(it, 84.0 + (it - 360) * 1.4)) }
        assertTrue(RunCue.AutoResumed in walking)
        assertEquals(RunPhase.Recording, e.phase)
    }

    @Test fun `no distance while the GPS chip says we are standing`() {
        val e = RunEngine(run)
        repeat(60) { e.apply(fix(it, if (it % 2 == 0) 0.0 else 12.0, accuracy = 10f, speed = 0f)) }
        assertEquals(0.0, meters(e), 0.0)
    }

    @Test fun `zone time taken back with the waiting time never exceeds moving time`() {
        val e = RunEngine(run.copy(autoPause = true))
        for (i in 0..120) {
            e.apply(RunEvent.Heart(i * 1_000L, 130))
            e.apply(fix(i, minOf(i, 60) * 3.0, speed = if (i <= 60) 3f else 0f))
        }
        assertEquals(RunPhase.AutoPaused, e.phase)
        assertTrue(e.snapshot().zoneMs.values.sum() <= e.snapshot().movingMs)
    }

    @Test fun `late steps and late GPS points do not upset cadence or distance`() {
        val e = RunEngine(run)
        var last = 0
        for (i in 0..120) {
            // The GPS point is for two seconds ago; the step counter speaks every 10 seconds, about 10 seconds late.
            e.apply(RunEvent.Tick(i * 1_000L))
            if (i >= 2) e.apply(fix(i - 2, (i - 2) * 3.0))
            if (i % 10 == 0 && i >= 10) e.apply(RunEvent.Steps((i - 10) * 1_000L, (i - 10) * 3L))
            last = i
            if (i >= 40) assertEquals("at $i", 180.0, e.snapshot().cadence!!.toDouble(), 20.0)
        }
        assertEquals((last - 2) * 3.0, meters(e), 4.0)
        assertEquals(last * 1_000L, e.snapshot().movingMs)
    }

    @Test fun `a slow walk without GPS speed is not mistaken for standing`() {
        val e = RunEngine(RunConfig(RunKind.Walk))
        e.go(0, 300, 0.8)
        assertEquals(RunPhase.Recording, e.phase)
        assertEquals(240.0, meters(e), 5.0)
    }

    @Test fun `silence from the GPS does not pause`() {
        val e = RunEngine(run.copy(autoPause = true))
        e.go(0, 30, 3.0, gpsSpeed = true)
        e.apply(RunEvent.Tick(120_000))
        e.apply(fix(121, 300.0, speed = 3f))
        assertEquals(RunPhase.Recording, e.phase)
        assertEquals(121_000L, e.snapshot().movingMs)
    }

    @Test fun `each kilometre is announced with its time, and the target at half and end`() {
        val e = RunEngine(run.copy(target = RunTarget.Distance(2_000.0)))
        val cues = e.go(0, 700, 3.0)
        val splits = cues.filterIsInstance<RunCue.SplitDone>()
        assertEquals(listOf(1, 2), splits.map { it.number })
        assertEquals(333_000.0, splits[0].ms.toDouble(), 3_000.0)
        assertEquals(1, cues.count { it == RunCue.TargetHalf })
        assertEquals(1, cues.count { it == RunCue.TargetDone })
        assertEquals(1f, e.snapshot().targetDone)
    }

    @Test fun `a time target counts moving time`() {
        val e = RunEngine(run.copy(target = RunTarget.Time(100_000)))
        e.apply(RunEvent.Pause(10_000))
        e.apply(RunEvent.Resume(500_000))
        e.apply(RunEvent.Tick(540_000))
        assertEquals(0.5f, e.snapshot().targetDone)
    }

    @Test fun `heart zones, averages and a dash when the band goes quiet`() {
        val e = RunEngine(run.copy(maxHeartRate = 190, restingHeartRate = 60))
        for (i in 0..59) e.apply(RunEvent.Heart(i * 1_000L, 120))
        for (i in 60..119) e.apply(RunEvent.Heart(i * 1_000L, 150))
        assertEquals(Zone.Vigorous, e.snapshot().zone)
        e.apply(RunEvent.Tick(200_000))
        val s = e.snapshot()
        assertNull(s.bpm)
        assertNull(s.zone)
        assertEquals(60_000L, s.zoneMs[Zone.Moderate])
        // 59 seconds of readings, then 10 more while the last one was still fresh.
        assertEquals(69_000L, s.zoneMs[Zone.Vigorous])
        assertEquals(136, s.avgBpm)
        assertEquals(150, s.maxBpm)
    }

    @Test fun `heart rate a minute after finishing`() {
        val e = RunEngine(run)
        e.apply(RunEvent.Heart(59_000, 160))
        e.apply(RunEvent.Finish(60_000))
        e.apply(RunEvent.Heart(90_000, 140))
        assertNull(e.snapshot().recovery)
        e.apply(RunEvent.Heart(120_500, 128))
        assertEquals(32, e.snapshot().recovery)
        assertEquals(60_000L, e.snapshot().elapsedMs)
    }

    @Test fun `steps count from the first reading, not while paused, and give cadence`() {
        val e = RunEngine(run)
        e.apply(RunEvent.Steps(0, 50_000))
        for (i in 1..60) e.apply(RunEvent.Steps(i * 1_000L, 50_000L + i * 3))
        assertEquals(180L, e.snapshot().steps)
        assertEquals(180, e.snapshot().cadence)
        e.apply(RunEvent.Pause(60_000))
        e.apply(RunEvent.Steps(90_000, 50_500))
        e.apply(RunEvent.Resume(100_000))
        e.apply(RunEvent.Steps(101_000, 50_503))
        assertEquals(183L, e.snapshot().steps)
    }

    @Test fun `a restarted step sensor does not take steps away`() {
        val e = RunEngine(run)
        e.apply(RunEvent.Steps(0, 50_000))
        e.apply(RunEvent.Steps(1_000, 50_010))
        e.apply(RunEvent.Steps(2_000, 4))
        e.apply(RunEvent.Steps(3_000, 14))
        assertEquals(20L, e.snapshot().steps)
    }

    @Test fun `steps taken while Pulse was stopped are not added`() {
        val e = RunEngine(treadmill)
        e.apply(RunEvent.Steps(0, 100))
        e.apply(RunEvent.Steps(1_000, 200))
        e.apply(RunEvent.Pause(1_000))
        e.apply(RunEvent.SensorsLost(1_000))
        e.apply(RunEvent.Resume(600_000))
        e.apply(RunEvent.Steps(601_000, 5_000))
        e.apply(RunEvent.Steps(602_000, 5_002))
        assertEquals(102L, e.snapshot().steps)
    }

    @Test fun `treadmill distance comes from steps, then from the typed speed`() {
        val e = RunEngine(treadmill)
        e.apply(RunEvent.Steps(0, 0))
        for (i in 1..100) e.apply(RunEvent.Steps(i * 1_000L, i * 2L))
        assertEquals(140.0, meters(e), 0.001)
        e.apply(RunEvent.Speed(100_000, 3.0))
        for (i in 101..200) e.apply(RunEvent.Steps(i * 1_000L, i * 2L))
        assertEquals(440.0, meters(e), 0.001)
        assertEquals(3.0, e.snapshot().speedNow!!, 0.0)
        assertTrue(e.snapshot().calories!! > 20)
        assertNull(e.snapshot().cadence.takeIf { it == 0 })
    }

    @Test fun `a treadmill ignores GPS and never pauses by itself`() {
        val e = RunEngine(treadmill)
        e.go(0, 120, 0.0, gpsSpeed = true)
        assertEquals(RunPhase.Recording, e.phase)
        assertEquals(0.0, meters(e), 0.0)
        assertTrue(e.route.isEmpty())
    }

    @Test fun `no weight, no calories`() {
        val e = RunEngine(run)
        e.go(0, 100, 3.0)
        assertNull(e.snapshot().calories)
    }

    @Test fun `climb ignores small wobbles`() {
        val e = RunEngine(run)
        for (i in 0..100) e.apply(RunEvent.Altitude(i * 1_000L, 100.0 + i % 2))
        assertEquals(0.0, e.snapshot().climbMeters, 0.0)
        for (i in 101..300) e.apply(RunEvent.Altitude(i * 1_000L, 100.0 + (i - 100) * 0.1))
        assertEquals(20.0, e.snapshot().climbMeters, 3.0)
    }

    @Test fun `the pressure sensor taking over from GPS height is not a climb`() {
        val e = RunEngine(run)
        for (i in 0..10) e.apply(fix(i, i * 3.0, altitude = 100.0))
        for (i in 11..30) e.apply(RunEvent.Altitude(i * 1_000L, 160.0))
        assertEquals(0.0, e.snapshot().climbMeters, 0.0)
    }

    @Test fun `nothing changes after finishing`() {
        val e = RunEngine(run)
        e.go(0, 60, 3.0)
        e.apply(RunEvent.Finish(60_000))
        val s = e.snapshot()
        e.go(61, 120, 3.0, start = 180.0)
        e.apply(RunEvent.Resume(121_000))
        assertEquals(s, e.snapshot())
        assertEquals(RunPhase.Finished, e.phase)
    }

    @Test fun `replaying the saved events without the clock ticks gives the same numbers`() {
        val events = mutableListOf<RunEvent>()
        events += RunEvent.Steps(0, 10)
        for (i in 0..900) {
            val north = when { i < 300 -> i * 3.0; i < 360 -> 900.0; else -> 900.0 + (i - 360) * 3.0 }
            events += fix(i, north, speed = if (i in 300..360) 0f else 3f, altitude = 100.0 + i * 0.05)
            events += RunEvent.Heart(i * 1_000L + 100, 130 + i % 20)
            events += RunEvent.Steps(i * 1_000L + 200, 10L + i * 2)
            if (i == 600) events += RunEvent.Pause(i * 1_000L + 300)
            if (i == 630) events += RunEvent.Resume(i * 1_000L + 300)
            events += RunEvent.Tick(i * 1_000L + 700)
        }
        events += RunEvent.Finish(901_000)
        val config = RunConfig(RunKind.Run, weightKg = 70.0)
        val live = RunEngine(config).also { engine -> events.forEach { engine.apply(it) } }
        val replayed = RunEngine(config).also { engine -> events.filterNot { it is RunEvent.Tick }.forEach { engine.apply(it) } }
        assertEquals(live.snapshot(), replayed.snapshot())
        assertEquals(live.route, replayed.route)
        assertNotNull(live.snapshot().calories)
    }

    @Test fun `the session clock only moves forward`() {
        val clock = SessionClock(startT = 90_000, uptimeAtStart = 5_000_000)
        assertEquals(90_000L, clock.now(5_000_000))
        assertEquals(91_500L, clock.now(5_001_500))
        assertEquals(90_000L, clock.now(4_000_000))
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_194.9266
    }
}
