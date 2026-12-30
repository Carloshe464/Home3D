package br.com.kakatecnologias.home3d

import android.app.Activity
import android.content.Context
import android.media.session.PlaybackState
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-xhdpi")
class WeatherAndMusicTest {
    private val host = Robolectric.buildActivity(Activity::class.java).setup()
    private val activity = host.get()

    private fun forecast(time: Long = System.currentTimeMillis() / 1000) =
        """{"current":{"time":$time,"interval":900,"temperature_2m":26.6,"weather_code":2,"is_day":1}}"""

    private fun awaitState(states: MutableList<WeatherState>, done: (WeatherState) -> Boolean): WeatherState {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            states.lastOrNull()?.takeIf(done)?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("estado não chegou: ${states.lastOrNull()}")
    }

    @Test
    fun startsInBeloHorizonteShowsCelsiusAndKeepsTheCacheWhenOffline() {
        activity.getSharedPreferences("weather", Context.MODE_PRIVATE).edit().clear().commit()
        val states = mutableListOf<WeatherState>()
        var online = true
        val urls = mutableListOf<String>()
        val controller = WeatherController(activity, { url ->
            urls += url
            if (online) forecast() else throw IOException("offline")
        }) { states += it }
        controller.start()
        val fresh = awaitState(states) { it.report != null }
        assertEquals("Belo Horizonte, MG", fresh.city.label)
        assertEquals("27 °C · Parcialmente nublado", fresh.headline())
        assertTrue(fresh.detail(System.currentTimeMillis()).contains("atualizado"))
        assertTrue(urls.single().startsWith("https://api.open-meteo.com/"))

        online = false
        controller.refreshNow()
        val offline = awaitState(states) { it.failed }
        assertEquals(fresh.report, offline.report)
        assertTrue(offline.detail(System.currentTimeMillis()).contains("desatualizado"))

        // Nova instância (reinício do app) lê o cache.
        assertEquals(fresh.report!!.fetchedAt, WeatherController(activity) {}.state.report!!.fetchedAt)
        controller.close()
    }

    @Test
    fun chosenCityPersistsAndDropsThePreviousForecast() {
        activity.getSharedPreferences("weather", Context.MODE_PRIVATE).edit().clear().commit()
        val controller = WeatherController(activity, { throw IOException() }) {}
        controller.select(City("Contagem", "MG", -19.93, -44.05))
        val restored = WeatherController(activity) {}.state
        assertEquals("Contagem, MG", restored.city.label)
        assertNull(restored.report)
        controller.close()
    }

    @Test
    fun updatesStopInBackgroundAndRetryBacksOff() {
        activity.getSharedPreferences("weather", Context.MODE_PRIVATE).edit().clear().commit()
        val states = mutableListOf<WeatherState>()
        var calls = 0
        val controller = WeatherController(activity, { calls++; forecast() }) { states += it }
        controller.start()
        awaitState(states) { it.report != null }
        controller.stop()
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.HOURS)
        assertEquals(1, calls)

        assertEquals(60_000L, OpenMeteo.nextDelay(null, 1, 0))
        assertEquals(900_000L, OpenMeteo.nextDelay(null, 20, 0))
        val report = WeatherReport(20.0, 0, true, 0, 900_000, 0)
        assertEquals(660_000L, OpenMeteo.nextDelay(report, 0, 300_000))
        controller.close()
    }

    @Test
    fun searchResultsUseStateAbbreviations() {
        val json = """{"results":[{"name":"Belo Horizonte","admin1":"Minas Gerais","latitude":-19.9,"longitude":-43.9}]}"""
        assertEquals("Belo Horizonte, MG", OpenMeteo.parseCities(json).single().label)
        assertTrue(OpenMeteo.parseCities("{}").isEmpty())
    }

    @Test
    fun musicStateFollowsTheSession() {
        assertEquals(MusicState.Inactive, MusicState.of(null, null, PlaybackState.STATE_PLAYING, -1))
        assertEquals(MusicState.Inactive, MusicState.of("Faixa", null, PlaybackState.STATE_NONE, -1))
        val paused = MusicState.of(
            "Faixa", "Artista", PlaybackState.STATE_PAUSED,
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_SKIP_TO_NEXT,
        ) as MusicState.Active
        assertFalse(paused.playing)
        assertEquals(setOf(MediaCommand.PLAY_PAUSE, MediaCommand.NEXT), paused.commands)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun coverArtAppearsChangesAndMayBeMissing() {
        val carousel = carousel()
        val card = (0 until carousel.childCount).map(carousel::getChildAt).filterIsInstance<PanelView>()
            .single { it.panel == Panel.MUSIC }
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
        fun art(color: Int) = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { eraseColor(color) }
        fun center(): Int {
            val shot = android.graphics.Bitmap.createBitmap(card.width, card.height, android.graphics.Bitmap.Config.ARGB_8888)
            card.draw(android.graphics.Canvas(shot))
            return shot.getPixel(card.width / 2, (card.height * 0.4f).toInt())
        }
        val track = MusicState.Active("Faixa", "Artista", false, emptySet())

        carousel.showMusic(track)
        val missing = center()
        carousel.showMusic(track.copy(art = art(android.graphics.Color.RED)))
        assertEquals(android.graphics.Color.RED, center())
        carousel.showMusic(track.copy(title = "Outra", art = art(android.graphics.Color.BLUE)))
        assertEquals(android.graphics.Color.BLUE, center())
        carousel.showMusic(track)
        assertEquals(missing, center())
    }

    @Test
    fun onlyTheSpotifySessionIsUsed() {
        fun controller(pkg: String) = android.media.session.MediaSession(activity, pkg).controller.also {
            shadowOf(it).setPackageName(pkg)
        }
        val youtube = controller("com.google.android.youtube.tv")
        val spotify = controller("com.spotify.tv.android")
        assertNull(SpotifySession.pick(listOf(youtube)))
        assertEquals(spotify, SpotifySession.pick(listOf(youtube, spotify)))
    }

    @Test
    fun equalizerRunsWhilePlayingSlowsToAStopAndLeavesWithTheSession() {
        val carousel = carousel()
        val card = (0 until carousel.childCount).map(carousel::getChildAt).filterIsInstance<PanelView>()
            .single { it.panel == Panel.MUSIC }
        host.windowFocusChanged(true)
        fun advance() = shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        val playing = MusicState.Active("Faixa", "Artista", true, MediaCommand.entries.toSet())

        carousel.showMusic(playing)
        advance()
        assertTrue(card.ticking)
        assertEquals(1f, card.speed)
        assertTrue(card.contentDescription.contains("Faixa"))

        carousel.showMusic(playing.copy(playing = false))
        advance()
        assertFalse(card.ticking)
        assertEquals(0f, card.speed)

        carousel.showMusic(playing)
        assertTrue(card.ticking)
        card.visibility = View.INVISIBLE
        advance()
        assertFalse(card.ticking)
        card.visibility = View.VISIBLE

        carousel.showMusic(MusicState.Inactive)
        assertNull(card.track)
        assertFalse(card.ticking)
        assertEquals("Spotify", card.contentDescription)
    }

    @Test
    fun remoteReachesWeatherAndMusicControlsAndBack() {
        val carousel = carousel()
        val sent = mutableListOf<MediaCommand>()
        var weather = 0
        var setup = 0
        carousel.onMediaCommand = { sent += it }
        carousel.onWeather = { weather++ }
        carousel.onMusicSetup = { setup++ }

        key(carousel, KeyEvent.KEYCODE_DPAD_UP)
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, weather)
        key(carousel, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(Panel.CINEMA, (carousel.findFocus() as PanelView).panel)

        // Spotify inativo: não há nada para focar abaixo dos painéis.
        key(carousel, KeyEvent.KEYCODE_DPAD_DOWN)
        key(carousel, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("panel:music", carousel.selectedId())
        assertTrue(carousel.findFocus() is PanelView)

        carousel.showMusic(MusicState.NoAccess)
        layout(carousel)
        key(carousel, KeyEvent.KEYCODE_DPAD_DOWN)
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, setup)

        carousel.showMusic(MusicState.Active("Faixa", "Artista", true, MediaCommand.entries.toSet()))
        layout(carousel)
        key(carousel, KeyEvent.KEYCODE_DPAD_UP)
        key(carousel, KeyEvent.KEYCODE_DPAD_DOWN)
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        key(carousel, KeyEvent.KEYCODE_DPAD_RIGHT)
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        key(carousel, KeyEvent.KEYCODE_DPAD_LEFT)
        key(carousel, KeyEvent.KEYCODE_DPAD_LEFT)
        // Retorno de foco da janela mantém o foco na barra.
        carousel.focusItem(carousel.selectedId())
        key(carousel, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(MediaCommand.PLAY_PAUSE, MediaCommand.NEXT, MediaCommand.PREVIOUS), sent)

        carousel.showMusic(MusicState.Inactive)
        assertTrue(carousel.findFocus() is PanelView)
    }

    @Test
    fun backClosesAnOverlayAndRestoresFocus() {
        val carousel = carousel()
        key(carousel, KeyEvent.KEYCODE_DPAD_UP)
        val (page, focus) = musicAccessPage(activity, carousel.u, {}, carousel::closeOverlay)
        carousel.openOverlay(page, focus)
        layout(carousel)
        assertTrue(focus.hasFocus())
        key(carousel, KeyEvent.KEYCODE_BACK)
        assertTrue(carousel.findFocus() is WeatherCapsule)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun captureWithWeatherAndMusic() {
        val carousel = carousel()
        val now = System.currentTimeMillis()
        carousel.showWeather(
            WeatherState(City.DEFAULT, WeatherReport(26.6, 2, true, now, 900_000, now), false),
        )
        // Noite de 29/12/2026 e capa sintética: evidência de layout, não da TV.
        carousel.simulatedSky = 1_798_596_000_000L to null
        val art = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        illustrate(android.graphics.Canvas(art))
        carousel.showMusic(
            MusicState.Active(
                "Uma faixa de nome bem comprido para testar o corte", "Artista", true, MediaCommand.entries.toSet(), art,
            ),
        )
        layout(carousel)
        fun shot(name: String) {
            val bitmap = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
            carousel.draw(android.graphics.Canvas(bitmap))
            val file = File("build/reports/ui-capture/$name")
            file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
        shot("home3d-clima-spotify.png")
        // Instantes fixos da entrada: o relógio do Robolectric não anima a janela.
        val water = org.robolectric.util.ReflectionHelpers.getField<Any>(carousel, "water")
        org.robolectric.util.ReflectionHelpers.setField(water, "running", true)
        for (ms in listOf(150, 350, 600, 900, 1350, 1700, 2100)) {
            org.robolectric.util.ReflectionHelpers.setField(water, "elapsed", ms / 1000f)
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(water, "apply")
            shot("home3d-entrada-$ms.png")
        }
    }

    /** O descanso de tela monta a mesma tela, sem catálogo de apps, no contexto do serviço. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun captureScreensaver() {
        val dream = org.robolectric.Robolectric.buildService(HomeDream::class.java).create().get()
        val carousel = HomeCarousel(dream)
        carousel.simulatedSky = 1_798_596_000_000L to null
        val art = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        illustrate(android.graphics.Canvas(art))
        carousel.showMusic(MusicState.Active("Faixa de teste", "Artista", false, MediaCommand.entries.toSet(), art))
        carousel.submitItems(emptyList())
        layout(carousel)
        val bitmap = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
        carousel.draw(android.graphics.Canvas(bitmap))
        val file = File("build/reports/ui-capture/home3d-protetor.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Capa de teste desenhada aqui (não vai para o app): detalhes para conferir corte e contraste. */
    private fun illustrate(canvas: android.graphics.Canvas) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, 210f, 0xFF241446.toInt(), 0xFFFF9A2E.toInt(), android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawPaint(paint)
        paint.shader = null
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 9f
        paint.color = 0xFFFFE3A0.toInt()
        canvas.drawCircle(150f, 130f, 62f, paint)
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = 0xFF0F4A66.toInt()
        canvas.drawRect(0f, 205f, 300f, 300f, paint)
        paint.color = 0xFFBFE8F2.toInt()
        for (i in 0 until 18) canvas.drawRect((i * 53 % 280).toFloat(), 214f + i * 4.5f, (i * 53 % 280) + 34f, 216f + i * 4.5f, paint)
        paint.color = 0xFF140B14.toInt()
        val rock = android.graphics.Path().apply {
            moveTo(60f, 300f); lineTo(105f, 205f); lineTo(178f, 192f); lineTo(196f, 225f); lineTo(232f, 300f); close()
        }
        canvas.drawPath(rock, paint)
        canvas.drawCircle(150f, 139f, 9f, paint)
        canvas.drawRoundRect(143f, 148f, 157f, 195f, 6f, 6f, paint)
        val cape = android.graphics.Path().apply { moveTo(146f, 150f); lineTo(116f, 188f); lineTo(147f, 180f); close() }
        canvas.drawPath(cape, paint)
    }

    private fun carousel(): HomeCarousel {
        val carousel = HomeCarousel(activity)
        activity.setContentView(carousel)
        carousel.submitItems(listOf(HomeItem("aflix", "Aflix", null, 0), HomeItem("spotify", "Spotify", null, 0)))
        layout(carousel)
        return carousel
    }

    private fun layout(carousel: HomeCarousel) {
        carousel.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
        )
        carousel.layout(0, 0, 1920, 1080)
    }

    private fun key(carousel: HomeCarousel, code: Int) {
        carousel.dispatchKeyEvent(KeyEvent(1, 1, KeyEvent.ACTION_DOWN, code, 0))
        carousel.dispatchKeyEvent(KeyEvent(1, 1, KeyEvent.ACTION_UP, code, 0))
    }
}
