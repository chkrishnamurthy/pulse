package com.fitbittrack.pulse.ui.run

import com.fitbittrack.pulse.run.GeoPoint
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunSample
import com.fitbittrack.pulse.run.RunSplit
import com.fitbittrack.pulse.run.RunSummary
import com.fitbittrack.pulse.run.Zone
import com.fitbittrack.pulse.ui.format.Fmt
import com.fitbittrack.pulse.ui.model.Units
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Canvas mockup layouts for sharing a session picture or reel video. */
enum class ShareLayout(val label: String, val width: Int, val height: Int, val isVideo: Boolean = false) {
    FullRecap("Full recap", 1080, 1350),
    SplitsPace("Pace & splits", 1080, 1350),
    RoutePoster("Route poster", 1080, 1350),
    CompactCard("Compact card", 1080, 1080),
    RouteReplay("Replay reel", 1080, 1920, isVideo = true),
}

/** Visual theme matching Pulse's Night ink and Daylight palettes. */
enum class ShareLook(val label: String) {
    Night("Night"),
    Day("Daylight"),
}

data class ShareOptions(
    val layout: ShareLayout = ShareLayout.FullRecap,
    val look: ShareLook = ShareLook.Night,
    val showRoute: Boolean = true,
    val showNote: Boolean = true,
)

enum class ShareAccent { Neutral, Active, Heart, Move, Body, Sleep, Energy }

data class ShareStat(
    val label: String,
    val value: String,
    val unit: String = "",
    val sub: String? = null,
    val accent: ShareAccent = ShareAccent.Neutral,
)

data class ShareSplitBar(
    val label: String,
    val pace: String,
    val bpm: String?,
    val climb: String?,
    val fraction: Float,
    val isFastest: Boolean,
)

data class ShareZoneBar(
    val zone: Zone,
    val label: String,
    val time: String,
    val share: Float,
    val percent: Int,
    val seconds: Long = 0L,
)

data class ReplayMilestone(
    val number: Int,
    val label: String,
    val pace: String,
    val progressAt: Float,
    val isFastest: Boolean,
)

data class ReplayFrameState(
    val moveProgress: Float,
    val heroValue: String,
    val heroUnit: String,
    val movingTime: String,
    val currentPace: String,
    val currentSpeed: String,
    val currentBpm: String,
    val currentCalories: String,
    val currentSteps: String,
    val currentCadence: String,
    val currentClimb: String,
    val unlockedMilestones: List<ReplayMilestone>,
    val showCelebration: Boolean,
) {
    companion object {
        /**
         * Computes animated telemetry values for one frame (`progress` in `0f..1f`) of the Route Replay Reel.
         * From 0.0 to 0.88 the session plays from start to finish; 0.88 to 1.0 holds on the completed stats.
         */
        fun at(data: ShareCardData, progress: Float): ReplayFrameState {
            val p = progress.coerceIn(0f, 1f)
            val moveP = (p / 0.88f).coerceIn(0f, 1f)

            val heroValue = if (data.totalMeters != null) {
                RunFormat.distance(data.totalMeters * moveP, data.units)
            } else {
                Fmt.count(Math.round(data.totalSteps * moveP))
            }

            val currentMs = Math.round(data.totalMovingMs * moveP).toLong()
            val movingTime = RunFormat.time(currentMs)

            val unitMeters = RunFormat.unitMeters(data.units)
            val speedUserUnits = interpolateSeries(data.speedSeries, moveP)
                ?: data.avgSpeedMps?.let { (it * 3_600.0 / unitMeters).toFloat() }
            val currentSpeed = speedUserUnits
                ?.takeIf { moveP > 0.01f && it >= 0.3f }
                ?.let { String.format(Locale.getDefault(), "%.1f", it) }
                ?: RunFormat.NONE
            val currentPace = if (moveP <= 0.01f) {
                RunFormat.NONE
            } else {
                val mps = speedUserUnits?.let { it * unitMeters / 3_600.0 } ?: data.avgSpeedMps
                RunFormat.pace(mps, data.units)
            }

            val bpmVal = interpolateSeries(data.heartSeries, moveP)?.roundToInt() ?: data.avgBpm
            val currentBpm = if (moveP <= 0.01f && data.heartSeries.isEmpty() && data.avgBpm == null) {
                RunFormat.NONE
            } else {
                bpmVal?.toString() ?: RunFormat.NONE
            }

            val currentCalories = data.totalCalories?.let { Fmt.count((it * moveP).roundToInt()) } ?: RunFormat.NONE
            val currentSteps = Fmt.count(Math.round(data.totalSteps * moveP))
            val currentCadence = data.avgCadence?.takeIf { moveP > 0.01f }?.toString() ?: RunFormat.NONE
            val currentClimb = "${Math.round(data.totalClimbMeters * moveP)}"

            val unlocked = data.replayMilestones.filter { moveP >= it.progressAt }
            return ReplayFrameState(
                moveProgress = moveP,
                heroValue = heroValue,
                heroUnit = data.heroUnit,
                movingTime = movingTime,
                currentPace = currentPace,
                currentSpeed = currentSpeed,
                currentBpm = currentBpm,
                currentCalories = currentCalories,
                currentSteps = currentSteps,
                currentCadence = currentCadence,
                currentClimb = currentClimb,
                unlockedMilestones = unlocked,
                showCelebration = p >= 0.78f && data.badges.isNotEmpty(),
            )
        }

        private fun interpolateSeries(series: List<Pair<Float, Float>>, x: Float): Float? {
            if (series.isEmpty()) return null
            if (series.size == 1 || x <= series.first().first) return series.first().second
            if (x >= series.last().first) return series.last().second
            for (i in 0 until series.lastIndex) {
                val (x1, y1) = series[i]
                val (x2, y2) = series[i + 1]
                if (x in x1..x2) {
                    val span = x2 - x1
                    if (span <= 1e-6f) return y2
                    return y1 + (y2 - y1) * ((x - x1) / span)
                }
            }
            return series.last().second
        }
    }
}

/**
 * Pure-Kotlin view of everything drawn on a share card.
 * Keeps data shaping separate from Android Canvas drawing so it can be unit-tested cleanly.
 */
data class ShareCardData(
    val title: String,
    val kind: RunKind,
    val kindLabel: String,
    val dateLine: String,
    val feeling: String?,
    val badges: List<String>,
    val heroValue: String,
    val heroUnit: String,
    val heroSub: String,
    val movingTime: String,
    val avgPace: String,
    val avgBpmText: String,
    val stats: List<ShareStat>,
    val route: List<List<GeoPoint>>,
    val elevationProfile: List<Float>,
    val heartSeries: List<Pair<Float, Float>>,
    val speedSeries: List<Pair<Float, Float>>,
    val splits: List<ShareSplitBar>,
    val fastestSplitLabel: String?,
    val totalSplitsCount: Int,
    val zones: List<ShareZoneBar>,
    val note: String?,
    val privacyLine: String,
    val unitLabel: String,
    val speedUnit: String = "km/h",
    val units: Units = Units.Metric,
    val totalMeters: Double? = null,
    val totalMovingMs: Long = 0L,
    val totalSteps: Long = 0L,
    val totalCalories: Double? = null,
    val totalClimbMeters: Double = 0.0,
    val avgCadence: Int? = null,
    val avgBpm: Int? = null,
    val maxBpm: Int? = null,
    val avgSpeedMps: Double? = null,
    val fast1kText: String? = null,
    val replayMilestones: List<ReplayMilestone> = emptyList(),
) {
    val hasRoute: Boolean get() = route.sumOf { it.size } >= 2

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
        private val DATE_FMT = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

        fun from(
            run: RunEntity,
            summary: RunSummary? = null,
            bests: List<RunRecord> = emptyList(),
            units: Units = Units.Metric,
            options: ShareOptions = ShareOptions(),
        ): ShareCardData {
            val unitLabel = RunFormat.distanceUnit(units)
            val speedUnit = RunFormat.speedUnit(units)
            val unitMeters = RunFormat.unitMeters(units)

            val meters = summary?.meters ?: run.meters
            val movingMs = (summary?.movingMs ?: run.movingMs).coerceAtLeast(0L)
            val elapsedMs = run.elapsedMs.coerceAtLeast(movingMs)
            val pausedMs = elapsedMs - movingMs
            val steps = summary?.snapshot?.steps ?: run.steps
            val calories = summary?.calories ?: run.calories
            val avgBpm = summary?.snapshot?.avgBpm ?: run.avgBpm
            val maxBpm = summary?.snapshot?.maxBpm ?: run.maxBpm
            val recovery = summary?.snapshot?.recovery ?: run.recovery
            val climbMeters = summary?.snapshot?.climbMeters ?: run.climbMeters
            val fast1kMs = summary?.fast1kMs ?: run.fast1kMs
            val fast5kMs = summary?.fast5kMs ?: run.fast5kMs
            val avgSpeed = meters?.takeIf { movingMs > 0 }?.let { it / (movingMs / 1_000.0) }
            val cadence = summary?.cadence ?: steps.takeIf { it > 0 && movingMs >= 10_000 }?.let { Math.round(it * 60_000.0 / movingMs).toInt() }
            val stepLen = summary?.stepLengthMeters ?: meters?.takeIf { it > 0 && steps > 0 }?.let { it / steps }

            val movingText = RunFormat.time(movingMs)
            val paceValue = RunFormat.pace(avgSpeed, units)
            val avgPace = if (paceValue == RunFormat.NONE) RunFormat.NONE else "$paceValue/$unitLabel"

            val heroValue = if (meters != null) RunFormat.distance(meters, units) else Fmt.count(steps)
            val heroUnit = if (meters != null) unitLabel else "steps"
            val heroSub = listOfNotNull(
                "$movingText moving",
                paceValue.takeIf { it != RunFormat.NONE }?.let { "$it /$unitLabel" },
                if (pausedMs >= 60_000) "${RunFormat.time(pausedMs)} paused" else null,
            ).joinToString(" · ")

            val feeling = FEELINGS.getOrNull(run.feeling - 1)
            val badges = buildBadges(bests, fast1kMs, fast5kMs)

            val stats = listOf(
                ShareStat(
                    label = "TIME",
                    value = movingText,
                    sub = if (pausedMs >= 60_000) "+${RunFormat.time(pausedMs)} paused" else RunFormat.label(run.kind),
                    accent = ShareAccent.Active,
                ),
                ShareStat(
                    label = "AVG PACE",
                    value = paceValue,
                    unit = if (paceValue == RunFormat.NONE) "" else "/$unitLabel",
                    sub = avgSpeed?.let { "${RunFormat.speed(it, units)} $speedUnit" },
                    accent = ShareAccent.Active,
                ),
                ShareStat(
                    label = "STEPS",
                    value = Fmt.count(steps),
                    sub = cadence?.let { "$it spm" },
                    accent = ShareAccent.Move,
                ),
                ShareStat(
                    label = "CALORIES",
                    value = calories?.let { Fmt.count(it.roundToInt()) } ?: RunFormat.NONE,
                    unit = if (calories != null) "kcal" else "",
                    sub = stepLen?.let { String.format(Locale.getDefault(), "%.2f m stride", it) },
                    accent = ShareAccent.Energy,
                ),
                ShareStat(
                    label = "HEART RATE",
                    value = avgBpm?.toString() ?: RunFormat.NONE,
                    unit = if (avgBpm != null) "bpm" else "",
                    sub = listOfNotNull(
                        maxBpm?.let { "Max $it" },
                        recovery?.let { "-$it in 1m" },
                    ).joinToString(" · ").ifEmpty { null },
                    accent = ShareAccent.Heart,
                ),
                ShareStat(
                    label = "CLIMB",
                    value = "${Math.round(climbMeters)}",
                    unit = "m",
                    sub = fast1kMs?.let { "Best 1k ${RunFormat.time(it)}" } ?: feeling,
                    accent = ShareAccent.Body,
                ),
            )

            val rawRoute = summary?.route.orEmpty().filter { it.size >= 2 }
            val visibleRoute = if (options.showRoute && rawRoute.sumOf { it.size } >= 2) rawRoute else emptyList()
            val elevationProfile = if (visibleRoute.isNotEmpty()) extractElevation(visibleRoute) else emptyList()

            val samples = summary?.samples.orEmpty()
            val heartSeries = extractHeartSeries(samples, movingMs)
            val speedSeries = if (meters != null) extractSpeedSeries(samples, movingMs, unitMeters) else emptyList()

            val rawSplits = summary?.splits.orEmpty()
            val splits = buildSplits(rawSplits, units, unitMeters)
            val fastestSplitLabel = rawSplits
                .filter { it.meters >= unitMeters - 0.5 && it.ms > 0 }
                .minByOrNull { it.ms }
                ?.let { "${RunFormat.splitPace(it.ms, it.meters, units)}/$unitLabel" }

            val zones = buildZones(summary?.snapshot?.zoneMs.orEmpty())
            val replayMilestones = buildReplayMilestones(rawSplits, meters, units, unitMeters)
            val cleanNote = if (options.showNote) run.note.trim().takeIf { it.isNotEmpty() } else null
            val privacyLine = when {
                visibleRoute.isNotEmpty() -> "Route without street names"
                rawRoute.isNotEmpty() && !options.showRoute -> "Route hidden"
                else -> "Tracked with Pulse"
            }

            return ShareCardData(
                title = run.title.ifBlank { RunFormat.label(run.kind) },
                kind = run.kind,
                kindLabel = RunFormat.label(run.kind).uppercase(Locale.getDefault()),
                dateLine = formatDateTime(run),
                feeling = feeling,
                badges = badges,
                heroValue = heroValue,
                heroUnit = heroUnit,
                heroSub = heroSub,
                movingTime = movingText,
                avgPace = avgPace,
                avgBpmText = avgBpm?.let { "$it bpm" } ?: RunFormat.NONE,
                stats = stats,
                route = visibleRoute,
                elevationProfile = elevationProfile,
                heartSeries = heartSeries,
                speedSeries = speedSeries,
                splits = splits,
                fastestSplitLabel = fastestSplitLabel,
                totalSplitsCount = rawSplits.size,
                zones = zones,
                note = cleanNote,
                privacyLine = privacyLine,
                unitLabel = unitLabel,
                speedUnit = speedUnit,
                units = units,
                totalMeters = meters,
                totalMovingMs = movingMs,
                totalSteps = steps,
                totalCalories = calories,
                totalClimbMeters = climbMeters,
                avgCadence = cadence,
                avgBpm = avgBpm,
                maxBpm = maxBpm,
                avgSpeedMps = avgSpeed,
                fast1kText = fast1kMs?.let { RunFormat.time(it) },
                replayMilestones = replayMilestones,
            )
        }

        private fun formatDateTime(run: RunEntity): String {
            val datePart = runCatching { LocalDate.parse(run.date).format(DATE_FMT) }.getOrDefault(run.date)
            if (run.startMs <= 0L) return datePart
            val zone = runCatching { ZoneId.of(run.zone) }.getOrDefault(ZoneId.systemDefault())
            val timePart = Instant.ofEpochMilli(run.startMs).atZone(zone).toLocalTime().format(TIME_FMT).lowercase(Locale.getDefault())
            return "$datePart · $timePart"
        }

        private fun buildBadges(bests: List<RunRecord>, fast1kMs: Long?, fast5kMs: Long?): List<String> {
            val out = mutableListOf<String>()
            bests.take(2).forEach { out += "NEW BEST · ${it.label.uppercase(Locale.getDefault())}" }
            if (out.isEmpty() && fast5kMs != null) out += "5K ${RunFormat.time(fast5kMs)}"
            else if (out.isEmpty() && fast1kMs != null) out += "1K ${RunFormat.time(fast1kMs)}"
            return out.take(2)
        }

        private fun extractElevation(route: List<List<GeoPoint>>, maxPoints: Int = 48): List<Float> {
            val heights = route.flatten().mapNotNull { it.altitude?.toFloat() }
            if (heights.size < 6) return emptyList()
            val step = (heights.size.toFloat() / maxPoints).coerceAtLeast(1f)
            val sampled = mutableListOf<Float>()
            var idx = 0f
            while (idx < heights.size && sampled.size < maxPoints) {
                val from = idx.toInt()
                val to = ((idx + step).toInt()).coerceIn(from + 1, heights.size)
                sampled += heights.subList(from, to).average().toFloat()
                idx += step
            }
            return sampled
        }

        private fun extractHeartSeries(samples: List<RunSample>, movingMs: Long, maxPoints: Int = 56): List<Pair<Float, Float>> {
            if (movingMs <= 0) return emptyList()
            val raw = samples.mapNotNull { s -> s.bpm?.let { s.movingMs.toFloat() / movingMs to it.toFloat() } }
            return downsample(raw, maxPoints)
        }

        private fun extractSpeedSeries(
            samples: List<RunSample>,
            movingMs: Long,
            unitMeters: Double,
            maxPoints: Int = 56,
        ): List<Pair<Float, Float>> {
            if (movingMs <= 0 || samples.size < 3) return emptyList()
            val raw = mutableListOf<Pair<Float, Float>>()
            var from = samples.first()
            for (s in samples) {
                val dt = s.movingMs - from.movingMs
                if (dt >= 20_000) {
                    val speed = ((s.meters - from.meters).coerceAtLeast(0.0) / (dt / 1_000.0)) * 3_600.0 / unitMeters
                    val x = ((from.movingMs + dt / 2.0) / movingMs).toFloat().coerceIn(0f, 1f)
                    raw += x to speed.toFloat()
                    from = s
                }
            }
            return downsample(raw, maxPoints)
        }

        private fun downsample(points: List<Pair<Float, Float>>, maxPoints: Int): List<Pair<Float, Float>> {
            if (points.size <= maxPoints) return points
            val step = points.size.toFloat() / maxPoints
            val out = ArrayList<Pair<Float, Float>>(maxPoints)
            var idx = 0f
            while (idx < points.size && out.size < maxPoints - 1) {
                out += points[idx.toInt()]
                idx += step
            }
            out += points.last()
            return out
        }

        private fun buildSplits(splits: List<RunSplit>, units: Units, unitMeters: Double): List<ShareSplitBar> {
            if (splits.isEmpty()) return emptyList()
            val validSpeeds = splits.filter { it.ms > 0 && it.meters > 1 }.map { it.meters / it.ms }
            val quickest = validSpeeds.maxOrNull() ?: 0.0
            val fastestFullNumber = splits
                .filter { it.meters >= unitMeters - 0.5 && it.ms > 0 }
                .minByOrNull { it.ms }
                ?.number

            fun toBar(split: RunSplit): ShareSplitBar {
                val full = split.meters >= unitMeters - 0.5
                val label = if (full) "${split.number}" else RunFormat.distance(split.meters, units)
                val pace = RunFormat.splitPace(split.ms, split.meters, units)
                val share = if (quickest > 0 && split.ms > 0) (split.meters / split.ms / quickest).toFloat().coerceIn(0.12f, 1f) else 0.12f
                return ShareSplitBar(
                    label = label,
                    pace = pace,
                    bpm = split.avgBpm?.toString(),
                    climb = "${Math.round(split.climbMeters)}m",
                    fraction = share,
                    isFastest = split.number == fastestFullNumber,
                )
            }

            if (splits.size <= 8) return splits.map(::toBar)

            // Keep first 6 splits, an averaged summary row for middle splits, and the final split (8 rows max).
            val head = splits.take(6).map(::toBar)
            val middle = splits.subList(6, splits.lastIndex)
            val midMeters = middle.sumOf { it.meters }
            val midMs = middle.sumOf { it.ms }
            val midBpm = middle.mapNotNull { it.avgBpm }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
            val midClimb = middle.sumOf { it.climbMeters }
            val midShare = if (quickest > 0 && midMs > 0) (midMeters / midMs / quickest).toFloat().coerceIn(0.12f, 1f) else 0.12f
            val summaryRow = ShareSplitBar(
                label = "${middle.first().number}–${middle.last().number}",
                pace = RunFormat.splitPace(midMs, midMeters, units),
                bpm = midBpm?.toString(),
                climb = "${Math.round(midClimb)}m",
                fraction = midShare,
                isFastest = middle.any { it.number == fastestFullNumber },
            )
            return head + summaryRow + toBar(splits.last())
        }

        private fun buildReplayMilestones(
            splits: List<RunSplit>,
            totalMeters: Double?,
            units: Units,
            unitMeters: Double,
        ): List<ReplayMilestone> {
            val total = totalMeters?.takeIf { it > 0.0 } ?: return emptyList()
            val fullSplits = splits.filter { it.meters >= unitMeters - 0.5 && it.ms > 0 }
            if (fullSplits.isEmpty()) return emptyList()
            val fastestNumber = fullSplits.minByOrNull { it.ms }?.number
            var cum = 0.0
            return splits.mapNotNull { sp ->
                cum += sp.meters
                if (sp.meters < unitMeters - 0.5 || sp.ms <= 0) return@mapNotNull null
                ReplayMilestone(
                    number = sp.number,
                    label = "${sp.number}${RunFormat.distanceUnit(units)}",
                    pace = RunFormat.splitPace(sp.ms, sp.meters, units),
                    progressAt = (cum / total).toFloat().coerceIn(0.02f, 0.99f),
                    isFastest = sp.number == fastestNumber,
                )
            }
        }

        private fun buildZones(zoneMs: Map<Zone, Long>): List<ShareZoneBar> {
            val total = zoneMs.values.sum()
            if (total <= 0L) return emptyList()
            return Zone.entries.map { z ->
                val ms = (zoneMs[z] ?: 0L).coerceAtLeast(0L)
                val share = (ms.toFloat() / total).coerceIn(0f, 1f)
                ShareZoneBar(
                    zone = z,
                    label = z.name,
                    time = RunFormat.time(ms),
                    share = share,
                    percent = (share * 100f).roundToInt(),
                    seconds = ms / 1_000L,
                )
            }
        }
    }
}
