package com.fitbittrack.pulse.run

import com.fitbittrack.pulse.training.BackupFile
import com.fitbittrack.pulse.training.Backups
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunCodecTest {

    private val all = listOf(
        RunEvent.Fix(1, 12.9716123, -77.5946, 4.5f, 920.25, 3.1f),
        RunEvent.Fix(2, 1.0E-5, 0.0, 20f),
        RunEvent.Steps(3, 123_456),
        RunEvent.Heart(4, 131),
        RunEvent.Heart(5, null),
        RunEvent.Altitude(6, -2.5),
        RunEvent.Speed(7, 2.7777),
        RunEvent.Speed(8, null),
        RunEvent.Incline(9, 1.5),
        RunEvent.Pause(10),
        RunEvent.Resume(11),
        RunEvent.SensorsLost(12),
        RunEvent.Finish(13),
    )

    @Test fun `every event comes back exactly`() {
        assertEquals(all, RunCodec.decode(RunCodec.encode(all)))
    }

    @Test fun `clock ticks are not kept`() {
        assertEquals("", RunCodec.encode(listOf(RunEvent.Tick(1))))
    }

    @Test fun `a damaged line loses only itself`() {
        val data = "P,1\nF,2,abc,0,5,,\n???\nS,x,1\nR,3\nF,4,1.0"
        assertEquals(listOf(RunEvent.Pause(1), RunEvent.Resume(3)), RunCodec.decode(data))
    }

    @Test fun `the choices of a session come back as they were`() {
        val json = Json { encodeDefaults = true }
        for (target in listOf(RunTarget.None, RunTarget.Distance(5_000.0), RunTarget.Time(1_800_000))) {
            val config = RunConfig(RunKind.Walk, RunMath.MILE, target, false, 188, 55, 71.5, 0.68, 1.1)
            assertEquals(config, json.decodeFromString(RunConfig.serializer(), json.encodeToString(RunConfig.serializer(), config)))
        }
    }

    @Test fun `a treadmill correction changes distance, splits and calories`() {
        val e = RunEngine(RunConfig(RunKind.Treadmill, weightKg = 70.0))
        e.apply(RunEvent.Speed(0, 2.0))
        e.apply(RunEvent.Tick(600_000))
        for (i in 601..1_000) e.apply(RunEvent.Tick(i * 1_000L))
        e.apply(RunEvent.Finish(1_000_000))
        val estimate = RunSummary.of(e)
        val fixed = RunSummary.of(e, 2_200.0)
        assertEquals(2_000.0, estimate.meters!!, 0.001)
        assertEquals(2_200.0, fixed.meters!!, 0.001)
        assertEquals(3, fixed.splits.size)
        assertEquals(2.2, fixed.avgSpeed!!, 0.001)
        assertTrue(fixed.calories!! > estimate.calories!!)
        assertTrue(fixed.calories!! < estimate.calories!! * 1.1)
    }

    @Test fun `an outdoor run is never corrected`() {
        val e = RunEngine(RunConfig(RunKind.Run))
        e.apply(RunEvent.Finish(60_000))
        assertNull(RunSummary.of(e, 1_000.0).meters)
    }

    private val run = RunEntity("r1", RunKind.Run, RunRowState.Saved, 1_000, "UTC", "2026-12-13", "{}", meters = 5_000.0)
    private val json = Json { encodeDefaults = true }

    @Test fun `a backup carries runs and drops loose chunks`() {
        val file = BackupFile(savedAtMs = 5, runs = listOf(run), runChunks = listOf(RunChunkEntity("r1", 0, "P,1\n"), RunChunkEntity("gone", 0, "P,1\n")))
        val back = Backups.read(json.encodeToString(BackupFile.serializer(), file))
        assertEquals(listOf(run), back.runs)
        assertEquals(listOf("r1"), back.runChunks.map { it.runId })
    }

    @Test fun `a backup from before runs still opens`() {
        val old = """{"format":1,"savedAtMs":1,"programs":[{"id":"p","title":"Plan","daysPerWeek":3,"createdAtMs":1}]}"""
        assertTrue(Backups.read(old).runs.isEmpty())
    }
}
