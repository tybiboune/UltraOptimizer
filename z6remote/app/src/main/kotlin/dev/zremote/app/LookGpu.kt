package dev.zremote.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Build
import android.os.SystemClock
import android.util.Half
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import dev.zremote.camera.CubeLut
import dev.zremote.camera.LookParams
import dev.zremote.camera.LookRenderer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Rendu des looks et des aides de visée sur le GPU (OpenGL ES 3.0, un contexte sur un fil dédié) : le shader de la
 * maquette docs/maquettes/looks.html, la partie couleur lue dans une LUT 3D cuite sur le GPU (33 tranches rendues dans
 * une texture 3D flottante, seulement quand la recette change ; contrôlée contre [LookRenderer.color], calcul CPU si
 * elle s'en écarte ou si le GPU n'a pas de cible flottante), les flous (miniature, clarté, lueur, halo) lus dans les
 * mipmaps de l'image, fuite et voile dans des textures calculées une fois. Grain : même tirage entier que le calcul CPU.
 * Vignettes des looks : un atlas, un rendu par look, une seule relecture ([atlas]). Pleine définition : par tuiles
 * ([renderTiles]), chacune lue avec une bordure qui couvre la portée des flous.
 *
 * Visée : l'image est dessinée **directement dans la surface d'affichage** ([attach], une TextureView), à la taille
 * de l'écran, avec le rideau avant · après et l'appui long ([view]) ; rien n'est relu, sauf une version de 320 px
 * (verre, histogramme, aides). Pleine définition : rendu hors écran par bandes de [STRIP] lignes.
 * Si le GPU manque (tests, contexte refusé, image plus grande que les textures permises), les fonctions rendent
 * null / false et l'appelant calcule sur le CPU.
 */
object LookGpu {
    private const val TAG = "LookGpu"
    private const val STRIP = 512

    /** Modes de l'image affichée par [live]. */
    const val NONE = -1; const val LOOK = 0; const val FALSE_COLOR = 1; const val CUBE = 2

    /** Temps du dernier rendu GPU (ms), pour mesure. */
    @Volatile var lastMs = 0f
        private set

    /** Budget d'une image de visée (30 i/s) : au-delà en moyenne, la visée passe en mode allégé. */
    const val BUDGET_MS = 33f

    /**
     * Mode allégé de la visée : couleurs seules, sans effets de position (grain, halo, lueur, clarté, miniature, fuite,
     * voile), quand le rendu dépasse [BUDGET_MS] en moyenne. Une nouvelle recette refait un essai complet.
     */
    @Volatile var lite = false
        private set
    private var liteOf: LookRenderer? = null
    private var liveAvg = 0f
    private var liveFrames = 0

    @Volatile private var disabled = Build.FINGERPRINT == "robolectric" || Build.FINGERPRINT.isNullOrEmpty()
    /** Disponibilité lue par l'interface (état Compose : la visée repasse en image ordinaire si le GPU tombe). */
    private val ok = mutableStateOf(!disabled)
    private val gl by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "zremote-gl").apply { isDaemon = true } } }
    private var engine: Engine? = null

    val available get() = ok.value

    /** Une surface d'affichage est attachée : la visée y est dessinée directement. */
    @Volatile var displaying = false
        private set

    /** Rideau : part gauche montrée sans look (−1 : aucun ; ≥ 1 : l'original entier, appui long). */
    @Volatile private var split = -1f
    private val redrawPending = AtomicBoolean(false)

    /** Version au look de [src] (laissée intacte), ou null si le GPU ne peut pas la calculer. */
    fun render(src: Bitmap, r: LookRenderer, k: Float, time: Int, grainScale: Float): Bitmap? = onGl { e ->
        val w = src.width; val h = src.height
        if (!e.fits(w, h)) return@onGl null
        e.uploadSource(src, Engine.WORK)
        e.readBitmap(Engine.WORK, w, h, r, LOOK, null, k, time, grainScale)
    }

    /** Applique le look à [bmp] (modifiable) sur place, bande par bande ; false si le GPU ne peut pas. */
    fun renderInPlace(bmp: Bitmap, r: LookRenderer, k: Float, time: Int, grainScale: Float): Boolean = onGl { e ->
        val w = bmp.width; val h = bmp.height
        if (!e.fits(w, h)) return@onGl false
        val row = IntArray(w * min(h, STRIP))
        e.uploadSource(bmp, Engine.WORK)
        e.draw(Engine.WORK, w, h, r, LOOK, null, k, time, grainScale) { y, n, strip ->
            strip.position(0)
            for (i in 0 until w * n) {
                val rr = strip.get().toInt() and 0xFF; val gg = strip.get().toInt() and 0xFF; val bb = strip.get().toInt() and 0xFF; strip.get()
                row[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
            bmp.setPixels(row, 0, w, 0, y, w, n)
        }
        true
    } ?: false

    /**
     * Vignettes de plusieurs looks ([items] : rendu et intensité) sur la même image [src] : un seul envoi, un rendu par
     * look dans un atlas, une seule relecture. null si le GPU ne peut pas.
     */
    fun atlas(src: Bitmap, items: List<Pair<LookRenderer, Float>>, grainScale: Float): List<Bitmap>? = onGl { e ->
        val w = src.width; val h = src.height
        if (items.isEmpty() || !e.fits(w, h * items.size)) return@onGl null
        e.uploadSource(src, Engine.WORK)
        e.atlas(Engine.WORK, w, h, items, grainScale)
    }

    /** Côté utile maximal d'une tuile de pleine définition (multiple de [TILE_ALIGN]). */
    private const val TILE = 2048
    /** Alignement des tuiles et de leurs bordures : les mipmaps d'une tuile coïncident avec celles de l'image entière. */
    private const val TILE_ALIGN = 256
    /** Côté utile imposé (tests : plusieurs tuiles sur une petite image). */
    @Volatile internal var tileOverride: Int? = null

    /**
     * Bordure lue autour d'une tuile : portée des flous de la recette (lueur jusqu'à 6 % du grand côté, halo, clarté,
     * miniature), plus l'empreinte des niveaux de mipmap ; arrondie à [TILE_ALIGN].
     */
    private fun border(p: LookParams, w: Int, h: Int): Int {
        val reach = maxOf(if (p.glow > 0f) .06f else 0f, if (p.halo > 0f) .025f else 0f, if (p.clar != 0f) .02f else 0f,
            if (p.tilt > 0f) p.tilt * .045f else 0f)
        val px = (reach * maxOf(w, h) * 1.5f).toInt() + 64
        return (px + TILE_ALIGN - 1) / TILE_ALIGN * TILE_ALIGN
    }

    /**
     * Pleine définition par tuiles : [out] ([w]×[h], modifiable) reçoit l'image au look. [source] rend une région de
     * l'image d'origine (coordonnées de [out], bordure comprise) : la source n'est jamais lue dans [out], déjà écrite.
     * Une tuile par passage sur le fil GL (la visée peut passer entre deux). false si le GPU ne peut pas.
     */
    fun renderTiles(out: Bitmap, source: (Rect) -> Bitmap?, r: LookRenderer, k: Float, grainScale: Float): Boolean {
        val w = out.width; val h = out.height
        val b = border(r.params, w, h)
        val core = onGl { e -> e.tileCore(b) } ?: return false
        val canvas = Canvas(out)
        var cy = 0
        while (cy < h) {
            val ch = min(core, h - cy)
            var cx = 0
            while (cx < w) {
                val cw = min(core, w - cx)
                val reg = Rect(maxOf(0, cx - b), maxOf(0, cy - b), min(w, cx + cw + b), min(h, cy + ch + b))
                val src = source(reg) ?: return false
                val tile = try { onGl { e -> e.tile(src, reg, w, h, cx, cy, cw, ch, r, k, grainScale) } } finally { src.recycle() }
                    ?: return false
                canvas.drawBitmap(tile, cx.toFloat(), cy.toFloat(), null)
                tile.recycle()
                cx += cw
            }
            cy += ch
        }
        return true
    }

    /** Écart maximal entre la LUT cuite sur le GPU et celle du CPU (test sur appareil) ; null sans cuisson GPU. */
    internal fun lutError(r: LookRenderer): Float? = onGl { e -> e.lutError(r) }

    /** Résultat d'une image de visée calculée sur le GPU. */
    class Live(
        /**
         * Image affichée (look, fausses couleurs ou LUT), null : l'image d'origine telle quelle. Quand la visée est
         * dessinée directement ([displayed]), c'est une version réduite (verre dépoli, secours).
         */
        val frame: Bitmap?,
        /** Calque des aides (peaking, zébras) en [aw]×[ah], null si aucune. */
        val overlay: Bitmap?,
        /** Image réduite à [aw]×[ah] (ARGB) : histogramme. */
        val small: IntArray, val aw: Int, val ah: Int,
        /** L'image a été dessinée dans la surface d'affichage. */
        val displayed: Boolean = false,
    )

    /**
     * Image de visée complète en un passage : une seule copie de [src] vers le GPU, puis l'image affichée ([mode] :
     * [NONE], [LOOK] avec [look], [FALSE_COLOR], [CUBE] avec [cube]) dessinée dans la surface d'affichage si elle est
     * attachée (sinon relue en pleine définition) et, à [aw] px de large, l'image réduite de l'histogramme et le calque
     * des aides ([peaking] : seuil de Sobel ; [zebra] : seuil de luminance 0..255).
     */
    fun live(src: Bitmap, mode: Int, look: LookRenderer?, cube: CubeLut?, k: Float, time: Int, grainScale: Float,
             peaking: Int?, zebra: Int?, aw: Int = 320): Live? = onGl { e ->
        val w = src.width; val h = src.height
        if (!e.fits(w, h) || (cube != null && !e.cubeFits(cube))) return@onGl null
        e.uploadSource(src, Engine.LIVE)
        val ah = (h.toLong() * aw / w).toInt().coerceAtLeast(1)
        if (look !== liteOf) { liteOf = look; lite = false; liveAvg = 0f; liveFrames = 0 }
        val t0 = SystemClock.elapsedRealtimeNanos()
        e.scene = Engine.Scene(mode, look, cube, k, time, grainScale / w, lite)
        val displayed = e.drawWindow()
        val frame = when {
            mode == NONE -> null
            displayed -> e.readBitmap(Engine.LIVE, aw, ah, look, mode, cube, k, time, grainScale * aw / w, lite)
            else -> e.readBitmap(Engine.LIVE, w, h, look, mode, cube, k, time, grainScale, lite)
        }
        val (small, over) = e.analyze(Engine.LIVE, w, aw, ah, peaking, zebra)
        if (mode == LOOK) measure((SystemClock.elapsedRealtimeNanos() - t0) / 1e6f)
        val px = IntArray(aw * ah)
        small.position(0)
        for (i in px.indices) {
            val r = small.get().toInt() and 0xFF; val g = small.get().toInt() and 0xFF; val b = small.get().toInt() and 0xFF; small.get()
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val overlay = over?.let { o -> Bitmap.createBitmap(aw, ah, Bitmap.Config.ARGB_8888).also { o.position(0); it.copyPixelsFromBuffer(o) } }
        Live(frame, overlay, px, aw, ah, displayed)
    }

    /** Temps de rendu d'une image de visée au look : moyenne glissante, passage en mode allégé au-delà du budget. */
    private fun measure(ms: Float) {
        liveFrames++
        liveAvg = if (liveFrames == 1) ms else liveAvg * .8f + ms * .2f
        if (!lite && liveFrames >= 8 && liveAvg > BUDGET_MS) {
            lite = true
            Log.i(TAG, "Visée en mode allégé : ${liveAvg.toInt()} ms par image")
        }
    }

    /** Surface d'affichage de la visée ([w]×[h] pixels) : la visée y est désormais dessinée. */
    fun attach(st: SurfaceTexture, w: Int, h: Int) {
        onGl { e -> e.attach(st, w, h); e.drawWindow() }
        displaying = !disabled
    }

    fun resize(w: Int, h: Int) { onGl { e -> e.resize(w, h); e.drawWindow() } }

    /** Surface détruite : à appeler avant de la rendre (la visée repasse par des images relues). */
    fun detach(st: SurfaceTexture) {
        displaying = false
        onGl { e -> e.detach(st) }
    }

    /** Rideau avant · après ([s] : part gauche sans look, −1 : aucun, ≥ 1 : original entier) ; redessine aussitôt. */
    fun view(s: Float) {
        if (s == split) return
        split = s
        if (disabled || !displaying) return
        if (redrawPending.compareAndSet(false, true)) gl.execute {
            redrawPending.set(false)
            try { engine?.drawWindow() } catch (t: Throwable) { fail(t) }
        }
    }

    private fun <T> onGl(block: (Engine) -> T?): T? {
        if (disabled) return null
        return try {
            gl.submit(Callable {
                val e = engine ?: Engine().also { engine = it }
                val t0 = SystemClock.elapsedRealtimeNanos()
                block(e).also { lastMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6f }
            }).get()
        } catch (t: Throwable) {
            fail(t)
            null
        }
    }

    /** Pas de GPU utilisable : tout repasse par le CPU, définitivement pour cette séance. */
    private fun fail(t: Throwable) {
        Log.w(TAG, "GPU indisponible, calcul CPU", t)
        disabled = true
        displaying = false
        ok.value = false
    }

    /** État OpenGL, utilisé seulement sur le fil GL. */
    private class Engine {
        /** Dernière image de visée et réglages : redessinée telle quelle quand le rideau ou la surface change. */
        class Scene(val mode: Int, val look: LookRenderer?, val cube: CubeLut?, val k: Float, val time: Int, val grainPerPx: Float, val lite: Boolean)

        private val display: EGLDisplay
        private val config: EGLConfig
        private val context: EGLContext
        private val surface: EGLSurface
        private var window: EGLSurface = EGL14.EGL_NO_SURFACE
        private var windowOf: SurfaceTexture? = null
        private var winW = 0; private var winH = 0
        var scene: Scene? = null
        private val program: Int
        /** Passe réduite : image de l'histogramme et calque des aides (deux sorties). */
        private val analysis: Int
        /** Cuisson de la LUT d'une recette, une tranche par passe. */
        private val baker: Int
        /** Cible flottante disponible (EXT_color_buffer_float) : la LUT peut être cuite sur le GPU. */
        private val floatTarget: Boolean
        /** Cuisson GPU en service : cible flottante, et cuisson restée conforme au calcul CPU. */
        private var gpuBake: Boolean
        private val maxTex: Int
        private val max3d: Int
        private val loc = HashMap<String, Int>()
        // image de travail, LUT vide (modes sans look), fuite, voile, cible, LUT .cube, réduite, calque, image de visée, atlas
        private val tex = IntArray(10)
        // bandes, analyse, cuisson de LUT, atlas
        private val fbo = IntArray(4)
        private var atW = 0; private var atH = 0
        private val srcW = IntArray(2); private val srcH = IntArray(2)
        private var dstW = 0; private var dstH = 0
        private var anW = 0; private var anH = 0
        private var anSmall: ByteBuffer? = null; private var anOver: ByteBuffer? = null
        /** LUT des dernières recettes (texture 3D par rendu) : vignettes et visée passent de l'une à l'autre sans recalcul. */
        private val luts = object : LinkedHashMap<LookRenderer, Int>(16, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LookRenderer, Int>?): Boolean =
                (size > LUT_CACHE).also { old -> if (old && eldest != null) GLES30.glDeleteTextures(1, intArrayOf(eldest.value), 0) }
        }
        private var leakOf: FloatArray? = null
        private var motOf: FloatArray? = null
        private var cubeOf: CubeLut? = null
        private var strip: ByteBuffer? = null

        init {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize" }
            val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            val attr = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display, attr, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
            config = cfgs[0]!!
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
            surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent" }
            program = link(VS, FS)
            analysis = link(VS, FSA)
            baker = link(VS, FSB)
            floatTarget = (GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: "").split(' ').contains("GL_EXT_color_buffer_float")
            gpuBake = floatTarget
            maxTex = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            max3d = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_3D_TEXTURE_SIZE, it, 0) }[0]
            GLES30.glGenTextures(tex.size, tex, 0)
            GLES30.glGenFramebuffers(fbo.size, fbo, 0)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
            // Textures vides par défaut (fuite, voile) : le shader les lit même inutilisées
            for (t in intArrayOf(tex[2], tex[3])) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t); params2d(false)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 1, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(4))
            }
        }

        fun fits(w: Int, h: Int) = w in 1..maxTex && h in 1..maxTex

        /** LUT .cube jusqu'à 129³ (au-delà : trop lourde, calcul CPU). */
        fun cubeFits(c: CubeLut) = c.size <= min(129, max3d)

        private fun texOf(slot: Int) = if (slot == LIVE) tex[8] else tex[0]

        /** Envoie [src] dans l'emplacement [slot] ([WORK] : vignettes et pleine définition ; [LIVE] : visée), mipmaps comprises. */
        fun uploadSource(src: Bitmap, slot: Int) {
            val b = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texOf(slot))
            if (b.width != srcW[slot] || b.height != srcH[slot]) {
                params2d(true)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0)
                srcW[slot] = b.width; srcH[slot] = b.height
            } else GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, b)
            // Pyramide de flous : miniature, clarté, lueur et halo y lisent leurs moyennes
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            if (b !== src) b.recycle()
        }

        /**
         * Prépare le programme principal pour une cible de [w]×[h] pixels lisant l'image de [slot] : textures, LUT,
         * uniformes. [split] : rideau ; [flip] : cible d'affichage (origine en bas) ; [instant] : cadre instantané dessiné.
         */
        private fun setup(slot: Int, w: Int, h: Int, r: LookRenderer?, mode: Int, cube: CubeLut?, k: Float, time: Int, grainScale: Float,
                          split: Float, flip: Boolean, instant: Boolean, lite: Boolean = false) {
            GLES30.glUseProgram(program)
            var lutTex = tex[1]
            val fx = if (mode == LOOK && r != null) {
                lutTex = lutOf(r)
                r.effects(w, h)?.also { fx ->
                    fx.leak?.let { if (it !== leakOf) { upload2d(tex[2], it, fx.mw, fx.mh, 3); leakOf = it } }
                    fx.mottle?.let { if (it !== motOf) { upload2d(tex[3], it, fx.ow, fx.oh, 1); motOf = it } }
                }
            } else null
            if (mode == CUBE && cube != null) uploadCube(cube)
            GLES30.glUseProgram(program)
            bind(program, 0, GLES30.GL_TEXTURE_2D, texOf(slot), "img"); bind(program, 1, GLES30.GL_TEXTURE_3D, lutTex, "lut")
            bind(program, 2, GLES30.GL_TEXTURE_2D, tex[2], "leakM"); bind(program, 3, GLES30.GL_TEXTURE_2D, tex[3], "motM")
            bind(program, 4, GLES30.GL_TEXTURE_3D, tex[5], "cube")
            GLES30.glUniform1i(u(program, "mode"), mode)
            GLES30.glUniform2f(u(program, "tres"), srcW[slot].toFloat(), srcH[slot].toFloat())
            GLES30.glUniform1f(u(program, "split"), split)
            GLES30.glUniform1f(u(program, "flipY"), if (flip) 1f else 0f)
            GLES30.glUniform1f(u(program, "frame1"), if (instant) 1f else 0f)
            GLES30.glUniform1f(u(program, "y0"), 0f); GLES30.glUniform1f(u(program, "x0"), 0f)
            GLES30.glUniform2f(u(program, "tsc"), 1f, 1f); GLES30.glUniform2f(u(program, "tof"), 0f, 0f)
            uniforms(r?.params ?: LookParams(), w, h, k, time, grainScale, fx?.leak != null, fx?.mottle != null, lite)
        }

        /** Rend l'image de [slot] à [w]×[h] et la relit en Bitmap. */
        fun readBitmap(slot: Int, w: Int, h: Int, r: LookRenderer?, mode: Int, cube: CubeLut?, k: Float, time: Int, grainScale: Float,
                       lite: Boolean = false): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            draw(slot, w, h, r, mode, cube, k, time, grainScale, lite) { y, n, strip ->
                strip.position(0); strip.limit(w * n * 4)
                buf.position(y * w * 4); buf.put(strip)
            }
            buf.position(0)
            out.copyPixelsFromBuffer(buf)
            return out
        }

        /**
         * Rend l'image de [slot] à [w]×[h] par bandes, hors écran : look ([r]), fausses couleurs ou LUT .cube ([cube])
         * selon [mode] ; chaque bande lue est passée à [sink].
         */
        fun draw(slot: Int, w: Int, h: Int, r: LookRenderer?, mode: Int, cube: CubeLut?, k: Float, time: Int, grainScale: Float,
                 lite: Boolean = false, sink: (y: Int, n: Int, strip: ByteBuffer) -> Unit) {
            setup(slot, w, h, r, mode, cube, k, time, grainScale, -1f, flip = false, instant = false, lite = lite)
            // Cible : une bande de STRIP lignes au plus, réutilisée
            val sh = min(h, STRIP)
            val buf = target(w, sh)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
            var y = 0
            while (y < h) {
                val n = min(sh, h - y)
                GLES30.glViewport(0, 0, w, n)
                GLES30.glUniform1f(u(program, "y0"), y.toFloat())
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
                buf.clear()
                GLES30.glReadPixels(0, 0, w, n, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
                val err = GLES30.glGetError()
                check(err == GLES30.GL_NO_ERROR) { "GL $err" }
                sink(y, n, buf)
                y += n
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }

        /** Cible hors écran de [w]×[h] (texture et FBO réutilisés tant que la taille ne change pas) et son tampon de relecture. */
        private fun target(w: Int, h: Int): ByteBuffer {
            if (w != dstW || h != dstH) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[4]); params2d(false)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[4], 0)
                check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "FBO" }
                dstW = w; dstH = h
                strip = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            }
            return strip!!
        }

        /** Côté utile d'une tuile pour une bordure de [border] px : le plus grand que permet la taille de texture. */
        fun tileCore(border: Int): Int? =
            minOf(TILE, (maxTex - 2 * border) / TILE_ALIGN * TILE_ALIGN, tileOverride ?: Int.MAX_VALUE).takeIf { it >= TILE_ALIGN }

        /**
         * Une tuile de pleine définition : [src] est la région [reg] de l'image entière ([w]×[h]) ; rend sa partie
         * utile ([cx], [cy], [cw]×[ch]) au look et la relit en image.
         */
        fun tile(src: Bitmap, reg: Rect, w: Int, h: Int, cx: Int, cy: Int, cw: Int, ch: Int, r: LookRenderer, k: Float, grainScale: Float): Bitmap {
            uploadSource(src, WORK)
            setup(WORK, w, h, r, LOOK, null, k, 0, grainScale, -1f, flip = false, instant = false)
            // Niveaux de flou comptés dans l'image entière ; coordonnées ramenées à la région de la tuile
            GLES30.glUniform2f(u(program, "tres"), w.toFloat(), h.toFloat())
            GLES30.glUniform2f(u(program, "tsc"), w / reg.width().toFloat(), h / reg.height().toFloat())
            GLES30.glUniform2f(u(program, "tof"), -reg.left / reg.width().toFloat(), -reg.top / reg.height().toFloat())
            GLES30.glUniform1f(u(program, "x0"), cx.toFloat()); GLES30.glUniform1f(u(program, "y0"), cy.toFloat())
            val buf = target(cw, ch)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
            GLES30.glViewport(0, 0, cw, ch)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            buf.clear()
            GLES30.glReadPixels(0, 0, cw, ch, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL $err" }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            buf.position(0)
            return Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(buf) }
        }

        fun attach(st: SurfaceTexture, w: Int, h: Int) {
            detach(windowOf)
            window = EGL14.eglCreateWindowSurface(display, config, st, intArrayOf(EGL14.EGL_NONE), 0)
            check(window != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
            windowOf = st; winW = w; winH = h
        }

        fun resize(w: Int, h: Int) { winW = w; winH = h }

        fun detach(st: SurfaceTexture?) {
            if (st == null || st !== windowOf) return
            EGL14.eglMakeCurrent(display, surface, surface, context)
            EGL14.eglDestroySurface(display, window)
            window = EGL14.EGL_NO_SURFACE; windowOf = null
        }

        /** Dessine la dernière image de visée dans la surface d'affichage ; false s'il n'y en a pas. */
        fun drawWindow(): Boolean {
            val s = scene ?: return false
            if (window == EGL14.EGL_NO_SURFACE || winW <= 0 || winH <= 0 || srcW[LIVE] == 0) return false
            check(EGL14.eglMakeCurrent(display, window, window, context)) { "eglMakeCurrent fenêtre" }
            try {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                setup(LIVE, winW, winH, s.look, s.mode, s.cube, s.k, s.time, s.grainPerPx * winW, split,
                    flip = true, instant = s.mode == LOOK && s.look?.params?.frame == 1, lite = s.lite)
                GLES30.glViewport(0, 0, winW, winH)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
                check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers" }
            } finally {
                EGL14.eglMakeCurrent(display, surface, surface, context)
            }
            return true
        }

        /**
         * Rend chaque look de [items] sur l'image de [slot] ([w]×[h]) dans un atlas (look i aux lignes i·h…), relu en
         * une fois puis découpé en images.
         */
        fun atlas(slot: Int, w: Int, h: Int, items: List<Pair<LookRenderer, Float>>, grainScale: Float): List<Bitmap> {
            val ah = h * items.size
            if (w != atW || ah != atH) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[9]); params2d(false)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, ah, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[3])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[9], 0)
                check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "FBO atlas" }
                atW = w; atH = ah
            }
            items.forEachIndexed { i, (r, k) ->
                setup(slot, w, h, r, LOOK, null, k, 0, grainScale, -1f, flip = false, instant = false)
                // La cuisson d'une LUT change de cible : l'atlas est relié après
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[3])
                GLES30.glViewport(0, i * h, w, h)
                // Ligne de l'image = ligne de l'atlas − i·h
                GLES30.glUniform1f(u(program, "y0"), (-i * h).toFloat())
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }
            val buf = ByteBuffer.allocateDirect(w * ah * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, ah, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL $err" }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return List(items.size) { i ->
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buf.position(i * w * h * 4); it.copyPixelsFromBuffer(buf) }
            }
        }

        /** Texture 3D de la LUT de [r] : cuite sur le GPU si possible, sinon calculée sur le CPU ; gardée pour les dernières recettes. */
        private fun lutOf(r: LookRenderer): Int {
            luts[r]?.let { return it }
            val t = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
            if (!(gpuBake && bake(r, t))) uploadLut(r, t)
            luts[r] = t
            return t
        }

        /**
         * Cuit la LUT de [r] dans la texture 3D [t] (RGBA16F) : une passe par tranche de bleu. Contrôlée sur trois
         * tranches contre le calcul CPU ; false (et cuisson CPU pour la suite de la séance) si elle s'en écarte.
         */
        private fun bake(r: LookRenderer, t: Int): Boolean {
            val n = LookRenderer.LUT_SIZE
            var ok = bakeInto(r, t, n)
            if (ok) ok = (maxError(r, t, n, intArrayOf(0, n / 2, n - 1), 4) ?: 1f) <= LUT_TOLERANCE
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL $err" }
            if (!ok) {
                gpuBake = false
                Log.w(TAG, "LUT cuite sur le GPU différente du calcul CPU : LUT calculée sur le CPU")
            }
            return ok
        }

        /** Rend les [n] tranches de la LUT de [r] dans [t] ; la cible de cuisson reste liée. false si elle est refusée. */
        private fun bakeInto(r: LookRenderer, t: Int, n: Int): Boolean {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, t)
            params3d()
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
            GLES30.glUseProgram(baker)
            bakeUniforms(r, n)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[2])
            GLES30.glViewport(0, 0, n, n)
            for (z in 0 until n) {
                GLES30.glFramebufferTextureLayer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, t, 0, z)
                if (z == 0 && GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) return false
                GLES30.glUniform1f(u(baker, "slice"), z.toFloat())
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }
            return true
        }

        /**
         * Écart maximal entre la LUT cuite dans [t] et [LookRenderer.color], sur les tranches [slices] (un point sur
         * [step] dans chaque sens) ; la cible de cuisson doit être liée. null si une tranche ne peut pas être relue.
         */
        private fun maxError(r: LookRenderer, t: Int, n: Int, slices: IntArray, step: Int): Float? {
            val buf = ByteBuffer.allocateDirect(n * n * 16).order(ByteOrder.nativeOrder())
            val fb = buf.asFloatBuffer()
            val out = FloatArray(3); val hsv = FloatArray(3)
            var worst = 0f
            for (z in slices) {
                GLES30.glFramebufferTextureLayer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, t, 0, z)
                buf.clear()
                GLES30.glReadPixels(0, 0, n, n, GLES30.GL_RGBA, GLES30.GL_FLOAT, buf)
                if (GLES30.glGetError() != GLES30.GL_NO_ERROR) return null
                for (y in 0 until n step step) for (x in 0 until n step step) {
                    r.color(x / (n - 1f), y / (n - 1f), z / (n - 1f), out, hsv)
                    val i = (y * n + x) * 4
                    for (c in 0..2) worst = maxOf(worst, kotlin.math.abs(fb.get(i + c) - out[c]))
                }
            }
            return worst
        }

        /** Cuisson complète de la LUT de [r] comparée point par point au calcul CPU ; null sans cible flottante. */
        fun lutError(r: LookRenderer): Float? {
            if (!floatTarget) return null
            val n = LookRenderer.LUT_SIZE
            val t = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
            try {
                if (!bakeInto(r, t, n)) return Float.MAX_VALUE
                return maxError(r, t, n, IntArray(n) { it }, 1) ?: Float.MAX_VALUE
            } finally {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glDeleteTextures(1, intArrayOf(t), 0)
            }
        }

        /** Recette de [r] en uniformes du programme de cuisson. */
        private fun bakeUniforms(r: LookRenderer, n: Int) {
            val p = r.params
            fun f(name: String, v: Float) = GLES30.glUniform1f(u(baker, name), v)
            fun v3(name: String, a: Float, b: Float, c: Float) = GLES30.glUniform3f(u(baker, name), a, b, c)
            fun rgb(name: String, c: dev.zremote.camera.Rgb) = v3(name, c.r, c.g, c.b)
            f("N", n.toFloat())
            val x = r.transfer
            f("xferOn", if (x != null) 1f else 0f)
            v3("xs", x?.get(0) ?: 1f, x?.get(1) ?: 1f, x?.get(2) ?: 1f)
            v3("xo", x?.get(3) ?: 0f, x?.get(4) ?: 0f, x?.get(5) ?: 0f)
            f("temp", p.temp); f("tint", p.tint)
            val m = p.mix
            f("mixOn", if (m != null) 1f else 0f)
            if (m != null) { v3("mixR", m[0], m[1], m[2]); v3("mixG", m[3], m[4], m[5]); v3("mixB", m[6], m[7], m[8]) }
            f("mono", p.mono); rgb("monoW", p.monoW)
            rgb("lift", p.lift); rgb("gam", p.gam); rgb("gain", p.gain)
            f("con", p.con); f("shoulder", p.shoulder); f("sat", p.sat); f("comp", p.comp)
            f("hueOn", if (p.hueOn) 1f else 0f)
            GLES30.glUniform1fv(u(baker, "hH"), 8, p.hH.toFloatArray(), 0)
            GLES30.glUniform1fv(u(baker, "hS"), 8, p.hS.toFloatArray(), 0)
            GLES30.glUniform1fv(u(baker, "hL"), 8, p.hL.toFloatArray(), 0)
            f("dens", p.dens); f("densB", p.densB)
            rgb("shT", p.shT); f("shA", p.shA); rgb("hiT", p.hiT); f("hiA", p.hiA); f("fade", p.fade)
        }

        /**
         * Passe réduite à [aw]×[ah] sur l'image de [slot] (largeur [w]) : image réduite (histogramme) et, si demandé,
         * calque des aides. Rend les deux tampons RGBA lus (le second null sans aide).
         */
        fun analyze(slot: Int, w: Int, aw: Int, ah: Int, peaking: Int?, zebra: Int?): Pair<ByteBuffer, ByteBuffer?> {
            if (aw != anW || ah != anH) {
                for (t in intArrayOf(tex[6], tex[7])) {
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t); params2d(false)
                    GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, aw, ah, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                }
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[1])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[6], 0)
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT1, GLES30.GL_TEXTURE_2D, tex[7], 0)
                GLES30.glDrawBuffers(2, intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1), 0)
                check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "FBO analyse" }
                anW = aw; anH = ah
                anSmall = ByteBuffer.allocateDirect(aw * ah * 4).order(ByteOrder.nativeOrder())
                anOver = ByteBuffer.allocateDirect(aw * ah * 4).order(ByteOrder.nativeOrder())
            }
            GLES30.glUseProgram(analysis)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[1])
            GLES30.glViewport(0, 0, aw, ah)
            bind(analysis, 0, GLES30.GL_TEXTURE_2D, texOf(slot), "img")
            GLES30.glUniform2f(u(analysis, "ares"), aw.toFloat(), ah.toFloat())
            // Niveau de mipmap ≈ réduction de la largeur d'origine à aw (moyenne, comme une mise à l'échelle)
            GLES30.glUniform1f(u(analysis, "lod"), maxOf(0f, (Math.log(w.toDouble() / aw) / Math.log(2.0)).toFloat()))
            GLES30.glUniform1f(u(analysis, "peakT"), (peaking ?: -1).toFloat())
            GLES30.glUniform1f(u(analysis, "zebT"), (zebra ?: -1).toFloat())
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            val small = anSmall!!; small.clear()
            GLES30.glReadBuffer(GLES30.GL_COLOR_ATTACHMENT0)
            GLES30.glReadPixels(0, 0, aw, ah, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, small)
            val over = if (peaking != null || zebra != null) anOver!!.also { o ->
                o.clear()
                GLES30.glReadBuffer(GLES30.GL_COLOR_ATTACHMENT1)
                GLES30.glReadPixels(0, 0, aw, ah, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, o)
            } else null
            GLES30.glReadBuffer(GLES30.GL_COLOR_ATTACHMENT0)
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL $err" }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return small to over
        }

        /** LUT .cube de visée en texture 3D (gardée tant que la LUT ne change pas). */
        private fun uploadCube(c: CubeLut) {
            if (c === cubeOf) return
            val n = c.size
            val d = c.values
            val bb = ByteBuffer.allocateDirect(n * n * n * 4 * 2).order(ByteOrder.nativeOrder())
            val sb = bb.asShortBuffer()
            for (i in 0 until n * n * n) { sb.putHalf(d[i * 3]); sb.putHalf(d[i * 3 + 1]); sb.putHalf(d[i * 3 + 2]); sb.putHalf(1f) }
            bb.position(0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, tex[5])
            params3d()
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, bb)
            GLES30.glUseProgram(program)
            GLES30.glUniform3f(u(program, "dmin"), c.domainMinOf(0), c.domainMinOf(1), c.domainMinOf(2))
            GLES30.glUniform3f(u(program, "dmax"), c.domainMaxOf(0), c.domainMaxOf(1), c.domainMaxOf(2))
            GLES30.glUniform1f(u(program, "cubeN"), n.toFloat())
            cubeOf = c
        }

        private fun params3d() {
            for ((k, v) in listOf(GLES30.GL_TEXTURE_MIN_FILTER to GLES30.GL_LINEAR, GLES30.GL_TEXTURE_MAG_FILTER to GLES30.GL_LINEAR,
                GLES30.GL_TEXTURE_WRAP_S to GLES30.GL_CLAMP_TO_EDGE, GLES30.GL_TEXTURE_WRAP_T to GLES30.GL_CLAMP_TO_EDGE, GLES30.GL_TEXTURE_WRAP_R to GLES30.GL_CLAMP_TO_EDGE))
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, k, v)
        }

        /** LUT de [r] calculée sur le CPU, envoyée dans la texture 3D [t]. */
        private fun uploadLut(r: LookRenderer, t: Int) {
            val n = LookRenderer.LUT_SIZE
            val d = r.lutData
            val bb = ByteBuffer.allocateDirect(n * n * n * 4 * 2).order(ByteOrder.nativeOrder())
            val sb = bb.asShortBuffer()
            for (i in 0 until n * n * n) {
                sb.putHalf(d[i * 3]); sb.putHalf(d[i * 3 + 1]); sb.putHalf(d[i * 3 + 2]); sb.putHalf(1f)
            }
            bb.position(0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, t)
            params3d()
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, bb)
        }

        /** Carte flottante ([ch] valeurs par point, rangées depuis le haut de l'image) en texture RGBA16F. */
        private fun upload2d(t: Int, m: FloatArray, w: Int, h: Int, ch: Int) {
            val bb = ByteBuffer.allocateDirect(w * h * 8).order(ByteOrder.nativeOrder())
            val sb = bb.asShortBuffer()
            for (i in 0 until w * h) for (c in 0..3) sb.putHalf(if (c < ch) m[i * ch + c] else 0f)
            bb.position(0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t); params2d(false)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, w, h, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, bb)
        }

        private fun params2d(mip: Boolean) {
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, if (mip) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }

        private fun bind(prog: Int, unit: Int, target: Int, t: Int, name: String) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(target, t)
            GLES30.glUniform1i(u(prog, name), unit)
        }

        private fun u(prog: Int, name: String) = loc.getOrPut("$prog:$name") { GLES30.glGetUniformLocation(prog, name) }

        /** Uniformes de la recette ; [lite] : mode allégé, effets de position coupés (couleurs, vignettage et cadre gardés). */
        private fun uniforms(p: LookParams, w: Int, h: Int, k: Float, time: Int, grainScale: Float, leak: Boolean, mottle: Boolean, lite: Boolean) {
            fun f(n: String, v: Float) = GLES30.glUniform1f(u(program, n), v)
            fun fx(n: String, v: Float) = f(n, if (lite) 0f else v)
            GLES30.glUniform2f(u(program, "res"), w.toFloat(), h.toFloat())
            f("k", k); f("cell", maxOf(.5f, p.gsize * grainScale)); GLES30.glUniform1i(u(program, "seed"), time * 7919)
            fx("grain", p.grain); f("gsh", p.gsh); f("vig", p.vig); f("vigR", p.vigR); fx("halo", p.halo)
            fx("leak", if (leak) p.leak else 0f); fx("mottle", if (mottle) p.mottle else 0f)
            GLES30.glUniform3f(u(program, "motT"), p.motT.r, p.motT.g, p.motT.b)
            fx("clar", p.clar); fx("glow", p.glow); f("glowT", p.glowT); fx("tilt", p.tilt); f("tiltY", p.tiltY)
            f("pcA", p.pcA); f("pcH", p.pcH); f("pcW", p.pcW); f("frame2", if (p.frame == 2) 1f else 0f); f("edge", 585f / w)
        }

        private fun shader(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, it, 0) }[0]
            check(ok != 0) { "shader : " + GLES30.glGetShaderInfoLog(s) }
            return s
        }

        private fun link(vs: String, fs: String): Int {
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vs)); GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, fs))
            GLES30.glLinkProgram(p)
            val ok = IntArray(1).also { GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, it, 0) }[0]
            check(ok != 0) { "programme : " + GLES30.glGetProgramInfoLog(p) }
            return p
        }

        companion object {
            /** Emplacements d'image source : travail (vignettes, pleine définition) et visée (redessinée à la demande). */
            const val WORK = 0; const val LIVE = 1
            /** LUT gardées sur le GPU (≈ 290 ko chacune) : le carrousel entier et la recette en cours. */
            const val LUT_CACHE = 32
            /** Écart toléré entre LUT cuite sur le GPU et calcul CPU : 1,5 niveau sur 255. */
            const val LUT_TOLERANCE = 1.5f / 255f
        }
    }

    /** Valeur en demi-flottant (bits IEEE 754 binary16), pour les textures RGBA16F. */
    @SuppressLint("HalfFloat")
    private fun ShortBuffer.putHalf(f: Float) { put(Half.toHalf(f)) }

    /**
     * Passe réduite des aides (ImageAnalysis) : sortie 0 = image réduite (histogramme), sortie 1 = calque : zébras
     * (hachures sombres au-dessus de [zebT]) et focus peaking (Sobel sur la luminance 0..255, seuil [peakT]) ;
     * seuil négatif : aide éteinte.
     */
    private const val FSA = """#version 300 es
precision highp float;
uniform sampler2D img;uniform vec2 ares;uniform float lod,peakT,zebT;
layout(location=0) out vec4 small;layout(location=1) out vec4 over;
float L(ivec2 p){p=clamp(p,ivec2(0),ivec2(ares)-1);vec3 c=textureLod(img,(vec2(p)+.5)/ares,lod).rgb;
 vec3 q=floor(c*255.+.5);return floor((q.r*299.+q.g*587.+q.b*114.)/1000.);}
void main(){
 ivec2 p=ivec2(gl_FragCoord.xy);
 small=vec4(textureLod(img,(vec2(p)+.5)/ares,lod).rgb,1.);
 vec4 o=vec4(0.);
 // p.y : rangée du Bitmap (le tampon lu commence par la rangée 0), comme le calcul CPU
 if(zebT>=0.&&L(p)>=zebT&&((p.x+p.y)/4)%2==0)o=vec4(0.,0.,0.,180./255.);
 if(peakT>=0.&&p.x>0&&p.y>0&&p.x<int(ares.x)-1&&p.y<int(ares.y)-1){
  float gx=(L(p+ivec2(1,-1))+2.*L(p+ivec2(1,0))+L(p+ivec2(1,1)))-(L(p+ivec2(-1,-1))+2.*L(p+ivec2(-1,0))+L(p+ivec2(-1,1)));
  float gy=(L(p+ivec2(-1,1))+2.*L(p+ivec2(0,1))+L(p+ivec2(1,1)))-(L(p+ivec2(-1,-1))+2.*L(p+ivec2(0,-1))+L(p+ivec2(1,-1)));
  if(abs(gx)+abs(gy)>=peakT)o=vec4(1.,59./255.,48./255.,1.);}
 over=o;
}"""

    /**
     * Cuisson de la LUT : partie couleur de la chaîne, portage ligne à ligne de [LookRenderer.color] (même ordre des
     * opérations). La cible est la tranche [slice] (bleu) d'une texture 3D [N]³ : x = rouge, y = vert.
     */
    private const val FSB = """#version 300 es
precision highp float;
uniform float N,slice,xferOn,mixOn,hueOn,temp,tint,mono,con,shoulder,sat,comp,dens,densB,shA,hiA,fade;
uniform vec3 xs,xo,mixR,mixG,mixB,monoW,lift,gam,gain,shT,hiT;
uniform float hH[8],hS[8],hL[8];
out vec4 frag;
const float CEN[8]=float[8](0.,.0833,.1667,.3333,.5,.6111,.75,.8889);
float hdist(float a,float b){float d=abs(a-b);return min(d,1.-d);}
float mixf(float a,float b,float t){return a+(b-a)*t;}
float pw(float x,float y){return x<=0.?(y<=0.?1.:0.):pow(x,y);}
/* lift, gamma, gain, contraste, épaule d'une composante */
float tone(float x,float lo,float hi,float gm){float v=lo+(hi-lo)*pw(x,gm);v+=con*(smoothstep(0.,1.,v)-v);return v*(1.+shoulder)/(1.+shoulder*v);}
vec3 toHsv(vec3 c){float mx=max(c.r,max(c.g,c.b)),mn=min(c.r,min(c.g,c.b)),d=mx-mn,h;
 if(d<=1e-6)h=0.;else if(mx==c.r){h=(c.g-c.b)/d;if(h<0.)h+=6.;}else if(mx==c.g)h=(c.b-c.r)/d+2.;else h=(c.r-c.g)/d+4.;
 return vec3(h/6.,mx<=1e-6?0.:d/mx,mx);}
vec3 toRgb(float h,float s,float v){vec3 k=clamp(abs(fract(h+vec3(1.,2./3.,1./3.))*6.-3.)-1.,0.,1.);return v*(1.+(k-1.)*s);}
void main(){
 vec2 fc=floor(gl_FragCoord.xy);
 float r=fc.x/(N-1.),g=fc.y/(N-1.),b=slice/(N-1.);
 if(xferOn>.5){float l=r*.299+g*.587+b*.114;float y=l*xs.x+xo.x,cb=(b-l)*.564*xs.y+xo.y,cr=(r-l)*.713*xs.z+xo.z;
  r=y+1.403*cr;g=y-.344*cb-.714*cr;b=y+1.773*cb;}
 r*=1.+temp*.12+tint*.03;g*=1.-tint*.06;b*=1.-temp*.12+tint*.03;
 if(mixOn>.5){vec3 q=vec3(r,g,b);r=dot(mixR,q);g=dot(mixG,q);b=dot(mixB,q);}
 if(mono>0.){float y=r*monoW.r+g*monoW.g+b*monoW.b;r=mixf(r,y,mono);g=mixf(g,y,mono);b=mixf(b,y,mono);}
 vec3 c=clamp(vec3(r,g,b),0.,1.);
 c=vec3(tone(c.r,lift.r,gain.r,gam.r),tone(c.g,lift.g,gain.g,gam.g),tone(c.b,lift.b,gain.b,gam.b));
 float l=c.r*.299+c.g*.587+c.b*.114;
 c=vec3(mixf(l,c.r,sat),mixf(l,c.g,sat),mixf(l,c.b,sat));
 if(comp>0.){vec3 e=c-l;float s=sqrt(dot(e,e));float f=1./(1.+comp*s*2.5);c=l+e*f;}
 if(hueOn>.5||dens>0.||densB>0.){
  vec3 hsv=toHsv(clamp(c,0.,1.));float h=hsv.x,s=hsv.y,v=hsv.z;float amt=smoothstep(0.,.25,s);
  if(hueOn>.5){float wt=0.,dh=0.,ds=0.,dl=0.;
   for(int i=0;i<8;i++){float d=hdist(h,CEN[i])/.06;float w=exp(-d*d);wt+=w;dh+=w*hH[i];ds+=w*hS[i];dl+=w*hL[i];}
   wt=max(wt,1e-3);h=fract(h+dh/wt*.08*amt);s=clamp(s*(1.+ds/wt*amt),0.,1.);v*=1.+dl/wt*.35*amt;}
  float db=hdist(h,.61)/.07;
  v*=1.-dens*.3*smoothstep(.25,.9,s)-densB*.3*exp(-db*db)*smoothstep(.1,.6,s);
  c=toRgb(h,s,v);l=c.r*.299+c.g*.587+c.b*.114;}
 float ws=1.-smoothstep(0.,.55,l),wh=smoothstep(.45,1.,l);
 vec3 o=c+(shT-.5)*shA*ws*.7+(hiT-.5)*hiA*wh*.7;
 frag=vec4(fade+(1.-fade)*clamp(o,0.,1.),1.);
}"""

    /** Triangle couvrant toute la cible, sans attribut. */
    private const val VS = """#version 300 es
void main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(p*2.-1.,0.,1.);}"""

    /**
     * Shader de la maquette, partie position (la partie couleur est dans la LUT). Coordonnées : uv.y compté depuis le
     * haut de l'image (rangée 0 du Bitmap), comme le calcul CPU ; [y0] : première ligne de la bande rendue ; [flipY] :
     * cible d'affichage (origine en bas) ; [res] : taille de la cible, [tres] : taille de l'image lue (niveaux de flou).
     * Tuile de pleine définition : [x0], [y0] : origine de la partie rendue ; [tsc], [tof] : passage des coordonnées de
     * l'image entière à celles de la texture de la tuile (sinon 1 et 0).
     * [split] : rideau (à gauche, l'original ; ≥ 1 : original entier) ; [frame1] : cadre instantané dessiné ici.
     */
    private const val FS = """#version 300 es
precision highp float;precision highp int;precision highp sampler3D;
uniform sampler2D img,leakM,motM;uniform sampler3D lut,cube;uniform int mode;uniform vec3 dmin,dmax;uniform float cubeN;
uniform vec2 res,tres,tsc,tof;uniform float x0,y0,flipY,split,frame1,k,cell,grain,gsh,vig,vigR,halo,leak,mottle,clar,glow,glowT,tilt,tiltY,pcA,pcH,pcW,frame2,edge;
uniform vec3 motT;uniform int seed;
out vec4 frag;
float luma(vec3 c){return dot(c,vec3(.299,.587,.114));}
/* Luminance entière 0..255, comme ImageAnalysis.luma */
float luma8(vec3 c){vec3 q=floor(c*255.+.5);return floor((q.r*299.+q.g*587.+q.b*114.)/1000.);}
/* Fausses couleurs (FalseColor) : repères colorés selon la luminance en % IRE, le reste en gris atténué */
vec3 falseColor(vec3 c){float l=luma8(c),ire=l*100./255.;
 if(ire<2.5)return vec3(126.,43.,201.)/255.;if(ire<10.)return vec3(30.,91.,255.)/255.;
 if(ire>=38.&&ire<48.)return vec3(60.,194.,74.)/255.;if(ire>=52.&&ire<58.)return vec3(255.,127.,176.)/255.;
 if(ire>=93.&&ire<99.)return vec3(255.,210.,30.)/255.;if(ire>=99.)return vec3(255.,42.,42.)/255.;
 return vec3(floor(l/2.)+40.)/255.;}
vec3 rgb2hsv(vec3 c){vec4 K=vec4(0.,-1./3.,2./3.,-1.);vec4 p=mix(vec4(c.bg,K.wz),vec4(c.gb,K.xy),step(c.b,c.g));
 vec4 q=mix(vec4(p.xyw,c.r),vec4(c.r,p.yzx),step(p.x,c.r));float d=q.x-min(q.w,q.y);return vec3(abs(q.z+(q.w-q.y)/(6.*d+1e-10)),d/(q.x+1e-10),q.x);}
float hdist(float a,float b){float d=abs(a-b);return min(d,1.-d);}
float ihash(int x,int y,int s){uint h=uint(x)*374761393u+uint(y)*668265263u+uint(s)*1274126177u;h=(h^(h>>13u))*1274126177u;h=h^(h>>16u);
 return float(h&0xFFFFFFu)/16777216.;}
float gnoise(vec2 p){vec2 i=floor(p),f=p-i;ivec2 c=ivec2(i);f=f*f*(3.-2.*f);
 return mix(mix(ihash(c.x,c.y,seed),ihash(c.x+1,c.y,seed),f.x),mix(ihash(c.x,c.y+1,seed),ihash(c.x+1,c.y+1,seed),f.x),f.y);}
/* Moyenne autour de uv sur deux anneaux de 8 points (rayon r en hauteur d'image), lue dans la pyramide de mipmaps */
/* Coordonnée dans l'image entière -> coordonnée dans la texture (tuile de pleine définition ; sinon identité) */
vec2 T(vec2 u){return u*tsc+tof;}
vec3 ring(vec2 uv,float r){float lod=max(0.,log2(r*tres.y*.4));vec3 s=textureLod(img,T(uv),lod).rgb;float ax=res.y/res.x;
 for(int i=0;i<8;i++){float a=float(i)*.7854;vec2 d=vec2(cos(a)*ax,sin(a));
  s+=textureLod(img,T(uv+d*r),lod).rgb+textureLod(img,T(uv+d.yx*vec2(ax,1./ax)*r*.5),lod).rgb;}
 return s/17.;}
void main(){
 vec2 fc=floor(gl_FragCoord.xy);
 vec2 px=vec2(x0+fc.x,flipY>.5?res.y-1.-fc.y:y0+fc.y);
 vec2 uv=(px+.5)/res;
 vec3 o=texture(img,T(uv)).rgb;
 // Sans look, rideau (l'original à gauche) ou appui long : l'image telle quelle
 if(mode<0||(split>=0.&&uv.x<split)){frag=vec4(o,1.);return;}
 if(mode==1){frag=vec4(falseColor(o),1.);return;}
 if(mode==2){vec3 t=clamp((o-dmin)/(dmax-dmin),0.,1.);frag=vec4(clamp(texture(cube,t*((cubeN-1.)/cubeN)+.5/cubeN).rgb,0.,1.),1.);return;}
 // Cadre instantané (visée) : l'image au look réduite dans le tirage, bord bas plus large
 vec2 suv=uv;float inF=1.;
 if(frame1>.5){vec2 lo=vec2(.045),hi=vec2(.955,.85);
  inF=step(lo.x,uv.x)*step(uv.x,hi.x)*step(lo.y,uv.y)*step(uv.y,hi.y);suv=clamp((uv-lo)/(hi-lo),0.,1.);}
 vec3 so=frame1>.5?texture(img,T(suv)).rgb:o,src=so;
 // Miniature : flou croissant au-dessus et au-dessous d'une bande nette
 if(tilt>0.){float r=tilt*.045*smoothstep(.05,.38,abs(suv.y-tiltY));if(r>.0004)src=ring(suv,r);}
 // Clarté négative : diffusion, l'image entière se mêle à sa version floue (flou artistique)
 vec3 soft=clar<0.?ring(suv,.02):src;if(clar<0.)src=mix(src,soft,min(-clar*1.1,.9));
 vec3 c=texture(lut,clamp(src,0.,1.)*(32./33.)+.5/33.).rgb;
 // Clarté : contraste local des tons moyens (négatif : adoucit)
 if(clar>0.){float yb=luma(ring(suv,.014)),yo=luma(src);c+=(yo-yb)*clar*1.8*(1.-abs(yo*2.-1.)*.6);}
 // Lueur : les hautes lumières diffusent largement, en blanc (seuil glowT)
 if(glow>0.){vec3 g=max(ring(suv,.025)-glowT,0.)*.5+max(ring(suv,.06)-glowT,0.)*.5;c=1.-(1.-c)*(1.-clamp(g/max(1.-glowT,.01)*glow*1.4,0.,1.));}
 // Film périmé : voile irrégulier teinté, fixe sur l'image
 if(mottle>0.)c+=texture(motM,suv).r*mottle*.5*mix(vec3(1.),motT*2.,.7);
 if(halo>0.){float lod=max(0.,log2(.025*tres.y*.25));vec3 b=vec3(0.);
  for(int i=0;i<12;i++){float a=float(i)*.5236;vec2 d=vec2(cos(a)*res.y/res.x,sin(a))*.025;b+=max(textureLod(img,T(suv+d),lod).rgb-.7,0.);}
  c+=b/12.*halo*vec3(5.2,2.2,1.2);}
 if(leak>0.){vec3 L=clamp(texture(leakM,suv).rgb*leak,0.,1.);float m=max(L.r,max(L.g,L.b));
  c=1.-(1.-c)*(1.-L);c=mix(c,c*L/max(m,.001),m*.5);}  // la lumière parasite voile aussi les autres couches
 if(grain>0.){float n=gnoise(px/cell)-.5;float l=clamp(luma(c),0.,1.);c+=n*grain*2.*mix(.35+l*(1.-l)*2.6,.25+1.15*(1.-l),gsh);}
 // Couleur partielle : seule la teinte choisie (dans l'original) garde sa couleur
 if(pcA>0.){vec3 hs=rgb2hsv(so);float keep=(1.-smoothstep(pcW*.55,pcW,hdist(hs.x,pcH)))*smoothstep(.1,.25,hs.y);c=mix(c,vec3(luma(c)),pcA*(1.-keep));}
 if(vig>0.){float d=length((suv-.5)*vec2(1.,res.y/res.x*1.2))*1.6;c*=1.-vig*smoothstep(vigR,vigR+.6,d);}
 c=mix(so,clamp(c,0.,1.),k);
 if(frame1>.5)c=mix(mix(o,vec3(.95,.94,.9),k),c,inF);
 if(frame2>.5){vec2 e=min(px+.5,res-px-.5);c=mix(c,vec3(.02),(1.-smoothstep(4.,9.,min(e.x,e.y)*edge))*k);}
 frag=vec4(c,1.);
}"""
}
