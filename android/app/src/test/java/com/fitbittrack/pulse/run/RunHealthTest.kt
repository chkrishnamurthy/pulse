package com.fitbittrack.pulse.run

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class RunHealthTest {
    private val run = RunEntity(
        id = "x", kind = RunKind.Walk, state = RunRowState.Saved, startMs = 1_000_000, zone = "Asia/Kolkata", date = "2026-12-13",
        config = "", title = "Walk", elapsedMs = 60_000, meters = 80.0, changedMs = 5,
    )

    @Test fun `route points outside the session or at the same moment are left out`() {
        val route = RunHealth.routeOf(
            run,
            listOf(GeoPoint(2_000, 12.0, 77.0, null), GeoPoint(1_000, 12.0, 77.0, 900.0), GeoPoint(2_000, 12.1, 77.0, null), GeoPoint(60_000, 12.0, 77.0, null), GeoPoint(90_000, 12.0, 77.0, null)),
        )!!
        assertEquals(listOf(1_001_000L, 1_002_000L), route.route.map { it.time.toEpochMilli() })
    }

    @Test fun `a single point is not a route`() {
        assertNull(RunHealth.routeOf(run, listOf(GeoPoint(1_000, 12.0, 77.0, null))))
    }

    @Test fun `ids stay the same so saving again replaces`() {
        val records = RunHealth.records(run, null, distance = true)
        val session = records[0] as ExerciseSessionRecord
        val distance = records[1] as DistanceRecord
        assertEquals("pulse-run-x", session.metadata.clientRecordId)
        assertEquals("pulse-run-x-distance", distance.metadata.clientRecordId)
        assertEquals(5, session.metadata.clientRecordVersion)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, session.exerciseType)
        assertEquals(Instant.ofEpochMilli(1_060_000), session.endTime)
        assertEquals(80.0, distance.distance.inMeters, 0.001)
    }

    @Test fun `no distance, no distance record`() {
        assertEquals(1, RunHealth.records(run.copy(meters = null), null, distance = true).size)
        assertEquals(1, RunHealth.records(run, null, distance = false).size)
    }
}
