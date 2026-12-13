package com.fitbittrack.pulse.ui.run

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.run.RunEntity
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunScreens
import com.fitbittrack.pulse.run.RunSummary
import com.fitbittrack.pulse.run.Zone
import com.fitbittrack.pulse.ui.components.BarChart
import com.fitbittrack.pulse.ui.components.CardShape
import com.fitbittrack.pulse.ui.components.DetailPage
import com.fitbittrack.pulse.ui.components.IconBadge
import com.fitbittrack.pulse.ui.components.LineChart
import com.fitbittrack.pulse.ui.components.ListRow
import com.fitbittrack.pulse.ui.components.PulseCard
import com.fitbittrack.pulse.ui.components.PulseIcons
import com.fitbittrack.pulse.ui.components.RowGroup
import com.fitbittrack.pulse.ui.components.SectionTitle
import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.theme.PulseTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private fun iconOf(kind: RunKind): ImageVector = when (kind) {
    RunKind.Run -> PulseIcons.Activity
    RunKind.Walk -> RunIcons.Walk
    RunKind.Treadmill -> RunIcons.Treadmill
}

@Composable
private fun tintOf(kind: RunKind): Color = when (kind) {
    RunKind.Run -> PulseTheme.colors.activeLabel
    RunKind.Walk -> PulseTheme.colors.moveLabel
    RunKind.Treadmill -> PulseTheme.colors.bodyLabel
}

private val SHORT_DAY = DateTimeFormatter.ofPattern("EEE d MMM")
private fun shortDay(date: String): String = LocalDate.parse(date).format(SHORT_DAY)

private fun line(run: RunEntity, units: Units): String = listOfNotNull(
    shortDay(run.date),
    run.meters?.let { "${RunFormat.distance(it, units)} ${RunFormat.distanceUnit(units)}" },
    RunFormat.time(run.movingMs),
).joinToString(" · ")

private fun recordValue(r: RunRecord, units: Units): String =
    r.meters?.let { "${RunFormat.distance(it, units)} ${RunFormat.distanceUnit(units)}" } ?: r.ms?.let(RunFormat::time) ?: RunFormat.NONE

/** The card on Today and Train that starts a session, or leads back to the one that is running. */
@Composable
fun RunStartCard(open: RunEntity?, last: RunEntity?, units: Units) {
    val context = LocalContext.current
    val action = if (open == null) "Start" else "Go on"
    Row(
        Modifier.fillMaxWidth().clip(CardShape).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClickLabel = "Open runs and walks") { context.startActivity(if (open == null) RunScreens.choose(context) else RunScreens.live(context)) }
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(iconOf(open?.kind ?: RunKind.Run), PulseTheme.colors.activeLabel)
        Column(Modifier.weight(1f)) {
            Text(if (open == null) "Run or walk" else "${RunFormat.label(open.kind)} in progress", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (open != null) "Tap to see it" else last?.let { "Last: ${line(it, units)}" } ?: "Track distance, pace and route",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = { context.startActivity(if (open == null) RunScreens.choose(context) else RunScreens.live(context)) }) { Text(action) }
    }
}

/** The strip above the tabs while a session is open. */
@Composable
fun RunBar(open: RunEntity) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(role = Role.Button) { context.startActivity(RunScreens.live(context)) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        androidx.compose.material3.Icon(iconOf(open.kind), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        Text("${RunFormat.label(open.kind)} in progress", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.weight(1f))
        Text("Open", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RunHistoryScreen(vm: RunPagesViewModel, units: Units, contentPadding: PaddingValues, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val saved by vm.saved.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf<String?>(null) }

    DetailPage("Runs and walks", contentPadding, onBack) {
        val all = saved ?: return@DetailPage
        BigButton("Start", { context.startActivity(RunScreens.choose(context)) })
        if (all.isEmpty()) {
            Text("Nothing saved yet. Your runs and walks will show here.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("All", filter == null, { filter = null })
                RunKind.entries.forEach { k -> Choice(RunFormat.label(k), filter == k.name, { filter = k.name }) }
            }
            val shown = if (filter == null) all else all.filter { it.kind.name == filter }

            val weeks = weekTotals(shown, LocalDate.now())
            PulseCard {
                Text("Distance each week", style = MaterialTheme.typography.titleMedium)
                val unit = RunFormat.unitMeters(units)
                BarChart(
                    values = weeks.map { (it.second / unit).toFloat() },
                    labels = weeks.map { it.first.dayOfMonth.toString() },
                    color = PulseTheme.colors.active, mutedColor = PulseTheme.colors.track,
                    description = "Distance in each of the last ${weeks.size} weeks. This week ${RunFormat.distance(weeks.last().second, units)} ${RunFormat.distanceUnit(units)}.",
                )
                Text("This week: ${RunFormat.distance(weeks.last().second, units)} ${RunFormat.distanceUnit(units)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            val best = records(shown)
            if (best.isNotEmpty()) {
                SectionTitle("Records")
                RowGroup(best.map { r -> { ListRow(PulseIcons.Trends, PulseTheme.colors.moveLabel, r.label, recordValue(r, units), onClick = { onOpen(r.runId) }) } })
            }

            SectionTitle(if (shown.isEmpty()) "None of this kind yet" else "All sessions")
            if (shown.isNotEmpty()) RowGroup(shown.map { run -> { ListRow(iconOf(run.kind), tintOf(run.kind), run.title, line(run, units), onClick = { onOpen(run.id) }) } })
        }

        PulseCard {
            Toggle("Voice every ${if (units == Units.Metric) "kilometre" else "mile"}", settings.voice, vm::setVoice)
            Toggle("Pause when I stop", settings.autoPause, vm::setAutoPause)
        }
        HealthSwitch()
    }
}

/**
 * One saved session. [seenByBand]: the band noticed the same outing by itself; it is shown once, here.
 * [healthLine] is what Health Connect has.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RunSummaryScreen(
    vm: RunPagesViewModel, id: String, units: Units, contentPadding: PaddingValues, onBack: () -> Unit,
    seenByBand: (RunEntity) -> Boolean,
) {
    val flow = remember(id) { vm.run(id) }
    val run by flow.collectAsStateWithLifecycle(null)
    val saved by vm.saved.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }

    val row = run
    // Read again only when the distance changes: a new name does not need the whole recording.
    val summary by produceState<RunSummary?>(null, row?.id, row?.treadmillMeters, row?.lastT) {
        value = row?.let { vm.summary(it) }
    }

    DetailPage(row?.title ?: "Session", contentPadding, onBack) {
        if (row == null) return@DetailPage
        val unit = RunFormat.distanceUnit(units)
        val speed = row.meters?.takeIf { row.movingMs > 0 }?.let { it / (row.movingMs / 1_000.0) }
        Text(
            listOfNotNull(shortDay(row.date), RunFormat.label(row.kind), FEELINGS.getOrNull(row.feeling - 1)).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val bests = newBests(row, saved.orEmpty())
        if (bests.isNotEmpty()) {
            PulseCard {
                Text("New best!", style = MaterialTheme.typography.titleMedium, color = PulseTheme.colors.moveLabel)
                bests.forEach { Text("${it.label}: ${recordValue(it, units)}", style = MaterialTheme.typography.bodyLarge) }
            }
        }

        val s = summary
        val route = s?.route.orEmpty()
        if (route.any { it.size > 1 }) RunMap(route, Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(20.dp)))

        PulseCard {
            HeroNumber(RunFormat.distance(row.meters, units), unit, max = 72f)
            if (row.kind == RunKind.Treadmill) {
                Text(if (row.treadmillMeters != null) "Distance typed from the machine" else "Distance guessed from your steps", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatRow {
                Stat("Time", RunFormat.time(row.movingMs))
                Stat("Avg pace", RunFormat.pace(speed, units), "/$unit")
                Stat("Steps", row.steps.toString())
            }
            StatRow {
                Stat("Calories", RunFormat.whole(row.calories), "kcal")
                Stat("Avg heart", RunFormat.whole(row.avgBpm), "bpm")
                Stat("Top heart", RunFormat.whole(row.maxBpm), "bpm")
            }
            StatRow {
                Stat("Cadence", RunFormat.whole(s?.cadence), "steps/min")
                Stat("Climb", RunFormat.whole(row.climbMeters), "m")
                Stat("Heart drop", RunFormat.whole(row.recovery), "in 1 min")
            }
            if (row.elapsedMs - row.movingMs >= 60_000) Text("Paused for ${RunFormat.time(row.elapsedMs - row.movingMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (row.note.isNotBlank()) PulseCard { Text(row.note, style = MaterialTheme.typography.bodyLarge) }
        if (seenByBand(row)) Text("Your band noticed this one too. Pulse counts it once, from this session.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (s != null) {
            Charts(s, units)
            Splits(s, units)
            Zones(s)
        }

        BigButton("Share picture", { sharing = true }, enabled = s != null)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = { editing = true }) { Text("Edit") }
            TextButton(onClick = { deleting = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }

    if (sharing && row != null && summary != null) {
        ShareRunSheet(
            run = row,
            summary = summary,
            bests = newBests(row, saved.orEmpty()),
            units = units,
            onDismiss = { sharing = false },
        )
    }

    if (editing && row != null) EditDialog(row, units, onDismiss = { editing = false }) { title, note, feeling, meters ->
        editing = false
        vm.edit(row.id, title, note, feeling, meters)
    }
    if (deleting && row != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this ${RunFormat.label(row.kind).lowercase()}?") },
            text = { Text("This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    // Guarded: a second tap must not close a second page.
                    if (!deleted) {
                        deleted = true
                        vm.delete(row.id)
                        onBack()
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Charts(s: RunSummary, units: Units) {
    val total = s.movingMs.toFloat()
    if (total <= 0 || s.samples.size < 3) return
    val unit = RunFormat.unitMeters(units)
    val ends = listOf(0f to "0:00", 1f to RunFormat.time(s.movingMs))

    // Speed over half-minute steps: single seconds jump too much to read.
    val speeds = remember(s, units) {
        val out = mutableListOf<Pair<Float, Float?>>()
        var from = s.samples.first()
        for (sample in s.samples) {
            val dt = sample.movingMs - from.movingMs
            if (dt >= 30_000) {
                val v = (sample.meters - from.meters) / (dt / 1_000.0) * 3_600 / unit
                out += (from.movingMs + dt / 2) / total to v.toFloat()
                from = sample
            }
        }
        out
    }
    if (speeds.size >= 2 && s.meters != null) {
        PulseCard {
            Text("Speed (${RunFormat.speedUnit(units)})", style = MaterialTheme.typography.titleMedium)
            LineChart(speeds, PulseTheme.colors.active, "Speed during the session", xLabels = ends, yMin = 0f, yLabel = { "%.0f".format(it) })
        }
    }

    val hearts = s.samples.map { it.movingMs / total to it.bpm?.toFloat() }
    if (hearts.count { it.second != null } >= 2) {
        PulseCard {
            Text("Heart rate (bpm)", style = MaterialTheme.typography.titleMedium)
            LineChart(hearts, PulseTheme.colors.heart, "Heart rate during the session", xLabels = ends)
        }
    }

    val heights = s.route.flatten().mapNotNull { p -> p.altitude?.let { p.t to it.toFloat() } }
    if (heights.size >= 10) {
        val first = heights.first().first
        val span = (heights.last().first - first).coerceAtLeast(1).toFloat()
        // GPS height wobbles: show the average of small groups.
        val points = heights.chunked((heights.size / 80).coerceAtLeast(5)).map { g -> (g[g.size / 2].first - first) / span to g.map { it.second }.average().toFloat() }
        PulseCard {
            Text("Height (m)", style = MaterialTheme.typography.titleMedium)
            LineChart(points, PulseTheme.colors.body, "Height along the route")
        }
    }
}

@Composable
private fun Splits(s: RunSummary, units: Units) {
    if (s.splits.isEmpty()) return
    val unit = RunFormat.distanceUnit(units)
    val hasHeart = s.splits.any { it.avgBpm != null }
    PulseCard {
        Text("Each $unit", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth()) {
            Cell(unit, 1f, head = true)
            Cell("Pace", 1.3f, head = true)
            if (hasHeart) Cell("Heart", 1f, head = true)
            Cell("Climb", 1f, head = true)
        }
        val quickest = s.splits.filter { it.ms > 0 }.maxOfOrNull { it.meters / it.ms } ?: 0.0
        s.splits.forEach { split ->
            Column {
                Row(Modifier.fillMaxWidth()) {
                    // The last one is usually shorter than a full kilometre or mile.
                    val full = split.meters >= RunFormat.unitMeters(units) - 0.5
                    Cell(if (full) split.number.toString() else RunFormat.distance(split.meters, units), 1f)
                    Cell(RunFormat.splitPace(split.ms, split.meters, units), 1.3f)
                    if (hasHeart) Cell(RunFormat.whole(split.avgBpm), 1f)
                    Cell("${Math.round(split.climbMeters)} m", 1f)
                }
                // Longer bar, faster split.
                val share = if (quickest > 0 && split.ms > 0) (split.meters / split.ms / quickest).toFloat() else 0f
                LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = PulseTheme.colors.active, trackColor = PulseTheme.colors.track, drawStopIndicator = {})
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Cell(text: String, weight: Float, head: Boolean = false) {
    Text(
        text, maxLines = 1, modifier = Modifier.weight(weight),
        style = if (head) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyLarge,
        color = if (head) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun Zones(s: RunSummary) {
    val times = s.snapshot.zoneMs
    val top = times.values.maxOrNull()?.takeIf { it > 0 } ?: return
    PulseCard {
        Text("Time in each heart zone", style = MaterialTheme.typography.titleMedium)
        Zone.entries.forEach { z ->
            val ms = times[z] ?: 0
            Column {
                Row(Modifier.fillMaxWidth()) {
                    Text(z.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(RunFormat.time(ms), style = MaterialTheme.typography.bodyMedium)
                }
                LinearProgressIndicator(progress = { ms.toFloat() / top }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = zoneColor(z), trackColor = PulseTheme.colors.track, drawStopIndicator = {})
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDialog(run: RunEntity, units: Units, onDismiss: () -> Unit, onSave: (String, String, Int, Double?) -> Unit) {
    var title by rememberSaveable { mutableStateOf(run.title) }
    var note by rememberSaveable { mutableStateOf(run.note) }
    var feeling by rememberSaveable { mutableIntStateOf(run.feeling) }
    var machine by rememberSaveable { mutableStateOf("") }
    val number = typedNumber(machine, 0.01..200.0)
    val wrong = machine.isNotBlank() && number == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit") },
        text = {
            androidx.compose.foundation.layout.Column(Modifier.verticalScrollable(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(80) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(note, { note = it.take(500) }, label = { Text("Note") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FEELINGS.forEachIndexed { i, name -> Choice(name, feeling == i + 1, { feeling = if (feeling == i + 1) 0 else i + 1 }) }
                }
                if (run.kind == RunKind.Treadmill) {
                    OutlinedTextField(
                        machine, { machine = it.take(7) }, label = { Text("Machine showed (${RunFormat.distanceUnit(units)})") },
                        placeholder = { Text(RunFormat.distance(run.meters, units)) }, singleLine = true, isError = wrong,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !wrong, onClick = {
                onSave(title.ifBlank { run.title }, note, feeling, number?.let { it * RunFormat.unitMeters(units) } ?: run.treadmillMeters)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Modifier.verticalScrollable(): Modifier = this.verticalScroll(androidx.compose.foundation.rememberScrollState())
