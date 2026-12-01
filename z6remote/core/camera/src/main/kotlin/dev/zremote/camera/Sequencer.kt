package dev.zremote.camera

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Étapes d'un scénario de prise de vue, sérialisables en JSON (partage, sauvegarde). */
@Serializable
sealed interface Step {
    fun describe(): String

    @Serializable @SerialName("capture")
    data class Capture(val count: Int = 1, val intervalMs: Long = 0) : Step {
        override fun describe() = if (count == 1) "Déclencher" else "Déclencher $count fois (toutes les ${intervalMs / 1000.0} s)"
    }

    @Serializable @SerialName("wait")
    data class Wait(val ms: Long) : Step { override fun describe() = "Attendre ${formatMs(ms)}" }

    @Serializable @SerialName("set")
    data class SetProperty(val code: Int, val value: Long) : Step {
        override fun describe() = "${PropFormat.label(code)} → ${PropFormat.format(code, dev.zremote.ptp.PtpValue.Num(value))}"
    }

    /** Attente d'une heure locale (« 21:30 ») ; le lendemain si elle est passée. */
    @Serializable @SerialName("at")
    data class WaitUntil(val time: String) : Step { override fun describe() = "Attendre $time" }

    @Serializable @SerialName("sun")
    data class WaitSun(val event: SunEvent, val offsetMinutes: Int, val latitude: Double, val longitude: Double) : Step {
        override fun describe() = (if (event == SunEvent.SUNRISE) "Lever" else "Coucher") + " du soleil" +
            (if (offsetMinutes != 0) " ${if (offsetMinutes > 0) "+" else "−"}${kotlin.math.abs(offsetMinutes)} min" else "")
    }

    /** Attente d'un mouvement dans la visée (piège photo) ; abandon après [timeoutMs] si fixé. */
    @Serializable @SerialName("motion")
    data class WaitMotion(val sensitivity: Float = 0.5f, val timeoutMs: Long? = null) : Step {
        override fun describe() = "Attendre un mouvement (sensibilité ${(sensitivity * 100).toInt()} %)"
    }

    /** Attente d'un éclair ou d'un flash dans la visée. */
    @Serializable @SerialName("flash")
    data class WaitFlash(val jump: Int = 40, val timeoutMs: Long? = null) : Step { override fun describe() = "Attendre un éclair" }

    @Serializable @SerialName("bracket")
    data class Bracket(val frames: Int, val stepEv: Double) : Step { override fun describe() = "Bracketing $frames vues ±$stepEv IL" }

    @Serializable @SerialName("stack")
    data class FocusStack(val frames: Int, val step: Int, val towardInfinity: Boolean = true) : Step {
        override fun describe() = "Empilement $frames vues, pas $step"
    }

    /** Répète les étapes [times] fois (0 = sans fin). */
    @Serializable @SerialName("repeat")
    data class Repeat(val times: Int, val steps: List<Step>) : Step {
        override fun describe() = "Répéter ${if (times == 0) "sans fin" else "$times fois"} (${steps.size} étape(s))"
    }
}

@Serializable
data class Script(val name: String, val steps: List<Step>)

object ScriptCodec {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; classDiscriminator = "type" }
    fun encode(s: Script): String = json.encodeToString(Script.serializer(), s)
    fun decode(text: String): Script = try {
        json.decodeFromString(Script.serializer(), text)
    } catch (e: Exception) {
        throw IllegalArgumentException("Scénario illisible : ${e.message?.lineSequence()?.first()}")
    }
}

/** Ce que le séquenceur pilote ; séparé du contrôleur pour être testé en temps virtuel. */
interface ScriptEnv {
    suspend fun capture()
    suspend fun setProperty(code: Int, value: Long)
    suspend fun bracket(plan: BracketPlan)
    suspend fun focusStack(plan: FocusStackPlan)
    /** Grilles de luminance de la visée (voir [lumaGrid]), pour les déclencheurs visuels. */
    fun frames(): Flow<IntArray>
    fun now(): Instant
    val zone: ZoneId
}

class ScriptProgress(val path: String, val description: String, val shots: Int)

/** Exécute un scénario étape par étape ; une étape en échec arrête le scénario avec son chemin. */
class ScriptRunner(private val env: ScriptEnv) {
    private var shots = 0

    suspend fun run(script: Script, onProgress: (ScriptProgress) -> Unit = {}): Int {
        shots = 0
        runSteps(script.steps, "", onProgress)
        return shots
    }

    private suspend fun runSteps(steps: List<Step>, prefix: String, onProgress: (ScriptProgress) -> Unit) {
        steps.forEachIndexed { i, step ->
            val path = "$prefix${i + 1}"
            onProgress(ScriptProgress(path, step.describe(), shots))
            try {
                exec(step, path, onProgress)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ScriptException) {
                throw e
            } catch (t: Throwable) {
                throw ScriptException("Étape $path (${step.describe()}) : ${t.message ?: t.javaClass.simpleName}", t)
            }
        }
    }

    private suspend fun exec(step: Step, path: String, onProgress: (ScriptProgress) -> Unit) {
        when (step) {
            is Step.Capture -> repeat(step.count) { k ->
                if (k > 0 && step.intervalMs > 0) delay(step.intervalMs)
                env.capture(); shots++
                onProgress(ScriptProgress(path, step.describe(), shots))
            }
            is Step.Wait -> delay(step.ms)
            is Step.SetProperty -> env.setProperty(step.code, step.value)
            is Step.WaitUntil -> delay(untilNext(LocalTime.parse(step.time)))
            is Step.WaitSun -> {
                val today = env.now().atZone(env.zone).toLocalDate()
                val target = (0..2).asSequence()
                    .mapNotNull { d -> Sun.eventUtc(today.plusDays(d.toLong()), step.latitude, step.longitude, step.event)?.plusMinutes(step.offsetMinutes.toLong()) }
                    .firstOrNull { it.toInstant().isAfter(env.now()) } ?: error("Pas de ${step.describe().lowercase()} dans les 3 jours (latitude polaire ?)")
                delay(target.toInstant().toEpochMilli() - env.now().toEpochMilli())
            }
            is Step.WaitMotion -> waitFrames(step.timeoutMs) { MotionDetector(step.sensitivity).let { d -> { g: IntArray -> d.feed(g) } } }
            is Step.WaitFlash -> waitFrames(step.timeoutMs) { FlashDetector(step.jump).let { d -> { g: IntArray -> d.feed(g) } } }
            is Step.Bracket -> { env.bracket(BracketPlan(step.frames, step.stepEv)); shots += step.frames }
            is Step.FocusStack -> {
                env.focusStack(FocusStackPlan(step.frames, step.step, if (step.towardInfinity) FocusDirection.TOWARD_INFINITY else FocusDirection.TOWARD_NEAR))
                shots += step.frames
            }
            is Step.Repeat -> {
                var k = 0
                while (step.times == 0 || k < step.times) {
                    runSteps(step.steps, "$path.${k + 1}/", onProgress)
                    k++
                }
            }
        }
    }

    private suspend fun waitFrames(timeoutMs: Long?, detector: () -> (IntArray) -> Boolean) {
        val hit = detector()
        val wait: suspend () -> Unit = { env.frames().first { hit(it) } }
        if (timeoutMs == null) wait() else withTimeoutOrNull(timeoutMs) { wait() }
    }

    private fun untilNext(t: LocalTime): Long {
        val now = env.now().atZone(env.zone)
        var target = ZonedDateTime.of(now.toLocalDate(), t, env.zone)
        if (!target.isAfter(now)) target = target.plusDays(1)
        return target.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
    }
}

class ScriptException(message: String, cause: Throwable?) : RuntimeException(message, cause)

internal fun formatMs(ms: Long): String = when {
    ms >= 3_600_000 -> "%d h %02d min".format(ms / 3_600_000, ms % 3_600_000 / 60_000)
    ms >= 60_000 -> "%d min %02d s".format(ms / 60_000, ms % 60_000 / 1000)
    else -> "%.1f s".format(java.util.Locale.ROOT, ms / 1000.0)
}
