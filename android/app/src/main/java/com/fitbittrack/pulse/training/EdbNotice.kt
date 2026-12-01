package com.fitbittrack.pulse.training

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.fitbittrack.pulse.R
import java.util.UUID

/** The quiet notification while every exercise animation downloads, with a Stop button. */
internal object EdbNotice {
    private const val CHANNEL = "downloads"
    private const val ID = 70

    fun info(context: Context, workId: UUID, progress: Pair<Int, Int>?): ForegroundInfo {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Exercise animations while they download"
                setShowBadge(false)
            },
        )
        val stop = WorkManager.getInstance(context).createCancelPendingIntent(workId)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading exercise animations")
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Stop", stop)
        if (progress == null) {
            b.setContentText("Getting ready…").setProgress(0, 0, true)
        } else {
            val (done, all) = progress
            b.setContentText("%,d of %,d".format(done, all)).setProgress(all.coerceAtLeast(1), done, false)
        }
        val n = b.build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, n)
    }
}
