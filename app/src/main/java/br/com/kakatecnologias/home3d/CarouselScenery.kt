package br.com.kakatecnologias.home3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Cenário animado em um único passe de GPU: céu com nuvens à deriva, mar com ondulação e brilho,
 * navio (camada recortada) balançando e rastro de espuma, iluminados conforme [look] (ver
 * [SkyModel]). Menus e relógio ficam na janela normal e não são redesenhados. Para quando a tela
 * não está visível ou sem foco.
 */
internal class CarouselScenery(
    context: Context,
    private val look: () -> FloatArray,
    private val onFirstFrame: () -> Unit,
) : GLSurfaceView(context), GLSurfaceView.Renderer {

    /** Animações desligadas no sistema: quadro parado, sem transição, refeito a cada minuto. */
    @Volatile var still = false
        set(value) {
            if (field == value) return
            field = value
            if (running) {
                Choreographer.getInstance().removeFrameCallback(tick)
                Choreographer.getInstance().postFrameCallback(tick)
            }
        }

    private var shown: FloatArray? = null
    private var lastDraw = 0L
    private var paletteLocation = 0
    private var gradeLocation = 0
    private var effectsLocation = 0

    private var program = 0
    private var timeLocation = 0
    private var shipLocation = 0
    private var rollLocation = 0
    private var driftLocation = 0
    private var surgeLocation = 0
    private val textures = IntArray(5)
    private var firstFramePending = true
    private var running = false
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0) }

    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            requestRender()
            // 30 quadros por segundo: pula um vsync de 60 Hz.
            Choreographer.getInstance().postFrameCallbackDelayed(this, if (still) STILL_DELAY_MS else FRAME_DELAY_MS)
        }
    }

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        Choreographer.getInstance().removeFrameCallback(tick)
        if (value) {
            onResume()
            Choreographer.getInstance().postFrameCallback(tick)
        }
    }

    /** O clima mudou: no modo parado não há próximo quadro para perceber sozinho. */
    fun refresh() {
        if (running) requestRender()
    }

    override fun onDetachedFromWindow() {
        setRunning(false)
        super.onDetachedFromWindow()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glBindAttribLocation(program, 0, "position")
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            android.util.Log.e(TAG, "link: " + GLES20.glGetProgramInfoLog(program))
            program = 0
            return
        }
        GLES20.glUseProgram(program)
        timeLocation = GLES20.glGetUniformLocation(program, "time")
        shipLocation = GLES20.glGetUniformLocation(program, "shipOffset")
        rollLocation = GLES20.glGetUniformLocation(program, "roll")
        driftLocation = GLES20.glGetUniformLocation(program, "drift")
        surgeLocation = GLES20.glGetUniformLocation(program, "surge")
        paletteLocation = GLES20.glGetUniformLocation(program, "pal")
        gradeLocation = GLES20.glGetUniformLocation(program, "grade")
        effectsLocation = GLES20.glGetUniformLocation(program, "fx")

        GLES20.glGenTextures(textures.size, textures, 0)
        upload(0, decode(R.drawable.wall_back), GLES20.GL_CLAMP_TO_EDGE)
        upload(1, decode(R.drawable.ship), GLES20.GL_CLAMP_TO_EDGE)
        upload(2, noise(), GLES20.GL_REPEAT)
        upload(3, skyMask(), GLES20.GL_CLAMP_TO_EDGE)
        upload(4, lights(), GLES20.GL_CLAMP_TO_EDGE)
        listOf("back", "ship", "noise", "sky", "lights").forEachIndexed { unit, name ->
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, name), unit)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        // Toda superfície nova avisa de novo: ao voltar à tela o contexto EGL é preservado e
        // onSurfaceCreated não se repete, mas o papel de parede parado voltou a cobrir o cenário.
        firstFramePending = true
        shown = null
    }

    override fun onDrawFrame(gl: GL10?) {
        if (program == 0) return
        // Período de 720 s: todas as oscilações e rolagens são múltiplos dele, sem salto na volta.
        val uptime = SystemClock.uptimeMillis()
        val time = if (still) 0f else (uptime % PERIOD_MS) / 1000f
        sendSky(uptime)
        // Movimentos iguais para todos os pixels são calculados uma vez por quadro, na CPU.
        fun wave(k: Float, phase: Float = 0f) = sin(time * k * STEP + phase)
        val bob = 7f * wave(131f) + 2.5f * wave(212f)
        val angle = 0.0096f * wave(131f, 1.3f) + 0.0035f * wave(97f)
        val surge = -15f * wave(18f)
        GLES20.glUniform1f(timeLocation, time)
        GLES20.glUniform2f(shipLocation, surge, bob)
        GLES20.glUniform2f(rollLocation, cos(angle), sin(angle))
        GLES20.glUniform2f(driftLocation, 24f * wave(13f, 2f), 52f * wave(9f))
        GLES20.glUniform1f(surgeLocation, surge)
        for (unit in textures.indices) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[unit])
        }
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (firstFramePending) {
            firstFramePending = false
            post(onFirstFrame)
        }
    }

    /** Aproxima a aparência atual da desejada; surgindo na tela ou parado, assume de uma vez. */
    private fun sendSky(uptime: Long) {
        val target = look()
        val previous = shown
        val elapsed = uptime - lastDraw
        lastDraw = uptime
        val sky = if (previous == null || still || elapsed > SNAP_AFTER_MS) target else {
            val step = 1f - exp(-elapsed / TRANSITION_MS)
            FloatArray(target.size) { previous[it] + (target[it] - previous[it]) * step }
        }
        shown = sky
        GLES20.glUniform3fv(paletteLocation, SkyModel.COLORS, sky, 0)
        GLES20.glUniform4fv(gradeLocation, 1, sky, SkyModel.STRENGTH)
        GLES20.glUniform4fv(effectsLocation, 1, sky, SkyModel.STARS)
    }

    private fun decode(resource: Int): Bitmap = BitmapFactory.decodeResource(
        resources,
        resource,
        BitmapFactory.Options().apply {
            inScaled = true
            inDensity = 2688
            inTargetDensity = 1920
        },
    )

    private fun upload(unit: Int, bitmap: Bitmap, wrap: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[unit])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        bitmap.recycle()
    }

    /**
     * Vermelho: onde as nuvens podem se mover (sol, ilhas, horizonte e bordas ficam parados).
     * Verde: silhueta das ilhas, que recebem luz de objeto e não de céu.
     */
    private fun skyMask(): Bitmap {
        val w = 512
        val h = 288
        val pixels = IntArray(w * h)
        fun step(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3 - 2 * t)
        }
        for (j in 0 until h) for (i in 0 until w) {
            val x = (i + 0.5f) * 2688f / w
            val y = (j + 0.5f) * 1512f / h
            var free = (1 - step(880f, 1010f, y)) * step(0f, 140f, x) * (1 - step(2548f, 2688f, x)) *
                step(170f, 380f, hypot(x - 1110f, (y - 780f) * 1.2f))
            for (island in ISLANDS) {
                free *= step(1f, 1.6f, hypot((x - island[0]) / island[2], (y - island[1]) / island[3]))
            }
            pixels[j * w + i] = Color.rgb((free * 255).toInt(), 0, 0)
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        val canvas = Canvas(bitmap)
        canvas.scale(w / 2688f, h / 1512f)
        // Soma ao canal verde, sem apagar o vermelho.
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GREEN
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        for (outline in ISLAND_OUTLINES) {
            val path = Path()
            path.moveTo(outline[0], outline[1])
            for (k in 2 until outline.size step 2) path.lineTo(outline[k], outline[k + 1])
            path.close()
            canvas.drawPath(path, paint)
        }
        return bitmap
    }

    /** Janelas e lampiões do navio em 1/4 da camada dele: vermelho é o vidro, verde o halo. */
    private fun lights(): Bitmap {
        val bitmap = Bitmap.createBitmap(254, 269, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        canvas.scale(0.25f, 0.25f)
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
        val core = Paint(halo).apply { color = Color.RED }
        for ((x, y, width, height) in WINDOW_RECTS) {
            val radius = maxOf(width, height) * 1.2f
            halo.shader = RadialGradient(x, y, radius, 0xFF00A000.toInt(), Color.BLACK, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, radius, halo)
            canvas.drawRoundRect(x - width / 2, y - height / 2, x + width / 2, y + height / 2, width / 2, width / 2, core)
        }
        return bitmap
    }

    /** Ruído de valor 256 x 256 que se repete sem emendas (um canal independente por cor). */
    private fun noise(): Bitmap {
        val random = Random(7)
        val lattice = Array(3) { FloatArray(32 * 32) { random.nextFloat() } }
        val pixels = IntArray(256 * 256)
        for (y in 0 until 256) for (x in 0 until 256) {
            val gx = x / 8
            val gy = y / 8
            val fx = (x % 8) / 8f
            val fy = (y % 8) / 8f
            val sx = fx * fx * (3 - 2 * fx)
            val sy = fy * fy * (3 - 2 * fy)
            var color = 0xFF
            for (c in 0 until 3) {
                fun at(i: Int, j: Int) = lattice[c][(j % 32) * 32 + (i % 32)]
                val top = at(gx, gy) + (at(gx + 1, gy) - at(gx, gy)) * sx
                val bottom = at(gx, gy + 1) + (at(gx + 1, gy + 1) - at(gx, gy + 1)) * sx
                color = (color shl 8) or ((top + (bottom - top) * sy) * 255).toInt()
            }
            pixels[y * 256 + x] = color
        }
        return Bitmap.createBitmap(pixels, 256, 256, Bitmap.Config.ARGB_8888)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) android.util.Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(shader))
        return shader
    }

    private companion object {
        const val TAG = "Home3DScenery"
        const val PERIOD_MS = 720_000L
        const val FRAME_DELAY_MS = 24L
        const val STILL_DELAY_MS = 60_000L
        /** Constante de tempo das mudanças de clima; a do Sol é naturalmente lenta. */
        const val TRANSITION_MS = 2500f
        const val SNAP_AFTER_MS = 5_000L

        /** Centro, largura e altura em pixels de ship.webp. */
        val WINDOW_RECTS = listOf(
            // Gávea
            light(321, 283, 13, 18), light(364, 281, 17, 20), light(402, 287, 14, 18),
            // Cabine vermelha
            light(554, 749, 18, 27), light(593, 749, 18, 27), light(633, 749, 18, 27), light(674, 749, 18, 27),
            light(729, 753, 12, 21), light(762, 753, 12, 21), light(797, 756, 12, 21),
            // Convés de baixo
            light(531, 837, 16, 23), light(580, 838, 17, 23), light(631, 840, 17, 23),
            light(691, 841, 18, 23), light(749, 842, 17, 23),
            // Torre da popa e lampiões
            light(818, 677, 20, 24), light(885, 678, 28, 24), light(795, 623, 18, 22), light(967, 620, 18, 22),
        )

        fun light(x: Int, y: Int, width: Int, height: Int) =
            floatArrayOf(x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat())
        const val STEP = 0.00872664626f // 2 pi / 720

        /** Centro e raios das ilhas flutuantes (pixels da arte). */
        val ISLANDS = arrayOf(
            floatArrayOf(510f, 760f, 190f, 290f),
            floatArrayOf(255f, 850f, 105f, 190f),
            floatArrayOf(735f, 780f, 60f, 80f),
            floatArrayOf(2475f, 850f, 125f, 240f),
        )

        /** Contorno das ilhas (pixels da arte), pares x, y. */
        val ISLAND_OUTLINES = listOf(
            floatArrayOf(
                352f, 648f, 381f, 615f, 396f, 589f, 426f, 600f, 449f, 561f, 490f, 543f, 527f, 572f, 543f, 603f,
                584f, 610f, 616f, 595f, 642f, 616f, 666f, 655f, 636f, 690f, 616f, 731f, 584f, 751f, 563f, 772f,
                533f, 783f, 511f, 824f, 490f, 793f, 470f, 777f, 449f, 731f, 407f, 710f, 376f, 690f,
            ),
            floatArrayOf(
                181f, 770f, 214f, 746f, 220f, 731f, 271f, 708f, 297f, 720f, 313f, 751f, 349f, 777f, 313f, 809f,
                292f, 835f, 273f, 857f, 256f, 830f, 214f, 809f,
            ),
            floatArrayOf(698f, 767f, 731f, 741f, 773f, 764f, 757f, 788f, 731f, 819f, 710f, 793f),
            floatArrayOf(
                2400f, 762f, 2442f, 731f, 2494f, 694f, 2515f, 715f, 2546f, 741f, 2572f, 767f, 2546f, 804f,
                2494f, 835f, 2465f, 866f, 2442f, 835f, 2411f, 804f,
            ),
        )

        const val VERTEX = """
attribute vec2 position;
varying vec2 uv;
void main() {
    uv = vec2(position.x * 0.5 + 0.5, 0.5 - position.y * 0.5);
    gl_Position = vec4(position, 0.0, 1.0);
}
"""

        // Coordenadas em pixels da arte original (2688 x 1512).
        const val FRAGMENT = """
precision highp float;
varying vec2 uv;
uniform float time;
uniform vec2 shipOffset;
uniform vec2 roll;
uniform vec2 drift;
uniform float surge;
uniform sampler2D sky;
uniform sampler2D back;
uniform sampler2D ship;
uniform sampler2D noise;
uniform sampler2D lights;
uniform vec3 pal[7];  // céu alto/baixo, nuvem sombra/luz, mar fundo/claro, objetos
uniform vec4 grade;   // força da regradação, nuvens pintadas, encoberto, luzes do navio
uniform vec4 fx;      // estrelas, lua, sol, chuva

const vec3 WARM = vec3(1.0, 0.76, 0.36);
const vec2 ORB = vec2(1170.0, 350.0); // Sol alto e Lua, livre dos menus
const vec2 SIZE = vec2(2688.0, 1512.0);
const vec2 SHIP_ORIGIN = vec2(1455.0, 238.0);
const vec2 SHIP_SIZE = vec2(1016.0, 1074.0);
const vec2 PIVOT = vec2(1960.0, 1250.0);
const float HORIZON = 1040.0;
const float STEP = 0.00872664626; // 2 pi / 720

float wave(float k) { return time * k * STEP; }

float hash(vec2 c) { return fract(sin(dot(c, vec2(12.9898, 78.233))) * 43758.5453); }

// Riscos de chuva inclinados; speed * 720 é inteiro para não saltar na volta do período.
float drops(vec2 p, float width, float length, float speed) {
    float x = p.x + p.y * 0.16;
    float off = abs(fract(x / width) - 0.5) * width;
    if (off >= 1.8) return 0.0; // quase todos os pixels ficam fora de um risco
    float h = hash(vec2(floor(x / width), length));
    float y = fract(p.y / length - time * speed + h);
    return (1.0 - smoothstep(0.5, 1.8, off)) * smoothstep(0.0, 0.06, y) * (1.0 - smoothstep(0.12, 0.26, y)) * step(h, 0.7);
}

vec3 skyLight(vec2 p, vec3 art) {
    float luma = dot(art, vec3(0.3, 0.6, 0.1));
    float glare = 1.0 - smoothstep(120.0, 520.0, distance(p, vec2(1110.0, 790.0)));
    float cloud = smoothstep(0.36, 0.66, luma - 0.34 * glare) * grade.y;
    float height = p.y / HORIZON;
    vec3 open = mix(pal[0], pal[1], height * height) + (luma - 0.45) * 0.05;
    vec3 body = mix(pal[2], pal[3], smoothstep(0.45, 0.86, luma));
    vec3 color = mix(open, body, cloud);
    float land = texture2D(sky, p / SIZE).g;
    return mix(color, art * pal[6], land);
}

vec3 seaLight(vec2 p, vec3 art) {
    float luma = dot(art, vec3(0.3, 0.6, 0.1));
    vec3 color = mix(pal[4], pal[5], smoothstep(0.1, 0.95, luma));
    return mix(color, pal[1] * 0.82, (1.0 - smoothstep(HORIZON, HORIZON + 130.0, p.y)) * 0.55);
}

void main() {
    vec2 p = uv * SIZE;
    vec2 q = p;

    if (p.y < HORIZON) {
        // Nuvens: duas alturas com velocidades diferentes, limitadas pela máscara do céu.
        float free = texture2D(sky, uv).r;
        float high = clamp((700.0 - p.y) / 400.0, 0.0, 1.0);
        q.x += mix(drift.x, drift.y, high) * free;
        q.y += 6.0 * sin(p.x * 0.004 + wave(17.0)) * free;
    } else {
        // Mar: ondulação crescente com a proximidade, correndo para a popa.
        float depth = clamp((p.y - HORIZON) / 470.0, 0.0, 1.0);
        float strength = smoothstep(HORIZON, HORIZON + 45.0, p.y);
        vec2 flow = texture2D(noise, p / vec2(900.0, 260.0) - vec2(time * 36.0 / 720.0, time * 9.0 / 720.0)).rg - 0.5;
        vec2 ripple = vec2(sin(p.y * 0.12 - wave(290.0)), sin(p.x * 0.017 + p.y * 0.055 + wave(231.0)));
        q += (ripple * vec2(mix(0.7, 3.2, depth), mix(0.4, 2.0, depth)) + flow * mix(3.0, 14.0, depth)) * strength;
    }
    vec3 color = texture2D(back, q / SIZE).rgb;
    float artLuma = dot(color, vec3(0.3, 0.6, 0.1));
    bool sea = p.y > HORIZON;
    if (grade.x > 0.001) {
        color = mix(color, sea ? seaLight(p, color) : skyLight(q, color), grade.x);
    }

    if (sea) {
        float spark = texture2D(noise, p / vec2(300.0, 70.0) + vec2(time * 61.0 / 720.0, -time * 143.0 / 720.0)).b;
        float glint = smoothstep(0.62, 0.85, spark);
        color += color * glint * smoothstep(0.42, 0.8, artLuma) * 0.55 * (1.0 - 0.7 * grade.z);
        if (fx.y > 0.001) {
            // Rastro da Lua: estreito no horizonte, abrindo até a proximidade.
            float spread = 26.0 + (p.y - HORIZON) * 0.36;
            float column = 1.0 - smoothstep(0.2, 1.0, abs(q.x - ORB.x) / spread);
            color += vec3(0.62, 0.74, 0.95) * column * smoothstep(0.45, 0.72, spark) * 0.55 * fx.y;
        }
    } else {
        float open = 1.0 - smoothstep(0.3, 0.55, artLuma) * grade.y;
        if (fx.x > 0.001 && p.y < 820.0) {
            vec2 cell = floor(p / 44.0);
            float h = hash(cell);
            if (h > 0.91) {
                vec2 center = (cell + 0.2 + 0.6 * vec2(hash(cell + 3.1), hash(cell + 7.7))) * 44.0;
                float twinkle = 0.72 + 0.28 * sin(wave(150.0) + h * 90.0);
                float star = 1.0 - smoothstep(0.6, 1.8 + 16.0 * (h - 0.91), distance(p, center));
                color += vec3(0.85, 0.9, 1.0) * star * twinkle * open * fx.x * (1.0 - smoothstep(620.0, 820.0, p.y));
            }
        }
        float away = distance(p, ORB);
        if (fx.y > 0.001 && away < 420.0) {
            float disc = 1.0 - smoothstep(50.0, 53.0, away);
            float crater = texture2D(noise, p / vec2(620.0, 620.0)).g;
            float halo = 1.0 - smoothstep(30.0, 420.0, away);
            color += vec3(0.34, 0.45, 0.72) * halo * halo * halo * 0.55 * fx.y;
            color = mix(color, vec3(0.96, 0.96, 0.9) - 0.2 * smoothstep(0.3, 0.8, crater), disc * fx.y * mix(0.35, 1.0, open));
        }
        if (fx.z > 0.001 && away < 420.0) {
            float halo = 1.0 - smoothstep(20.0, 420.0, away);
            color += vec3(1.0, 0.9, 0.62) * (halo * halo * 0.4) * fx.z;
            color = mix(color, vec3(1.0, 0.98, 0.88), (1.0 - smoothstep(44.0, 58.0, away)) * fx.z);
        }
        if (grade.z > 0.001) {
            // Camada extra de nuvens quando o céu está encoberto.
            vec2 drifting = p / vec2(5200.0, 2300.0) + vec2(time * 2.0 / 720.0, 0.0);
            float n = 0.65 * texture2D(noise, drifting).r + 0.35 * texture2D(noise, drifting * 3.0).g;
            float cover = smoothstep(0.62 - 0.42 * grade.z, 0.9, n) * grade.z * (1.0 - smoothstep(880.0, HORIZON, p.y));
            vec3 overcast = mix(pal[2], pal[3], smoothstep(0.3, 0.85, n) * 0.7);
            // No pôr do sol pouco regradado a camada acompanha a arte.
            color = mix(color, overcast, cover * 0.6 * (1.0 - texture2D(sky, p / SIZE).g));
        }
    }

    // Navio: balanço, inclinação e um leve avanço, com o casco cortado na linha d'água.
    vec2 d = p - PIVOT - shipOffset;
    vec2 local = (vec2(roll.x * d.x + roll.y * d.y, roll.x * d.y - roll.y * d.x) + PIVOT - SHIP_ORIGIN) / SHIP_SIZE;
    float waterline = 1286.0 + 3.0 * sin(p.x * 0.03 - wave(520.0)) + 2.0 * sin(p.x * 0.071 + wave(347.0));
    if (local.x > 0.0 && local.x < 1.0 && local.y > 0.0 && local.y < 1.0) {
        vec4 hull = texture2D(ship, local) * (1.0 - smoothstep(waterline - 7.0, waterline + 5.0, p.y));
        vec3 lamp = texture2D(lights, local).rgb;
        float detail = dot(hull.rgb, vec3(0.3, 0.6, 0.1));
        hull.rgb *= mix(vec3(1.0), pal[6], grade.x);
        // Vidro aceso mantém os caixilhos; o halo aquece a madeira em volta.
        hull.rgb += WARM * lamp.g * 0.34 * grade.w * hull.a;
        hull.rgb = mix(hull.rgb, WARM * (0.7 + 0.6 * detail) * hull.a, lamp.r * grade.w * 0.93);
        color = hull.rgb + color * (1.0 - hull.a);
    }

    if (grade.w > 0.001 && p.y > 1275.0 && p.x > 1900.0 && p.x < 2440.0) {
        // Reflexo quente das janelas, quebrado pelas ondas.
        float broken = texture2D(noise, p / vec2(900.0, 120.0) + vec2(time * 14.0 / 720.0, -time * 70.0 / 720.0)).g;
        float sway = 14.0 * sin(p.y * 0.09 - wave(290.0));
        float column = texture2D(noise, vec2((p.x - surge + sway) / 760.0, 0.37)).r;
        float fade = smoothstep(1275.0, 1320.0, p.y) * smoothstep(1900.0, 1990.0, p.x) * (1.0 - smoothstep(2330.0, 2440.0, p.x));
        color += WARM * smoothstep(0.35, 0.85, broken) * smoothstep(0.3, 0.8, column) * fade * 0.36 * grade.w;
    }

    // Espuma: junto ao casco, na proa e no rastro atrás da popa.
    if (p.y > 1230.0 && p.y < 1400.0 && p.x > 1540.0) {
        // Duas oitavas largas: espuma macia, sem blocos da grade do ruído.
        float grain = 0.65 * texture2D(noise, p / vec2(820.0, 300.0) - vec2(time * 72.0 / 720.0, 0.0)).r
            + 0.35 * texture2D(noise, p / vec2(430.0, 170.0) - vec2(time * 151.0 / 720.0, time * 11.0 / 720.0)).g;
        float x = p.x - surge;
        float hullEdge = (1.0 - smoothstep(3.0, 17.0, abs(p.y - waterline - 4.0)))
            * smoothstep(1570.0, 1660.0, x) * (1.0 - smoothstep(2280.0, 2360.0, x));
        float behind = x - 2260.0;
        float center = 1280.0 + behind * 0.07 + 5.0 * sin(behind * 0.035 - wave(400.0));
        float spread = 14.0 + max(behind, 0.0) * 0.13;
        float wake = smoothstep(0.0, 70.0, behind) * (1.0 - smoothstep(170.0, 428.0, behind))
            * (1.0 - smoothstep(0.35, 1.0, abs(p.y - center) / spread));
        float foam = max(hullEdge * smoothstep(0.3, 0.72, grain) * 0.62, wake * smoothstep(0.32, 0.74, grain) * 0.68);
        color = mix(color, vec3(0.80, 0.91, 0.98) * mix(vec3(1.0), pal[6], grade.x), foam);
    }

    if (fx.w > 0.001) {
        float fall = drops(p, 34.0, 310.0, 2.5) + 0.7 * drops(p + 11.0, 23.0, 190.0, 3.0);
        float near = mix(0.45, 1.0, smoothstep(500.0, HORIZON, p.y));
        float rings = 0.0;
        if (p.y > HORIZON + 20.0) {
            vec2 cell = floor(p / vec2(92.0, 40.0));
            float h = hash(cell);
            if (h <= fx.w * 0.8) {
                float age = fract(time * 1.25 + h * 7.0);
                vec2 center = (cell + vec2(0.3 + 0.4 * h, 0.5)) * vec2(92.0, 40.0);
                float d = length((p - center) * vec2(1.0, 2.7));
                rings = (1.0 - smoothstep(0.5, 3.5, abs(d - 3.0 - age * 30.0))) * (1.0 - age);
            }
        }
        color += vec3(0.66, 0.74, 0.84) * (fall * near * (0.22 + 0.2 * fx.w) + rings * 0.22);
    }
    gl_FragColor = vec4(color, 1.0);
}
"""
    }
}
