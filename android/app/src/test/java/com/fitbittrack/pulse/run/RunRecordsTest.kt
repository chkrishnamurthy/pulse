package com.fitbittrack.pulse.run

import com.fitbittrack.pulse.ui.run.newBests
import com.fitbittrack.pulse.ui.run.records
import com.fitbittrack.pulse.ui.run.weekTotals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RunRecordsTest {
    private fun run(id: String, start: Long, meters: Double?, kind: RunKind = RunKind.Run, fast1k: Long? = null, date: String = "2026-12-07") =
        RunEntity(id = id, kind = kind, state = RunRowState.Saved, startMs = start, zone = "UTC", date = date, config = "", meters = meters, fast1kMs = fast1k)

    @Test fun `a treadmill never beats an outdoor record`() {
        val all = listOf(run("out", 1, 3_000.0, fast1k = 300_000), run("in", 2, 9_000.0, RunKind.Treadmill, fast1k = 200_000))
        val best = records(all).associateBy { it.label }
        assertEquals("out", best.getValue("Longest").runId)
        assertEquals("out", best.getValue("Fastest 1 km").runId)
        assertEquals("in", best.getValue("Longest on a treadmill").runId)
    }

    @Test fun `walks count for distance but not for speed`() {
        val all = listOf(run("walk", 1, 8_000.0, RunKind.Walk, fast1k = 100_000), run("run", 2, 3_000.0, fast1k = 300_000))
        val best = records(all).associateBy { it.label }
        assertEquals("walk", best.getValue("Longest").runId)
        assertEquals("run", best.getValue("Fastest 1 km").runId)
    }

    @Test fun `the first session is not a new best`() {
        val first = run("a", 1, 3_000.0, fast1k = 300_000)
        assertTrue(newBests(first, listOf(first)).isEmpty())
        val longer = run("b", 2, 4_000.0, fast1k = 310_000)
        assertEquals(listOf("Longest"), newBests(longer, listOf(first, longer)).map { it.label })
        // Looking at the older one later does not take its news away.
        assertTrue(newBests(first, listOf(first, longer)).isEmpty())
    }

    @Test fun `weeks start on Monday and empty weeks are kept`() {
        val weeks = weekTotals(
            listOf(run("a", 1, 1_000.0, date = "2026-12-07"), run("b", 2, 2_000.0, date = "2026-12-13"), run("c", 3, null, date = "2026-12-13"), run("d", 4, 500.0, date = "2026-11-29")),
            LocalDate.parse("2026-12-13"), 3,
        )
        assertEquals(listOf("2026-11-23", "2026-11-30", "2026-12-07"), weeks.map { it.first.toString() })
        assertEquals(listOf(500.0, 0.0, 3_000.0), weeks.map { it.second })
    }
}
