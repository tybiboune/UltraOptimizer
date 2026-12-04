package dev.zremote.camera

import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import kotlin.math.abs
import kotlin.math.ln

/** Valeurs autorisées (énumération, ou plage dépliée si elle reste raisonnable). null = libre. */
fun DevicePropDesc.allowedValues(maxRange: Int = 2_000): List<PtpValue>? = when (val f = form) {
    is PropForm.Enumeration -> f.values
    is PropForm.Range -> {
        val min = (f.min as? PtpValue.Num)?.value
        val max = (f.max as? PtpValue.Num)?.value
        val step = (f.step as? PtpValue.Num)?.value
        if (min == null || max == null || step == null || step <= 0 || max < min || (max - min) / step >= maxRange) null
        else {
            // La valeur courante est toujours sélectionnable, même hors de la grille min + k × pas
            val cur = (current as? PtpValue.Num)?.value
            val grid = (min..max step step).toMutableList()
            if (cur != null && cur in min..max && cur !in grid) { grid += cur; grid.sort() }
            grid.map { PtpValue.Num(it) }
        }
    }
    PropForm.None -> null
}

/** Valeur voisine de la valeur courante (delta = ±n crans), bornée. null si déjà en butée ou non pas-à-pas. */
fun DevicePropDesc.stepped(delta: Int): PtpValue? {
    val values = allowedValues() ?: return null
    if (values.isEmpty()) return null
    val i = values.indexOf(current).takeIf { it >= 0 } ?: nearestIndex(values, current) ?: return null
    val j = (i + delta).coerceIn(0, values.lastIndex)
    return if (j == i) null else values[j]
}

private fun nearestIndex(values: List<PtpValue>, v: PtpValue): Int? {
    val x = (v as? PtpValue.Num)?.value ?: return null
    return values.indices.minByOrNull { abs(((values[it] as? PtpValue.Num)?.value ?: Long.MAX_VALUE) - x) }
}

/** Valeur autorisée la plus proche d'une grandeur physique (f/8, 1/1000 s, ISO 3200…). */
fun DevicePropDesc.nearest(target: Double): PtpValue? {
    val log = PropFormat.isLogScale(code)
    if (log && target <= 0) return null
    return allowedValues().orEmpty()
        .mapNotNull { v -> PropFormat.physical(code, v)?.takeIf { !log || it > 0 }?.let { v to it } }
        .minByOrNull { (_, p) -> if (log) abs(ln(p) - ln(target)) else abs(p - target) }
        ?.first
}

/** Extrêmes physiques : ouverture la plus grande (f minimal), ISO le plus bas… */
fun DevicePropDesc.minPhysical(): PtpValue? =
    allowedValues().orEmpty().mapNotNull { v -> PropFormat.physical(code, v)?.let { v to it } }.minByOrNull { it.second }?.first

fun DevicePropDesc.maxPhysical(): PtpValue? =
    allowedValues().orEmpty().mapNotNull { v -> PropFormat.physical(code, v)?.let { v to it } }.maxByOrNull { it.second }?.first
