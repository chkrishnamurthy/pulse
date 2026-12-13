package com.fitbittrack.pulse.ui.run

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.fitbittrack.pulse.ui.components.PulseIcons
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.run.GeoPoint
import com.fitbittrack.pulse.run.GpsState
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunPhase
import com.fitbittrack.pulse.run.RunRowState
import com.fitbittrack.pulse.run.RunSample
import com.fitbittrack.pulse.run.RunSnapshot
import com.fitbittrack.pulse.run.RunSplit
import com.fitbittrack.pulse.run.RunSummary
import com.fitbittrack.pulse.run.Zone
import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.theme.PulseTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive preview sheet where the user picks an informative Canvas mockup layout
 * (static PNG cards or the animated 9:16 Route Replay Reel MP4), theme look, and privacy toggles.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShareRunSheet(
    run: RunEntity,
    summary: RunSummary?,
    bests: List<RunRecord>,
    units: Units,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    var layout by rememberSaveable { mutableStateOf(ShareLayout.FullRecap) }
    var look by rememberSaveable { mutableStateOf(if (defaultDark) ShareLook.Night else ShareLook.Day) }
    var showRoute by rememberSaveable { mutableStateOf(true) }
    var showNote by rememberSaveable { mutableStateOf(true) }
    var playing by remember { mutableStateOf(true) }
    var replayProgress by remember { mutableFloatStateOf(0f) }
    var sharing by remember { mutableStateOf(false) }
    val encodeProgressFlow = remember { MutableStateFlow(0f) }
    val encodeProgress by encodeProgressFlow.collectAsStateWithLifecycle()
    var shareError by remember { mutableStateOf<String?>(null) }

    val hasRoute = summary?.route?.any { it.size >= 2 } == true
    val hasNote = run.note.isNotBlank()
    val options = ShareOptions(layout = layout, look = look, showRoute = showRoute, showNote = showNote)
    val shareData = remember(run, summary, bests, units, options) {
        ShareCardData.from(run, summary, bests, units, options)
    }

    LaunchedEffect(layout, playing) {
        if (!layout.isVideo || !playing) return@LaunchedEffect
        var lastMs = withFrameMillis { it }
        while (true) {
            val nowMs = withFrameMillis { it }
            val dt = (nowMs - lastMs).coerceIn(0L, 100L)
            lastMs = nowMs
            replayProgress = (replayProgress + dt.toFloat() / REPLAY_DURATION_MS) % 1f
        }
    }

    val preview by produceState<ImageBitmap?>(null, shareData, options) {
        if (options.layout.isVideo) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            runPicture(shareData, options).asImageBitmap()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (layout.isVideo) "Share replay reel" else "Share picture",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.fillMaxWidth(),
            )

            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ratio = layout.width.toFloat() / layout.height
                val maxH = 380.dp
                val maxW = minOf(maxWidth, 340.dp)
                val boxW = minOf(maxW, maxH * ratio)
                val boxH = boxW / ratio
                Box(
                    Modifier
                        .size(boxW, boxH)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (layout.isVideo) {
                        Canvas(Modifier.fillMaxSize()) {
                            val sx = size.width / REPLAY_W
                            val sy = size.height / REPLAY_H
                            drawIntoCanvas { c ->
                                val nc = c.nativeCanvas
                                val saved = nc.save()
                                nc.scale(sx, sy)
                                drawRouteReplayFrame(nc, shareData, replayProgress, look)
                                nc.restoreToCount(saved)
                            }
                        }
                    } else {
                        val img = preview
                        if (img != null) {
                            Image(
                                img,
                                contentDescription = "Share picture preview (${layout.label})",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
            }

            if (layout.isVideo) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = { playing = !playing }) {
                        Icon(
                            if (playing) PulseIcons.Pause else PulseIcons.Play,
                            contentDescription = if (playing) "Pause replay" else "Play replay",
                        )
                    }
                    Slider(
                        value = replayProgress,
                        onValueChange = {
                            playing = false
                            replayProgress = it
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        String.format(Locale.US, "%.1fs / %.0fs", replayProgress * (REPLAY_DURATION_MS / 1000f), REPLAY_DURATION_MS / 1000f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ShareLayout.entries.forEach { item ->
                    Choice(item.label, layout == item, {
                        shareError = null
                        layout = item
                        if (item.isVideo) playing = true
                    })
                }
            }

            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ShareLook.entries.forEach { item ->
                    Choice(item.label, look == item, { look = item })
                }
                if (hasRoute) {
                    Choice(if (showRoute) "Route on" else "Route hidden", showRoute, { showRoute = !showRoute })
                }
                if (hasNote && !layout.isVideo) {
                    Choice(if (showNote) "Note on" else "Note hidden", showNote, { showNote = !showNote })
                }
            }

            shareError?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth())
            }

            val buttonLabel = when {
                sharing && layout.isVideo -> "Rendering reel… ${(encodeProgress * 100).roundToInt()}%"
                sharing -> "Preparing…"
                layout.isVideo -> "Share reel (MP4)"
                else -> "Share"
            }

            BigButton(
                text = buttonLabel,
                onClick = {
                    shareError = null
                    sharing = true
                    encodeProgressFlow.value = 0f
                    scope.launch {
                        val result = runCatching {
                            shareRun(context, run, summary, bests, units, options) { p ->
                                encodeProgressFlow.value = p
                            }
                        }
                        sharing = false
                        result.onSuccess { onDismiss() }
                            .onFailure { err -> shareError = err.message ?: "Could not prepare share file" }
                    }
                },
                enabled = !sharing,
            )
        }
    }
}

// ---- Canvas Mockup Previews for Android Studio ----

@Composable
private fun ShareMockupPreviewFrame(data: ShareCardData, options: ShareOptions) {
    val bmp = remember(data, options) { runPicture(data, options).asImageBitmap() }
    PulseTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(12.dp)) {
            Image(
                bmp,
                contentDescription = options.layout.label,
                modifier = Modifier.fillMaxWidth().aspectRatio(options.layout.width.toFloat() / options.layout.height),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

private fun sampleOutdoorRun(): Triple<RunEntity, RunSummary, List<RunRecord>> {
    val run = RunEntity(
        id = "preview-run",
        kind = RunKind.Run,
        state = RunRowState.Saved,
        startMs = 1_765_609_200_000L,
        zone = "UTC",
        date = "2026-12-13",
        config = "",
        title = "Morning riverside tempo",
        note = "Felt smooth through km 4, pushed the final climb.",
        feeling = 2,
        movingMs = 1_694_000L,
        elapsedMs = 1_760_000L,
        meters = 5_420.0,
        steps = 5_840L,
        avgBpm = 154,
        maxBpm = 176,
        recovery = 26,
        calories = 412.0,
        climbMeters = 48.0,
        fast1kMs = 278_000L,
        fast5kMs = 1_450_000L,
    )
    val route = listOf(
        listOf(
            GeoPoint(0L, 37.7740, -122.4200, 12.0),
            GeoPoint(200_000L, 37.7775, -122.4165, 18.0),
            GeoPoint(500_000L, 37.7810, -122.4110, 29.0),
            GeoPoint(850_000L, 37.7835, -122.4060, 44.0),
            GeoPoint(1_200_000L, 37.7800, -122.4040, 31.0),
            GeoPoint(1_500_000L, 37.7765, -122.4120, 22.0),
            GeoPoint(1_694_000L, 37.7745, -122.4190, 14.0),
        ),
    )
    val samples = (0..24).map { i ->
        val t = i * 70_000L
        RunSample(
            movingMs = t,
            meters = i * 225.0,
            climbMeters = (i * 2.0),
            bpm = 132 + (i % 6) * 7 + (if (i > 12) 8 else 0),
        )
    }
    val splits = listOf(
        RunSplit(1, 1000.0, 322_000L, 6.0, 142),
        RunSplit(2, 1000.0, 308_000L, 12.0, 151),
        RunSplit(3, 1000.0, 296_000L, 15.0, 159),
        RunSplit(4, 1000.0, 278_000L, 8.0, 166),
        RunSplit(5, 1000.0, 292_000L, 5.0, 169),
        RunSplit(6, 420.0, 130_000L, 2.0, 164),
    )
    val snapshot = RunSnapshot(
        kind = RunKind.Run,
        phase = RunPhase.Finished,
        elapsedMs = run.elapsedMs,
        movingMs = run.movingMs,
        meters = run.meters,
        speedNow = null,
        avgSpeed = 5_420.0 / 1_694.0,
        steps = run.steps,
        cadence = 172,
        stepLengthMeters = 0.93,
        bpm = null,
        zone = null,
        zoneMs = mapOf(
            Zone.Light to 240_000L,
            Zone.Moderate to 660_000L,
            Zone.Vigorous to 580_000L,
            Zone.Peak to 214_000L,
        ),
        avgBpm = run.avgBpm,
        maxBpm = run.maxBpm,
        recovery = run.recovery,
        calories = run.calories,
        climbMeters = run.climbMeters,
        gps = GpsState.Good,
        targetDone = null,
    )
    val summary = RunSummary(snapshot, run.meters, run.calories, samples, splits, route, run.fast1kMs, run.fast5kMs)
    val bests = listOf(RunRecord("Fastest 1 km", run.id, ms = run.fast1kMs))
    return Triple(run, summary, bests)
}

@Preview(showBackground = true, widthDp = 360, heightDp = 450)
@Composable
private fun ShareMockupFullRecapPreview() {
    val (run, summary, bests) = sampleOutdoorRun()
    val opts = ShareOptions(ShareLayout.FullRecap, ShareLook.Night)
    ShareMockupPreviewFrame(ShareCardData.from(run, summary, bests, Units.Metric, opts), opts)
}

@Preview(showBackground = true, widthDp = 360, heightDp = 450)
@Composable
private fun ShareMockupSplitsPacePreview() {
    val (run, summary, bests) = sampleOutdoorRun()
    val opts = ShareOptions(ShareLayout.SplitsPace, ShareLook.Night)
    ShareMockupPreviewFrame(ShareCardData.from(run, summary, bests, Units.Metric, opts), opts)
}

@Preview(showBackground = true, widthDp = 360, heightDp = 450)
@Composable
private fun ShareMockupRoutePosterTreadmillPreview() {
    val (run, summary, bests) = sampleOutdoorRun()
    val indoor = run.copy(kind = RunKind.Treadmill, title = "Rainy day treadmill intervals", feeling = 3, climbMeters = 18.0)
    val indoorSummary = summary.copy(route = emptyList())
    val opts = ShareOptions(ShareLayout.RoutePoster, ShareLook.Night)
    ShareMockupPreviewFrame(ShareCardData.from(indoor, indoorSummary, bests, Units.Metric, opts), opts)
}

@Preview(showBackground = true, widthDp = 360, heightDp = 360)
@Composable
private fun ShareMockupCompactDayPreview() {
    val (run, summary, bests) = sampleOutdoorRun()
    val opts = ShareOptions(ShareLayout.CompactCard, ShareLook.Day)
    ShareMockupPreviewFrame(ShareCardData.from(run, summary, bests, Units.Metric, opts), opts)
}

@Preview(showBackground = true, widthDp = 270, heightDp = 480)
@Composable
private fun ShareMockupRouteReplayPreview() {
    val (run, summary, bests) = sampleOutdoorRun()
    val opts = ShareOptions(ShareLayout.RouteReplay, ShareLook.Night)
    val data = ShareCardData.from(run, summary, bests, Units.Metric, opts)
    PulseTheme {
        Canvas(Modifier.fillMaxSize()) {
            val sx = size.width / REPLAY_W
            val sy = size.height / REPLAY_H
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                val saved = nc.save()
                nc.scale(sx, sy)
                drawRouteReplayFrame(nc, data, progress = 0.68f, look = ShareLook.Night)
                nc.restoreToCount(saved)
            }
        }
    }
}
