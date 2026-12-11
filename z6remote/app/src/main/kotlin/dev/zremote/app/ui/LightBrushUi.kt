package dev.zremote.app.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.BrushAim
import dev.zremote.camera.BrushEvent
import dev.zremote.camera.BrushPhase
import dev.zremote.camera.BrushTone
import dev.zremote.camera.BrushTracker
import dev.zremote.camera.BrushVoice
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.min
import kotlin.math.sin

/** Orientation du téléphone : normale de l'écran dans le repère du monde (x est, y nord, z haut), ou null. */
internal class BrushSensors(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    // Sans boussole : ne dérive pas près du métal, et le cap n'a pas à être vrai (seul l'écart au centre compte)
    private val sensor = sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    val available get() = sensor != null
    @Volatile var normal: FloatArray? = null
        private set
    private val m = FloatArray(9)

    fun start() { sensor?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    fun stop() { sm?.unregisterListener(this) }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(m, e.values)
        normal = floatArrayOf(m[2], m[5], m[8])   // axe z de l'appareil (sortant de l'écran) dans le monde
    }
    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
}

/**
 * Son du pinceau, synthétisé en continu ([AudioTrack]) : la note de [tone] (glissée, sans clic), hachée en bips quand
 * il le faut ; [blip] joue un signal bref (compte à rebours, visée prise, fin).
 */
internal class BrushSound {
    @Volatile var tone: BrushTone = BrushTone(BrushVoice.BASE, 0f, 0, false)
    @Volatile private var blipFreq = 0f
    @Volatile private var blipLeft = 0
    @Volatile private var running = false
    private var thread: Thread? = null

    fun blip(freq: Float, ms: Int) { blipFreq = freq; blipLeft = RATE * ms / 1000 }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ runCatching { loop() } }, "brush-sound").apply { isDaemon = true; start() }
    }

    fun stop() { running = false; thread?.join(300); thread = null }

    private fun loop() {
        val size = maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 2048)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
        val buf = ShortArray(256)
        var phase = 0.0; var freq = BrushVoice.BASE.toDouble(); var gain = 0.0; var clock = 0L
        try {
            track.play()
            while (running) {
                val t = tone
                for (i in buf.indices) {
                    val blipping = blipLeft > 0
                    val target = if (blipping) blipFreq.toDouble() else t.freq.toDouble()
                    freq += (target - freq) * (if (blipping) 1.0 else 0.002)          // glisse vers la note (≈ 10 ms)
                    // Bips : allumé 45 % de la période
                    val gate = blipping || t.beepMs == 0 || (clock % (t.beepMs * RATE / 1000L)) < t.beepMs * RATE / 1000L * 45 / 100
                    val want = if (blipping) 0.6 else if (gate) t.gain.toDouble() else 0.0
                    gain += (want - gain) * 0.004                                      // fondu (≈ 5 ms) : pas de clic
                    phase += 2 * PI * freq / RATE
                    if (phase > 2 * PI) phase -= 2 * PI
                    // Plein : sinus et un peu d'octave ; creux : impairs (proche du carré adouci)
                    val v = if (t.hollow && !blipping) sin(phase) + sin(3 * phase) / 3 + sin(5 * phase) / 6 else sin(phase) + 0.15 * sin(2 * phase)
                    buf[i] = (v * gain * 0.55 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                    clock++
                    if (blipping) blipLeft--
                }
                track.write(buf, 0, buf.size)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private companion object { const val RATE = 44_100 }
}

/** Vibrations du pinceau : début et fin de trait, sortie du tracé, fin du dessin, compte à rebours. */
internal class BrushHaptics(context: Context) {
    @Suppress("DEPRECATION")
    private val v = context.getSystemService(Vibrator::class.java)
    private var lastTick = 0L

    fun event(e: BrushEvent) = runCatching {
        when (e) {
            BrushEvent.STROKE_START -> v?.vibrate(VibrationEffect.createOneShot(35, 200))
            BrushEvent.STROKE_END -> v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 30, 70, 30), intArrayOf(0, 220, 0, 220), -1))
            BrushEvent.LEFT_PATH -> {
                val now = System.nanoTime() / 1_000_000
                if (now - lastTick > 250) { lastTick = now; v?.vibrate(VibrationEffect.createOneShot(15, 120)) }
            }
            BrushEvent.BACK_ON_PATH -> Unit
            BrushEvent.DONE -> v?.vibrate(VibrationEffect.createOneShot(300, 255))
        }
    }

    fun tick() = runCatching { v?.vibrate(VibrationEffect.createOneShot(25, 160)) }
}

/**
 * Pinceau-téléphone en cours. D'abord la visée : bras tendu, écran vers l'appareil, viser le centre du cadre et ne plus
 * bouger (ou toucher l'écran) ; un signal confirme. Compte à rebours (bips, vibrations), puis l'écran est la lumière :
 * allumé seulement sur le tracé, guidé par le son ([BrushVoice]) et les vibrations. Fini : la pose se referme ;
 * répétition : le bilan revient au dessin. Appui long : arrêter.
 */
@Composable
internal fun BrushGuide(lp: LightPaintUi, run: LpRun, actions: CameraActions) {
    BackHandler { actions.stopLightPainting() }
    val context = LocalContext.current
    val sensors = remember { BrushSensors(context) }
    val sound = remember { BrushSound() }
    val haptics = remember { BrushHaptics(context) }
    val b = lp.brush
    KeepBright(true)
    DisposableEffect(sensors.available) {
        if (sensors.available) { sensors.start(); if (b.sound) sound.start() }
        onDispose { sensors.stop(); sound.stop() }
    }
    val current by rememberUpdatedState(run)
    val plan = run.plan
    val aim = remember(run.attempt) { BrushAim(b.spanDeg.toFloat(), plan.drawing.aspect) }
    val tracker = remember(run.attempt) { BrushTracker(plan, b.timed, b.tolerance) }
    var light by remember { mutableStateOf(false) }
    var hue by remember { mutableFloatStateOf(0f) }
    var finished by remember { mutableStateOf(false) }
    // Visée : immobile 1,2 s (après 2 s pour lever le bras), ou un toucher
    fun calibrate() {
        val n = sensors.normal ?: return
        if (current.armed) return
        aim.calibrate(n)
        sound.blip(880f, 160); if (b.vibrate) haptics.tick()
        actions.lpBrushReady()
    }
    LaunchedEffect(run.attempt, sensors.available) {
        if (!sensors.available) return@LaunchedEffect
        val t0 = System.nanoTime() / 1_000_000
        var anchor: FloatArray? = null
        var since = 0L
        var lastCount = Long.MIN_VALUE
        while (true) withInfiniteAnimationFrameNanos { nanos ->
            val now = nanos / 1_000_000
            val r = current
            val n = sensors.normal ?: return@withInfiniteAnimationFrameNanos
            if (!r.armed) {
                val a = anchor
                if (a == null || angle(a, n) > STILL_DEG) { anchor = n; since = now }
                else if (now - t0 > 2_000 && now - since > 1_200) calibrate()
                light = false
                return@withInfiniteAnimationFrameNanos
            }
            val t = System.nanoTime() / 1_000_000 - r.startAtMs
            if (t < 0) {
                // Compte à rebours : un bip et une vibration par seconde
                val sec = (-t + 999) / 1000
                if (sec != lastCount) { lastCount = sec; sound.blip(660f, 90); if (b.vibrate) haptics.tick() }
                light = false
                return@withInfiniteAnimationFrameNanos
            }
            if (!r.open || finished) { light = false; sound.tone = sound.tone.copy(gain = 0f); return@withInfiniteAnimationFrameNanos }
            val (x, y) = aim.point(n)
            val st = tracker.update(x, y, t)
            light = st.light
            hue = st.progress * 330f
            if (b.sound) sound.tone = BrushVoice.of(st, b.timed, b.tolerance)
            st.event?.let { e -> if (b.vibrate) haptics.event(e); if (e == BrushEvent.STROKE_END && b.sound) sound.blip(1_320f, 70) }
            if (st.phase == BrushPhase.DONE) {
                finished = true
                light = false
                if (b.sound) { sound.tone = sound.tone.copy(gain = 0f); sound.blip(1_760f, 260) }
                actions.lpBrushDone(if (r.rehearsal) LpBrushResult(tracker.trace(), tracker.score()) else null)
            }
        }
    }
    val ink = if (b.rainbow) Color.hsv(hue % 360f, 1f, 1f) else Color(0xFF000000.toInt() or b.color)
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("lp-brush")
        .pointerInput(Unit) { detectTapGestures(onTap = { calibrate() }, onLongPress = { actions.stopLightPainting() }) }) {
        if (light) {
            if (b.size == 0) Box(Modifier.fillMaxSize().background(ink))
            else Canvas(Modifier.fillMaxSize()) {
                drawCircle(ink, min(size.width, size.height) * (if (b.size == 1) 0.26f else 0.09f), center)
            }
        }
        if (!run.armed) Column(Modifier.align(Alignment.Center).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Canvas(Modifier.padding(bottom = 6.dp).size(84.dp)) {
                val c = center; val r = size.minDimension / 2
                drawCircle(Color.White.copy(alpha = 0.5f), r, c, style = Stroke(2.dp.toPx()))
                drawLine(Color.White.copy(alpha = 0.5f), Offset(c.x - r, c.y), Offset(c.x + r, c.y), 2.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.5f), Offset(c.x, c.y - r), Offset(c.x, c.y + r), 2.dp.toPx())
            }
            Text(stringResource(R.string.lp_brush_aim), color = Color.White, style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.lp_brush_calibrate), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center)
            if (!sensors.available) Text(stringResource(R.string.lp_brush_no_sensor), color = ErrorRed, style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center, modifier = Modifier.testTag("lp-brush-no-sensor"))
            Text(stringResource(R.string.lp_brush_stop_hint), color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Angle entre deux directions (degrés). */
private fun angle(a: FloatArray, b: FloatArray): Double {
    val d = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).toDouble().coerceIn(-1.0, 1.0)
    return Math.toDegrees(acos(d))
}

/** Immobile : la visée bouge de moins que cet angle (degrés). */
private const val STILL_DEG = 1.5
