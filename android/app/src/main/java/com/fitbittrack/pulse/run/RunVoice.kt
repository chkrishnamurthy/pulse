package com.fitbittrack.pulse.run

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.fitbittrack.pulse.ui.model.Units

/** Says each kilometre and the target out loud. Music gets quieter while it speaks, then comes back. */
class RunVoice(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val waiting = mutableListOf<String>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var failed = false
    // One request, taken and given back: a new one each time would leave the older ones holding the music down.
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
    }

    /** Gets the voice ready, so the first words are not late. */
    fun prepare() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            val t = tts
            if (status != TextToSpeech.SUCCESS || t == null) {
                // No voice on this phone: the session works the same without it.
                failed = true
                waiting.clear()
                return@TextToSpeech
            }
            t.setAudioAttributes(attributes)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = letGo()
                @Deprecated("Old callback")
                override fun onError(utteranceId: String?) = letGo()
            })
            ready = true
            waiting.toList().forEach(::speak)
            waiting.clear()
        }
    }

    fun say(cue: RunCue, units: Units, kind: RunKind) {
        speak(
            when (cue) {
                is RunCue.SplitDone -> RunFormat.spokenSplit(cue.number, cue.ms, units)
                RunCue.TargetHalf -> "Halfway there."
                RunCue.TargetDone -> "Target reached. Well done."
                RunCue.AutoPaused -> "${RunFormat.label(kind)} paused."
                RunCue.AutoResumed -> "${RunFormat.label(kind)} resumed."
            },
        )
    }

    fun speak(text: String) {
        if (failed) return
        val t = tts
        if (t == null || !ready) {
            waiting += text
            prepare()
            return
        }
        audio?.requestAudioFocus(focus)
        t.speak(text, TextToSpeech.QUEUE_ADD, null, "run-${text.hashCode()}")
    }

    private fun letGo() {
        // Another sentence is queued: keep the music low until the last one is done.
        if (tts?.isSpeaking == true) return
        audio?.abandonAudioFocusRequest(focus)
    }
}
