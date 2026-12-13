package com.fitbittrack.pulse.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunMathTest {

    /** A steady run: [speed] metres a second, one sample a second. */
    private fun steady(seconds: Int, speed: Double) = (0..seconds).map { RunSample(it * 1_000L, it * speed) }

    @Test fun `one degree of latitude is about 111 km`() {
        assertEquals(111_195.0, RunMath.distance(0.0, 0.0, 1.0, 0.0), 1.0)
    }

    @Test fun `pace per kilometre and per mile, a dash when barely moving`() {
        assertEquals(400, RunMath.paceSeconds(2.5, 1_000.0))
        assertEquals(644, RunMath.paceSeconds(2.5, RunMath.MILE))
        assertNull(RunMath.paceSeconds(0.1, 1_000.0))
        assertNull(RunMath.paceSeconds(null, 1_000.0))
    }

    @Test fun `zones use the heart-rate reserve, or the top heart rate without a resting one`() {
        // Top 190, resting 60: moderate from 112, vigorous from 138, peak from 171 (rounded up).
        assertEquals(Zone.Light, RunMath.zone(111, 190, 60))
        assertEquals(Zone.Moderate, RunMath.zone(112, 190, 60))
        assertEquals(Zone.Vigorous, RunMath.zone(138, 190, 60))
        assertEquals(Zone.Peak, RunMath.zone(171, 190, 60))
        assertEquals(Zone.Light, RunMath.zone(121, 190, null))
        assertEquals(Zone.Moderate, RunMath.zone(122, 190, null))
    }

    @Test fun `walking and running calories follow the standard formulas`() {
        // 1 km walking on the flat at 70 kg: 0.1 ml per kg per metre.
        assertEquals(35.0, RunMath.moveCalories(1_000.0, 1.4, 0.0, 70.0), 0.001)
        assertEquals(70.0, RunMath.moveCalories(1_000.0, 3.0, 0.0, 70.0), 0.001)
        assertTrue(RunMath.moveCalories(1_000.0, 1.4, 0.05, 70.0) > 60.0)
        // Ten minutes of just being alive at 70 kg.
        assertEquals(12.25, RunMath.restCalories(600_000, 70.0), 0.001)
    }

    @Test fun `splits are cut at exactly each kilometre, with the rest as a last short one`() {
        val splits = RunMath.splits(steady(800, 3.0), 1_000.0)
        assertEquals(3, splits.size)
        assertEquals(333_333L, splits[0].ms)
        assertEquals(333_334L, splits[1].ms)
        assertEquals(400.0, splits[2].meters, 0.001)
        assertEquals(800_000L, splits.sumOf { it.ms })
    }

    @Test fun `splits in miles, and none before anything happened`() {
        val splits = RunMath.splits(steady(1_000, 3.0), RunMath.MILE)
        assertEquals(2, splits.size)
        assertEquals(RunMath.MILE, splits[0].meters, 0.001)
        assertTrue(RunMath.splits(listOf(RunSample(0, 0.0)), 1_000.0).isEmpty())
        assertTrue(RunMath.splits(emptyList(), 1_000.0).isEmpty())
    }

    @Test fun `an exact kilometre leaves no empty last split`() {
        assertEquals(1, RunMath.splits(steady(500, 2.0), 1_000.0).size)
    }

    @Test fun `one long jump closes several splits`() {
        val splits = RunMath.splits(listOf(RunSample(0, 0.0), RunSample(600_000, 2_000.0)), 1_000.0)
        assertEquals(listOf(300_000L, 300_000L), splits.map { it.ms })
    }

    @Test fun `the fastest kilometre is found anywhere in the run`() {
        // Slow km, fast km, slow km.
        val samples = mutableListOf(RunSample(0, 0.0))
        var ms = 0L
        var m = 0.0
        for (speed in listOf(2.0, 4.0, 2.0)) repeat((1_000 / speed).toInt()) {
            ms += 1_000
            m += speed
            samples += RunSample(ms, m)
        }
        assertEquals(250_000L, RunMath.fastest(samples, 1_000.0))
        assertNull(RunMath.fastest(samples, 5_000.0))
    }

    @Test fun `standing still before the fastest stretch is not counted into it`() {
        val samples = listOf(RunSample(0, 0.0), RunSample(1_000, 0.0), RunSample(60_000, 0.0), RunSample(360_000, 1_000.0))
        assertEquals(300_000L, RunMath.fastest(samples, 1_000.0))
    }

    @Test fun `a treadmill correction stretches the whole history`() {
        val fixed = RunMath.correct(steady(100, 2.0), 250.0, 100_000)
        assertEquals(250.0, fixed.last().meters, 0.001)
        assertEquals(125.0, fixed[50].meters, 0.001)
    }

    @Test fun `a treadmill correction works when nothing was estimated`() {
        val fixed = RunMath.correct(listOf(RunSample(0, 0.0)), 1_000.0, 600_000)
        assertEquals(1_000.0, fixed.last().meters, 0.001)
        assertEquals(600_000L, fixed.last().movingMs)
    }

    @Test fun `step length is learned, silly results are ignored`() {
        assertEquals(0.865, RunMath.learnStepLength(0.70, 935.0, 1_000), 0.001)
        assertEquals(0.70, RunMath.learnStepLength(0.70, 9_000.0, 1_000), 0.0)
        assertEquals(0.70, RunMath.learnStepLength(0.70, 100.0, 120), 0.0)
    }

    @Test fun `two records of the same outing overlap by more than half`() {
        assertTrue(RunMath.sameSession(0, 100, 10, 90))
        assertTrue(RunMath.sameSession(0, 100, 40, 140))
        assertFalse(RunMath.sameSession(0, 100, 60, 160))
        assertFalse(RunMath.sameSession(0, 100, 100, 200))
    }
}
