package com.fitbittrack.pulse.ui.run

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.direct.LiveState
import com.fitbittrack.pulse.run.GpsSource
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunPermissions
import com.fitbittrack.pulse.run.RunScreens
import com.fitbittrack.pulse.run.RunTarget
import com.fitbittrack.pulse.ui.components.DetailPage
import com.fitbittrack.pulse.ui.components.ListRow
import com.fitbittrack.pulse.ui.components.PulseCard
import com.fitbittrack.pulse.ui.components.PulseIcons
import com.fitbittrack.pulse.ui.components.RowGroup
import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.theme.PulseTheme
import kotlinx.coroutines.delay

private fun kindIcon(kind: RunKind) = when (kind) {
    RunKind.Run -> PulseIcons.Activity
    RunKind.Walk -> RunIcons.Walk
    RunKind.Treadmill -> RunIcons.Treadmill
}

@Composable
fun ChooseScreen(vm: RunViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val c = PulseTheme.colors
    DetailPage("Start", androidx.compose.foundation.layout.PaddingValues(0.dp), onBack = onClose) {
        RowGroup(
            listOf(
                { ListRow(kindIcon(RunKind.Run), c.active, "Run", "Outside, with GPS", onClick = { vm.choose(RunKind.Run) }) },
                { ListRow(kindIcon(RunKind.Walk), c.move, "Walk", "Outside, with GPS", onClick = { vm.choose(RunKind.Walk) }) },
                { ListRow(kindIcon(RunKind.Treadmill), c.body, "Treadmill", "Indoors, no GPS", onClick = { vm.choose(RunKind.Treadmill) }) },
            ),
        )
        RowGroup(listOf({ ListRow(PulseIcons.Trends, c.sleep, "Runs and walks", "History and records", onClick = { context.startActivity(RunScreens.page(context, RunScreens.HISTORY)) }) }))
    }
}

/** The permissions this kind of session can use and does not have yet. */
private fun missing(context: android.content.Context, kind: RunKind): List<String> = buildList {
    if (kind != RunKind.Treadmill && !RunPermissions.preciseLocation(context)) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !RunPermissions.steps(context)) add(Manifest.permission.ACTIVITY_RECOGNITION)
    if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadyScreen(vm: RunViewModel, kind: RunKind) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val units by vm.units.collectAsStateWithLifecycle()
    val heart by vm.heart.state.collectAsStateWithLifecycle()
    val heartOn by vm.heartOn.collectAsStateWithLifecycle()
    val bandKnown by vm.bandKnown.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val outdoor = kind != RunKind.Treadmill

    // Asked again on every return: permissions and the location switch can change in the phone's settings.
    var version by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        version++
        onPauseOrDispose {}
    }
    val need = remember(version, kind) { missing(context, kind) }
    val precise = remember(version) { RunPermissions.preciseLocation(context) }
    val anyLocation = remember(version) { RunPermissions.anyLocation(context) }
    val locationOn = remember(version) { RunPermissions.locationOn(context) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked = true; version++ }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        version++
        if (granted.values.all { it }) {
            vm.useHeart()
            if (!bandKnown) vm.searchBand()
        }
    }

    var accuracy by remember { mutableStateOf<Float?>(null) }
    // Warms GPS up, so the first metres of the session are not lost.
    LifecycleStartEffect(outdoor, anyLocation, version) {
        val gps = GpsSource(context)
        if (outdoor && anyLocation) gps.start { if (it.hasAccuracy()) accuracy = it.accuracy }
        onStopOrDispose { gps.stop() }
    }
    LifecycleStartEffect(Unit) {
        vm.heart.watch()
        onStopOrDispose { vm.heart.unwatch() }
    }

    DetailPage(RunFormat.label(kind), androidx.compose.foundation.layout.PaddingValues(0.dp), onBack = vm::toChoose) {
        message?.let { Notice(it) }

        if (need.isNotEmpty()) {
            PulseCard {
                Text(if (outdoor && !precise) "Allow precise location" else "Allow a few things", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (outdoor && !precise) "GPS gives your distance, pace and route. It is used only while a session is being set up or recorded, and the route stays on this phone."
                    else "Steps need your permission, and the notification shows your session while the screen is off.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BigButton("Allow", { ask.launch(need.toTypedArray()) })
                // After "don't allow" twice Android stops showing the question; only the settings page can change it.
                if (asked) TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }) { Text("Open Pulse's settings") }
            }
        }

        if (outdoor) {
            val (title, detail) = when {
                !anyLocation -> "No GPS" to "Without location you get time and steps only."
                !precise -> "Only rough location" to "Distance cannot be measured. Allow precise location above."
                !locationOn -> "Location is switched off" to "Switch it on in the phone's quick settings."
                accuracy == null -> "Finding GPS…" to "Go outside, away from tall walls."
                accuracy!! <= 20f -> "GPS ready" to "Accurate to ${accuracy!!.toInt()} m"
                else -> "GPS is weak" to "Accurate to ${accuracy!!.toInt()} m. Wait a moment."
            }
            StatusCard(PulseIcons.Distance, if (precise && locationOn && (accuracy ?: 99f) <= 20f) PulseTheme.colors.good else PulseTheme.colors.move, title, detail)
        } else {
            StatusCard(RunIcons.Treadmill, PulseTheme.colors.body, "No GPS indoors", "Distance comes from your steps, or the speed you type. You can correct it at the end.")
        }

        val state = heart
        val bluetooth = remember(version) { RunPermissions.bluetooth(context) }
        StatusCard(
            PulseIcons.Heart, if (state is LiveState.Live) PulseTheme.colors.heart else MaterialTheme.colorScheme.onSurfaceVariant,
            title = when (state) {
                is LiveState.Live -> state.bpm?.let { "Heart rate $it" } ?: "Band connected"
                is LiveState.Connecting -> "Connecting to ${state.name}…"
                is LiveState.Searching -> "Looking for your band…"
                else -> "Heart rate off"
            },
            detail = when {
                state is LiveState.Live -> "From your Fitbit Air"
                state is LiveState.Failed && heartOn -> state.message
                else -> "In Google Health, start \"Share heart rate\", then connect."
            },
        )
        if (state !is LiveState.Live) {
            if (!bluetooth || !heartOn || !bandKnown) {
                TextButton(onClick = {
                    val wanted = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                    askBluetooth.launch(wanted)
                }) { Text("Connect heart rate") }
            }
            (state as? LiveState.Searching)?.devices?.forEach { d ->
                TextButton(onClick = { vm.connectBand(d) }) { Text("Use ${d.name}") }
            }
        }

        PulseCard {
            Text("Target", style = MaterialTheme.typography.titleMedium)
            val target = settings.target
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("No target", target is RunTarget.None, { vm.setTarget(RunTarget.None) })
                Choice("Distance", target is RunTarget.Distance, { if (target !is RunTarget.Distance) vm.setTarget(RunTarget.Distance(5 * RunFormat.unitMeters(units))) })
                Choice("Time", target is RunTarget.Time, { if (target !is RunTarget.Time) vm.setTarget(RunTarget.Time(30 * 60_000L)) })
            }
            when (target) {
                is RunTarget.Distance -> {
                    val unit = RunFormat.unitMeters(units)
                    val n = Math.round(target.meters / unit * 2) / 2.0
                    Amount("${if (n % 1.0 == 0.0) n.toInt().toString() else n.toString()} ${RunFormat.distanceUnit(units)}", { vm.setTarget(RunTarget.Distance((n - 0.5).coerceAtLeast(0.5) * unit)) }, { vm.setTarget(RunTarget.Distance((n + 0.5).coerceAtMost(100.0) * unit)) })
                }
                is RunTarget.Time -> {
                    val min = (target.ms / 60_000).toInt()
                    Amount("$min minutes", { vm.setTarget(RunTarget.Time((min - 5).coerceAtLeast(5) * 60_000L)) }, { vm.setTarget(RunTarget.Time((min + 5).coerceAtMost(600) * 60_000L)) })
                }
                RunTarget.None -> Unit
            }
        }

        PulseCard {
            Toggle("Voice every ${if (units == Units.Metric) "kilometre" else "mile"}", settings.voice, vm::setVoice)
            if (outdoor) Toggle("Pause when I stop", settings.autoPause, vm::setAutoPause)
        }

        BigButton("Start", { vm.countdown(kind) })
    }
}

@Composable
fun Notice(text: String) {
    PulseCard(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun StatusCard(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, detail: String) {
    RowGroup(listOf({ ListRow(icon, tint, title, detail) }))
}

@Composable
fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row is the switch: a bigger target, and a screen reader says it once.
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Switch(on, onCheckedChange = null)
    }
}

@Composable
private fun Amount(value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RoundButton(PulseIcons.Minus, "Less", onLess, size = 48.dp)
        Text(value, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        RoundButton(PulseIcons.Plus, "More", onMore, size = 48.dp)
    }
}

@Composable
fun CountdownScreen(vm: RunViewModel, kind: RunKind) {
    val haptic = LocalHapticFeedback.current
    var n by remember { mutableIntStateOf(3) }
    // Leaving the screen stops the countdown: recording may only start while Pulse is visible.
    LifecycleStartEffect(Unit) {
        onStopOrDispose { vm.cancelCountdown() }
    }
    LaunchedEffect(kind) {
        while (n > 0) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            delay(1_000)
            n--
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        vm.begin(kind)
    }
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${RunFormat.label(kind)} starts in", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AnimatedContent(n, transitionSpec = { (scaleIn(tween(350), 1.6f) + fadeIn()) togetherWith (scaleOut(tween(350), 0.5f) + fadeOut()) }, label = "countdown") { v ->
                Text(
                    if (v > 0) "$v" else "GO", style = TextStyle(fontSize = 140.sp, fontWeight = FontWeight.Bold), color = PulseTheme.colors.active,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        }
        BigButton("Start now", { vm.begin(kind) })
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = vm::cancelCountdown) { Text("Cancel") }
    }
}
