package com.fitbittrack.pulse.direct

import android.content.Context
import com.fitbittrack.pulse.ui.prefs.UiPrefsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The one link to the band for the whole app. Screens and the run recorder share it, so there are never two
 * Bluetooth connections. Each says when it starts and stops watching; the last one out ends the link.
 * Main thread only.
 */
class HeartHub private constructor(context: Context) {

    private val prefs = UiPrefsStore(context)
    private val heart = LiveHeart(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val state: StateFlow<LiveState> = heart.state

    private var watchers = 0
    private var auto: Job? = null
    /** The user is searching or has stopped it: don't connect by itself meanwhile. */
    private var byHand = false

    init {
        // Remember the band that worked, so the next time needs no search.
        scope.launch {
            heart.state.map { (it as? LiveState.Live)?.device }.distinctUntilChanged().collect { d ->
                if (d != null) {
                    byHand = false
                    prefs.setHeartBand(d.address, d.name)
                }
            }
        }
    }

    /** Connects to the known band if the user switched that on. Each call needs one [unwatch]. */
    fun watch() {
        watchers++
        if (auto?.isActive == true) return
        auto = scope.launch {
            combine(prefs.liveHeart, prefs.heartBand) { on, band -> band.takeIf { on } }.distinctUntilChanged().collectLatest { band ->
                if (band == null) return@collectLatest
                while (true) {
                    val s = heart.state.value
                    if (!byHand && (s is LiveState.Off || s is LiveState.Failed)) heart.connect(band)
                    delay(RETRY_MS)
                }
            }
        }
    }

    /** The last watcher left: the connection ends, so it never uses battery for nothing. */
    fun unwatch() {
        if (watchers == 0) return
        watchers--
        // A screen left, so what was being done by hand there is over. A running session must get the band back by itself.
        byHand = false
        if (state.value is LiveState.Searching) heart.stop()
        if (watchers > 0) return
        auto?.cancel()
        auto = null
        heart.stop()
    }

    fun search() { byHand = true; heart.search() }
    fun connect(d: HeartDevice) { byHand = true; heart.connect(d) }
    fun stop() { byHand = true; heart.stop() }

    companion object {
        private const val RETRY_MS = 30_000L

        // Holds the application context only.
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile private var instance: HeartHub? = null

        fun get(context: Context): HeartHub =
            instance ?: synchronized(this) { instance ?: HeartHub(context.applicationContext).also { instance = it } }
    }
}
