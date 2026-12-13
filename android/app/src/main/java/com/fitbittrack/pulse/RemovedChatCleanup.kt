package com.fitbittrack.pulse

import android.content.Context
import androidx.work.WorkManager
import com.fitbittrack.pulse.ui.prefs.UiPrefsStore
import java.io.File

/**
 * Deletes what the removed Ask Pulse chat may have left on a phone: saved chats, its settings,
 * and the AI file (or half-finished download) of an earlier version. Health and training data are not touched.
 */
object RemovedChatCleanup {
    private const val CHAT_FILE = "chats.json"

    suspend fun run(context: Context) {
        val app = context.applicationContext
        // Stop a download first, so nothing writes into the folder while it is deleted.
        WorkManager.getInstance(app).cancelUniqueWork("pulse-ai-model")
        deleteFiles(app.noBackupFilesDir)
        UiPrefsStore(app).forgetRemovedChat()
    }

    fun deleteFiles(noBackupDir: File) {
        File(noBackupDir, "models").deleteRecursively()
        File(noBackupDir, CHAT_FILE).delete()
    }
}
