package com.fitbittrack.pulse.ui.run

import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.run.LiveRun
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.ui.components.DetailPage
import com.fitbittrack.pulse.ui.components.PulseCard
import com.fitbittrack.pulse.ui.model.Units
import java.time.Instant
import java.time.ZoneId

val FEELINGS = listOf("Easy", "Good", "Hard", "Too hard")

/** What a typed number means; a comma works as well as a point. Null when it is not a sensible number. */
fun typedNumber(text: String, range: ClosedFloatingPointRange<Double>): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in range }

/** After Finish: keep it or throw it away. [healthRow] is the Health Connect switch. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SaveScreen(vm: RunViewModel, live: LiveRun, units: Units, onSaved: (String) -> Unit, onDeleted: () -> Unit, onClose: () -> Unit, healthRow: @Composable () -> Unit) {
    val s = live.snapshot
    val message by vm.message.collectAsStateWithLifecycle()
    val unit = RunFormat.distanceUnit(units)
    val hour = Instant.ofEpochMilli(live.run.startMs).atZone(runCatching { ZoneId.of(live.run.zone) }.getOrDefault(ZoneId.systemDefault())).hour
    var title by rememberSaveable { mutableStateOf(RunFormat.defaultTitle(s.kind, hour)) }
    var note by rememberSaveable { mutableStateOf("") }
    var feeling by rememberSaveable { mutableIntStateOf(0) }
    var machine by rememberSaveable { mutableStateOf("") }
    var weight by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val treadmill = s.kind == RunKind.Treadmill
    val machineNumber = typedNumber(machine, 0.01..200.0)
    val wrong = machine.isNotBlank() && machineNumber == null

    DetailPage("Nice work!", PaddingValues(), onBack = onClose) {
        message?.let { Notice(it) }
        PulseCard {
            HeroNumber(RunFormat.distance(s.meters, units), unit, max = 72f)
            StatRow {
                Stat("Time", RunFormat.time(s.movingMs))
                Stat("Avg pace", RunFormat.pace(s.avgSpeed, units), "/$unit")
                Stat("Steps", s.steps.toString())
            }
            StatRow {
                Stat("Calories", RunFormat.whole(s.calories), "kcal")
                Stat("Avg heart", RunFormat.whole(s.avgBpm), "bpm")
                Stat("Climb", RunFormat.whole(s.climbMeters), "m")
            }
        }

        if (treadmill) {
            PulseCard {
                Text("Check the distance", style = MaterialTheme.typography.titleMedium)
                Text("Pulse guessed ${RunFormat.distance(s.meters, units)} $unit. If the machine shows something else, type it. Pulse learns your step length from it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    machine, { machine = it.take(7) }, label = { Text("Machine shows ($unit)") }, singleLine = true, isError = wrong,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                if (wrong) Text("Type a number such as 3.2", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }

        PulseCard {
            Text("How did it feel?", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FEELINGS.forEachIndexed { i, name -> Choice(name, feeling == i + 1, { feeling = if (feeling == i + 1) 0 else i + 1 }) }
            }
            OutlinedTextField(title, { title = it.take(80) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(note, { note = it.take(500) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
        }

        if (live.config.weightKg == null) {
            PulseCard {
                Text("Your weight, for calories", style = MaterialTheme.typography.titleMedium)
                Text("Used from your next session on. It stays on this phone.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    weight, { weight = it.take(5) }, label = { Text("Kilograms") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        healthRow()

        BigButton("Save", {
            saving = true
            typedNumber(weight, 25.0..300.0)?.let { vm.setWeight(it) }
            val meters = machineNumber?.takeIf { treadmill }?.let { it * RunFormat.unitMeters(units) }
            vm.save(title.ifBlank { RunFormat.defaultTitle(s.kind, hour) }, note, feeling, meters) { onSaved(it.id) }
        }, enabled = !wrong && (!saving || message != null))
        TextButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete this ${RunFormat.label(s.kind).lowercase()}?") },
            text = { Text("This cannot be undone.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.delete(onDeleted) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep") } },
        )
    }
}
