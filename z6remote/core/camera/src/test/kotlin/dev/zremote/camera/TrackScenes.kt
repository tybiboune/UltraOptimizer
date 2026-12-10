package dev.zremote.camera

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Visées synthétiques (160 × 106, comme la visée réduite de l'appli) pour éprouver le suivi : sujets de formes variées
 * (balle, voiture, personne, visage, chien, oiseau, avion, objet), trajectoires (droite, accélération, zigzag, orbite,
 * approche), fonds (ciel, route, ville, intérieur, herbe, terre, forêt, nuit), obstacles de premier plan (poteau,
 * palissade, mur, buissons, nuage), leurres semblables, lumière qui change, bruit, flou de bougé, panoramique.
 */
internal object Synth {
    const val W = 160
    const val H = 106

    fun rgb(r: Double, g: Double, b: Double) =
        (0xFF shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
    fun rgb(r: Int, g: Int, b: Int) = rgb(r.toDouble(), g.toDouble(), b.toDouble())
    fun r(c: Int) = (c shr 16) and 0xFF
    fun g(c: Int) = (c shr 8) and 0xFF
    fun b(c: Int) = c and 0xFF
    fun mix(a: Int, c: Int, t: Double) = rgb(r(a) + (r(c) - r(a)) * t, g(a) + (g(c) - g(a)) * t, b(a) + (b(c) - b(a)) * t)
    fun shade(c: Int, k: Double) = rgb(r(c) * k, g(c) * k, b(c) * k)

    private fun hash(x: Int, y: Int, seed: Int): Double {
        var h = x * 374761393 + y * 668265263 + seed * 982451653
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFFFF) / 16777215.0
    }
    fun cell(x: Int, y: Int, seed: Int) = hash(x, y, seed)
    fun noise(x: Double, y: Double, seed: Int): Double {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val fx = x - xi; val fy = y - yi
        val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, seed) + (hash(xi + 1, yi, seed) - hash(xi, yi, seed)) * sx
        val b = hash(xi, yi + 1, seed) + (hash(xi + 1, yi + 1, seed) - hash(xi, yi + 1, seed)) * sx
        return a + (b - a) * sy
    }
    fun fbm(x: Double, y: Double, seed: Int): Double = (noise(x, y, seed) * 4 + noise(x * 2, y * 2, seed + 1) * 2 + noise(x * 4, y * 4, seed + 2)) / 7

    /** Reflet de [u] dans [lo, hi] (le sujet rebondit sur les bords du cadre). */
    fun tri(u: Double, lo: Double, hi: Double): Double {
        val l = hi - lo; val m = ((u - lo) % (2 * l) + 2 * l) % (2 * l)
        return lo + if (m <= l) m else 2 * l - m
    }

    /** Distance de (x, y) au segment (x0, y0)–(x1, y1) ≤ [th]. */
    fun limb(x: Double, y: Double, x0: Double, y0: Double, x1: Double, y1: Double, th: Double): Boolean {
        val dx = x1 - x0; val dy = y1 - y0
        val t = (((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(x - x0 - t * dx, y - y0 - t * dy) <= th
    }
    private fun sq(v: Double) = v * v

    // ---------- Sujets (coordonnées locales en px, à l'échelle 1, tournés vers la droite) ----------

    class Body(val size: Double, val draw: (x: Double, y: Double, p: Pose) -> Int?)
    data class Pose(val x: Double, val y: Double, val s: Double = 1.0, val ph: Double = 0.0, val dir: Double = 1.0, val rot: Double = 0.0)
    class Mover(val body: Body, val path: (Double) -> Pose)

    fun ball(c: Int = rgb(230, 120, 30), rad: Double = 6.0) = Body(rad) { x, y, _ ->
        if (hypot(x, y) > rad) null else shade(c, 1.1 - .3 * (x + y + 2 * rad) / (4 * rad))
    }
    fun box(c: Int = rgb(60, 160, 80)) = Body(7.0) { x, y, _ ->
        when {
            abs(x) > 6 || abs(y) > 7 -> null
            abs(y) < 1.6 -> rgb(240, 240, 235)
            abs(y + 4.5) < .8 -> rgb(30, 30, 30)
            else -> shade(c, 1.05 - .1 * x / 6)
        }
    }
    fun car(c: Int = rgb(200, 30, 30)) = Body(14.0) { x, y, _ ->
        val wh = hypot(abs(x) - 9, y - 5)
        when {
            wh <= 3.4 -> if (wh <= 1.4) rgb(160, 160, 165) else rgb(25, 25, 28)
            abs(x) <= 14 && y in -3.0..5.0 -> when {
                x > 12.5 && y in -2.0..0.0 -> rgb(250, 240, 170)
                x < -13 && y in -2.0..0.0 -> rgb(180, 20, 20)
                else -> shade(c, if (y < 0) 1.1 else .85)
            }
            y in -9.0..-3.0 && x >= -8 + (-3 - y) * .5 && x <= 6 - (-3 - y) * .6 -> if (abs(x + 1) < .8 || y < -8.2) shade(c, .8) else rgb(70, 95, 120)
            else -> null
        }
    }
    fun person(shirt: Int = rgb(40, 90, 200), pants: Int = rgb(45, 45, 60)) = Body(12.5) { x, y, p ->
        val sw = sin(p.ph)
        when {
            hypot(x, y + 10.3) <= 2.6 -> if (y < -11.6) rgb(50, 35, 25) else rgb(225, 180, 150)
            abs(x) <= 3.6 && y in -7.8..2.0 -> shade(shirt, 1.05 - .1 * (y + 8) / 10)
            limb(x, y, 3.0, -7.0, 3.5 + 3.5 * sw, 0.0, 1.0) || limb(x, y, -3.0, -7.0, -3.5 - 3.5 * sw, 0.0, 1.0) -> shade(shirt, .8)
            limb(x, y, -1.5, 2.0, -1.5 + 4.0 * sw, 12.0, 1.3) || limb(x, y, 1.5, 2.0, 1.5 - 4.0 * sw, 12.0, 1.3) -> pants
            else -> null
        }
    }
    fun face(skin: Int = rgb(225, 180, 150), hair: Int = rgb(60, 40, 28)) = Body(9.5) { x, y, p ->
        val yaw = sin(p.ph) * 2.2
        when {
            sq(x / 7.0) + sq(y / 9.0) > 1 -> if (sq(x / 8.0) + sq((y + 1.5) / 9.8) <= 1 && y < -3) hair else null
            y < -5.5 + .3 * abs(x - yaw) -> hair
            hypot(x - 2.7 - yaw, y + 1) <= 1.1 || hypot(x + 2.7 - yaw, y + 1) <= 1.1 -> rgb(35, 30, 30)
            abs(x - yaw) <= 2.3 && y in 3.6..4.6 -> rgb(160, 70, 70)
            abs(x - yaw * 1.2) <= .6 && y in 0.0..2.5 -> shade(skin, .82)
            else -> shade(skin, 1.0 - .15 * (x - yaw * .5) / 7)
        }
    }
    fun dog(fur: Int = rgb(150, 95, 50)) = Body(12.0) { x, y, p ->
        val g = sin(p.ph)
        when {
            sq(x / 9.5) + sq(y / 4.2) <= 1 -> shade(fur, 1.05 - .2 * (y + 4) / 8)
            sq((x - 10.5) / 3.8) + sq((y + 4) / 3.0) <= 1 -> if (hypot(x - 11.8, y + 4.8) < .8) rgb(20, 20, 20) else fur
            limb(x, y, 8.5, -6.0, 8.0, -9.0, 1.0) -> shade(fur, .7)
            limb(x, y, -6.5, 2.5, -6.5 + 3.5 * g, 10.5, 1.2) || limb(x, y, -4.5, 2.5, -4.5 - 3.5 * g, 10.5, 1.2) ||
                limb(x, y, 5.5, 2.5, 5.5 - 3.5 * g, 10.5, 1.2) || limb(x, y, 7.5, 2.5, 7.5 + 3.5 * g, 10.5, 1.2) -> shade(fur, .8)
            limb(x, y, -9.0, -1.5, -13.0, -5.0 + 2 * g, .9) -> shade(fur, .9)
            else -> null
        }
    }
    fun bird(c: Int = rgb(35, 35, 40)) = Body(6.0) { x, y, p ->
        val wing = cos(p.ph) * 5.0
        val f = 1 - abs(x + .5) / 2.2
        when {
            sq(x / 3.2) + sq(y / 1.7) <= 1 -> c
            hypot(x - 3.4, y + .8) <= 1.1 -> c
            x in 3.8..5.2 && abs(y + .8) <= .4 -> rgb(230, 170, 40)
            f > 0 && y in minOf(0.0, -wing * f)..maxOf(0.0, -wing * f) -> shade(c, 1.2)
            else -> null
        }
    }
    fun plane(c: Int = rgb(225, 228, 232)) = Body(12.0) { x, y, _ ->
        when {
            abs(y) <= 1.3 && x in -12.0..10.0 -> shade(c, 1 - .08 * y)
            x in 10.0..12.0 && sq((x - 10) / 2.0) + sq(y / 1.3) <= 1 -> rgb(60, 70, 90)
            abs(y) <= 10 && x in (-1.5 - abs(y) * .3)..(1.8 - abs(y) * .3) -> shade(c, .9)
            x in -12.0..-9.0 && abs(y) <= 4.0 && x <= -9 - abs(y) * .4 -> shade(c, .88)
            hypot(x - .5 + 1.4, abs(y) - 4.5) <= .9 -> rgb(110, 110, 120)
            else -> null
        }
    }

    // ---------- Trajectoires ----------

    fun bounce(
        x0: Double, y0: Double, vx: Double, vy: Double = 0.0, ax: Double = 0.0, margin: Double = 14.0,
        s: (Double) -> Double = { 1.0 }, gait: Double = 0.0, bob: Double = 0.0,
    ): (Double) -> Pose = { t ->
        fun x(t: Double) = tri(x0 + vx * t + .5 * ax * t * t * (if (vx < 0) -1 else 1), margin, W - margin)
        val y = tri(y0 + vy * t, margin, H - margin)
        Pose(x(t), y - bob * abs(sin(gait * t)), s(t), gait * t, if (x(t + .01) >= x(t)) 1.0 else -1.0)
    }
    fun orbit(cx: Double, cy: Double, rx: Double, ry: Double, w: Double, s: (Double) -> Double = { 1.0 }, gait: Double = 0.0): (Double) -> Pose = { t ->
        Pose(cx + rx * cos(w * t), cy + ry * sin(w * t), s(t), gait * t, if (-sin(w * t) * w >= 0) 1.0 else -1.0)
    }
    /**
     * Boucle (véhicule, avion) : ellipse parcourue à la vitesse angulaire [w] + [acc]·t, sans retournement d'image
     * (un véhicule ne se retourne pas d'une image à l'autre), orienté selon [dir].
     */
    fun loop(cx: Double, cy: Double, rx: Double, ry: Double, w: Double, acc: Double = 0.0, dir: Double = 1.0, s: (Double) -> Double = { 1.0 }, heading: Boolean = false, a0: Double = 0.0): (Double) -> Pose = { t ->
        val a = a0 + w * t + .5 * acc * t * t
        // Vu de dessous (avion), le sujet tourne avec sa trajectoire
        val rot = if (heading) kotlin.math.atan2(ry * cos(a), dir * rx * sin(a)) else 0.0
        Pose(cx - dir * rx * cos(a), cy + ry * sin(a), s(t), 0.0, dir, rot)
    }
    /** Trajectoire erratique (accélérations aléatoires lissées), vitesse typique [speed] px/s, dans le cadre. */
    fun erratic(seed: Int, x0: Double, y0: Double, speed: Double, agility: Double, seconds: Double, margin: Double = 14.0, gait: Double = 0.0): (Double) -> Pose {
        val rnd = Random(seed); val dt = .01; val n = (seconds / dt).toInt() + 200
        val xs = DoubleArray(n); val ys = DoubleArray(n)
        var x = x0; var y = y0; var vx = speed; var vy = 0.0; var ax = 0.0; var ay = 0.0
        for (i in 0 until n) {
            if (i % 10 == 0) { ax = (rnd.nextDouble() - .5) * 2 * agility * speed; ay = (rnd.nextDouble() - .5) * 2 * agility * speed }
            vx += ax * dt; vy += ay * dt
            val v = hypot(vx, vy); val k = (1 + .5 * (speed / maxOf(v, 1.0) - 1) * dt * 4); vx *= k; vy *= k
            x += vx * dt; y += vy * dt
            if (x < margin) { x = 2 * margin - x; vx = abs(vx) }; if (x > W - margin) { x = 2 * (W - margin) - x; vx = -abs(vx) }
            if (y < margin) { y = 2 * margin - y; vy = abs(vy) }; if (y > H - margin) { y = 2 * (H - margin) - y; vy = -abs(vy) }
            xs[i] = x; ys[i] = y
        }
        return { t ->
            val i = (t / dt).toInt().coerceIn(0, n - 2)
            Pose(xs[i], ys[i], 1.0, gait * t, if (xs[i + 1] >= xs[i]) 1.0 else -1.0)
        }
    }

    // ---------- Fonds (coordonnées de la scène, px) ----------

    val sky: (Double, Double) -> Int = { x, y ->
        val base = mix(rgb(85, 135, 205), rgb(175, 205, 235), y / H)
        val cl = fbm(x / 28, y / 12, 7)
        if (cl > .55) mix(base, rgb(245, 245, 248), ((cl - .55) * 4).coerceAtMost(1.0)) else base
    }
    val field: (Double, Double) -> Int = { x, y ->
        if (y < 34 + 4 * fbm(x / 20, 0.0, 3)) mix(rgb(150, 185, 225), rgb(200, 215, 230), y / 34)
        else shade(rgb(70, 130, 50), .75 + .5 * fbm(x / 2.5, y / 1.8, 11))
    }
    val dirt: (Double, Double) -> Int = { x, y -> shade(rgb(150, 98, 55), .8 + .4 * fbm(x / 3, y / 3, 21)) }
    val road: (Double, Double) -> Int = { x, y ->
        when {
            y < 40 -> shade(rgb(50, 90, 45), .6 + .6 * fbm(x / 5, y / 5, 31))
            y < 46 -> rgb(170, 170, 165)
            abs(y - 74) < 1 && ((x % 20) + 20) % 20 < 10 -> rgb(235, 235, 230)
            else -> shade(rgb(95, 95, 100), .9 + .2 * fbm(x / 1.5, y / 1.5, 33))
        }
    }
    val city: (Double, Double) -> Int = { x, y ->
        val col = floor(x / 18).toInt(); val top = 8 + 30 * cell(col, 0, 41)
        if (y < top) mix(rgb(120, 160, 210), rgb(190, 205, 225), y / 40)
        else {
            val pal = listOf(rgb(150, 140, 130), rgb(190, 170, 140), rgb(110, 110, 120), rgb(170, 90, 70), rgb(80, 120, 140), rgb(200, 195, 185))
            val c = pal[(cell(col, 1, 42) * pal.size).toInt().coerceAtMost(pal.size - 1)]
            val wx = ((x % 6) + 6) % 6; val wy = ((y % 7) + 7) % 7
            if (wx < 3 && wy < 3.5) (if (cell(floor(x / 6).toInt(), floor(y / 7).toInt(), 43) > .7) rgb(240, 220, 150) else rgb(40, 50, 60)) else c
        }
    }
    val room: (Double, Double) -> Int = { x, y ->
        when {
            x > 108 && y in 10.0..90.0 -> if (((y - 10) % 16) < 1.5) rgb(70, 45, 30) else {
                val pal = listOf(rgb(180, 40, 40), rgb(40, 80, 160), rgb(220, 190, 60), rgb(60, 140, 70), rgb(230, 230, 220), rgb(120, 60, 120))
                pal[(cell(floor(x / 3).toInt(), floor((y - 10) / 16).toInt(), 51) * pal.size).toInt().coerceAtMost(pal.size - 1)]
            }
            x in 15.0..45.0 && y in 15.0..40.0 -> if (x < 17 || x > 43 || y < 17 || y > 38) rgb(60, 50, 40) else mix(rgb(90, 140, 190), rgb(220, 200, 150), fbm(x / 6, y / 6, 52))
            y > 92 -> rgb(110, 80, 55)
            else -> shade(rgb(205, 190, 165), .92 + .1 * x / W)
        }
    }
    val forest: (Double, Double) -> Int = { x, y ->
        val col = floor(x / 9).toInt()
        val trunk = abs(((x % 9) + 9) % 9 - 4.5) < 1.2 + 1.5 * cell(col, 0, 61) && cell(col, 1, 61) > .4
        if (trunk) shade(rgb(85, 60, 40), .8 + .3 * fbm(x, y / 4, 62)) else shade(rgb(45, 95, 40), .6 + .7 * fbm(x / 4, y / 4, 63))
    }
    val redWall: (Double, Double) -> Int = { x, y ->
        val row = floor(y / 5).toInt(); val off = if (row % 2 == 0) 0.0 else 5.0
        if (((y % 5) + 5) % 5 < .9 || (((x + off) % 10) + 10) % 10 < .9) rgb(190, 180, 170) else shade(rgb(185, 40, 35), .85 + .3 * cell(floor((x + off) / 10).toInt(), row, 71))
    }
    val night: (Double, Double) -> Int = { x, y ->
        if (cell(floor(x / 3).toInt(), floor(y / 3).toInt(), 81) > .985) rgb(255, 220, 150) else shade(rgb(18, 22, 38), .8 + .4 * fbm(x / 8, y / 8, 82))
    }
    val table: (Double, Double) -> Int = { x, y ->
        val cx = floor(x / 13).toInt(); val cy = floor(y / 11).toInt()
        val pal = listOf(rgb(200, 60, 50), rgb(60, 140, 200), rgb(230, 200, 70), rgb(240, 240, 235), rgb(40, 40, 45), rgb(150, 90, 160))
        val lx = ((x % 13) + 13) % 13; val ly = ((y % 11) + 11) % 11
        if (cell(cx, cy, 91) > .45 && lx in 2.0..(4 + 7 * cell(cx, cy, 92)) && ly in 2.0..(4 + 6 * cell(cx, cy, 93)))
            pal[(cell(cx, cy, 94) * pal.size).toInt().coerceAtMost(pal.size - 1)]
        else shade(rgb(165, 120, 80), .85 + .25 * fbm(x / 10, y / 1.2, 95))
    }

    // ---------- Obstacles de premier plan (fixes dans le cadre) ----------

    fun pole(x0: Double, w: Double, c: Int = rgb(70, 70, 75)): (Double, Double) -> Int? = { x, _ -> if (abs(x - x0) <= w / 2) shade(c, 1 + .2 * (x - x0) / w) else null }
    fun wall(x0: Double, x1: Double, top: Double = 0.0): (Double, Double) -> Int? = { x, y -> if (x in x0..x1 && y >= top) redWall(x, y) else null }
    fun fence(period: Double, w: Double, top: Double = 0.0): (Double, Double) -> Int? = { x, y ->
        if (y >= top && ((x % period) + period) % period < w) rgb(150, 120, 85) else null
    }
    fun bushes(top: Double): (Double, Double) -> Int? = { x, y ->
        if (y > top + 8 * fbm(x / 7, 0.0, 101) && fbm(x / 3, y / 3, 102) > .38) shade(rgb(50, 110, 40), .7 + .6 * fbm(x, y, 103)) else null
    }
    fun cloud(cx: Double, cy: Double, rx: Double, ry: Double): (Double, Double) -> Int? = { x, y ->
        val d = sq((x - cx) / rx) + sq((y - cy) / ry)
        if (d < 1 && fbm(x / 6, y / 4, 111) > .25 + .35 * d) rgb(240, 242, 246) else null
    }

    // ---------- Scénario ----------

    class Scenario(
        val name: String,
        val subject: Mover,
        val bg: (Double, Double) -> Int,
        val profile: TrackProfile = TrackProfile.GENERIC,
        val fps: Int = 15,
        val seconds: Double = 8.0,
        val decoys: List<Mover> = emptyList(),
        val occluders: List<(Double, Double) -> Int?> = emptyList(),
        val gain: (Double) -> Double = { 1.0 },
        val noise: Double = 3.0,
        val pan: ((Double) -> Double)? = null,
        val blur: Boolean = false,
        val seed: Int = 1,
    )

    private val bgCache = HashMap<Any, IntArray>()

    private fun bgAt(sc: Scenario, sx: Int, sy: Int, panX: Double): Int {
        if (sc.pan != null) return sc.bg(sx / 2.0 + .25 + panX, sy / 2.0 + .25)
        val img = bgCache.getOrPut(sc.bg) { IntArray(4 * W * H) { k -> sc.bg((k % (2 * W)) / 2.0 + .25, (k / (2 * W)) / 2.0 + .25) } }
        return img[sy * 2 * W + sx]
    }

    private fun drawAt(m: Mover, p: Pose, x: Double, y: Double): Int? {
        val dx = x - p.x; val dy = y - p.y
        val cr = cos(p.rot); val sr = sin(p.rot)
        val lx = (dx * cr + dy * sr) / p.s * p.dir; val ly = (-dx * sr + dy * cr) / p.s
        if (abs(lx) > m.body.size * 1.4 + 2 || abs(ly) > m.body.size * 1.4 + 2) return null
        return m.body.draw(lx, ly, p)
    }

    /** Image ARGB de l'instant [t] (suréchantillonnée 2 × 2, puis lumière et bruit). */
    fun render(sc: Scenario, t: Double, frame: Int): IntArray {
        val times = if (sc.blur) listOf(t - .25 / sc.fps, t, t + .25 / sc.fps) else listOf(t)
        val acc = Array(3) { DoubleArray(W * H) }
        for (tt in times) {
            val p = sc.subject.path(tt); val ds = sc.decoys.map { it.path(tt) }
            val panX = sc.pan?.invoke(tt) ?: 0.0
            for (sy in 0 until 2 * H) for (sx in 0 until 2 * W) {
                val x = sx / 2.0 + .25; val y = sy / 2.0 + .25
                val c = sc.occluders.firstNotNullOfOrNull { it(x, y) }
                    ?: drawAt(sc.subject, p, x, y)
                    ?: sc.decoys.indices.firstNotNullOfOrNull { drawAt(sc.decoys[it], ds[it], x, y) }
                    ?: bgAt(sc, sx, sy, panX)
                val k = (sy / 2) * W + sx / 2
                acc[0][k] += r(c).toDouble(); acc[1][k] += g(c).toDouble(); acc[2][k] += b(c).toDouble()
            }
        }
        val n = 4.0 * times.size; val gn = sc.gain(t)
        val rnd = Random(sc.seed * 7919 + frame)
        return IntArray(W * H) { k ->
            fun gauss() = (rnd.nextDouble() + rnd.nextDouble() + rnd.nextDouble() - 1.5) * 2
            val e = gauss() * sc.noise
            rgb(acc[0][k] / n * gn + e + gauss() * sc.noise * .3, acc[1][k] / n * gn + e, acc[2][k] / n * gn + e + gauss() * sc.noise * .3)
        }
    }

    /** Part visible du sujet à l'instant [t] (ni masquée par un obstacle, ni hors cadre). */
    fun visible(sc: Scenario, t: Double): Double {
        val p = sc.subject.path(t); val sz = sc.subject.body.size * p.s * 1.4
        var tot = 0; var hid = 0
        for (j in 0 until 20) for (i in 0 until 20) {
            val x = p.x - sz + 2 * sz * (i + .5) / 20; val y = p.y - sz + 2 * sz * (j + .5) / 20
            if (drawAt(sc.subject, p, x, y) == null) continue
            tot++
            if (x < 0 || y < 0 || x >= W || y >= H || sc.occluders.any { it(x, y) != null }) hid++
        }
        return if (tot == 0) 0.0 else 1 - hid.toDouble() / tot
    }

    /** Bilan d'un scénario. */
    data class Result(
        val name: String, val visible: Int, val ok: Int, val wrong: Int, val lost: Int, val hidden: Int, val coasted: Int,
        val worstRecovery: Int, val ms: Double,
    ) {
        val success get() = if (visible == 0) 1.0 else ok.toDouble() / visible
        override fun toString() = "%-44s réussite %5.1f %%  fausse cible %3d  perdu %3d  / %3d visibles · masqué %3d (prédit %3d) · reprise ≤ %2d im · %.2f ms/im"
            .format(name, success * 100, wrong, lost, visible, hidden, coasted, worstRecovery, ms)
    }

    fun run(sc: Scenario): Result {
        val p0 = sc.subject.path(0.0)
        val tr = SubjectTracker(sc.profile)
        val off = sc.subject.body.size * p0.s * .15
        check(tr.start(Luma.ofArgb(W, H, render(sc, 0.0, 0)), ((p0.x + off) / W).toFloat(), ((p0.y - off) / H).toFloat()))
        var visible = 0; var ok = 0; var wrong = 0; var lost = 0; var hidden = 0; var coasted = 0
        var sinceVisible = -1; var worst = 0; var nanos = 0L
        val frames = (sc.seconds * sc.fps).toInt()
        for (f in 1..frames) {
            val t = f.toDouble() / sc.fps
            val luma = Luma.ofArgb(W, H, render(sc, t, f))
            val t0 = System.nanoTime(); val hit = tr.update(luma); nanos += System.nanoTime() - t0
            val p = sc.subject.path(t)
            val tol = maxOf(4.0, sc.subject.body.size * p.s * .9)
            val near = hit != null && hypot(hit.nx * W - p.x, hit.ny * H - p.y) <= tol
            if (visible(sc, t) >= .5) {
                visible++
                when {
                    near && !hit!!.predicted -> { ok++; if (sinceVisible >= 0) { worst = maxOf(worst, sinceVisible); sinceVisible = -1 } }
                    hit != null && !hit.predicted -> wrong++
                    else -> { lost++; if (sinceVisible >= 0) sinceVisible++ }
                }
            } else {
                hidden++
                if (hit != null && hit.predicted && near) coasted++
                if (sinceVisible < 0) sinceVisible = 0
            }
        }
        return Result(sc.name, visible, ok, wrong, lost, hidden, coasted, worst, nanos / 1e6 / frames)
    }
}
