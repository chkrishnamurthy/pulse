package com.fitbittrack.pulse.run

import kotlinx.serialization.Serializable

/*
 * What a run, walk or treadmill session is made of. Plain Kotlin, no Android.
 *
 * Every time here is "session time": milliseconds since the session started, measured with a clock
 * that never jumps (see SessionClock). The phone's date and clock play no part in the counting.
 */

@Serializable
enum class RunKind { Run, Walk, Treadmill }

enum class RunPhase { Recording, Paused, AutoPaused, Finished }

enum class Zone { Light, Moderate, Vigorous, Peak }

/** NoSignal also covers rough (approximate) location: none of those points is good enough to use. */
enum class GpsState { NoSignal, Weak, Good }

@Serializable
sealed interface RunTarget {
    @Serializable
    data object None : RunTarget
    @Serializable
    data class Distance(val meters: Double) : RunTarget
    /** Moving time, pauses left out. */
    @Serializable
    data class Time(val ms: Long) : RunTarget
}

/** Choices fixed when the session starts. */
@Serializable
data class RunConfig(
    val kind: RunKind,
    /** 1000 for kilometres, [RunMath.MILE] for miles. */
    val splitMeters: Double = 1_000.0,
    val target: RunTarget = RunTarget.None,
    /** Never used on a treadmill. */
    val autoPause: Boolean = true,
    val maxHeartRate: Int = 190,
    val restingHeartRate: Int? = null,
    /** Without it there are no calories. */
    val weightKg: Double? = null,
    val walkStepMeters: Double = 0.70,
    val runStepMeters: Double = 1.00,
)

/**
 * Everything that happens during a session. Saving these and playing them back gives the same numbers again,
 * which is how a session survives Android stopping Pulse.
 */
sealed interface RunEvent {
    val t: Long

    data class Fix(
        override val t: Long,
        val lat: Double,
        val lon: Double,
        /** Metres. Smaller is better. */
        val accuracy: Float,
        val altitude: Double? = null,
        /** Metres a second, as the GPS chip measured it. */
        val speed: Float? = null,
    ) : RunEvent

    /** The phone's step counter as it reads now (it counts since the phone started, not since the session). */
    data class Steps(override val t: Long, val counter: Long) : RunEvent

    /** [bpm] null: the band has no reading. */
    data class Heart(override val t: Long, val bpm: Int?) : RunEvent

    /** Height from the air-pressure sensor. Once one arrives, GPS height is no longer used. */
    data class Altitude(override val t: Long, val meters: Double) : RunEvent

    /** Treadmill speed the user typed. Null: go back to counting steps. */
    data class Speed(override val t: Long, val metersPerSecond: Double?) : RunEvent

    data class Incline(override val t: Long, val percent: Double) : RunEvent
    data class Pause(override val t: Long) : RunEvent
    data class Resume(override val t: Long) : RunEvent
    /** Pulse was stopped and the sensors are starting afresh: what happened in between is unknown and not counted. */
    data class SensorsLost(override val t: Long) : RunEvent
    /** Only moves the clock on. Need not be saved. */
    data class Tick(override val t: Long) : RunEvent
    data class Finish(override val t: Long) : RunEvent
}

/** Something just happened that the voice may want to say. */
sealed interface RunCue {
    data class SplitDone(val number: Int, val ms: Long) : RunCue
    data object TargetHalf : RunCue
    data object TargetDone : RunCue
    data object AutoPaused : RunCue
    data object AutoResumed : RunCue
}

/** One point of the session's history: how far after how much moving time. */
data class RunSample(val movingMs: Long, val meters: Double, val climbMeters: Double = 0.0, val bpm: Int? = null)

data class RunSplit(
    val number: Int,
    /** A full split is [RunConfig.splitMeters] long; the last one can be shorter. */
    val meters: Double,
    val ms: Long,
    val climbMeters: Double,
    val avgBpm: Int?,
)

data class GeoPoint(val t: Long, val lat: Double, val lon: Double, val altitude: Double?)

/** The numbers to show, at one moment. Null means "not known": the screen shows a dash. */
data class RunSnapshot(
    val kind: RunKind,
    val phase: RunPhase,
    val elapsedMs: Long,
    val movingMs: Long,
    val meters: Double?,
    val speedNow: Double?,
    val avgSpeed: Double?,
    val steps: Long,
    /** Steps a minute. */
    val cadence: Int?,
    val stepLengthMeters: Double?,
    val bpm: Int?,
    val zone: Zone?,
    val zoneMs: Map<Zone, Long>,
    val avgBpm: Int?,
    val maxBpm: Int?,
    /** Beats a minute lower, one minute after finishing. */
    val recovery: Int?,
    val calories: Double?,
    val climbMeters: Double,
    val gps: GpsState,
    /** 0 to 1, or null without a target. */
    val targetDone: Float?,
)
