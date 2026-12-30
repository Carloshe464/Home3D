package br.com.kakatecnologias.home3d

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

internal fun TextView.style(u: Float, size: Float, color: Int = Color.WHITE, family: String = "sans-serif") {
    setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u)
    typeface = Typeface.create(family, Typeface.NORMAL)
    setTextColor(color)
    includeFontPadding = false
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
}

/** Cápsula do alto: hora local e clima. OK abre os detalhes e a troca de cidade. */
@SuppressLint("ViewConstructor")
internal class WeatherCapsule(context: Context, u: Float) : LinearLayout(context) {
    private val glass = CapsuleDrawable(u)
    private val headline = TextView(context).apply { style(u, 15f, family = "sans-serif-medium") }
    private val detail = TextView(context).apply { style(u, 10.5f, SOFT) }

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = glass
        setPadding((19 * u).toInt(), 0, (14 * u).toInt(), 0)
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        addView(
            TextClock(context).apply {
                format12Hour = "HH:mm"
                format24Hour = "HH:mm"
                style(u, 26f, family = "sans-serif-medium")
            },
        )
        addView(
            LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding((16 * u).toInt(), 0, 0, 0)
                addView(headline)
                addView(detail)
                addView(TextView(context).apply { text = OpenMeteo.ATTRIBUTION; style(u, 8.5f, SOFT) })
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    fun show(state: WeatherState, now: Long = System.currentTimeMillis()) {
        headline.text = state.headline()
        detail.text = state.detail(now)
        detail.setTextColor(if (state.failed || state.isStale(now)) WARNING else SOFT)
        contentDescription = "Clima: ${headline.text}. ${detail.text}. ${OpenMeteo.ATTRIBUTION}"
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        glass.focused = gainFocus
    }

    private companion object {
        const val SOFT = 0xFFD8D2E4.toInt()
        const val WARNING = 0xFFFFD08A.toInt()
    }
}

/** Botão desenhado da barra de música; [command] nulo é o convite para liberar o acesso. */
@SuppressLint("ViewConstructor")
internal class MediaButton(context: Context, val command: MediaCommand?, private val u: Float) :
    CarouselFocusable(context) {

    var playing = false
        set(value) {
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(2 * u, 2 * u, width - 2 * u, height - 2 * u)
        paint.style = Paint.Style.FILL
        paint.color = if (isFocused) 0xE6365A72.toInt() else 0x66282330
        canvas.drawRoundRect(rect, 10 * u, 10 * u, paint)
        if (isFocused) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * u
            paint.color = CYAN
            canvas.drawRoundRect(rect, 10 * u, 10 * u, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = IVORY
        paint.alpha = if (isEnabled) 255 else 70
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(u, u)
        path.reset()
        when (command) {
            MediaCommand.PREVIOUS -> {
                canvas.drawRect(-7f, -6f, -5f, 6f, paint)
                triangle(7f, -5f)
            }
            MediaCommand.NEXT -> {
                canvas.drawRect(5f, -6f, 7f, 6f, paint)
                triangle(-7f, 5f)
            }
            MediaCommand.PLAY_PAUSE -> if (playing) {
                canvas.drawRect(-5f, -6f, -1.5f, 6f, paint)
                canvas.drawRect(1.5f, -6f, 5f, 6f, paint)
            } else {
                triangle(-4f, 7f)
            }
            null -> {
                paint.textSize = 12f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText("Ativar", 0f, 4f, paint)
            }
        }
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun triangle(base: Float, tip: Float) {
        path.moveTo(base, -6f)
        path.lineTo(tip, 0f)
        path.lineTo(base, 6f)
        path.close()
    }
}

/** Faixa e artista do Spotify com anterior, tocar/pausar e próxima. */
@SuppressLint("ViewConstructor")
internal class MusicBar(context: Context, u: Float) : LinearLayout(context) {
    var onCommand: (MediaCommand) -> Unit = {}
    var onSetup: () -> Unit = {}

    private val title = TextView(context).apply { style(u, 13f) }
    private val artist = TextView(context).apply { style(u, 10.5f, 0xFFD8D2E4.toInt()) }
    private val setup = MediaButton(context, null, u)
    private val controls = MediaCommand.entries.map { MediaButton(context, it, u) }
    private val buttons = controls + setup

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = CapsuleDrawable(u)
        setPadding((16 * u).toInt(), 0, (8 * u).toInt(), 0)
        addView(
            LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title)
                addView(artist)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
        controls.forEach { button ->
            button.contentDescription = when (button.command) {
                MediaCommand.PREVIOUS -> "Faixa anterior do Spotify"
                MediaCommand.NEXT -> "Próxima faixa do Spotify"
                else -> "Tocar ou pausar o Spotify"
            }
            button.setOnClickListener { button.command?.let(onCommand) }
            addView(button, LayoutParams((38 * u).toInt(), (30 * u).toInt()))
        }
        setup.contentDescription = "Ativar faixa e controles do Spotify"
        setup.setOnClickListener { onSetup() }
        addView(setup, LayoutParams((64 * u).toInt(), (30 * u).toInt()))
        show(MusicState.Inactive)
    }

    /** Botões que aceitam foco agora, da esquerda para a direita. */
    fun targets(): List<View> = buttons.filter { it.visibility == VISIBLE && it.isEnabled }

    fun show(state: MusicState) {
        val active = state as? MusicState.Active
        title.text = when (state) {
            MusicState.NoAccess -> "Spotify · faixa e controles desativados"
            MusicState.Inactive -> "Spotify inativo · abra o app para tocar"
            is MusicState.Active -> state.title
        }
        artist.text = active?.let {
            listOf(it.artist, if (it.playing) "" else "pausado").filter(String::isNotBlank).joinToString(" · ")
        }.orEmpty()
        artist.visibility = if (artist.text.isEmpty()) GONE else VISIBLE
        setup.visibility = if (state == MusicState.NoAccess) VISIBLE else GONE
        controls.forEach { button ->
            button.visibility = if (active != null) VISIBLE else GONE
            button.isEnabled = active != null && button.command in active.commands
            button.playing = active?.playing == true
        }
    }
}
