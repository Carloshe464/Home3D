package br.com.kakatecnologias.home3d

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

data class City(
    val name: String,
    val uf: String,
    val latitude: Double,
    val longitude: Double,
    /** Só para distinguir resultados de busca com o mesmo nome. */
    val region: String = "",
) {
    val label get() = "$name, $uf"

    companion object {
        /** Cidade inicial escolhida pelo dono; trocável na tela de clima. */
        val DEFAULT = City("Belo Horizonte", "MG", -19.92083, -43.93778)
    }
}

/** Condição atual. Instantes em milissegundos desde a época. */
data class WeatherReport(
    val temperature: Double,
    val code: Int,
    val isDay: Boolean,
    val observedAt: Long,
    val intervalMs: Long,
    val fetchedAt: Long,
    /** Cobertura de nuvens em %, ou -1 quando desconhecida. */
    val cloudCover: Int = -1,
    /** Precipitação em mm no último intervalo. */
    val precipitation: Double = 0.0,
)

/** O que a tela mostra: [report] é nulo até a primeira resposta; [failed] indica a última tentativa. */
data class WeatherState(val city: City, val report: WeatherReport?, val failed: Boolean) {
    fun isStale(now: Long) = report != null && (failed || now - report.observedAt > OpenMeteo.STALE_AFTER_MS)

    fun headline(): String {
        val report = report ?: return if (failed) "Clima indisponível" else "Carregando clima…"
        return "${report.temperature.roundToInt()} °C · ${OpenMeteo.condition(report.code, report.isDay)}"
    }

    fun detail(now: Long): String {
        val report = report ?: return city.label + if (failed) " · sem conexão" else ""
        val status = if (isStale(now)) "desatualizado, de" else "atualizado"
        return "${city.label} · $status ${OpenMeteo.time(report.fetchedAt, now)}"
    }
}

/** Previsão e busca de municípios do Open-Meteo: HTTPS, sem chave, uso não comercial, CC BY 4.0. */
object OpenMeteo {
    const val STALE_AFTER_MS = 45 * 60_000L
    const val ATTRIBUTION = "Dados: Open-Meteo.com"

    fun forecastUrl(city: City) = "https://api.open-meteo.com/v1/forecast?latitude=${city.latitude}" +
        "&longitude=${city.longitude}&current=temperature_2m,weather_code,is_day,cloud_cover,precipitation" +
        "&timeformat=unixtime"

    fun searchUrl(name: String) = "https://geocoding-api.open-meteo.com/v1/search?count=8&language=pt" +
        "&countryCode=BR&name=" + URLEncoder.encode(name, "UTF-8")

    fun parseForecast(json: String, now: Long): WeatherReport {
        val current = JSONObject(json).getJSONObject("current")
        return WeatherReport(
            temperature = current.getDouble("temperature_2m"),
            code = current.getInt("weather_code"),
            isDay = current.getInt("is_day") == 1,
            observedAt = current.getLong("time") * 1000,
            intervalMs = current.getLong("interval") * 1000,
            fetchedAt = now,
            cloudCover = current.optInt("cloud_cover", -1),
            precipitation = current.optDouble("precipitation", 0.0),
        )
    }

    fun parseCities(json: String): List<City> {
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { results.getJSONObject(it) }.map {
            val state = it.optString("admin1")
            City(
                it.getString("name"), STATES[state] ?: state, it.getDouble("latitude"), it.getDouble("longitude"),
                it.optString("admin2"),
            )
        }
    }

    fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpsURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** Espera até a próxima leitura do modelo (a cada 15 min); falhas tentam de novo com recuo. */
    fun nextDelay(report: WeatherReport?, failures: Int, now: Long): Long {
        if (failures > 0 || report == null) return (60_000L shl (failures - 1).coerceIn(0, 4)).coerceAtMost(900_000L)
        return (report.observedAt + report.intervalMs + 60_000L - now).coerceIn(60_000L, report.intervalMs)
    }

    fun time(instant: Long, now: Long): String {
        val locale = Locale.forLanguageTag("pt-BR")
        val day = SimpleDateFormat("dd/MM", locale)
        val pattern = if (day.format(Date(instant)) == day.format(Date(now))) "HH:mm" else "dd/MM HH:mm"
        return SimpleDateFormat(pattern, locale).format(Date(instant))
    }

    /** Códigos de tempo WMO usados pelo Open-Meteo. */
    fun condition(code: Int, isDay: Boolean): String = when (code) {
        0 -> if (isDay) "Ensolarado" else "Céu limpo"
        1 -> "Poucas nuvens"
        2 -> "Parcialmente nublado"
        3 -> "Nublado"
        45, 48 -> "Neblina"
        51, 53, 55 -> "Garoa"
        56, 57 -> "Garoa congelante"
        61 -> "Chuva fraca"
        63 -> "Chuva"
        65 -> "Chuva forte"
        66, 67 -> "Chuva congelante"
        71, 73, 75, 77 -> "Neve"
        80 -> "Pancadas fracas"
        81 -> "Pancadas de chuva"
        82 -> "Pancadas fortes"
        85, 86 -> "Pancadas de neve"
        95 -> "Trovoada"
        96, 99 -> "Trovoada com granizo"
        else -> "Condição não informada"
    }

    private val STATES = mapOf(
        "Acre" to "AC", "Alagoas" to "AL", "Amapá" to "AP", "Amazonas" to "AM", "Bahia" to "BA",
        "Ceará" to "CE", "Distrito Federal" to "DF", "Federal District" to "DF", "Espírito Santo" to "ES",
        "Goiás" to "GO", "Maranhão" to "MA", "Mato Grosso" to "MT", "Mato Grosso do Sul" to "MS",
        "Minas Gerais" to "MG", "Pará" to "PA", "Paraíba" to "PB", "Paraná" to "PR", "Pernambuco" to "PE",
        "Piauí" to "PI", "Rio de Janeiro" to "RJ", "Rio Grande do Norte" to "RN", "Rio Grande do Sul" to "RS",
        "Rondônia" to "RO", "Roraima" to "RR", "Santa Catarina" to "SC", "São Paulo" to "SP",
        "Sergipe" to "SE", "Tocantins" to "TO",
    )
}

/**
 * Mantém o clima da cidade escolhida: cache em preferências e atualização somente entre [start] e
 * [stop]. Rede fora da UI; [onState] chega na thread principal.
 */
class WeatherController(
    context: Context,
    private val fetch: (String) -> String = OpenMeteo::get,
    private val onState: (WeatherState) -> Unit,
) {
    private val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val refresh = Runnable { load() }
    private var active = false
    private var loading = false
    private var failures = 0

    var state = WeatherState(savedCity(), savedReport(), false)
        private set

    fun start() {
        active = true
        onState(state)
        // Cache ainda dentro da cadência: espera a próxima leitura em vez de repetir a consulta.
        val report = state.report
        main.removeCallbacks(refresh)
        val now = System.currentTimeMillis()
        val fresh = report != null && !state.failed && now - report.fetchedAt in 0 until report.intervalMs
        main.postDelayed(refresh, if (fresh) OpenMeteo.nextDelay(report, 0, now) else 0)
    }

    fun stop() {
        active = false
        main.removeCallbacks(refresh)
    }

    fun refreshNow() {
        main.removeCallbacks(refresh)
        load()
    }

    fun select(city: City) {
        prefs.edit().clear()
            .putString("name", city.name).putString("uf", city.uf)
            .putString("lat", city.latitude.toString()).putString("lon", city.longitude.toString())
            .apply()
        failures = 0
        state = WeatherState(city, null, false)
        onState(state)
        refreshNow()
    }

    /** Busca municípios; [onResult] recebe nulo quando não foi possível consultar. */
    fun search(name: String, onResult: (List<City>?) -> Unit) {
        worker.execute {
            val cities = runCatching { OpenMeteo.parseCities(fetch(OpenMeteo.searchUrl(name))) }.getOrNull()
            main.post { onResult(cities) }
        }
    }

    fun close() {
        stop()
        worker.shutdownNow()
    }

    private fun load() {
        if (loading) return
        loading = true
        val city = state.city
        worker.execute {
            val result = runCatching {
                OpenMeteo.parseForecast(fetch(OpenMeteo.forecastUrl(city)), System.currentTimeMillis())
            }
            main.post { finish(city, result.getOrNull()) }
        }
    }

    private fun finish(city: City, report: WeatherReport?) {
        loading = false
        // A cidade mudou durante a consulta: descarta a resposta e consulta a nova.
        if (city != state.city) {
            if (active) load()
            return
        }
        if (report == null) {
            failures++
            state = state.copy(failed = true)
        } else {
            failures = 0
            state = WeatherState(city, report, false)
            save(report)
        }
        onState(state)
        main.removeCallbacks(refresh)
        if (active) main.postDelayed(refresh, OpenMeteo.nextDelay(state.report, failures, System.currentTimeMillis()))
    }

    private fun savedCity(): City {
        val name = prefs.getString("name", null) ?: return City.DEFAULT
        val latitude = prefs.getString("lat", null)?.toDoubleOrNull() ?: return City.DEFAULT
        val longitude = prefs.getString("lon", null)?.toDoubleOrNull() ?: return City.DEFAULT
        return City(name, prefs.getString("uf", "").orEmpty(), latitude, longitude)
    }

    private fun savedReport(): WeatherReport? {
        if (!prefs.contains("fetchedAt")) return null
        return WeatherReport(
            temperature = prefs.getFloat("temperature", 0f).toDouble(),
            code = prefs.getInt("code", -1),
            isDay = prefs.getBoolean("isDay", true),
            observedAt = prefs.getLong("observedAt", 0),
            intervalMs = prefs.getLong("intervalMs", 900_000),
            fetchedAt = prefs.getLong("fetchedAt", 0),
            cloudCover = prefs.getInt("cloudCover", -1),
            precipitation = prefs.getFloat("precipitation", 0f).toDouble(),
        )
    }

    private fun save(report: WeatherReport) {
        prefs.edit()
            .putFloat("temperature", report.temperature.toFloat())
            .putInt("code", report.code)
            .putBoolean("isDay", report.isDay)
            .putLong("observedAt", report.observedAt)
            .putLong("intervalMs", report.intervalMs)
            .putLong("fetchedAt", report.fetchedAt)
            .putInt("cloudCover", report.cloudCover)
            .putFloat("precipitation", report.precipitation.toFloat())
            .apply()
    }
}
