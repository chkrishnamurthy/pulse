package com.fitbittrack.pulse.run

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The counting rules that need no memory of their own. */
object RunMath {

    const val MILE = 1_609.344
    private const val EARTH_M = 6_371_000.0

    /** Straight-line distance over the earth (haversine), in metres. */
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_M * asin(min(1.0, sqrt(a)))
    }

    /** Seconds for one kilometre or mile. Null when barely moving: a pace of 40 minutes tells nothing. */
    fun paceSeconds(metersPerSecond: Double?, unitMeters: Double): Int? =
        metersPerSecond?.takeIf { it >= 0.3 }?.let { Math.round(unitMeters / it).toInt() }

    /**
     * Zones by heart-rate reserve, the same cut points as the Heart page (40, 60, 85 %).
     * Without a resting heart rate: the usual share of the top heart rate (64, 77, 94 %).
     */
    fun zone(bpm: Int, max: Int, resting: Int?): Zone {
        val moderate: Double
        val vigorous: Double
        val peak: Double
        if (resting != null && resting < max) {
            val reserve = max - resting
            moderate = resting + 0.40 * reserve
            vigorous = resting + 0.60 * reserve
            peak = resting + 0.85 * reserve
        } else {
            moderate = 0.64 * max
            vigorous = 0.77 * max
            peak = 0.94 * max
        }
        return when {
            bpm >= peak -> Zone.Peak
            bpm >= vigorous -> Zone.Vigorous
            bpm >= moderate -> Zone.Moderate
            else -> Zone.Light
        }
    }

    /** Above 7.2 km/h people run; the formula for walking no longer holds. */
    fun running(metersPerSecond: Double): Boolean = metersPerSecond > 2.0

    /**
     * Calories for covering [meters] (ACSM walking and running formulas), without the body's resting burn.
     * [grade] is the slope as a fraction: 0.02 for a 2 % incline.
     */
    fun moveCalories(meters: Double, metersPerSecond: Double, grade: Double, weightKg: Double): Double {
        val run = running(metersPerSecond)
        val oxygen = meters * ((if (run) 0.2 else 0.1) + (if (run) 0.9 else 1.8) * grade.coerceAtLeast(0.0)) // ml per kg
        return oxygen * weightKg / 1_000 * 5
    }

    /** What the body burns anyway in that time (3.5 ml oxygen per kg a minute). */
    fun restCalories(ms: Long, weightKg: Double): Double = 3.5 * (ms / 60_000.0) * weightKg / 1_000 * 5

    /** The history as distance splits. The last one is partial unless it ends exactly on a boundary. */
    fun splits(samples: List<RunSample>, splitMeters: Double): List<RunSplit> {
        val end = samples.lastOrNull() ?: return emptyList()
        val out = mutableListOf<RunSplit>()
        var fromMs = 0L
        var fromMeters = 0.0
        var fromClimb = 0.0
        val beats = mutableListOf<Int>()
        fun close(ms: Long, meters: Double, climb: Double) {
            out += RunSplit(out.size + 1, meters - fromMeters, ms - fromMs, climb - fromClimb, beats.average().takeIf { beats.isNotEmpty() }?.toInt())
            fromMs = ms
            fromMeters = meters
            fromClimb = climb
            beats.clear()
        }
        var before = RunSample(0, 0.0)
        for (s in samples) {
            s.bpm?.let { beats += it }
            while (s.meters >= (out.size + 1) * splitMeters - TINY) {
                val mark = (out.size + 1) * splitMeters
                close(msAt(before, s, mark), mark, s.climbMeters)
            }
            before = s
        }
        if (end.meters - fromMeters > 1) close(end.movingMs, end.meters, end.climbMeters)
        return out
    }

    /** The quickest time in which [meters] were covered anywhere in the session, or null if it was shorter. */
    fun fastest(samples: List<RunSample>, meters: Double): Long? {
        var best: Long? = null
        var i = 0
        for (j in samples.indices) {
            val start = samples[j].meters - meters
            if (start < -TINY) continue
            while (i + 1 < j && samples[i + 1].meters <= start) i++
            val from = msAt(samples[i], samples[min(i + 1, j)], start.coerceAtLeast(0.0))
            val ms = samples[j].movingMs - from
            if (ms > 0 && (best == null || ms < best)) best = ms
        }
        return best
    }

    /** When distance [mark] was reached, between two neighbouring samples. */
    private fun msAt(a: RunSample, b: RunSample, mark: Double): Long {
        val span = b.meters - a.meters
        if (span <= 0) return b.movingMs
        val share = ((mark - a.meters) / span).coerceIn(0.0, 1.0)
        return a.movingMs + Math.round((b.movingMs - a.movingMs) * share)
    }

    /** The treadmill showed [meters]: stretch or shrink the history to match it. */
    fun correct(samples: List<RunSample>, meters: Double, movingMs: Long): List<RunSample> {
        val estimate = samples.lastOrNull()?.meters ?: 0.0
        // Nothing was estimated (no step sensor, no typed speed): an even pace is the only fair guess.
        if (estimate <= 0) return listOf(RunSample(0, 0.0), RunSample(movingMs, meters))
        val k = meters / estimate
        return samples.map { it.copy(meters = it.meters * k) }
    }

    /**
     * A better step length after the user typed the machine's distance. Short sessions and silly results
     * (a typing mistake) change nothing.
     */
    fun learnStepLength(old: Double, meters: Double, steps: Long): Double {
        if (steps < 200) return old
        val measured = meters / steps
        return if (measured < 0.3 || measured > 2.0) old else old * 0.3 + measured * 0.7
    }

    /** Are these two the same outing (Pulse's and the band's)? More than half of the shorter one overlaps. */
    fun sameSession(startA: Long, endA: Long, startB: Long, endB: Long): Boolean {
        val overlap = min(endA, endB) - maxOf(startA, startB)
        return overlap > 0 && overlap * 2 > min(endA - startA, endB - startB)
    }

    private const val TINY = 1e-6
}
