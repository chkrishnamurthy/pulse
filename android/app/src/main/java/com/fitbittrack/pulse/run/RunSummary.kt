package com.fitbittrack.pulse.run

/** Everything the finished screens show, worked out from a played-back session. */
data class RunSummary(
    val snapshot: RunSnapshot,
    /** Null: no distance is known (outdoors without GPS). */
    val meters: Double?,
    val calories: Double?,
    val samples: List<RunSample>,
    val splits: List<RunSplit>,
    val route: List<List<GeoPoint>>,
    val fast1kMs: Long?,
    val fast5kMs: Long?,
) {
    val movingMs: Long get() = snapshot.movingMs
    val avgSpeed: Double? get() = meters?.takeIf { movingMs > 0 }?.let { it / (movingMs / 1_000.0) }
    val stepLengthMeters: Double? get() = meters?.takeIf { it > 0 && snapshot.steps > 0 }?.let { it / snapshot.steps }
    /** Steps a minute over the whole session. */
    val cadence: Int? get() = snapshot.steps.takeIf { it > 0 && movingMs >= 10_000 }?.let { Math.round(it * 60_000.0 / movingMs).toInt() }

    companion object {
        /** [treadmillMeters]: what the machine showed; distance, splits and calories follow it. */
        fun of(engine: RunEngine, treadmillMeters: Double? = null): RunSummary {
            val s = engine.snapshot()
            val fix = treadmillMeters?.takeIf { it > 0 && engine.config.kind == RunKind.Treadmill }
            val samples = if (fix == null) engine.samples.toList() else RunMath.correct(engine.samples, fix, s.movingMs)
            val meters = fix ?: s.meters
            val weight = engine.config.weightKg
            val calories = when {
                weight == null -> null
                fix == null -> s.calories
                // Ground covered scales with the distance; what the body burns anyway does not.
                (s.meters ?: 0.0) > 0 -> engine.moveKcal * fix / s.meters!! + RunMath.restCalories(s.movingMs, weight)
                else -> RunMath.moveCalories(fix, fix / (s.movingMs.coerceAtLeast(1) / 1_000.0), 0.0, weight) + RunMath.restCalories(s.movingMs, weight)
            }
            return RunSummary(
                s, meters, calories, samples, RunMath.splits(samples, engine.config.splitMeters), engine.route.map { it.toList() },
                RunMath.fastest(samples, 1_000.0), RunMath.fastest(samples, 5_000.0),
            )
        }
    }
}
