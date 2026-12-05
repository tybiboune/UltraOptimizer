package dev.zremote.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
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
 * maquette docs/maquettes/looks.html, la partie couleur lue dans la LUT 3D de [LookRenderer] (texture 3D, calculée
 * seulement quand la recette change), les flous (miniature, clarté, lueur, halo) lus dans les mipmaps de l'image,
 * fuite et voile dans des textures calculées une fois. Grain : même tirage entier que le calcul CPU.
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
        e.scene = Engine.Scene(mode, look, cube, k, time, grainScale / w)
        val displayed = e.drawWindow()
        val frame = when {
            mode == NONE -> null
            displayed -> e.readBitmap(Engine.LIVE, aw, ah, look, mode, cube, k, time, grainScale * aw / w)
            else -> e.readBitmap(Engine.LIVE, w, h, look, mode, cube, k, time, grainScale)
        }
        val (small, over) = e.analyze(Engine.LIVE, w, aw, ah, peaking, zebra)
        val px = IntArray(aw * ah)
        small.position(0)
        for (i in px.indices) {
            val r = small.get().toInt() and 0xFF; val g = small.get().toInt() and 0xFF; val b = small.get().toInt() and 0xFF; small.get()
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val overlay = over?.let { o -> Bitmap.createBitmap(aw, ah, Bitmap.Config.ARGB_8888).also { o.position(0); it.copyPixelsFromBuffer(o) } }
        Live(frame, overlay, px, aw, ah, displayed)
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
        class Scene(val mode: Int, val look: LookRenderer?, val cube: CubeLut?, val k: Float, val time: Int, val grainPerPx: Float)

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
        private val maxTex: Int
        private val max3d: Int
        private val loc = HashMap<String, Int>()
        // image de travail, LUT du look, fuite, voile, cible, LUT .cube, réduite, calque, image de visée
        private val tex = IntArray(9)
        private val fbo = IntArray(2)
        private val srcW = IntArray(2); private val srcH = IntArray(2)
        private var dstW = 0; private var dstH = 0
        private var anW = 0; private var anH = 0
        private var anSmall: ByteBuffer? = null; private var anOver: ByteBuffer? = null
        private var lutOf: LookRenderer? = null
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
                          split: Float, flip: Boolean, instant: Boolean) {
            GLES30.glUseProgram(program)
            val fx = if (mode == LOOK && r != null) {
                uploadLut(r)
                r.effects(w, h)?.also { fx ->
                    fx.leak?.let { if (it !== leakOf) { upload2d(tex[2], it, fx.mw, fx.mh, 3); leakOf = it } }
                    fx.mottle?.let { if (it !== motOf) { upload2d(tex[3], it, fx.ow, fx.oh, 1); motOf = it } }
                }
            } else null
            if (mode == CUBE && cube != null) uploadCube(cube)
            GLES30.glUseProgram(program)
            bind(program, 0, GLES30.GL_TEXTURE_2D, texOf(slot), "img"); bind(program, 1, GLES30.GL_TEXTURE_3D, tex[1], "lut")
            bind(program, 2, GLES30.GL_TEXTURE_2D, tex[2], "leakM"); bind(program, 3, GLES30.GL_TEXTURE_2D, tex[3], "motM")
            bind(program, 4, GLES30.GL_TEXTURE_3D, tex[5], "cube")
            GLES30.glUniform1i(u(program, "mode"), mode)
            GLES30.glUniform2f(u(program, "tres"), srcW[slot].toFloat(), srcH[slot].toFloat())
            GLES30.glUniform1f(u(program, "split"), split)
            GLES30.glUniform1f(u(program, "flipY"), if (flip) 1f else 0f)
            GLES30.glUniform1f(u(program, "frame1"), if (instant) 1f else 0f)
            GLES30.glUniform1f(u(program, "y0"), 0f)
            uniforms(r?.params ?: LookParams(), w, h, k, time, grainScale, fx?.leak != null, fx?.mottle != null)
        }

        /** Rend l'image de [slot] à [w]×[h] et la relit en Bitmap. */
        fun readBitmap(slot: Int, w: Int, h: Int, r: LookRenderer?, mode: Int, cube: CubeLut?, k: Float, time: Int, grainScale: Float): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            draw(slot, w, h, r, mode, cube, k, time, grainScale) { y, n, strip ->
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
                 sink: (y: Int, n: Int, strip: ByteBuffer) -> Unit) {
            setup(slot, w, h, r, mode, cube, k, time, grainScale, -1f, flip = false, instant = false)
            // Cible : une bande de STRIP lignes au plus, réutilisée
            val sh = min(h, STRIP)
            if (w != dstW || sh != dstH) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[4]); params2d(false)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, sh, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[4], 0)
                check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "FBO" }
                dstW = w; dstH = sh
                strip = ByteBuffer.allocateDirect(w * sh * 4).order(ByteOrder.nativeOrder())
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
            val buf = strip!!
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
                    flip = true, instant = s.mode == LOOK && s.look?.params?.frame == 1)
                GLES30.glViewport(0, 0, winW, winH)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
                check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers" }
            } finally {
                EGL14.eglMakeCurrent(display, surface, surface, context)
            }
            return true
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

        private fun uploadLut(r: LookRenderer) {
            if (r === lutOf) return
            val n = LookRenderer.LUT_SIZE
            val d = r.lutData
            val bb = ByteBuffer.allocateDirect(n * n * n * 4 * 2).order(ByteOrder.nativeOrder())
            val sb = bb.asShortBuffer()
            for (i in 0 until n * n * n) {
                sb.putHalf(d[i * 3]); sb.putHalf(d[i * 3 + 1]); sb.putHalf(d[i * 3 + 2]); sb.putHalf(1f)
            }
            bb.position(0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, tex[1])
            params3d()
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, bb)
            lutOf = r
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

        private fun uniforms(p: LookParams, w: Int, h: Int, k: Float, time: Int, grainScale: Float, leak: Boolean, mottle: Boolean) {
            fun f(n: String, v: Float) = GLES30.glUniform1f(u(program, n), v)
            GLES30.glUniform2f(u(program, "res"), w.toFloat(), h.toFloat())
            f("k", k); f("cell", maxOf(.5f, p.gsize * grainScale)); GLES30.glUniform1i(u(program, "seed"), time * 7919)
            f("grain", p.grain); f("gsh", p.gsh); f("vig", p.vig); f("vigR", p.vigR); f("halo", p.halo)
            f("leak", if (leak) p.leak else 0f); f("mottle", if (mottle) p.mottle else 0f)
            GLES30.glUniform3f(u(program, "motT"), p.motT.r, p.motT.g, p.motT.b)
            f("clar", p.clar); f("glow", p.glow); f("glowT", p.glowT); f("tilt", p.tilt); f("tiltY", p.tiltY)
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

    /** Triangle couvrant toute la cible, sans attribut. */
    private const val VS = """#version 300 es
void main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(p*2.-1.,0.,1.);}"""

    /**
     * Shader de la maquette, partie position (la partie couleur est dans la LUT). Coordonnées : uv.y compté depuis le
     * haut de l'image (rangée 0 du Bitmap), comme le calcul CPU ; [y0] : première ligne de la bande rendue ; [flipY] :
     * cible d'affichage (origine en bas) ; [res] : taille de la cible, [tres] : taille de l'image lue (niveaux de flou).
     * [split] : rideau (à gauche, l'original ; ≥ 1 : original entier) ; [frame1] : cadre instantané dessiné ici.
     */
    private const val FS = """#version 300 es
precision highp float;precision highp int;precision highp sampler3D;
uniform sampler2D img,leakM,motM;uniform sampler3D lut,cube;uniform int mode;uniform vec3 dmin,dmax;uniform float cubeN;
uniform vec2 res,tres;uniform float y0,flipY,split,frame1,k,cell,grain,gsh,vig,vigR,halo,leak,mottle,clar,glow,glowT,tilt,tiltY,pcA,pcH,pcW,frame2,edge;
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
vec3 ring(vec2 uv,float r){float lod=max(0.,log2(r*tres.y*.4));vec3 s=textureLod(img,uv,lod).rgb;float ax=res.y/res.x;
 for(int i=0;i<8;i++){float a=float(i)*.7854;vec2 d=vec2(cos(a)*ax,sin(a));
  s+=textureLod(img,uv+d*r,lod).rgb+textureLod(img,uv+d.yx*vec2(ax,1./ax)*r*.5,lod).rgb;}
 return s/17.;}
void main(){
 vec2 fc=floor(gl_FragCoord.xy);
 vec2 px=vec2(fc.x,flipY>.5?res.y-1.-fc.y:y0+fc.y);
 vec2 uv=(px+.5)/res;
 vec3 o=texture(img,uv).rgb;
 // Sans look, rideau (l'original à gauche) ou appui long : l'image telle quelle
 if(mode<0||(split>=0.&&uv.x<split)){frag=vec4(o,1.);return;}
 if(mode==1){frag=vec4(falseColor(o),1.);return;}
 if(mode==2){vec3 t=clamp((o-dmin)/(dmax-dmin),0.,1.);frag=vec4(clamp(texture(cube,t*((cubeN-1.)/cubeN)+.5/cubeN).rgb,0.,1.),1.);return;}
 // Cadre instantané (visée) : l'image au look réduite dans le tirage, bord bas plus large
 vec2 suv=uv;float inF=1.;
 if(frame1>.5){vec2 lo=vec2(.045),hi=vec2(.955,.85);
  inF=step(lo.x,uv.x)*step(uv.x,hi.x)*step(lo.y,uv.y)*step(uv.y,hi.y);suv=clamp((uv-lo)/(hi-lo),0.,1.);}
 vec3 so=frame1>.5?texture(img,suv).rgb:o,src=so;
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
  for(int i=0;i<12;i++){float a=float(i)*.5236;vec2 d=vec2(cos(a)*res.y/res.x,sin(a))*.025;b+=max(textureLod(img,suv+d,lod).rgb-.7,0.);}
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
