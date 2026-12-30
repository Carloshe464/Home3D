package br.com.kakatecnologias.home3d

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import kotlin.math.roundToInt

/**
 * Prepara o ícone instalado para o carrossel: maior densidade disponível, somente a silhueta do
 * logotipo (sem a placa de fundo quando isso não o torna ilegível), proporção preservada.
 * Executado uma vez por carga, na thread de trabalho.
 */
internal object CarouselIconArt {
    private const val SIZE = 384
    private const val MIN_ALPHA = 12

    fun load(pm: PackageManager, app: ApplicationInfo, iconResource: Int, resources: Resources): Drawable? {
        val source = highDensity(pm, app, iconResource) ?: runCatching { pm.getApplicationIcon(app) }.getOrNull()
        ?: return null
        return try {
            BitmapDrawable(resources, render(source))
        } catch (_: RuntimeException) {
            source
        } catch (_: OutOfMemoryError) {
            source
        }
    }

    private fun highDensity(pm: PackageManager, app: ApplicationInfo, iconResource: Int): Drawable? {
        if (iconResource == 0) return null
        return runCatching {
            pm.getResourcesForApplication(app)
                .getDrawableForDensity(iconResource, DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()
    }

    fun render(source: Drawable): Bitmap {
        if (source is AdaptiveIconDrawable) {
            val foreground = source.foreground
            if (foreground != null) {
                // As camadas adaptativas medem 1,5x a área visível.
                val layer = draw(foreground, -SIZE / 4, -SIZE / 4, SIZE + SIZE / 4, SIZE + SIZE / 4)
                if (readsOnDarkBackground(layer)) return fit(layer)
                layer.recycle()
            }
        }
        val width = source.intrinsicWidth.takeIf { it > 0 } ?: SIZE
        val height = source.intrinsicHeight.takeIf { it > 0 } ?: SIZE
        val scale = SIZE.toFloat() / maxOf(width, height)
        val w = (width * scale).roundToInt()
        val h = (height * scale).roundToInt()
        val left = (SIZE - w) / 2
        val top = (SIZE - h) / 2
        val bitmap = draw(source, left, top, left + w, top + h)
        if (source !is AdaptiveIconDrawable) removeWhitePlate(bitmap, Rect(left, top, left + w, top + h))
        return fit(bitmap)
    }

    private fun draw(drawable: Drawable, left: Int, top: Int, right: Int, bottom: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val old = drawable.copyBounds()
        drawable.setBounds(left, top, right, bottom)
        drawable.draw(Canvas(bitmap))
        drawable.bounds = old
        return bitmap
    }

    private fun readsOnDarkBackground(bitmap: Bitmap): Boolean {
        var visible = 0
        var bright = 0
        for (y in 0 until SIZE step 4) for (x in 0 until SIZE step 4) {
            val color = bitmap.getPixel(x, y)
            if (Color.alpha(color) < 128) continue
            visible++
            if (maxOf(Color.red(color), Color.green(color), Color.blue(color)) > 110) bright++
        }
        return visible > 80 && bright * 3 > visible
    }

    private fun nearWhite(color: Int) =
        Color.alpha(color) > 240 && minOf(Color.red(color), Color.green(color), Color.blue(color)) >= 236

    /**
     * Ícones antigos (ex.: YouTube TV) trazem o logotipo sobre um quadrado branco. Remove somente o
     * branco ligado à borda; o branco interno do logotipo permanece.
     */
    private fun removeWhitePlate(bitmap: Bitmap, area: Rect) {
        val pixels = IntArray(SIZE * SIZE)
        bitmap.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val l = area.left.coerceIn(0, SIZE - 1) + 1
        val t = area.top.coerceIn(0, SIZE - 1) + 1
        val r = area.right.coerceIn(1, SIZE) - 2
        val b = area.bottom.coerceIn(1, SIZE) - 2
        if (r <= l || b <= t) return
        val corners = intArrayOf(t * SIZE + l, t * SIZE + r, b * SIZE + l, b * SIZE + r)
        if (!corners.all { nearWhite(pixels[it]) }) return

        val removed = BooleanArray(pixels.size)
        val stack = IntArray(pixels.size)
        var count = 0
        fun visit(index: Int) {
            if (removed[index]) return
            val color = pixels[index]
            if (!nearWhite(color) && Color.alpha(color) > 240) return
            removed[index] = true
            stack[count++] = index
        }
        corners.forEach(::visit)
        while (count > 0) {
            val index = stack[--count]
            val x = index % SIZE
            if (x > 0) visit(index - 1)
            if (x < SIZE - 1) visit(index + 1)
            if (index >= SIZE) visit(index - SIZE)
            if (index < pixels.size - SIZE) visit(index + SIZE)
        }

        // Suaviza a borda: desfaz a mistura do logotipo com o branco removido.
        val result = pixels.copyOf()
        for (i in pixels.indices) {
            if (removed[i]) {
                result[i] = 0
                continue
            }
            val x = i % SIZE
            val edge = (x > 0 && removed[i - 1]) || (x < SIZE - 1 && removed[i + 1]) ||
                (i >= SIZE && removed[i - SIZE]) || (i < pixels.size - SIZE && removed[i + SIZE])
            if (!edge) continue
            val color = pixels[i]
            val alpha = 255 - minOf(Color.red(color), Color.green(color), Color.blue(color))
            if (alpha >= 250) continue
            fun channel(value: Int) = if (alpha == 0) 0 else ((value - (255 - alpha)) * 255 / alpha).coerceIn(0, 255)
            result[i] = Color.argb(alpha, channel(Color.red(color)), channel(Color.green(color)), channel(Color.blue(color)))
        }
        bitmap.setPixels(result, 0, SIZE, 0, 0, SIZE, SIZE)
    }

    /** Recorta apenas a margem transparente e amplia o desenho até [SIZE], mantendo a proporção. */
    private fun fit(bitmap: Bitmap): Bitmap {
        val pixels = IntArray(SIZE * SIZE)
        bitmap.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        var left = SIZE
        var top = SIZE
        var right = -1
        var bottom = -1
        for (i in pixels.indices) {
            if (Color.alpha(pixels[i]) <= MIN_ALPHA) continue
            val x = i % SIZE
            val y = i / SIZE
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        if (right < left) return bitmap
        val w = right - left + 1
        val h = bottom - top + 1
        val scale = SIZE.toFloat() / maxOf(w, h)
        val out = Bitmap.createBitmap(
            (w * scale).roundToInt().coerceAtLeast(1),
            (h * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        Canvas(out).drawBitmap(
            bitmap,
            Rect(left, top, right + 1, bottom + 1),
            Rect(0, 0, out.width, out.height),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        bitmap.recycle()
        return out
    }
}
