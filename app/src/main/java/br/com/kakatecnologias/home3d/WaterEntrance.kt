package br.com.kakatecnologias.home3d

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.Choreographer
import android.view.View
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/**
 * Entrada dos blocos: começam submersos, recortados pela superfície do mar, e atravessam-na —
 * primeiro a fileira de cima (Aflix à frente), depois a de baixo (Spotify). O spray e a espuma
 * ficam na superfície; com o bloco só sobem fios e gotas que caem de volta. Depois nada mais é
 * desenhado. Não recebe foco nem teclas; o controle continua valendo durante a entrada.
 */
@SuppressLint("ViewConstructor")
internal class WaterEntrance(context: Context, private val panels: List<PanelView>, private val u: Float) :
    View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val shape = Path()
    private val clip = Rect()
    private var originX = 0
    private var originY = 0
    private var startNanos = 0L
    private var elapsed = 0f
    var running = false
        private set
    private val tick = Choreographer.FrameCallback { step(it) }

    /** Sorteio fixo por bloco: cada jato, fio e gota tem posição, tamanho e instante próprios. */
    private val seeds = Random(23).let { random ->
        List(panels.size) { List(DROPS) { FloatArray(5) { random.nextFloat() } } }
    }

    fun origin(x: Int, y: Int) {
        originX = x
        originY = y
    }

    fun start() {
        finish()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        running = true
        startNanos = 0L
        elapsed = 0f
        panels.forEach { it.emerging = true }
        apply()
        Choreographer.getInstance().postFrameCallback(tick)
    }

    /** Deixa os blocos no lugar definitivo. */
    fun finish() {
        Choreographer.getInstance().removeFrameCallback(tick)
        running = false
        panels.forEach {
            it.emerging = false
            it.translationY = 0f
            it.clipBounds = null
        }
        invalidate()
    }

    private fun step(frameNanos: Long) {
        if (!running) return
        if (startNanos == 0L) startNanos = frameNanos
        elapsed = (frameNanos - startNanos) / 1e9f
        if (elapsed >= TOTAL_S) return finish()
        apply()
        Choreographer.getInstance().postFrameCallback(tick)
    }

    private fun delay(view: PanelView) = view.panel.row * SECOND_ROW_S + view.panel.column * 0.11f

    private fun duration(view: PanelView) = if (view.panel.row == 0) 1.1f else 0.75f

    /**
     * Onde o bloco rompe o mar, em unidades da grade. A fileira de baixo rompe na própria base de
     * repouso; a de cima, um pouco antes (mais ao fundo na perspectiva), como no vídeo.
     */
    private fun waterline(view: PanelView): Float {
        val below = panels[4 + view.panel.column].panel.corners
        val base = maxOf(below[5], below[7])
        return if (view.panel.row == 0) base - 42f else base
    }

    private fun apply() {
        for (view in panels) {
            val t = ((elapsed - delay(view)) / duration(view)).coerceIn(0f, 1f)
            val surface = waterline(view) * u - view.frame.top
            // No início o topo do quadro (com o brilho) está exatamente na superfície.
            view.translationY = (1f - t * t * (3 - 2 * t)) * surface
            if (t >= 1f) {
                view.clipBounds = null
                continue
            }
            // O recorte é em coordenadas do bloco, que podem estar ampliadas pelo foco.
            val local = view.pivotY + (surface - view.translationY - view.pivotY) / view.scaleY
            clip.set(0, 0, view.frame.width().toInt(), if (t <= 0f) 0 else maxOf(0f, local).toInt())
            view.clipBounds = clip
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!running) return
        for ((index, view) in panels.withIndex()) {
            val age = elapsed - delay(view)
            if (age < -GLOW_S) continue
            val c = view.panel.corners
            val left = originX + c[0] * u
            val width = (c[2] - c[0]) * u
            val sea = originY + waterline(view) * u
            val seed = seeds[index]
            if (age < 0.2f) glow(canvas, left, width, sea, 1f - kotlin.math.abs(age + 0.05f) / 0.3f)
            if (age <= 0f) continue
            trail(canvas, view, seed, left, width, sea, age)
            foam(canvas, seed, left, width, sea, age)
            spray(canvas, seed, left, width, sea, age)
        }
    }

    /** Claridade sob a água logo antes de o bloco romper a superfície. */
    private fun glow(canvas: Canvas, left: Float, width: Float, sea: Float, strength: Float) {
        if (strength <= 0f) return
        paint.style = Paint.Style.FILL
        paint.color = 0x3FD7E0
        for (i in 1..3) {
            paint.alpha = (26 * strength).toInt()
            val grow = width * 0.09f * i
            canvas.drawOval(left + width * 0.2f - grow, sea - 3 * u * i, left + width * 0.8f + grow, sea + 5 * u * i, paint)
        }
    }

    /** Fios irregulares e gotas soltas que escorrem da base do bloco de volta ao mar. */
    private fun trail(
        canvas: Canvas, view: PanelView, seed: List<FloatArray>, left: Float, width: Float, sea: Float, age: Float,
    ) {
        val c = view.panel.corners
        val bottom = originY + maxOf(c[5], c[7]) * u + view.translationY - 2 * u
        val gap = sea - bottom
        if (gap <= 2 * u) return
        val after = ((age - duration(view) * 0.55f) / 0.8f).coerceIn(0f, 1f)
        paint.style = Paint.Style.STROKE
        paint.color = 0xC8ECFF
        val threads = if (view.panel.column == 0) 6 else 3
        for (i in 0 until threads) {
            val s = seed[i]
            val x = left + width * (0.06f + 0.88f * ((i + s[0]) / threads))
            // Cada fio se rompe em um momento e a um comprimento diferente.
            val length = minOf(gap, (20 + 130 * s[1] * s[1]) * u) * (1f - minOf(1f, after * (0.8f + s[2])))
            if (length < 3 * u) continue
            val sway = (s[3] - 0.5f) * 9 * u
            shape.rewind()
            shape.moveTo(x, bottom)
            shape.cubicTo(x + sway, bottom + length * 0.3f, x - sway * 0.7f, bottom + length * 0.65f, x + sway * 0.3f, bottom + length)
            paint.alpha = (165 * (1f - after)).toInt()
            paint.strokeWidth = (1.4f + 5f * s[4] * s[4]) * u
            canvas.drawPath(shape, paint)
            paint.strokeWidth = paint.strokeWidth * 0.35f
            paint.alpha = (230 * (1f - after)).toInt()
            canvas.drawPath(shape, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xE4F7FF
        for (i in 0 until 16) {
            val s = seed[DROPS - 1 - i]
            val fall = age - duration(view) * (0.25f + 0.9f * s[1])
            if (fall <= 0f) continue
            val y = bottom + 260 * u * fall * fall
            if (y >= sea) continue
            val x = left + width * s[0]
            val r = (0.6f + 1.9f * s[2] * s[2]) * u
            paint.alpha = 200
            canvas.drawOval(x - r * 0.75f, y - r * (1f + 1.6f * minOf(1f, fall * 3)), x + r * 0.75f, y + r, paint)
        }
    }

    /** Espuma revolta na superfície, em manchas de larguras diferentes. */
    private fun foam(canvas: Canvas, seed: List<FloatArray>, left: Float, width: Float, sea: Float, age: Float) {
        val life = (1f - age / FOAM_S).coerceIn(0f, 1f) * minOf(1f, age * 7)
        if (life <= 0f) return
        paint.style = Paint.Style.FILL
        paint.color = 0xD6F1FF
        for (i in 0 until 18) {
            val s = seed[i + 8]
            val x = left + width * (-0.12f + 1.24f * s[0]) + (s[0] - 0.5f) * 24 * u * age
            val half = width * (0.03f + 0.13f * s[1] * s[1])
            val y = sea + (s[2] - 0.45f) * 9 * u
            paint.alpha = ((40 + 90 * s[3]) * life).toInt()
            canvas.drawOval(x - half, y - (1 + 3 * s[4]) * u, x + half, y + (1 + 2 * s[3]) * u, paint)
        }
    }

    /**
     * Coroa na superfície: lençol de água de borda irregular, alto nas laterais e baixo no meio
     * (não cobre o texto), com filamentos que se abrem para fora e gotas que se soltam deles.
     */
    private fun spray(canvas: Canvas, seed: List<FloatArray>, left: Float, width: Float, sea: Float, age: Float) {
        val t = age / SPRAY_S
        if (t >= 1f) return
        val rise = sin(PI.toFloat() * minOf(1f, 0.1f + t * 0.9f))
        val reach = minOf(1.3f, width / (170 * u)) * u
        val fade = minOf(1f, (1f - t) * 1.6f)
        for (side in intArrayOf(-1, 1)) {
            val offset = if (side < 0) 0 else 13
            val edge = if (side < 0) left else left + width
            fun x(inward: Float) = edge - side * width * inward
            fun y(height: Float) = sea - height * reach * rise
            val a = seed[offset]
            val b = seed[offset + 1]
            val c = seed[offset + 2]
            val flare = side * (20 + 34 * t) * reach
            // Lençol: três cristas diferentes ligadas por curvas, sem pontas repetidas.
            shape.rewind()
            shape.moveTo(x(0.42f), sea + 3 * u)
            shape.cubicTo(x(0.3f), y(10f), x(0.2f), y(8f + 18 * a[0]), x(0.14f), y(34f + 26 * a[1]))
            shape.cubicTo(x(0.11f), y(20f), x(0.07f), y(24f + 12 * a[2]), x(0.02f) + flare * 0.4f, y(66f + 34 * b[0]))
            shape.cubicTo(x(0.03f), y(44f), edge + flare * 0.1f, y(36f), edge + flare * (0.9f + 0.5f * b[1]), y(78f + 40 * b[2]))
            shape.cubicTo(edge + flare * 0.5f, y(48f), edge + flare * 0.5f, y(30f), edge + flare * 1.7f, y(26f + 26 * c[0]))
            shape.cubicTo(edge + flare * 0.8f, y(18f), edge + flare * 0.6f, y(6f), edge + flare * 0.9f, sea + 4 * u)
            shape.close()
            paint.style = Paint.Style.FILL
            paint.color = 0xBDE6FF
            paint.alpha = (125 * fade).toInt()
            canvas.drawPath(shape, paint)
            // Borda clara do lençol, como a luz pegando na água.
            paint.style = Paint.Style.STROKE
            paint.color = 0xF2FCFF
            paint.strokeWidth = 1.3f * u
            paint.alpha = (190 * fade).toInt()
            canvas.drawPath(shape, paint)

            for (i in 3 until 13) {
                val f = seed[offset + i]
                val inward = f[0] * f[0] * 0.3f
                val from = x(inward)
                val height = 34 + 96 * f[1] * f[1]
                val tipX = from + side * (8 + 74 * f[2]) * reach * (0.35f + t)
                val tipY = y(height) + 34 * reach * t * t * f[3]
                shape.rewind()
                shape.moveTo(from, y(8f * f[3]))
                shape.quadTo(from + side * 14 * reach * f[4], y(height * (0.85f + 0.4f * f[3])), tipX, tipY)
                paint.style = Paint.Style.STROKE
                paint.color = 0xDDF4FF
                paint.strokeWidth = (0.8f + 3.4f * f[4] * f[4]) * reach * (1f - 0.6f * t)
                paint.alpha = ((120 + 90 * f[3]) * fade).toInt()
                canvas.drawPath(shape, paint)
                paint.style = Paint.Style.FILL
                paint.color = 0xF4FDFF
                paint.alpha = (235 * fade).toInt()
                val away = 6 + 30 * t * f[4]
                canvas.drawCircle(tipX + side * away * reach * f[1], tipY - away * reach * f[3], (0.6f + 2.6f * f[2] * f[3]) * u, paint)
                canvas.drawCircle(tipX - side * away * reach * f[4], tipY + 50 * reach * t * t, (0.5f + 1.6f * f[0]) * u, paint)
            }
        }
        paint.style = Paint.Style.FILL
    }

    private companion object {
        const val DROPS = 26
        const val SECOND_ROW_S = 1.0f
        const val GLOW_S = 0.25f
        const val SPRAY_S = 0.95f
        const val FOAM_S = 1.3f
        const val TOTAL_S = 2.5f
    }
}
