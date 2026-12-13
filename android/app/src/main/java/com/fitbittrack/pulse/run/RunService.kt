package com.fitbittrack.pulse.run

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fitbittrack.pulse.R
import com.fitbittrack.pulse.reminders.notificationsAllowed
import com.fitbittrack.pulse.ui.model.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the recorder alive with the screen off, and shows the session in the notification. It holds nothing
 * itself. It is only ever started from a visible screen: Android does not allow a location service to start
 * from the background, so a session Android stopped is picked up when the user opens Pulse again.
 */
class RunService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false
    private var units = Units.Metric
    /** The notification as it reads now. Starting again must not swap it for the blank first one. */
    private var shown: Notification? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this)
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val recorder = RunGraph.recorder(this)
        when (intent?.action) {
            PAUSE -> recorder.pause()
            RESUME -> recorder.resume()
        }
        if (!watching) {
            watching = true
            watch(recorder)
        }
        return START_NOT_STICKY
    }

    private fun goForeground(): Boolean {
        val first = shown
            ?: RunGraph.recorder(this).live.value?.let { build(text(it)) }
            ?: NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Recording")
                .setOngoing(true).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).build()
        // Each kind of service needs its own permission; asking for one that is missing would crash.
        var types = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && RunPermissions.anyLocation(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && RunPermissions.bluetooth(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        return try {
            ServiceCompat.startForeground(this, ID, first, types)
            true
        } catch (_: Exception) {
            // Android refused (for example started from the background). The recorder still counts while Pulse is open.
            false
        }
    }

    private fun watch(recorder: RunRecorder) {
        scope.launch {
            units = RunGraph.units(this@RunService)
            combine(recorder.busy, recorder.live.map { it?.let(::text) }.distinctUntilChanged()) { busy, text -> busy to text }.collect { (busy, text) ->
                if (!busy) {
                    ServiceCompat.stopForeground(this@RunService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else if (text != null) {
                    val n = build(text).also { shown = it }
                    if (notificationsAllowed(this@RunService)) post(n)
                }
            }
        }
    }

    private data class Text(val title: String, val line: String, val paused: Boolean, val finished: Boolean)

    private fun text(live: LiveRun): Text {
        val s = live.snapshot
        val kind = RunFormat.label(s.kind)
        val title = when {
            live.finished -> "$kind finished"
            s.phase == RunPhase.Recording -> kind
            else -> "$kind paused"
        } + (s.meters?.let { " · ${RunFormat.distance(it, units)} ${RunFormat.distanceUnit(units)}" } ?: "")
        val line = listOfNotNull(
            RunFormat.time(s.movingMs),
            s.speedNow?.let { "${RunFormat.pace(it, units)} /${RunFormat.distanceUnit(units)}" },
            s.bpm?.let { "$it bpm" },
        ).joinToString(" · ")
        return Text(title, line, s.phase != RunPhase.Recording, live.finished)
    }

    private fun build(t: Text): Notification {
        val open = PendingIntent.getActivity(this, 70, RunScreens.live(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher).setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentTitle(t.title).setContentText(t.line).setContentIntent(open)
        if (!t.finished) {
            if (t.paused) b.addAction(0, "Resume", action(RESUME, 1)) else b.addAction(0, "Pause", action(PAUSE, 2))
        }
        return b.build()
    }

    private fun action(name: String, code: Int): PendingIntent =
        PendingIntent.getService(this, 70 + code, Intent(this, RunService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    @Suppress("MissingPermission") // Checked with notificationsAllowed.
    private fun post(n: Notification) = NotificationManagerCompat.from(this).notify(ID, n)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "run_live"
        private const val ID = 70
        private const val PAUSE = "pulse.run.pause"
        private const val RESUME = "pulse.run.resume"

        /** Call from a visible screen once a session is being recorded. Safe to call again. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, RunService::class.java))
            } catch (_: Exception) {
                // Recording goes on while Pulse is open; only the notification is missing.
            }
        }

        private fun channel(context: Context) {
            NotificationManagerCompat.from(context).createNotificationChannel(
                // Default, not low: a phone leaves "silent" notifications off the lock screen, and this one is
                // the way back to the walk from there. It still makes no sound and does not buzz.
                NotificationChannel(CHANNEL, "Run or walk", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    description = "Distance and time while you record"
                    setShowBadge(false)
                },
            )
        }
    }
}
