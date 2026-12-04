package dev.zremote.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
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
import dev.zremote.camera.LookParams
import dev.zremote.camera.LookRenderer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Rendu des looks sur le GPU (OpenGL ES 3.0, contexte hors écran sur un fil dédié) : le shader de la maquette
 * docs/maquettes/looks.html, la partie couleur lue dans la LUT 3D de [LookRenderer] (texture 3D, calculée seulement
 * quand la recette change), les flous (miniature, clarté, lueur, halo) lus dans les mipmaps de l'image, fuite et voile
 * dans des textures calculées une fois. Grain : même tirage entier que le calcul CPU.
 * Pleine définition : rendu par bandes de [STRIP] lignes. Si le GPU manque (tests, contexte refusé, image plus grande
 * que les textures permises), les fonctions rendent null / false et l'appelant calcule sur le CPU.
 */
object LookGpu {
    private const val TAG = "LookGpu"
    private const val STRIP = 512

    /** Temps du dernier rendu GPU (ms), pour mesure. */
    @Volatile var lastMs = 0f
        private set

    @Volatile private var disabled = Build.FINGERPRINT == "robolectric" || Build.FINGERPRINT.isNullOrEmpty()
    private val gl by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "zremote-gl").apply { isDaemon = true } } }
    private var engine: Engine? = null

    val available get() = !disabled

    /** Version au look de [src] (laissée intacte), ou null si le GPU ne peut pas la calculer. */
    fun render(src: Bitmap, r: LookRenderer, k: Float, time: Int, grainScale: Float): Bitmap? = onGl { e ->
        val w = src.width; val h = src.height
        if (!e.fits(w, h)) return@onGl null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        e.draw(src, r, k, time, grainScale) { y, n, strip ->
            strip.position(0); strip.limit(w * n * 4)
            buf.position(y * w * 4); buf.put(strip)
        }
        buf.position(0)
        out.copyPixelsFromBuffer(buf)
        out
    }

    /** Applique le look à [bmp] (modifiable) sur place, bande par bande ; false si le GPU ne peut pas. */
    fun renderInPlace(bmp: Bitmap, r: LookRenderer, k: Float, time: Int, grainScale: Float): Boolean = onGl { e ->
        val w = bmp.width; val h = bmp.height
        if (!e.fits(w, h)) return@onGl false
        val row = IntArray(w * min(h, STRIP))
        e.draw(bmp, r, k, time, grainScale) { y, n, strip ->
            strip.position(0)
            for (i in 0 until w * n) {
                val rr = strip.get().toInt() and 0xFF; val gg = strip.get().toInt() and 0xFF; val bb = strip.get().toInt() and 0xFF; strip.get()
                row[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
            bmp.setPixels(row, 0, w, 0, y, w, n)
        }
        true
    } ?: false

    private fun <T> onGl(block: (Engine) -> T?): T? {
        if (disabled) return null
        return try {
            gl.submit(Callable {
                val e = engine ?: Engine().also { engine = it }
                val t0 = SystemClock.elapsedRealtimeNanos()
                block(e).also { lastMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6f }
            }).get()
        } catch (t: Throwable) {
            // Pas de GPU utilisable : tout repasse par le CPU, définitivement pour cette séance
            Log.w(TAG, "GPU indisponible, calcul CPU", t)
            disabled = true
            null
        }
    }

    /** État OpenGL, utilisé seulement sur le fil GL. */
    private class Engine {
        private val display: EGLDisplay
        private val context: EGLContext
        private val surface: EGLSurface
        private val program: Int
        private val maxTex: Int
        private val loc = HashMap<String, Int>()
        private val tex = IntArray(5)   // image, LUT, fuite, voile, cible
        private val fbo = IntArray(1)
        private var srcW = 0; private var srcH = 0
        private var dstW = 0; private var dstH = 0
        private var lutOf: LookRenderer? = null
        private var leakOf: FloatArray? = null
        private var motOf: FloatArray? = null
        private var strip: ByteBuffer? = null

        init {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize" }
            val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            val attr = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display, attr, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
            context = EGL14.eglCreateContext(display, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
            surface = EGL14.eglCreatePbufferSurface(display, cfgs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent" }
            program = link(VS, FS)
            maxTex = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            GLES30.glGenTextures(tex.size, tex, 0)
            GLES30.glGenFramebuffers(1, fbo, 0)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
            // Textures vides par défaut (fuite, voile) : le shader les lit même inutilisées
            for (t in intArrayOf(tex[2], tex[3])) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t); params2d(false)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 1, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(4))
            }
        }

        fun fits(w: Int, h: Int) = w in 1..maxTex && h in 1..maxTex

        fun draw(src: Bitmap, r: LookRenderer, k: Float, time: Int, grainScale: Float, sink: (y: Int, n: Int, strip: ByteBuffer) -> Unit) {
            val w = src.width; val h = src.height
            val p = r.params
            GLES30.glUseProgram(program)
            uploadSource(src)
            uploadLut(r)
            val fx = r.effects(w, h)
            fx?.leak?.let { if (it !== leakOf) { upload2d(tex[2], it, fx.mw, fx.mh, 3); leakOf = it } }
            fx?.mottle?.let { if (it !== motOf) { upload2d(tex[3], it, fx.ow, fx.oh, 1); motOf = it } }
            bind(0, GLES30.GL_TEXTURE_2D, tex[0], "img"); bind(1, GLES30.GL_TEXTURE_3D, tex[1], "lut")
            bind(2, GLES30.GL_TEXTURE_2D, tex[2], "leakM"); bind(3, GLES30.GL_TEXTURE_2D, tex[3], "motM")
            uniforms(p, w, h, k, time, grainScale, fx?.leak != null, fx?.mottle != null)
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
                GLES30.glUniform1f(u("y0"), y.toFloat())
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

        private fun uploadSource(src: Bitmap) {
            val b = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
            if (b.width != srcW || b.height != srcH) {
                params2d(true)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0)
                srcW = b.width; srcH = b.height
            } else GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, b)
            // Pyramide de flous : miniature, clarté, lueur et halo y lisent leurs moyennes
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            if (b !== src) b.recycle()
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
            for ((k, v) in listOf(GLES30.GL_TEXTURE_MIN_FILTER to GLES30.GL_LINEAR, GLES30.GL_TEXTURE_MAG_FILTER to GLES30.GL_LINEAR,
                GLES30.GL_TEXTURE_WRAP_S to GLES30.GL_CLAMP_TO_EDGE, GLES30.GL_TEXTURE_WRAP_T to GLES30.GL_CLAMP_TO_EDGE, GLES30.GL_TEXTURE_WRAP_R to GLES30.GL_CLAMP_TO_EDGE))
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, k, v)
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

        private fun bind(unit: Int, target: Int, t: Int, name: String) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(target, t)
            GLES30.glUniform1i(u(name), unit)
        }

        private fun u(name: String) = loc.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }

        private fun uniforms(p: LookParams, w: Int, h: Int, k: Float, time: Int, grainScale: Float, leak: Boolean, mottle: Boolean) {
            fun f(n: String, v: Float) = GLES30.glUniform1f(u(n), v)
            GLES30.glUniform2f(u("res"), w.toFloat(), h.toFloat())
            f("k", k); f("cell", maxOf(.5f, p.gsize * grainScale)); GLES30.glUniform1i(u("seed"), time * 7919)
            f("grain", p.grain); f("gsh", p.gsh); f("vig", p.vig); f("vigR", p.vigR); f("halo", p.halo)
            f("leak", if (leak) p.leak else 0f); f("mottle", if (mottle) p.mottle else 0f)
            GLES30.glUniform3f(u("motT"), p.motT.r, p.motT.g, p.motT.b)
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
    }

    /** Valeur en demi-flottant (bits IEEE 754 binary16), pour les textures RGBA16F. */
    @SuppressLint("HalfFloat")
    private fun ShortBuffer.putHalf(f: Float) { put(Half.toHalf(f)) }

    /** Triangle couvrant toute la cible, sans attribut. */
    private const val VS = """#version 300 es
void main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(p*2.-1.,0.,1.);}"""

    /**
     * Shader de la maquette, partie position (la partie couleur est dans la LUT). Coordonnées : uv.y compté depuis le
     * haut de l'image (rangée 0 du Bitmap), comme le calcul CPU ; [y0] : première ligne de la bande rendue.
     */
    private const val FS = """#version 300 es
precision highp float;precision highp int;precision highp sampler3D;
uniform sampler2D img,leakM,motM;uniform sampler3D lut;
uniform vec2 res;uniform float y0,k,cell,grain,gsh,vig,vigR,halo,leak,mottle,clar,glow,glowT,tilt,tiltY,pcA,pcH,pcW,frame2,edge;
uniform vec3 motT;uniform int seed;
out vec4 frag;
float luma(vec3 c){return dot(c,vec3(.299,.587,.114));}
vec3 rgb2hsv(vec3 c){vec4 K=vec4(0.,-1./3.,2./3.,-1.);vec4 p=mix(vec4(c.bg,K.wz),vec4(c.gb,K.xy),step(c.b,c.g));
 vec4 q=mix(vec4(p.xyw,c.r),vec4(c.r,p.yzx),step(p.x,c.r));float d=q.x-min(q.w,q.y);return vec3(abs(q.z+(q.w-q.y)/(6.*d+1e-10)),d/(q.x+1e-10),q.x);}
float hdist(float a,float b){float d=abs(a-b);return min(d,1.-d);}
float ihash(int x,int y,int s){uint h=uint(x)*374761393u+uint(y)*668265263u+uint(s)*1274126177u;h=(h^(h>>13u))*1274126177u;h=h^(h>>16u);
 return float(h&0xFFFFFFu)/16777216.;}
float gnoise(vec2 p){vec2 i=floor(p),f=p-i;ivec2 c=ivec2(i);f=f*f*(3.-2.*f);
 return mix(mix(ihash(c.x,c.y,seed),ihash(c.x+1,c.y,seed),f.x),mix(ihash(c.x,c.y+1,seed),ihash(c.x+1,c.y+1,seed),f.x),f.y);}
/* Moyenne autour de uv sur deux anneaux de 8 points (rayon r en hauteur d'image), lue dans la pyramide de mipmaps */
vec3 ring(vec2 uv,float r){float lod=max(0.,log2(r*res.y*.4));vec3 s=textureLod(img,uv,lod).rgb;float ax=res.y/res.x;
 for(int i=0;i<8;i++){float a=float(i)*.7854;vec2 d=vec2(cos(a)*ax,sin(a));
  s+=textureLod(img,uv+d*r,lod).rgb+textureLod(img,uv+d.yx*vec2(ax,1./ax)*r*.5,lod).rgb;}
 return s/17.;}
void main(){
 vec2 px=vec2(floor(gl_FragCoord.x),y0+floor(gl_FragCoord.y));
 vec2 uv=(px+.5)/res;
 vec3 o=textureLod(img,uv,0.).rgb,src=o;
 // Miniature : flou croissant au-dessus et au-dessous d'une bande nette
 if(tilt>0.){float r=tilt*.016*smoothstep(.05,.38,abs(uv.y-tiltY));if(r>.0004)src=ring(uv,r);}
 vec3 c=texture(lut,clamp(src,0.,1.)*(32./33.)+.5/33.).rgb;
 // Clarté : contraste local des tons moyens (négatif : adoucit)
 if(clar!=0.){float yb=luma(ring(uv,.014)),yo=luma(src);c+=(yo-yb)*clar*1.8*(1.-abs(yo*2.-1.)*.6);}
 // Lueur : les hautes lumières diffusent largement, en blanc (seuil glowT)
 if(glow>0.){vec3 g=max(ring(uv,.025)-glowT,0.)*.5+max(ring(uv,.06)-glowT,0.)*.5;c=1.-(1.-c)*(1.-clamp(g/max(1.-glowT,.01)*glow*1.4,0.,1.));}
 // Film périmé : voile irrégulier teinté, fixe sur l'image
 if(mottle>0.)c+=texture(motM,uv).r*mottle*.5*mix(vec3(1.),motT*2.,.7);
 if(halo>0.){float lod=max(0.,log2(.025*res.y*.25));vec3 b=vec3(0.);
  for(int i=0;i<12;i++){float a=float(i)*.5236;vec2 d=vec2(cos(a)*res.y/res.x,sin(a))*.025;b+=max(textureLod(img,uv+d,lod).rgb-.7,0.);}
  c+=b/12.*halo*vec3(5.2,2.2,1.2);}
 if(leak>0.){vec3 L=clamp(texture(leakM,uv).rgb*leak,0.,1.);float m=max(L.r,max(L.g,L.b));
  c=1.-(1.-c)*(1.-L);c=mix(c,c*L/max(m,.001),m*.5);}  // la lumière parasite voile aussi les autres couches
 if(grain>0.){float n=gnoise(px/cell)-.5;float l=clamp(luma(c),0.,1.);c+=n*grain*2.*mix(.35+l*(1.-l)*2.6,.25+1.15*(1.-l),gsh);}
 // Couleur partielle : seule la teinte choisie (dans l'original) garde sa couleur
 if(pcA>0.){vec3 hs=rgb2hsv(o);float keep=(1.-smoothstep(pcW*.55,pcW,hdist(hs.x,pcH)))*smoothstep(.1,.25,hs.y);c=mix(c,vec3(luma(c)),pcA*(1.-keep));}
 if(vig>0.){float d=length((uv-.5)*vec2(1.,res.y/res.x*1.2))*1.6;c*=1.-vig*smoothstep(vigR,vigR+.6,d);}
 c=mix(o,clamp(c,0.,1.),k);
 if(frame2>.5){vec2 e=min(px+.5,res-px-.5);c=mix(c,vec3(.02),(1.-smoothstep(4.,9.,min(e.x,e.y)*edge))*k);}
 frag=vec4(c,1.);
}"""
}
