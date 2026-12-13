package com.fitbittrack.pulse.run

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Test builds only: feeds made-up steps and heart rate into the running session, because an emulator has
 * neither. Only adb can send it.
 *
 * adb shell am broadcast -n com.fitbittrack.pulse/.run.FakeSensorsReceiver --el steps 1200 --ei bpm 142
 */
class FakeSensorsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val recorder = RunGraph.recorder(context)
        val steps = intent.getLongExtra("steps", -1)
        val bpm = intent.getIntExtra("bpm", -1)
        if (steps >= 0) recorder.inject { RunEvent.Steps(it, steps) }
        if (bpm > 0) recorder.inject { RunEvent.Heart(it, bpm) }
    }
}
