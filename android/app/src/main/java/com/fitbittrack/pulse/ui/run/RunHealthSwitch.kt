package com.fitbittrack.pulse.ui.run

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.run.RunGraph
import com.fitbittrack.pulse.run.RunHealth
import com.fitbittrack.pulse.ui.components.PulseCard
import kotlinx.coroutines.launch

/**
 * The "Save to Health Connect" switch. On means both wanted and allowed: if the access was taken back
 * (in Health Connect, or by signing out), it shows as off and switching it on asks again.
 */
@Composable
fun HealthSwitch() {
    val context = LocalContext.current
    val health = remember { RunGraph.health(context) }
    if (!health.available()) return
    val prefs = remember { RunGraph.prefs(context) }
    val scope = rememberCoroutineScope()
    val settings by remember { prefs.settings }.collectAsStateWithLifecycle(null)
    var version by remember { mutableIntStateOf(0) }
    var refused by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        version++
        onPauseOrDispose {}
    }
    val allowed by produceState(false, version) { value = health.canWrite() }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        refused = RunHealth.WRITE !in granted
        version++
        scope.launch { prefs.setHealthConnect(!refused) }
    }
    PulseCard {
        Toggle("Save to Health Connect", settings?.healthConnect == true && allowed, { on ->
            refused = false
            when {
                !on -> scope.launch { prefs.setHealthConnect(false) }
                // Also asks for the route and distance when only the session was allowed before.
                else -> ask.launch(RunHealth.PERMISSIONS)
            }
        })
        Text(
            if (refused) "Not allowed. You can allow it in Health Connect, under app permissions for Pulse."
            else "Adds saved runs and walks, with distance and route, for other health apps to read.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
