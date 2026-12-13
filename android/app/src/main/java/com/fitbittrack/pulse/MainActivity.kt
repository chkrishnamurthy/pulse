package com.fitbittrack.pulse

import com.fitbittrack.pulse.ui.theme.MatchSystemBars
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitbittrack.pulse.run.RunScreens
import com.fitbittrack.pulse.ui.navigation.PulseApp
import com.fitbittrack.pulse.ui.theme.PulseTheme
import com.fitbittrack.pulse.ui.widget.art.WidgetOpen
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    /** The page a home-screen widget asked for, until it has been opened. */
    private val widgetOpen = MutableStateFlow<WidgetOpen?>(null)

    /** The saved run, or the history, that the run screens asked for, until it has been opened. */
    private val runOpen = MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        WidgetOpen.from(intent)?.let { widgetOpen.value = it }
        RunScreens.pageOf(intent)?.let { runOpen.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            widgetOpen.value = WidgetOpen.from(intent)
            runOpen.value = RunScreens.pageOf(intent)
        }
        enableEdgeToEdge()
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            MatchSystemBars(state.themeMode)
            PulseTheme(mode = state.themeMode) {
                val open by widgetOpen.collectAsStateWithLifecycle()
                val run by runOpen.collectAsStateWithLifecycle()
                PulseApp(
                    state = state, viewModel = viewModel, widgetOpen = open, onWidgetOpened = { widgetOpen.value = null },
                    runOpen = run, onRunOpened = { runOpen.value = null },
                )
            }
        }
    }
}
