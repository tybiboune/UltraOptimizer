package dev.zremote.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Mots qui déclenchent, quelle que soit la langue du téléphone. */
private val VOICE_WORDS = listOf("photo", "cheese", "clic", "click", "shoot", "déclenche")

/**
 * Déclenchement à la voix : le téléphone écoute tant que l'écran de prise de vue est affiché et appelle [onShot]
 * quand il entend « photo » (ou « cheese », « clic »). En mode selfie, la vue part 3 s plus tard, annoncée par
 * trois bips et trois vibrations : le temps de reprendre la pose. [onDenied] : micro refusé, ou pas de
 * reconnaissance vocale sur ce téléphone.
 */
@Composable
internal fun VoiceTrigger(mode: VoiceMode, onDenied: () -> Unit, onShot: () -> Unit) {
    if (mode == VoiceMode.OFF) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shot by rememberUpdatedState(onShot)
    val current by rememberUpdatedState(mode)
    val denied by rememberUpdatedState(onDenied)
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; if (!ok) denied() }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.RECORD_AUDIO) }
    // N'écoute que l'appli au premier plan : en arrière-plan ou écran éteint, plus de micro ni de bips
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    DisposableEffect(granted, resumed) {
        if (!granted || !resumed) return@DisposableEffect onDispose {}
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { denied(); return@DisposableEffect onDispose {} }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        var alive = true
        var busyUntil = 0L
        fun listen() { if (alive) runCatching { recognizer.startListening(intent) } }
        fun heard(results: Bundle?) {
            val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().joinToString(" ").lowercase()
            val now = System.currentTimeMillis()
            if (now < busyUntil || VOICE_WORDS.none { it in said }) return
            busyUntil = now + 5_000     // un seul déclenchement par mot entendu
            scope.launch {
                if (current == VoiceMode.SELFIE) countdown(context)
                shot()
            }
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) { heard(results); listen() }
            override fun onPartialResults(partialResults: Bundle?) = heard(partialResults)
            // Silence, mot non reconnu, service occupé : on réécoute après une courte pause
            override fun onError(error: Int) { scope.launch { delay(400); listen() } }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        // La reconnaissance vocale joue un bip à chaque reprise d'écoute (toutes les quelques secondes de silence) :
        // ses sons (média, système) sont coupés le temps de l'écoute, puis rétablis
        val audio = context.getSystemService(AudioManager::class.java)
        val muted = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM).filter { st ->
            audio != null && !audio.isStreamMute(st) && runCatching { audio.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0) }.isSuccess
        }
        listen()
        onDispose {
            alive = false
            runCatching { recognizer.cancel(); recognizer.destroy() }
            muted.forEach { st -> runCatching { audio?.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0) } }
        }
    }
}

/** Trois bips et trois vibrations, un par seconde. */
private suspend fun countdown(context: Context) {
    // Flux « alarme » : audible alors que les sons média sont coupés pendant l'écoute
    val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 90) }.getOrNull()
    val vibrator = context.getSystemService(Vibrator::class.java)
    try {
        repeat(3) {
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            runCatching { vibrator?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE)) }
            delay(1_000)
        }
    } finally {
        tone?.release()
    }
}
