package com.fitbittrack.pulse.run

import android.content.Context
import android.content.Intent
import com.fitbittrack.pulse.MainActivity
import com.fitbittrack.pulse.ui.run.RunActivity

/** How the rest of Pulse, widgets and notifications open the run screens. */
object RunScreens {
    private const val KIND = "pulse.run.kind"
    private const val OPEN = "pulse.run.open"
    const val HISTORY = "history"

    private fun activity(context: Context) = Intent(context, RunActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Run, walk or treadmill? */
    fun choose(context: Context): Intent = activity(context)

    fun ready(context: Context, kind: RunKind): Intent = activity(context).putExtra(KIND, kind.name)

    /** The session being recorded. Without one this is the choice again. */
    fun live(context: Context): Intent = activity(context)

    fun kindOf(intent: Intent?): RunKind? = RunKind.entries.firstOrNull { it.name == intent?.getStringExtra(KIND) }

    /** A page of the main app: a saved session's id, or [HISTORY]. Behind the lock screen, unlike the live screen. */
    fun page(context: Context, what: String): Intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(OPEN, what)

    fun pageOf(intent: Intent?): String? {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return intent.getStringExtra(OPEN)
    }
}
