package br.com.kakatecnologias.home3d

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Altura do Sol em graus sobre o horizonte; [rising] distingue manhã de tarde. */
internal data class Sun(val elevation: Double, val rising: Boolean) {
    companion object {
        /**
         * Aproximação astronômica (erro bem abaixo de 1 grau). Só depende do instante e do lugar:
         * funciona sem rede, atravessa a virada do dia e não usa o fuso nem o relógio local.
         */
        fun at(epochMs: Long, latitude: Double, longitude: Double): Sun {
            val n = epochMs / 86_400_000.0 - 10_957.5 // dias desde J2000
            val mean = Math.toRadians(357.528 + 0.9856003 * n)
            val ecliptic = Math.toRadians(280.460 + 0.9856474 * n + 1.915 * sin(mean) + 0.020 * sin(2 * mean))
            val tilt = Math.toRadians(23.439 - 0.0000004 * n)
            val ascension = atan2(cos(tilt) * sin(ecliptic), cos(ecliptic))
            val declination = asin(sin(tilt) * sin(ecliptic))
            val sidereal = (18.697374558 + 24.06570982441908 * n) % 24
            val hour = Math.toRadians(sidereal * 15 + longitude) - ascension
            val phi = Math.toRadians(latitude)
            val height = asin(sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hour))
            return Sun(Math.toDegrees(height), sin(hour) < 0)
        }
    }
}

/**
 * Aparência do cenário como um vetor de números, para que qualquer mudança (hora ou clima) seja uma
 * interpolação. O pôr do sol é a arte original ([STRENGTH] zero); amanhecer, dia e noite são
 * regradações dela com paletas próprias para céu, nuvens, mar e objetos.
 */
internal object SkyModel {
    /** Sete cores RGB: céu alto, céu baixo, nuvem na sombra, nuvem na luz, mar fundo, mar claro, objetos. */
    const val COLORS = 7
    const val STRENGTH = COLORS * 3
    const val CLOUDS = STRENGTH + 1
    const val OVERCAST = STRENGTH + 2
    const val WINDOWS = STRENGTH + 3
    const val STARS = STRENGTH + 4
    const val MOON = STRENGTH + 5
    const val SUN = STRENGTH + 6
    const val RAIN = STRENGTH + 7
    const val SIZE = STRENGTH + 8

    private val DAWN = palette(0x6270B0, 0xF8D3C0, 0xA893B8, 0xFFE6DC, 0x2B3F66, 0xE9BFC0, 0xD4C6CE)
    private val DAY = palette(0x1F66C4, 0xA9DBF7, 0x9DBBDD, 0xFFFFFF, 0x06437A, 0x86D0EA, 0xF2F8FF)
    private val SUNSET = palette(0x4A4A86, 0xF5A35C, 0x9A5E78, 0xFFD29A, 0x17294A, 0xF2A766, 0xF0E0D8)
    private val NIGHT = palette(0x040A1F, 0x19305A, 0x172443, 0x52689A, 0x030A1C, 0x6C8CC4, 0x4C5F92)

    /** Cinza do céu encoberto, na ordem das cores acima; escurece junto com a fase. */
    private val GREY = palette(0x68737F, 0xAEB6BD, 0x6F7884, 0xC3C9CF, 0x223240, 0x8E9DA8, 0xB4BCC6)

    fun look(now: Long, weather: WeatherState): FloatArray {
        val sun = Sun.at(now, weather.city.latitude, weather.city.longitude)
        val elevation = sun.elevation.toFloat()
        val night = 1f - smooth(-9f, -1f, elevation)
        val day = smooth(2f, 16f, elevation)
        val golden = (1f - night - day).coerceAtLeast(0f)
        val dawn = if (sun.rising) golden else 0f
        val sunset = golden - dawn

        // Clima velho não é clima atual: sem chuva e com nuvens neutras.
        val report = weather.report?.takeUnless { weather.isStale(now) }
        val cover = report?.let { (if (it.cloudCover >= 0) it.cloudCover else coverOf(it.code)) / 100f } ?: 0.5f
        val rain = report?.let { rainOf(it.code, it.precipitation) } ?: 0f
        val overcast = maxOf(smooth(0.55f, 1f, cover), if (rain > 0f) 0.6f + 0.4f * rain else 0f)

        val look = FloatArray(SIZE)
        // Peso das paletas regradadas; o pôr do sol só recebe cinza quando o tempo fecha.
        val greyedSunset = sunset * overcast * 0.7f
        val regraded = dawn + day + night + greyedSunset
        val brightness = day + 0.8f * dawn + 0.75f * sunset + 0.28f * night
        for (i in 0 until STRENGTH) {
            val color = if (regraded > 0f) {
                (DAWN[i] * dawn + DAY[i] * day + NIGHT[i] * night + SUNSET[i] * greyedSunset) / regraded
            } else {
                SUNSET[i]
            }
            // À noite o encoberto continua azulado, não cinza neutro.
            val grey = GREY[i] * brightness * (1f - 0.25f * rain) * (1f + night * 0.35f * (i % 3 - 1))
            look[i] = color + (grey - color) * overcast * 0.85f
        }
        look[STRENGTH] = regraded.coerceIn(0f, 1f)
        look[CLOUDS] = 0.2f + 0.8f * smooth(0f, 0.7f, cover)
        look[OVERCAST] = overcast
        look[WINDOWS] = 1f - smooth(-4f, 1f, elevation)
        val clear = 1f - overcast
        look[STARS] = night * clear * (1f - 0.5f * cover)
        look[MOON] = night * (1f - overcast)
        look[SUN] = day * clear
        look[RAIN] = rain
        return look
    }

    /** Intensidade visual de 0 a 1, pelo código WMO ou pela precipitação medida. */
    fun rainOf(code: Int, precipitation: Double): Float = when (code) {
        65, 67, 82, 99 -> 1f
        63, 81, 95, 96 -> 0.75f
        61, 66, 80 -> 0.55f
        51, 53, 55, 56, 57 -> 0.35f
        71, 73, 75, 77, 85, 86 -> 0f // neve não é desenhada como chuva
        else -> if (precipitation > 0) 0.45f else 0f
    }

    /** Para cache antigo, sem cobertura de nuvens gravada. */
    private fun coverOf(code: Int) = when (code) {
        0 -> 0
        1 -> 25
        2 -> 55
        else -> 100
    }

    private fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun palette(vararg colors: Int) = FloatArray(colors.size * 3) {
        (colors[it / 3] shr (16 - 8 * (it % 3)) and 0xFF) / 255f
    }
}
