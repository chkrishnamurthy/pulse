package com.fitbittrack.pulse.ui.run

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import com.fitbittrack.pulse.run.GpsState
import com.fitbittrack.pulse.run.LiveRun
import com.fitbittrack.pulse.run.RunFormat
import com.fitbittrack.pulse.run.RunKind
import com.fitbittrack.pulse.run.RunPhase
import com.fitbittrack.pulse.run.RunTarget
import com.fitbittrack.pulse.ui.components.PulseCard
import com.fitbittrack.pulse.ui.components.PulseIcons
import com.fitbittrack.pulse.ui.model.Units
import com.fitbittrack.pulse.ui.theme.PulseTheme
import kotlinx.coroutines.launch

/** What the screens need to know about the phone right now. */
data class PhoneNow(val locked: Boolean, val preciseLocation: Boolean)

@Composable
fun LiveScreen(vm: RunViewModel, live: LiveRun, units: Units, voice: Boolean, stepGoal: Int?, phone: PhoneNow, onMinimise: () -> Unit, onFinish: () -> Unit) {
    var touchLocked by rememberSaveable { mutableStateOf(false) }
    var onMap by rememberSaveable { mutableStateOf(false) }
    val s = live.snapshot
    val paused = s.phase == RunPhase.Paused || live.interrupted

    Box(Modifier.fillMaxSize()) {
        // While locked a screen reader must not reach the buttons underneath either.
        Box(Modifier.fillMaxSize().then(if (touchLocked) Modifier.clearAndSetSemantics {} else Modifier)) {
        when {
            paused -> PausedScreen(vm, live, units, phone, onMinimise, onFinish)
            else -> Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Header(live, onMinimise)
                Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Warnings(live, phone)
                    Target(live, units)
                    when {
                        onMap -> MapPage(live, units)
                        s.kind == RunKind.Run -> RunNumbers(live, units)
                        s.kind == RunKind.Walk -> WalkNumbers(live, units, stepGoal)
                        else -> TreadmillNumbers(vm, live, units)
                    }
                }
                Row(Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RoundButton(RunIcons.Lock, "Lock the touch screen", { touchLocked = true })
                    // Also while auto-paused: it leads to Resume and Finish.
                    BigButton("Pause", vm::pause, Modifier.weight(1f), fill = MaterialTheme.colorScheme.primary, ink = MaterialTheme.colorScheme.onPrimary)
                    if (s.kind == RunKind.Treadmill) RoundButton(if (voice) RunIcons.Voice else RunIcons.VoiceOff, if (voice) "Turn voice off" else "Turn voice on", { vm.setVoice(!voice) })
                    else RoundButton(if (onMap) RunIcons.Numbers else RunIcons.Map, if (onMap) "Show numbers" else "Show map", { onMap = !onMap })
                }
            }
        }
        }
        if (touchLocked) TouchLock { touchLocked = false }
    }
}

@Composable
private fun Header(live: LiveRun, onMinimise: () -> Unit) {
    val s = live.snapshot
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(PulseIcons.Down, "Hide. Recording goes on", onMinimise, size = 48.dp)
        Text(RunFormat.label(s.kind), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Row(Modifier.size(width = 72.dp, height = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            if (s.phase == RunPhase.Recording) {
                val blink by rememberInfiniteTransition(label = "rec").animateFloat(1f, 0.15f, infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse), label = "rec")
                Box(Modifier.size(10.dp).alpha(blink).clip(CircleShape).background(PulseTheme.colors.heart))
                Text("  REC", style = MaterialTheme.typography.labelLarge, color = PulseTheme.colors.heartLabel)
            } else {
                Text("PAUSED", style = MaterialTheme.typography.labelLarge, color = PulseTheme.colors.moveLabel)
            }
        }
    }
}

@Composable
private fun Warnings(live: LiveRun, phone: PhoneNow) {
    val s = live.snapshot
    if (s.phase == RunPhase.AutoPaused) Text("Paused while you stand still. Start moving to go on.", style = MaterialTheme.typography.titleSmall, color = PulseTheme.colors.moveLabel, textAlign = TextAlign.Center)
    if (s.kind == RunKind.Treadmill || live.finished) return
    val text = when {
        !phone.preciseLocation -> "No precise location: time and steps only."
        s.gps == GpsState.NoSignal && s.elapsedMs > 15_000 -> "No GPS signal: distance is not counting."
        s.gps == GpsState.Weak -> "GPS is weak."
        else -> null
    } ?: return
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PulseTheme.colors.moveLabel, textAlign = TextAlign.Center)
}

@Composable
private fun Target(live: LiveRun, units: Units) {
    val done = live.snapshot.targetDone ?: return
    val text = when (val t = live.config.target) {
        is RunTarget.Distance -> "${RunFormat.distance(t.meters, units)} ${RunFormat.distanceUnit(units)} target"
        is RunTarget.Time -> "${t.ms / 60_000} minute target"
        RunTarget.None -> return
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = PulseTheme.colors.active, trackColor = PulseTheme.colors.track, drawStopIndicator = {})
        Text(if (done >= 1f) "$text reached" else "$text · ${(done * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HeartStat(row: androidx.compose.foundation.layout.RowScope, live: LiveRun) = with(row) {
    val s = live.snapshot
    Stat("Heart", RunFormat.whole(s.bpm), s.zone?.name ?: "bpm", PulseTheme.colors.heartLabel) { ZoneBar(s.zone) }
}

@Composable
private fun RunNumbers(live: LiveRun, units: Units) {
    val s = live.snapshot
    val unit = RunFormat.distanceUnit(units)
    Spacer(Modifier.height(8.dp))
    HeroNumber(RunFormat.distance(s.meters, units), unit)
    StatRow {
        Stat("Time", RunFormat.time(s.movingMs))
        Stat("Pace now", RunFormat.pace(s.speedNow, units), "/$unit")
        Stat("Avg pace", RunFormat.pace(s.avgSpeed, units), "/$unit")
    }
    StatRow {
        Stat("Speed", RunFormat.speed(s.speedNow, units), RunFormat.speedUnit(units))
        Stat("Steps", s.steps.toString())
        HeartStat(this, live)
    }
    live.splits.lastOrNull { it.meters >= live.config.splitMeters - 0.5 }?.let {
        PulseCard {
            Text("Last $unit (no. ${it.number}): ${RunFormat.splitPace(it.ms, it.meters, units)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun WalkNumbers(live: LiveRun, units: Units, stepGoal: Int?) {
    val s = live.snapshot
    val unit = RunFormat.distanceUnit(units)
    Spacer(Modifier.height(8.dp))
    HeroNumber(s.steps.toString(), "steps", PulseTheme.colors.moveLabel)
    StatRow {
        Stat("Distance", RunFormat.distance(s.meters, units), unit)
        Stat("Time", RunFormat.time(s.movingMs))
        Stat("Pace", RunFormat.pace(s.speedNow, units), "/$unit")
    }
    StatRow {
        Stat("Speed", RunFormat.speed(s.speedNow, units), RunFormat.speedUnit(units))
        Stat("Cadence", RunFormat.whole(s.cadence), "steps/min")
        HeartStat(this, live)
    }
    if (stepGoal != null && stepGoal > 0) {
        PulseCard {
            Text("This walk: ${s.steps * 100 / stepGoal}% of your $stepGoal step goal", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { (s.steps.toFloat() / stepGoal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = PulseTheme.colors.move, trackColor = PulseTheme.colors.track, drawStopIndicator = {})
        }
    }
}

@Composable
private fun TreadmillNumbers(vm: RunViewModel, live: LiveRun, units: Units) {
    val s = live.snapshot
    val unit = RunFormat.distanceUnit(units)
    Spacer(Modifier.height(8.dp))
    HeroNumber(RunFormat.time(s.movingMs), "time")
    StatRow {
        Stat("Distance (guess)", RunFormat.distance(s.meters, units), unit)
        Stat("Pace", RunFormat.pace(s.speedNow, units), "/$unit")
        Stat("Steps", s.steps.toString())
    }
    StatRow {
        Stat("Cadence", RunFormat.whole(s.cadence), "steps/min")
        Stat("Calories", RunFormat.whole(s.calories), "kcal")
        HeartStat(this, live)
    }
    val perUnit = RunFormat.unitMeters(units) / 3_600
    val typed = live.typedSpeed
    // Steps of 0.5 km/h (0.3 mph), starting from what the steps suggest.
    val step = if (units == Units.Metric) 0.5 else 0.3
    val shown = (typed ?: s.speedNow ?: (8 / 3.6)) / perUnit
    fun set(v: Double) = vm.setSpeed(Math.round(v / step) * step * perUnit)
    PulseCard {
        Adjust("Speed", if (typed == null) "From your steps" else "${RunFormat.speed(typed, units)} ${RunFormat.speedUnit(units)}", { set((shown - step).coerceAtLeast(step)) }, { set((shown + step).coerceAtMost(30.0)) })
        if (typed != null) Text(
            "Use my steps instead", style = MaterialTheme.typography.labelLarge, color = PulseTheme.colors.bodyLabel,
            modifier = Modifier.clip(CircleShape).semantics { role = Role.Button }.pointerInput(Unit) { detectTapGestures { vm.setSpeed(null) } }.padding(vertical = 12.dp, horizontal = 8.dp),
        )
        Adjust("Incline", "${live.incline.let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }} %", { vm.setIncline(live.incline - 0.5) }, { vm.setIncline(live.incline + 0.5) })
    }
}

@Composable
private fun Adjust(name: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
        RoundButton(PulseIcons.Minus, "$name down", onLess, size = 48.dp)
        RoundButton(PulseIcons.Plus, "$name up", onMore, size = 48.dp)
    }
}

@Composable
private fun MapPage(live: LiveRun, units: Units) {
    val s = live.snapshot
    val unit = RunFormat.distanceUnit(units)
    RunMap(live.route, Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(20.dp)), follow = true)
    StatRow {
        Stat("Distance", RunFormat.distance(s.meters, units), unit)
        Stat("Time", RunFormat.time(s.movingMs))
        Stat("Pace", RunFormat.pace(s.speedNow, units), "/$unit")
    }
}

@Composable
private fun PausedScreen(vm: RunViewModel, live: LiveRun, units: Units, phone: PhoneNow, onMinimise: () -> Unit, onFinish: () -> Unit) {
    val s = live.snapshot
    val unit = RunFormat.distanceUnit(units)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Header(live, onMinimise)
        Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live.interrupted) Notice("Recording stopped because Pulse was closed by the phone. Resume it, or finish with what was saved.")
            if (s.kind != RunKind.Treadmill && live.route.isNotEmpty()) RunMap(live.route, Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(20.dp)), follow = false)
            StatRow {
                Stat("Distance", RunFormat.distance(s.meters, units), unit)
                Stat("Time", RunFormat.time(s.movingMs))
                Stat("Avg pace", RunFormat.pace(s.avgSpeed, units), "/$unit")
            }
            StatRow {
                Stat("Steps", s.steps.toString())
                Stat("Calories", RunFormat.whole(s.calories), "kcal")
                HeartStat(this, live)
            }
        }
        if (phone.locked) Text("To finish, unlock your phone first.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BigButton("Resume", vm::resume)
            BigButton("Finish", onFinish, fill = MaterialTheme.colorScheme.surfaceContainerHigh, ink = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Covers the screen so a pocket or sweat cannot press anything. Held to open again. */
@Composable
private fun TouchLock(onUnlock: () -> Unit) {
    BackHandler { }
    val scope = rememberCoroutineScope()
    val hold = remember { Animatable(0f) }
    var progress by remember { mutableFloatStateOf(0f) }
    Box(
        // Swallows every touch that does not land on the unlock button.
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background.copy(alpha = 0.94f)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    // A screen reader unlocks with a double tap; holding is for fingers.
                    .semantics { role = Role.Button; onClick("Unlock the touch screen") { onUnlock(); true } }
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            val job = scope.launch {
                                hold.animateTo(1f, tween(1_200, easing = LinearEasing)) { progress = value }
                                onUnlock()
                            }
                            tryAwaitRelease()
                            job.cancel()
                            hold.snapTo(0f)
                            progress = 0f
                        })
                    },
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(84.dp), color = PulseTheme.colors.active, trackColor = Color.Transparent)
                Icon(RunIcons.Lock, contentDescription = null, modifier = Modifier.size(32.dp))
            }
            Text("Touch is locked. Hold to unlock.", style = MaterialTheme.typography.titleSmall)
        }
    }
}
