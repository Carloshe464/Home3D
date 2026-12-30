package br.com.kakatecnologias.home3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SkyModelTest {
    private val city = City.DEFAULT

    private fun at(time: String) =
        LocalDateTime.parse(time).atZone(ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli()

    private fun sun(time: String) = Sun.at(at(time), city.latitude, city.longitude)

    private fun look(time: String, code: Int = 0, cloud: Int = 0, rain: Double = 0.0, age: Long = 0): FloatArray {
        val now = at(time)
        val report = WeatherReport(25.0, code, true, now - age, 900_000, now - age, cloud, rain)
        return SkyModel.look(now, WeatherState(city, report, false))
    }

    /** Referência: Open-Meteo para BH em 29/12/2026, nascer 05:18 e pôr 18:37. */
    @Test
    fun sunCrossesTheHorizonAtTheOpenMeteoSunriseAndSunset() {
        // Horizonte aparente: centro do Sol a -0,833 grau; 4 min equivalem a cerca de 0,8 grau.
        assertEquals(-0.833, sun("2026-12-29T05:18").elevation, 0.8)
        assertTrue(sun("2026-12-29T05:18").rising)
        assertEquals(-0.833, sun("2026-12-29T18:37").elevation, 0.8)
        assertTrue(!sun("2026-12-29T18:37").rising)
        // Outra época do ano, dias mais curtos.
        assertEquals(-0.833, sun("2027-06-21T06:28").elevation, 1.2)
        assertEquals(-0.833, sun("2027-06-21T17:25").elevation, 1.2)
    }

    @Test
    fun phasesAreNightDawnDayAndTheUntouchedSunsetArt() {
        val night = look("2026-12-29T23:00")
        assertEquals(1f, night[SkyModel.STRENGTH], 0.001f)
        assertEquals(1f, night[SkyModel.WINDOWS], 0.001f)
        assertTrue(night[SkyModel.STARS] > 0.9f && night[SkyModel.MOON] > 0.9f)

        val day = look("2026-12-29T12:00")
        assertEquals(1f, day[SkyModel.STRENGTH], 0.001f)
        assertEquals(0f, day[SkyModel.WINDOWS] + day[SkyModel.STARS] + day[SkyModel.MOON], 0.001f)
        assertTrue("céu azul", day[2] > day[0] + 0.3f)

        val sunset = look("2026-12-29T18:30")
        assertEquals(0f, sunset[SkyModel.STRENGTH], 0.001f)
        val dawn = look("2026-12-29T05:30")
        assertEquals(1f, dawn[SkyModel.STRENGTH], 0.001f)
    }

    @Test
    fun aWholeDayIncludingMidnightChangesWithoutJumps() {
        val start = at("2026-12-29T00:00")
        val state = WeatherState(city, null, false)
        var previous = SkyModel.look(start, state)
        for (minute in 1..48 * 60) {
            val next = SkyModel.look(start + minute * 60_000L, state)
            for (i in next.indices) {
                // No máximo 8% por minuto, fora a paleta sem uso enquanto a força é zero.
                if (i < SkyModel.STRENGTH && (next[SkyModel.STRENGTH] < 0.1f || previous[SkyModel.STRENGTH] < 0.1f)) continue
                assertEquals("índice $i, minuto $minute", previous[i], next[i], 0.08f)
            }
            previous = next
        }
    }

    @Test
    fun weatherAddsCloudsAndRainButStaleOrMissingDataNeverRains() {
        val dry = look("2026-12-29T12:00")
        val cloudy = look("2026-12-29T12:00", code = 3, cloud = 100)
        val rainy = look("2026-12-29T12:00", code = 63, cloud = 100, rain = 1.2)
        assertEquals(0f, dry[SkyModel.OVERCAST] + dry[SkyModel.RAIN], 0.001f)
        assertTrue(cloudy[SkyModel.OVERCAST] > 0.9f && cloudy[SkyModel.CLOUDS] > dry[SkyModel.CLOUDS])
        assertEquals(0f, cloudy[SkyModel.RAIN], 0f)
        assertEquals(0.75f, rainy[SkyModel.RAIN], 0f)
        assertEquals(0.45f, look("2026-12-29T12:00", code = 2, rain = 0.1)[SkyModel.RAIN], 0f)

        val stale = look("2026-12-29T12:00", code = 63, cloud = 100, rain = 1.2, age = 60 * 60_000L)
        assertEquals(0f, stale[SkyModel.RAIN] + stale[SkyModel.OVERCAST], 0.001f)
        val offline = SkyModel.look(at("2026-12-29T23:00"), WeatherState(city, null, true))
        assertEquals(0f, offline[SkyModel.RAIN], 0f)
        assertEquals("sem rede o ciclo continua", 1f, offline[SkyModel.WINDOWS], 0.001f)

        // Cache gravado antes da cobertura de nuvens existir.
        assertTrue(look("2026-12-29T12:00", code = 3, cloud = -1)[SkyModel.OVERCAST] > 0.9f)
    }

    @Test
    fun forecastAsksForCloudsAndRainAndTheCacheKeepsThem() {
        assertTrue(OpenMeteo.forecastUrl(city).contains("current=temperature_2m,weather_code,is_day,cloud_cover,precipitation&"))
        val report = OpenMeteo.parseForecast(
            """{"current":{"time":1,"interval":900,"temperature_2m":20,"weather_code":61,"is_day":0,"cloud_cover":88,"precipitation":0.3}}""",
            5,
        )
        assertEquals(88, report.cloudCover)
        assertEquals(0.3, report.precipitation, 0.0)
    }

    @Test
    fun theChosenCityDrivesTheSun() {
        val now = at("2026-12-29T12:00")
        val tokyo = City("Tóquio", "JP", 35.68, 139.69)
        assertEquals(1f, SkyModel.look(now, WeatherState(tokyo, null, false))[SkyModel.WINDOWS], 0.001f)
        assertEquals(0f, SkyModel.look(now, WeatherState(city, null, false))[SkyModel.WINDOWS], 0.001f)
    }
}
