package br.com.kakatecnologias.home3d

import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object TvActionIcons {

    private const val MAX_ICON_PX = 192

    private val APP_ACCENTS = intArrayOf(
        0xFF1E88E5.toInt(),
        0xFF00897B.toInt(),
        0xFF8E24AA.toInt(),
        0xFFD81B60.toInt(),
        0xFFF4511E.toInt(),
        0xFF3949AB.toInt(),
        0xFF43A047.toInt(),
        0xFF039BE5.toInt(),
        0xFF6D4C41.toInt(),
        0xFFFB8C00.toInt(),
    )

    enum class FallbackKind {
        AFLIX,
        SPOTIFY,
        YOUTUBE,
        SETTINGS,
        QUICK,
        HDMI,
        VOICE,
        APP,
    }

    fun accentForPackage(packageName: String): Int {
        val index = abs(packageName.hashCode()) % APP_ACCENTS.size
        return APP_ACCENTS[index]
    }

    fun loadPackageIcon(
        pm: PackageManager,
        packageName: String,
        resources: Resources,
    ): Drawable? {
        val app = try {
            pm.getApplicationInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        } catch (_: RuntimeException) {
            return null
        }
        return CarouselIconArt.load(pm, app, app.icon, resources)
    }

    fun loadResolveInfoIcon(
        pm: PackageManager,
        info: ResolveInfo,
        resources: Resources,
    ): Drawable? {
        val app = info.activityInfo?.applicationInfo ?: return null
        return CarouselIconArt.load(pm, app, info.iconResource, resources)
    }

    fun createFallbackIcon(
        kind: FallbackKind,
        accent: Int,
        label: String,
    ): Drawable {
        return TvActionBadgeDrawable(kind, accent, label)
    }

    /**
     * Zero-bitmap vector-style badge drawn directly on Canvas.
     */
    private class TvActionBadgeDrawable(
        private val kind: FallbackKind,
        private val accent: Int,
        private val label: String,
    ) : Drawable() {

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accent
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x40FFFFFF
        }
        private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val rect = RectF()
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val size = min(w, h)
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val half = size * 0.46f
            val radius = size * 0.22f

            rect.set(cx - half, cy - half, cx + half, cy + half)
            canvas.drawRoundRect(rect, radius, radius, bgPaint)

            ringPaint.strokeWidth = max(1.5f, size * 0.025f)
            canvas.drawRoundRect(rect, radius, radius, ringPaint)

            strokePaint.strokeWidth = max(2f, size * 0.06f)

            when (kind) {
                FallbackKind.HDMI -> drawHdmiGlyph(canvas, cx, cy, size)
                FallbackKind.VOICE -> drawMicGlyph(canvas, cx, cy, size)
                FallbackKind.SETTINGS -> drawSettingsGlyph(canvas, cx, cy, size)
                FallbackKind.QUICK -> drawQuickGlyph(canvas, cx, cy, size)
                FallbackKind.YOUTUBE -> drawPlayGlyph(canvas, cx, cy, size)
                FallbackKind.SPOTIFY -> drawWavesGlyph(canvas, cx, cy, size)
                FallbackKind.AFLIX, FallbackKind.APP -> drawMonogram(canvas, cx, cy, size)
            }
        }

        private fun drawHdmiGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val pw = size * 0.44f
            val ph = size * 0.22f
            val top = cy - size * 0.24f
            val inset = size * 0.06f
            path.reset()
            path.moveTo(cx - pw / 2f, top)
            path.lineTo(cx + pw / 2f, top)
            path.lineTo(cx + pw / 2f, top + ph * 0.65f)
            path.lineTo(cx + pw / 2f - inset, top + ph)
            path.lineTo(cx - pw / 2f + inset, top + ph)
            path.lineTo(cx - pw / 2f, top + ph * 0.65f)
            path.close()
            canvas.drawPath(path, strokePaint)

            // Port number below connector
            fgPaint.textSize = size * 0.26f
            val baseline = cy + size * 0.28f
            canvas.drawText(label.take(2), cx, baseline, fgPaint)
        }

        private fun drawMicGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val mw = size * 0.18f
            val mh = size * 0.30f
            rect.set(cx - mw / 2f, cy - size * 0.25f, cx + mw / 2f, cy - size * 0.25f + mh)
            canvas.drawRoundRect(rect, mw / 2f, mw / 2f, fgPaint)

            val arcR = size * 0.18f
            rect.set(cx - arcR, cy - size * 0.14f, cx + arcR, cy + size * 0.16f)
            canvas.drawArc(rect, 0f, 180f, false, strokePaint)

            val stemTop = cy + size * 0.16f
            val stemBottom = cy + size * 0.28f
            canvas.drawLine(cx, stemTop, cx, stemBottom, strokePaint)
            canvas.drawLine(cx - size * 0.12f, stemBottom, cx + size * 0.12f, stemBottom, strokePaint)
        }

        private fun drawSettingsGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val outerR = size * 0.20f
            val innerR = size * 0.08f
            canvas.drawCircle(cx, cy, outerR, strokePaint)
            canvas.drawCircle(cx, cy, innerR, fgPaint)
            val tickStart = outerR * 1.05f
            val tickEnd = size * 0.29f
            for (i in 0 until 8) {
                val angle = Math.toRadians(i * 45.0)
                val cos = Math.cos(angle).toFloat()
                val sin = Math.sin(angle).toFloat()
                canvas.drawLine(
                    cx + cos * tickStart,
                    cy + sin * tickStart,
                    cx + cos * tickEnd,
                    cy + sin * tickEnd,
                    strokePaint,
                )
            }
        }

        private fun drawQuickGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val left = cx - size * 0.22f
            val right = cx + size * 0.22f
            val dy = size * 0.15f
            val knobR = size * 0.055f

            val y1 = cy - dy
            val y2 = cy
            val y3 = cy + dy
            canvas.drawLine(left, y1, right, y1, strokePaint)
            canvas.drawLine(left, y2, right, y2, strokePaint)
            canvas.drawLine(left, y3, right, y3, strokePaint)

            canvas.drawCircle(cx - size * 0.08f, y1, knobR, fgPaint)
            canvas.drawCircle(cx + size * 0.10f, y2, knobR, fgPaint)
            canvas.drawCircle(cx - size * 0.02f, y3, knobR, fgPaint)
        }

        private fun drawPlayGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val r = size * 0.20f
            path.reset()
            path.moveTo(cx - r * 0.7f, cy - r)
            path.lineTo(cx + r * 1.05f, cy)
            path.lineTo(cx - r * 0.7f, cy + r)
            path.close()
            canvas.drawPath(path, fgPaint)
        }

        private fun drawWavesGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val w = size * 0.24f
            for (i in -1..1) {
                val y = cy + i * size * 0.11f
                val span = w * (1f - i * 0.12f)
                rect.set(cx - span, y - size * 0.06f, cx + span, y + size * 0.18f)
                canvas.drawArc(rect, 210f, 120f, false, strokePaint)
            }
        }

        private fun drawMonogram(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val initial = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "A"
            fgPaint.textSize = size * 0.42f
            val fm = fgPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(initial, cx, baseline, fgPaint)
        }

        override fun setAlpha(alpha: Int) {
            bgPaint.alpha = alpha
            fgPaint.alpha = alpha
            strokePaint.alpha = alpha
            ringPaint.alpha = (alpha * 0.25f).roundToInt()
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bgPaint.colorFilter = colorFilter
            fgPaint.colorFilter = colorFilter
            strokePaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun getIntrinsicWidth(): Int = MAX_ICON_PX

        override fun getIntrinsicHeight(): Int = MAX_ICON_PX
    }
}
