package br.com.kakatecnologias.home3d

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import kotlin.math.abs
import kotlin.math.sin

internal const val IVORY = 0xFFF8ECD6.toInt()
internal const val CYAN = 0xFF5FDCFF.toInt()

/** Os oito painéis da arte: posição dos cantos (grade 960 x 540) no sentido horário. */
internal enum class Panel(
    val title: String,
    val subtitle: String?,
    val row: Int,
    val column: Int,
    val corners: FloatArray,
) {
    CINEMA("Aflix", "Assistir agora", 0, 0, floatArrayOf(30f, 118f, 224f, 149f, 224f, 273f, 30f, 270f)),
    LIVE_TV("Canais e\nentradas", null, 0, 1, floatArrayOf(250f, 165f, 353f, 180f, 353f, 278f, 250f, 276f)),
    GAMES("Play Games", null, 0, 2, floatArrayOf(365f, 181f, 447f, 193f, 447f, 278f, 365f, 277f)),
    ADVENTURE("Aplicativos", null, 0, 3, floatArrayOf(459f, 196f, 525f, 206f, 525f, 278f, 459f, 277f)),
    MUSIC("Spotify", null, 1, 0, floatArrayOf(30f, 288f, 224f, 292f, 224f, 430f, 30f, 456f)),
    LIBRARY("Vídeos e\nmídia", null, 1, 1, floatArrayOf(250f, 295f, 353f, 297f, 353f, 395f, 250f, 411f)),
    STORE("Play Store", null, 1, 2, floatArrayOf(365f, 297f, 447f, 298f, 447f, 382f, 365f, 393f)),
    SETTINGS("Configurações", null, 1, 3, floatArrayOf(459f, 298f, 525f, 299f, 525f, 370f, 459f, 379f));

    val key = "panel:" + name.lowercase()
}

/** Base focável: aparência de botão para a acessibilidade e redesenho ao mudar o foco. */
internal abstract class CarouselFocusable(context: Context) : View(context) {
    var onFocused: () -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        defaultFocusHighlightEnabled = false
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
        if (gainFocus) onFocused()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun hasOverlappingRendering() = false
}

/** Papel de parede parado, mostrado enquanto o cenário não desenha. */
internal class CarouselBackdrop(context: Context, width: Int) : View(context) {
    private val wallpaper: Bitmap = BitmapFactory.decodeResource(
        resources,
        R.drawable.wallpaper,
        BitmapFactory.Options().apply {
            // Decodifica já na largura da tela: 8 MB em 1080p em vez de 16 MB do original.
            inScaled = true
            inDensity = SOURCE_WIDTH
            inTargetDensity = width.coerceIn(1, SOURCE_WIDTH)
        },
    ).apply { prepareToDraw() }

    private val target = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /**
     * Aproxima a fase atual enquanto o cenário ainda não desenhou, para a volta à tela não piscar o
     * pôr do sol no meio da noite. Os painéis e textos não passam por aqui.
     */
    fun tint(look: FloatArray) {
        val k = look[SkyModel.STRENGTH]
        val matrix = FloatArray(20)
        for (channel in 0..2) {
            val low = look[channel]
            val high = look[9 + channel]
            listOf(0.3f, 0.6f, 0.1f).forEachIndexed { i, luma -> matrix[channel * 5 + i] = k * (high - low) * luma }
            matrix[channel * 5 + channel] += 1f - k
            matrix[channel * 5 + 4] = k * low * 255f
        }
        matrix[18] = 1f
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Preenche a tela mantendo 16:9; em outra proporção corta as bordas, preservando o navio.
        val scale = maxOf(width / wallpaper.width.toFloat(), height / wallpaper.height.toFloat())
        val w = wallpaper.width * scale
        val h = wallpaper.height * scale
        target.set(width - w, (height - h) / 2, width.toFloat(), (height + h) / 2)
        canvas.drawBitmap(wallpaper, null, target, paint)
    }

    private companion object {
        const val SOURCE_WIDTH = 2688
    }
}

/**
 * Bloco de vidro em perspectiva, translúcido sobre o mar. O conteúdo é desenhado em um retângulo
 * plano e levado aos quatro cantos por uma homografia; nada é redesenhado enquanto o foco não muda.
 */
@SuppressLint("ViewConstructor")
internal class PanelView(context: Context, val panel: Panel, private val u: Float) :
    CarouselFocusable(context) {

    /** Nome exibido: o rótulo oficial do app quando o painel abre um app. */
    var label = panel.title
        set(value) {
            if (field == value) return
            field = value
            describe()
            cache.fill(null)
            invalidate()
        }

    /**
     * Painel pronto, sem e com foco. Formas em perspectiva são caras para a GPU redesenhar a cada
     * quadro da animação; assim o foco só copia e escala um bitmap.
     */
    private val cache = arrayOfNulls<Bitmap>(2)

    /** Retângulo da view na tela, com folga para o brilho e o reflexo. */
    val frame = RectF()

    private val flatW: Float
    private val flatH: Float
    private val matrix2 = Matrix()
    private val face = Path()
    private val side = Path()
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val sideFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = IVORY }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        color = IVORY
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setShadowLayer(3f, 0f, 1.5f, 0x80000000.toInt())
    }
    private val path = Path()
    private val rect = RectF()

    init {
        describe()
        val c = panel.corners
        val pad = PAD * u
        frame.set(
            minOf(c[0], c[6]) * u - pad,
            minOf(c[1], c[3]) * u - pad,
            maxOf(c[2], c[4]) * u + pad,
            maxOf(c[5], c[7]) * u + pad,
        )
        flatW = ((c[2] - c[0]) + (c[4] - c[6])) / 2f
        flatH = ((c[7] - c[1]) + (c[5] - c[3])) / 2f
        val target = FloatArray(8) { c[it] * u - if (it % 2 == 0) frame.left else frame.top }
        matrix2.setPolyToPoly(floatArrayOf(0f, 0f, flatW, 0f, flatW, flatH, 0f, flatH), 0, target, 0, 4)

        face.addRoundRect(0f, 0f, flatW, flatH, RADIUS, RADIUS, Path.Direction.CW)
        face.transform(matrix2)
        // Espessura do bloco, visível à esquerda e embaixo.
        side.addRoundRect(-6f, 4f, flatW - 3f, flatH + 6f, RADIUS, RADIUS, Path.Direction.CW)
        side.transform(matrix2)

        tint.shader = LinearGradient(
            0f, pad, 0f, frame.height() - pad,
            intArrayOf(0xA61B3F74.toInt(), 0x8C0A1C44.toInt(), 0x800B2450.toInt(), 0xB31A5C86.toInt()),
            floatArrayOf(0f, 0.3f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        sideFill.shader = LinearGradient(
            0f, pad, 0f, frame.height() - pad,
            intArrayOf(0x73BFF2FF, 0x40245F94, 0x8C4CC4EE.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
    }

    private fun describe() {
        contentDescription = listOfNotNull(label.replace('\n', ' '), panel.subtitle, track?.title, track?.artist)
            .joinToString(", ")
    }

    /**
     * Faixa da sessão do Spotify (somente no cartão dele): troca o ícone por barras ilustrativas e o
     * nome pelo da música. As barras andam enquanto toca, desaceleram ao pausar e não usam áudio.
     */
    var track: MusicState.Active? = null
        set(value) {
            if (field == value) return
            val redraw = field?.title != value?.title || field?.artist != value?.artist ||
                (field == null) != (value == null) || !sameArt(field?.art, value?.art)
            field = value
            if (redraw) {
                describe()
                cache.fill(null)
            }
            invalidate()
            updateTicker()
        }

    private fun sameArt(a: Bitmap?, b: Bitmap?) = a === b || a != null && b != null && a.sameAs(b)

    /** Enquanto emerge do mar, a posição é da animação de entrada. */
    var emerging = false

    /** Velocidade das barras, de 0 (paradas) a 1. */
    internal var speed = 0f
        private set
    internal var ticking = false
        private set
    private var phase = 0f
    private var drift = 0f
    private var lastFrame = 0L
    private val tick = Choreographer.FrameCallback { step(it) }

    private fun updateTicker() {
        val playing = track?.playing == true
        val onScreen = isAttachedToWindow && isShown && hasWindowFocus()
        val motion = ValueAnimator.areAnimatorsEnabled()
        // Fora da tela ou com animações reduzidas não há quadros; pausado fora da tela volta parado.
        if (!onScreen || !motion) {
            if (!playing || !motion) speed = 0f
            stopTicker()
            translationY = if (emerging) translationY else 0f
            return
        }
        if (track == null) speed = 0f
        if (!ticking && (playing || speed > 0f || isFocused)) {
            ticking = true
            lastFrame = 0L
            Choreographer.getInstance().postFrameCallback(tick)
        }
    }

    private fun stopTicker() {
        ticking = false
        Choreographer.getInstance().removeFrameCallback(tick)
    }

    private fun step(frameNanos: Long) {
        if (!ticking) return
        if (!isShown) return stopTicker()
        val seconds = if (lastFrame == 0L) FRAME_DELAY_MS / 1000f else ((frameNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = frameNanos
        val playing = track?.playing == true
        val wasMoving = speed > 0f
        speed = if (playing) minOf(1f, speed + seconds / SPEED_UP_S) else maxOf(0f, speed - seconds / SLOW_DOWN_S)
        phase += seconds * speed
        if (wasMoving || speed > 0f) invalidate()
        if (isFocused) {
            drift += seconds
            if (!emerging) translationY = sin(drift * 1.7f) * 1.3f * u
        }
        if (!playing && speed == 0f && !isFocused) {
            ticking = false
            return
        }
        Choreographer.getInstance().postFrameCallbackDelayed(tick, FRAME_DELAY_MS)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus && !emerging) translationY = 0f
        updateTicker()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateTicker()
    }

    override fun onDetachedFromWindow() {
        stopTicker()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        updateTicker()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        updateTicker()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = cache.fill(null)

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        canvas.drawBitmap(face(isFocused), 0f, 0f, copy)
        if (track != null) drawEqualizer(canvas)
    }

    /** Barras pequenas no canto da capa, desenhadas a cada quadro na mesma perspectiva. */
    private fun drawEqualizer(canvas: Canvas) {
        canvas.save()
        canvas.concat(matrix2)
        val gap = 6f
        val left = flatW - 18f - (EQ_BARS - 1) * gap
        val middle = 25f
        bars.color = SPOTIFY_GREEN
        bars.strokeWidth = 3f
        for (i in 0 until EQ_BARS) {
            val x = left + i * gap
            val wave = abs(sin(phase * (4.2f + i % 4 * 1.3f) + i * 1.7f))
            val half = 2f + 8f * wave
            canvas.drawLine(x, middle - half, x, middle + half, bars)
        }
        canvas.restore()
    }

    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    /** Gera antecipadamente as duas aparências, para a primeira navegação não engasgar. */
    fun prepare() {
        if (width == 0 || height == 0) return
        face(false)
        face(true)
    }

    private fun face(focused: Boolean): Bitmap = cache[if (focused) 1 else 0]
        ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            render(Canvas(it), focused)
            it.prepareToDraw()
            cache[if (focused) 1 else 0] = it
        }

    private val copy = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun render(canvas: Canvas, focused: Boolean) {
        canvas.drawPath(side, sideFill)
        canvas.drawPath(face, tint)

        canvas.save()
        canvas.concat(matrix2)
        drawGlass(canvas)
        if (focused) drawFocus(canvas)
        drawContent(canvas)
        if (panel == Panel.CINEMA) drawOrnaments(canvas)
        canvas.restore()
    }

    /** Borda grossa e polida, reflexo no alto e luz da água na base. */
    private fun drawGlass(canvas: Canvas) {
        rect.set(0f, 0f, flatW, flatH)
        line.shader = LinearGradient(
            0f, 0f, flatW * 0.35f, flatH,
            intArrayOf(0xF2E8FBFF.toInt(), 0x6664C8F0, 0x403C8CC8, 0xF27FE6FF.toInt()),
            floatArrayOf(0f, 0.22f, 0.7f, 1f),
            Shader.TileMode.CLAMP,
        )
        line.color = Color.WHITE
        line.strokeWidth = 1.9f
        canvas.drawRoundRect(rect, RADIUS, RADIUS, line)
        rect.inset(5f, 5f)
        line.strokeWidth = 0.7f
        line.alpha = 140
        canvas.drawRoundRect(rect, RADIUS - 4f, RADIUS - 4f, line)
        line.alpha = 255
        line.shader = null
        line.color = 0x8CFFFFFF.toInt()
        line.strokeWidth = 1.1f
        canvas.drawLine(RADIUS, 2.8f, flatW * 0.44f, 2.8f, line)
        line.color = 0x59BFF4FF
        canvas.drawLine(flatW * 0.3f, flatH - 3f, flatW - RADIUS, flatH - 3f, line)
        // Filete diagonal no canto, como luz atravessando o vidro.
        line.strokeWidth = 0.7f
        line.color = 0x40FFFFFF
        canvas.drawLine(9f, flatH * 0.3f, flatH * 0.3f, 9f, line)
        canvas.drawLine(flatW - flatH * 0.2f, flatH - 8f, flatW - 8f, flatH - flatH * 0.2f, line)
    }

    private fun drawFocus(canvas: Canvas) {
        rect.set(0f, 0f, flatW, flatH)
        for (i in GLOW_WIDTHS.indices) {
            line.color = (CYAN and 0x00FFFFFF) or (GLOW_ALPHAS[i] shl 24)
            line.strokeWidth = GLOW_WIDTHS[i]
            canvas.drawRoundRect(rect, RADIUS, RADIUS, line)
        }
        line.color = 0xFFF2FDFF.toInt()
        line.strokeWidth = 2.2f
        canvas.drawRoundRect(rect, RADIUS, RADIUS, line)
    }

    /** Rosa dos ventos e arabescos finos no lado direito do painel em foco. */
    private fun drawOrnaments(canvas: Canvas) {
        val s = minOf(flatW, flatH) / 118f
        val cx = flatW - 21 * s
        val cy = 29 * s
        line.color = 0xF0FFE7B8.toInt()
        line.strokeWidth = 1.05f
        canvas.drawCircle(cx, cy, 13 * s, line)
        canvas.drawCircle(cx, cy, 9 * s, line)
        canvas.drawCircle(cx, cy, 3 * s, line)
        canvas.save()
        for (i in 0 until 8) {
            val length = (if (i % 2 == 0) 23f else 16f) * s
            path.reset()
            path.moveTo(cx - 2.4f * s, cy - 3 * s)
            path.lineTo(cx, cy - length)
            path.lineTo(cx + 2.4f * s, cy - 3 * s)
            canvas.drawPath(path, line)
            canvas.rotate(45f, cx, cy)
        }
        canvas.restore()

        fun curl(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            path.reset()
            path.moveTo(flatW - x0 * s, y0 * s)
            path.cubicTo(flatW - x1 * s, y1 * s, flatW - x2 * s, y2 * s, flatW - x3 * s, y3 * s)
            canvas.drawPath(path, line)
        }
        curl(62f, 3f, 34f, 12f, 34f, 36f, 18f, 44f)
        curl(4f, 52f, 18f, 70f, 2f, 84f, 12f, 96f)
        val h = flatH / s
        curl(52f, h - 4, 30f, h - 16, 24f, h - 34, 4f, h - 40)
        curl(30f, h - 4, 4f, h - 6, 10f, h - 30, 22f, h - 20)
        curl(46f, h - 3, 22f, h - 30, 14f, h - 12, 4f, h - 62)
        curl(70f, 4f, 52f, 4f, 46f, 14f, 38f, 8f)
        curl(3f, 46f, 14f, 40f, 10f, 30f, 3f, 34f)
        line.strokeWidth = 0.6f
        curl(58f, h - 3, 40f, h - 6, 30f, h - 22, 16f, h - 24)
        curl(12f, h - 46, 24f, h - 40, 14f, h - 30, 9f, h - 36)
        canvas.drawLine(cx, cy, flatW - 58 * s, 3 * s, line)
        canvas.drawLine(cx, cy, flatW - 3 * s, 72 * s, line)
    }

    private fun drawContent(canvas: Canvas) {
        val cx = flatW / 2f
        val subtitle = panel.subtitle
        if (subtitle != null) {
            text.typeface = REGULAR
            text.textSize = flatH * 0.285f
            fit(label, flatW * 0.72f)
            canvas.drawText(label, cx - flatW * 0.03f, flatH * 0.50f, text)
            text.textSize = flatH * 0.135f
            canvas.drawText(subtitle, cx, flatH * 0.70f, text)
            return
        }
        track?.let {
            drawCover(canvas, it)
            return
        }
        val large = panel.column == 0
        val twoLines = '\n' in label
        val icon = minOf(flatW, flatH) * (if (large) 0.42f else if (twoLines) 0.38f else 0.45f)
        drawPictogram(canvas, cx, flatH * (if (twoLines) 0.34f else 0.42f), icon / 40f)
        drawLabel(canvas)
    }

    /** Capa real da sessão (cortada para preencher), marca, fundo das barras, faixa e artista. */
    private fun drawCover(canvas: Canvas, track: MusicState.Active) {
        rect.set(9f, 9f, flatW - 9f, flatH * 0.67f)
        val art = track.art
        cover.shader = null
        cover.color = 0xCC08152E.toInt()
        if (art != null) {
            val scale = maxOf(rect.width() / art.width, rect.height() / art.height)
            cover.shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(
                    Matrix().apply {
                        setScale(scale, scale)
                        postTranslate(rect.centerX() - art.width * scale / 2, rect.centerY() - art.height * scale / 2)
                    },
                )
            }
            cover.color = Color.BLACK
        }
        canvas.drawRoundRect(rect, RADIUS - 6f, RADIUS - 6f, cover)
        if (art == null) drawPictogram(canvas, rect.centerX(), rect.centerY(), rect.height() / 64f)
        // Fundo escuro para as barras, legíveis sobre qualquer capa.
        cover.shader = null
        cover.color = 0xB3061022.toInt()
        canvas.drawRoundRect(flatW - 25f - (EQ_BARS - 1) * 6f, 13f, flatW - 11f, 37f, 7f, 7f, cover)
        drawSpotifyMark(canvas, 27f, 27f, 12f)
        text.typeface = CONDENSED
        drawClipped(canvas, track.title, flatH * 0.145f, flatH * 0.815f)
        drawClipped(canvas, track.artist, flatH * 0.11f, flatH * 0.945f)
    }

    private fun drawSpotifyMark(canvas: Canvas, x: Float, y: Float, r: Float) {
        cover.color = SPOTIFY_GREEN
        canvas.drawCircle(x, y, r, cover)
        line.color = 0xFF06101F.toInt()
        for (i in 0..2) {
            line.strokeWidth = r * (0.19f - i * 0.035f)
            val w = r * (0.64f - i * 0.11f)
            val top = y - r * 0.38f + i * r * 0.36f
            rect.set(x - w, top, x + w, top + r * 0.7f)
            canvas.drawArc(rect, 222f, 96f, false, line)
        }
    }

    private val cover = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun drawLabel(canvas: Canvas) {
        val lines = label.split('\n')
        // Condensada: nomes longos como "Configurações" continuam legíveis nos painéis estreitos.
        text.typeface = CONDENSED
        text.textSize = if (panel.column == 0) flatH * 0.14f else flatH * 0.15f
        lines.forEach { fit(it, flatW * 0.90f) }
        val step = text.textSize * 1.08f
        var y = flatH * (if (lines.size > 1) 0.73f else 0.84f)
        for (line in lines) {
            canvas.drawText(line, flatW / 2f, y, text)
            y += step
        }
    }

    private fun drawClipped(canvas: Canvas, value: String, size: Float, y: Float) {
        text.textSize = size
        val clipped = TextUtils.ellipsize(value, text, flatW * 0.88f, TextUtils.TruncateAt.END)
        canvas.drawText(clipped, 0, clipped.length, flatW / 2f, y, text)
    }

    private fun fit(value: String, width: Float) {
        val measured = text.measureText(value)
        if (measured > width) text.textSize *= width / measured
    }

    /** Pictogramas em uma caixa de 40 x 40 centrada em (cx, cy). */
    private fun drawPictogram(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(scale, scale)
        line.color = IVORY
        line.strokeWidth = 2.4f
        path.reset()
        when (panel) {
            Panel.CINEMA -> Unit
            Panel.LIVE_TV -> {
                canvas.drawRoundRect(-17f, -13f, 17f, 11f, 2.5f, 2.5f, line)
                canvas.drawRoundRect(-21f, -9f, -17f, 4f, 1.5f, 1.5f, line)
                canvas.drawLine(0f, 11f, 0f, 16f, line)
                canvas.drawLine(-9f, 17f, 9f, 17f, line)
                canvas.drawCircle(18f, 0f, 2.2f, solid)
                canvas.drawCircle(19.5f, 5.5f, 1.6f, solid)
            }
            Panel.GAMES -> {
                path.moveTo(-9f, -11f)
                path.cubicTo(-4f, -8f, 4f, -8f, 9f, -11f)
                path.cubicTo(17f, -13f, 22f, 6f, 20f, 14f)
                path.cubicTo(18f, 20f, 12f, 14f, 7f, 7f)
                path.lineTo(-7f, 7f)
                path.cubicTo(-12f, 14f, -18f, 20f, -20f, 14f)
                path.cubicTo(-22f, 6f, -17f, -13f, -9f, -11f)
                path.close()
                canvas.drawPath(path, solid)
                sideDot(canvas, -10f, -2f, 4.6f)
                sideDot(canvas, 10f, -5f, 1.9f)
                sideDot(canvas, 14f, -1f, 1.9f)
                sideDot(canvas, 10f, 3f, 1.9f)
                sideDot(canvas, 6f, -1f, 1.9f)
            }
            Panel.ADVENTURE -> {
                // Baú, chave e faísca.
                path.moveTo(-18f, -4f)
                path.cubicTo(-18f, -17f, 6f, -17f, 6f, -4f)
                path.close()
                path.addRect(-18f, -2f, 6f, 14f, Path.Direction.CW)
                canvas.drawPath(path, line)
                canvas.drawRect(-9f, -3f, -3f, 5f, solid)
                canvas.drawLine(-13f, -13f, -13f, 14f, line)
                canvas.drawCircle(13f, 13f, 4f, line)
                canvas.drawLine(15.5f, 10f, 21f, 0f, line)
                for (i in 0 until 8) {
                    canvas.drawLine(14f, -16f, 14f, -12f, line)
                    canvas.rotate(45f, 14f, -10f)
                }
            }
            Panel.MUSIC -> {
                canvas.drawOval(-21f, 9f, -12f, 16f, solid)
                canvas.drawOval(1f, 6f, 10f, 13f, solid)
                canvas.drawLine(-13f, 12f, -13f, -17f, line)
                canvas.drawLine(9f, 9f, 9f, -8f, line)
                path.moveTo(-19f, -3f)
                path.cubicTo(-19f, -9f, -15f, -10f, -13f, -9f)
                canvas.drawPath(path, line)
                line.strokeWidth = 1.6f
                for (i in BARS.indices) {
                    val x = -8f + i * 4.2f
                    val top = -10f - BARS[i] / 2f
                    canvas.drawLine(x, top, x, top + BARS[i], line)
                }
            }
            Panel.LIBRARY -> {
                canvas.drawRoundRect(-19f, -16f, 11f, 10f, 3f, 3f, line)
                canvas.drawRoundRect(-13f, -9f, 19f, 17f, 3f, 3f, solid)
                path.moveTo(-1f, -3f)
                path.lineTo(9f, 4f)
                path.lineTo(-1f, 11f)
                path.close()
                canvas.drawPath(path, sideDotPaint)
            }
            Panel.STORE -> {
                path.moveTo(-13f, -8f)
                path.lineTo(13f, -8f)
                path.lineTo(16f, 18f)
                path.lineTo(-16f, 18f)
                path.close()
                canvas.drawPath(path, solid)
                canvas.drawArc(-7f, -18f, 7f, 2f, 180f, 180f, false, line)
            }
            Panel.SETTINGS -> {
                for (i in 0 until 8) {
                    canvas.drawRoundRect(-3.6f, -19f, 3.6f, -10f, 1.5f, 1.5f, solid)
                    canvas.rotate(45f)
                }
                line.strokeWidth = 7f
                canvas.drawCircle(0f, 0f, 10f, line)
            }
        }
        canvas.restore()
    }

    private val sideDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4A3F3E.toInt() }

    private fun sideDot(canvas: Canvas, x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, sideDotPaint)

    private companion object {
        const val PAD = 16f
        const val RADIUS = 16f
        const val SPOTIFY_GREEN = 0xFF1ED760.toInt()
        const val EQ_BARS = 9
        const val FRAME_DELAY_MS = 24L
        const val SPEED_UP_S = 0.4f
        const val SLOW_DOWN_S = 1.2f
        val REGULAR: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        val BARS = floatArrayOf(8f, 18f, 12f, 16f, 10f, 14f, 6f)
        val GLOW_WIDTHS = floatArrayOf(20f, 13f, 8.5f, 4.5f)
        val GLOW_ALPHAS = intArrayOf(30, 56, 110, 240)
    }
}

/** Fundo de vidro em cápsula; contorno ciano quando em foco. */
internal class CapsuleDrawable(private val u: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3101E46.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x55FFFFFF
        strokeWidth = u
    }
    private val rect = RectF()

    var focused = false
        set(value) {
            field = value
            edge.color = if (value) CYAN else 0x55FFFFFF
            edge.strokeWidth = if (value) 3 * u else u
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        rect.inset(u, u)
        val radius = rect.height() / 2f
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, edge)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** Item de um seletor (fontes, biblioteca, todos os apps). */
@SuppressLint("ViewConstructor")
internal class SheetTile(context: Context, val item: HomeItem, label: String, private val u: Float) :
    CarouselFocusable(context) {

    private val rect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = IVORY
        textSize = 13 * u
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val label = TextUtils.ellipsize(label, textPaint, 118 * u, TextUtils.TruncateAt.END).toString()

    init {
        contentDescription = label
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(3 * u, 3 * u, width - 3 * u, height - 3 * u)
        paint.style = Paint.Style.FILL
        paint.color = if (isFocused) 0xE6365A72.toInt() else 0xB3282330.toInt()
        canvas.drawRoundRect(rect, 12 * u, 12 * u, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (isFocused) 3f else 1f) * u
        paint.color = if (isFocused) CYAN else 0x40FFF1DA
        canvas.drawRoundRect(rect, 12 * u, 12 * u, paint)

        val icon = item.icon
        if (icon != null) {
            val w = icon.intrinsicWidth.takeIf { it > 0 } ?: 1
            val h = icon.intrinsicHeight.takeIf { it > 0 } ?: 1
            val scale = minOf(64 * u / w, 46 * u / h)
            val cx = width / 2f
            val cy = 36 * u
            icon.setBounds(
                (cx - w * scale / 2).toInt(), (cy - h * scale / 2).toInt(),
                (cx + w * scale / 2).toInt(), (cy + h * scale / 2).toInt(),
            )
            icon.draw(canvas)
        }
        canvas.drawText(label, width / 2f, 78 * u, textPaint)
    }

    companion object {
        const val WIDTH = 132
        const val HEIGHT = 92
    }
}
