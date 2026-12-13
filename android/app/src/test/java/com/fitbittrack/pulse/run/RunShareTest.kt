package com.fitbittrack.pulse.run

import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.run.ReplayFrameState
import com.fitbittrack.pulse.ui.run.RunRecord
import com.fitbittrack.pulse.ui.run.ShareCardData
import com.fitbittrack.pulse.ui.run.ShareLayout
import com.fitbittrack.pulse.ui.run.ShareLook
import com.fitbittrack.pulse.ui.run.ShareOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class RunShareTest {

    init {
        Locale.setDefault(Locale.US)
    }

    private fun outdoorRun(
        note: String = "Steady tempo along the river",
        feeling: Int = 2,
    ) = RunEntity(
        id = "r1",
        kind = RunKind.Run,
        state = RunRowState.Saved,
        startMs = 1_765_609_200_000L,
        zone = "UTC",
        date = "2026-12-13",
        config = "",
        title = "Morning tempo",
        note = note,
        feeling = feeling,
        movingMs = 1_500_000L,
        elapsedMs = 1_590_000L,
        meters = 5_000.0,
        steps = 5_200L,
        avgBpm = 156,
        maxBpm = 178,
        recovery = 24,
        calories = 385.0,
        climbMeters = 42.0,
        fast1kMs = 275_000L,
        fast5kMs = 1_500_000L,
    )

    private fun summaryFor(run: RunEntity, splitCount: Int = 5, withRoute: Boolean = true): RunSummary {
        val route = if (!withRoute) emptyList() else listOf(
            (0..9).map { i -> GeoPoint(i * 150_000L, 37.77 + i * 0.001, -122.42 + i * 0.001, 10.0 + i * 3.0) },
        )
        val samples = (0..10).map { i ->
            RunSample(movingMs = i * 150_000L, meters = i * 500.0, climbMeters = i * 4.0, bpm = 135 + i * 4)
        }
        val splits = (1..splitCount).map { n ->
            RunSplit(number = n, meters = 1_000.0, ms = 300_000L - (n % 3) * 10_000L, climbMeters = 5.0, avgBpm = 150 + n)
        }
        val snapshot = RunSnapshot(
            kind = run.kind,
            phase = RunPhase.Finished,
            elapsedMs = run.elapsedMs,
            movingMs = run.movingMs,
            meters = run.meters,
            speedNow = null,
            avgSpeed = run.meters?.let { it / (run.movingMs / 1_000.0) },
            steps = run.steps,
            cadence = 208,
            stepLengthMeters = 0.96,
            bpm = null,
            zone = null,
            zoneMs = mapOf(
                Zone.Light to 150_000L,
                Zone.Moderate to 600_000L,
                Zone.Vigorous to 600_000L,
                Zone.Peak to 150_000L,
            ),
            avgBpm = run.avgBpm,
            maxBpm = run.maxBpm,
            recovery = run.recovery,
            calories = run.calories,
            climbMeters = run.climbMeters,
            gps = if (withRoute) GpsState.Good else GpsState.NoSignal,
            targetDone = null,
        )
        return RunSummary(snapshot, run.meters, run.calories, samples, splits, route, run.fast1kMs, run.fast5kMs)
    }

    @Test
    fun `outdoor run populates telemetry, zones, elevation, splits and PR badges`() {
        val run = outdoorRun()
        val summary = summaryFor(run)
        val bests = listOf(RunRecord("Fastest 1 km", run.id, ms = 275_000L))
        val data = ShareCardData.from(run, summary, bests, Units.Metric)

        assertEquals("Morning tempo", data.title)
        assertEquals("RUN", data.kindLabel)
        assertEquals("Good", data.feeling)
        assertEquals("5.00", data.heroValue)
        assertEquals("km", data.heroUnit)
        assertEquals("25:00", data.movingTime)
        assertTrue(data.hasRoute)
        assertTrue(data.elevationProfile.size >= 6)
        assertTrue(data.heartSeries.size >= 2)
        assertTrue(data.speedSeries.size >= 2)
        assertEquals(5, data.splits.size)
        assertEquals(4, data.zones.size)
        assertEquals(100, data.zones.sumOf { it.percent })
        assertTrue(data.badges.first().contains("NEW BEST"))
        assertEquals("Route without street names", data.privacyLine)
        assertEquals(6, data.stats.size)
    }

    @Test
    fun `privacy toggles hide route and note cleanly`() {
        val run = outdoorRun(note = "Private park loop")
        val summary = summaryFor(run)
        val hidden = ShareCardData.from(
            run,
            summary,
            units = Units.Metric,
            options = ShareOptions(ShareLayout.FullRecap, ShareLook.Day, showRoute = false, showNote = false),
        )

        assertFalse(hidden.hasRoute)
        assertTrue(hidden.elevationProfile.isEmpty())
        assertNull(hidden.note)
        assertEquals("Route hidden", hidden.privacyLine)
    }

    @Test
    fun `long runs condense splits to fit 8 rows while keeping final split`() {
        val run = outdoorRun()
        val summary = summaryFor(run, splitCount = 14)
        val data = ShareCardData.from(run, summary, units = Units.Metric)

        assertEquals(14, data.totalSplitsCount)
        assertEquals(8, data.splits.size)
        assertEquals("7–13", data.splits[6].label)
        assertEquals("14", data.splits[7].label)
    }

    @Test
    fun `step-only walk without GPS or heart rate still shapes clean stats`() {
        val walk = RunEntity(
            id = "w1",
            kind = RunKind.Walk,
            state = RunRowState.Saved,
            startMs = 1_765_609_200_000L,
            zone = "UTC",
            date = "2026-12-13",
            config = "",
            title = "Evening stroll",
            movingMs = 900_000L,
            elapsedMs = 900_000L,
            meters = null,
            steps = 1_850L,
        )
        val data = ShareCardData.from(walk, summary = null, units = Units.Imperial)

        assertEquals("1,850", data.heroValue)
        assertEquals("steps", data.heroUnit)
        assertEquals("mi", data.unitLabel)
        assertFalse(data.hasRoute)
        assertTrue(data.zones.isEmpty())
        assertTrue(data.splits.isEmpty())
        assertEquals("Tracked with Pulse", data.privacyLine)
        assertEquals(RunFormat.NONE, data.avgBpmText)
    }

    @Test
    fun `mockup layouts have expected canvas dimensions`() {
        assertEquals(1080 to 1350, ShareLayout.FullRecap.width to ShareLayout.FullRecap.height)
        assertEquals(1080 to 1350, ShareLayout.SplitsPace.width to ShareLayout.SplitsPace.height)
        assertEquals(1080 to 1350, ShareLayout.RoutePoster.width to ShareLayout.RoutePoster.height)
        assertEquals(1080 to 1080, ShareLayout.CompactCard.width to ShareLayout.CompactCard.height)
        assertEquals(1080 to 1920, ShareLayout.RouteReplay.width to ShareLayout.RouteReplay.height)
        assertTrue(ShareLayout.RouteReplay.isVideo)
        assertFalse(ShareLayout.FullRecap.isVideo)
    }

    @Test
    fun `replay frame interpolates odometer, milestones, and celebration smoothly`() {
        val run = outdoorRun()
        val summary = summaryFor(run)
        val bests = listOf(RunRecord("Fastest 1 km", run.id, ms = 275_000L))
        val data = ShareCardData.from(run, summary, bests, Units.Metric)

        assertEquals(5, data.replayMilestones.size)
        assertTrue(data.replayMilestones.any { it.isFastest })

        val start = ReplayFrameState.at(data, 0f)
        assertEquals("0.00", start.heroValue)
        assertEquals("00:00", start.movingTime)
        assertTrue(start.unlockedMilestones.isEmpty())
        assertFalse(start.showCelebration)

        val mid = ReplayFrameState.at(data, 0.44f) // 50% of moveProgress (0.44 / 0.88 = 0.50)
        assertEquals(0.5f, mid.moveProgress, 0.01f)
        assertEquals("2.50", mid.heroValue)
        assertEquals("12:30", mid.movingTime)
        assertEquals(2, mid.unlockedMilestones.size)
        assertFalse(mid.showCelebration)

        val end = ReplayFrameState.at(data, 0.95f) // holds at 100% of moveProgress
        assertEquals(1.0f, end.moveProgress, 0.001f)
        assertEquals("5.00", end.heroValue)
        assertEquals("25:00", end.movingTime)
        assertEquals(5, end.unlockedMilestones.size)
        assertTrue(end.showCelebration)
    }
}
