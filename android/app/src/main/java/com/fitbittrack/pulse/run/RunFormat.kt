package com.fitbittrack.pulse.run

import com.fitbittrack.pulse.ui.model.Units
import java.util.Locale

/** Numbers as runs and walks show them. Unknown is always a dash. */
object RunFormat {
    const val NONE = "–"

    fun unitMeters(units: Units): Double = if (units == Units.Metric) 1_000.0 else RunMath.MILE
    fun distanceUnit(units: Units): String = if (units == Units.Metric) "km" else "mi"
    fun speedUnit(units: Units): String = if (units == Units.Metric) "km/h" else "mph"

    /** "2.31" */
    fun distance(meters: Double?, units: Units): String =
        meters?.let { String.format(Locale.getDefault(), "%.2f", Math.floor(it / unitMeters(units) * 100 + 1e-6) / 100) } ?: NONE

    /** "05:09" or "1:02:03" */
    fun time(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1_000
        return if (s < 3_600) "%02d:%02d".format(Locale.US, s / 60, s % 60)
        else "%d:%02d:%02d".format(Locale.US, s / 3_600, s / 60 % 60, s % 60)
    }

    /** "5'32\"" per kilometre or mile. */
    fun pace(metersPerSecond: Double?, units: Units): String = paceOf(RunMath.paceSeconds(metersPerSecond, unitMeters(units)))

    /** The pace of one split, however long it is. */
    fun splitPace(ms: Long, meters: Double, units: Units): String =
        paceOf(if (meters > 1 && ms > 0) Math.round(ms / 1_000.0 * unitMeters(units) / meters).toInt() else null)

    private fun paceOf(seconds: Int?): String = seconds?.let { "%d'%02d\"".format(Locale.US, it / 60, it % 60) } ?: NONE

    fun speed(metersPerSecond: Double?, units: Units): String =
        metersPerSecond?.let { String.format(Locale.getDefault(), "%.1f", it * 3_600 / unitMeters(units)) } ?: NONE

    fun whole(v: Int?): String = v?.toString() ?: NONE
    fun whole(v: Double?): String = v?.let { Math.round(it).toString() } ?: NONE

    /** "Morning run", "Evening walk". */
    fun defaultTitle(kind: RunKind, hour: Int): String {
        val part = when (hour) {
            in 4..11 -> "Morning"
            in 12..16 -> "Afternoon"
            in 17..20 -> "Evening"
            else -> "Night"
        }
        return "$part ${label(kind).lowercase()}"
    }

    fun label(kind: RunKind): String = when (kind) {
        RunKind.Run -> "Run"
        RunKind.Walk -> "Walk"
        RunKind.Treadmill -> "Treadmill"
    }

    /** What the voice says after each kilometre or mile. */
    fun spokenSplit(number: Int, ms: Long, units: Units): String {
        val unit = if (units == Units.Metric) "kilometre" else "mile"
        return "$number $unit${if (number == 1) "" else "s"}. Last $unit, ${spokenTime(ms)}."
    }

    fun spokenTime(ms: Long): String {
        val s = (ms + 500) / 1_000
        val parts = listOfNotNull(
            (s / 3_600).takeIf { it > 0 }?.let { "$it hour${if (it == 1L) "" else "s"}" },
            (s / 60 % 60).takeIf { it > 0 }?.let { "$it minute${if (it == 1L) "" else "s"}" },
            (s % 60).takeIf { it > 0 }?.let { "$it second${if (it == 1L) "" else "s"}" },
        )
        return parts.joinToString(" ").ifEmpty { "0 seconds" }
    }
}
