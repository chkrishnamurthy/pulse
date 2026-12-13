package com.fitbittrack.pulse.ui.run

import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/*
 * Records and weekly totals, worked out from the saved sessions. Treadmill distances are guesses
 * or typed numbers, so they have records of their own and never beat an outdoor one.
 */

data class RunRecord(val label: String, val runId: String, val meters: Double? = null, val ms: Long? = null)

fun records(runs: List<RunEntity>): List<RunRecord> {
    fun group(list: List<RunEntity>, treadmill: Boolean): List<RunRecord> {
        val suffix = if (treadmill) " on a treadmill" else ""
        val running = list.filter { treadmill || it.kind == RunKind.Run }
        return listOfNotNull(
            list.filter { (it.meters ?: 0.0) >= 100 }.maxByOrNull { it.meters!! }?.let { RunRecord("Longest$suffix", it.id, meters = it.meters) },
            running.filter { it.fast1kMs != null }.minByOrNull { it.fast1kMs!! }?.let { RunRecord("Fastest 1 km$suffix", it.id, ms = it.fast1kMs) },
            running.filter { it.fast5kMs != null }.minByOrNull { it.fast5kMs!! }?.let { RunRecord("Fastest 5 km$suffix", it.id, ms = it.fast5kMs) },
        )
    }
    val (inside, outside) = runs.partition { it.kind == RunKind.Treadmill }
    return group(outside, false) + group(inside, true)
}

/** Records this session holds that beat an older one: a first session is not "a new best". */
fun newBests(run: RunEntity, all: List<RunEntity>): List<RunRecord> {
    val earlier = all.filter { it.id != run.id && it.startMs < run.startMs }
    val before = records(earlier).associateBy { it.label }
    return records(earlier + run).filter { it.runId == run.id && it.label in before }
}

/** Distance in each of the last [count] weeks (Monday first), oldest first. */
fun weekTotals(runs: List<RunEntity>, today: LocalDate, count: Int = 8): List<Pair<LocalDate, Double>> {
    val thisWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val byWeek = runs.groupBy { LocalDate.parse(it.date).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    return (count - 1 downTo 0).map { back ->
        val week = thisWeek.minusWeeks(back.toLong())
        week to byWeek[week].orEmpty().sumOf { it.meters ?: 0.0 }
    }
}
